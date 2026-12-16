package cn.edu.pdfworkbench.ai;

import static org.junit.jupiter.api.Assertions.*;
import cn.edu.pdfworkbench.exception.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.Test;

/**
 * 覆盖 Elasticsearch正文截止时间 的预期行为、边界与失败分支。
 */
class ElasticsearchBodyDeadlineTest {
  /**
   * 为测试提供 Subscription 相关的夹具或本地替身。
   */
  static final class Subscription implements Flow.Subscription {
    boolean cancelled; long requested;
    /**
     * 请求，供相关断言复用。
     *
     * @param count 本次处理使用的数量
     */
    public void request(long count) { requested += count; }
    /**
     * 取消，供相关断言复用。
     */
    public void cancel() { cancelled = true; }
  }
  /**
   * 验证「接受FragmentedBodiesAt限额」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test void acceptsFragmentedBodiesAtLimit() throws Exception {
    var body = new BoundedHttpBody(4); var subscription = new Subscription();
    body.onSubscribe(subscription); body.onNext(List.of(ByteBuffer.wrap(new byte[]{1,2}),ByteBuffer.allocate(0)));
    assertFalse(body.getBody().toCompletableFuture().isDone());
    body.onNext(List.of(ByteBuffer.wrap(new byte[]{3,4}))); body.onComplete();
    assertArrayEquals(new byte[]{1,2,3,4},body.getBody().toCompletableFuture().get());
    assertFalse(subscription.cancelled); assertEquals(3,subscription.requested);
  }
  /**
   * 验证「拒绝Oversized正文和CancelsUpstream」场景的行为与断言。
   */
  @Test void rejectsOversizedBodyAndCancelsUpstream() {
    var body = new BoundedHttpBody(3); var subscription = new Subscription();
    body.onSubscribe(subscription); body.onNext(List.of(ByteBuffer.wrap(new byte[]{1,2,3,4})));
    assertTrue(subscription.cancelled);
    assertThrows(ExecutionException.class,()->body.getBody().toCompletableFuture().get());
    var duplicate=new Subscription(); body.onSubscribe(duplicate); assertTrue(duplicate.cancelled);
  }
  /**
   * 验证「stalled响应正文TimesOut和SameClientRecovers」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test void stalledResponseBodyTimesOutAndSameClientRecovers() throws Exception {
    try(var fixture=new SlowServer()) {
      var index=fixture.index(Duration.ofMillis(700)); long started=System.nanoTime();
      assertEquals("SEARCH_UNAVAILABLE",assertThrows(ApiException.class,index::refresh).code());
      assertEquals(0,fixture.headers.getCount());
      assertTrue(Duration.ofNanos(System.nanoTime()-started).compareTo(Duration.ofSeconds(3))<0);
      index.refresh();
    }
  }
  /**
   * 验证「interruptionCancels正文Wait和保留ThreadFlag」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test void interruptionCancelsBodyWaitAndPreservesThreadFlag() throws Exception {
    try(var fixture=new SlowServer()) {
      var index=fixture.index(Duration.ofSeconds(30)); var interrupted=new AtomicBoolean();
      var failure=new AtomicReference<Throwable>();
      var thread=Thread.ofPlatform().start(()-> {
        try { index.refresh(); failure.set(new AssertionError("Request unexpectedly succeeded")); }
        catch(CancellationException expected) { interrupted.set(Thread.currentThread().isInterrupted()); }
        catch(Throwable error) { failure.set(error); }
      });
      try {
        assertTrue(fixture.headers.await(3,TimeUnit.SECONDS)); thread.interrupt(); thread.join(3000);
        assertFalse(thread.isAlive()); assertNull(failure.get()); assertTrue(interrupted.get());
      } finally { fixture.release.countDown(); thread.interrupt(); thread.join(3000); }
    }
  }
  /**
   * 为测试提供 SlowServer 相关的夹具或本地替身。
   */
  static final class SlowServer implements AutoCloseable {
    final CountDownLatch headers=new CountDownLatch(1),release=new CountDownLatch(1);
    final AtomicBoolean first=new AtomicBoolean(true);
    final ExecutorService pool=Executors.newVirtualThreadPerTaskExecutor();
    final HttpServer server;
    /**
     * 构造 SlowServer，使用类中定义的默认初始状态。
     *
     * @throws Exception 操作无法完成并将异常交给上层处理
     */
    SlowServer() throws Exception {
      server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0); server.setExecutor(pool);
      server.createContext("/",exchange-> {
        exchange.getRequestBody().readAllBytes();
        byte[] response="{\"_shards\":{\"failed\":0}}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(200,response.length);
        try(var stream=exchange.getResponseBody()) {
          if(first.getAndSet(false)) {
            stream.write(response,0,1); stream.flush(); headers.countDown();
            try { release.await(5,TimeUnit.SECONDS); } catch(InterruptedException e) {Thread.currentThread().interrupt();}
            stream.write(response,1,response.length-1);
          } else stream.write(response);
        } finally {exchange.close();}
      }); server.start();
    }
    /**
     * 索引，供相关断言复用。
     *
     * @param timeout 本次操作允许等待的时长
     * @return 本次操作得到的 ElasticsearchIndex
     */
    ElasticsearchIndex index(Duration timeout) {
      return new ElasticsearchIndex(new ElasticsearchSettings("http://127.0.0.1:"+server.getAddress().getPort(),
          "fixture","fixture","pdf-workbench-deadline"),new ObjectMapper(),timeout);
    }
    /**
     * close，供相关断言复用。
     */
    public void close() {release.countDown();server.stop(0);pool.close();}
  }
}
