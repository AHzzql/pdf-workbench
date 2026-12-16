package cn.edu.pdfworkbench.util;

import cn.edu.pdfworkbench.model.DocumentInfo;
import cn.edu.pdfworkbench.model.Rect;
import cn.edu.pdfworkbench.model.TextResult.PageText;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationMarkup;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationTextMarkup;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;
import org.xml.sax.helpers.DefaultHandler;

/** 读取书签、Info/XMP 元数据以及注释批注。 */
public final class PdfInfoUtils {
  private static final Set<String> STANDARD_KEYS =
      Set.of(
          "Title",
          "Author",
          "Subject",
          "Keywords",
          "Creator",
          "Producer",
          "CreationDate",
          "ModDate",
          "Trapped");

  /**
   * 构造 PdfInfoUtils，使用类中定义的默认初始状态。
   */
  private PdfInfoUtils() {}

  /**
   * 提取文档信息；缺失字段不进入映射，异常的可选 XMP 或书签目标进入诊断。
   *
   * @param input PDF 路径
   * @param password 打开密码，允许 null
   * @return 可独立保存的文档信息
   * @throws IOException 文件不可读取、密码或权限错误
   * @throws IllegalArgumentException 输入路径不存在
   */
  public static DocumentInfo read(Path input, String password) throws IOException {
    try (var document = PdfFiles.open(input, password)) {
      return read(document);
    }
  }

  /**
   * read PDF文档信息Utils 对应的数据。
   *
   * @param document 待处理的文档或文档标识
   * @return 本次操作得到的 DocumentInfo
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public static DocumentInfo read(PDDocument document) throws IOException {
    PdfFiles.requireExtraction(document);
    var standard = new LinkedHashMap<String, String>();
    var custom = new LinkedHashMap<String, String>();
    var information = document.getDocumentInformation();
    for (String key : information.getMetadataKeys()) {
      String value = information.getCustomMetadataValue(key);
      if (value != null) (STANDARD_KEYS.contains(key) ? standard : custom).put(key, value);
    }
    List<String> diagnostics = new ArrayList<>();
    var bookmarks = bookmarks(document, diagnostics);
    List<DocumentInfo.AnnotationData> annotations = new ArrayList<>();
    int number = 0;
    for (var page : document.getPages()) {
      number++;
      PageText pageText = null;
      for (var annotation : page.getAnnotations()) {
        var box = annotation.getRectangle();
        Rect bounds =
            box == null
                ? null
                : new Rect(
                    box.getLowerLeftX(), box.getLowerLeftY(), box.getWidth(), box.getHeight());
        List<Float> quadPoints = new ArrayList<>();
        if (annotation instanceof PDAnnotationTextMarkup markup && markup.getQuadPoints() != null) {
          for (float value : markup.getQuadPoints()) quadPoints.add(value);
        }
        String author =
            annotation instanceof PDAnnotationMarkup markup ? markup.getTitlePopup() : null;
        String contents = annotation.getContents();
        if ("Highlight".equals(annotation.getSubtype())
            && (contents == null || contents.isBlank())) {
          if (pageText == null) pageText = TextCollector.collect(document, number, true);
          contents = highlightedText(pageText, quadPoints);
          if (contents == null) diagnostics.add("第 " + number + " 页高亮无法关联可提取文字");
        }
        annotations.add(
            new DocumentInfo.AnnotationData(
                number, annotation.getSubtype(), author, contents, bounds, quadPoints));
      }
    }
    return new DocumentInfo(
        document.getNumberOfPages(),
        standard,
        custom,
        xmp(document, diagnostics),
        bookmarks,
        annotations,
        diagnostics);
  }

  /** 智能阅读只需要目录，无需解析所有批注和元数据。 */
  public static List<DocumentInfo.Bookmark> bookmarks(PDDocument document) throws IOException {
    PdfFiles.requireExtraction(document);
    return bookmarks(document, new ArrayList<>());
  }

