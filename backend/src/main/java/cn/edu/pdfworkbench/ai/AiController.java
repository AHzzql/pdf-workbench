package cn.edu.pdfworkbench.ai;

import static cn.edu.pdfworkbench.ai.AiTypes.*;

import cn.edu.pdfworkbench.exception.ApiException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.nio.file.Files;
import java.util.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 接收智能阅读的文档、会话和问答请求，提供原文下载和回答进度订阅。
 */
@RestController
@RequestMapping("/api/v1/pdf/ai")
@Tag(name = "AI 智能阅读")
@org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
public class AiController {
  private final AiRepository repository;
  private final AiDocuments documents;
  private final AiRuns runs;
  private final AiSettings settings;
  private final AiModelClient models;
  private final java.util.concurrent.Semaphore downloads = new java.util.concurrent.Semaphore(4);

  /**
   * 构造 AiController，保存该组件运行时使用的依赖或初始参数。
   *
   * @param repository 本组件使用的数据仓储
   * @param documents 本次处理使用的文档
   * @param runs 传入的 AiRuns 类型参数 runs
   * @param settings 当前组件的配置对象
   * @param models 传入的 AiModelClient 类型参数 models
   */
  public AiController(
      AiRepository repository,
      AiDocuments documents,
      AiRuns runs,
      AiSettings settings,
      AiModelClient models) {
    this.repository = repository;
    this.documents = documents;
    this.runs = runs;
    this.settings = settings;
    this.models = models;
  }

  /**
   * 返回模型名称及密钥是否已配置，不返回凭据或探测网络连通性。
   *
   * @return 按当前筛选或转换规则得到的 Map&lt;String, Object&gt;
   */
  @GetMapping("/status")
  @Operation(summary = "查询模型配置状态")
  public Map<String, Object> status() {
    return Map.of("configured", settings.configured(), "model", settings.chatModel());
  }

  /**
   * 接收并校验请求，导入当前 PDF，提取可引用文本。
   *
   * @param file 本次操作使用的文件
   * @param password 用于本次文档或账户校验的口令
   * @return 本次操作得到的 Document
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @PostMapping(value = "/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  @Operation(summary = "导入当前 PDF，提取可引用文本")
  public Document register(
      @RequestPart MultipartFile file, @RequestPart(required = false) String password)
      throws Exception {
    models.requireConfigured();
    return documents.register(file, password);
  }

  /**
   * 读取当前工作区内文档的解析和索引状态，不返回原文件。
   *
   * @param id 当前资源的唯一标识
   * @return 本次操作得到的 Document
   */
  @GetMapping("/documents/{id}")
  @Operation(summary = "读取文档状态")
  public Document document(@PathVariable String id) {
    return repository.document(id);
  }

  /**
   * 确认文档仍可读后，从解析结果取章节列表。
   *
   * @param id 当前资源的唯一标识
   * @return 按当前筛选或转换规则得到的 List&lt;Chapter&gt;
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @GetMapping("/documents/{id}/chapters")
  @Operation(summary = "读取文档目录")
  public List<Chapter> chapters(@PathVariable String id) throws Exception {
    repository.document(id).requireReadable();
    return repository.content(id).chapters();
  }

  /**
   * 在下载配额内传送 PDF，定期检查访问权，最后回收临时副本。
   *
   * @param id 当前资源的唯一标识
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws java.io.IOException 读取、写入或关闭输入输出资源失败
   */
  @GetMapping("/documents/{id}/file")
  @Operation(summary = "读取历史会话关联的原始 PDF")
  @io.swagger.v3.oas.annotations.responses.ApiResponse(
      responseCode = "200",
      content =
          @io.swagger.v3.oas.annotations.media.Content(
              mediaType = "application/pdf",
              schema =
                  @io.swagger.v3.oas.annotations.media.Schema(type = "string", format = "binary")))
  public void file(@PathVariable String id, jakarta.servlet.http.HttpServletResponse response)
      throws java.io.IOException {
    repository.document(id).requireReadable();
    if (!downloads.tryAcquire()) throw new ApiException(503, "DOWNLOAD_CAPACITY", "文件下载繁忙，请稍后重试");
    java.nio.file.Path directory = null;
    try {
      java.nio.file.Path pdf;
      try {
        Files.createDirectories(repository.root());
        directory = Files.createTempDirectory(repository.root(), "download-");
        pdf = directory.resolve("document.pdf");
        repository.pdf(id, pdf);
      } catch (java.io.IOException e) {
        throw new ApiException(503, "DOWNLOAD_STORAGE_UNAVAILABLE", "下载临时存储暂不可用");
      }
      repository.document(id).requireReadable();
      repository.requireAccess();
      response.setContentType(MediaType.APPLICATION_PDF_VALUE);
      response.setHeader("Content-Disposition", "attachment; filename=\"document.pdf\"");
      response.setContentLengthLong(Files.size(pdf));
      try (var input = Files.newInputStream(pdf)) {
        byte[] buffer = new byte[65536];
        long checked = System.nanoTime();
        for (int n; (n = input.read(buffer)) != -1; ) {
          if (System.nanoTime() - checked
              >= java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(250)) {
            repository.requireAccess();
            repository.document(id).requireReadable();
            checked = System.nanoTime();
          }
          response.getOutputStream().write(buffer, 0, n);
        }
      }
    } finally {
      try {
        if (directory != null) {
          Files.deleteIfExists(directory.resolve("document.pdf"));
          Files.deleteIfExists(directory);
        }
      } finally {
        downloads.release();
      }
    }
  }

