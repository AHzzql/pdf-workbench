package cn.edu.pdfworkbench.controller;

import cn.edu.pdfworkbench.service.PdfService;
import cn.edu.pdfworkbench.util.WordConversionUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/**
 * 处理批注、页面编排和格式转换，返回 PDF、压缩包或文档。
 */
@RestController
@RequestMapping(value = "/api/v1/pdf", consumes = "multipart/form-data")
@Tag(name = "批注、页面管理与转换")
public class PageToolsController {
  private final PdfService service;

  /**
   * 构造 PageToolsController，保存该组件运行时使用的依赖或初始参数。
   *
   * @param service 处理此接口业务的服务对象
   */
  public PageToolsController(PdfService service) {
    this.service = service;
  }

  /**
   * 接收并校验请求，在指定页写入文本便签。
   *
   * @param file 本次操作使用的文件
   * @param page 要处理的页面或页码
   * @param text 本次处理的文本
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  @PostMapping(value = "/annotations", produces = "application/pdf")
  @Operation(summary = "在指定页写入文本便签")
  public void annotate(
      @RequestPart MultipartFile file,
      @RequestParam int page,
      @RequestParam String text,
      HttpServletResponse response)
      throws IOException {
    service.annotate(file, page, text, response);
  }

  /**
   * 接收并校验请求，按上传顺序合并 PDF。
   *
   * @param files 参与本次处理的文件集合
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  @PostMapping(value = "/pages/merge", produces = "application/pdf")
  @Operation(summary = "按上传顺序合并 PDF")
  public void merge(@RequestPart List<MultipartFile> files, HttpServletResponse response)
      throws IOException {
    service.merge(files, response);
  }

  /**
   * 接收并校验请求，在指定页之后拆分，打包返回 PDF。
   *
   * @param file 本次操作使用的文件
   * @param cuts 传入的 String 类型参数 cuts
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  @PostMapping(value = "/pages/split", produces = "application/zip")
  @Operation(summary = "在指定页之后拆分，打包返回 PDF")
  public void split(
      @RequestPart MultipartFile file, @RequestParam String cuts, HttpServletResponse response)
      throws IOException {
    service.split(file, cuts, response);
  }

  /**
   * 按输出顺序应用页码与旋转设置，支持同一来源页被重复引用。
   *
   * @param file 本次操作使用的文件
   * @param pages 待处理页面的选择范围
   * @param rotation 调用方要求的旋转角度
   * @param pageEdits 本次处理使用的页面Edits
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  @PostMapping(value = "/pages/organize", produces = "application/pdf")
  @Operation(summary = "按指定顺序保留、复制或旋转页面")
  public void organize(
      @RequestPart MultipartFile file,
      @RequestParam String pages,
      @RequestParam(defaultValue = "0") int rotation,
      @io.swagger.v3.oas.annotations.Parameter(
              description = "可选的缩略图编辑顺序，例如 2@90,2@0,1@270；每项为原页码@顺时针角度")
          @RequestParam(required = false)
          String pageEdits,
      HttpServletResponse response)
      throws IOException {
    // pageEdits 按输出顺序记录原页码和旋转角度；同一原页可以重复出现，不能按页码去重。
    service.organize(file, pages, rotation, pageEdits, response);
  }

  /**
   * 接收并校验请求，以 144 DPI 将所选页渲染成 PNG 或 JPEG 并打包。
   *
   * @param file 本次操作使用的文件
   * @param password 用于本次文档或账户校验的口令
   * @param pages 待处理页面的选择范围
   * @param format 要求导出的文件格式
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  @PostMapping(value = "/convert/pdf-to-images", produces = "application/zip")
  @Operation(summary = "以 144 DPI 将所选页渲染成 PNG 或 JPEG 并打包")
  public void render(
      @RequestPart MultipartFile file,
      @RequestParam(required = false) String password,
      @RequestParam(required = false) String pages,
      @RequestParam(defaultValue = "PNG") String format,
      HttpServletResponse response)
      throws IOException {
    service.renderPages(file, password, pages, format, response);
  }

  /**
   * 接收并校验请求，按上传顺序将 PNG 或 JPEG 制作为多页 PDF。
   *
   * @param files 参与本次处理的文件集合
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  @PostMapping(value = "/convert/images-to-pdf", produces = "application/pdf")
  @Operation(summary = "按上传顺序将 PNG 或 JPEG 制作为多页 PDF")
  public void imagesToPdf(@RequestPart List<MultipartFile> files, HttpServletResponse response)
      throws IOException {
    service.imagesToPdf(files, response);
  }

  /**
   * 接收并校验请求，将 DOCX 排版导出为 PDF。
   *
   * @param file 本次操作使用的文件
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  @PostMapping(value = "/convert/word-to-pdf", produces = "application/pdf")
  @Operation(summary = "将 DOCX 排版导出为 PDF")
  public void wordToPdf(@RequestPart MultipartFile file, HttpServletResponse response)
      throws IOException {
    service.wordToPdf(file, response);
  }

  /**
   * 接收并校验请求，将 PDF 的文字、表格和图片转换为 DOCX。
   *
   * @param file 本次操作使用的文件
   * @param password 用于本次文档或账户校验的口令
   * @param pages 待处理页面的选择范围
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  @PostMapping(value = "/convert/pdf-to-word", produces = WordConversionUtils.DOCX_MIME)
  @Operation(summary = "将 PDF 的文字、表格和图片转换为 DOCX")
  public void pdfToWord(
      @RequestPart MultipartFile file,
      @RequestParam(required = false) String password,
      @RequestParam(required = false) String pages,
      HttpServletResponse response)
      throws IOException {
    service.pdfToWord(file, password, pages, response);
  }
}
