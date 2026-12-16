package cn.edu.pdfworkbench.model;

import java.util.List;

/** 图片原始编码流及绘制位置，原始流不一定是独立图片文件。 */
public record ImageData(
    String id,
    String source,
    int width,
    int height,
    String filters,
    byte[] rawData,
    List<Occurrence> occurrences) {
  /**
   * 构造 ImageData，保存该组件运行时使用的依赖或初始参数。
   *
   * @param id 当前资源的唯一标识
   * @param source 本次处理的源数据或路径
   * @param width 区域或输出宽度
   * @param height 区域或输出高度
   * @param filters 传入的 String 类型参数 filters
   * @param rawData 传入的 byte[] 类型参数 rawData
   * @param occurrences 参与本次处理的occurrences集合
   */
  public ImageData {
    rawData = rawData.clone();
    occurrences = List.copyOf(occurrences);
  }

  /**
   * rawData。
   *
   * @return 本次操作得到的 byte[]
   */
  @Override
  public byte[] rawData() {
    return rawData.clone();
  }

  /**
   * 承载 Occurrence 的结构化数据，字段由构造参数定义。
   */
  public record Occurrence(int page, Rect bounds) {}
}
