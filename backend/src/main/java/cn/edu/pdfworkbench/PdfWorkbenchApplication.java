package cn.edu.pdfworkbench;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 封装 PDFWorkbenchApplication 的状态与操作，供所属模块复用。
 */
@SpringBootApplication(
    exclude =
        org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration
            .class)
public class PdfWorkbenchApplication {
  /**
   * 应用入口，使用命令行参数选择当前进程的启动方式。
   *
   * @param args Java 进程收到的命令行参数
   */
  public static void main(String[] args) {
    if (args.length == 1 && "--pdf-child".equals(args[0])) {
      System.exit(cn.edu.pdfworkbench.pdf.PdfChild.run(System.in, java.nio.file.Path.of(".")));
      return;
    }
    SpringApplication.run(PdfWorkbenchApplication.class, args);
  }
}
