package cn.edu.pdfworkbench.pdf;

import static org.junit.jupiter.api.Assertions.*;
import cn.edu.pdfworkbench.exception.ApiException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 覆盖 PDF进程Runner 的预期行为、边界与失败分支。
 */
class PdfProcessRunnerTest {
  @TempDir Path directory;
  /**
   * command，供相关断言复用。
   *
   * @param mode 本次操作模式
   * @return 按当前筛选或转换规则得到的 List&lt;String&gt;
   */
  private List<String> command(String mode) {
    String executable = System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java";
    return List.of(Path.of(System.getProperty("java.home"), "bin", executable).toString(),
        "-Xmx32m", "-XX:-UsePerfData", "-XX:+ExitOnOutOfMemoryError", "-XX:-HeapDumpOnOutOfMemoryError", "-cp",
        Path.of("target/test-classes").toAbsolutePath().toString(), PdfProcessFixture.class.getName(), mode);
  }
  /**
   * 请求，供相关断言复用。
   *
   * @return 本次操作得到的 byte[]
   */
  private byte[] request() { return "password-private-fixture".getBytes(StandardCharsets.UTF_8); }
  /**
   * 验证「死信」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  private void dead() throws Exception {
    long id = Long.parseLong(Files.readString(directory.resolve("child.pid")));
    assertFalse(ProcessHandle.of(id).map(ProcessHandle::isAlive).orElse(false));
  }
  /**
   * 验证「started」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  private void started() throws Exception {
    long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
    while (!Files.exists(directory.resolve("child.pid")) && System.nanoTime() < end) Thread.sleep(20);
    assertTrue(Files.exists(directory.resolve("child.pid")));
  }

  /**
   * 验证「sends仅ThroughStdin和清除请求」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test void sendsOnlyThroughStdinAndClearsRequest() throws Exception {
    byte[] request = request();
    try (var runner = new PdfProcessRunner()) {
      runner.run(command("echo"), directory, request, Duration.ofSeconds(10), 10000);
      assertEquals("24:true", Files.readString(directory.resolve("result.txt")));
      assertArrayEquals(new byte[request.length], request);
      dead();
    }
  }

  /**
   * 验证「environmentExcludes凭据和JvmInjection」场景的行为与断言。
   */
  @Test void environmentExcludesCredentialsAndJvmInjection() {
    var environment = new HashMap<>(Map.of("SystemRoot", "system", "DATABASE_PASSWORD", "secret",
        "REDIS_PASSWORD", "secret", "JAVA_TOOL_OPTIONS", "-agentlib:injected", "PATH", "external"));
    PdfProcessRunner.configureEnvironment(environment, directory);
    assertEquals(Set.of("SystemRoot", "TEMP", "TMP"), environment.keySet());
    assertEquals(directory.toAbsolutePath().toString(), environment.get("TEMP"));
  }

