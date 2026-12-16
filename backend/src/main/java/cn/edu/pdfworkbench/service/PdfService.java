package cn.edu.pdfworkbench.service;

import cn.edu.pdfworkbench.model.*;
import cn.edu.pdfworkbench.pdf.PdfExecutor;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.file.Files;
import java.util.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

/** Synchronous HTTP adapter for the shared PDF execution boundary. */
@Service
public class PdfService {
  private final PdfExecutor executor;

  /**
   * 构造 PdfService，保存该组件运行时使用的依赖或初始参数。
   *
   * @param executor 提交 PDF 操作并读取处理结果的执行器
   */
  @Autowired
  public PdfService(PdfExecutor executor) {
    this.executor = executor;
  }

  /**
   * 构造 PdfService，保存该组件运行时使用的依赖或初始参数。
   *
   * @param mapper 传入的 ObjectMapper 类型参数 mapper
   * @param concurrency 传入的 int 类型参数 concurrency
   * @param maxPages 页码集合的上限；等于上限时是否允许由下方校验决定
   * @param maxOutput 输出的上限；等于上限时是否允许由下方校验决定
   * @param temporaryRoot 传入的 String 类型参数 temporaryRoot
   */
  public PdfService(
      ObjectMapper mapper, int concurrency, int maxPages, long maxOutput, String temporaryRoot) {
    this(new PdfExecutor(mapper, concurrency, maxPages, maxOutput, temporaryRoot));
  }

  /**
   * run PDFService 对应的操作。
   *
   * <p>调用执行器的 execute 方法取得处理结果。
   *
   * @param file 本次操作使用的文件
   * @param password 用于本次文档或账户校验的口令
   * @param operation 传入的 String 类型参数 operation
   * @param options 控制本次操作的选项
   * @param attachments 随文档一同提交的附件
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  private void run(
      MultipartFile file,
      String password,
      String operation,
      Object options,
      Map<String, MultipartFile> attachments,
      HttpServletResponse response)
      throws IOException {
    executor.execute(file, password, operation, options, attachments, download(response));
  }

  // 在执行器回收工作目录前把文件写入响应，不能把临时路径留给之后的下载。
  /**
   * 根据清单设置媒体类型、下载名和附加响应头，再同步复制临时文件正文。
   *
   * @param response 当前 HTTP 响应，用于写回结果
   * @return 处理得到的 PdfExecutor.ResultReader&lt;Void&gt;；没有可用结果时返回 null
   */
  private PdfExecutor.ResultReader<Void> download(HttpServletResponse response) {
    return (input, output, result) -> {
      response.setContentType(result.contentType());
      if (result.downloadName() != null)
        response.setHeader(
            "Content-Disposition", "attachment; filename=\"" + result.downloadName() + "\"");
      result.headers().forEach(response::setHeader);
      response.setContentLengthLong(Files.size(output));
      Files.copy(output, response.getOutputStream());
      return null;
    };
  }

