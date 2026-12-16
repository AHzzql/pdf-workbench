package cn.edu.pdfworkbench.example;

import cn.edu.pdfworkbench.model.EncryptionOptions;
import cn.edu.pdfworkbench.util.PdfEncryptionUtils;

/** 参数：输入 PDF、输出目录；PDF_OWNER_PASSWORD 必填，PDF_USER_PASSWORD 可选。 */
public final class EncryptionExample {
  /**
   * 构造 EncryptionExample，使用类中定义的默认初始状态。
   */
  private EncryptionExample() {}

  /**
   * 应用入口，使用命令行参数选择当前进程的启动方式。
   *
   * @param args Java 进程收到的命令行参数
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  public static void main(String[] args) throws Exception {
    var input = new ExampleInput(args);
    PdfEncryptionUtils.encrypt(
        input.input,
        input.password,
        input.output.resolve("encrypted.pdf"),
        new EncryptionOptions(
            System.getenv("PDF_USER_PASSWORD"),
            ExampleInput.secret("PDF_OWNER_PASSWORD"),
            256,
            false,
            false,
            false));
  }
}
