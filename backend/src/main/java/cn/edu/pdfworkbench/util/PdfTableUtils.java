package cn.edu.pdfworkbench.util;

import cn.edu.pdfworkbench.model.*;
import cn.edu.pdfworkbench.model.TextResult.TextSpan;
import cn.edu.pdfworkbench.util.GridCollector.Segment;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.apache.pdfbox.pdmodel.PDDocument;

/** 水平、垂直边框构成的简单规则表格。 */
public final class PdfTableUtils {
  /**
   * 构造 PdfTableUtils，使用类中定义的默认初始状态。
   */
  private PdfTableUtils() {}

  /**
   * 提取指定页中完整的规则网格，空单元格保留，复杂合并结构不作为规则表返回。
   *
   * @param input PDF 文件
   * @param password 打开密码
   * @param options 页码与可选区域
   * @return 按页和页面位置排列的表格；无表格返回空列表
   * @throws IOException 文件读取、密码或权限错误
   * @throws IllegalArgumentException 页码或区域非法
   */
  public static List<TableData> extract(Path input, String password, TableOptions options)
      throws IOException {
    validate(options);
    try (var document = PdfFiles.open(input, password)) {
      return tables(document, options);
    }
  }

  /**
   * extract。
   *
   * @param document 待处理的文档或文档标识
   * @param options 控制本次操作的选项
   * @return 按当前筛选或转换规则得到的 List&lt;TableData&gt;
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public static List<TableData> extract(PDDocument document, TableOptions options)
      throws IOException {
    validate(options);
    return tables(document, options);
  }

  /**
   * validate。
   *
   * @param options 控制本次操作的选项
   */
  private static void validate(TableOptions options) {
    if (options == null) throw new IllegalArgumentException("表格选项不能为空");
    Rect region = options.region();
    if (region != null
        && (!Float.isFinite(region.x())
            || !Float.isFinite(region.y())
            || !Float.isFinite(region.width())
            || !Float.isFinite(region.height())
            || region.width() <= 0
            || region.height() <= 0)) {
      throw new IllegalArgumentException("表格区域非法");
    }
  }

