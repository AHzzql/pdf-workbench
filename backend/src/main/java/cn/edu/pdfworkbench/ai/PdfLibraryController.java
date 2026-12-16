package cn.edu.pdfworkbench.ai;

import cn.edu.pdfworkbench.ai.AiTypes.LibraryPdf;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.IOException;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/**
 * 提供文件库列表与 PDF 上传接口，文件入库不代表索引已就绪。
 */
@RestController
@RequestMapping("/api/v1/pdf/ai/library")
@Tag(name = "PDF 文件库")
@ConditionalOnWebApplication
public class PdfLibraryController {
  private final AiRepository repository;
  private final AiDocuments documents;

  /**
   * 构造 PdfLibraryController，保存该组件运行时使用的依赖或初始参数。
   *
   * @param repository 本组件使用的数据仓储
   * @param documents 本次处理使用的文档
   */
  public PdfLibraryController(AiRepository repository, AiDocuments documents) {
    this.repository = repository;
    this.documents = documents;
  }

  /**
   * 接收并校验请求，列出当前游客或账户空间的已保存 PDF。
   *
   * @return 按当前筛选或转换规则得到的 List&lt;LibraryPdf&gt;
   */
  @GetMapping
  @Operation(summary = "列出当前游客或账户空间的已保存 PDF")
  public List<LibraryPdf> list() {
    return repository.library();
  }

  /**
   * 接收并校验请求，保存当前空间的 PDF 原文件，不调用 AI。
   *
   * @param file 本次操作使用的文件
   * @return 本次操作得到的 LibraryPdf
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  @ResponseStatus(HttpStatus.CREATED)
  @Operation(summary = "保存当前空间的 PDF 原文件，不调用 AI")
  public LibraryPdf save(@RequestPart MultipartFile file) throws IOException {
    return documents.saveToLibrary(file);
  }
}
