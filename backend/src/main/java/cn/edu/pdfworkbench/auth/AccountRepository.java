package cn.edu.pdfworkbench.auth;

import static cn.edu.pdfworkbench.auth.AccountTypes.*;

import cn.edu.pdfworkbench.exception.ApiException;
import java.util.*;
import org.springframework.dao.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * 在数据库中维护邮箱账户及凭据版本，供登录、会话核验与修改资料使用。
 */
@Repository
public class AccountRepository {
  private final JdbcTemplate database;

  /**
   * 构造 AccountRepository，保存该组件运行时使用的依赖或初始参数。
   *
   * @param database 传入的 JdbcTemplate 类型参数 database
   */
  public AccountRepository(JdbcTemplate database) {
    this.database = database;
  }

  /**
   * 查找邮箱。
   *
   * @param email 本次处理使用的邮箱
   * @return 找到的值；没有匹配项时返回空 Optional
   */
  public Optional<Row> findEmail(String email) {
    return query("email", email);
  }

  /**
   * 查找Id。
   *
   * @param id 当前资源的唯一标识
   * @return 找到的值；没有匹配项时返回空 Optional
   */
  public Optional<Row> findId(String id) {
    return query("id", id);
  }

  /**
   * 查询。
   *
   * @param column 本次处理使用的列
   * @param value 要检查、转换或保存的输入值
   * @return 找到的值；没有匹配项时返回空 Optional
   */
  private Optional<Row> query(String column, String value) {
    try {
      return database
          .query(
              "SELECT id,email,display_name,password_hash,credential_version FROM accounts WHERE "
                  + column
                  + (column.equals("id") ? "=?::uuid" : "=?"),
              (r, n) ->
                  new Row(
                      r.getString("id"),
                      r.getString("email"),
                      r.getString("display_name"),
                      r.getString("password_hash"),
                      r.getLong("credential_version")),
              value)
          .stream()
          .findFirst();
    } catch (DataAccessException e) {
      throw unavailable();
    }
  }

  /**
   * 处理 账户Repository 中的 insert 操作。
   *
   * @param email 本次处理使用的邮箱
   * @param name 传入的 String 类型参数 name
   * @param hash 本次处理使用的摘要
   * @return 本次操作得到的 Row
   */
  public Row insert(String email, String name, String hash) {
    var row = new Row(UUID.randomUUID().toString(), email, name, hash, 1);
    try {
      database.update(
          "INSERT INTO accounts(id,email,display_name,password_hash,credential_version) VALUES(?::uuid,?,?,?,?)",
          row.id(),
          email,
          name,
          hash,
          1);
      return row;
    } catch (DuplicateKeyException e) {
      throw new ApiException(409, "ACCOUNT_EMAIL_UNAVAILABLE", "该邮箱暂不可用于注册");
    } catch (DataAccessException e) {
      throw unavailable();
    }
  }

  /**
   * 处理 账户Repository 中的 rename 操作。
   *
   * @param id 当前资源的唯一标识
   * @param name 传入的 String 类型参数 name
   * @return 本次操作得到的 User
   */
  public User rename(String id, String name) {
    try {
      database.update("UPDATE accounts SET display_name=? WHERE id=?::uuid", name, id);
      return findId(id).orElseThrow().user();
    } catch (DataAccessException e) {
      throw unavailable();
    }
  }

  /**
   * 处理 账户Repository 中的 密码 操作。
   *
   * @param row 本次处理使用的行
   * @param hash 本次处理使用的摘要
   * @return 布尔判断结果；true 表示当前条件成立
   */
  public boolean password(Row row, String hash) {
    try {
      return database.update(
              "UPDATE accounts SET password_hash=?,credential_version=credential_version+1"
                  + " WHERE id=?::uuid AND credential_version=?",
              hash,
              row.id(),
              row.version())
          == 1;
    } catch (DataAccessException e) {
      throw unavailable();
    }
  }

  /**
   * 计算或读取unavailable，供本类的调用方使用。
   *
   * @return 本次操作得到的 ApiException
   */
  private ApiException unavailable() {
    return new ApiException(503, "ACCOUNT_STORAGE_UNAVAILABLE", "账户服务暂不可用，请稍后重试");
  }
}
