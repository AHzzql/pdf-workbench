package cn.edu.pdfworkbench;

import static org.junit.jupiter.api.Assertions.*;

import cn.edu.pdfworkbench.exception.PdfProcessingException;
import cn.edu.pdfworkbench.model.EncryptionOptions;
import cn.edu.pdfworkbench.model.TextOptions;
import cn.edu.pdfworkbench.util.PdfEncryptionUtils;
import cn.edu.pdfworkbench.util.PdfInfoUtils;
import cn.edu.pdfworkbench.util.PdfTextUtils;
import java.awt.Color;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * 覆盖 PDFEncryptionUtils 的预期行为、边界与失败分支。
 */
class PdfEncryptionUtilsTest {
  @TempDir Path directory;

  /**
   * 示例，供相关断言复用。
   *
   * @return 本次操作得到的 Path
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  private Path sample() throws Exception {
    Path input = directory.resolve("source.pdf");
    try (var document = new PDDocument()) {
      var page = new PDPage();
      document.addPage(page);
      try (var content = new PDPageContentStream(document, page)) {
        PdfTextUtilsTest.text(content, "Encryption test", 60, 700, 12, Color.BLACK);
      }
      document.save(input.toFile());
    }
    return input;
  }

  /**
   * 验证「shared文档ChecksPermissions不依赖ClosingTheCaller文档」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test
  void sharedDocumentChecksPermissionsWithoutClosingTheCallerDocument() throws Exception {
    Path file = directory.resolve("restricted.pdf");
    PdfEncryptionUtils.encrypt(sample(), null, file, new EncryptionOptions("reader", "owner", 256, true, false, false));
    try (var doc = Loader.loadPDF(file.toFile(), "reader")) {
      assertEquals("PDF_PERMISSION_DENIED", assertThrows(PdfProcessingException.class,
          () -> PdfTextUtils.extract(doc, new TextOptions(null, true))).getCode());
      assertEquals("PDF_PERMISSION_DENIED", assertThrows(PdfProcessingException.class,
          () -> PdfInfoUtils.bookmarks(doc)).getCode());
      assertFalse(doc.getDocument().isClosed());
    }
  }

  /**
   * configurations，供相关断言复用。
   *
   * @return 按当前筛选或转换规则得到的 Stream&lt;org.junit.jupiter.params.provider.Arguments&gt;
   */
  static Stream<org.junit.jupiter.params.provider.Arguments> configurations() {
    return Stream.of(128, 256)
        .flatMap(
            bits ->
                java.util.stream.IntStream.range(0, 8)
                    .mapToObj(
                        flags -> org.junit.jupiter.params.provider.Arguments.of(bits, flags)));
  }

