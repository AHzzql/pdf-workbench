package cn.edu.pdfworkbench.util;

import java.awt.geom.Point2D;
import java.util.ArrayList;
import java.util.List;
import org.apache.pdfbox.contentstream.PDFGraphicsStreamEngine;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;

/** 只收集实际描边或填充路径中的轴向线段；忽略图片与着色。 */
final class GridCollector extends PDFGraphicsStreamEngine {
  static final float TOLERANCE = 1;
  // 构造路径不等于绘出边框，要等描边或填充指令才决定哪些线段进入网格。
  private final List<Segment> pending = new ArrayList<>();
  private final List<Segment> filledLines = new ArrayList<>();
  private final List<Segment> segments = new ArrayList<>();
  private Point2D current = new Point2D.Float();
  private Point2D start = current;

  /**
   * 构造 GridCollector，保存该组件运行时使用的依赖或初始参数。
   *
   * @param page 要处理的页面或页码
   */
  GridCollector(PDPage page) {
    super(page);
  }

  /**
   * 计算或读取segments，供本类的调用方使用。
   *
   * @return 按当前筛选或转换规则得到的 List&lt;Segment&gt;
   */
  List<Segment> segments() {
    return List.copyOf(segments);
  }

  /**
   * 处理 GridCollector 中的 segment 操作。
   *
   * @param a 传入的 Point2D 类型参数 a
   * @param b 传入的 Point2D 类型参数 b
   */
  private void segment(Point2D a, Point2D b) {
    if (Math.abs(a.getY() - b.getY()) <= TOLERANCE && Math.abs(a.getX() - b.getX()) > TOLERANCE) {
      pending.add(
          new Segment(
              true,
              (float) ((a.getY() + b.getY()) / 2),
              (float) Math.min(a.getX(), b.getX()),
              (float) Math.max(a.getX(), b.getX())));
    } else if (Math.abs(a.getX() - b.getX()) <= TOLERANCE
        && Math.abs(a.getY() - b.getY()) > TOLERANCE) {
      pending.add(
          new Segment(
              false,
              (float) ((a.getX() + b.getX()) / 2),
              (float) Math.min(a.getY(), b.getY()),
              (float) Math.max(a.getY(), b.getY())));
    }
  }

  /**
   * 暂存矩形边供描边；实际填充时仅把细长矩形作为候选表格线。
   *
   * @param a 传入的 Point2D 类型参数 a
   * @param b 传入的 Point2D 类型参数 b
   * @param c 传入的 Point2D 类型参数 c
   * @param d 传入的 Point2D 类型参数 d
   */
  @Override
  public void appendRectangle(Point2D a, Point2D b, Point2D c, Point2D d) {
    int offset = pending.size();
    segment(a, b);
    segment(b, c);
    segment(c, d);
    segment(d, a);
    // 填充区域的外缘不是边框；仅保留以细长矩形绘制的线条。
    double width = a.distance(b), height = b.distance(c);
    if (Math.min(width, height) <= TOLERANCE) {
      filledLines.addAll(pending.subList(offset, pending.size()));
    }
    current = a;
    start = a;
  }

  /**
   * 移动To。
   *
   * @param x 区域或图形在页面坐标系中的横坐标
   * @param y 区域或图形在页面坐标系中的纵坐标
   */
  @Override
  public void moveTo(float x, float y) {
    current = new Point2D.Float(x, y);
    start = current;
  }

  /**
   * 行To。
   *
   * @param x 区域或图形在页面坐标系中的横坐标
   * @param y 区域或图形在页面坐标系中的纵坐标
   */
  @Override
  public void lineTo(float x, float y) {
    Point2D next = new Point2D.Float(x, y);
    segment(current, next);
    current = next;
  }

  /**
   * 更新绘制路径的终点，但曲线不算横线或竖线。
   *
   * @param x1 传入的 float 类型参数 x1
   * @param y1 传入的 float 类型参数 y1
   * @param x2 传入的 float 类型参数 x2
   * @param y2 传入的 float 类型参数 y2
   * @param x3 传入的 float 类型参数 x3
   * @param y3 传入的 float 类型参数 y3
   */
  @Override
  public void curveTo(float x1, float y1, float x2, float y2, float x3, float y3) {
    current = new Point2D.Float(x3, y3);
  }

  /**
   * 读取当前状态坐标点。
   *
   * @return 本次操作得到的 Point2D
   */
  @Override
  public Point2D getCurrentPoint() {
    return current;
  }

  /**
   * 关闭路径。
   */
  @Override
  public void closePath() {
    segment(current, start);
    current = start;
  }

  /**
   * end路径。
   */
  @Override
  public void endPath() {
    pending.clear();
    filledLines.clear();
  }

  /**
   * 描边路径。
   */
  @Override
  public void strokePath() {
    segments.addAll(pending);
    pending.clear();
    filledLines.clear();
  }

  /**
   * 填充路径。
   *
   * @param windingRule 传入的 int 类型参数 windingRule
   */
  @Override
  public void fillPath(int windingRule) {
    segments.addAll(filledLines);
    pending.clear();
    filledLines.clear();
  }

  /**
   * 填充和描边路径。
   *
   * @param windingRule 传入的 int 类型参数 windingRule
   */
  @Override
  public void fillAndStrokePath(int windingRule) {
    strokePath();
  }

  /**
   * 不处理此回调；本实现不需要响应该事件。
   *
   * @param windingRule 传入的 int 类型参数 windingRule
   */
  @Override
  public void clip(int windingRule) {}

  /**
   * 忽略位图；本收集器只根据矢量线条识别表格，不进行文字识别。
   *
   * @param image 用于绘制、处理或导出的图片资源
   */
  @Override
  public void drawImage(PDImage image) {}

  /**
   * shading填充。
   *
   * @param name 传入的 org.apache.pdfbox.cos.COSName 类型参数 name
   */
  @Override
  public void shadingFill(org.apache.pdfbox.cos.COSName name) {}

  // 横线的 axis 是固定的 y，起止值是 x；竖线反过来。
  /**
   * 承载 Segment 的结构化数据，字段由构造参数定义。
   */
  record Segment(boolean horizontal, float axis, float start, float end) {
    /**
     * 处理 Segment 中的 touches 操作。
     *
     * @param other 传入的 Segment 类型参数 other
     * @return 布尔判断结果；true 表示当前条件成立
     */
    boolean touches(Segment other) {
      if (horizontal == other.horizontal) {
        return Math.abs(axis - other.axis) <= TOLERANCE
            && start <= other.end + TOLERANCE
            && other.start <= end + TOLERANCE;
      }
      return axis >= other.start - TOLERANCE
          && axis <= other.end + TOLERANCE
          && other.axis >= start - TOLERANCE
          && other.axis <= end + TOLERANCE;
    }
  }
}
