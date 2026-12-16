package cn.edu.pdfworkbench.tasks;

import cn.edu.pdfworkbench.util.Identifiers;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.codec.digest.DigestUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 根据原始消息指纹归档重复失败的投递，不把消息原文写入数据库。
 */
@Component
public class TaskDeadLetters {
  private final JdbcTemplate jdbc;
  private final ObjectMapper json;
  private final TaskSettings settings;

  /**
   * 构造 TaskDeadLetters，保存该组件运行时使用的依赖或初始参数。
   *
   * @param jdbc 本次处理使用的数据库
   * @param json 用于对象与 JSON 相互转换的映射器
   * @param settings 当前组件的配置对象
   */
  public TaskDeadLetters(JdbcTemplate jdbc, ObjectMapper json, TaskSettings settings) {
    this.jdbc = jdbc;
    this.json = json;
    this.settings = settings;
  }

  /**
   * 按命名空间和消息摘要去重，保存可解析的标识和大小，不存消息正文。
   *
   * @param body 请求、响应或消息的正文
   */
  public void archive(byte[] body) {
    if (org.springframework.transaction.support.TransactionSynchronizationManager
        .isActualTransactionActive())
      throw new IllegalStateException("Dead letter acknowledgement requires a committed archive");
    // 按命名空间和原始字节的指纹去重；重复到达只刷新记录，不保存消息原文。
    String fingerprint = DigestUtils.sha256Hex(body);
    String task = null;
    Long version = null;
    try {
      if (body.length > 256) throw new IllegalArgumentException();
      var value = json.readTree(body);
      if (value == null
          || !value.isObject()
          || value.size() != 2
          || !value.path("taskId").isTextual()
          || !value.path("version").isIntegralNumber()
          || !value.path("version").canConvertToLong()
          || value.path("version").longValue() < 1) throw new IllegalArgumentException();
      Identifiers.requireUuid(value.path("taskId").textValue());
      task = value.path("taskId").textValue();
      version = value.path("version").longValue();
    } catch (java.io.IOException | RuntimeException e) {
      /* Invalid payloads retain only their fingerprint and size. */
    }
    jdbc.update(
        "INSERT INTO task_dead_letters(namespace,fingerprint,body_bytes,task_id,dispatch_version) VALUES(?,?,?,?::uuid,?)"
            + " ON CONFLICT(namespace,fingerprint) DO UPDATE SET last_seen=clock_timestamp()",
        settings.namespace(),
        fingerprint,
        body.length,
        task,
        version);
  }
}
