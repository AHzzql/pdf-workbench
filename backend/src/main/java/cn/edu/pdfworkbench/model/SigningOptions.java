package cn.edu.pdfworkbench.model;

import java.nio.file.Path;
import java.util.Arrays;

/** 签名参数拥有一份证书密码副本，使用结束后关闭以清理该副本。 */
public final class SigningOptions implements AutoCloseable {
  private final Path certificate;
  private final char[] certificatePassword;
  private final String alias;
  private final String reason;
  private final String location;
  private boolean closed;

  /**
   * 构造 SigningOptions，保存该组件运行时使用的依赖或初始参数。
   *
   * @param certificate 本次处理使用的证书
   * @param certificatePassword 解锁签名材料使用的口令，不是 PDF 的密码
   * @param alias 传入的 String 类型参数 alias
   * @param reason 传入的 String 类型参数 reason
   * @param location 传入的 String 类型参数 location
   */
  public SigningOptions(
      Path certificate, char[] certificatePassword, String alias, String reason, String location) {
    if (certificate == null || certificatePassword == null)
      throw new IllegalArgumentException("证书与密码不能为空");
    this.certificate = certificate;
    this.certificatePassword = certificatePassword.clone();
    this.alias = alias;
    this.reason = reason;
    this.location = location;
  }

  /**
   * 读取当前对象中保存的证书。
   *
   * @return 本次操作得到的 Path
   */
  public Path certificate() {
    return certificate;
  }

  /**
   * 证书密码。
   *
   * @return 本次操作得到的 char[]
   */
  public char[] certificatePassword() {
    if (closed) throw new IllegalStateException("签名参数已关闭");
    return certificatePassword.clone();
  }

  /**
   * 读取当前对象中保存的alias。
   *
   * @return 本次操作得到的 String
   */
  public String alias() {
    return alias;
  }

  /**
   * 读取当前对象中保存的reason。
   *
   * @return 本次操作得到的 String
   */
  public String reason() {
    return reason;
  }

  /**
   * 读取当前对象中保存的location。
   *
   * @return 本次操作得到的 String
   */
  public String location() {
    return location;
  }

  /**
   * 关闭当前对象持有的资源，结束后不再继续使用该实例。
   */
  @Override
  public void close() {
    Arrays.fill(certificatePassword, '\0');
    closed = true;
  }

  /**
   * 生成便于日志或调试阅读的文本表示。
   *
   * @return 本次操作得到的 String
   */
  @Override
  public String toString() {
    return "SigningOptions[certificatePassword=REDACTED]";
  }
}
