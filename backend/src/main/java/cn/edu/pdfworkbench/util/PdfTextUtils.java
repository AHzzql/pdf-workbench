package cn.edu.pdfworkbench.util;

import cn.edu.pdfworkbench.model.*;
import cn.edu.pdfworkbench.exception.PdfParameterException;
import com.google.re2j.Pattern;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.apache.pdfbox.pdmodel.PDDocument;

/** 分页文本、样式及正则检索。 */
public final class PdfTextUtils {
  /**
   * 构造 PdfTextUtils，使用类中定义的默认初始状态。
   */
  private PdfTextUtils() {}

  /**
   * 提取指定页的文字及默认用户空间位置，内部文档在返回前关闭。
   *
   * @param input PDF 文件
   * @param password 打开密码，未加密时允许 null
   * @param options 页码与段落选项
   * @return 包含空白页的分页结果
   * @throws IOException 文件读取、密码或权限错误
   * @throws IllegalArgumentException 页码非法
   */
  public static TextResult extract(Path input, String password, TextOptions options)
      throws IOException {
    Objects.requireNonNull(options, "文本选项不能为空");
    try (var document = PdfFiles.open(input, password)) {
      return extract(document, options);
    }
  }

  /** 复用调用方已打开的文档，提取前仍检查复制权限。 */
  public static TextResult extract(PDDocument document, TextOptions options) throws IOException {
    PdfFiles.requireExtraction(document);
    var pages = new ArrayList<TextResult.PageText>();
    for (int number : PageSelection.parse(options.pages(), document.getNumberOfPages()).pages())
      pages.add(TextCollector.collect(document, number, options.preserveParagraphs()));
    return new TextResult(pages);
  }

  /**
   * 在保留段落的逐页文本中进行 RE2/J 匹配，不跨页匹配。
   *
   * @param input PDF 文件
   * @param password 打开密码
   * @param options 表达式、页码和匹配标记
   * @return 命中文字、UTF-16 偏移及字形矩形；无命中返回空列表
   * @throws IOException 文件处理失败
   * @throws IllegalArgumentException 表达式或标记不支持
   */
  public static List<SearchMatch> search(Path input, String password, SearchOptions options)
      throws IOException {
    var pattern = pattern(options);
    return matches(extract(input, password, new TextOptions(options.pages(), true)), pattern);
  }

  /**
   * 搜索。
   *
   * @param document 待处理的文档或文档标识
   * @param options 控制本次操作的选项
   * @return 按当前筛选或转换规则得到的 List&lt;SearchMatch&gt;
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public static List<SearchMatch> search(PDDocument document, SearchOptions options)
      throws IOException {
    var pattern = pattern(options);
    return matches(extract(document, new TextOptions(options.pages(), true)), pattern);
  }

  /**
   * 处理 PDF文本Utils 中的 表达式 操作。
   *
   * @param options 控制本次操作的选项
   * @return 本次操作得到的 Pattern
   */
  private static Pattern pattern(SearchOptions options) {
    Objects.requireNonNull(options, "搜索选项不能为空");
    if (options.pattern() == null || options.pattern().isBlank()) {
      throw new PdfParameterException("INVALID_REGEX", "搜索表达式不能为空");
    }
    int supported = Pattern.CASE_INSENSITIVE | Pattern.MULTILINE | Pattern.DOTALL;
    if ((options.flags() & ~supported) != 0)
      throw new PdfParameterException("INVALID_REGEX", "不支持的搜索标记");
    try {
      return Pattern.compile(options.pattern(), options.flags());
    } catch (com.google.re2j.PatternSyntaxException exception) {
      throw new PdfParameterException("INVALID_REGEX", "正则表达式语法错误或不受支持", exception);
    }
  }

  /**
   * 逐页匹配正文，将命中区间映射回字形，返回可高亮的去重矩形。
   *
   * @param result 本次处理使用的结果
   * @param pattern 将要匹配的正则表达式
   * @return 按当前筛选或转换规则得到的 List&lt;SearchMatch&gt;
   */
  private static List<SearchMatch> matches(TextResult result, Pattern pattern) {
    List<SearchMatch> matches = new ArrayList<>();
    for (var page : result.pages()) {
      var matcher = pattern.matcher(page.text());
      while (matcher.find()) {
        int start = matcher.start(), end = matcher.end();
        var bounds =
            page.spans().stream()
                .filter(span -> span.start() < end && span.end() > start)
                .map(TextResult.TextSpan::bounds)
                .distinct()
                .toList();
        matches.add(new SearchMatch(page.page(), matcher.group(), start, end, bounds));
      }
    }
    return List.copyOf(matches);
  }
}
