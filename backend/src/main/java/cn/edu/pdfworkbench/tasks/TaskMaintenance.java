package cn.edu.pdfworkbench.tasks;

import java.util.concurrent.*;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * 补偿失败清理任务并清除超过保留期的历史记录。
 */
@Component
public final class TaskMaintenance implements SmartLifecycle {
  private static final org.slf4j.Logger log =
      org.slf4j.LoggerFactory.getLogger(TaskMaintenance.class);
  private final TaskStore store;
  private final TaskSettings settings;
  private final TaskRetentionSettings retention;
  private final ScheduledExecutorService timer =
      Executors.newSingleThreadScheduledExecutor(
          Thread.ofPlatform().name("task-cleanup-reconciliation").daemon(true).factory());
  private volatile boolean running;

  /**
   * 构造 TaskMaintenance，保存该组件运行时使用的依赖或初始参数。
   *
   * @param store 传入的 TaskStore 类型参数 store
   * @param settings 当前组件的配置对象
   * @param retention 传入的 TaskRetentionSettings 类型参数 retention
   */
  public TaskMaintenance(TaskStore store, TaskSettings settings, TaskRetentionSettings retention) {
    this.store = store;
    this.settings = settings;
    this.retention = retention;
  }

  /**
   * 判断Running。
   *
   * @return 条件满足时为 true，否则为 false
   */
  @Override
  public boolean isRunning() {
    return running;
  }

  /**
   * 仅在启用消费的进程安排维护，分别重排失败清理任务与清除过期历史。
   */
  @Override
  public void start() {
    running = true;
    if (settings.consumes())
      timer.scheduleWithFixedDelay(
          () -> {
            // 仅重排符合条件的失败清理任务，不新建任务；实际清理仍由消费者执行。
            try {
              store.reconcileCleanup();
            } catch (Exception e) {
              if (running) log.warn("Document cleanup reconciliation pending");
            }
            try {
              store.pruneHistory(retention);
            } catch (Exception e) {
              if (running) log.warn("Task history retention pending");
            }
          },
          1,
          60,
          TimeUnit.SECONDS);
  }

  /**
   * 停止。
   */
  @Override
  public void stop() {
    running = false;
    timer.shutdownNow();
  }
}