  /**
   * 处理 PDFService 中的 annotate 操作。
   *
   * @param file 本次操作使用的文件
   * @param page 要处理的页面或页码
   * @param text 本次处理的文本
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public void annotate(MultipartFile file, int page, String text, HttpServletResponse response)
      throws IOException {
    run(file, null, "ANNOTATE", Map.of("page", page, "text", text), Map.of(), response);
  }

  /**
   * merge。
   *
   * <p>调用执行器的 executeBatch 方法取得处理结果。
   *
   * @param files 参与本次处理的文件集合
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public void merge(List<MultipartFile> files, HttpServletResponse response) throws IOException {
    executor.executeBatch(files, "MERGE", download(response));
  }

  /**
   * split。
   *
   * @param file 本次操作使用的文件
   * @param cuts 传入的 String 类型参数 cuts
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public void split(MultipartFile file, String cuts, HttpServletResponse response)
      throws IOException {
    run(file, null, "SPLIT", Map.of("cuts", cuts), Map.of(), response);
  }

  /**
   * 处理 PDFService 中的 organize 操作。
   *
   * @param file 本次操作使用的文件
   * @param pages 待处理页面的选择范围
   * @param rotation 调用方要求的旋转角度
   * @param pageEdits 本次处理使用的页面Edits
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public void organize(
      MultipartFile file,
      String pages,
      int rotation,
      String pageEdits,
      HttpServletResponse response)
      throws IOException {
    run(
        file,
        null,
        "ORGANIZE",
        Map.of("pages", pages, "rotation", rotation, "pageEdits", Objects.toString(pageEdits, "")),
        Map.of(),
        response);
  }

  /**
   * 渲染页码集合。
   *
   * @param file 本次操作使用的文件
   * @param password 用于本次文档或账户校验的口令
   * @param pages 待处理页面的选择范围
   * @param format 要求导出的文件格式
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public void renderPages(
      MultipartFile file,
      String password,
      String pages,
      String format,
      HttpServletResponse response)
      throws IOException {
    run(
        file,
        password,
        "RENDER_PAGES",
        Map.of("pages", Objects.toString(pages, ""), "format", format),
        Map.of(),
        response);
  }

  /**
   * 图片ToPDF。
   *
   * <p>调用执行器的 executeBatch 方法取得处理结果。
   *
   * @param files 参与本次处理的文件集合
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public void imagesToPdf(List<MultipartFile> files, HttpServletResponse response)
      throws IOException {
    executor.executeBatch(files, "IMAGES_TO_PDF", download(response));
  }

  /**
   * wordToPDF。
   *
   * @param file 本次操作使用的文件
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public void wordToPdf(MultipartFile file, HttpServletResponse response) throws IOException {
    run(file, null, "WORD_TO_PDF", Map.of(), Map.of(), response);
  }

  /**
   * PDFToWord。
   *
   * @param file 本次操作使用的文件
   * @param password 用于本次文档或账户校验的口令
   * @param pages 待处理页面的选择范围
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public void pdfToWord(
      MultipartFile file, String password, String pages, HttpServletResponse response)
      throws IOException {
    run(
        file,
        password,
        "PDF_TO_WORD",
        Map.of("pages", Objects.toString(pages, "")),
        Map.of(),
        response);
  }

  /**
   * 处理 PDFService 中的 文本 操作。
   *
   * @param file 本次操作使用的文件
   * @param password 用于本次文档或账户校验的口令
   * @param options 控制本次操作的选项
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public void text(
      MultipartFile file, String password, TextOptions options, HttpServletResponse response)
      throws IOException {
    run(file, password, "TEXT", options, Map.of(), response);
  }

  /**
   * 搜索。
   *
   * @param file 本次操作使用的文件
   * @param password 用于本次文档或账户校验的口令
   * @param options 控制本次操作的选项
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public void search(
      MultipartFile file, String password, SearchOptions options, HttpServletResponse response)
      throws IOException {
    run(file, password, "SEARCH", options, Map.of(), response);
  }

  /**
   * 处理 PDFService 中的 文档信息 操作。
   *
   * @param file 本次操作使用的文件
   * @param password 用于本次文档或账户校验的口令
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public void info(MultipartFile file, String password, HttpServletResponse response)
      throws IOException {
    run(file, password, "INFO", null, Map.of(), response);
  }

  // index 为空时返回全部表格的 JSON；指定从 0 开始的索引时，只导出对应表格的 CSV。
  /**
   * 复用表格解析；不指定索引则返回所有表格的 JSON，指定零基索引则输出单表 CSV。
   *
   * @param file 本次操作使用的文件
   * @param password 用于本次文档或账户校验的口令
   * @param options 控制本次操作的选项
   * @param index 目标索引或元素位置
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public void tables(
      MultipartFile file,
      String password,
      TableOptions options,
      Integer index,
      HttpServletResponse response)
      throws IOException {
    Map<String, Object> parameters = new LinkedHashMap<>();
    parameters.put("table", options);
    parameters.put("index", index);
    run(file, password, "TABLES", parameters, Map.of(), response);
  }

  /**
   * 处理 PDFService 中的 图片 操作。
   *
   * @param file 本次操作使用的文件
   * @param password 用于本次文档或账户校验的口令
   * @param format 要求导出的文件格式
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public void images(
      MultipartFile file, String password, ImageFormat format, HttpServletResponse response)
      throws IOException {
    run(file, password, "IMAGES", Map.of("format", format), Map.of(), response);
  }

  /**
   * encrypt。
   *
   * @param file 本次操作使用的文件
   * @param password 用于本次文档或账户校验的口令
   * @param options 控制本次操作的选项
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public void encrypt(
      MultipartFile file, String password, EncryptionOptions options, HttpServletResponse response)
      throws IOException {
    run(file, password, "ENCRYPT", options, Map.of(), response);
  }

  /**
   * sign。
   *
   * @param file 本次操作使用的文件
   * @param password 用于本次文档或账户校验的口令
   * @param certificate 本次处理使用的证书
   * @param certificatePassword 解锁签名材料使用的口令，不是 PDF 的密码
   * @param alias 传入的 String 类型参数 alias
   * @param reason 传入的 String 类型参数 reason
   * @param location 传入的 String 类型参数 location
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public void sign(
      MultipartFile file,
      String password,
      MultipartFile certificate,
      String certificatePassword,
      String alias,
      String reason,
      String location,
      HttpServletResponse response)
      throws IOException {
    Map<String, Object> options = new LinkedHashMap<>();
    options.put("certificatePassword", certificatePassword);
    options.put("alias", alias);
    options.put("reason", reason);
    options.put("location", location);
    run(
        file,
        password,
        "SIGN",
        options,
        Collections.singletonMap("certificate.p12", certificate),
        response);
  }

  /**
   * verify。
   *
   * @param file 本次操作使用的文件
   * @param password 用于本次文档或账户校验的口令
   * @param trust 本次处理使用的信任
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public void verify(
      MultipartFile file, String password, MultipartFile trust, HttpServletResponse response)
      throws IOException {
    boolean present = trust != null && !trust.isEmpty();
    run(
        file,
        password,
        "VERIFY",
        Map.of("trust", present),
        present ? Map.of("trust.cer", trust) : Map.of(),
        response);
  }

  /**
   * remove。
   *
   * @param file 本次操作使用的文件
   * @param password 用于本次文档或账户校验的口令
   * @param confirmed 是否启用「confirmed」所对应的行为
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public void remove(
      MultipartFile file, String password, boolean confirmed, HttpServletResponse response)
      throws IOException {
    if (!confirmed) throw new IllegalArgumentException("需确认移除签名");
    run(file, password, "REMOVE", Map.of("confirmed", true), Map.of(), response);
  }

  /**
   * 处理 PDFService 中的 水印 操作。
   *
   * @param file 本次操作使用的文件
   * @param password 用于本次文档或账户校验的口令
   * @param text 本次处理的文本
   * @param image 用于绘制、处理或导出的图片资源
   * @param picture 传入的 MultipartFile 类型参数 picture
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public void watermark(
      MultipartFile file,
      String password,
      TextWatermark text,
      ImageWatermark image,
      MultipartFile picture,
      HttpServletResponse response)
      throws IOException {
    if (text != null) run(file, password, "WATERMARK_TEXT", text, Map.of(), response);
    else
      run(
          file,
          password,
          "WATERMARK_IMAGE",
          image.withImage(null),
          Collections.singletonMap("watermark.image", picture),
          response);
  }
}
