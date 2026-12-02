package cn.edu.pdfworkbench;

import static org.junit.jupiter.api.Assertions.*;

import cn.edu.pdfworkbench.exception.ApiException;
import cn.edu.pdfworkbench.util.WordConversionUtils;
import java.awt.Color;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WordConversionUtilsTest {
  @TempDir Path dir;

  @Test void convertsActualPdfPagesIntoEditableWordParagraphs() throws Exception {
    Path input = dir.resolve("source.pdf");
    try (var pdf = new PDDocument()) {
      for (String label : new String[] {"First section", "Second section", "Third section"}) {
        var page = new PDPage();
        pdf.addPage(page);
        try (var canvas = new PDPageContentStream(pdf, page)) {
          PdfTextUtilsTest.text(canvas, label, 60, 700, 12, Color.BLACK);
        }
      }
      pdf.save(input.toFile());
    }
    var output = new ByteArrayOutputStream();
    WordConversionUtils.pdfToWord(input, null, "1,3", output);
    try (var word = new XWPFDocument(new ByteArrayInputStream(output.toByteArray()))) {
      assertEquals(2, word.getParagraphs().size());
      assertEquals("First section", word.getParagraphs().get(0).getText());
      assertEquals("Third section", word.getParagraphs().get(1).getText());
      assertTrue(word.getParagraphs().get(1).isPageBreak());
    }
  }

  @Test void returnsNoTextForPdfWithoutTextLayer() throws Exception {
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

  @Test void rejectsWrongFormatBeforeCallingWriter() throws Exception {
    Path input = Files.writeString(dir.resolve("input.docx"), "not a Word document");
    var error = assertThrows(ApiException.class, () -> WordConversionUtils.wordToPdf(input, 300));
    assertEquals("UNSUPPORTED_FORMAT", error.code());
  }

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
