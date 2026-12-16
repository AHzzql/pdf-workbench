package cn.edu.pdfworkbench.ai;

import static cn.edu.pdfworkbench.ai.AiTypes.*;

import cn.edu.pdfworkbench.exception.ApiException;
import cn.edu.pdfworkbench.tasks.TaskStore;
import cn.edu.pdfworkbench.util.Identifiers;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 管理生成请求的幂等提交、进度订阅、取消和重试，实际生成由后台任务执行。
 */
@Service
@ConditionalOnWebApplication
public class AiRuns {
  private final AiRepository repository;
  private final AiModelClient models;
  private final TaskStore tasks;
  private final ScheduledExecutorService polling = Executors.newSingleThreadScheduledExecutor();
  private final List<Subscription> subscriptions = new CopyOnWriteArrayList<>();
  private static final Set<String> MODES =
      Set.of("AUTO", "WELCOME", "ASK", "BRIEF", "DETAILED", "CHAPTER");

  /**
   * 封装 Subscription 的状态与操作，供所属模块复用。
   */
  private static final class Subscription {
    final String owner, id;
    final BooleanSupplier access;
    final SseEmitter emitter;
    long sequence = -1, sent;
    String stage = "";

    /**
     * 构造 Subscription，保存该组件运行时使用的依赖或初始参数。
     *
     * @param owner 资源的归属方
     * @param id 当前资源的唯一标识
     * @param access 由本方法按约定调用的访问权回调
     * @param emitter 传入的 SseEmitter 类型参数 emitter
     */
    Subscription(String owner, String id, BooleanSupplier access, SseEmitter emitter) {
      this.owner = owner;
      this.id = id;
      this.access = access;
      this.emitter = emitter;
    }
  }

  /**
   * 构造 AiRuns，保存该组件运行时使用的依赖或初始参数。
   *
   * @param repository 本组件使用的数据仓储
   * @param models 传入的 AiModelClient 类型参数 models
   * @param tasks 本次处理使用的任务
   */
  public AiRuns(AiRepository repository, AiModelClient models, TaskStore tasks) {
    this.repository = repository;
    this.models = models;
    this.tasks = tasks;
    polling.scheduleWithFixedDelay(
        () -> subscriptions.forEach(this::emit), 500, 500, TimeUnit.MILLISECONDS);
  }

  /**
   * 先校验请求、重复提交和阅读范围，再进入任务创建。
   *
   * @param conversationId 会话唯一标识
   * @param ask 传入的 Ask 类型参数 ask
   * @param retry 是否启用「重试」所对应的行为
   * @return 本次操作得到的 Message
   */
  public Message start(String conversationId, Ask ask, boolean retry) {
    validateAsk(ask);
    var conversation = repository.conversation(conversationId);
    var previous = existingRequest(conversationId, ask);
    if (previous != null) return previous;
    if (busy(conversationId)) throw new ApiException(429, "AI_BUSY", "生成任务已满，或当前会话正在生成");
    var document = repository.document(conversation.documentId());
    try {
      AiReading.select(
          repository.content(document.id()), ask.pages(), ask.chapterId(), document.pages());
    } catch (IOException e) {
      throw new ApiException(502, "CONTENT_INVALID", "持久文档内容无法读取");
    }
    return tasks.submission(() -> submit(conversationId, ask, retry, document));
  }

  /**
   * 校验Ask。
   *
   * @param ask 传入的 Ask 类型参数 ask
   */
  private void validateAsk(Ask ask) {
    models.requireConfigured();
    Identifiers.requireUuid(ask.requestId());
    if (ask.mode() == null
        || !MODES.contains(ask.mode())
        || ask.question() == null
        || ask.question().length() > 2000
        || Set.of("ASK", "AUTO").contains(ask.mode()) && ask.question().isBlank())
      throw new ApiException(400, "INVALID_QUESTION", "问题不能为空且不超过 2000 字符");
    if (ask.mode().equals("CHAPTER")
        && (ask.pages() == null || ask.pages().isBlank())
        && (ask.chapterId() == null || ask.chapterId().isBlank()))
      throw new ApiException(400, "SCOPE_REQUIRED", "章节摘要需要章节或页码范围");
  }

