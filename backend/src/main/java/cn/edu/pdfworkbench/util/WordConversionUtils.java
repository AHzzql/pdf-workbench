package cn.edu.pdfworkbench.util;

import cn.edu.pdfworkbench.exception.ApiException;
import cn.edu.pdfworkbench.model.PageSelection;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationText;
import org.apache.poi.UnsupportedFileFormatException;
import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackageAccess;
import org.apache.poi.openxml4j.opc.PackageRelationshipCollection;
import org.apache.poi.openxml4j.opc.TargetMode;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTBookmark;
import stirling.software.officeconvert.OfficeConvert;

/**
 * 通过独立的文档转换进程处理 DOCX 与 PDF，并对选中页面保留可识别便签。
 */
public final class WordConversionUtils {
  public static final String DOCX_MIME =
      "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
  private static final String WORD_MAIN =
      "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml";
  private static final String HYPERLINK =
      "http://schemas.openxmlformats.org/officeDocument/2006/relationships/hyperlink";
  private static final Path WRITER = Path.of("/usr/bin/soffice");
  private static final String WORD_XML =
      "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
  private static final Pattern INVALID_XML_CONTROLS =
      Pattern.compile("[\\x00-\\x08\\x0B-\\x0C\\x0E-\\x1F]");

  /**
   * 构造 WordConversionUtils，使用类中定义的默认初始状态。
   */
  private WordConversionUtils() {}

