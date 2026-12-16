package cn.edu.pdfworkbench.exception;

/**
 * 封装 APIException 的状态与操作，供所属模块复用。
 */
public final class ApiException extends RuntimeException {
  private final int status;
  private final String code;

  /**
   * 构造 ApiException，保存该组件运行时使用的依赖或初始参数。
   *
   * @param status 调用方传入的当前状态码或业务状态
   * @param code 传入的 String 类型参数 code
   * @param message 本次阅读或处理的消息
   */
  public ApiException(int status, String code, String message) {
    super(message);
    this.status = status;
    this.code = code;
  }

  /**
   * 读取当前对象中保存的状态。
   *
   * @return 换算后的数值或位置；具体单位与参数保持一致
   */
  public int status() {
    return status;
  }

  /**
   * 读取当前对象中保存的code。
   *
   * @return 本次操作得到的 String
   */
  public String code() {
    return code;
  }
}