  /**
   * 删除文档。
   *
   * @param id 当前资源的唯一标识
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @DeleteMapping("/documents/{id}")
  @Operation(summary = "删除无会话引用的文档及索引")
  public void deleteDocument(@PathVariable String id) throws Exception {
    documents.delete(id);
  }

  /**
   * 为已经载入智能阅读的 PDF 创建独立会话。
   *
   * @param request 调用方提交的请求及输入参数
   * @return 本次操作得到的 Conversation
   */
  @PostMapping("/conversations")
  @Operation(summary = "为单份 PDF 新建会话")
  public Conversation create(@RequestBody CreateConversation request) {
    return documents.createConversation(request.documentId());
  }

  /**
   * 按标题筛选当前空间的会话，结果按最近更新时间排序。
   *
   * @param request 调用方提交的请求及输入参数
   * @return 按当前筛选或转换规则得到的 List&lt;Conversation&gt;
   */
  @PostMapping("/conversations/search")
  @Operation(summary = "查询当前空间的历史会话")
  public List<Conversation> history(@RequestBody HistoryQuery request) {
    String query = Objects.toString(request.query(), "").strip().toLowerCase(Locale.ROOT);
    if (query.length() > 100) throw new ApiException(400, "INVALID_QUERY", "搜索词不超过 100 字符");
    return repository.conversations().stream()
        .filter(c -> c.title().toLowerCase(Locale.ROOT).contains(query))
        .limit(200)
        .toList();
  }

  /**
   * 通过仓储的 conversation 方法处理rename请求。
   *
   * @param id 当前资源的唯一标识
   * @param request 调用方提交的请求及输入参数
   * @return 本次操作得到的 Conversation
   */
  @PatchMapping("/conversations/{id}")
  @Operation(summary = "重命名会话")
  public Conversation rename(@PathVariable String id, @RequestBody Rename request) {
    if (request.title() == null || request.title().isBlank() || request.title().length() > 80)
      throw new ApiException(400, "INVALID_TITLE", "会话名称为 1 至 80 字符");
    synchronized (runs) {
      var old = repository.conversation(id);
      var c =
          new Conversation(
              id,
              old.documentId(),
              request.title().strip(),
              old.createdAt(),
              System.currentTimeMillis());
      repository.save(c);
      return c;
    }
  }

  /**
   * delete。
   *
   * @param id 当前资源的唯一标识
   * @param request 调用方提交的请求及输入参数
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @DeleteMapping("/conversations/{id}")
  @Operation(summary = "删除会话，可清理无其他会话引用的关联 PDF")
  public void delete(@PathVariable String id, @RequestBody DeleteConversation request)
      throws Exception {
    synchronized (runs) {
      if (runs.busy(id)) throw new ApiException(409, "RUN_ACTIVE", "请先停止当前会话的生成");
      documents.deleteConversation(id, request.deleteDocument());
    }
  }

  /**
   * 通过仓储的 messages 方法处理消息请求。
   *
   * @param id 当前资源的唯一标识
   * @return 按当前筛选或转换规则得到的 List&lt;Message&gt;
   */
  @GetMapping("/conversations/{id}/messages")
  @Operation(summary = "读取历史消息和引用")
  public List<Message> messages(@PathVariable String id) {
    return repository.messages(id);
  }

  /**
   * 提交阅读任务并返回初始消息，回答由后台通过事件流更新。
   *
   * @param id 当前资源的唯一标识
   * @param request 调用方提交的请求及输入参数
   * @return 本次操作得到的 Message
   */
  @PostMapping("/conversations/{id}/messages")
  @Operation(summary = "创建阅读任务；AUTO 自动识别任务与范围，WELCOME 生成会话概览；兼容 ASK、BRIEF、DETAILED、CHAPTER")
  public Message ask(@PathVariable String id, @RequestBody Ask request) {
    // 提交任务即返回消息状态，后台执行生成，页面用事件流接收回答快照。
    return runs.start(id, request, false);
  }

  /**
   * run 智能阅读Controller 对应的操作。
   *
   * @param id 当前资源的唯一标识
   * @return 本次操作得到的 Message
   */
  @GetMapping("/runs/{id}")
  @Operation(summary = "恢复生成任务快照")
  public Message run(@PathVariable String id) {
    return runs.snapshot(id);
  }

  /**
   * 订阅带序号的消息完整快照，前端以新快照替换旧文本。
   *
   * @param id 当前资源的唯一标识
   * @return 本次操作得到的 SseEmitter
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @GetMapping(value = "/runs/{id}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  @Operation(summary = "订阅带顺序号的完整消息快照，支持重连")
  public SseEmitter events(@PathVariable String id) throws Exception {
    return runs.events(id);
  }

  /**
   * 计算或读取取消，供本类的调用方使用。
   *
   * @param id 当前资源的唯一标识
   * @return 本次操作得到的 Message
   */
  @PostMapping("/runs/{id}/cancel")
  @Operation(summary = "停止生成并取消模型请求")
  public Message cancel(@PathVariable String id) {
    return runs.cancel(id);
  }

  /**
   * 沿用历史问题重新生成回答，不再次追加原来的用户问题。
   *
   * @param id 当前资源的唯一标识
   * @param request 调用方提交的请求及输入参数
   * @return 本次操作得到的 Message
   */
  @PostMapping("/messages/{id}/retry")
  @Operation(summary = "重新生成回答，不重复创建用户消息")
  public Message retry(@PathVariable String id, @RequestBody Map<String, String> request) {
    return runs.retry(id, request.get("requestId"));
  }
}
