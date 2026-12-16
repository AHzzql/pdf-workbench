package cn.edu.pdfworkbench.tasks;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 承载 任务Retention配置 的结构化数据，字段由构造参数定义。
 */
@Component
public record TaskRetentionSettings(
    @Value("${tasks.retention.published-outbox-days:7}") int publishedOutboxDays,
    @Value("${tasks.retention.terminal-task-days:30}") int terminalTaskDays,
    @Value("${tasks.retention.dead-letter-days:30}") int deadLetterDays) {
  /**
   * 构造 TaskRetentionSettings，保存该组件运行时使用的依赖或初始参数。
   *
   * @param publishedOutboxDays 本次处理使用的published发件箱Days
   * @param terminalTaskDays 本次处理使用的终态任务Days
   * @param deadLetterDays 本次处理使用的死信信件Days
   */
  public TaskRetentionSettings {
    if (publishedOutboxDays < 1
        || publishedOutboxDays > 3650
        || terminalTaskDays < 1
        || terminalTaskDays > 3650
        || deadLetterDays < 1
        || deadLetterDays > 3650)
      throw new IllegalArgumentException("Invalid task retention period");
  }
}