  /**
   * 验证「超时KillsEven当Stdin是不Read」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test void timeoutKillsEvenWhenStdinIsNotRead() throws Exception {
    byte[] request = new byte[65536]; Arrays.fill(request, (byte) 7);
    try (var runner = new PdfProcessRunner()) {
      long start = System.nanoTime();
      var error = assertThrows(ApiException.class, () -> runner.run(command("hang"), directory, request,
          Duration.ofSeconds(2), 10000));
      assertEquals("PDF_TIMEOUT", error.code()); assertEquals(504, error.status());
      assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(9));
      assertArrayEquals(new byte[request.length], request); dead();
      runner.run(command("echo"), directory, request(), Duration.ofSeconds(10), 10000);
    }
  }

  /**
   * 验证「crash确实不ExposeChildStderr」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test void crashDoesNotExposeChildStderr() throws Exception {
    try (var runner = new PdfProcessRunner()) {
      var error = assertThrows(ApiException.class, () -> runner.run(command("crash"), directory, request(), Duration.ofSeconds(10), 10000));
      assertEquals("PDF_PROCESS_FAILED", error.code());
      assertFalse(error.getMessage().contains("fixture-private-detail")); dead();
    }
  }

  /**
   * 验证「输出Growth是Terminated」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test void outputGrowthIsTerminated() throws Exception {
    try (var runner = new PdfProcessRunner()) {
      var error = assertThrows(ApiException.class, () -> runner.run(command("grow"), directory, request(), Duration.ofSeconds(10), 4096));
      assertEquals("PDF_WORKSPACE_LIMIT", error.code()); assertEquals(413, error.status()); dead();
      assertTrue(Files.size(directory.resolve("output.bin")) > 4096);
    }
  }

  /**
   * 验证「接受TemporaryProfile文件和ContinuesProcessing」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test void acceptsTemporaryProfileFilesAndContinuesProcessing() throws Exception {
    try (var runner = new PdfProcessRunner()) {
      runner.run(command("transient-locks"), directory, request(), Duration.ofSeconds(10), 10000);
      assertEquals("done", Files.readString(directory.resolve("result.txt")));
      runner.run(command("echo"), directory, request(), Duration.ofSeconds(10), 10000);
      assertEquals("24:true", Files.readString(directory.resolve("result.txt")));
    }
  }

  /**
   * 验证「childHeap失败确实不PreventAnother请求」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test void childHeapFailureDoesNotPreventAnotherRequest() throws Exception {
    try (var runner = new PdfProcessRunner()) {
      var error = assertThrows(ApiException.class, () -> runner.run(command("memory"), directory, request(), Duration.ofSeconds(10), 10000));
      assertEquals("PDF_PROCESS_FAILED", error.code()); dead();
      try (var files = Files.list(directory)) { assertFalse(files.anyMatch(path -> path.toString().endsWith(".hprof"))); }
      runner.run(command("echo"), directory, request(), Duration.ofSeconds(10), 10000);
    }
  }

  /**
   * 验证「interruptKillsChild和保留InterruptFlag」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test void interruptKillsChildAndPreservesInterruptFlag() throws Exception {
    try (var runner = new PdfProcessRunner()) {
      var error = new AtomicReference<ApiException>(); var interrupted = new AtomicBoolean();
      Thread owner = Thread.ofPlatform().start(() -> {
        try { runner.run(command("hang"), directory, request(), Duration.ofSeconds(30), 10000); }
        catch (ApiException e) { error.set(e); interrupted.set(Thread.currentThread().isInterrupted()); }
        catch (Exception e) { throw new RuntimeException(e); }
      });
      started(); owner.interrupt(); owner.join(10000);
      assertFalse(owner.isAlive()); assertNotNull(error.get()); assertEquals("PDF_INTERRUPTED", error.get().code());
      assertTrue(interrupted.get()); dead();
    }
  }

  /**
   * 验证「closingRunnerStops活跃Child和拒绝MoreWork」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test void closingRunnerStopsActiveChildAndRejectsMoreWork() throws Exception {
    var runner = new PdfProcessRunner();
    try (var executor = Executors.newSingleThreadExecutor()) {
      var pending = executor.submit(() -> { runner.run(command("hang"), directory, request(), Duration.ofSeconds(30), 10000); return null; });
      started(); runner.close();
      assertThrows(ExecutionException.class, () -> pending.get(10, TimeUnit.SECONDS)); dead();
      var error = assertThrows(ApiException.class, () -> runner.run(command("echo"), directory, request(), Duration.ofSeconds(10), 10000));
      assertEquals("PDF_PROCESS_UNAVAILABLE", error.code());
    } finally { runner.close(); }
  }

  /**
   * 验证「oversized请求NeverStartsA进程和是Cleared」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test void oversizedRequestNeverStartsAProcessAndIsCleared() throws Exception {
    byte[] request = new byte[65537]; Arrays.fill(request, (byte) 7);
    try (var runner = new PdfProcessRunner()) {
      var error = assertThrows(ApiException.class, () -> runner.run(command("echo"), directory, request, Duration.ofSeconds(10), 10000));
      assertEquals("PDF_REQUEST_LIMIT", error.code()); assertEquals(400, error.status());
      assertFalse(Files.exists(directory.resolve("child.pid"))); assertArrayEquals(new byte[request.length], request);
    }
  }

  /**
   * 验证「unavailableExecutable确实不ExposeIts路径」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test void unavailableExecutableDoesNotExposeItsPath() throws Exception {
    try (var runner = new PdfProcessRunner()) {
      var error = assertThrows(ApiException.class, () -> runner.run(List.of(directory.resolve("missing.exe").toString()), directory,
          request(), Duration.ofSeconds(10), 10000));
      assertEquals("PDF_PROCESS_UNAVAILABLE", error.code()); assertFalse(error.getMessage().contains(directory.toString()));
    }
  }
}
