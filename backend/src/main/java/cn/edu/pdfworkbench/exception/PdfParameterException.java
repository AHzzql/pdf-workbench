package cn.edu.pdfworkbench.exception;

/** 保留参数问题类别，且兼容工具方法的 IllegalArgumentException 契约。 */
public final class PdfParameterException extends IllegalArgumentException {
  private final String code;

  /**
   * 构造 PdfParameterException，保存该组件运行时使用的依赖或初始参数。
   *
   * @param code 传入的 String 类型参数 code
   * @param message 本次阅读或处理的消息
   */
  public PdfParameterException(String code, String message) {
    super(message);
    this.code = code;
  }

  /**
   * 构造 PdfParameterException，保存该组件运行时使用的依赖或初始参数。
   *
   * @param code 传入的 String 类型参数 code
   * @param message 本次阅读或处理的消息
   * @param cause 传入的 Throwable 类型参数 cause
   */
  public PdfParameterException(String code, String message, Throwable cause) {
    super(message, cause);
    this.code = code;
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
