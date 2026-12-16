package cn.edu.pdfworkbench.ai;

import static cn.edu.pdfworkbench.ai.AiTypes.*;
import cn.edu.pdfworkbench.exception.ApiException;
import cn.edu.pdfworkbench.tasks.*;
import java.util.*;
import org.springframework.stereotype.Component;

/**
 * 在所属工作区执行问答、索引或清理，返回受租约保护的结果提交操作。
 */
@Component
public class AiTaskHandler implements TaskHandler {
  private final AiRepository repository;
  private final AiDocuments documents;
  private final AiRetrieval retrieval;
  private final AiReading reading;
  private final AiSettings settings;
  private final TaskStore tasks;
  private final cn.edu.pdfworkbench.storage.DocumentStorage files;

  /**
   * 构造 AiTaskHandler，保存该组件运行时使用的依赖或初始参数。
   *
   * @param repository 本组件使用的数据仓储
   * @param documents 本次处理使用的文档
   * @param retrieval 本次处理使用的检索
   * @param reading 本次处理使用的阅读
   * @param settings 当前组件的配置对象
   * @param tasks 本次处理使用的任务
   * @param files 本次处理使用的文件
   */
  public AiTaskHandler(
      AiRepository repository,
      AiDocuments documents,
      AiRetrieval retrieval,
      AiReading reading,
      AiSettings settings,
      TaskStore tasks,
      cn.edu.pdfworkbench.storage.DocumentStorage files) {
    this.repository = repository;
    this.documents = documents;
    this.retrieval = retrieval;
    this.reading = reading;
    this.settings = settings;
    this.tasks = tasks;
    this.files = files;
  }

  /**
   * 给执行及提交分别绑定工作区，避免异步执行丢失访问范围。
   *
   * @param task 本次执行的任务及其状态信息
   * @return 本次操作得到的 Runnable
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Override
  public Runnable execute(TaskStore.Task task) throws Exception {
    try (var scope = repository.scope(task.workspace(), () -> tasks.active(task))) {
      Runnable commit = executeScoped(task);
      // The fenced commit runs after this scope has closed.
      return () -> {
        try (var commitScope = repository.scope(task.workspace(), () -> tasks.active(task))) {
          commit.run();
        }
      };
    }
  }

  /**
   * 执行Scoped。
   *
   * <p>调用仓储的 document 方法取得处理结果。
   *
   * @param task 本次执行的任务及其状态信息
   * @return 本次操作得到的 Runnable
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  private Runnable executeScoped(TaskStore.Task task) throws Exception {
    return switch (task.kind()) {
      case GENERATE -> generate(task);
      case INDEX -> {
        repository.document(task.document()).requireReadable();
        var content = repository.content(task.document());
        if (!retrieval.ready(task.document(), content.chunks().size()))
          retrieval.index(
              task.document(),
              content.chunks(),
              stage -> tasks.stage(task, stage),
              token ->
                  tasks.fenced(
                      task,
                      () ->
                          repository.completeIndex(
                              task.document(), token, settings.indexVersion())));
        yield () -> {};
      }
      case CLEAN -> {
        files.retire(task.workspace(), task.document());
        documents.cleanFiles(task.document());
        files.cleanDocument(task.workspace(), task.document());
        yield () -> repository.deleteDocumentRecord(task.document());
      }
    };
  }

  /**
   * 通过仓储的 message 方法处理updated请求。
   *
   * @param original 传入的 Message 类型参数 original
   * @param text 本次处理的文本
   * @param status 调用方传入的当前状态码或业务状态
   * @param citations 参与本次处理的引用集合
   * @return 本次操作得到的 Message
   */
  private Message updated(Message original, String text, String status, List<Citation> citations) {
    var current = repository.message(original.id());
    return new Message(
        original.id(),
        original.conversationId(),
        original.role(),
        text,
        status,
        "",
        original.mode(),
        original.question(),
        original.pages(),
        original.chapterId(),
        citations,
        original.createdAt(),
        current.sequence() + 1);
  }

  /**
   * 累积流式内容并按间隔保留快照，结束后校验引用，再封装最终提交操作。
   *
   * @param task 本次执行的任务及其状态信息
   * @return 处理得到的 Runnable；没有可用结果时返回 null
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  private Runnable generate(TaskStore.Task task) throws Exception {
    var message = repository.message(task.target());
    var conversation = repository.conversation(message.conversationId());
    var text = new StringBuilder();
    long[] saved = {0};
    var citations =
        reading.generate(
            conversation,
            message,
            stage -> tasks.stage(task, stage),
            delta -> {
              if (Thread.currentThread().isInterrupted())
                throw new java.util.concurrent.CancellationException();
              if (text.length() + delta.length() > 50000)
                throw new ApiException(413, "AI_OUTPUT_LIMIT", "回答超过长度限制");
              text.append(delta);
              // 流式片段先在内存中累积，每隔一小段时间保存完整快照；最终结果单独提交。
              if (System.currentTimeMillis() - saved[0] >= 250) {
                // Reactive provider callbacks run on a different thread from the consumer.
                try (var scope = repository.scope(task.workspace(), () -> tasks.active(task))) {
                  tasks.fenced(
                      task,
                      () -> {
                        repository.save(updated(message, text.toString(), "RUNNING", List.of()));
                        return null;
                      });
                }
                saved[0] = System.currentTimeMillis();
              }
            });
    // 引用编号可能被流式切开，等回答完整再处理无效编号，并保留实际引用的出现顺序。
    String validated = AiReading.validateReferences(text.toString(), citations);
    if (validated.isBlank()) throw new ApiException(502, "EMPTY_ANSWER", "模型未返回有效回答，请重试");
    var used = AiReading.usedCitations(validated, citations);
    return () -> repository.save(updated(message, validated, "COMPLETED", used));
  }
}
