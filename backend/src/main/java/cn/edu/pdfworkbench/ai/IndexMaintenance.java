package cn.edu.pdfworkbench.ai;

import cn.edu.pdfworkbench.ai.ElasticsearchIndex.Generation;
import cn.edu.pdfworkbench.tasks.TaskSettings;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Reconciles disposable search generations against authoritative document pointers. */
@Component
public final class IndexMaintenance implements SmartLifecycle {
  private static final org.slf4j.Logger log =
      org.slf4j.LoggerFactory.getLogger(IndexMaintenance.class);
  private final JdbcTemplate database;
  private final ElasticsearchIndex index;
  private final TaskSettings tasks;
  private final int graceSeconds;
  private final TransactionTemplate transactions;
  private final ScheduledExecutorService timer =
      Executors.newSingleThreadScheduledExecutor(
          Thread.ofPlatform().name("index-generation-cleanup").daemon(true).factory());
  private Map<String, String> cursor = Map.of();
  private volatile boolean running;

  /**
   * 构造 IndexMaintenance，保存该组件运行时使用的依赖或初始参数。
   *
   * @param database 传入的 JdbcTemplate 类型参数 database
   * @param index 目标索引或元素位置
   * @param tasks 本次处理使用的任务
   * @param graceSeconds 用于grace秒的时间值，单位见参数名
   */
  public IndexMaintenance(
      JdbcTemplate database,
      ElasticsearchIndex index,
      TaskSettings tasks,
      @Value("${search.cleanup-grace-seconds:600}") int graceSeconds) {
    if (graceSeconds < 60 || graceSeconds > 86400)
      throw new IllegalArgumentException("Invalid index cleanup grace");
    this.database = database;
    this.index = index;
    this.tasks = tasks;
    this.graceSeconds = graceSeconds;
    transactions =
        new TransactionTemplate(
            new org.springframework.jdbc.datasource.DataSourceTransactionManager(
                Objects.requireNonNull(database.getDataSource())));
  }

  /**
   * 先登记疑似孤立代次；宽限期后重新加锁，仍未被使用才删除。
   */
  public synchronized void sweep() {
    // 孤立索引代次先登记，宽限期后再确认，避免误删已发布或仍在构建的数据。
    var page = index.generations(cursor, 32);
    for (var generation : page.items())
      transactions.executeWithoutResult(status -> {
        if (protectedOrLocked(generation)) {
          forget(generation);
        } else {
          database.update(
              "INSERT INTO index_gc_candidates(workspace_id,document_id,generation)"
                  + " VALUES(?::uuid,?::uuid,?::uuid) ON CONFLICT DO NOTHING",
              generation.workspace(),
              generation.document(),
              generation.generation());
        }
      });
    cursor = page.items().isEmpty() ? Map.of() : page.after();
    var due =
        database.query(
            "SELECT workspace_id::text,document_id::text,generation::text"
                + " FROM index_gc_candidates WHERE observed_at < clock_timestamp()-make_interval(secs=>?)"
                + " ORDER BY observed_at,workspace_id,document_id,generation LIMIT 8",
            (row, n) -> new Generation(row.getString(1), row.getString(2), row.getString(3)),
            graceSeconds);
    for (var generation : due)
      transactions.executeWithoutResult(status -> {
        if (protectedOrLocked(generation)) return;
        var claimed =
            database.queryForList(
                "SELECT 1 FROM index_gc_candidates"
                    + " WHERE workspace_id=?::uuid AND document_id=?::uuid AND generation=?::uuid"
                    + " AND observed_at<clock_timestamp()-make_interval(secs=>?) FOR UPDATE SKIP LOCKED",
                Integer.class,
                generation.workspace(),
                generation.document(),
                generation.generation(),
                graceSeconds);
        if (claimed.isEmpty()) return;
        index.delete(generation.workspace(), generation.document(), generation.generation());
        forget(generation);
      });
  }

  /**
   * 保留已发布或有效租约保护的代次；文档行被其他事务锁住时暂缓清理。
   *
   * @param generation 索引或存储对象的代次标识
   * @return 布尔判断结果；true 表示当前条件成立
   */
  private boolean protectedOrLocked(Generation generation) {
    var rows =
        database.query(
            "SELECT index_generation::text,index_build_token::text,"
                + " COALESCE(index_lease_until>clock_timestamp(),false) FROM ai_documents"
                + " WHERE workspace_id=?::uuid AND id=?::uuid FOR UPDATE SKIP LOCKED",
            (row, n) ->
                generation.generation().equals(row.getString(1))
                    || (generation.generation().equals(row.getString(2)) && row.getBoolean(3)),
            generation.workspace(),
            generation.document());
    if (!rows.isEmpty()) return rows.getFirst();
    return Boolean.TRUE.equals(
        database.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM ai_documents"
                + " WHERE workspace_id=?::uuid AND id=?::uuid)",
            Boolean.class,
            generation.workspace(),
            generation.document()));
  }

  /**
   * 处理 索引清理维护 中的 forget 操作。
   *
   * @param generation 索引或存储对象的代次标识
   */
  private void forget(Generation generation) {
    database.update(
        "DELETE FROM index_gc_candidates WHERE workspace_id=?::uuid AND document_id=?::uuid"
            + " AND generation=?::uuid",
        generation.workspace(),
        generation.document(),
        generation.generation());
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
   * 仅在负责消费任务的进程开启定期回收。
   */
  @Override
  public void start() {
    running = true;
    if (tasks.consumes())
      timer.scheduleWithFixedDelay(
          () -> {
            try {
              sweep();
            } catch (Exception e) {
              if (running) log.warn("Search generation cleanup pending");
            }
          },
          60,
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
