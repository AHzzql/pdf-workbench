package cn.edu.pdfworkbench;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import cn.edu.pdfworkbench.ai.*;
import cn.edu.pdfworkbench.ai.AiTypes.*;
import cn.edu.pdfworkbench.tasks.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 覆盖 智能阅读任务Handler协议 的预期行为、边界与失败分支。
 */
@Tag("compose")
class AiTaskHandlerProtocolTest {
  @TempDir Path directory;
  /**
   * 验证「reactiveProviderCheckpointsRemainInThePersisted任务工作区」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test void reactiveProviderCheckpointsRemainInThePersistedTasksWorkspace() throws Exception {
    var server=TaskNativeFixture.startModel(0);
    try(var database=new TestServices(); var objects=new cn.edu.pdfworkbench.storage.S3ObjectStore(database.objectSettings())) {
      String base="http://127.0.0.1:"+server.getAddress().getPort();
      var settings=new AiSettings(directory.toString(),"fixture",base,base+"/rerank","chat","embed","rank");
      var json=new ObjectMapper(); var repository=new AiRepository(settings,json,database.jdbc(),database.files());
      var models=new AiModelClient(settings,json);
      var documents=mock(AiDocuments.class); var retrieval=mock(AiRetrieval.class);
      var chunk=new Chunk("p1-0",1,0,12,"Alpha is 42.",List.of());
      String document=UUID.randomUUID().toString(),conversation=UUID.randomUUID().toString(),message=UUID.randomUUID().toString(),workspace=UUID.randomUUID().toString();
      when(documents.prepare(eq(document),any())).thenReturn(new Content(List.of(chunk),List.of()));
      when(retrieval.search(eq(document),anyString(),anyList())).thenReturn(List.of(chunk));
      var tasks=new TaskStore(database.jdbc(),new TaskSettings(database.taskNamespace(),"all",30,128,3,900));
      var reading=new AiReading(repository,models,documents,retrieval,new AiIntent(models,json));
      var handler=new AiTaskHandler(repository,documents,retrieval,reading,settings,tasks,new cn.edu.pdfworkbench.storage.DocumentStorage(database.jdbc(),objects));
      try(var scope=repository.scope(workspace,()->true)) {
        repository.save(new Document(document,"fixture.pdf","hash",settings.indexVersion(),1,false,"READY","",1));
        repository.save(new Conversation(conversation,document,"title",1,1));
        repository.save(new Message(message,conversation,"assistant","","RUNNING","","ASK","What is Alpha?",null,null,List.of(),2,0));
        var task=tasks.enqueue(workspace,TaskStore.Kind.GENERATE,message,document,conversation);
        var claim=tasks.claim(task.id(),1,"reading");
        String caller=UUID.randomUUID().toString();
        try(var callerScope=repository.scope(caller,()->false)) {
          var result=handler.execute(claim);
          assertEquals(caller,repository.owner());
          tasks.succeed(claim,result);
          assertEquals(caller,repository.owner());
          assertEquals(404,assertThrows(cn.edu.pdfworkbench.exception.ApiException.class,
              ()->repository.message(message)).status());
        }
        assertEquals("COMPLETED",repository.message(message).status());
        assertEquals("Alpha is 42. [p1-0]",repository.message(message).text());
        assertTrue(repository.message(message).sequence()>=2);
        assertEquals(1,repository.message(message).citations().size());
      }
      assertEquals(503,assertThrows(cn.edu.pdfworkbench.exception.ApiException.class,repository::owner).status());
      try(var scope=repository.scope(UUID.randomUUID().toString(),()->true)) {
        assertEquals(404,assertThrows(cn.edu.pdfworkbench.exception.ApiException.class,()->repository.message(message)).status());
      }
    } finally {server.stop(0);}
  }

  /**
   * 验证「failingExecutionRestoresAbsent和已存在CallerScopes」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test void failingExecutionRestoresAbsentAndExistingCallerScopes() throws Exception {
    try(var database=new TestServices()) {
      var settings=new AiSettings(directory.toString(),"","http://127.0.0.1:9","http://127.0.0.1:9","chat","embed","rank");
      var repository=new AiRepository(settings,new ObjectMapper(),database.jdbc(),database.files());
      var tasks=mock(TaskStore.class);
      when(tasks.active(any())).thenReturn(true);
      var handler=new AiTaskHandler(repository,null,null,null,settings,tasks,database.files());
      var task=new TaskStore.Task(UUID.randomUUID().toString(),UUID.randomUUID().toString(),TaskStore.Kind.INDEX,
          UUID.randomUUID().toString(),UUID.randomUUID().toString(),null,"RUNNING",1,1,1,"");
      assertEquals(404,assertThrows(cn.edu.pdfworkbench.exception.ApiException.class,()->handler.execute(task)).status());
      assertEquals(503,assertThrows(cn.edu.pdfworkbench.exception.ApiException.class,repository::owner).status());
      String caller=UUID.randomUUID().toString();
      java.util.function.BooleanSupplier guard=()->false;
      try(var scope=repository.scope(caller,guard)) {
        assertEquals(404,assertThrows(cn.edu.pdfworkbench.exception.ApiException.class,()->handler.execute(task)).status());
        assertEquals(caller,repository.owner());assertSame(guard,repository.access());
      }
      assertEquals(503,assertThrows(cn.edu.pdfworkbench.exception.ApiException.class,repository::owner).status());
    }
  }

}
