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

@RestController
@RequestMapping(value = "/api/v1/pdf", consumes = "multipart/form-data")
@Tag(name = "批注、页面管理与转换")
public class PageToolsController {
  private final PdfService service;

  public PageToolsController(PdfService service) { this.service = service; }

  @PostMapping(value = "/annotations", produces = "application/pdf")
  @Operation(summary = "在指定页写入文本便签")
  public void annotate(@RequestPart MultipartFile file, @RequestParam int page,
      @RequestParam String text, HttpServletResponse response) throws IOException {
    service.annotate(file, page, text, response);
  }

  @PostMapping(value = "/pages/merge", produces = "application/pdf")
  @Operation(summary = "按上传顺序合并 PDF")
  public void merge(@RequestPart List<MultipartFile> files, HttpServletResponse response) throws IOException {
    service.merge(files, response);
  }

  @PostMapping(value = "/pages/split", produces = "application/zip")
  @Operation(summary = "在指定页之后拆分，打包返回 PDF")
  public void split(@RequestPart MultipartFile file, @RequestParam String cuts,
      HttpServletResponse response) throws IOException {
    service.split(file, cuts, response);
  }

  @PostMapping(value = "/pages/organize", produces = "application/pdf")
  @Operation(summary = "按指定顺序保留、复制或旋转页面")
  public void organize(@RequestPart MultipartFile file, @RequestParam String pages,
      @RequestParam(defaultValue = "0") int rotation,
      @io.swagger.v3.oas.annotations.Parameter(description = "可选的缩略图编辑顺序，例如 2@90,2@0,1@270；每项为原页码@顺时针角度")
      @RequestParam(required = false) String pageEdits, HttpServletResponse response) throws IOException {
    service.organize(file, pages, rotation, pageEdits, response);
  }

  @PostMapping(value = "/convert/pdf-to-images", produces = "application/zip")
  @Operation(summary = "以 144 DPI 将所选页渲染成 PNG 或 JPEG 并打包")
  public void render(@RequestPart MultipartFile file, @RequestParam(required = false) String password,
      @RequestParam(required = false) String pages, @RequestParam(defaultValue = "PNG") String format,
      HttpServletResponse response) throws IOException {
    service.renderPages(file, password, pages, format, response);
  }

  @PostMapping(value = "/convert/images-to-pdf", produces = "application/pdf")
  @Operation(summary = "按上传顺序将 PNG 或 JPEG 制作为多页 PDF")
  public void imagesToPdf(@RequestPart List<MultipartFile> files, HttpServletResponse response) throws IOException {
    service.imagesToPdf(files, response);
  }

  @PostMapping(value = "/convert/word-to-pdf", produces = "application/pdf")
  @Operation(summary = "将 DOCX 排版导出为 PDF")
  public void wordToPdf(@RequestPart MultipartFile file, HttpServletResponse response) throws IOException {
    service.wordToPdf(file, response);
  }

  @PostMapping(value = "/convert/pdf-to-word", produces = WordConversionUtils.DOCX_MIME)
  @Operation(summary = "将 PDF 中可提取的文字按页和段落导出为可编辑 DOCX")
  public void pdfToWord(@RequestPart MultipartFile file, @RequestParam(required = false) String password,
      @RequestParam(required = false) String pages, HttpServletResponse response) throws IOException {
    service.pdfToWord(file, password, pages, response);
  }
}
