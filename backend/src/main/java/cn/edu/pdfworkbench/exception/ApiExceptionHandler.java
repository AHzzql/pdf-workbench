package cn.edu.pdfworkbench.exception;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

/**
 * 封装 APIExceptionHandler 的状态与操作，供所属模块复用。
 */
@RestControllerAdvice
public class ApiExceptionHandler {
  /**
   * 计算或读取媒体，供本类的调用方使用。
   *
   * @param e 捕获到的异常实例
   * @return 本次操作得到的 ResponseEntity&lt;ErrorBody&gt;
   */
  @ExceptionHandler(org.springframework.web.HttpMediaTypeNotSupportedException.class)
  ResponseEntity<ErrorBody> media(Exception e) {
    return error(415, "UNSUPPORTED_FORMAT", "请求正文的媒体类型与接口要求不一致");
  }

  /**
   * 计算或读取method，供本类的调用方使用。
   *
   * @param e 捕获到的异常实例
   * @return 本次操作得到的 ResponseEntity&lt;ErrorBody&gt;
   */
  @ExceptionHandler(org.springframework.web.HttpRequestMethodNotSupportedException.class)
  ResponseEntity<ErrorBody> method(Exception e) {
    return error(405, "METHOD_NOT_ALLOWED", "不支持此请求方法");
  }

  /**
   * 承载 错误正文 的结构化数据，字段由构造参数定义。
   */
  public record ErrorBody(int status, String code, String message) {
    // 过滤器可能先于控制器返回错误，响应字段、状态码和字符集保持一致。
    /**
     * 写入To。
     *
     * <p>调用JSON 映射器的 writeValue 方法取得处理结果。
     *
     * @param response 当前 HTTP 响应，用于写回结果
     * @param json 用于对象与 JSON 相互转换的映射器
     * @throws IOException 读取、写入或关闭输入输出资源失败
     */
    public void writeTo(HttpServletResponse response, ObjectMapper json) throws IOException {
      response.setStatus(status);
      response.setContentType("application/json;charset=UTF-8");
      json.writeValue(response.getWriter(), this);
    }
  }

  /**
   * 计算或读取密码，供本类的调用方使用。
   *
   * @param e 捕获到的异常实例
   * @return 本次操作得到的 ResponseEntity&lt;ErrorBody&gt;
   */
  @ExceptionHandler(org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException.class)
  ResponseEntity<ErrorBody> password(Exception e) {
    return error(403, "PDF_PASSWORD_INVALID", "PDF 打开密码不正确");
  }

  /**
   * 计算或读取正文，供本类的调用方使用。
   *
   * @param e 捕获到的异常实例
   * @return 本次操作得到的 ResponseEntity&lt;ErrorBody&gt;
   */
  @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
  ResponseEntity<ErrorBody> body(Exception e) {
    return error(400, "INVALID_BODY", "请求正文格式不正确");
  }

  /**
   * 计算或读取错误，供本类的调用方使用。
   *
   * @param status 调用方传入的当前状态码或业务状态
   * @param code 传入的 String 类型参数 code
   * @param message 本次阅读或处理的消息
   * @return 本次操作得到的 ResponseEntity&lt;ErrorBody&gt;
   */
  private ResponseEntity<ErrorBody> error(int status, String code, String message) {
    return ResponseEntity.status(status).body(new ErrorBody(status, code, message));
  }

  /**
   * 处理 APIExceptionHandler 中的 API 操作。
   *
   * @param e 捕获到的异常实例
   * @return 本次操作得到的 ResponseEntity&lt;ErrorBody&gt;
   */
  @ExceptionHandler(ApiException.class)
  ResponseEntity<ErrorBody> api(ApiException e) {
    if (e.status() == 429)
      return ResponseEntity.status(429)
          .header("Retry-After", "900")
          .body(new ErrorBody(429, e.code(), e.getMessage()));
    return error(e.status(), e.code(), e.getMessage());
  }

  /**
   * 处理 APIExceptionHandler 中的 PDF 操作。
   *
   * @param e 捕获到的异常实例
   * @return 本次操作得到的 ResponseEntity&lt;ErrorBody&gt;
   */
  @ExceptionHandler(PdfProcessingException.class)
  ResponseEntity<ErrorBody> pdf(PdfProcessingException e) {
    int status =
        switch (e.getCode()) {
          case "OUTPUT_CREATE_FAILED" -> 500;
          case "OUTPUT_LIMIT_EXCEEDED", "INPUT_LIMIT_EXCEEDED" -> 413;
          default ->
              e.getCode().contains("PASSWORD") || e.getCode().contains("PERMISSION") ? 403 : 422;
        };
    return error(status, e.getCode(), e.getMessage());
  }

  /**
   * 计算或读取parameter，供本类的调用方使用。
   *
   * @param e 捕获到的异常实例
   * @return 本次操作得到的 ResponseEntity&lt;ErrorBody&gt;
   */
  @ExceptionHandler(PdfParameterException.class)
  ResponseEntity<ErrorBody> parameter(PdfParameterException e) {
    return error(400, e.getCode(), e.getMessage());
  }

  /**
   * 计算或读取parameter，供本类的调用方使用。
   *
   * @param e 捕获到的异常实例
   * @return 本次操作得到的 ResponseEntity&lt;ErrorBody&gt;
   */
  @ExceptionHandler({
    IllegalArgumentException.class,
    MissingServletRequestParameterException.class,
    MissingServletRequestPartException.class,
    MethodArgumentTypeMismatchException.class
  })
  ResponseEntity<ErrorBody> parameter(Exception e) {
    return error(400, "INVALID_PARAMETER", "请求参数缺失或格式不正确");
  }

  /**
   * 计算或读取large，供本类的调用方使用。
   *
   * @param e 捕获到的异常实例
   * @return 本次操作得到的 ResponseEntity&lt;ErrorBody&gt;
   */
  @ExceptionHandler(MaxUploadSizeExceededException.class)
  ResponseEntity<ErrorBody> large(Exception e) {
    return error(413, "FILE_TOO_LARGE", "上传文件超过大小限制");
  }

  /**
   * 计算或读取输入输出，供本类的调用方使用。
   *
   * @param e 捕获到的异常实例
   * @return 本次操作得到的 ResponseEntity&lt;ErrorBody&gt;
   */
  @ExceptionHandler(IOException.class)
  ResponseEntity<ErrorBody> io(IOException e) {
    return error(422, "DOCUMENT_INVALID", "文件无法解析");
  }

  /**
   * 计算或读取存储，供本类的调用方使用。
   *
   * @param e 捕获到的异常实例
   * @return 本次操作得到的 ResponseEntity&lt;ErrorBody&gt;
   */
  @ExceptionHandler(org.springframework.dao.DataAccessException.class)
  ResponseEntity<ErrorBody> storage(Exception e) {
    return error(503, "DATA_STORAGE_UNAVAILABLE", "数据服务暂不可用，请稍后重试");
  }

  /**
   * 计算或读取未知，供本类的调用方使用。
   *
   * @param e 捕获到的异常实例
   * @return 本次操作得到的 ResponseEntity&lt;ErrorBody&gt;
   */
  @ExceptionHandler(Exception.class)
  ResponseEntity<ErrorBody> unknown(Exception e) {
    return error(500, "INTERNAL_ERROR", "处理失败");
  }
}
