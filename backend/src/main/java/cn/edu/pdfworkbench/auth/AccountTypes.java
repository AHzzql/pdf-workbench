package cn.edu.pdfworkbench.auth;

/**
 * 封装 账户Types 的状态与操作，供所属模块复用。
 */
public final class AccountTypes {
  /**
   * 构造 AccountTypes，使用类中定义的默认初始状态。
   */
  private AccountTypes() {}

  /**
   * 承载 User 的结构化数据，字段由构造参数定义。
   */
  public record User(String id, String email, String displayName) {}

  /**
   * 承载 身份 的结构化数据，字段由构造参数定义。
   */
  public record Identity(String id, long version) implements java.io.Serializable {}

  /**
   * 承载 会话 的结构化数据，字段由构造参数定义。
   */
  public record Session(boolean authenticated, User user, String workspaceId) {}

  /**
   * 承载 Register 的结构化数据，字段由构造参数定义。
   */
  public record Register(String email, String displayName, String password) {}

  /**
   * 承载 Login 的结构化数据，字段由构造参数定义。
   */
  public record Login(String email, String password) {}

  /**
   * 承载 Profile 的结构化数据，字段由构造参数定义。
   */
  public record Profile(String displayName) {}

  /**
   * 承载 密码 的结构化数据，字段由构造参数定义。
   */
  public record Password(String currentPassword, String newPassword) {}

  /**
   * 承载 行 的结构化数据，字段由构造参数定义。
   */
  public record Row(String id, String email, String displayName, String hash, long version) {
    /**
     * 计算或读取user，供本类的调用方使用。
     *
     * @return 本次操作得到的 User
     */
    public User user() {
      return new User(id, email, displayName);
    }

    /**
     * 生成便于日志或调试阅读的文本表示。
     *
     * @return 本次操作得到的 String
     */
    @Override
    public String toString() {
      return "AccountRow[id=" + id + "]";
    }
  }
}
