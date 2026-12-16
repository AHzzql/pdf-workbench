package cn.edu.pdfworkbench.model;

import java.util.List;

/** 分页文字及可独立于 PDF 文档保存的几何数据。 */
public record TextResult(List<PageText> pages) {
  /**
   * 构造 TextResult，保存该组件运行时使用的依赖或初始参数。
   *
   * @param pages 待处理页面的选择范围
   */
  public TextResult {
    pages = List.copyOf(pages);
  }

  /**
   * 承载 页面文本 的结构化数据，字段由构造参数定义。
   */
  public record PageText(
      int page,
      Rect cropBox,
      int rotation,
      float userUnit,
      String text,
      List<TextSpan> spans,
      List<TextBlock> blocks,
      List<Paragraph> paragraphs,
      List<String> diagnostics) {
    /**
     * 构造 PageText，保存该组件运行时使用的依赖或初始参数。
     *
     * @param page 要处理的页面或页码
     * @param cropBox 传入的 Rect 类型参数 cropBox
     * @param rotation 调用方要求的旋转角度
     * @param userUnit 传入的 float 类型参数 userUnit
     * @param text 本次处理的文本
     * @param spans 参与本次处理的spans集合
     * @param blocks 参与本次处理的blocks集合
     * @param paragraphs 参与本次处理的段落集合
     * @param diagnostics 参与本次处理的diagnostics集合
     */
    public PageText {
      spans = List.copyOf(spans);
      blocks = List.copyOf(blocks);
      paragraphs = List.copyOf(paragraphs);
      diagnostics = List.copyOf(diagnostics);
    }
  }

  /**
   * 承载 文本Color 的结构化数据，字段由构造参数定义。
   */
  public record TextColor(String colorSpace, List<Float> components, String rgb) {
    /**
     * 构造 TextColor，保存该组件运行时使用的依赖或初始参数。
     *
     * @param colorSpace 传入的 String 类型参数 colorSpace
     * @param components 参与本次处理的components集合
     * @param rgb 传入的 String 类型参数 rgb
     */
    public TextColor {
      components = List.copyOf(components);
    }
  }

  /**
   * 承载 文本Span 的结构化数据，字段由构造参数定义。
   */
  public record TextSpan(
      String text,
      int start,
      int end,
      Rect bounds,
      float baselineY,
      String font,
      float fontSize,
      TextColor fillColor,
      TextColor strokeColor,
      int renderingMode) {}

  /**
   * 承载 文本Block 的结构化数据，字段由构造参数定义。
   */
  public record TextBlock(
      int page,
      String text,
      int start,
      int end,
      Rect bounds,
      String font,
      float fontSize,
      TextColor fillColor) {}

  /**
   * 承载 Paragraph 的结构化数据，字段由构造参数定义。
   */
  public record Paragraph(String text, int start, int end) {}
}
