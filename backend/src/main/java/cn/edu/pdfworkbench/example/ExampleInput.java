package cn.edu.pdfworkbench.example;

import java.io.IOException;
import java.nio.file.*;

/**
 * 封装 Example输入 的状态与操作，供所属模块复用。
 */
final class ExampleInput {
  final Path input, output;
  final String password = System.getenv("PDF_INPUT_PASSWORD");

  /**
   * 构造 ExampleInput，保存该组件运行时使用的依赖或初始参数。
   *
   * @param args Java 进程收到的命令行参数
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  ExampleInput(String[] args) throws IOException {
    if (args.length < 2) throw new IllegalArgumentException("参数：输入 PDF 路径 输出目录");
    input = Path.of(args[0]);
    output = Files.createDirectories(Path.of(args[1]));
  }

  /**
   * 处理 Example输入 中的 secret 操作。
   *
   * @param name 传入的 String 类型参数 name
   * @return 本次操作得到的 String
   */
  static String secret(String name) {
    String value = System.getenv(name);
    if (value == null) throw new IllegalArgumentException("缺少环境变量：" + name);
    return value;
  }
}
