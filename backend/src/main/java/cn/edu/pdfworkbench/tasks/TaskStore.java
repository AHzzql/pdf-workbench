package cn.edu.pdfworkbench.tasks;

import cn.edu.pdfworkbench.util.Identifiers;
import cn.edu.pdfworkbench.exception.ApiException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 数据库负责保存任务的真实状态；投递版本区分消息批次，执行令牌防止过期执行者写回。
 */
@Repository
public class TaskStore {
    /**
     * 定义生成、索引和清理任务以及各自使用的消息路由。
     */
    public enum Kind {
        GENERATE("reading"), INDEX("index"), CLEAN("cleanup");

        public final String route;

        /**
         * 构造 Kind，保存该组件运行时使用的依赖或初始参数。
         *
         * @param route 本次任务使用的消息路由名
         */
        Kind(String route) {
            this.route = route;
        }
    }

    /**
     * 记录任务领取时的执行快照，写回时仍需复核数据库中的执行代次和租约。
     */
    public record Task(String id, String workspace, Kind kind, String target, String document,
            String conversation, String state, int attempt, long fence, long version, String stage) {
        /**
         * 计算或读取终态，供本类的调用方使用。
         *
         * @return 布尔判断结果；true 表示当前条件成立
         */
        public boolean terminal() {
            return Set.of("SUCCEEDED", "FAILED", "CANCELLED").contains(state);
        }
    }

    /**
     * 待发布通知的快照；它的发送租约独立于任务的执行租约。
     */
    public record Event(long id, String task, long version, String route, String lease, int attempts) {
    }

    /**
     * 表示当前执行者已无权提交，调用方应丢弃旧结果而不是标记新一轮任务失败。
     */
    public static class LeaseLost extends RuntimeException {
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final TaskSettings settings;

    /**
     * 构造 TaskStore，保存该组件运行时使用的依赖或初始参数。
     *
     * @param jdbc 本次处理使用的数据库
     * @param settings 当前组件的配置对象
     */
    public TaskStore(JdbcTemplate jdbc, TaskSettings settings) {
        this.jdbc = jdbc;
        this.settings = settings;
        transactions = new TransactionTemplate(
                new DataSourceTransactionManager(Objects.requireNonNull(jdbc.getDataSource())));
    }

    /**
     * 计算或读取行，供本类的调用方使用。
     *
     * @param r 传入的 ResultSet 类型参数 r
     * @param n 传入的 int 类型参数 n
     * @return 本次操作得到的 Task
     * @throws SQLException 数据库访问或语句执行失败
     */
    private Task row(ResultSet r, int n) throws SQLException {
        return new Task(r.getString("id"), r.getString("workspace_id"), Kind.valueOf(r.getString("kind")),
                r.getString("target_id"), r.getString("document_id"), r.getString("conversation_id"),
                r.getString("state"), r.getInt("attempt"), r.getLong("fence"), r.getLong("dispatch_version"),
                r.getString("stage"));
    }

    /**
     * 在事务里获取提交锁，把去重、容量判断和入队串行化。
     *
     * @param <T> 此声明中使用的泛型类型参数
     * @param work 由本方法按约定调用的work回调
     * @return 本次操作得到的 T
     */
    public <T> T submission(Supplier<T> work) {
        return transactions.execute(status -> {
            jdbc.execute("SET LOCAL lock_timeout='3s'");
            jdbc.queryForObject("SELECT pg_advisory_xact_lock(736281940)", Object.class);
            return work.get();
        });
    }

