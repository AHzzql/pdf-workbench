package cn.edu.pdfworkbench.auth;

import static cn.edu.pdfworkbench.auth.AccountTypes.*;

import cn.edu.pdfworkbench.exception.ApiException;
import java.util.*;
import org.springframework.security.crypto.password.*;
import org.springframework.stereotype.Service;

/**
 * 校验账户输入，协调尝试次数和口令散列，处理注册、登录、资料和密码更新。
 */
@Service
public class AccountService {
  private final AccountRepository repository;
  private final AccountAttemptLimiter limiter;
  private final PasswordEncoder encoder;
  private final String dummy;

  /**
   * 初始化账户仓储、限流策略和口令比对所需的散列器。
   *
   * @param repository 本组件使用的数据仓储
   * @param limiter 传入的 AccountAttemptLimiter 类型参数 limiter
   */
  public AccountService(AccountRepository repository, AccountAttemptLimiter limiter) {
    this.repository = repository;
    this.limiter = limiter;
    encoder =
        new DelegatingPasswordEncoder(
            "pbkdf2-sha256-600k",
            Map.of(
                "pbkdf2-sha256-600k",
                new Pbkdf2PasswordEncoder(
                    "",
                    16,
                    600000,
                    Pbkdf2PasswordEncoder.SecretKeyFactoryAlgorithm.PBKDF2WithHmacSHA256)));
    dummy = encoder.encode(UUID.randomUUID().toString());
  }

  /**
   * 处理 账户Service 中的 邮箱 操作。
   *
   * @param value 要检查、转换或保存的输入值
   * @return 本次操作得到的 String
   */
  private String email(String value) {
    String email = value == null ? "" : value.strip().toLowerCase(Locale.ROOT);
    if (email.length() > 254 || !email.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+"))
      throw invalid("请输入有效邮箱");
    return email;
  }

  /**
   * 处理 账户Service 中的 name 操作。
   *
   * @param value 要检查、转换或保存的输入值
   * @return 本次操作得到的 String
   */
  private String name(String value) {
    String name = value == null ? "" : value.strip();
    int count = name.codePointCount(0, name.length());
    if (count < 1 || count > 24 || name.codePoints().anyMatch(Character::isISOControl))
      throw invalid("昵称须为 1–24 个字符");
    return name;
  }

  /**
   * 处理 账户Service 中的 密码 操作。
   *
   * @param value 要检查、转换或保存的输入值
   */
  private void password(String value) {
    if (value == null
        || value.codePointCount(0, value.length()) < 12
        || value.codePointCount(0, value.length()) > 128) throw invalid("密码须为 12–128 个字符");
  }

  /**
   * register。
   *
   * <p>调用仓储的 insert 方法取得处理结果。
   *
   * @param value 要检查、转换或保存的输入值
   * @param ip 请求来源 IP，用于本操作的访问判断或计数
   * @return 本次操作得到的 User
   */
  public User register(Register value, String ip) {
    if (value == null) throw invalid("请输入注册资料");
    limiter.check("register:" + ip, 10, true);
    String email = email(value.email()), name = name(value.displayName());
    password(value.password());
    return repository.insert(email, name, encoder.encode(value.password())).user();
  }

  /**
   * 按来源地址与邮箱计数；未找到邮箱也完成散列比对，失败统一报告、成功清零失败次数。
   *
   * @param value 要检查、转换或保存的输入值
   * @param ip 请求来源 IP，用于本操作的访问判断或计数
   * @return 本次操作得到的 Row
   */
  public Row login(Login value, String ip) {
    if (value == null) throw invalid("请输入邮箱与密码");
    String email = email(value.email()), key = "login:" + ip + ":" + email;
    limiter.check(key, 5, false);
    // 邮箱不存在时也走一次散列比对，并统一返回登录失败，避免把邮箱是否已注册直接暴露给调用方。
    var row = repository.findEmail(email);
    String password = value.password();
    boolean valid =
        password != null
            && password.length() <= 512
            && encoder.matches(password, row.map(Row::hash).orElse(dummy));
    if (!valid || row.isEmpty()) {
      limiter.check(key, 5, true);
      throw new ApiException(401, "ACCOUNT_BAD_CREDENTIALS", "邮箱或密码不正确");
    }
    limiter.clear(key);
    return row.get();
  }

  /**
   * 通过仓储的 findId 方法处理当前状态请求。
   *
   * @param identity 本次处理使用的身份
   * @return 本次操作得到的 Row
   */
  public Row current(Identity identity) {
    // 会话保存的是账户 ID 和凭据版本。数据库版本变化后，旧会话不能继续使用。
    var row = repository.findId(identity.id());
    return row.filter(r -> r.version() == identity.version()).orElse(null);
  }

  /**
   * 通过仓储的 rename 方法处理profile请求。
   *
   * @param identity 本次处理使用的身份
   * @param value 要检查、转换或保存的输入值
   * @return 本次操作得到的 User
   */
  public User profile(Identity identity, Profile value) {
    if (value == null) throw invalid("请输入昵称");
    return repository.rename(identity.id(), name(value.displayName()));
  }

  /**
   * 校验当前密码和凭据版本，用旧版本作条件写入新散列，避免并发改密互相覆盖。
   *
   * @param identity 本次处理使用的身份
   * @param value 要检查、转换或保存的输入值
   * @param ip 请求来源 IP，用于本操作的访问判断或计数
   */
  public void changePassword(Identity identity, Password value, String ip) {
    if (value == null) throw invalid("请输入当前密码和新密码");
    String key = "password:" + ip + ":" + identity.id();
    limiter.check(key, 5, false);
    password(value.newPassword());
    var row = current(identity);
    if (row == null) throw new ApiException(401, "ACCOUNT_LOGIN_REQUIRED", "请重新登录账户");
    if (value.currentPassword() == null
        || value.currentPassword().length() > 512
        || !encoder.matches(value.currentPassword(), row.hash())
        || value.currentPassword().equals(value.newPassword())) {
      limiter.check(key, 5, true);
      throw new ApiException(400, "ACCOUNT_PASSWORD_REJECTED", "当前密码不正确，或新密码与当前密码相同");
    }
    // 带旧版本更新密码；两个请求撞在一起时，后到的更新不能覆盖前一次结果。
    if (!repository.password(row, encoder.encode(value.newPassword())))
      throw new ApiException(409, "ACCOUNT_CREDENTIALS_CHANGED", "密码已变更，请重新登录");
    limiter.clear(key);
  }

  /**
   * 计算或读取无效，供本类的调用方使用。
   *
   * @param message 本次阅读或处理的消息
   * @return 本次操作得到的 ApiException
   */
  private ApiException invalid(String message) {
    return new ApiException(400, "ACCOUNT_INVALID_INPUT", message);
  }
}
