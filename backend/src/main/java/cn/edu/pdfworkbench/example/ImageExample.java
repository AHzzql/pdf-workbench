package cn.edu.pdfworkbench.example;

import cn.edu.pdfworkbench.model.ImageFormat;
import cn.edu.pdfworkbench.util.PdfImageUtils;
import java.nio.file.Files;

/** 参数：输入 PDF、输出目录。 */
public final class ImageExample {
  /**
   * 构造 ImageExample，使用类中定义的默认初始状态。
   */
  private ImageExample() {}

  /**
   * 应用入口，使用命令行参数选择当前进程的启动方式。
   *
   * @param args Java 进程收到的命令行参数
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  public static void main(String[] args) throws Exception {
    var input = new ExampleInput(args);
    for (var image : PdfImageUtils.extract(input.input, input.password))
      Files.write(input.output.resolve(image.id() + ".bin"), image.rawData());
    PdfImageUtils.export(input.input, input.password, input.output, ImageFormat.PNG);
    PdfImageUtils.export(input.input, input.password, input.output, ImageFormat.JPG);
  }
}
