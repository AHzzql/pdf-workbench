package cn.edu.pdfworkbench.util;

import cn.edu.pdfworkbench.exception.PdfProcessingException;
import cn.edu.pdfworkbench.model.ImageData;
import cn.edu.pdfworkbench.model.Rect;
import java.awt.geom.Point2D;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import org.apache.pdfbox.contentstream.PDFGraphicsStreamEngine;
import org.apache.pdfbox.cos.*;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDInlineImage;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceEntry;

/** 页面绘制遍历保留位置，资源遍历补充未使用图片及蒙版。 */
final class ImageCollector extends PDFGraphicsStreamEngine {
  static final long MAX_PIXELS = 40_000_000;
  static final int MAX_RAW_BYTES = 200 * 1024 * 1024;
  private final List<Entry> entries;
  private final java.util.Map<COSDictionary, Entry> byObject;
  private final Set<COSDictionary> visitedResources =
      Collections.newSetFromMap(new IdentityHashMap<>());
  private final Set<COSDictionary> visitedStreams =
      Collections.newSetFromMap(new IdentityHashMap<>());
  private final int pageNumber;
  private boolean recordPositions = true;

  /**
   * 构造 ImageCollector，保存该组件运行时使用的依赖或初始参数。
   *
   * @param page 要处理的页面或页码
   * @param number 传入的 int 类型参数 number
   * @param entries 参与本次处理的entries集合
   * @param byObject 本次处理使用的按对象
   */
  private ImageCollector(
      PDPage page, int number, List<Entry> entries, java.util.Map<COSDictionary, Entry> byObject) {
    super(page);
    this.pageNumber = number;
    this.entries = entries;
    this.byObject = byObject;
  }

  /**
   * collect。
   *
   * @param document 待处理的文档或文档标识
   * @return 按当前筛选或转换规则得到的 List&lt;Entry&gt;
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  static List<Entry> collect(PDDocument document) throws IOException {
    List<Entry> entries = new ArrayList<>();
    var byObject = new IdentityHashMap<COSDictionary, Entry>();
    int number = 0;
    for (var page : document.getPages()) {
      var collector = new ImageCollector(page, ++number, entries, byObject);
      collector.processPage(page);
      collector.scan(page.getResources(), 0);
      for (var annotation : page.getAnnotations()) {
        var appearance = annotation.getAppearance();
        if (appearance != null) {
          collector.appearance(appearance.getNormalAppearance());
          collector.appearance(appearance.getRolloverAppearance());
          collector.appearance(appearance.getDownAppearance());
        }
      }
      var thumbnail = page.getCOSObject().getDictionaryObject(COSName.THUMB);
      if (thumbnail instanceof COSStream stream)
        collector.register(PDImageXObject.createThumbnail(stream), "thumbnail");
    }
    return entries;
  }

  /**
   * 处理 图片Collector 中的 appearance 操作。
   *
   * @param appearance 传入的 PDAppearanceEntry 类型参数 appearance
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  private void appearance(PDAppearanceEntry appearance) throws IOException {
    if (appearance == null) return;
    var streams =
        appearance.isStream()
            ? List.of(appearance.getAppearanceStream())
            : new ArrayList<>(appearance.getSubDictionary().values());
    for (var stream : streams) {
      processChildStream(stream, getPage());
      scan(stream.getResources(), 0);
    }
  }

  /**
   * 处理 图片Collector 中的 scan 操作。
   *
   * @param resources 本次处理使用的资源
   * @param depth 传入的 int 类型参数 depth
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  private void scan(PDResources resources, int depth) throws IOException {
    if (resources == null || !visitedResources.add(resources.getCOSObject())) return;
    if (depth > 64) throw new PdfProcessingException("INPUT_LIMIT_EXCEEDED", "图片资源层级超过限制");
    for (COSName name : resources.getXObjectNames()) {
      var object = resources.getXObject(name);
      if (object instanceof PDImageXObject image) register(image, "resource");
      else if (object instanceof PDFormXObject form) {
        if (visitedStreams.add(form.getCOSObject())) inspectStream(form);
        scan(form.getResources(), depth + 1);
      }
    }
    for (COSName name : resources.getPatternNames()) {
      if (resources.getPattern(name)
          instanceof org.apache.pdfbox.pdmodel.graphics.pattern.PDTilingPattern pattern) {
        if (visitedStreams.add(pattern.getCOSObject())) inspectStream(pattern);
        scan(pattern.getResources(), depth + 1);
      }
    }
  }

  /**
   * 检查嵌套资源时临时关闭绘制位置记录，避免把存在的图片误判为已绘制。
   *
   * @param stream 本次处理使用的流
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  private void inspectStream(org.apache.pdfbox.contentstream.PDContentStream stream)
      throws IOException {
    boolean previous = recordPositions;
    recordPositions = false;
    try {
      processChildStream(stream, getPage());
    } finally {
      recordPositions = previous;
    }
  }

  /**
   * showForm。
   *
   * @param form 传入的 PDFormXObject 类型参数 form
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  @Override
  public void showForm(PDFormXObject form) throws IOException {
    visitedStreams.add(form.getCOSObject());
    super.showForm(form);
  }

  /**
   * register。
   *
   * @param image 用于绘制、处理或导出的图片资源
   * @param source 本次处理的源数据或路径
   * @return 本次操作得到的 Entry
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  private Entry register(PDImage image, String source) throws IOException {
    Entry existing = byObject.get(image.getCOSObject());
    if (existing != null) return existing;
    if ((long) image.getWidth() * image.getHeight() > MAX_PIXELS) {
      throw new PdfProcessingException("INPUT_LIMIT_EXCEEDED", "图片或蒙版像素数超过限制");
    }
    var entry = new Entry("image-" + (entries.size() + 1), source, image);
    entries.add(entry);
    byObject.put(image.getCOSObject(), entry);
    if (entries.size() > 10_000)
      throw new PdfProcessingException("INPUT_LIMIT_EXCEEDED", "图片数量超过限制");
    if (image instanceof PDImageXObject xobject) {
      var mask = xobject.getMask();
      if (mask != null) register(mask, "mask");
      var softMask = xobject.getSoftMask();
      if (softMask != null) register(softMask, "mask");
    }
    return entry;
  }

  /**
   * 登记图像资源，按当前变换矩阵映射四角并计算页面外接矩形。
   *
   * @param image 用于绘制、处理或导出的图片资源
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  @Override
  public void drawImage(PDImage image) throws IOException {
    var entry = register(image, image instanceof PDInlineImage ? "inline" : "resource");
    if (!recordPositions) return;
    var matrix = getGraphicsState().getCurrentTransformationMatrix();
    Point2D.Float[] points = {
      matrix.transformPoint(0, 0),
      matrix.transformPoint(1, 0),
      matrix.transformPoint(0, 1),
      matrix.transformPoint(1, 1)
    };
    float x = Float.POSITIVE_INFINITY,
        y = Float.POSITIVE_INFINITY,
        right = Float.NEGATIVE_INFINITY,
        top = Float.NEGATIVE_INFINITY;
    for (var point : points) {
      x = Math.min(x, point.x);
      y = Math.min(y, point.y);
      right = Math.max(right, point.x);
      top = Math.max(top, point.y);
    }
    entry.occurrences.add(new ImageData.Occurrence(pageNumber, new Rect(x, y, right - x, top - y)));
  }

  // 路径绘制不影响原始图片资源与图像变换矩阵的提取。
  /**
   * 追加矩形。
   *
   * @param a 传入的 Point2D 类型参数 a
   * @param b 传入的 Point2D 类型参数 b
   * @param c 传入的 Point2D 类型参数 c
   * @param d 传入的 Point2D 类型参数 d
   */
  @Override
  public void appendRectangle(Point2D a, Point2D b, Point2D c, Point2D d) {}

