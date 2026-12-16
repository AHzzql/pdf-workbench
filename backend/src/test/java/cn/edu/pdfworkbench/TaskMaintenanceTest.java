package cn.edu.pdfworkbench;

import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;
import cn.edu.pdfworkbench.tasks.*;
import org.junit.jupiter.api.Test;

/**
 * 覆盖 任务清理维护 的预期行为、边界与失败分支。
 */
class TaskMaintenanceTest {
  /**
   * 验证「工作进程ReconcilesOutside续租心跳和DispatchThreads」场景的行为与断言。
   */
  @Test void workerReconcilesOutsideHeartbeatAndDispatchThreads() {
    var store=mock(TaskStore.class);
    when(store.reconcileCleanup()).thenAnswer(call->{assertEquals("task-cleanup-reconciliation",Thread.currentThread().getName());return 0;});
    var retention=new TaskRetentionSettings(7,30,30);
    var service=new TaskMaintenance(store,new TaskSettings("pdf-workbench.unit","worker",30,128,3,900),retention);
    try {service.start();verify(store,timeout(4000)).reconcileCleanup();verify(store,timeout(1000)).pruneHistory(retention);assertTrue(service.isRunning());}
    finally {service.stop();}
    assertFalse(service.isRunning());
  }
  /**
   * 验证「web确实不Reconcile」场景的行为与断言。
   */
  @Test void webDoesNotReconcile() {
    var store=mock(TaskStore.class);
    var service=new TaskMaintenance(store,new TaskSettings("pdf-workbench.unit","web",30,128,3,900),new TaskRetentionSettings(7,30,30));
    try {service.start();verifyNoInteractions(store);verify(store,after(1200).never()).pruneHistory(any());verifyNoInteractions(store);}
    finally {service.stop();}
  }
}
