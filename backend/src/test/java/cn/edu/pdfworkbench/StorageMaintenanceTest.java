package cn.edu.pdfworkbench;

import static org.mockito.Mockito.*;
import cn.edu.pdfworkbench.storage.*;
import cn.edu.pdfworkbench.tasks.TaskSettings;
import org.junit.jupiter.api.Test;

/**
 * 覆盖 存储清理维护 的预期行为、边界与失败分支。
 */
class StorageMaintenanceTest {
  /**
   * 验证「工作进程Reaps遇到IndependentScheduler」场景的行为与断言。
   */
  @Test void workerReapsOnIndependentScheduler() {
    var files=mock(DocumentStorage.class);
    var service=new StorageMaintenance(files,new TaskSettings("pdf-workbench.unit","worker",30,128,3,900),1);
    try { service.start(); verify(files,timeout(4000)).reap(8); }
    finally { service.stop(); }
  }
  /**
   * 验证「web角色确实不启动文件Recovery」场景的行为与断言。
   */
  @Test void webRoleDoesNotStartFileRecovery() {
    var files=mock(DocumentStorage.class);
    var service=new StorageMaintenance(files,new TaskSettings("pdf-workbench.unit","web",30,128,3,900),1);
    try { service.start(); verify(files,after(1200).never()).reap(anyInt()); }
    finally { service.stop(); }
  }
}