  /**
   * 处理 PDF文档信息Utils 中的 bookmarks 操作。
   *
   * @param document 待处理的文档或文档标识
   * @param diagnostics 参与本次处理的diagnostics集合
   * @return 按当前筛选或转换规则得到的 List&lt;DocumentInfo.Bookmark&gt;
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  private static List<DocumentInfo.Bookmark> bookmarks(
      PDDocument document, List<String> diagnostics) throws IOException {
    var outline = document.getDocumentCatalog().getDocumentOutline();
    if (outline == null) return List.of();
    return bookmarks(
        document,
        outline.getFirstChild(),
        Collections.newSetFromMap(new IdentityHashMap<>()),
        diagnostics,
        0);
  }

  /**
   * 按中心角重排高亮四边形顶点，用字形中心是否在区域内恢复批注文字。
   *
   * @param page 要处理的页面或页码
   * @param points 参与本次处理的points集合
   * @return 处理得到的 String；没有可用结果时返回 null
   */
  private static String highlightedText(PageText page, List<Float> points) {
    if (points.isEmpty()
        || points.size() % 8 != 0
        || points.stream().anyMatch(v -> !Float.isFinite(v))) return null;
    List<Path2D.Float> regions = new ArrayList<>();
    for (int i = 0; i < points.size(); i += 8) {
      List<Point2D.Float> vertices = new ArrayList<>();
      for (int j = i; j < i + 8; j += 2)
        vertices.add(new Point2D.Float(points.get(j), points.get(j + 1)));
      double centerX = vertices.stream().mapToDouble(v -> v.x).average().orElseThrow();
      double centerY = vertices.stream().mapToDouble(v -> v.y).average().orElseThrow();
      // QuadPoints 常以 Z 形存储，按中心角排序后进行四边形命中，避免斜向区域误选文字。
      vertices.sort(Comparator.comparingDouble(v -> Math.atan2(v.y - centerY, v.x - centerX)));
      var region = new Path2D.Float();
      region.moveTo(vertices.getFirst().x, vertices.getFirst().y);
      for (int j = 1; j < vertices.size(); j++) region.lineTo(vertices.get(j).x, vertices.get(j).y);
      region.closePath();
      regions.add(region);
    }
    StringBuilder result = new StringBuilder();
    int previousEnd = -1;
    for (var span : page.spans()) {
      float x = span.bounds().x() + span.bounds().width() / 2;
      float y = span.bounds().y() + span.bounds().height() / 2;
      if (regions.stream().noneMatch(r -> r.contains(x, y))) continue;
      if (previousEnd >= 0 && span.start() > previousEnd) {
        String gap = page.text().substring(previousEnd, span.start());
        result.append(gap.isBlank() ? gap : " ");
      }
      result.append(span.text());
      previousEnd = span.end();
    }
    String text = result.toString().strip();
    return text.isEmpty() ? null : text;
  }

  /**
   * 处理 PDF文档信息Utils 中的 bookmarks 操作。
   *
   * @param document 待处理的文档或文档标识
   * @param item 传入的 PDOutlineItem 类型参数 item
   * @param visited 参与本次处理的visited集合
   * @param diagnostics 参与本次处理的diagnostics集合
   * @param depth 传入的 int 类型参数 depth
   * @return 按当前筛选或转换规则得到的 List&lt;DocumentInfo.Bookmark&gt;
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  private static List<DocumentInfo.Bookmark> bookmarks(
      PDDocument document,
      PDOutlineItem item,
      Set<COSDictionary> visited,
      List<String> diagnostics,
      int depth)
      throws IOException {
    if (depth > 64) {
      diagnostics.add("书签层级超过 64，后续层级未展开");
      return List.of();
    }
    List<DocumentInfo.Bookmark> result = new ArrayList<>();
    while (item != null) {
      if (!visited.add(item.getCOSObject())) {
        diagnostics.add("书签包含循环引用，已终止重复遍历");
        break;
      }
      Integer page = null;
      try {
        var target = item.findDestinationPage(document);
        int index = target == null ? -1 : document.getPages().indexOf(target);
        if (index >= 0) page = index + 1;
      } catch (IOException | IllegalArgumentException exception) {
        diagnostics.add("存在无法解析的书签目标");
      }
      String uri = item.getAction() instanceof PDActionURI action ? action.getURI() : null;
      result.add(
          new DocumentInfo.Bookmark(
              item.getTitle(),
              page,
              uri,
              bookmarks(document, item.getFirstChild(), visited, diagnostics, depth + 1)));
      item = item.getNextSibling();
    }
    return result;
  }

  /**
   * 处理 PDF文档信息Utils 中的 xmp 操作。
   *
   * @param document 待处理的文档或文档标识
   * @param diagnostics 参与本次处理的diagnostics集合
   * @return 处理得到的 String；没有可用结果时返回 null
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  private static String xmp(PDDocument document, List<String> diagnostics) throws IOException {
    var metadata = document.getDocumentCatalog().getMetadata();
    if (metadata == null) return null;
    byte[] bytes;
    try (var stream = metadata.exportXMPMetadata()) {
      bytes = stream.readNBytes(1024 * 1024 + 1);
    }
    if (bytes.length > 1024 * 1024) {
      diagnostics.add("XMP 超过 1 MiB，未返回内容");
      return null;
    }
    String xml = new String(bytes, StandardCharsets.UTF_8);
    try {
      var factory = DocumentBuilderFactory.newInstance();
      factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
      factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
      factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
      factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
      var builder = factory.newDocumentBuilder();
      builder.setErrorHandler(
          new DefaultHandler() {
            /**
             * 处理 (匿名实现) 中的 错误 操作。
             *
             * @param exception 传入的 SAXParseException 类型参数 exception
             * @throws SAXException 该操作无法继续时由上层处理
             */
            @Override
            public void error(SAXParseException exception) throws SAXException {
              throw exception;
            }

            /**
             * fatal错误。
             *
             * @param exception 传入的 SAXParseException 类型参数 exception
             * @throws SAXException 该操作无法继续时由上层处理
             */
            @Override
            public void fatalError(SAXParseException exception) throws SAXException {
              throw exception;
            }
          });
      builder.parse(new InputSource(new StringReader(xml)));
      return xml;
    } catch (SAXException exception) {
      diagnostics.add("XMP 格式错误或含禁止的外部实体声明");
      return null;
    } catch (ParserConfigurationException exception) {
      throw new IOException("无法配置安全的 XML 解析器", exception);
    }
  }
}