  /**
   * 不处理此回调；本实现不需要响应该事件。
   *
   * @param windingRule 传入的 int 类型参数 windingRule
   */
  @Override
  public void clip(int windingRule) {}

  /**
   * 移动To。
   *
   * @param x 区域或图形在页面坐标系中的横坐标
   * @param y 区域或图形在页面坐标系中的纵坐标
   */
  @Override
  public void moveTo(float x, float y) {}

  /**
   * 行To。
   *
   * @param x 区域或图形在页面坐标系中的横坐标
   * @param y 区域或图形在页面坐标系中的纵坐标
   */
  @Override
  public void lineTo(float x, float y) {}

  /**
   * 曲线To。
   *
   * @param x1 传入的 float 类型参数 x1
   * @param y1 传入的 float 类型参数 y1
   * @param x2 传入的 float 类型参数 x2
   * @param y2 传入的 float 类型参数 y2
   * @param x3 传入的 float 类型参数 x3
   * @param y3 传入的 float 类型参数 y3
   */
  @Override
  public void curveTo(float x1, float y1, float x2, float y2, float x3, float y3) {}

  /**
   * 返回原点占位；图片收集器不维护矢量绘制路径。
   *
   * @return 本次操作得到的 Point2D
   */
  @Override
  public Point2D getCurrentPoint() {
    return new Point2D.Float();
  }

  /**
   * 关闭路径。
   */
  @Override
  public void closePath() {}

  /**
   * end路径。
   */
  @Override
  public void endPath() {}

  /**
   * 描边路径。
   */
  @Override
  public void strokePath() {}

  /**
   * 填充路径。
   *
   * @param windingRule 传入的 int 类型参数 windingRule
   */
  @Override
  public void fillPath(int windingRule) {}

  /**
   * 填充和描边路径。
   *
   * @param windingRule 传入的 int 类型参数 windingRule
   */
  @Override
  public void fillAndStrokePath(int windingRule) {}

  /**
   * shading填充。
   *
   * @param name 传入的 COSName 类型参数 name
   */
  @Override
  public void shadingFill(COSName name) {}

  /**
   * 封装 Entry 的状态与操作，供所属模块复用。
   */
  static final class Entry {
    final String id;
    final String source;
    final PDImage image;
    final List<ImageData.Occurrence> occurrences = new ArrayList<>();

    /**
     * 构造 Entry，保存该组件运行时使用的依赖或初始参数。
     *
     * @param id 当前资源的唯一标识
     * @param source 本次处理的源数据或路径
     * @param image 用于绘制、处理或导出的图片资源
     */
    Entry(String id, String source, PDImage image) {
      this.id = id;
      this.source = source;
      this.image = image;
    }
  }
}
