package cn.edu.pdfworkbench.util;

import cn.edu.pdfworkbench.exception.ApiException;
import cn.edu.pdfworkbench.exception.PdfParameterException;
import cn.edu.pdfworkbench.model.PageSelection;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.multipdf.PDFMergerUtility;
import org.apache.pdfbox.multipdf.Splitter;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.apache.pdfbox.pdmodel.graphics.image.*;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationText;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;

/**
 * 处理 PDF 批注、分页、编排和图片转换，统一用户页码与内部下标。
 */
public final class PdfPageTools {
  private static final int MAX_PIXELS = 16_000_000;
  private static final int DPI = 144;

  /**
   * 构造 PdfPageTools，使用类中定义的默认初始状态。
   */
  private PdfPageTools() {}

  /**
   * 处理 PDF页面Tools 中的 annotate 操作。
   *
   * @param document 待处理的文档或文档标识
   * @param pageNumber 本次处理使用的页面Number
   * @param text 本次处理的文本
   * @param out 传入的 OutputStream 类型参数 out
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public static void annotate(PDDocument document, int pageNumber, String text, OutputStream out)
      throws IOException {
    requireEditable(document, false);
    if (pageNumber < 1 || pageNumber > document.getNumberOfPages())
      throw new PdfParameterException("INVALID_PAGES", "批注页码超出范围");
    if (text.isBlank() || text.length() > 2000)
      throw new PdfParameterException("INVALID_NOTE", "批注内容须在 1 至 2000 个字符之间");
    var page = document.getPage(pageNumber - 1);
    var box = page.getCropBox();
    float size = Math.min(20f, Math.min(box.getWidth(), box.getHeight()) / 2);
    float inset = size / 2;
    var note = new PDAnnotationText();
    note.setName(PDAnnotationText.NAME_NOTE);
    note.setContents(text.strip());
    int columns = Math.max(1, (int) ((box.getWidth() - inset * 2 + 4) / (size + 4)));
    long index = page.getAnnotations().stream().filter(PDAnnotationText.class::isInstance).count();
    float x = box.getLowerLeftX() + inset + (index % columns) * (size + 4);
    float y =
        Math.max(
            box.getLowerLeftY(),
            box.getUpperRightY() - inset - size - (index / columns) * (size + 4));
    note.setRectangle(new PDRectangle(x, y, size, size));
    note.setColor(new PDColor(new float[] {1f, .78f, .18f}, PDDeviceRGB.INSTANCE));
    note.setPage(page);
    page.getAnnotations().add(note);
    note.constructAppearances(document);
    document.save(out);
  }

  /**
   * merge。
   *
   * @param inputs 参与本次处理的inputs集合
   * @param maxPages 页码集合的上限；等于上限时是否允许由下方校验决定
   * @param out 传入的 OutputStream 类型参数 out
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public static void merge(List<Path> inputs, int maxPages, OutputStream out) throws IOException {
    var merger = new PDFMergerUtility();
    try (var result = new PDDocument(IOUtils.createTempFileOnlyStreamCache())) {
      int total = 0;
      for (Path path : inputs) {
        try (var source = PdfFiles.open(path, null)) {
          requireEditable(source, true);
          int count = source.getNumberOfPages();
          if (count > maxPages - total) throw pageLimit(maxPages);
          total += count;
          merger.appendDocument(result, source);
        }
      }
      result.save(out);
    }
  }

  /**
   * 在严格递增的指定页后拆分文档，按原页码范围命名分卷并装入 ZIP。
   *
   * @param source 本次处理的源数据或路径
   * @param expression 传入的 String 类型参数 expression
   * @param out 传入的 OutputStream 类型参数 out
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public static void split(PDDocument source, String expression, OutputStream out)
      throws IOException {
    requireEditable(source, true);
    Set<Integer> cuts = new HashSet<>();
    int previous = 0;
    for (String part : expression.split(",", -1)) {
      int cut;
      try {
        cut = Integer.parseUnsignedInt(part.trim());
      } catch (NumberFormatException e) {
        throw new PdfParameterException("INVALID_CUTS", "拆分位置须为逗号分隔的页码");
      }
      if (cut <= previous || cut >= source.getNumberOfPages())
        throw new PdfParameterException("INVALID_CUTS", "拆分页须递增，且不能是最后一页");
      previous = cut;
      cuts.add(cut);
    }
    var splitter =
        new Splitter() {
          /**
           * 拆分At页面。
           *
           * @param zeroBasedPage 本次处理使用的zeroBased页面
           * @return 布尔判断结果；true 表示当前条件成立
           */
          @Override
          protected boolean splitAtPage(int zeroBasedPage) {
            return cuts.contains(zeroBasedPage);
          }
        };
    splitter.setStreamCacheCreateFunction(IOUtils.createTempFileOnlyStreamCache());
    List<PDDocument> parts = splitter.split(source);
    try (var zip = new ZipOutputStream(out)) {
      int first = 1;
      for (var part : parts) {
        int last = first + part.getNumberOfPages() - 1;
        zip.putNextEntry(new ZipEntry("pages-%03d-%03d.pdf".formatted(first, last)));
        // PDFBox owns its output stream; each PDF must leave the archive open for the next entry.
        part.save(
            new FilterOutputStream(zip) {
              /**
               * write (匿名实现) 对应的数据。
               *
               * @param bytes 实际输入的原始字节
               * @param offset 起始偏移，单位沿用调用方约定
               * @param length 要处理的数据长度
               * @throws IOException 读取、写入或关闭输入输出资源失败
               */
              @Override
              public void write(byte[] bytes, int offset, int length) throws IOException {
                zip.write(bytes, offset, length);
              }

              /**
               * 关闭当前对象持有的资源，结束后不再继续使用该实例。
               */
              @Override
              public void close() {}
            });
        zip.closeEntry();
        first = last + 1;
      }
    } finally {
      for (var part : parts) part.close();
    }
  }

  /**
   * 先提取去重源页并修复引用，再按指定顺序插入副本；每个副本独立计算角度。
   *
   * @param source 本次处理的源数据或路径
   * @param expression 传入的 String 类型参数 expression
   * @param rotation 调用方要求的旋转角度
   * @param out 传入的 OutputStream 类型参数 out
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public static void organize(PDDocument source, String expression, int rotation, OutputStream out)
      throws IOException {
    organize(source, expression, rotation, null, Integer.MAX_VALUE, out);
  }

  /**
   * 承载 页面Edit 的结构化数据，字段由构造参数定义。
   */
  private record PageEdit(int number, int rotation) {}

  /**
   * 先提取去重源页并修复引用，再按指定顺序插入副本；每个副本独立计算角度。
   *
   * @param source 本次处理的源数据或路径
   * @param expression 传入的 String 类型参数 expression
   * @param rotation 调用方要求的旋转角度
   * @param edits 传入的 String 类型参数 edits
   * @param maxPages 页码集合的上限；等于上限时是否允许由下方校验决定
   * @param out 传入的 OutputStream 类型参数 out
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public static void organize(
      PDDocument source,
      String expression,
      int rotation,
      String edits,
      int maxPages,
      OutputStream out)
      throws IOException {
    requireEditable(source, true);
    if (!Set.of(0, 90, 180, 270).contains(rotation))
      throw new PdfParameterException("INVALID_ROTATION", "旋转角度须为 0、90、180 或 270");
    var order = pageOrder(expression, edits, source.getNumberOfPages(), maxPages);
    // selected 按原文档页码排序去重；输出顺序和重复页由 order 单独保留。
    var selected = new TreeSet<Integer>();
    for (var edit : order) selected.add(edit.number());
    // Splitter repairs page and annotation destinations for the retained subset before reordering.
    var splitter =
        new Splitter() {
          int number;

          /**
           * 进程页面。
           *
           * @param page 要处理的页面或页码
           * @throws IOException 读取、写入或关闭输入输出资源失败
           */
          @Override
          protected void processPage(PDPage page) throws IOException {
            if (selected.contains(++number)) super.processPage(page);
          }

          /**
           * 拆分At页面。
           *
           * @param number 传入的 int 类型参数 number
           * @return 布尔判断结果；true 表示当前条件成立
           */
          @Override
          protected boolean splitAtPage(int number) {
            return false;
          }
        };
    splitter.setStreamCacheCreateFunction(IOUtils.createTempFileOnlyStreamCache());
    try (var result = splitter.split(source).getFirst()) {
      var indexed = new HashMap<Integer, PDPage>();
      int i = 0;
      for (int original : selected) indexed.put(original, result.getPage(i++));
      var tree = result.getPages();
      for (var page : indexed.values()) tree.remove(page);
      var inserted = new HashSet<Integer>();
      for (var edit : order) {
        var base = indexed.get(edit.number());
        PDPage page;
        if (inserted.add(edit.number())) {
          page = base;
          tree.add(page);
        } else {
          page = result.importPage(base);
        }
        // 每个副本都以源页的角度为起点，不继承上一个副本的旋转。
        var originalRotation = source.getPage(edit.number() - 1).getRotation();
        page.setRotation((originalRotation + rotation + edit.rotation()) % 360);
      }
      result.save(out);
    }
  }

  /**
   * 优先解析可重复、可逐页旋转的编辑序列；仅使用页码表达式时拒绝重复页。
   *
   * @param expression 传入的 String 类型参数 expression
   * @param edits 传入的 String 类型参数 edits
   * @param total 传入的 int 类型参数 total
   * @param limit 本次操作允许的上限
   * @return 按当前筛选或转换规则得到的 List&lt;PageEdit&gt;
   */
  private static List<PageEdit> pageOrder(String expression, String edits, int total, int limit) {
    if (edits != null && !edits.isBlank()) {
      var parts = edits.split(",", -1);
      if (parts.length > limit) throw pageLimit(limit);
      var order = new ArrayList<PageEdit>(parts.length);
      var format = java.util.regex.Pattern.compile("([1-9][0-9]{0,5})@(0|90|180|270)");
      for (var part : parts) {
        var match = format.matcher(part.strip());
        if (!match.matches() || Integer.parseInt(match.group(1)) > total)
          throw new PdfParameterException("INVALID_PAGES", "缩略图编辑项必须包含有效原页码和旋转角度");
        order.add(new PageEdit(Integer.parseInt(match.group(1)), Integer.parseInt(match.group(2))));
      }
      return order;
    }
    var selected = new LinkedHashSet<Integer>();
    for (String part : expression.split(",", -1)) {
      if (part.isBlank()) throw new PdfParameterException("INVALID_PAGES", "请填写需保留的页码");
      for (int page : PageSelection.parse(part, total).pages()) {
        if (!selected.add(page)) throw new PdfParameterException("INVALID_PAGES", "页码不能重复");
      }
    }
    return selected.stream().map(page -> new PageEdit(page, 0)).toList();
  }

  /**
   * render。
   *
   * @param source 本次处理的源数据或路径
   * @param pages 待处理页面的选择范围
   * @param format 要求导出的文件格式
   * @param out 传入的 OutputStream 类型参数 out
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public static void render(PDDocument source, String pages, String format, OutputStream out)
      throws IOException {
    if (!source.getCurrentAccessPermission().canExtractContent())
      throw new ApiException(403, "PDF_PERMISSION_DENIED", "文档不允许导出页面图像");
    String ext =
        switch (format) {
          case "PNG" -> "png";
          case "JPEG" -> "jpg";
          default -> throw new PdfParameterException("INVALID_FORMAT", "输出格式须为 PNG 或 JPEG");
        };
    var renderer = new PDFRenderer(source);
    renderer.setSubsamplingAllowed(true);
    try (var zip = new ZipOutputStream(out)) {
      for (int number : PageSelection.parse(pages, source.getNumberOfPages()).pages()) {
        var box = source.getPage(number - 1).getCropBox();
        checkPixels(Math.ceil(box.getWidth() * DPI / 72d), Math.ceil(box.getHeight() * DPI / 72d));
        BufferedImage image = renderer.renderImageWithDPI(number - 1, DPI, ImageType.RGB);
        zip.putNextEntry(new ZipEntry("page-%03d.%s".formatted(number, ext)));
        ImageIO.write(image, ext, zip);
        image.flush();
        zip.closeEntry();
      }
    }
  }

  /**
   * 按上传顺序每图一页，依图片横竖方向选页面，等比缩小而不放大小图。
   *
   * @param inputs 参与本次处理的inputs集合
   * @param maxPages 页码集合的上限；等于上限时是否允许由下方校验决定
   * @param out 传入的 OutputStream 类型参数 out
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public static void imagesToPdf(List<Path> inputs, int maxPages, OutputStream out)
      throws IOException {
    if (inputs.size() > maxPages) throw pageLimit(maxPages);
    try (var result = new PDDocument(IOUtils.createTempFileOnlyStreamCache())) {
      for (Path path : inputs) {
        try (var imageStream = ImageIO.createImageInputStream(path.toFile())) {
          var readers = ImageIO.getImageReaders(imageStream);
          if (!readers.hasNext()) throw unsupportedImage();
          var reader = readers.next();
          try {
            String format = reader.getFormatName().toUpperCase(Locale.ROOT);
            if (!Set.of("JPEG", "PNG").contains(format)) throw unsupportedImage();
            reader.setInput(imageStream);
            int width = reader.getWidth(0), height = reader.getHeight(0);
            checkPixels(width, height);
            PDImageXObject image;
            if (format.equals("JPEG")) {
              try (var raw = Files.newInputStream(path)) {
                image = JPEGFactory.createFromStream(result, raw);
              }
            } else {
              image = LosslessFactory.createFromImage(result, reader.read(0));
            }
            float maxWidth =
                width > height ? PDRectangle.A4.getHeight() : PDRectangle.A4.getWidth();
            float maxHeight =
                width > height ? PDRectangle.A4.getWidth() : PDRectangle.A4.getHeight();
            float scale = Math.min(1, Math.min(maxWidth / width, maxHeight / height));
            var page = new PDPage(new PDRectangle(width * scale, height * scale));
            result.addPage(page);
            try (var content = new PDPageContentStream(result, page)) {
              content.drawImage(
                  image, 0, 0, page.getMediaBox().getWidth(), page.getMediaBox().getHeight());
            }
          } finally {
            reader.dispose();
          }
        }
      }
      result.save(out);
    }
  }

  /**
   * 拒绝加密或已签名的不适用源文档，改变页面结构时额外检查交互表单。
   *
   * @param document 待处理的文档或文档标识
   * @param changingPages 是否启用「changing页码集合」所对应的行为
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  private static void requireEditable(PDDocument document, boolean changingPages)
      throws IOException {
    if (document.isEncrypted() || !document.getSignatureDictionaries().isEmpty())
      throw new ApiException(422, "PROTECTED_DOCUMENT", "加密或已签名的文档不支持此修改");
    if (changingPages
        && document.getDocumentCatalog().getCOSObject().containsKey(COSName.ACRO_FORM))
      throw new ApiException(422, "FORM_NOT_SUPPORTED", "含交互表单的文档不支持页面重组");
  }

  /**
   * 检查Pixels。
   *
   * @param width 区域或输出宽度
   * @param height 区域或输出高度
   */
  private static void checkPixels(double width, double height) {
    if (!(width >= 1 && height >= 1 && width * height <= MAX_PIXELS))
      throw new ApiException(413, "PIXEL_LIMIT", "单页图像不能超过 1600 万像素");
  }

  /**
   * unsupported图片。
   *
   * @return 本次操作得到的 ApiException
   */
  private static ApiException unsupportedImage() {
    return new ApiException(415, "UNSUPPORTED_FORMAT", "仅接受 PNG 或 JPEG 图片");
  }

  /**
   * 页面限额。
   *
   * @param maxPages 页码集合的上限；等于上限时是否允许由下方校验决定
   * @return 本次操作得到的 ApiException
   */
  private static ApiException pageLimit(int maxPages) {
    return new ApiException(413, "PAGE_LIMIT", "合成后的页数不能超过 " + maxPages + " 页");
  }
}
