package cn.edu.pdfworkbench.util;

import cn.edu.pdfworkbench.exception.PdfProcessingException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;

/**
 * 封装 PDF文件 的状态与操作，供所属模块复用。
 */
public final class PdfFiles {
  /**
   * 构造 PdfFiles，使用类中定义的默认初始状态。
   */
  private PdfFiles() {}

  /**
   * 判断是否具有Header。
   *
   * @param input 待读取或转换的输入
   * @return 条件满足时为 true，否则为 false
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public static boolean hasHeader(Path input) throws IOException {
    try (var stream = Files.newInputStream(input)) {
      return java.util.Arrays.equals(
          stream.readNBytes(5), "%PDF-".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
    }
  }

  // 已打开文档由调用者统一关闭，权限校验失败也由调用者的资源块处理。
  /**
   * requireExtraction。
   *
   * @param document 待处理的文档或文档标识
   * @throws PdfProcessingException PDF 解析、处理或输出失败
   */
  static void requireExtraction(PDDocument document) throws PdfProcessingException {
    if (!document.getCurrentAccessPermission().canExtractContent())
      throw new PdfProcessingException("PDF_PERMISSION_DENIED", "文档不允许提取内容");
  }

  /**
   * 打开。
   *
   * @param input 待读取或转换的输入
   * @param password 用于本次文档或账户校验的口令
   * @return 本次操作得到的 PDDocument
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public static PDDocument open(Path input, String password) throws IOException {
    if (input == null || !Files.isRegularFile(input)) {
      throw new IllegalArgumentException("输入文件不存在");
    }
    try {
      return Loader.loadPDF(input.toFile(), password == null ? "" : password);
    } catch (InvalidPasswordException exception) {
      throw PdfProcessingException.password(password, exception);
    }
  }

  /**
   * 校验输出。
   *
   * @param input 待读取或转换的输入
   * @param output 输出位置或输出流
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  static void validateOutput(Path input, Path output) throws IOException {
    if (input == null
        || output == null
        || input.toAbsolutePath().normalize().equals(output.toAbsolutePath().normalize())
        || (Files.exists(output) && Files.isSameFile(input, output))) {
      throw new IllegalArgumentException("输出路径必须与源文件不同");
    }
    if (Files.isDirectory(output)) throw new IllegalArgumentException("输出路径不能是目录");
  }

  /**
   * temporary输出。
   *
   * @param output 输出位置或输出流
   * @param prefix 传入的 String 类型参数 prefix
   * @return 本次操作得到的 Path
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  static Path temporaryOutput(Path output, String prefix) throws IOException {
    try {
      return Files.createTempFile(output.toAbsolutePath().getParent(), prefix, ".tmp");
    } catch (IOException exception) {
      throw new PdfProcessingException("OUTPUT_CREATE_FAILED", "输出目录无法创建临时文件", exception);
    }
  }

  /**
   * save。
   *
   * @param document 待处理的文档或文档标识
   * @param output 输出位置或输出流
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  static void save(PDDocument document, Path output) throws IOException {
    writeOutput(document, output, false);
  }

  /**
   * 保存Incremental。
   *
   * @param document 待处理的文档或文档标识
   * @param output 输出位置或输出流
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  static void saveIncremental(PDDocument document, Path output) throws IOException {
    writeOutput(document, output, true);
  }

  // 两种保存方式共用失败清理逻辑。增量写入须先关闭输出流，再替换目标文件。
  /**
   * 写入输出。
   *
   * @param document 待处理的文档或文档标识
   * @param output 输出位置或输出流
   * @param incremental 是否启用「incremental」所对应的行为
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  private static void writeOutput(PDDocument document, Path output, boolean incremental)
      throws IOException {
    Path temporary = temporaryOutput(output, "pdf-");
    try {
      if (incremental) {
        try (var stream = Files.newOutputStream(temporary)) {
          document.saveIncremental(stream);
        }
      } else {
        document.save(temporary.toFile());
      }
      Files.move(temporary, output, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    } catch (IOException | RuntimeException exception) {
      try {
        Files.deleteIfExists(temporary);
      } catch (IOException cleanup) {
        exception.addSuppressed(cleanup);
      }
      if (exception instanceof IOException io)
        throw new PdfProcessingException("OUTPUT_CREATE_FAILED", "PDF 输出文件无法写入", io);
      throw exception;
    }
  }
}