  /**
   * 处理 PDF表格Utils 中的 表格 操作。
   *
   * @param document 待处理的文档或文档标识
   * @param options 控制本次操作的选项
   * @return 按当前筛选或转换规则得到的 List&lt;TableData&gt;
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  private static List<TableData> tables(PDDocument document, TableOptions options)
      throws IOException {
    PdfFiles.requireExtraction(document);
    var region = options.region();
    List<TableData> tables = new ArrayList<>();
    for (int page : PageSelection.parse(options.pages(), document.getNumberOfPages()).pages()) {
      var source = document.getPage(page - 1);
      var collector = new GridCollector(source);
      collector.processPage(source);
      var spans = TextCollector.collect(document, page, false).spans();
      // 先从相接的线段找网格候选，再检查横竖线是否贯穿整表，排除边线缺失的结构。
      for (var group : components(collector.segments())) {
        var xs = axes(group, false);
        var ys = axes(group, true);
        if (xs.size() < 2
            || ys.size() < 2
            || (xs.size() == 2 && ys.size() == 2)
            || !isGrid(group, xs, ys)) continue;
        var bounds =
            new Rect(
                xs.getFirst(),
                ys.getFirst(),
                xs.getLast() - xs.getFirst(),
                ys.getLast() - ys.getFirst());
        if (region != null && !contains(region, bounds)) continue;
        List<List<String>> rows = new ArrayList<>();
        for (int row = ys.size() - 2; row >= 0; row--) {
          List<String> cells = new ArrayList<>();
          for (int col = 0; col < xs.size() - 1; col++) {
            float x = xs.get(col), y = ys.get(row);
            var cell = new Rect(x, y, xs.get(col + 1) - x, ys.get(row + 1) - y);
            cells.add(cellText(spans, cell));
          }
          rows.add(cells);
        }
        tables.add(new TableData(page, bounds, rows));
      }
    }
    tables.sort(
        Comparator.comparingInt(TableData::page)
            .thenComparingDouble(t -> -t.bounds().y())
            .thenComparingDouble(t -> t.bounds().x()));
    return List.copyOf(tables);
  }

  /**
   * 以 UTF-8 BOM 写出 CSV，字段全部加引号，公式前缀添加单引号用于电子表格安全打开。
   *
   * @param table 表格数据
   * @param output 输出文件路径，父目录必须存在
   * @throws IOException 无法写入输出文件
   * @throws IllegalArgumentException 参数为空
   */
  public static void writeCsv(TableData table, Path output) throws IOException {
    if (table == null || output == null) throw new IllegalArgumentException("表格与输出路径不能为空");
    Path temporary = PdfFiles.temporaryOutput(output, "csv-");
    try {
      writeCsvContent(table, temporary);
      Files.move(temporary, output, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    } catch (IOException exception) {
      throw new cn.edu.pdfworkbench.exception.PdfProcessingException(
          "OUTPUT_CREATE_FAILED", "CSV 输出文件无法写入", exception);
    } finally {
      Files.deleteIfExists(temporary);
    }
  }

  /**
   * 用带 BOM 的 UTF-8 输出 CSV，转义引号，并对疑似公式的字段加文字前缀。
   *
   * @param table 本次处理使用的表格
   * @param output 输出位置或输出流
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  private static void writeCsvContent(TableData table, Path output) throws IOException {
    try (var writer = Files.newBufferedWriter(output, StandardCharsets.UTF_8)) {
      writer.write('\uFEFF');
      for (List<String> row : table.rows()) {
        for (int index = 0; index < row.size(); index++) {
          if (index > 0) writer.write(',');
          String value = row.get(index);
          String stripped = value.stripLeading();
          if (!stripped.isEmpty() && "=+-@".indexOf(stripped.charAt(0)) >= 0) value = "'" + value;
          writer.write('"');
          writer.write(value.replace("\"", "\"\""));
          writer.write('"');
        }
        writer.write("\r\n");
      }
    }
  }

  /**
   * 计算或读取contains，供本类的调用方使用。
   *
   * @param outer 传入的 Rect 类型参数 outer
   * @param inner 传入的 Rect 类型参数 inner
   * @return 布尔判断结果；true 表示当前条件成立
   */
  private static boolean contains(Rect outer, Rect inner) {
    return inner.x() >= outer.x()
        && inner.y() >= outer.y()
        && inner.x() + inner.width() <= outer.x() + outer.width()
        && inner.y() + inner.height() <= outer.y() + outer.height();
  }

  // 按字形中心归属单元格，左下边界包含、右上边界排除，防止压线字形被重复计入。
  /**
   * 按字形中心归属单元格，包含左下边界而排除右上边界，防止重复计算。
   *
   * @param spans 参与本次处理的spans集合
   * @param cell 本次处理使用的单元格
   * @return 本次操作得到的 String
   */
  private static String cellText(List<TextSpan> spans, Rect cell) {
    var selected =
        spans.stream()
            .filter(s -> {
              float x = s.bounds().x() + s.bounds().width() / 2,
                  y = s.bounds().y() + s.bounds().height() / 2;
              return x >= cell.x()
                  && x < cell.x() + cell.width()
                  && y >= cell.y()
                  && y < cell.y() + cell.height();
            })
            .sorted(
                Comparator.comparingDouble((TextSpan s) -> -s.baselineY())
                    .thenComparingDouble(s -> s.bounds().x()))
            .toList();
    StringBuilder text = new StringBuilder();
    TextSpan previous = null;
    for (TextSpan span : selected) {
      if (previous != null) {
        if (Math.abs(previous.baselineY() - span.baselineY()) > span.fontSize() * 0.25)
          text.append('\n');
        else if (span.start() > previous.end()) text.append(' ');
      }
      text.append(span.text());
      previous = span;
    }
    return text.toString().strip();
  }

  /**
   * 处理 PDF表格Utils 中的 components 操作。
   *
   * @param input 待读取或转换的输入
   * @return 按当前筛选或转换规则得到的 List&lt;List&lt;Segment&gt;&gt;
   */
  private static List<List<Segment>> components(List<Segment> input) {
    var remaining = new ArrayList<>(input);
    List<List<Segment>> groups = new ArrayList<>();
    while (!remaining.isEmpty()) {
      var queue = new ArrayDeque<Segment>();
      queue.add(remaining.removeLast());
      List<Segment> group = new ArrayList<>();
      while (!queue.isEmpty()) {
        Segment current = queue.remove();
        group.add(current);
        var iterator = remaining.iterator();
        while (iterator.hasNext()) {
          Segment candidate = iterator.next();
          if (current.touches(candidate)) {
            queue.add(candidate);
            iterator.remove();
          }
        }
      }
      groups.add(group);
    }
    return groups;
  }

  /**
   * 处理 PDF表格Utils 中的 axes 操作。
   *
   * @param group 参与本次处理的group集合
   * @param horizontal 是否启用「horizontal」所对应的行为
   * @return 按当前筛选或转换规则得到的 List&lt;Float&gt;
   */
  private static List<Float> axes(List<Segment> group, boolean horizontal) {
    var sorted =
        group.stream()
            .filter(s -> s.horizontal() == horizontal)
            .map(Segment::axis)
            .sorted()
            .toList();
    List<Float> unique = new ArrayList<>();
    for (float value : sorted) {
      if (unique.isEmpty() || value - unique.getLast() > GridCollector.TOLERANCE) unique.add(value);
    }
    return unique;
  }

  /**
   * 判断Grid。
   *
   * @param group 参与本次处理的group集合
   * @param xs 参与本次处理的xs集合
   * @param ys 参与本次处理的ys集合
   * @return 条件满足时为 true，否则为 false
   */
  private static boolean isGrid(List<Segment> group, List<Float> xs, List<Float> ys) {
    for (float x : xs) if (!covers(group, false, x, ys.getFirst(), ys.getLast())) return false;
    for (float y : ys) if (!covers(group, true, y, xs.getFirst(), xs.getLast())) return false;
    return true;
  }

  /**
   * 处理 PDF表格Utils 中的 covers 操作。
   *
   * @param group 参与本次处理的group集合
   * @param horizontal 是否启用「horizontal」所对应的行为
   * @param axis 传入的 float 类型参数 axis
   * @param start 起始位置或下界
   * @param end 结束位置或上界
   * @return 处理或检查成功时为 true；未通过或未应用时为 false
   */
  private static boolean covers(
      List<Segment> group, boolean horizontal, float axis, float start, float end) {
    float cursor = start;
    var segments =
        group.stream()
            .filter(s ->
                s.horizontal() == horizontal
                    && Math.abs(s.axis() - axis) <= GridCollector.TOLERANCE)
            .sorted(Comparator.comparingDouble(Segment::start))
            .toList();
    for (Segment segment : segments) {
      if (segment.start() > cursor + GridCollector.TOLERANCE) return false;
      cursor = Math.max(cursor, segment.end());
      if (cursor >= end - GridCollector.TOLERANCE) return true;
    }
    return false;
  }
}
