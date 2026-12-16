package cn.edu.pdfworkbench.example;

import cn.edu.pdfworkbench.util.PdfInfoUtils;
import com.fasterxml.jackson.databind.ObjectMapper;

/** 参数：输入 PDF、输出目录。 */
public final class InfoExample {
  /**
   * 构造 InfoExample，使用类中定义的默认初始状态。
   */
  private InfoExample() {}

  /**
   * 应用入口，使用命令行参数选择当前进程的启动方式。
   *
   * @param args Java 进程收到的命令行参数
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  public static void main(String[] args) throws Exception {
    var input = new ExampleInput(args);
    new ObjectMapper()
        .writeValue(
            input.output.resolve("info.json").toFile(),
            PdfInfoUtils.read(input.input, input.password));
  }
}
