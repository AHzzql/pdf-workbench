package cn.edu.pdfworkbench;

import static org.junit.jupiter.api.Assertions.*;

import cn.edu.pdfworkbench.exception.ApiException;
import cn.edu.pdfworkbench.model.TextOptions;
import cn.edu.pdfworkbench.service.PdfService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.nio.file.*;
import java.util.concurrent.*;
import org.apache.pdfbox.pdmodel.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;

/**
 * 覆盖 PDFService限额 的预期行为、边界与失败分支。
 */
class PdfServiceLimitsTest {
  @TempDir Path directory;

  /**
   * PDF，供相关断言复用。
   *
   * @param pages 待处理页面的选择范围
   * @return 本次操作得到的 byte[]
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  private byte[] pdf(int pages) throws Exception {
    try (var document = new PDDocument();
        var stream = new ByteArrayOutputStream()) {
      for (int i = 0; i < pages; i++) document.addPage(new PDPage());
      document.save(stream);
      return stream.toByteArray();
    }
  }

  /**
   * service，供相关断言复用。
   *
   * @param pages 待处理页面的选择范围
   * @param output 输出位置或输出流
   * @return 本次操作得到的 PdfService
   */
  private PdfService service(int pages, long output) {
    return new PdfService(new ObjectMapper(), 1, pages, output, directory.toString());
  }

  /**
   * 验证「为空」场景的行为与断言。
   *
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  private void empty() throws IOException {
    try (var files = Files.list(directory)) {
      assertEquals(0, files.count());
    }
  }

  /**
   * 验证「页面和输出限额CleanUp」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test
  void pageAndOutputLimitsCleanUp() throws Exception {
    var file = new MockMultipartFile("file", "a.pdf", "application/pdf", pdf(2));
    assertEquals(
        413,
        assertThrows(
                ApiException.class,
                () ->
                    service(1, 1000)
                        .text(
                            file, null, new TextOptions(null, true), new MockHttpServletResponse()))
            .status());
    empty();
    assertEquals(
        413,
        assertThrows(
                ApiException.class,
                () ->
                    service(200, 1)
                        .text(
                            file, null, new TextOptions(null, true), new MockHttpServletResponse()))
            .status());
    empty();
  }

  /**
   * 验证「concurrency限额是Released之后请求」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test
  void concurrencyLimitIsReleasedAfterRequest() throws Exception {
    var entered = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    var file =
        new MockMultipartFile("file", "a.pdf", "application/pdf", pdf(1)) {
          /**
           * 读取输入流，供相关断言复用。
           *
           * @return 本次操作得到的 InputStream
           * @throws IOException 读取、写入或关闭输入输出资源失败
           */
          @Override
          public InputStream getInputStream() throws IOException {
            entered.countDown();
            try {
              if (!release.await(10, TimeUnit.SECONDS)) throw new IOException("timeout");
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
              throw new IOException(e);
            }
            return super.getInputStream();
          }
        };
    var service = service(200, 100000);
    try (var executor = Executors.newSingleThreadExecutor()) {
      var request =
          executor.submit(
              () -> {
                service.text(
                    file, null, new TextOptions(null, true), new MockHttpServletResponse());
                return null;
              });
      assertTrue(entered.await(10, TimeUnit.SECONDS));
      try {
        assertEquals(
            429,
            assertThrows(
                    ApiException.class,
                    () ->
                        service.text(
                            file, null, new TextOptions(null, true), new MockHttpServletResponse()))
                .status());
      } finally {
        release.countDown();
      }
      request.get(10, TimeUnit.SECONDS);
    }
    service.text(
        new MockMultipartFile("file", pdf(1)),
        null,
        new TextOptions(null, true),
        new MockHttpServletResponse());
    empty();
  }

  /**
   * 验证「interrupted响应CleansUp」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test
  void interruptedResponseCleansUp() throws Exception {
    var response =
        new MockHttpServletResponse() {
          /**
           * 读取输出流，供相关断言复用。
           *
           * @return 本次操作得到的 jakarta.servlet.ServletOutputStream
           */
          @Override
          public jakarta.servlet.ServletOutputStream getOutputStream() {
            return new jakarta.servlet.ServletOutputStream() {
              /**
               * 判断发布状态，供相关断言复用。
               *
               * @return 条件满足时为 true，否则为 false
               */
              @Override
              public boolean isReady() {
                return true;
              }

              /**
               * 设置WriteListener，供相关断言复用。
               *
               * @param listener 传入的 jakarta.servlet.WriteListener 类型参数 listener
               */
              @Override
              public void setWriteListener(jakarta.servlet.WriteListener listener) {}

              /**
               * write，供相关断言复用。
               *
               * @param value 要检查、转换或保存的输入值
               * @throws IOException 读取、写入或关闭输入输出资源失败
               */
              @Override
              public void write(int value) throws IOException {
                throw new IOException("client disconnected");
              }
            };
          }
        };
    assertThrows(
        IOException.class,
        () ->
            service(200, 100000)
                .text(
                    new MockMultipartFile("file", pdf(1)),
                    null,
                    new TextOptions(null, true),
                    response));
    empty();
  }
  /**
   * 验证「缺少WorkDirectoryHasAn输出失败Code和ReleasesSlot」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test
  void missingWorkDirectoryHasAnOutputFailureCodeAndReleasesSlot() throws Exception {
    Path unavailable = directory.resolve("missing");
    var service = new PdfService(new ObjectMapper(), 1, 200, 100000, unavailable.toString());
    var file = new MockMultipartFile("file", pdf(1));
    var error = assertThrows(cn.edu.pdfworkbench.exception.PdfProcessingException.class,
        () -> service.info(file, null, new MockHttpServletResponse()));
    assertEquals("OUTPUT_CREATE_FAILED", error.getCode());
    Files.createDirectory(unavailable);
    service.info(file, null, new MockHttpServletResponse());
    try (var files = Files.list(unavailable)) { assertEquals(0, files.count()); }
  }

}