  /**
   * 按请求编号查历史回答；只有会话、模式、问题和阅读范围一致才能复用。
   *
   * @param conversationId 会话唯一标识
   * @param ask 传入的 Ask 类型参数 ask
   * @return 处理得到的 Message；没有可用结果时返回 null
   */
  private Message existingRequest(String conversationId, Ask ask) {
    try {
      var previous = repository.message(ask.requestId());
      if (!previous.conversationId().equals(conversationId)
          || !previous.role().equals("assistant")
          || !previous.mode().equals(ask.mode())
          || !previous.question().equals(ask.question())
          || !Objects.equals(previous.pages(), ask.pages())
          || !Objects.equals(previous.chapterId(), ask.chapterId()))
        throw new ApiException(409, "REQUEST_CONFLICT", "重复请求的内容不一致");
      return previous;
    } catch (ApiException e) {
      if (e.status() == 404) return null;
      throw e;
    }
  }

  /**
   * 提交前再次查重，并确认文档标识、内容摘要和页数未变化；保存待生成消息并登记后台任务。
   *
   * @param conversationId 会话唯一标识
   * @param ask 传入的 Ask 类型参数 ask
   * @param retry 是否启用「重试」所对应的行为
   * @param prepared 传入的 Document 类型参数 prepared
   * @return 本次操作得到的 Message
   */
  private Message submit(String conversationId, Ask ask, boolean retry, Document prepared) {
    repository.requireAccess();
    var conversation = repository.conversation(conversationId);
    // 提交时再次按请求 ID 查重，防止预检查之后有并发请求提交了同一个问题。
    var previous = existingRequest(conversationId, ask);
    if (previous != null) return previous;
    if (ask.mode().equals("WELCOME")) {
      if (!ask.question().isBlank() || ask.pages() != null || ask.chapterId() != null)
        throw new ApiException(400, "INVALID_WELCOME", "文档概览不接受问题或阅读范围");
      if (!retry && repository.hasMessages(conversationId))
        throw new ApiException(409, "WELCOME_EXISTS", "当前会话已存在消息");
    }
    if (ask.mode().equals("AUTO") && (ask.pages() != null || ask.chapterId() != null))
      throw new ApiException(400, "INVALID_SCOPE", "自动阅读的范围由问题中的页码或章节确定");
    if (busy(conversationId)) throw new ApiException(429, "AI_BUSY", "生成任务已满，或当前会话正在生成");
    var doc = repository.document(conversation.documentId());
    doc.requireReadable();
    if (!doc.id().equals(prepared.id())
        || !doc.hash().equals(prepared.hash())
        || doc.pages() != prepared.pages())
      throw new ApiException(409, "DOCUMENT_CHANGED", "文档文件已变更，请重新读取");
    long now = System.currentTimeMillis();
    if (!retry && !ask.mode().equals("WELCOME"))
      repository.save(ask.userMessage(conversationId, now));
    // 同批次的回答排在问题之后，重试时沿用请求标识且不重复写入问题。
    var message = ask.pendingAnswer(conversationId, now + 1);
    repository.save(message);
    String title = conversation.title();
    if (title.equals("新对话") && !ask.mode().equals("WELCOME")) {
      title = ask.question().isBlank() ? "文档摘要" : ask.question();
      title = title.substring(0, Math.min(title.length(), 48));
    }
    repository.save(
        new Conversation(
            conversation.id(), conversation.documentId(), title, conversation.createdAt(), now));
    tasks.enqueue(
        repository.owner(), TaskStore.Kind.GENERATE, message.id(), doc.id(), conversationId);
    return message;
  }

