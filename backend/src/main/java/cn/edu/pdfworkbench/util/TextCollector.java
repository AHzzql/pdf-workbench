package cn.edu.pdfworkbench.util;

import cn.edu.pdfworkbench.model.Rect;
import cn.edu.pdfworkbench.model.TextResult;
import cn.edu.pdfworkbench.model.TextResult.TextColor;
import java.awt.geom.Point2D;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import org.apache.pdfbox.contentstream.operator.color.*;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.apache.pdfbox.util.Matrix;
import org.apache.pdfbox.util.Vector;

/**
 * 记录页内字形的位置与样式，并按阅读顺序恢复文本。
 */
final class TextCollector extends PDFTextStripper {
  private final List<Glyph> glyphs = new ArrayList<>();
  private final List<String> diagnostics = new ArrayList<>();
  private PDPage page;

  // 页码从 1 开始，文本、表格和高亮批注使用相同的字形及坐标采集逻辑。
  /**
   * collect。
   *
   * @param document 待处理的文档或文档标识
   * @param number 传入的 int 类型参数 number
   * @param paragraphs 是否启用「段落」所对应的行为
   * @return 本次操作得到的 TextResult.PageText
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  static TextResult.PageText collect(PDDocument document, int number, boolean paragraphs)
      throws IOException {
    var collector = new TextCollector(document.getPage(number - 1));
    collector.setStartPage(number);
    collector.setEndPage(number);
    collector.getText(document);
    return collector.result(number, paragraphs);
  }

  /**
   * 构造 TextCollector，保存该组件运行时使用的依赖或初始参数。
   *
   * @param current 目前已知的内容、对象或状态
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  private TextCollector(PDPage current) throws IOException {
    page = current;
    addOperator(new SetNonStrokingColorSpace(this));
    addOperator(new SetNonStrokingColor(this));
    addOperator(new SetNonStrokingColorN(this));
    addOperator(new SetNonStrokingDeviceRGBColor(this));
    addOperator(new SetNonStrokingDeviceCMYKColor(this));
    addOperator(new SetNonStrokingDeviceGrayColor(this));
    addOperator(new SetStrokingColorSpace(this));
    addOperator(new SetStrokingColor(this));
    addOperator(new SetStrokingColorN(this));
    addOperator(new SetStrokingDeviceRGBColor(this));
    addOperator(new SetStrokingDeviceCMYKColor(this));
    addOperator(new SetStrokingDeviceGrayColor(this));
  }

  /**
   * 启动页面。
   *
   * @param current 目前已知的内容、对象或状态
   */
  @Override
  protected void startPage(PDPage current) {
    page = current;
    glyphs.clear();
    diagnostics.clear();
  }

  /**
   * show字形。
   *
   * @param matrix 传入的 Matrix 类型参数 matrix
   * @param font 本次处理使用的字体
   * @param code 传入的 int 类型参数 code
   * @param displacement 传入的 Vector 类型参数 displacement
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  @Override
  protected void showGlyph(Matrix matrix, PDFont font, int code, Vector displacement)
      throws IOException {
    if (font.toUnicode(code) == null) {
      String message = "存在缺少 Unicode 映射的字形，未转换为文字";
      if (!diagnostics.contains(message)) diagnostics.add(message);
      return;
    }
    super.showGlyph(matrix, font, code, displacement);
  }

  /**
   * 进程文本位置。
   *
   * @param position 本次处理使用的位置
   */
  @Override
  protected void processTextPosition(TextPosition position) {
    var crop = page.getCropBox();
    var matrix = position.getTextMatrix();
    float scaleX = Math.max(0.0001f, matrix.getScalingFactorX());
    float scaleY = Math.max(0.0001f, matrix.getScalingFactorY());
    // 先将字形尺寸换回局部坐标，再变换四角求外接矩形，避免重复计算缩放。
    float width = position.getWidthDirAdj() / scaleX;
    float height = position.getHeightDir() / scaleY;
    // TextPosition 的矩阵已经减去 CropBox 原点，恢复默认用户空间后再返回。
    Point2D.Float[] corners = {
      matrix.transformPoint(0, 0), matrix.transformPoint(width, 0),
      matrix.transformPoint(0, height), matrix.transformPoint(width, height)
    };
    float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY;
    float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY;
    for (var point : corners) {
      minX = Math.min(minX, point.x);
      minY = Math.min(minY, point.y);
      maxX = Math.max(maxX, point.x);
      maxY = Math.max(maxY, point.y);
    }
    var rectangle =
        new Rect(
            minX + crop.getLowerLeftX(), minY + crop.getLowerLeftY(), maxX - minX, maxY - minY);
    var state = getGraphicsState();
    glyphs.add(
        new Glyph(
            position.getUnicode(),
            rectangle,
            matrix.getTranslateY() + crop.getLowerLeftY(),
            position.getFont().getName(),
            scaleY,
            color(state.getNonStrokingColor()),
            color(state.getStrokingColor()),
            state.getTextState().getRenderingMode().intValue(),
            position.getWidthOfSpace()));
    if (position.getDir() != 0 && !diagnostics.contains("非横排文字的阅读顺序仅按位置排列")) {
      diagnostics.add("非横排文字的阅读顺序仅按位置排列");
    }
  }

