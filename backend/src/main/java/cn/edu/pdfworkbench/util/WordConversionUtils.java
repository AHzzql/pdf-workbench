package cn.edu.pdfworkbench.util;

import cn.edu.pdfworkbench.exception.ApiException;
import cn.edu.pdfworkbench.model.TextOptions;
import cn.edu.pdfworkbench.model.TextResult;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.apache.pdfbox.Loader;
import org.apache.poi.UnsupportedFileFormatException;
import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackageAccess;
import org.apache.poi.openxml4j.opc.PackageRelationshipCollection;
import org.apache.poi.openxml4j.opc.TargetMode;
import org.apache.poi.xwpf.usermodel.XWPFDocument;

public final class WordConversionUtils {
  public static final String DOCX_MIME =
      "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
  private static final String WORD_MAIN =
      "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml";
  private static final String HYPERLINK =
      "http://schemas.openxmlformats.org/officeDocument/2006/relationships/hyperlink";
  private static final Path WRITER = Path.of("/usr/bin/soffice");
  private static final Pattern INVALID_XML_CONTROLS = Pattern.compile("[\\x00-\\x08\\x0B-\\x0C\\x0E-\\x1F]");

  private WordConversionUtils() {}

  public static Path wordToPdf(Path input, int maxPages) throws IOException {
    validateWord(input);
    if (!Files.isExecutable(WRITER))
      throw new ApiException(503, "OFFICE_UNAVAILABLE", "Word 转 PDF 需要已启用的 Writer 转换服务");
    Path job = input.getParent();
    var output = Files.createDirectory(job.resolve("office-output"));
    var builder = new ProcessBuilder(
        WRITER.toString(), "-env:UserInstallation=" + job.resolve("office-profile").toUri(),
        "--headless", "--nologo", "--norestore", "--convert-to", "pdf:writer_pdf_Export",
        "--outdir", output.toString(), input.toString());
    builder.directory(job.toFile());
    builder.environment().put("HOME", job.toString());
    builder.environment().put("XDG_CACHE_HOME", job.resolve("office-cache").toString());
    builder.redirectOutput(ProcessBuilder.Redirect.DISCARD);
    builder.redirectError(ProcessBuilder.Redirect.DISCARD);
    Process writer = builder.start();
    writer.getOutputStream().close();
    Path pdf = output.resolve("input.pdf");
    try {
      if (writer.waitFor() != 0 || !Files.isRegularFile(pdf))
        throw new ApiException(422, "WORD_CONVERSION_FAILED", "Writer 未能将此 DOCX 转为 PDF");
    } catch (InterruptedException e) {
      writer.destroyForcibly();
      Thread.currentThread().interrupt();
      throw new ApiException(503, "PDF_INTERRUPTED", "文档转换已中断");
    }
    try (var converted = Loader.loadPDF(pdf.toFile())) {
      if (converted.getNumberOfPages() > maxPages)
        throw new ApiException(413, "PAGE_LIMIT", "转换后的 PDF 超过 " + maxPages + " 页");
    }
    return pdf;
  }

  static void validateWord(Path input) {
    try (var document = OPCPackage.open(input.toFile(), PackageAccess.READ)) {
      if (document.getPartsByContentType(WORD_MAIN).size() != 1)
        throw unsupportedWord();
      requireNoExternalData(document.getRelationships());
      for (var part : document.getParts()) {
        if (part.getPartName().getName().toLowerCase(Locale.ROOT).endsWith("/vbaproject.bin"))
          throw unsupportedWord();
        if (!part.isRelationshipPart()) requireNoExternalData(part.getRelationships());
      }
    } catch (IOException | InvalidFormatException | UnsupportedFileFormatException e) {
      throw unsupportedWord();
    }
  }

  private static void requireNoExternalData(PackageRelationshipCollection relationships) {
    for (var relationship : relationships) {
      if (relationship.getTargetMode() == TargetMode.EXTERNAL
          && !HYPERLINK.equals(relationship.getRelationshipType()))
        throw new ApiException(422, "WORD_EXTERNAL_DATA", "DOCX 含外部数据链接，请嵌入源数据后重新转换");
    }
  }

  private static ApiException unsupportedWord() {
    return new ApiException(415, "UNSUPPORTED_FORMAT", "请选择有效的无宏 DOCX 文件");
  }

  public static void pdfToWord(Path pdf, String password, String pages, OutputStream out)
      throws IOException {
    var content = PdfTextUtils.extract(pdf, password, new TextOptions(pages, true)).pages();
    if (content.stream().allMatch(page -> page.text().isBlank()))
      throw new ApiException(422, "NO_TEXT", "所选页没有可提取文字，扫描图像不支持转为可编辑 Word");
    if (content.stream().mapToLong(page -> page.text().length()).sum() > 2_000_000)
      throw new ApiException(413, "TEXT_LIMIT", "文字量超过 Word 导出上限，请分段转换");
    try (var word = new XWPFDocument()) {
      for (int i = 0; i < content.size(); i++) {
        var page = content.get(i);
        var paragraphs = page.paragraphs().stream().map(TextResult.Paragraph::text).toList();
        if (paragraphs.isEmpty()) paragraphs = List.of(page.text());
        for (int j = 0; j < paragraphs.size(); j++) {
          var paragraph = word.createParagraph();
          if (i > 0 && j == 0) paragraph.setPageBreak(true);
          var run = paragraph.createRun();
          String text = INVALID_XML_CONTROLS.matcher(paragraphs.get(j)).replaceAll("");
          String[] lines = text.split("\\R", -1);
          for (int k = 0; k < lines.length; k++) {
            if (k > 0) run.addBreak();
            run.setText(lines[k]);
          }
        }
      }
      word.write(out);
    }
  }
}
