package cn.edu.pdfworkbench.ai;

import cn.edu.pdfworkbench.exception.ApiException;
import cn.edu.pdfworkbench.model.Rect;
import java.util.List;

/**
 * 定义阅读链路共享的文档、证据片段、章节、消息和请求类型。
 */
public final class AiTypes {
  /**
   * 构造 AiTypes，使用类中定义的默认初始状态。
   */
  private AiTypes() {}

  static final String LIBRARY_VERSION = "pdf-library-v1";

  /**
   * 承载 文档 的结构化数据，字段由构造参数定义。
   */
  public record Document(
      String id,
      String name,
      String hash,
      String version,
      int pages,
      boolean encrypted,
      String status,
      String error,
      long createdAt) {
    /**
     * 拒绝访问已进入清理流程的文档；文档可读不代表索引已就绪。
     */
    void requireReadable() {
      if (status.equals("DELETING")) throw new ApiException(409, "DOCUMENT_DELETING", "文档正在清理");
    }
  }

  /**
   * 承载 LibraryPDF 的结构化数据，字段由构造参数定义。
   */
  public record LibraryPdf(String id, String name, long size, long createdAt) {}

  // start 与 end 是页内文本的左闭右开区间，bounds 用于返回 PDF 页面时高亮。
  /**
   * 承载 文本块 的结构化数据，字段由构造参数定义。
   */
  public record Chunk(String id, int page, int start, int end, String text, List<Rect> bounds) {
    /**
     * 把文本块转换为带文档编号、页码、引用正文及高亮矩形的证据。
     *
     * @param documentId 文档唯一标识
     * @return 本次操作得到的 Citation
     */
    Citation cite(String documentId) {
      return new Citation(id, documentId, page, text, bounds);
    }
  }

  /**
   * 承载 章节 的结构化数据，字段由构造参数定义。
   */
  public record Chapter(
      String id, String title, int page, int offset, int endPage, int endOffset, String source) {}

  /**
   * 承载 内容 的结构化数据，字段由构造参数定义。
   */
  public record Content(List<Chunk> chunks, List<Chapter> chapters) {}

  /**
   * 承载 对话 的结构化数据，字段由构造参数定义。
   */
  public record Conversation(
      String id, String documentId, String title, long createdAt, long updatedAt) {}

  /**
   * 承载 引用 的结构化数据，字段由构造参数定义。
   */
  public record Citation(String id, String documentId, int page, String quote, List<Rect> bounds) {}

  /**
   * 承载 消息 的结构化数据，字段由构造参数定义。
   */
  public record Message(
      String id,
      String conversationId,
      String role,
      String text,
      String status,
      String error,
      String mode,
      String question,
      String pages,
      String chapterId,
      List<Citation> citations,
      long createdAt,
      long sequence) {}

  /**
   * 承载 Ask 的结构化数据，字段由构造参数定义。
   */
  public record Ask(
      String requestId, String mode, String question, String pages, String chapterId) {
    /**
     * user消息。
     *
     * @param conversationId 会话唯一标识
     * @param now 调用方传入的当前时间，用于计算过期与顺序
     * @return 本次操作得到的 Message
     */
    Message userMessage(String conversationId, long now) {
      String text =
          question.isBlank()
              ? switch (mode) {
                case "BRIEF" -> "生成简要摘要";
                case "CHAPTER" -> "生成章节摘要";
                default -> "生成详细摘要";
              }
              : question;
      return new Message(
          java.util.UUID.randomUUID().toString(),
          conversationId,
          "user",
          text,
          "COMPLETED",
          "",
          mode,
          question,
          pages,
          chapterId,
          List.of(),
          now,
          0);
    }

    /**
     * 用请求编号作为回答编号，建立运行状态下的空回答快照。
     *
     * @param conversationId 会话唯一标识
     * @param now 调用方传入的当前时间，用于计算过期与顺序
     * @return 本次操作得到的 Message
     */
    Message pendingAnswer(String conversationId, long now) {
      return new Message(
          requestId,
          conversationId,
          "assistant",
          "",
          "RUNNING",
          "",
          mode,
          question,
          pages,
          chapterId,
          List.of(),
          now,
          0);
    }
  }

  /**
   * 承载 Create对话 的结构化数据，字段由构造参数定义。
   */
  public record CreateConversation(String documentId) {}

  /**
   * 承载 Rename 的结构化数据，字段由构造参数定义。
   */
  public record Rename(String title) {}

  /**
   * 承载 Delete对话 的结构化数据，字段由构造参数定义。
   */
  public record DeleteConversation(boolean deleteDocument) {}

  /**
   * 承载 历史消息查询 的结构化数据，字段由构造参数定义。
   */
  public record HistoryQuery(String query) {}
}
