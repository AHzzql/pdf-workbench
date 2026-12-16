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

/**
 * 协调 PDF 入库、解析、索引准备及异步清理，区分文件库副本与可检索文档。
 */
@Service
public class AiDocuments {
  private final AiRepository repository;
  private final AiSettings settings;
  private final AiRetrieval retrieval;
  private final TaskStore tasks;
  private final PdfExecutor executor;
  private final ObjectMapper mapper;
  private final Map<String, ReentrantLock> locks = new ConcurrentHashMap<>();

  /**
   * 构造 AiDocuments，保存该组件运行时使用的依赖或初始参数。
   *
   * @param repository 本组件使用的数据仓储
   * @param settings 当前组件的配置对象
   * @param retrieval 本次处理使用的检索
   * @param tasks 本次处理使用的任务
   * @param executor 提交 PDF 操作并读取处理结果的执行器
   * @param mapper 传入的 ObjectMapper 类型参数 mapper
   */
  public AiDocuments(
      AiRepository repository,
      AiSettings settings,
      AiRetrieval retrieval,
      TaskStore tasks,
      PdfExecutor executor,
      ObjectMapper mapper) {
    this.repository = repository;
    this.settings = settings;
    this.retrieval = retrieval;
    this.tasks = tasks;
    this.executor = executor;
    this.mapper = mapper;
  }

  /**
   * 解析上传 PDF；内容摘要和索引版本一致、且旧文档仍可读时才复用。
   *
   * @param file 本次操作使用的文件
   * @param password 用于本次文档或账户校验的口令
   * @return 本次操作得到的 Document
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  public synchronized Document register(MultipartFile file, String password) throws Exception {
    validateSize(file);
    var known = repository.documents();
    return executor.execute(
        file,
        password,
        "READING",
        null,
        Map.of(),
        (temp, output, result) -> {
          String id = UUID.randomUUID().toString();
          String hash = sha256(temp);
          var parsed = mapper.readValue(output.toFile(), ParsedReadingDocument.class);
          // 文件名不参与去重。内容和索引版本相同，也要确认旧文件仍可用、没有进入删除流程。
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
          repository.publishDocument(document, temp, parsed.content());
          return document;
        });
  }

  /**
   * 校验 PDF 扩展名和文件头；先复用同名同内容的记录，再检查文件库容量。
   *
   * @param file 本次操作使用的文件
   * @return 本次操作得到的 LibraryPdf
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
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
      var document =
          new Document(
              UUID.randomUUID().toString(),
              name,
              hash,
              LIBRARY_VERSION,
              0,
              false,
              "LIBRARY",
              "",
              System.currentTimeMillis());
      repository.publishDocument(document, temp, new Content(List.of(), List.of()));
      return new LibraryPdf(document.id(), name, file.getSize(), document.createdAt());
    } finally {
      Files.deleteIfExists(temp);
    }
  }

  /**
   * 文件Name。
   *
   * @param file 本次操作使用的文件
   * @return 本次操作得到的 String
   */
  private static String fileName(MultipartFile file) {
    var name =
        Objects.toString(file.getOriginalFilename(), "document.pdf")
            .replaceAll("[\\\\/\\p{Cntrl}]", "_");
    return name.length() > 160 ? name.substring(name.length() - 160) : name;
  }

  /**
   * 校验大小。
   *
   * @param file 本次操作使用的文件
   */
  private static void validateSize(MultipartFile file) {
    if (file.isEmpty() || file.getSize() > 50L * 1024 * 1024)
      throw new ApiException(413, "FILE_TOO_LARGE", "PDF 文件必须为 1 字节至 50 MiB");
  }

  /**
   * 摘要256。
   *
   * @param path 本次操作涉及的路径
   * @return 本次操作得到的 String
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  private static String sha256(Path path) throws IOException {
    try (var input = Files.newInputStream(path)) {
      return DigestUtils.sha256Hex(input);
    }
  }

  /**
   * 按文档加锁，必要时提交索引并等待完成；任务失败、权限撤销或线程中断时退出。
   *
   * @param id 当前资源的唯一标识
   * @param progress 由本方法按约定调用的progress回调
   * @return 本次操作得到的 Content
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  public Content prepare(String id, Consumer<String> progress) throws Exception {
    // 同一实例按文档串行等待索引；真正的索引构建交给后台任务，不阻塞其他文档准备。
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
          if (Thread.currentThread().isInterrupted() || !repository.access().getAsBoolean())
            throw new java.util.concurrent.CancellationException();
          var current = tasks.get(task.id());
          if (current == null || current.terminal())
            throw new ApiException(503, "SEARCH_INDEX_FAILED", "文档索引未能完成，请稍后重试");
          if (System.nanoTime() > deadline)
            throw new ApiException(503, "SEARCH_INDEX_TIMEOUT", "文档索引等待超时，请稍后重试");
          Thread.sleep(100);
        }
      }
      return content;
    } finally {
      lock.unlock();
    }
  }

  /**
   * 创建对话。
   *
   * <p>调用仓储的 createConversation 方法取得处理结果。
   *
   * @param id 当前资源的唯一标识
   * @return 本次操作得到的 Conversation
   */
  public Conversation createConversation(String id) {
    // 仓储在同一事务中锁定文档并校验其状态，无需先在实例锁内再查一次。
    long now = System.currentTimeMillis();
    return repository.createConversation(
        new Conversation(UUID.randomUUID().toString(), id, "新对话", now, now));
  }

  /**
   * 取消关联任务，将文档标记为删除中，把实际文件清理交给后台任务。
   *
   * @param id 当前资源的唯一标识
   */
  public void delete(String id) {
    tasks.submission(() -> {
      tasks.cancelDocument(repository.owner(), id);
      repository.markDeleting(id);
      tasks.enqueue(repository.owner(), TaskStore.Kind.CLEAN, id, id, null);
      return null;
    });
  }

  /**
   * 清理已进入删除流程的文档文件；文件库副本不需要清理阅读索引。
   *
   * @param id 当前资源的唯一标识
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public void cleanFiles(String id) throws IOException {
    try {
      var document = repository.document(id);
      if (!document.status().equals("DELETING"))
        throw new ApiException(409, "DOCUMENT_NOT_DELETING", "文档尚未进入清理状态");
      if (LIBRARY_VERSION.equals(document.version())) return;
    } catch (ApiException e) {
      if (e.status() == 404) return;
      throw e;
    }
    retrieval.delete(id);
    Path index = repository.legacyIndexPath(id);
    if (Files.exists(index))
      try (var walk = Files.walk(index)) {
        for (var path : walk.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
      }
    Files.deleteIfExists(repository.legacyDocumentPath(id));
    Files.deleteIfExists(repository.legacyContentPath(id));
  }

  /**
   * 不删除仍在生成的会话；若请求清理文档，只在最后一个关联会话移除后处理。
   *
   * @param id 当前资源的唯一标识
   * @param cleanDocument 是否启用「clean文档」所对应的行为
   */
  public void deleteConversation(String id, boolean cleanDocument) {
    tasks.submission(() -> {
      var conversation = repository.conversation(id);
      if (tasks.busy(repository.owner(), id))
        throw new ApiException(409, "RUN_ACTIVE", "请先停止当前会话的生成");
      repository.deleteConversation(id);
      if (cleanDocument && !repository.hasConversations(conversation.documentId()))
        delete(conversation.documentId());
      return null;
    });
  }
}