  /**
   * 验证「encrypts带有IndependentPermissions」场景的行为与断言。
   *
   * @param bits 传入的 int 类型参数 bits
   * @param flags 正则匹配选项的组合值
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @ParameterizedTest
  @MethodSource("configurations")
  void encryptsWithIndependentPermissions(int bits, int flags) throws Exception {
    Path input = sample(), output = directory.resolve("encrypted.pdf");
    byte[] original = Files.readAllBytes(input);
    boolean print = (flags & 1) != 0, copy = (flags & 2) != 0, modify = (flags & 4) != 0;
    PdfEncryptionUtils.encrypt(
        input, null, output, new EncryptionOptions("reader", "owner", bits, print, copy, modify));
    assertArrayEquals(original, Files.readAllBytes(input));
    try (var document = Loader.loadPDF(output.toFile(), "reader")) {
      assertTrue(document.isEncrypted());
      assertEquals(bits, document.getEncryption().getLength());
      assertEquals(
          bits == 128 ? "AESV2" : "AESV3",
          document.getEncryption().getStdCryptFilterDictionary().getCryptFilterMethod().getName());
      var permission = document.getCurrentAccessPermission();
      assertEquals(print, permission.canPrint());
      assertEquals(print, permission.canPrintFaithful());
      assertEquals(copy, permission.canExtractContent());
      assertEquals(modify, permission.canModify());
      assertEquals(modify, permission.canModifyAnnotations());
      assertEquals(modify, permission.canFillInForm());
      assertEquals(modify, permission.canAssembleDocument());
      assertTrue(permission.isReadOnly());
    }
    try (var document = Loader.loadPDF(output.toFile(), "owner")) {
      assertTrue(document.getCurrentAccessPermission().isOwnerPermission());
      assertFalse(document.getCurrentAccessPermission().isReadOnly());
      assertTrue(
          new org.apache.pdfbox.text.PDFTextStripper()
              .getText(document)
              .contains("Encryption test"));
    }
    assertThrows(
        org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException.class,
        () -> Loader.loadPDF(output.toFile(), "incorrect"));
  }

  /**
   * 验证「拒绝无效Parameters和保留已存在文件」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test
  void rejectsInvalidParametersAndPreservesExistingFiles() throws Exception {
    Path input = sample(), output = Files.writeString(directory.resolve("output.pdf"), "existing");
    var invalid = new EncryptionOptions("reader", "owner", 64, true, true, true);
    assertThrows(
        IllegalArgumentException.class,
        () -> PdfEncryptionUtils.encrypt(input, null, output, invalid));
    assertEquals("existing", Files.readString(output));
    var valid = new EncryptionOptions("", "owner", 256, true, true, true);
    assertThrows(
        IllegalArgumentException.class,
        () -> PdfEncryptionUtils.encrypt(input, null, input, valid));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            PdfEncryptionUtils.encrypt(
                input, null, output, new EncryptionOptions("same", "same", 128, true, true, true)));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            PdfEncryptionUtils.encrypt(
                input, null, output, new EncryptionOptions("", "", 128, true, true, true)));
    assertFalse(valid.toString().contains("owner"));
  }

  /**
   * 验证「要求归属方PermissionToReplaceEncryption」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test
  void requiresOwnerPermissionToReplaceEncryption() throws Exception {
    Path input = sample(),
        encrypted = directory.resolve("encrypted.pdf"),
        output = directory.resolve("again.pdf");
    var options = new EncryptionOptions("reader", "owner", 256, true, true, true);
    PdfEncryptionUtils.encrypt(input, null, encrypted, options);
    var error =
        assertThrows(
            PdfProcessingException.class,
            () -> PdfEncryptionUtils.encrypt(encrypted, "reader", output, options));
    assertEquals("PDF_PERMISSION_DENIED", error.getCode());
    assertThrows(
        PdfProcessingException.class,
        () -> PdfEncryptionUtils.encrypt(encrypted, "wrong", output, options));
    PdfEncryptionUtils.encrypt(
        encrypted,
        "owner",
        output,
        new EncryptionOptions("new", "new-owner", 128, false, false, false));
    try (var document = Loader.loadPDF(output.toFile(), "new")) {
      assertEquals(128, document.getEncryption().getLength());
    }
  }

  /**
   * 验证「validates密码Encoding和Supports为空User密码」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test
  void validatesPasswordEncodingAndSupportsEmptyUserPassword() throws Exception {
    Path input = sample(), output = directory.resolve("unicode.pdf");
    assertThrows(
        IllegalArgumentException.class,
        () ->
            PdfEncryptionUtils.encrypt(
                input, null, output, new EncryptionOptions("中文", "owner", 128, true, true, true)));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            PdfEncryptionUtils.encrypt(
                input,
                null,
                output,
                new EncryptionOptions("a".repeat(128), "owner", 256, true, true, true)));
    PdfEncryptionUtils.encrypt(
        input, null, output, new EncryptionOptions("中文", "所有者", 256, true, true, true));
    try (var document = Loader.loadPDF(output.toFile(), "中文")) {
      assertTrue(document.isEncrypted());
    }
    Path empty = directory.resolve("empty-password.pdf");
    PdfEncryptionUtils.encrypt(
        input, null, empty, new EncryptionOptions("", "owner", 128, false, false, false));
    try (var document = Loader.loadPDF(empty.toFile())) {
      assertFalse(document.getCurrentAccessPermission().canPrint());
    }
  }

  /**
   * 验证「refusesSigned文件和CleansFailed输出」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test
  void refusesSignedFilesAndCleansFailedOutput() throws Exception {
    Path signed = directory.resolve("signed.pdf");
    try (var document = new PDDocument()) {
      document.addPage(new PDPage());
      var form = new org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm(document);
      document.getDocumentCatalog().setAcroForm(form);
      var field = new org.apache.pdfbox.pdmodel.interactive.form.PDSignatureField(form);
      field.setValue(new org.apache.pdfbox.pdmodel.interactive.digitalsignature.PDSignature());
      form.getFields().add(field);
      document.save(signed.toFile());
    }
    Path output = directory.resolve("out.pdf");
    var options = new EncryptionOptions("reader", "owner", 128, true, true, true);
    var error =
        assertThrows(
            PdfProcessingException.class,
            () -> PdfEncryptionUtils.encrypt(signed, null, output, options));
    assertEquals("SIGNED_DOCUMENT", error.getCode());
    assertFalse(Files.exists(output));
    Path input = sample();
    assertThrows(
        java.io.IOException.class,
        () ->
            PdfEncryptionUtils.encrypt(input, null, directory.resolve("missing/out.pdf"), options));
    try (var files = Files.list(directory)) {
      assertFalse(files.anyMatch(path -> path.getFileName().toString().endsWith(".tmp")));
    }
  }
}
