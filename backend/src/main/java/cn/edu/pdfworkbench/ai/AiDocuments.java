package cn.edu.pdfworkbench.ai;

import static cn.edu.pdfworkbench.ai.AiTypes.*;

import cn.edu.pdfworkbench.exception.ApiException;
import cn.edu.pdfworkbench.pdf.PdfExecutor;
import cn.edu.pdfworkbench.tasks.TaskStore;
import cn.edu.pdfworkbench.util.PdfFiles;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import org.apache.commons.codec.digest.DigestUtils;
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
    validateSize(file);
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
      var document = new Document(id, fileName(file), hash, settings.indexVersion(), parsed.pages(),
          parsed.encrypted(), "PARSED", "", System.currentTimeMillis());
      repository.publishDocument(document,temp,parsed.content());
      return document;
    });
  }

  public synchronized LibraryPdf saveToLibrary(MultipartFile file) throws IOException {
    validateSize(file);
    var existing = repository.libraryFiles();
    var name = fileName(file);
    var temp = Files.createTempFile("library-pdf-", ".pdf");
    try {
      file.transferTo(temp);
      if (!name.toLowerCase(Locale.ROOT).endsWith(".pdf") || !PdfFiles.hasHeader(temp))
        throw new ApiException(415, "UNSUPPORTED_FORMAT", "请选择有效的 PDF 文件");
      // 同名且内容完全相同时复用记录，满额后的重试也无需额外名额。
      var hash = sha256(temp);
      for (var saved : existing) {
        if (saved.entry().name().equals(name) && hash.equals(saved.hash())) return saved.entry();
      }
      if (existing.size() >= 20)
        throw new ApiException(409, "LIBRARY_FULL", "文件库最多保存 20 份 PDF，请先删除不需要的文件");
      var document = new Document(UUID.randomUUID().toString(), name, hash,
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

  private static void validateSize(MultipartFile file) {
    if (file.isEmpty() || file.getSize() > 50L * 1024 * 1024)
      throw new ApiException(413, "FILE_TOO_LARGE", "PDF 文件必须为 1 字节至 50 MiB");
  }

  private static String sha256(Path path) throws IOException {
    try (var input = Files.newInputStream(path)) {
      return DigestUtils.sha256Hex(input);
    }
  }

  public Content prepare(String id, Consumer<String> progress) throws Exception {
    var lock = locks.computeIfAbsent(id, k -> new ReentrantLock());
    lock.lockInterruptibly();
    try {
      repository.document(id).requireReadable();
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

  public Conversation createConversation(String id) {
    // 仓储在同一事务中锁定文档并校验其状态，无需先在实例锁内再查一次。
    long now = System.currentTimeMillis();
    return repository.createConversation(new Conversation(UUID.randomUUID().toString(), id, "新对话", now, now));
  }

  public void delete(String id) {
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

  public void deleteConversation(String id, boolean cleanDocument) {
    tasks.submission(() -> {
      var conversation = repository.conversation(id);
      if (tasks.busy(repository.owner(), id)) throw new ApiException(409, "RUN_ACTIVE", "请先停止当前会话的生成");
      repository.deleteConversation(id);
      if (cleanDocument && !repository.hasConversations(conversation.documentId()))
        delete(conversation.documentId());
      return null;
    });
  }
}
