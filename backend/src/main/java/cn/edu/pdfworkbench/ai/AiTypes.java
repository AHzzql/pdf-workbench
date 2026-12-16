package cn.edu.pdfworkbench.ai;

import cn.edu.pdfworkbench.exception.ApiException;
import cn.edu.pdfworkbench.model.Rect;
import java.util.List;

public final class AiTypes {
  private AiTypes() {}

  static final String LIBRARY_VERSION = "pdf-library-v1";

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
    void requireReadable() {
      if (status.equals("DELETING")) throw new ApiException(409, "DOCUMENT_DELETING", "文档正在清理");
    }
  }

  public record LibraryPdf(String id, String name, long size, long createdAt) {}

  public record Chunk(String id, int page, int start, int end, String text, List<Rect> bounds) {
    Citation cite(String documentId) {
      return new Citation(id, documentId, page, text, bounds);
    }
  }

  public record Chapter(
      String id, String title, int page, int offset, int endPage, int endOffset, String source) {}

  public record Content(List<Chunk> chunks, List<Chapter> chapters) {}

  public record Conversation(
      String id, String documentId, String title, long createdAt, long updatedAt) {}

  public record Citation(String id, String documentId, int page, String quote, List<Rect> bounds) {}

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

  public record Ask(
      String requestId, String mode, String question, String pages, String chapterId) {
    Message userMessage(String conversationId, long now) {
      String text = question.isBlank() ? switch (mode) {
        case "BRIEF" -> "生成简要摘要";
        case "CHAPTER" -> "生成章节摘要";
        default -> "生成详细摘要";
      } : question;
      return new Message(java.util.UUID.randomUUID().toString(), conversationId, "user", text, "COMPLETED", "",
          mode, question, pages, chapterId, List.of(), now, 0);
    }

    Message pendingAnswer(String conversationId, long now) {
      return new Message(requestId, conversationId, "assistant", "", "RUNNING", "",
          mode, question, pages, chapterId, List.of(), now, 0);
    }
  }

  public record CreateConversation(String documentId) {}

  public record Rename(String title) {}

  public record DeleteConversation(boolean deleteDocument) {}

  public record HistoryQuery(String query) {}
}
