package cn.edu.pdfworkbench;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import cn.edu.pdfworkbench.controller.PageToolsController;
import cn.edu.pdfworkbench.exception.*;
import cn.edu.pdfworkbench.pdf.PdfExecutor;
import cn.edu.pdfworkbench.service.PdfService;
import cn.edu.pdfworkbench.util.PdfInfoUtils;
import cn.edu.pdfworkbench.util.PdfPageTools;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipInputStream;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 覆盖 PDF页面Tools 的预期行为、边界与失败分支。
 */
class PdfPageToolsTest {
  @TempDir Path dir;

  /**
   * PDF，供相关断言复用。
   *
   * @param name 传入的 String 类型参数 name
   * @param labels 传入的 String[] 类型参数 labels
   * @return 本次操作得到的 Path
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  Path pdf(String name, String... labels) throws Exception {
    Path path = dir.resolve(name);
    try (var document = new PDDocument()) {
      for (String label : labels) {
        var page = new PDPage(new PDRectangle(100, 70));
        document.addPage(page);
        try (var content = new PDPageContentStream(document, page)) {
          PdfTextUtilsTest.text(content, label, 10, 30, 12, Color.BLACK);
        }
      }
      document.save(path.toFile());
    }
    return path;
  }

  /**
   * labels，供相关断言复用。
   *
   * @param bytes 实际输入的原始字节
   * @return 按当前筛选或转换规则得到的 List&lt;String&gt;
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  List<String> labels(byte[] bytes) throws Exception {
    try (var doc = Loader.loadPDF(bytes)) {
      var stripper = new PDFTextStripper();
      List<String> result = new ArrayList<>();
      for (int i = 1; i <= doc.getNumberOfPages(); i++) {
        stripper.setStartPage(i); stripper.setEndPage(i);
        result.add(stripper.getText(doc).strip());
      }
      return result;
    }
  }

  /**
   * unzip，供相关断言复用。
   *
   * @param bytes 实际输入的原始字节
   * @return 按当前筛选或转换规则得到的 Map&lt;String, byte[]&gt;
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  Map<String, byte[]> unzip(byte[] bytes) throws IOException {
    Map<String, byte[]> entries = new LinkedHashMap<>();
    try (var in = new ZipInputStream(new ByteArrayInputStream(bytes))) {
      for (var entry = in.getNextEntry(); entry != null; entry = in.getNextEntry())
        entries.put(entry.getName(), in.readAllBytes());
    }
    return entries;
  }

  /**
   * 验证「roundTripsNote遇到Chosen页面不依赖Changing源数据」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test void roundTripsNoteOnChosenPageWithoutChangingSource() throws Exception {
    Path input = pdf("source.pdf", "One", "Two");
    Path output = dir.resolve("annotated.pdf");
    try (var doc = Loader.loadPDF(input.toFile()); var out = Files.newOutputStream(output)) {
      PdfPageTools.annotate(doc, 2, "复核本页金额", out);
    }
    var annotations = PdfInfoUtils.read(output,null).annotations();
    assertEquals(1, annotations.size());
    assertEquals("复核本页金额", annotations.getFirst().contents());
    assertEquals(2, annotations.getFirst().page());
    assertTrue(PdfInfoUtils.read(input,null).annotations().isEmpty());
  }

  /**
   * 验证「splitsAtMultipleBoundaries和Organizes不依赖Losing文本或旋转角度」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test void splitsAtMultipleBoundariesAndOrganizesWithoutLosingTextOrRotation() throws Exception {
    try (var doc = Loader.loadPDF(pdf("source.pdf", "A","B","C","D").toFile())) {
      var out = new ByteArrayOutputStream();
      PdfPageTools.split(doc, "1,3", out);
      var entries = unzip(out.toByteArray());
      assertEquals(List.of("pages-001-001.pdf","pages-002-003.pdf","pages-004-004.pdf"),
          List.copyOf(entries.keySet()));
      assertEquals(List.of("B","C"), labels(entries.get("pages-002-003.pdf")));
      doc.getPage(3).setRotation(90);
      out.reset();
      PdfPageTools.organize(doc, "4,1-2", 90, out);
      assertEquals(List.of("D","A","B"), labels(out.toByteArray()));
      try (var result = Loader.loadPDF(out.toByteArray())) {
        assertEquals(180, result.getPage(0).getRotation());
        assertEquals(90, result.getPage(1).getRotation());
      }
      assertThrows(PdfParameterException.class, () -> PdfPageTools.organize(doc,"2,1-2",0,out));
      assertThrows(PdfParameterException.class, () -> PdfPageTools.split(doc,"4",out));
    }
  }

  /**
   * 验证「roundTripsMixed图片Formats和RendersCroppedRotated页码集合」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test void roundTripsMixedImageFormatsAndRendersCroppedRotatedPages() throws Exception {
    var paths = new ArrayList<Path>();
    for (String format : List.of("png","jpg")) {
      var image = new BufferedImage(30, 20, BufferedImage.TYPE_INT_RGB);
      var graphics = image.createGraphics();
      graphics.setColor(format.equals("png") ? Color.BLUE : Color.RED);
      graphics.fillRect(0,0,30,20);
      graphics.dispose();
      Path path = dir.resolve("input-" + format);
      ImageIO.write(image,format,path.toFile());
      paths.add(path);
    }
    var out = new ByteArrayOutputStream();
    PdfPageTools.imagesToPdf(paths,300,out);
    try (var doc = Loader.loadPDF(out.toByteArray())) {
      assertEquals(2, doc.getNumberOfPages());
      doc.getPage(1).setCropBox(new PDRectangle(2,3,12,8));
      doc.getPage(1).setRotation(90);
      for (String format : List.of("JPEG","PNG")) {
        out.reset();
        PdfPageTools.render(doc,"2",format,out);
        var entries = unzip(out.toByteArray());
        String name = "page-002."+(format.equals("JPEG") ? "jpg" : "png");
        assertEquals(Set.of(name), entries.keySet());
        var image = ImageIO.read(new ByteArrayInputStream(entries.get(name)));
        assertEquals(16, image.getWidth());
        assertEquals(24, image.getHeight());
        assertTrue(new Color(image.getRGB(8,12)).getRed() > 220);
      }
    }
  }

  /**
   * 验证「拒绝Protected和FormRewrites和OversizeRenders」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test void rejectsProtectedAndFormRewritesAndOversizeRenders() throws Exception {
    var out = new ByteArrayOutputStream();
    try (var doc = Loader.loadPDF(pdf("form.pdf","One").toFile())) {
      doc.getDocumentCatalog().setAcroForm(new PDAcroForm(doc));
      assertEquals("FORM_NOT_SUPPORTED", assertThrows(ApiException.class,
          () -> PdfPageTools.organize(doc,"1",0,out)).code());
      doc.getPage(0).setCropBox(new PDRectangle(4000,4000));
      doc.getPage(0).setMediaBox(new PDRectangle(4000,4000));
      assertEquals("PIXEL_LIMIT", assertThrows(ApiException.class,
          () -> PdfPageTools.render(doc,"1","PNG",out)).code());
      var permission = new AccessPermission();
      permission.setCanExtractContent(false);
      doc.protect(new StandardProtectionPolicy("owner","reader",permission));
      doc.save(out);
    }
    try (var doc = Loader.loadPDF(out.toByteArray(),"reader")) {
      assertEquals("PDF_PERMISSION_DENIED", assertThrows(ApiException.class,
          () -> PdfPageTools.render(doc,"1","PNG",out)).code());
      assertEquals("PROTECTED_DOCUMENT", assertThrows(ApiException.class,
          () -> PdfPageTools.annotate(doc,1,"note",out)).code());
    }
  }

  /**
   * 验证「largePhotoFitsAnA4Sized页面和CanBeRenderedBack」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test void largePhotoFitsAnA4SizedPageAndCanBeRenderedBack() throws Exception {
    Path path = dir.resolve("phone-photo.jpg");
    assertTrue(ImageIO.write(new BufferedImage(4000, 3000, BufferedImage.TYPE_INT_RGB), "jpg", path.toFile()));
    var out = new ByteArrayOutputStream();
    PdfPageTools.imagesToPdf(List.of(path), 300, out);
    try (var doc = Loader.loadPDF(out.toByteArray())) {
      var page = doc.getPage(0);
      assertEquals(PDRectangle.A4.getWidth(), page.getMediaBox().getHeight(), 0.01);
      assertTrue(page.getMediaBox().getWidth() <= PDRectangle.A4.getHeight());
      assertEquals(4d / 3, page.getMediaBox().getWidth() / page.getMediaBox().getHeight(), 0.01);
      out.reset();
      PdfPageTools.render(doc, "1", "JPEG", out);
      assertTrue(unzip(out.toByteArray()).containsKey("page-001.jpg"));
    }
  }

  /**
   * 验证「mergeThroughMultipart和工作进程保留顺序和CleansJobDirectory」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test void mergeThroughMultipartAndWorkerPreservesOrderAndCleansJobDirectory() throws Exception {
    var one = new MockMultipartFile("files","../../same.pdf","application/pdf",
        Files.readAllBytes(pdf("first.pdf","Z")));
    var two = new MockMultipartFile("files","../../same.pdf","application/pdf",
        Files.readAllBytes(pdf("second.pdf","A","B")));
    Path jobs = Files.createDirectory(dir.resolve("jobs"));
    try (var executor = new PdfExecutor(new ObjectMapper(),1,3,1024*1024,jobs.toString())) {
      var mvc = MockMvcBuilders.standaloneSetup(new PageToolsController(new PdfService(executor)))
          .setControllerAdvice(new ApiExceptionHandler()).build();
      String endpoint = "/api/v1/pdf/pages/merge";
      byte[] bytes = mvc.perform(multipart(endpoint).file(one).file(two)).andExpect(status().isOk())
          .andExpect(header().string("Content-Disposition","attachment; filename=\"merged.pdf\""))
          .andReturn().getResponse().getContentAsByteArray();
      assertEquals(List.of("Z","A","B"),labels(bytes));
      mvc.perform(multipart(endpoint).file(one)).andExpect(status().isBadRequest());
      mvc.perform(multipart(endpoint).file(two).file(two)).andExpect(status().isPayloadTooLarge());
      try (var entries = Files.list(jobs)) { assertEquals(0,entries.count()); }
    }
  }
}
