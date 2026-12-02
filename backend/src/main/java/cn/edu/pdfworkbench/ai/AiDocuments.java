package cn.edu.pdfworkbench.ai;

import static cn.edu.pdfworkbench.ai.AiTypes.*;

import cn.edu.pdfworkbench.exception.ApiException;
import cn.edu.pdfworkbench.tasks.TaskStore;
import cn.edu.pdfworkbench.pdf.PdfExecutor;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

@Service
public class AiDocuments {
  private final AiRepository repository;
  private final AiSettings settings;
  private final AiRetrieval retrieval;
  private final TaskStore tasks;
  private final PdfExecutor executor;
  private final ObjectMapper mapper;
  private final Map<String, ReentrantLock> locks = new ConcurrentHashMap<>();

  public AiDocuments(AiRepository repository, AiSettings settings, AiRetrieval retrieval, TaskStore tasks, PdfExecutor executor, ObjectMapper mapper) {
    this.repository = repository;
    this.settings = settings;
    this.retrieval = retrieval;
    this.tasks = tasks;
    this.executor = executor;
    this.mapper = mapper;
  }

  public synchronized Document register(MultipartFile file, String password) throws Exception {
    if (file.isEmpty() || file.getSize() > 50L * 1024 * 1024)
      throw new ApiException(413, "FILE_TOO_LARGE", "PDF 文件必须为 1 字节至 50 MiB");
    var known = repository.documents();
    return executor.execute(file, password, "READING", null, Map.of(), (temp, output, result) -> {
      String id = UUID.randomUUID().toString();
      String hash = sha256(temp);
      var parsed = mapper.readValue(output.toFile(), ParsedReadingDocument.class);
      for (var d : known)
        if (d.hash().equals(hash)
            && d.version().equals(settings.indexVersion())
            && !d.status().equals("DELETING")
            && repository.filesReady(d.id())) return d;
      var document =
          new Document(
              id,
              fileName(file),
              hash,
              settings.indexVersion(),
              parsed.pages(),
              parsed.encrypted(),
              "PARSED",
              "",
              System.currentTimeMillis());
      repository.publishDocument(document,temp,parsed.content());
      return document;
    });
  }

  public synchronized LibraryPdf saveToLibrary(MultipartFile file) throws IOException {
    if (file.isEmpty() || file.getSize() > 50L * 1024 * 1024)
      throw new ApiException(413, "FILE_TOO_LARGE", "PDF 文件必须为 1 字节至 50 MiB");
    if (repository.library().size() >= 20)
      throw new ApiException(409, "LIBRARY_FULL", "文件库最多保存 20 份 PDF，请先删除不需要的文件");
    var name = fileName(file);
    var temp = Files.createTempFile("library-pdf-", ".pdf");
    try {
      file.transferTo(temp);
      try (var input = Files.newInputStream(temp)) {
        if (!name.toLowerCase(Locale.ROOT).endsWith(".pdf")
            || !Arrays.equals(input.readNBytes(5), "%PDF-".getBytes(StandardCharsets.US_ASCII)))
          throw new ApiException(415, "UNSUPPORTED_FORMAT", "请选择有效的 PDF 文件");
      }
      var document = new Document(UUID.randomUUID().toString(), name, sha256(temp),
          LIBRARY_VERSION, 0, false, "LIBRARY", "", System.currentTimeMillis());
      repository.publishDocument(document, temp, new Content(List.of(), List.of()));
      return new LibraryPdf(document.id(), name, file.getSize(), document.createdAt());
    } finally {
      Files.deleteIfExists(temp);
    }
  }

  private static String fileName(MultipartFile file) {
    var name = Objects.toString(file.getOriginalFilename(), "document.pdf")
        .replaceAll("[\\\\/\\p{Cntrl}]", "_");
    return name.length() > 160 ? name.substring(name.length() - 160) : name;
  }

  private static String sha256(Path path) throws IOException {
    MessageDigest digest;
    try { digest = MessageDigest.getInstance("SHA-256"); }
    catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    try (var input = Files.newInputStream(path)) {
      byte[] bytes = new byte[8192];
      for (int n; (n = input.read(bytes)) != -1;) digest.update(bytes, 0, n);
    }
    return HexFormat.of().formatHex(digest.digest());
  }

  public Content prepare(String id, Consumer<String> progress) throws Exception {
    var lock = locks.computeIfAbsent(id, k -> new ReentrantLock());
    lock.lockInterruptibly();
    try {
      var d = repository.document(id);
      if (d.status().equals("DELETING")) throw new ApiException(409, "DOCUMENT_DELETING", "文档正在清理");
      var content = repository.content(id);
      if (!retrieval.ready(id, content.chunks().size())) {
        progress.accept("等待检索索引");
        var task = tasks.enqueue(repository.owner(), TaskStore.Kind.INDEX, id, id, null);
        long deadline = System.nanoTime() + java.time.Duration.ofMinutes(5).toNanos();
        while (!retrieval.ready(id, content.chunks().size())) {
          if (Thread.currentThread().isInterrupted() || !repository.access().getAsBoolean()) throw new java.util.concurrent.CancellationException();
          var current = tasks.get(task.id());
          if (current == null || current.terminal()) throw new ApiException(503, "SEARCH_INDEX_FAILED", "文档索引未能完成，请稍后重试");
          if (System.nanoTime() > deadline) throw new ApiException(503, "SEARCH_INDEX_TIMEOUT", "文档索引等待超时，请稍后重试");
          Thread.sleep(100);
        }
      }
      return content;
    } finally {
      lock.unlock();
    }
  }

  public synchronized Conversation createConversation(String id) {
    var d = repository.document(id);
    if (d.status().equals("DELETING")) throw new ApiException(409, "DOCUMENT_DELETING", "文档正在清理");
    long now = System.currentTimeMillis();
    var c = new Conversation(UUID.randomUUID().toString(), id, "新对话", now, now);
    return repository.createConversation(c);
  }

  public void delete(String id) throws IOException {
    tasks.submission(() -> {
      tasks.cancelDocument(repository.owner(), id);
      repository.markDeleting(id);
      tasks.enqueue(repository.owner(), TaskStore.Kind.CLEAN, id, id, null);
      return null;
    });
  }

  public void cleanFiles(String id) throws IOException {
    try {
      var document = repository.document(id);
      if (!document.status().equals("DELETING")) throw new ApiException(409, "DOCUMENT_NOT_DELETING", "文档尚未进入清理状态");
      if (LIBRARY_VERSION.equals(document.version())) return;
    } catch (ApiException e) { if (e.status() == 404) return; throw e; }
    retrieval.delete(id);
    Path index = repository.legacyIndexPath(id);
    if (Files.exists(index))
      try (var walk = Files.walk(index)) {
        for (var path : walk.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
      }
    Files.deleteIfExists(repository.legacyDocumentPath(id));
    Files.deleteIfExists(repository.legacyContentPath(id));
  }

  public void deleteConversation(String id, boolean cleanDocument) throws IOException {
    tasks.submission(() -> {
      var conversation = repository.conversation(id);
      if (tasks.busy(repository.owner(), id)) throw new ApiException(409, "RUN_ACTIVE", "请先停止当前会话的生成");
      repository.deleteConversation(id);
      if (cleanDocument && repository.conversations().stream().noneMatch(c -> c.documentId().equals(conversation.documentId()))) {
        try { delete(conversation.documentId()); }
        catch (IOException e) { throw new java.io.UncheckedIOException(e); }
      }
      return null;
    });
  }
}
