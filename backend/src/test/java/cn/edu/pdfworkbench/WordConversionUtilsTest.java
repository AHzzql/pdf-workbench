package cn.edu.pdfworkbench;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import cn.edu.pdfworkbench.controller.PageToolsController;
import cn.edu.pdfworkbench.exception.ApiException;
import cn.edu.pdfworkbench.exception.ApiExceptionHandler;
import cn.edu.pdfworkbench.pdf.PdfExecutor;
import cn.edu.pdfworkbench.service.PdfService;
import cn.edu.pdfworkbench.util.WordConversionUtils;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationText;
import org.apache.poi.xwpf.extractor.XWPFWordExtractor;
import org.apache.poi.xwpf.usermodel.XWPFComment;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTBookmark;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.w3c.dom.Element;

/**
 * 覆盖 WordConversionUtils 的预期行为、边界与失败分支。
 */
class WordConversionUtilsTest {
  @TempDir Path dir;

  /**
   * 验证「convertsActualPDF页码集合IntoEditableWord段落」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test void convertsActualPdfPagesIntoEditableWordParagraphs() throws Exception {
    Path input = dir.resolve("source.pdf");
    try (var pdf = new PDDocument()) {
      for (String label : new String[] {"First section", "Second section", "Third section"}) {
        var page = new PDPage();
        pdf.addPage(page);
        try (var canvas = new PDPageContentStream(pdf, page)) {
          PdfTextUtilsTest.text(canvas, label, 60, 700, 12, Color.BLACK);
        }
        var note = new PDAnnotationText();
        note.setContents("便签：" + label);
        note.setRectangle(new PDRectangle(60, 675, 18, 18));
        page.getAnnotations().add(note);
      }
      pdf.save(input.toFile());
    }
    var output = new ByteArrayOutputStream();
    WordConversionUtils.pdfToWord(input, null, "1,3", output);
    try (var word = new XWPFDocument(new ByteArrayInputStream(output.toByteArray()));
        var textReader = new XWPFWordExtractor(word)) {
      String text = textReader.getText();
      assertTrue(text.contains("First section") && text.contains("Third section"), text);
      assertTrue(text.indexOf("First section") < text.indexOf("Third section"), text);
      assertFalse(text.contains("Second section"), text);
      assertNotNull(word.getDocComments(), "Selected page notes must become Word comments");
      assertEquals(List.of("便签：First section", "便签：Third section"),
          word.getDocComments().getComments().stream().map(XWPFComment::getText).toList());
      var namespace = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
      var bookmark = word.getDocument().getBody().selectPath(
          "declare namespace w='" + namespace + "'; .//w:bookmarkStart");
      var second = Arrays.stream(bookmark).map(CTBookmark.class::cast)
          .filter(b -> "_Pg2".equals(b.getName())).findFirst().orElseThrow();
      var reference = (Element) second.getDomNode().getPreviousSibling().getFirstChild();
      assertEquals("commentReference", reference.getLocalName());
      assertEquals("1", reference.getAttributeNS(namespace, "id"));
    }
  }

  /**
   * 验证「拒绝AnEntirelyBlankPDF」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test void rejectsAnEntirelyBlankPdf() throws Exception {
    Path input = dir.resolve("blank.pdf");
    try (var pdf = new PDDocument()) {
      pdf.addPage(new PDPage());
      pdf.save(input.toFile());
    }
    var output = new ByteArrayOutputStream();
    var error = assertThrows(ApiException.class,
        () -> WordConversionUtils.pdfToWord(input, null, "", output));
    assertEquals("NO_TEXT", error.code());
    assertEquals(0, output.size());
  }

  /**
   * 验证「保留Editable表格和EmbeddedPicture」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test void preservesEditableTableAndEmbeddedPicture() throws Exception {
    Path input = dir.resolve("layout.pdf");
    try (var pdf = new PDDocument()) {
      var page = new PDPage();
      pdf.addPage(page);
      var picture = new BufferedImage(32, 24, BufferedImage.TYPE_INT_RGB);
      var graphics = picture.createGraphics();
      graphics.setColor(Color.BLUE);
      graphics.fillRect(0, 0, 32, 24);
      graphics.dispose();
      try (var canvas = new PDPageContentStream(pdf, page)) {
        PdfTextUtilsTest.text(canvas, "Quarterly report", 60, 720, 18, Color.BLACK);
        canvas.addRect(60, 620, 200, 60);
        canvas.moveTo(160, 620);
        canvas.lineTo(160, 680);
        canvas.moveTo(60, 650);
        canvas.lineTo(260, 650);
        canvas.stroke();
        PdfTextUtilsTest.text(canvas, "Item", 66, 659, 11, Color.BLACK);
        PdfTextUtilsTest.text(canvas, "Units", 166, 659, 11, Color.BLACK);
        PdfTextUtilsTest.text(canvas, "Paper", 66, 629, 11, Color.BLACK);
        PdfTextUtilsTest.text(canvas, "42", 166, 629, 11, Color.BLACK);
        canvas.drawImage(LosslessFactory.createFromImage(pdf, picture), 60, 510, 96, 72);
      }
      var note = new PDAnnotationText();
      note.setTitlePopup("Reviewer");
      note.setContents("复核表格\n核对数量");
      note.setRectangle(new PDRectangle(60, 695, 18, 18));
      page.getAnnotations().add(note);
      pdf.save(input.toFile());
    }
    Path jobs = Files.createDirectory(dir.resolve("jobs"));
    byte[] output;
    try (var executor = new PdfExecutor(new ObjectMapper(), 1, 30, 1024 * 1024, jobs.toString())) {
      var mvc = MockMvcBuilders.standaloneSetup(new PageToolsController(new PdfService(executor)))
          .setControllerAdvice(new ApiExceptionHandler()).build();
      var file = new MockMultipartFile("file", "layout.pdf", "application/pdf", Files.readAllBytes(input));
      output = mvc.perform(multipart("/api/v1/pdf/convert/pdf-to-word").file(file))
          .andExpect(status().isOk())
          .andExpect(content().contentType(WordConversionUtils.DOCX_MIME))
          .andExpect(header().string("Content-Disposition", "attachment; filename=\"pdf-converted.docx\""))
          .andReturn().getResponse().getContentAsByteArray();
    }
    try (var word = new XWPFDocument(new ByteArrayInputStream(output))) {
      assertTrue(word.getParagraphs().stream().anyMatch(p -> p.getText().contains("Quarterly report")));
      assertFalse(word.getAllPictures().isEmpty(), "The document lost its embedded picture");
      assertEquals(1, word.getTables().size(), "The grid must be a Word table, not flattened text");
      assertEquals("Item", word.getTables().getFirst().getRow(0).getCell(0).getText().strip());
      assertEquals("42", word.getTables().getFirst().getRow(1).getCell(1).getText().strip());
      assertEquals("Reviewer", word.getDocComments().getComment(0).getAuthor());
      assertEquals("复核表格\n核对数量", word.getDocComments().getComment(0).getText().strip());
    }
  }

  /**
   * 验证「保留An图片仅页面不依赖InventingEditable文本」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test void preservesAnImageOnlyPageWithoutInventingEditableText() throws Exception {
    Path input = dir.resolve("scan.pdf");
    try (var pdf = new PDDocument()) {
      var page = new PDPage();
      pdf.addPage(page);
      var image = new BufferedImage(120, 80, BufferedImage.TYPE_INT_RGB);
      try (var canvas = new PDPageContentStream(pdf, page)) {
        canvas.drawImage(LosslessFactory.createFromImage(pdf, image), 48, 100, 480, 320);
      }
      pdf.save(input.toFile());
    }
    var output = new ByteArrayOutputStream();
    WordConversionUtils.pdfToWord(input, null, "", output);
    try (var word = new XWPFDocument(new ByteArrayInputStream(output.toByteArray()));
        var textReader = new XWPFWordExtractor(word)) {
      assertEquals(1, word.getAllPictures().size());
      assertTrue(textReader.getText().isBlank());
    }
  }

  /**
   * 验证「拒绝Wrong格式之前Calling写入器」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test void rejectsWrongFormatBeforeCallingWriter() throws Exception {
    Path input = Files.writeString(dir.resolve("input.docx"), "not a Word document");
    var error = assertThrows(ApiException.class, () -> WordConversionUtils.wordToPdf(input, 300));
    assertEquals("UNSUPPORTED_FORMAT", error.code());
  }

  /**
   * 验证「拒绝Word带有AnExternalDataRelationship之前Calling写入器」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test void rejectsWordWithAnExternalDataRelationshipBeforeCallingWriter() throws Exception {
    Path input = dir.resolve("input.docx");
    try (var word = new XWPFDocument(); var output = Files.newOutputStream(input)) {
      word.createParagraph().createRun().setText("Internal document");
      word.getPackagePart().addExternalRelationship("https://example.invalid/reference.png",
          "http://schemas.openxmlformats.org/officeDocument/2006/relationships/image");
      word.write(output);
    }
    var error = assertThrows(ApiException.class, () -> WordConversionUtils.wordToPdf(input, 300));
    assertEquals("WORD_EXTERNAL_DATA", error.code());
  }
}