  /**
   * 处理 文本Collector 中的 color 操作。
   *
   * @param value 要检查、转换或保存的输入值
   * @return 本次操作得到的 TextColor
   */
  private TextColor color(PDColor value) {
    List<Float> components = new ArrayList<>();
    for (float number : value.getComponents()) components.add(number);
    String rgb = null;
    try {
      rgb = String.format("#%06X", value.toRGB() & 0xFFFFFF);
    } catch (IOException | UnsupportedOperationException exception) {
      String message = "颜色空间无法转换为 RGB：" + value.getColorSpace().getName();
      if (!diagnostics.contains(message)) diagnostics.add(message);
    }
    return new TextColor(value.getColorSpace().getName(), components, rgb);
  }

  /**
   * 按栏和行还原正文，补间隔与换行后记录字形偏移，保持搜索定位一致。
   *
   * @param pageNumber 本次处理使用的页面Number
   * @param preserveParagraphs 是否按段落保留原文结构
   * @return 本次操作得到的 TextResult.PageText
   */
  private TextResult.PageText result(int pageNumber, boolean preserveParagraphs) {
    List<List<Glyph>> columns = splitColumns(glyphs);
    StringBuilder text = new StringBuilder();
    List<TextResult.TextSpan> spans = new ArrayList<>();
    List<TextResult.Paragraph> paragraphs = new ArrayList<>();
    int paragraphStart = 0;
    for (List<Glyph> column : columns) {
      List<List<Glyph>> lines = lines(column);
      Glyph previousLine = null;
      for (List<Glyph> line : lines) {
        Glyph first = line.getFirst();
        if (!text.isEmpty()) {
          boolean newParagraph =
              previousLine == null
                  || previousLine.baseline - first.baseline
                      > Math.max(first.size, previousLine.size) * 1.6;
          if (newParagraph && preserveParagraphs) {
            paragraphs.add(
                new TextResult.Paragraph(
                    text.substring(paragraphStart), paragraphStart, text.length()));
            text.append("\n\n");
            paragraphStart = text.length();
          } else {
            text.append('\n');
          }
        }
        Glyph previous = null;
        for (Glyph glyph : line) {
          if (previous != null
              && !glyph.text.isBlank()
              && !previous.text.isBlank()
              && glyph.rect.x() - (previous.rect.x() + previous.rect.width())
                  > Math.max(1, previous.space * 0.5f)) {
            text.append(' ');
          }
          // 偏移以补过空格和换行的页内文本为准，搜索命中后才能映射回字形位置。
          int start = text.length();
          text.append(glyph.text);
          spans.add(
              new TextResult.TextSpan(
                  glyph.text,
                  start,
                  text.length(),
                  glyph.rect,
                  glyph.baseline,
                  glyph.font,
                  glyph.size,
                  glyph.fill,
                  glyph.stroke,
                  glyph.mode));
          previous = glyph;
        }
        previousLine = first;
      }
    }
    if (preserveParagraphs && !text.isEmpty()) {
      paragraphs.add(
          new TextResult.Paragraph(text.substring(paragraphStart), paragraphStart, text.length()));
    }
    var box = page.getCropBox();
    return new TextResult.PageText(
        pageNumber,
        new Rect(box.getLowerLeftX(), box.getLowerLeftY(), box.getWidth(), box.getHeight()),
        page.getRotation(),
        page.getUserUnit(),
        text.toString(),
        spans,
        blocks(pageNumber, text.toString(), spans),
        paragraphs,
        diagnostics);
  }