    /**
     * 复用符合条件的已有任务；新任务通过容量检查后与首条投递事件一起写入。
     *
     * @param workspace 要访问的工作区；用于限制查询或写入范围
     * @param kind 传入的 Kind 类型参数 kind
     * @param target 输出目标
     * @param document 待处理的文档或文档标识
     * @param conversation 本次处理使用的对话
     * @return 本次操作得到的 Task
     */
    public Task enqueue(String workspace, Kind kind, String target, String document, String conversation) {
        Identifiers.requireUuid(workspace);
        Identifiers.requireUuid(target);
        Identifiers.requireUuid(document);
        if (conversation != null)
            Identifiers.requireUuid(conversation);
        return submission(() -> {
            var previous = jdbc.query(
                    "SELECT * FROM work_tasks WHERE workspace_id=?::uuid AND kind=? AND target_id=?::uuid"
                            + (kind == Kind.GENERATE ? "" : " AND state IN ('QUEUED','RUNNING','RETRY')"),
                    this::row, workspace, kind.name(), target);
            if (!previous.isEmpty())
                return previous.getFirst();
            if (jdbc.queryForObject(
                    "SELECT COUNT(*) FROM work_tasks WHERE kind=? AND state IN ('QUEUED','RUNNING','RETRY')",
                    Integer.class, kind.name()) >= settings.maxPending()
                    || jdbc.queryForObject("SELECT COUNT(*) FROM task_outbox WHERE published_at IS NULL",
                            Integer.class) >= settings.maxPending() * 3 * (settings.maxAttempts() + 1))
                throw new ApiException(429, "TASK_CAPACITY", "任务队列已满，请稍后重试");
            if (kind == Kind.GENERATE && (busy(workspace, conversation) || jdbc.queryForObject(
                    "SELECT COUNT(*) FROM work_tasks WHERE workspace_id=?::uuid AND kind='GENERATE' AND state IN ('QUEUED','RUNNING','RETRY')",
                    Integer.class, workspace) >= 2))
                throw new ApiException(429, "AI_BUSY", "生成任务已满，或当前会话正在生成");
            String id = UUID.randomUUID().toString();
            jdbc.update(
                    "INSERT INTO work_tasks(id,workspace_id,kind,target_id,document_id,conversation_id,state) VALUES(?::uuid,?::uuid,?,?::uuid,?::uuid,?::uuid,'QUEUED')",
                    id, workspace, kind.name(), target, document, conversation);
            event(id, 1, kind.route);
            return get(id);
        });
    }

    /**
     * 按任务标识读取数据库中的最新状态；不存在则返回 null。
     *
     * @param id 当前资源的唯一标识
     * @return 本次操作得到的 Task
     */
    public Task get(String id) {
        return jdbc.query("SELECT * FROM work_tasks WHERE id=?::uuid", this::row, id).stream().findFirst().orElse(null);
    }

    /**
     * 按工作区和消息标识查找生成任务，包含已结束任务；不存在则返回 null。
     *
     * @param workspace 要访问的工作区；用于限制查询或写入范围
     * @param target 输出目标
     * @return 本次操作得到的 Task
     */
    public Task forMessage(String workspace, String target) {
        return jdbc
                .query("SELECT * FROM work_tasks WHERE workspace_id=?::uuid AND kind='GENERATE' AND target_id=?::uuid",
                        this::row, workspace, target)
                .stream().findFirst().orElse(null);
    }

