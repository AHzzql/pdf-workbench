package cn.edu.pdfworkbench.exception;

import java.io.IOException;

/** PDF 处理失败及可供调用层判断的稳定原因码。 */
public final class PdfProcessingException extends IOException {
  private final String code;

  /**
   * 构造 PdfProcessingException，保存该组件运行时使用的依赖或初始参数。
   *
   * @param code 传入的 String 类型参数 code
   * @param message 本次阅读或处理的消息
   */
  public PdfProcessingException(String code, String message) {
    super(message);
    this.code = code;
  }

  /**
   * 构造 PdfProcessingException，保存该组件运行时使用的依赖或初始参数。
   *
   * @param code 传入的 String 类型参数 code
   * @param message 本次阅读或处理的消息
   * @param cause 传入的 Throwable 类型参数 cause
   */
  public PdfProcessingException(String code, String message, Throwable cause) {
    super(message, cause);
    this.code = code;
  }

  /**
   * 处理 PDFProcessingException 中的 密码 操作。
   *
   * @param password 用于本次文档或账户校验的口令
   * @param cause 传入的 IOException 类型参数 cause
   * @return 本次操作得到的 PdfProcessingException
   */
  public static PdfProcessingException password(String password, IOException cause) {
    boolean missing = password == null || password.isEmpty();
    return new PdfProcessingException(
        missing ? "PDF_PASSWORD_REQUIRED" : "PDF_PASSWORD_INVALID",
        missing ? "PDF 需要打开密码" : "PDF 打开密码错误",
        cause);
  }

  /**
   * 读取Code。
   *
   * @return 本次操作得到的 String
   */
  public String getCode() {
    return code;
  }
}
