package cn.edu.pdfworkbench;

import static org.junit.jupiter.api.Assertions.*;
import cn.edu.pdfworkbench.tasks.*;
import java.util.*;
import org.junit.jupiter.api.*;

/**
 * 覆盖 任务Retention 的预期行为、边界与失败分支。
 */
@Tag("compose")
class TaskRetentionTest {
  static final TestServices DATABASE=new TestServices();
  final TaskSettings settings=new TaskSettings("pdf-workbench.retention","web",30,128,3,900);
  final TaskStore store=new TaskStore(DATABASE.jdbc(),settings);
  final TaskRetentionSettings retention=new TaskRetentionSettings(7,30,30);
  /**
   * close，供相关断言复用。
   */
  @AfterAll static void close(){DATABASE.close();}
  /**
   * reset，供相关断言复用。
   */
  @AfterEach void reset(){DATABASE.jdbc().execute("TRUNCATE work_tasks,task_dead_letters CASCADE");}
  /**
   * enqueue，供相关断言复用。
   *
   * @param kind 传入的 TaskStore.Kind 类型参数 kind
   * @return 本次操作得到的 TaskStore.Task
   */
  TaskStore.Task enqueue(TaskStore.Kind kind) {
    String doc=UUID.randomUUID().toString();
    return store.enqueue(UUID.randomUUID().toString(),kind,doc,doc,kind==TaskStore.Kind.GENERATE?UUID.randomUUID().toString():null);
  }
  /**
   * age，供相关断言复用。
   *
   * @param task 本次执行的任务及其状态信息
   */
  void age(TaskStore.Task task) {
    DATABASE.jdbc().update("UPDATE work_tasks SET updated_at=clock_timestamp()-interval '31 days' WHERE id=?::uuid",task.id());
  }
  /**
   * 发布Old，供相关断言复用。
   *
   * @param task 本次执行的任务及其状态信息
   */
  void publishOld(TaskStore.Task task) {
    DATABASE.jdbc().update("UPDATE task_outbox SET published_at=clock_timestamp()-interval '8 days' WHERE task_id=?::uuid",task.id());
  }
  /**
   * finish，供相关断言复用。
   *
   * @param task 本次执行的任务及其状态信息
   */
  void finish(TaskStore.Task task){store.succeed(store.claim(task.id(),task.version(),task.kind().route),()->{});age(task);}
  /**
   * 数量，供相关断言复用。
   *
   * @param table 本次处理使用的表格
   * @return 计数结果；具体单位与参数保持一致
   */
  int count(String table){return DATABASE.jdbc().queryForObject("SELECT COUNT(*) FROM "+table,Integer.class);}

