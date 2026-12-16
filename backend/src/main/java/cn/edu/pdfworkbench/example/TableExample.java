package cn.edu.pdfworkbench.example;

import cn.edu.pdfworkbench.model.TableOptions;
import cn.edu.pdfworkbench.util.PdfTableUtils;
import com.fasterxml.jackson.databind.ObjectMapper;

/** 参数：输入 PDF、输出目录。 */
public final class TableExample {
  /**
   * 构造 TableExample，使用类中定义的默认初始状态。
   */
  private TableExample() {}

  /**
   * 应用入口，使用命令行参数选择当前进程的启动方式。
   *
   * @param args Java 进程收到的命令行参数
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  public static void main(String[] args) throws Exception {
    var input = new ExampleInput(args);
    var tables = PdfTableUtils.extract(input.input, input.password, new TableOptions(null, null));
    new ObjectMapper().writeValue(input.output.resolve("tables.json").toFile(), tables);
    for (int i = 0; i < tables.size(); i++)
      PdfTableUtils.writeCsv(tables.get(i), input.output.resolve("table-" + i + ".csv"));
  }
}
