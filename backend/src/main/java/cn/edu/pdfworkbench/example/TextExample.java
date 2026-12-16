package cn.edu.pdfworkbench.example;

import cn.edu.pdfworkbench.model.*;
import cn.edu.pdfworkbench.util.PdfTextUtils;
import com.fasterxml.jackson.databind.ObjectMapper;

/** 参数：输入 PDF、输出目录；可选 PDF_INPUT_PASSWORD 环境变量。 */
public final class TextExample {
  /**
   * 构造 TextExample，使用类中定义的默认初始状态。
   */
  private TextExample() {}

  /**
   * 应用入口，使用命令行参数选择当前进程的启动方式。
   *
   * @param args Java 进程收到的命令行参数
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  public static void main(String[] args) throws Exception {
    var input = new ExampleInput(args);
    var mapper = new ObjectMapper();
    mapper.writeValue(
        input.output.resolve("text.json").toFile(),
        PdfTextUtils.extract(input.input, input.password, new TextOptions(null, true)));
    mapper.writeValue(
        input.output.resolve("search.json").toFile(),
        PdfTextUtils.search(input.input, input.password, new SearchOptions(null, "\\p{L}+", 0)));
  }
}
