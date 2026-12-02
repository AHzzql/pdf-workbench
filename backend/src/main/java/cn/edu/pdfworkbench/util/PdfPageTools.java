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

public final class PdfPageTools {
  private static final int MAX_PIXELS = 16_000_000;
  private static final int DPI = 144;

  private PdfPageTools() {}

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
    float y = Math.max(box.getLowerLeftY(),
        box.getUpperRightY() - inset - size - (index / columns) * (size + 4));
    note.setRectangle(new PDRectangle(x, y, size, size));
    note.setColor(new PDColor(new float[]{1f, .78f, .18f}, PDDeviceRGB.INSTANCE));
    note.setPage(page);
    page.getAnnotations().add(note);
    note.constructAppearances(document);
    document.save(out);
  }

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

  public static void split(PDDocument source, String expression, OutputStream out) throws IOException {
    requireEditable(source, true);
    Set<Integer> cuts = new HashSet<>();
    int previous = 0;
    for (String part : expression.split(",", -1)) {
      int cut;
      try { cut = Integer.parseUnsignedInt(part.trim()); }
      catch (NumberFormatException e) { throw new PdfParameterException("INVALID_CUTS", "拆分位置须为逗号分隔的页码"); }
      if (cut <= previous || cut >= source.getNumberOfPages())
        throw new PdfParameterException("INVALID_CUTS", "拆分页须递增，且不能是最后一页");
      previous = cut;
      cuts.add(cut);
    }
    var splitter = new Splitter() {
      @Override protected boolean splitAtPage(int zeroBasedPage) { return cuts.contains(zeroBasedPage); }
    };
    splitter.setStreamCacheCreateFunction(IOUtils.createTempFileOnlyStreamCache());
    List<PDDocument> parts = splitter.split(source);
    try (var zip = new ZipOutputStream(out)) {
      int first = 1;
      for (var part : parts) {
        int last = first + part.getNumberOfPages() - 1;
        zip.putNextEntry(new ZipEntry("pages-%03d-%03d.pdf".formatted(first, last)));
        // PDFBox owns its output stream; each PDF must leave the archive open for the next entry.
        part.save(new FilterOutputStream(zip) {
          @Override public void write(byte[] bytes, int offset, int length) throws IOException { zip.write(bytes,offset,length); }
          @Override public void close() {}
        });
        zip.closeEntry();
        first = last + 1;
      }
    } finally {
      for (var part : parts) part.close();
    }
  }

  public static void organize(PDDocument source, String expression, int rotation, OutputStream out)
      throws IOException {
    organize(source, expression, rotation, null, Integer.MAX_VALUE, out);
  }

  private record PageEdit(int number, int rotation) {}

  public static void organize(PDDocument source, String expression, int rotation, String edits,
      int maxPages, OutputStream out) throws IOException {
    requireEditable(source, true);
    if (!Set.of(0, 90, 180, 270).contains(rotation))
      throw new PdfParameterException("INVALID_ROTATION", "旋转角度须为 0、90、180 或 270");
    var order = pageOrder(expression, edits, source.getNumberOfPages(), maxPages);
    var selected = new TreeSet<Integer>();
    for (var edit : order) selected.add(edit.number());
    // Splitter repairs page and annotation destinations for the retained subset before reordering.
    var splitter = new Splitter() {
      int number;
      @Override protected void processPage(PDPage page) throws IOException {
        if (selected.contains(++number)) super.processPage(page);
      }
      @Override protected boolean splitAtPage(int number) { return false; }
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
        var originalRotation = source.getPage(edit.number() - 1).getRotation();
        page.setRotation((originalRotation + rotation + edit.rotation()) % 360);
      }
      result.save(out);
    }
  }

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

  public static void render(PDDocument source, String pages, String format, OutputStream out) throws IOException {
    if (!source.getCurrentAccessPermission().canExtractContent())
      throw new ApiException(403, "PDF_PERMISSION_DENIED", "文档不允许导出页面图像");
    String ext = switch (format) {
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

  public static void imagesToPdf(List<Path> inputs, int maxPages, OutputStream out) throws IOException {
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
              try (var raw = Files.newInputStream(path)) { image = JPEGFactory.createFromStream(result, raw); }
            } else {
              image = LosslessFactory.createFromImage(result, reader.read(0));
            }
            float maxWidth = width > height ? PDRectangle.A4.getHeight() : PDRectangle.A4.getWidth();
            float maxHeight = width > height ? PDRectangle.A4.getWidth() : PDRectangle.A4.getHeight();
            float scale = Math.min(1, Math.min(maxWidth / width, maxHeight / height));
            var page = new PDPage(new PDRectangle(width * scale, height * scale));
            result.addPage(page);
            try (var content = new PDPageContentStream(result, page)) {
              content.drawImage(image, 0, 0, page.getMediaBox().getWidth(), page.getMediaBox().getHeight());
            }
          } finally { reader.dispose(); }
        }
      }
      result.save(out);
    }
  }

  private static void requireEditable(PDDocument document, boolean changingPages) throws IOException {
    if (document.isEncrypted() || !document.getSignatureDictionaries().isEmpty())
      throw new ApiException(422, "PROTECTED_DOCUMENT", "加密或已签名的文档不支持此修改");
    if (changingPages && document.getDocumentCatalog().getCOSObject().containsKey(COSName.ACRO_FORM))
      throw new ApiException(422, "FORM_NOT_SUPPORTED", "含交互表单的文档不支持页面重组");
  }

  private static void checkPixels(double width, double height) {
    if (!(width >= 1 && height >= 1 && width * height <= MAX_PIXELS))
      throw new ApiException(413, "PIXEL_LIMIT", "单页图像不能超过 1600 万像素");
  }
  private static ApiException unsupportedImage() {
    return new ApiException(415, "UNSUPPORTED_FORMAT", "仅接受 PNG 或 JPEG 图片");
  }
  private static ApiException pageLimit(int maxPages) {
    return new ApiException(413, "PAGE_LIMIT", "合成后的页数不能超过 " + maxPages + " 页");
  }
}
