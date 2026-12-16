package cn.edu.pdfworkbench.model;

import java.nio.file.Path;

/** x、y 为默认用户空间图片左下角；width、height 为等比缩放边界。 */
public record ImageWatermark(
    String pages,
    Path image,
    float x,
    float y,
    float width,
    float height,
    float angle,
    float opacity) {
  /**
   * 带有图片。
   *
   * @param file 本次操作使用的文件
   * @return 本次操作得到的 ImageWatermark
   */
  public ImageWatermark withImage(Path file) {
    return new ImageWatermark(pages, file, x, y, width, height, angle, opacity);
  }
}