  /**
   * 通过仓储的 owner 方法处理busy请求。
   *
   * @param conversationId 会话唯一标识
   * @return 布尔判断结果；true 表示当前条件成立
   */
  public boolean busy(String conversationId) {
    return tasks.busy(repository.owner(), conversationId);
  }

  /**
   * 通过仓储的 message 方法处理snapshot请求。
   *
   * @param id 当前资源的唯一标识
   * @return 本次操作得到的 Message
   */
  public Message snapshot(String id) {
    return repository.message(id);
  }

  /**
   * 登记订阅后立即发当前快照，超时或连接结束时清理订阅。
   *
   * @param id 当前资源的唯一标识
   * @return 本次操作得到的 SseEmitter
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public SseEmitter events(String id) throws IOException {
    repository.message(id);
    if (subscriptions.size() >= 128) throw new ApiException(429, "STREAM_CAPACITY", "订阅连接已满，请稍后重试");
    var emitter = new SseEmitter(120000L);
    var subscription = new Subscription(repository.owner(), id, repository.access(), emitter);
    emitter.onCompletion(() -> subscriptions.remove(subscription));
    emitter.onTimeout(() -> subscriptions.remove(subscription));
    emitter.onError(error -> subscriptions.remove(subscription));
    subscriptions.add(subscription);
    emit(subscription);
    return emitter;
  }

  // 服务器发送事件（SSE）推送的是回答快照，不是逐个词元。内容或阶段变化时才刷新，空闲则周期性保活。
  /**
   * 有新回答快照或阶段变化时发送，空闲时保活；结束或权限失效时关闭订阅。
   *
   * @param subscription 传入的 Subscription 类型参数 subscription
   */
  private void emit(Subscription subscription) {
    try {
      if (!subscription.access.getAsBoolean()) {
        subscriptions.remove(subscription);
        subscription.emitter.complete();
        return;
      }
      try (var scope = repository.scope(subscription.owner, subscription.access)) {
        var message = repository.message(subscription.id);
        var task = tasks.forMessage(subscription.owner, subscription.id);
        String stage = task == null ? message.status() : task.stage();
        if (message.sequence() != subscription.sequence
            || !stage.equals(subscription.stage)
            || System.currentTimeMillis() - subscription.sent >= 15000) {
          subscription.emitter.send(
              SseEmitter.event()
                  .name("snapshot")
                  .id(Long.toString(message.sequence()))
                  .data(Map.of("message", message, "stage", stage)));
          subscription.sequence = message.sequence();
          subscription.stage = stage;
          subscription.sent = System.currentTimeMillis();
        }
        if (!message.status().equals("RUNNING")) {
          subscriptions.remove(subscription);
          subscription.emitter.complete();
        }
      }
    } catch (Exception e) {
      subscriptions.remove(subscription);
      subscription.emitter.complete();
    }
  }

  /**
   * 通过仓储的 message 方法处理取消请求。
   *
   * @param id 当前资源的唯一标识
   * @return 本次操作得到的 Message
   */
  public Message cancel(String id) {
    repository.message(id);
    tasks.cancelMessage(repository.owner(), id);
    return repository.message(id);
  }

  /**
   * 沿用已结束回答的问题与阅读范围，用本次请求编号重新提交任务。
   *
   * @param id 当前资源的唯一标识
   * @param requestId 客户端提交的请求唯一标识
   * @return 本次操作得到的 Message
   */
  public Message retry(String id, String requestId) {
    var message = repository.message(id);
    if (!message.role().equals("assistant") || message.status().equals("RUNNING"))
      throw new ApiException(409, "RUN_ACTIVE", "该消息不能重试");
    return start(
        message.conversationId(),
        new Ask(
            requestId, message.mode(), message.question(), message.pages(), message.chapterId()),
        true);
  }

  /**
   * 停止轮询和现有事件流，释放订阅资源。
   */
  @PreDestroy
  public void shutdown() {
    polling.shutdownNow();
    subscriptions.forEach(subscription -> subscription.emitter.complete());
    subscriptions.clear();
  }
}