    /**
     * 检查该会话是否还有排队、执行中或等待重试的生成任务。
     *
     * @param workspace 要访问的工作区；用于限制查询或写入范围
     * @param conversation 本次处理使用的对话
     * @return 布尔判断结果；true 表示当前条件成立
     */
    public boolean busy(String workspace, String conversation) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM work_tasks WHERE workspace_id=?::uuid AND conversation_id=?::uuid"
                        + " AND kind='GENERATE' AND state IN ('QUEUED','RUNNING','RETRY'))",
                Boolean.class, workspace, conversation));
    }

    /**
     * 只认领版本、路由、执行时间和截止时间都匹配的任务；成功后递增执行次数和代次。
     *
     * @param id 当前资源的唯一标识
     * @param version 待校验或写入的版本
     * @param route 本次任务使用的消息路由名
     * @return 处理得到的 Task；没有可用结果时返回 null
     */
    public Task claim(String id, long version, String route) {
        return transactions.execute(status -> {
            var candidates = jdbc.query(
                    "SELECT * FROM work_tasks WHERE id=?::uuid AND dispatch_version=? AND state IN ('QUEUED','RETRY')"
                            + " AND available_at<=clock_timestamp() AND (deadline IS NULL OR deadline>clock_timestamp()) FOR UPDATE SKIP LOCKED",
                    this::row, id, version);
            if (candidates.isEmpty())
                return null;
            var task = candidates.getFirst();
            if (!task.kind().route.equals(route))
                return null;
            jdbc.update(
                    "UPDATE work_tasks SET state='RUNNING',attempt=attempt+1,fence=fence+1,lease_until=clock_timestamp()+make_interval(secs=>?),"
                            + " deadline=COALESCE(deadline,clock_timestamp()+make_interval(secs=>?)),stage='处理中',updated_at=clock_timestamp() WHERE id=?::uuid",
                    settings.leaseSeconds(), settings.timeoutSeconds(), id);
            return get(id);
        });
    }

    /**
     * 仅为代次匹配、仍在有效期内的执行者续租，并限制在总截止时间之内。
     *
     * @param task 本次执行的任务及其状态信息
     * @return 布尔判断结果；true 表示当前条件成立
     */
    public boolean heartbeat(Task task) {
        return jdbc.update(
                "UPDATE work_tasks SET lease_until=LEAST(deadline,clock_timestamp()+make_interval(secs=>?)),updated_at=clock_timestamp()"
                        + " WHERE id=?::uuid AND fence=? AND state='RUNNING' AND lease_until>clock_timestamp() AND deadline>clock_timestamp()",
                settings.leaseSeconds(), task.id(), task.fence()) == 1;
    }

    /**
     * 只读检查任务状态、执行代次、租约与截止时间，不能代替提交时的加锁校验。
     *
     * @param task 本次执行的任务及其状态信息
     * @return 布尔判断结果；true 表示当前条件成立
     */
    public boolean active(Task task) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM work_tasks WHERE id=?::uuid AND fence=? AND state='RUNNING'"
                        + " AND lease_until>clock_timestamp() AND deadline>clock_timestamp())",
                Boolean.class, task.id(), task.fence()));
    }

    /**
     * 先锁任务行并核对代次、租约和截止时间，再在同一事务中执行回调。
     *
     * @param <T> 此声明中使用的泛型类型参数
     * @param task 本次执行的任务及其状态信息
     * @param work 由本方法按约定调用的work回调
     * @return 本次操作得到的 T
     */
    public <T> T fenced(Task task, Supplier<T> work) {
        return transactions.execute(status -> {
            if (jdbc.query(
                    "SELECT id FROM work_tasks WHERE id=?::uuid AND fence=? AND state='RUNNING' AND lease_until>clock_timestamp()"
                            + " AND deadline>clock_timestamp() FOR UPDATE",
                    (r, n) -> r.getString(1), task.id(), task.fence()).isEmpty())
                throw new LeaseLost();
            return work.get();
        });
    }

    /**
     * 在有效租约下更新进度说明，按长度上限保留可展示的前缀。
     *
     * @param task 本次执行的任务及其状态信息
     * @param stage 本次处理使用的阶段
     */
    public void stage(Task task, String stage) {
        fenced(task, () -> {
            jdbc.update("UPDATE work_tasks SET stage=? WHERE id=?::uuid",
                    stage.substring(0, Math.min(stage.length(), 96)), task.id());
            return null;
        });
    }

    /**
     * 在租约保护的事务中写入业务结果，再标记成功并清租约；写入异常则回滚。
     *
     * @param task 本次执行的任务及其状态信息
     * @param result 由本方法按约定调用的结果回调
     */
    public void succeed(Task task, Runnable result) {
        fenced(task, () -> {
            result.run();
            jdbc.update(
                    "UPDATE work_tasks SET state='SUCCEEDED',lease_until=NULL,stage='已完成',updated_at=clock_timestamp() WHERE id=?::uuid",
                    task.id());
            return null;
        });
    }

    /**
     * 重新核对租约和任务快照，按异常性质、执行次数与总截止时间决定是否重试。
     *
     * @param task 本次执行的任务及其状态信息
     * @param code 传入的 String 类型参数 code
     * @param message 本次阅读或处理的消息
     * @param retryable 此类故障是否允许进一步尝试，实际是否重试仍取决于任务预算
     */
    public void fail(Task task, String code, String message, boolean retryable) {
        fenced(task, () -> {
            transition(get(task.id()), code, message, retryable);
            return null;
        });
    }

    /**
     * 可重试时递增投递版本并退避；否则标记失败并登记死信，生成任务还会同步消息状态。
     *
     * @param task 本次执行的任务及其状态信息
     * @param code 传入的 String 类型参数 code
     * @param message 本次阅读或处理的消息
     * @param retryable 此类故障是否允许进一步尝试，实际是否重试仍取决于任务预算
     */
    private void transition(Task task, String code, String message, boolean retryable) {
        boolean expired = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT deadline<=clock_timestamp() FROM work_tasks WHERE id=?::uuid", Boolean.class, task.id()));
        boolean retry = retryable && !expired && task.attempt() < settings.maxAttempts();
        long version = task.version() + (retry ? 1 : 0);
        jdbc.update(
                "UPDATE work_tasks SET state=?,lease_until=NULL,dispatch_version=?,available_at=clock_timestamp()+make_interval(secs=>?),"
                        + " stage=?,error_code=?,updated_at=clock_timestamp() WHERE id=?::uuid",
                retry ? "RETRY" : "FAILED", version, retry ? Math.min(30, 1 << Math.min(task.attempt(), 5)) : 0,
                retry ? "等待重试" : "任务失败", code, task.id());
        messageStatus(task, retry ? "RUNNING" : "FAILED", retry ? "正在重试" : message, retry);
        event(task.id(), version, retry ? task.kind().route : "dead");
    }

    /**
     * 只更新生成任务对应的消息；重试清除旧正文，取消或失败保留已生成的内容。
     *
     * @param task 本次执行的任务及其状态信息
     * @param state 传入的 String 类型参数 state
     * @param error 本次捕获或需要传递的错误
     * @param reset 是否启用「reset」所对应的行为
     */
    private void messageStatus(Task task, String state, String error, boolean reset) {
        if (task.kind() != Kind.GENERATE)
            return;
        jdbc.update(
                "UPDATE ai_messages SET payload=payload || jsonb_build_object('status',?::text,'error',?::text,'sequence',"
                        + " (payload->>'sequence')::bigint+1,'text',CASE WHEN ? THEN '' ELSE payload->>'text' END,'citations','[]'::jsonb)"
                        + " WHERE workspace_id=?::uuid AND id=?::uuid",
                state, error, reset, task.workspace(), task.target());
    }

    /**
     * 按工作区和消息标识锁定生成任务；存在时尝试取消。
     *
     * @param workspace 要访问的工作区；用于限制查询或写入范围
     * @param target 输出目标
     */
    public void cancelMessage(String workspace, String target) {
        submission(() -> {
            var tasks = jdbc.query(
                    "SELECT * FROM work_tasks WHERE workspace_id=?::uuid AND kind='GENERATE' AND target_id=?::uuid FOR UPDATE",
                    this::row, workspace, target);
            if (!tasks.isEmpty())
                cancel(tasks.getFirst());
            return null;
        });
    }

    /**
     * 跳过终态任务，对其他任务递增执行代次并撤销租约，阻止旧执行者提交。
     *
     * @param task 本次执行的任务及其状态信息
     */
    private void cancel(Task task) {
        if (task.terminal())
            return;
        jdbc.update(
                "UPDATE work_tasks SET state='CANCELLED',fence=fence+1,lease_until=NULL,stage='已停止',updated_at=clock_timestamp() WHERE id=?::uuid",
                task.id());
        messageStatus(task, "STOPPED", "", false);
    }

    /**
     * 取消文档相关的未完成生成和索引任务，保留清理任务以回收文件。
     *
     * @param workspace 要访问的工作区；用于限制查询或写入范围
     * @param document 待处理的文档或文档标识
     */
    public void cancelDocument(String workspace, String document) {
        jdbc.query("SELECT * FROM work_tasks WHERE workspace_id=?::uuid AND document_id=?::uuid AND kind<>'CLEAN'"
                + " AND state IN ('QUEUED','RUNNING','RETRY') FOR UPDATE", this::row, workspace, document)
                .forEach(this::cancel);
    }

    /**
     * 批量锁定租约或等待时间过期的任务，沿用失败处理决定重试或终止。
     *
     * @return 换算后的数值或位置；具体单位与参数保持一致
     */
    public int recoverExpired() {
        return transactions.execute(status -> {
            var tasks = jdbc.query("SELECT * FROM work_tasks WHERE (state='RUNNING' AND lease_until<=clock_timestamp())"
                    + " OR (state IN ('QUEUED','RETRY') AND deadline<=clock_timestamp()) ORDER BY updated_at LIMIT 32 FOR UPDATE SKIP LOCKED",
                    this::row);
            for (var task : tasks)
                transition(task, "TASK_LEASE_EXPIRED", "任务执行中断或超时", true);
            return tasks.size();
        });
    }

    /**
     * 补发已投递却长时间无人领取的现有版本，不增加执行次数。
     *
     * @return 换算后的数值或位置；具体单位与参数保持一致
     */
    public int recoverDeliveries() {
        return jdbc.update("WITH missing AS (SELECT e.id FROM task_outbox e JOIN work_tasks t ON t.id=e.task_id"
                + " WHERE t.state IN ('QUEUED','RETRY') AND t.dispatch_version=e.dispatch_version AND e.route<>'dead'"
                + " AND e.published_at<clock_timestamp()-interval '60 seconds' AND t.available_at<=clock_timestamp()"
                + " ORDER BY e.id LIMIT 32 FOR UPDATE OF e SKIP LOCKED)"
                + " UPDATE task_outbox SET published_at=NULL,available_at=clock_timestamp() WHERE id IN (SELECT id FROM missing)");
    }

    /**
     * 复核文档待删除、无会话引用且无活跃清理任务，重排符合条件的失败清理任务。
     *
     * @return 换算后的数值或位置；具体单位与参数保持一致
     */
    public int reconcileCleanup() {
        return submission(() -> {
            int pending = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM work_tasks WHERE kind='CLEAN' AND state IN ('QUEUED','RUNNING','RETRY')",
                    Integer.class);
            int outbox = jdbc.queryForObject("SELECT COUNT(*) FROM task_outbox WHERE published_at IS NULL",
                    Integer.class);
            int limit = Math.min(8, Math.min(settings.maxPending() - pending,
                    settings.maxPending() * 3 * (settings.maxAttempts() + 1) - outbox));
            if (limit <= 0)
                return 0;
            var candidates = jdbc.query("SELECT t.* FROM work_tasks t WHERE t.kind='CLEAN' AND t.state='FAILED'"
                    + " AND t.updated_at<clock_timestamp()-interval '15 minutes'"
                    + " AND EXISTS(SELECT 1 FROM ai_documents d WHERE d.workspace_id=t.workspace_id AND d.id=t.document_id AND d.payload->>'status'='DELETING')"
                    + " AND NOT EXISTS(SELECT 1 FROM ai_conversations c WHERE c.workspace_id=t.workspace_id AND c.doc_id=t.document_id)"
                    + " AND NOT EXISTS(SELECT 1 FROM work_tasks a WHERE a.workspace_id=t.workspace_id AND a.kind='CLEAN' AND a.document_id=t.document_id"
                    + " AND a.state IN ('QUEUED','RUNNING','RETRY')) ORDER BY t.updated_at,t.id LIMIT ? FOR UPDATE OF t SKIP LOCKED",
                    this::row, limit);
            int recovered = 0;
            for (var task : candidates) {
                // Match execution's task-before-document lock order; a busy document waits for
                // the next sweep.
                var documents = jdbc.query(
                        "SELECT id FROM ai_documents WHERE workspace_id=?::uuid AND id=?::uuid AND payload->>'status'='DELETING'"
                                + " FOR UPDATE SKIP LOCKED",
                        (r, n) -> r.getString(1), task.workspace(), task.document());
                if (documents.isEmpty() || jdbc.queryForObject(
                        "SELECT COUNT(*) FROM ai_conversations WHERE workspace_id=?::uuid AND doc_id=?::uuid",
                        Integer.class, task.workspace(), task.document()) != 0)
                    continue;
                if (Boolean.TRUE.equals(jdbc.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM work_tasks WHERE workspace_id=?::uuid AND kind='CLEAN'"
                                + " AND document_id=?::uuid AND state IN ('QUEUED','RUNNING','RETRY'))",
                        Boolean.class, task.workspace(), task.document())))
                    continue;
                jdbc.update(
                        "UPDATE work_tasks SET state='QUEUED',attempt=0,fence=fence+1,dispatch_version=dispatch_version+1,deadline=NULL,lease_until=NULL,"
                                + " available_at=clock_timestamp(),updated_at=clock_timestamp(),stage='等待清理',error_code='' WHERE id=?::uuid",
                        task.id());
                event(task.id(), task.version() + 1, Kind.CLEAN.route);
                recovered++;
            }
            return recovered;
        });
    }

    /**
     * 承载 Pruned 的结构化数据，字段由构造参数定义。
     */
    public record Pruned(int events, int tasks, int deadLetters) {
    }

    /**
     * 按保留期分批删除已发布事件、终态任务和死信，保留仍有关联工作需要处理的记录。
     *
     * @param retention 传入的 TaskRetentionSettings 类型参数 retention
     * @return 本次操作得到的 Pruned
     */
    public Pruned pruneHistory(TaskRetentionSettings retention) {
        int events = jdbc.update("WITH expired AS (SELECT e.id FROM task_outbox e JOIN work_tasks t ON t.id=e.task_id"
                + " WHERE e.published_at<clock_timestamp()-make_interval(days=>?) AND (e.lease_until IS NULL OR e.lease_until<=clock_timestamp())"
                + " AND NOT(t.state IN ('QUEUED','RUNNING','RETRY') AND t.dispatch_version=e.dispatch_version)"
                + " ORDER BY e.published_at,e.id LIMIT 128 FOR UPDATE OF e SKIP LOCKED)"
                + " DELETE FROM task_outbox WHERE id IN (SELECT id FROM expired)", retention.publishedOutboxDays());
        int tasks = jdbc.update(
                "WITH expired AS (SELECT t.id FROM work_tasks t WHERE t.state IN ('SUCCEEDED','FAILED','CANCELLED')"
                        + " AND t.updated_at<clock_timestamp()-make_interval(days=>?)"
                        + " AND NOT EXISTS(SELECT 1 FROM task_outbox e WHERE e.task_id=t.id)"
                        + " AND NOT EXISTS(SELECT 1 FROM ai_messages m WHERE m.workspace_id=t.workspace_id AND m.id=t.target_id AND m.payload->>'status'='RUNNING')"
                        + " AND NOT(t.kind='CLEAN' AND EXISTS(SELECT 1 FROM ai_documents d WHERE d.workspace_id=t.workspace_id AND d.id=t.document_id AND d.payload->>'status'='DELETING'))"
                        + " ORDER BY t.updated_at,t.id LIMIT 128 FOR UPDATE OF t SKIP LOCKED)"
                        + " DELETE FROM work_tasks WHERE id IN (SELECT id FROM expired)",
                retention.terminalTaskDays());
        int dead = jdbc.update("WITH expired AS (SELECT namespace,fingerprint FROM task_dead_letters WHERE namespace=?"
                + " AND last_seen<clock_timestamp()-make_interval(days=>?) ORDER BY last_seen,fingerprint LIMIT 128 FOR UPDATE SKIP LOCKED)"
                + " DELETE FROM task_dead_letters d USING expired e WHERE d.namespace=e.namespace AND d.fingerprint=e.fingerprint",
                settings.namespace(), retention.deadLetterDays());
        return new Pruned(events, tasks, dead);
    }

    /**
     * 按任务可执行时间登记待发事件，唯一键冲突时跳过重复登记。
     *
     * @param task 本次执行的任务及其状态信息
     * @param version 待校验或写入的版本
     * @param route 本次任务使用的消息路由名
     */
    private void event(String task, long version, String route) {
        jdbc.update(
                "INSERT INTO task_outbox(task_id,dispatch_version,route,available_at) SELECT id,?, ?,available_at FROM work_tasks WHERE id=?::uuid"
                        + " ON CONFLICT DO NOTHING",
                version, route, task);
    }

    /**
     * 按编号领取到期且无人占用的通知，为发送者分配短期租约。
     *
     * @return 本次操作得到的 Event
     */
    public Event nextEvent() {
        String lease = UUID.randomUUID().toString();
        return jdbc.query(
                "WITH candidate AS (SELECT id FROM task_outbox WHERE published_at IS NULL AND available_at<=clock_timestamp()"
                        + " AND (lease_until IS NULL OR lease_until<=clock_timestamp()) ORDER BY id LIMIT 1 FOR UPDATE SKIP LOCKED)"
                        + " UPDATE task_outbox SET lease_id=?::uuid,lease_until=clock_timestamp()+interval '15 seconds',attempts=attempts+1"
                        + " WHERE id=(SELECT id FROM candidate) RETURNING *",
                (r, n) -> new Event(r.getLong("id"), r.getString("task_id"), r.getLong("dispatch_version"),
                        r.getString("route"), r.getString("lease_id"), r.getInt("attempts")),
                lease).stream().findFirst().orElse(null);
    }

    /**
     * 仅当本次发送租约仍匹配时记录发布时间并释放占用。
     *
     * @param event 本次处理使用的事件
     */
    public void published(Event event) {
        jdbc.update(
                "UPDATE task_outbox SET published_at=clock_timestamp(),lease_id=NULL,lease_until=NULL WHERE id=? AND lease_id=?::uuid",
                event.id(), event.lease());
    }

    /**
     * 只释放本次发送持有的租约，按发送次数退避，不消耗业务执行预算。
     *
     * @param event 本次处理使用的事件
     */
    public void publishFailed(Event event) {
        jdbc.update(
                "UPDATE task_outbox SET lease_id=NULL,lease_until=NULL,available_at=clock_timestamp()+make_interval(secs=>?) WHERE id=? AND lease_id=?::uuid",
                Math.min(30, 1 << Math.min(event.attempts(), 5)), event.id(), event.lease());
    }
}