  /**
   * 验证「过期Published事件AreRemoved之前终态任务」场景的行为与断言。
   */
  @Test void expiredPublishedEventsAreRemovedBeforeTerminalTasks() {
    var task=enqueue(TaskStore.Kind.INDEX);finish(task);publishOld(task);
    var result=store.pruneHistory(retention);
    assertEquals(1,result.events());assertEquals(1,result.tasks());assertEquals(0,result.deadLetters());
    assertNull(store.get(task.id()));assertEquals(0,count("task_outbox"));
  }
  /**
   * 验证「待处理和RecentlyPublished事件ProtectTheirParent任务」场景的行为与断言。
   */
  @Test void pendingAndRecentlyPublishedEventsProtectTheirParentTasks() {
    var pending=enqueue(TaskStore.Kind.INDEX);finish(pending);
    var recent=enqueue(TaskStore.Kind.INDEX);finish(recent);
    DATABASE.jdbc().update("UPDATE task_outbox SET published_at=clock_timestamp() WHERE task_id=?::uuid",recent.id());
    var result=store.pruneHistory(retention);
    assertEquals(0,result.events());assertEquals(0,result.tasks());assertNotNull(store.get(pending.id()));assertNotNull(store.get(recent.id()));
  }
  /**
   * 验证「当前状态活跃投递和LivePublisher租约AreRetained」场景的行为与断言。
   */
  @Test void currentActiveDeliveryAndLivePublisherLeaseAreRetained() {
    var queued=enqueue(TaskStore.Kind.INDEX);publishOld(queued);age(queued);
    var running=enqueue(TaskStore.Kind.INDEX);store.claim(running.id(),1,"index");publishOld(running);age(running);
    var retry=enqueue(TaskStore.Kind.INDEX);store.fail(store.claim(retry.id(),1,"index"),"FIXTURE","retry",true);publishOld(retry);age(retry);
    var leased=enqueue(TaskStore.Kind.INDEX);finish(leased);publishOld(leased);
    DATABASE.jdbc().update("UPDATE task_outbox SET lease_id=?::uuid,lease_until=clock_timestamp()+interval '1 minute' WHERE task_id=?::uuid",UUID.randomUUID().toString(),leased.id());
    var result=store.pruneHistory(retention);
    assertEquals(1,result.events());assertEquals(0,result.tasks());
    assertEquals(1,DATABASE.jdbc().queryForObject("SELECT COUNT(*) FROM task_outbox WHERE task_id=?::uuid AND dispatch_version=2",Integer.class,retry.id()));
    for(var task:List.of(queued,running,retry,leased))assertNotNull(store.get(task.id()));
  }
  /**
   * 验证「清理Tombstone和Running消息Remain可恢复」场景的行为与断言。
   */
  @Test void cleanupTombstoneAndRunningMessageRemainRecoverable() {
    var clean=enqueue(TaskStore.Kind.CLEAN);store.fail(store.claim(clean.id(),1,"cleanup"),"FIXTURE","unavailable",false);age(clean);publishOld(clean);
    DATABASE.jdbc().update("INSERT INTO ai_documents(workspace_id,id,payload) VALUES(?::uuid,?::uuid,'{\"status\":\"DELETING\"}')",clean.workspace(),clean.document());
    var reading=enqueue(TaskStore.Kind.GENERATE);finish(reading);publishOld(reading);
    DATABASE.jdbc().update("INSERT INTO ai_documents(workspace_id,id,payload) VALUES(?::uuid,?::uuid,'{}')",reading.workspace(),reading.document());
    DATABASE.jdbc().update("INSERT INTO ai_conversations(workspace_id,id,doc_id,updated,payload) VALUES(?::uuid,?::uuid,?::uuid,1,'{}')",reading.workspace(),reading.conversation(),reading.document());
    DATABASE.jdbc().update("INSERT INTO ai_messages(workspace_id,id,conversation_id,created,payload) VALUES(?::uuid,?::uuid,?::uuid,1,'{\"status\":\"RUNNING\"}')",reading.workspace(),reading.target(),reading.conversation());
    assertEquals(0,store.pruneHistory(retention).tasks());
    assertNotNull(store.get(clean.id()));assertNotNull(store.get(reading.id()));
    DATABASE.jdbc().update("UPDATE ai_messages SET payload='{\"status\":\"COMPLETED\"}' WHERE workspace_id=?::uuid AND id=?::uuid",reading.workspace(),reading.target());
    assertEquals(1,store.pruneHistory(retention).tasks());
    assertNotNull(store.get(clean.id()));assertNull(store.get(reading.id()));
    assertEquals(1,DATABASE.jdbc().queryForObject("SELECT COUNT(*) FROM ai_messages WHERE workspace_id=?::uuid AND id=?::uuid",Integer.class,reading.workspace(),reading.target()));
  }
  /**
   * 验证「历史消息Deletion是有上限的和并发SweepsDo不DoubleDelete」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test void historyDeletionIsBoundedAndConcurrentSweepsDoNotDoubleDelete() throws Exception {
    DATABASE.jdbc().update("INSERT INTO work_tasks(id,workspace_id,kind,target_id,document_id,state,updated_at)"
        + " SELECT gen_random_uuid(),gen_random_uuid(),'INDEX',gen_random_uuid(),gen_random_uuid(),'SUCCEEDED',clock_timestamp()-interval '31 days' FROM generate_series(1,260)");
    var second=new TaskStore(DATABASE.jdbc(),settings);
    try(var pool=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
      var a=pool.submit(()->store.pruneHistory(retention));var b=pool.submit(()->second.pruneHistory(retention));
      int first=a.get(10,java.util.concurrent.TimeUnit.SECONDS).tasks(),next=b.get(10,java.util.concurrent.TimeUnit.SECONDS).tasks();
      assertEquals(128,first);assertEquals(128,next);assertEquals(4,count("work_tasks"));
    }
    assertEquals(4,store.pruneHistory(retention).tasks());assertEquals(0,count("work_tasks"));
  }
  /**
   * 验证「死信信件过期时间是命名空间Scoped和使用LastSeenTime」场景的行为与断言。
   */
  @Test void deadLetterExpiryIsNamespaceScopedAndUsesLastSeenTime() {
    String fingerprint="a".repeat(64);
    DATABASE.jdbc().update("INSERT INTO task_dead_letters(namespace,fingerprint,body_bytes,first_seen,last_seen) VALUES(?,?,1,clock_timestamp()-interval '31 days',clock_timestamp()-interval '31 days')",settings.namespace(),fingerprint);
    DATABASE.jdbc().update("INSERT INTO task_dead_letters(namespace,fingerprint,body_bytes,first_seen,last_seen) VALUES(?,?,1,clock_timestamp()-interval '31 days',clock_timestamp()-interval '31 days')","pdf-workbench.other",fingerprint);
    DATABASE.jdbc().update("INSERT INTO task_dead_letters(namespace,fingerprint,body_bytes,first_seen,last_seen) VALUES(?,?,1,clock_timestamp()-interval '31 days',clock_timestamp())",settings.namespace(),"b".repeat(64));
    assertEquals(1,store.pruneHistory(retention).deadLetters());assertEquals(2,count("task_dead_letters"));
  }
  /**
   * 验证「retentionConfiguration拒绝ZeroNegative和ExcessivePeriods」场景的行为与断言。
   */
  @Test void retentionConfigurationRejectsZeroNegativeAndExcessivePeriods() {
    assertThrows(IllegalArgumentException.class,()->new TaskRetentionSettings(0,30,30));
    assertThrows(IllegalArgumentException.class,()->new TaskRetentionSettings(7,-1,30));
    assertThrows(IllegalArgumentException.class,()->new TaskRetentionSettings(7,30,3651));
    assertDoesNotThrow(()->new TaskRetentionSettings(1,3650,30));
  }
  /**
   * 验证「事件和ArchiveDeletionAre有上限的之前ParentRemoval」场景的行为与断言。
   */
  @Test void eventAndArchiveDeletionAreBoundedBeforeParentRemoval() {
    var task=enqueue(TaskStore.Kind.INDEX);finish(task);publishOld(task);
    DATABASE.jdbc().update("INSERT INTO task_outbox(task_id,dispatch_version,route,published_at) SELECT ?::uuid,n,'index',clock_timestamp()-interval '8 days' FROM generate_series(2,130) n",task.id());
    DATABASE.jdbc().update("INSERT INTO task_dead_letters(namespace,fingerprint,body_bytes,first_seen,last_seen) SELECT ?,lpad(to_hex(n),64,'0'),1,clock_timestamp()-interval '31 days',clock_timestamp()-interval '31 days' FROM generate_series(1,130) n",settings.namespace());
    var first=store.pruneHistory(retention);
    assertEquals(128,first.events());assertEquals(128,first.deadLetters());assertEquals(0,first.tasks());
    var next=store.pruneHistory(retention);
    assertEquals(2,next.events());assertEquals(2,next.deadLetters());assertEquals(1,next.tasks());
  }
}
