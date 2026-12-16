package cn.edu.pdfworkbench;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import cn.edu.pdfworkbench.tasks.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;

/**
 * 覆盖 任务Runtime角色 的预期行为、边界与失败分支。
 */
class TaskRuntimeRoleTest {
  /**
   * 验证「web角色确实不发布Recover或Consume任务」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test void webRoleDoesNotPublishRecoverOrConsumeTasks() throws Exception {
    var store=mock(TaskStore.class);var broker=mock(TaskBroker.class);
    var connections=mock(ConnectionFactory.class);var handler=mock(TaskHandler.class);
    var archive=mock(TaskDeadLetters.class);
    var runtime=new TaskRuntime(store,new TaskSettings("pdf-workbench.test.web","web",30,128,3,900),broker,connections,handler,new ObjectMapper(),archive);
    try {
      runtime.start();runtime.dispatch();Thread.sleep(300);
      assertTrue(runtime.isRunning());
      verifyNoInteractions(store,broker,connections,handler,archive);
    } finally {runtime.stop();}
  }
}
