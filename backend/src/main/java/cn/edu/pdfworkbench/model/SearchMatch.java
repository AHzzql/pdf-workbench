package cn.edu.pdfworkbench.model;

import java.util.List;

/** 匹配偏移使用页面全文的 UTF-16 索引，end 为开区间。 */
public record SearchMatch(int page, String text, int start, int end, List<Rect> bounds) {
  /**
   * 构造 SearchMatch，保存该组件运行时使用的依赖或初始参数。
   *
   * @param page 要处理的页面或页码
   * @param text 本次处理的文本
   * @param start 起始位置或下界
   * @param end 结束位置或上界
   * @param bounds 已计算的几何边界
   */
  public SearchMatch {
    bounds = List.copyOf(bounds);
  }
}