  /**
   * wordToPDF。
   *
   * @param input 待读取或转换的输入
   * @param maxPages 页码集合的上限；等于上限时是否允许由下方校验决定
   * @return 本次操作得到的 Path
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public static Path wordToPdf(Path input, int maxPages) throws IOException {
    validateWord(input);
    if (!Files.isExecutable(WRITER))
      throw new ApiException(503, "OFFICE_UNAVAILABLE", "Word 转 PDF 需要已启用的 Writer 转换服务");
    Path job = input.getParent();
    var output = Files.createDirectory(job.resolve("office-output"));
    var builder =
        new ProcessBuilder(
            WRITER.toString(),
            "-env:UserInstallation=" + job.resolve("office-profile").toUri(),
            "--headless",
            "--nologo",
            "--norestore",
            "--convert-to",
            "pdf:writer_pdf_Export",
            "--outdir",
            output.toString(),
            input.toString());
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

  /**
   * 只读校验 DOCX 包、唯一正文部件及外部关系，不接受宏。
   *
   * @param input 待读取或转换的输入
   */
  static void validateWord(Path input) {
    try (var document = OPCPackage.open(input.toFile(), PackageAccess.READ)) {
      if (document.getPartsByContentType(WORD_MAIN).size() != 1) throw unsupportedWord();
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

  /**
   * requireNoExternalData。
   *
   * @param relationships 传入的 PackageRelationshipCollection 类型参数 relationships
   */
  private static void requireNoExternalData(PackageRelationshipCollection relationships) {
    for (var relationship : relationships) {
      if (relationship.getTargetMode() == TargetMode.EXTERNAL
          && !HYPERLINK.equals(relationship.getRelationshipType()))
        throw new ApiException(422, "WORD_EXTERNAL_DATA", "DOCX 含外部数据链接，请嵌入源数据后重新转换");
    }
  }

  /**
   * unsupportedWord。
   *
   * @return 本次操作得到的 ApiException
   */
  private static ApiException unsupportedWord() {
    return new ApiException(415, "UNSUPPORTED_FORMAT", "请选择有效的无宏 DOCX 文件");
  }

  /**
   * PDFToWord。
   *
   * @param pdf 输入 PDF 文档或其字节内容
   * @param password 用于本次文档或账户校验的口令
   * @param pages 待处理页面的选择范围
   * @param out 传入的 OutputStream 类型参数 out
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public static void pdfToWord(Path pdf, String password, String pages, OutputStream out)
      throws IOException {
    try (var document = PdfFiles.open(pdf, password)) {
      pdfToWord(document, pdf.toAbsolutePath().getParent(), pages, out);
    }
  }

  /** 转换时会移除未选页，传入的文档仅供当前转换任务使用。 */
  public static void pdfToWord(PDDocument document, Path job, String pages, OutputStream out)
      throws IOException {
    PdfFiles.requireExtraction(document);
    int pageCount = document.getNumberOfPages();
    var sourcePages = PageSelection.parse(pages, pageCount).pages();
    var selected = new HashSet<>(sourcePages);
    for (int page = pageCount; page >= 1; page--) {
      if (!selected.contains(page)) document.removePage(page - 1);
    }
    boolean hasContent = false;
    for (var page : document.getPages()) {
      if (page.hasContents() || !page.getAnnotations().isEmpty()) {
        hasContent = true;
        break;
      }
    }
    if (!hasContent) throw new ApiException(422, "NO_TEXT", "所选 PDF 页面为空");
    var notes = readNotes(document, sourcePages);
    if (notes.isEmpty()) {
      OfficeConvert.convert(
          document, out, OfficeConvert.Format.DOCX, OfficeConvert.Settings.defaults());
    } else {
      convertWithNotes(document, job, notes, out);
    }
  }

  /**
   * 承载 PDFNote 的结构化数据，字段由构造参数定义。
   */
  private record PdfNote(int outputPage, int sourcePage, String author, String text) {}

  /**
   * 提取非空便签，过滤不适合 XML 的字符并保存原页码与输出页码。
   *
   * @param document 待处理的文档或文档标识
   * @param sourcePages 参与本次处理的源数据页码集合集合
   * @return 按当前筛选或转换规则得到的 List&lt;PdfNote&gt;
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  private static List<PdfNote> readNotes(PDDocument document, List<Integer> sourcePages)
      throws IOException {
    var notes = new ArrayList<PdfNote>();
    for (int index = 0; index < sourcePages.size(); index++) {
      for (var annotation : document.getPage(index).getAnnotations()) {
        if (annotation instanceof PDAnnotationText note) {
          String text =
              INVALID_XML_CONTROLS.matcher(Objects.toString(note.getContents(), "")).replaceAll("");
          if (!text.isBlank()) {
            String author =
                INVALID_XML_CONTROLS
                    .matcher(Objects.toString(note.getTitlePopup(), ""))
                    .replaceAll("");
            notes.add(new PdfNote(index + 1, sourcePages.get(index), author, text));
          }
        }
      }
    }
    return notes;
  }

  /**
   * 转换带有Notes。
   *
   * @param pdf 输入 PDF 文档或其字节内容
   * @param job 传入的 Path 类型参数 job
   * @param notes 参与本次处理的notes集合
   * @param out 传入的 OutputStream 类型参数 out
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  private static void convertWithNotes(
      PDDocument pdf, Path job, List<PdfNote> notes, OutputStream out) throws IOException {
    Path intermediate = Files.createTempFile(job, "word-layout-", ".docx");
    try {
      try (var stream = Files.newOutputStream(intermediate)) {
        OfficeConvert.convert(
            pdf, stream, OfficeConvert.Format.DOCX, OfficeConvert.Settings.defaults());
      }
      try (var stream = Files.newInputStream(intermediate);
          var word = new XWPFDocument(stream)) {
        var anchors = new HashMap<String, CTBookmark>();
        // Stirling's per-page bookmarks also track pages that flow into a shared paragraph or
        // table.
        for (var element :
            word.getDocument()
                .getBody()
                .selectPath("declare namespace w='" + WORD_XML + "'; .//w:bookmarkStart")) {
          if (element instanceof CTBookmark bookmark) anchors.put(bookmark.getName(), bookmark);
        }
        var comments = word.createComments();
        for (int i = 0; i < notes.size(); i++) {
          PdfNote note = notes.get(i);
          var id = BigInteger.valueOf(i);
          var comment = comments.createComment(id);
          String author = note.author().isBlank() ? "PDF 便签" : note.author();
          var anchor = anchors.get("_Pg" + note.outputPage());
          if (anchor == null) {
            author += "（原 PDF 第 " + note.sourcePage() + " 页）";
            word.getLastParagraph().createRun().getCTR().addNewCommentReference().setId(id);
          } else {
            try (var cursor = anchor.newCursor()) {
              cursor.beginElement("r", WORD_XML);
              cursor.beginElement("commentReference", WORD_XML);
              cursor.insertAttributeWithValue("id", WORD_XML, id.toString());
            }
          }
          comment.setAuthor(author);
          for (String line : note.text().split("\\R", -1)) {
            comment.createParagraph().createRun().setText(line);
          }
        }
        word.write(out);
      }
    } finally {
      Files.deleteIfExists(intermediate);
    }
  }
}
