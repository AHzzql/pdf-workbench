package cn.edu.pdfworkbench.auth;

import cn.edu.pdfworkbench.exception.ApiException;
import java.util.List;
import org.apache.commons.codec.digest.DigestUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * 集中计算账户操作的尝试预算，使用共享存储避免多进程各自计数。
 */
@Component
public class AccountAttemptLimiter {
  private static final DefaultRedisScript<Long> CHECK =
      new DefaultRedisScript<>(
          """
          local count = tonumber(redis.call('GET', KEYS[1]) or '0')
          if count >= tonumber(ARGV[1]) then return 0 end
          if ARGV[2] == '1' then
            count = redis.call('INCR', KEYS[1])
            if count == 1 then redis.call('PEXPIRE', KEYS[1], 900000) end
          end
          return 1
          """,
          Long.class);
  private final StringRedisTemplate redis;
  private final String namespace;

  /**
   * 构造 AccountAttemptLimiter，保存该组件运行时使用的依赖或初始参数。
   *
   * @param redis 本次处理使用的Redis
   * @param namespace 任务或对象使用的命名空间，用来区分不同部署实例的数据
   */
  public AccountAttemptLimiter(
      StringRedisTemplate redis,
      @Value("${spring.session.redis.namespace:pdf-workbench:session:v1}") String namespace) {
    this.redis = redis;
    this.namespace = namespace;
  }

  /**
   * 计算或读取键，供本类的调用方使用。
   *
   * @param value 要检查、转换或保存的输入值
   * @return 本次操作得到的 String
   */
  private String key(String value) {
    return namespace + ":attempts:" + DigestUtils.sha256Hex(value);
  }

  /**
   * 通过缓存中的原子操作确认限额，只有 consume 为真才记录本次尝试。
   *
   * @param value 要检查、转换或保存的输入值
   * @param limit 本次操作允许的上限
   * @param consume 是否启用「consume」所对应的行为
   */
  public void check(String value, int limit, boolean consume) {
    try {
      Long result =
          redis.execute(CHECK, List.of(key(value)), Integer.toString(limit), consume ? "1" : "0");
      if (result == null)
        throw new ApiException(503, "ACCOUNT_LIMITER_UNAVAILABLE", "账户服务暂不可用，请稍后重试");
      if (result == 0)
        throw new ApiException(429, "ACCOUNT_TOO_MANY_ATTEMPTS", "操作过于频繁，请在 15 分钟后重试");
    } catch (DataAccessException e) {
      throw new ApiException(503, "ACCOUNT_LIMITER_UNAVAILABLE", "账户服务暂不可用，请稍后重试");
    }
  }

  /**
   * 处理 账户尝试Limiter 中的 clear 操作。
   *
   * @param value 要检查、转换或保存的输入值
   */
  public void clear(String value) {
    try {
      redis.delete(key(value));
    } catch (DataAccessException e) {
      /* 计数仍按原 TTL 到期，已完成的业务操作不回滚。 */
    }
  }
}