  /**
   * 处理 文本Collector 中的 blocks 操作。
   *
   * @param page 要处理的页面或页码
   * @param text 本次处理的文本
   * @param spans 参与本次处理的spans集合
   * @return 按当前筛选或转换规则得到的 List&lt;TextResult.TextBlock&gt;
   */
  private static List<TextResult.TextBlock> blocks(
      int page, String text, List<TextResult.TextSpan> spans) {
    List<TextResult.TextBlock> blocks = new ArrayList<>();
    TextResult.TextSpan first = null, previous = null;
    Rect bounds = null;
    for (var span : spans) {
      if (previous != null && !continuesBlock(previous, span, text)) {
        blocks.add(
            new TextResult.TextBlock(
                page,
                text.substring(first.start(), previous.end()),
                first.start(),
                previous.end(),
                bounds,
                first.font(),
                first.fontSize(),
                first.fillColor()));
        first = null;
      }
      if (first == null) {
        first = span;
        bounds = span.bounds();
      } else {
        var next = span.bounds();
        float x = Math.min(bounds.x(), next.x()), y = Math.min(bounds.y(), next.y());
        float right = Math.max(bounds.x() + bounds.width(), next.x() + next.width());
        float top = Math.max(bounds.y() + bounds.height(), next.y() + next.height());
        bounds = new Rect(x, y, right - x, top - y);
      }
      previous = span;
    }
    if (first != null)
      blocks.add(
          new TextResult.TextBlock(
              page,
              text.substring(first.start(), previous.end()),
              first.start(),
              previous.end(),
              bounds,
              first.font(),
              first.fontSize(),
              first.fillColor()));
    return blocks;
  }

  /**
   * continuesBlock。
   *
   * @param previous 传入的 TextResult.TextSpan 类型参数 previous
   * @param next 传入的 TextResult.TextSpan 类型参数 next
   * @param text 本次处理的文本
   * @return 布尔判断结果；true 表示当前条件成立
   */
  private static boolean continuesBlock(
      TextResult.TextSpan previous, TextResult.TextSpan next, String text) {
    return Objects.equals(previous.font(), next.font())
        && Math.abs(previous.fontSize() - next.fontSize()) < 0.01f
        && Objects.equals(previous.fillColor(), next.fillColor())
        && Objects.equals(previous.strokeColor(), next.strokeColor())
        && previous.renderingMode() == next.renderingMode()
        && Math.abs(previous.baselineY() - next.baselineY()) <= Math.max(1, next.fontSize() * 0.25f)
        && next.bounds().x() >= previous.bounds().x() - 1
        && next.bounds().x() - previous.bounds().x() - previous.bounds().width()
            <= Math.max(1, next.fontSize() * 0.6f)
        && !text.substring(previous.end(), next.start()).contains("\n");
  }

  /**
   * 查找足够宽的水平空隙，确认左右两侧有足够文本行才尝试双栏阅读。
   *
   * @param input 待读取或转换的输入
   * @return 按当前筛选或转换规则得到的 List&lt;List&lt;Glyph&gt;&gt;
   */
  private static List<List<Glyph>> splitColumns(List<Glyph> input) {
    if (input.isEmpty()) return List.of();
    var sorted = input.stream().sorted(Comparator.comparingDouble(g -> g.rect.x())).toList();
    float right = sorted.getFirst().rect.x() + sorted.getFirst().rect.width();
    float largestGap = 36, split = Float.NaN;
    for (Glyph glyph : sorted) {
      float gap = glyph.rect.x() - right;
      if (gap > largestGap) {
        largestGap = gap;
        split = right + gap / 2;
      }
      right = Math.max(right, glyph.rect.x() + glyph.rect.width());
    }
    if (Float.isNaN(split)) return List.of(input);
    float boundary = split;
    var left = input.stream().filter(g -> g.rect.x() < boundary).toList();
    var second = input.stream().filter(g -> g.rect.x() >= boundary).toList();
    // 至少两行重复对齐才判为双栏，避免把一行内的大间距视作栏间距。
    if (lines(left).size() < 2 || lines(second).size() < 2) return List.of(input);
    return List.of(left, second);
  }

  /**
   * 处理 文本Collector 中的 行 操作。
   *
   * @param input 待读取或转换的输入
   * @return 按当前筛选或转换规则得到的 List&lt;List&lt;Glyph&gt;&gt;
   */
  private static List<List<Glyph>> lines(List<Glyph> input) {
    List<List<Glyph>> result = new ArrayList<>();
    var sorted =
        input.stream()
            .sorted(
                Comparator.comparingDouble((Glyph g) -> -g.baseline)
                    .thenComparingDouble(g -> g.rect.x()))
            .toList();
    for (Glyph glyph : sorted) {
      if (result.isEmpty()
          || Math.abs(result.getLast().getFirst().baseline - glyph.baseline)
              > Math.max(1, glyph.size * 0.25)) {
        result.add(new ArrayList<>());
      }
      result.getLast().add(glyph);
    }
    result.forEach(line -> line.sort(Comparator.comparingDouble(g -> g.rect.x())));
    return result;
  }

  /**
   * 承载 字形 的结构化数据，字段由构造参数定义。
   */
  private record Glyph(
      String text,
      Rect rect,
      float baseline,
      String font,
      float size,
      TextColor fill,
      TextColor stroke,
      int mode,
      float space) {}
}
