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

@RestController
@RequestMapping("/api/v1/pdf/ai/library")
@Tag(name = "PDF 文件库")
@ConditionalOnWebApplication
public class PdfLibraryController {
  private final AiRepository repository;
  private final AiDocuments documents;

  public PdfLibraryController(AiRepository repository, AiDocuments documents) {
    this.repository = repository;
    this.documents = documents;
  }

  @GetMapping
  @Operation(summary = "列出当前游客或账户空间的已保存 PDF")
  public List<LibraryPdf> list() {
    return repository.library();
  }

  @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  @ResponseStatus(HttpStatus.CREATED)
  @Operation(summary = "保存当前空间的 PDF 原文件，不调用 AI")
  public LibraryPdf save(@RequestPart MultipartFile file) throws IOException {
    return documents.saveToLibrary(file);
  }
}
