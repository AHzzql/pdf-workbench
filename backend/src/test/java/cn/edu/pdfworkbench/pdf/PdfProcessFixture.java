package cn.edu.pdfworkbench.pdf;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

/**
 * 为测试提供 PDF进程测试夹具 相关的夹具或本地替身。
 */
public final class PdfProcessFixture {
  /**
   * main，供相关断言复用。
   *
   * @param arguments 传入的 String[] 类型参数 arguments
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  public static void main(String[] arguments) throws Exception {
    Files.writeString(Path.of("child.pid"), Long.toString(ProcessHandle.current().pid()));
    switch (arguments[0]) {
      case "echo" -> {
        int length = System.in.readAllBytes().length;
        boolean clean = System.getenv().keySet().stream().allMatch(name ->
            java.util.Set.of("SYSTEMROOT", "WINDIR", "TEMP", "TMP").contains(name.toUpperCase(java.util.Locale.ROOT)));
        Files.writeString(Path.of("result.txt"), length + ":" + clean);
      }
      case "hang" -> Thread.sleep(60000);
      case "crash" -> { System.err.print("fixture-private-detail"); System.exit(7); }
      case "grow" -> {
        try (var output = Files.newOutputStream(Path.of("output.bin"))) {
          for (int i = 0; i < 1000; i++) { output.write(new byte[8192]); output.flush(); Thread.sleep(2); }
        }
      }
      case "transient-locks" -> {
        var profile = Files.createDirectory(Path.of("office-profile"));
        var locks = IntStream.range(0, 128)
            .mapToObj(i -> profile.resolve(".lock-" + i)).toList();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        do {
          for (Path lock : locks) Files.createFile(lock);
          for (Path lock : locks) Files.delete(lock);
        } while (System.nanoTime() < deadline);
        Files.writeString(Path.of("result.txt"), "done");
      }
      case "memory" -> {
        var buffers = new ArrayList<byte[]>();
        while (true) buffers.add(new byte[1024 * 1024]);
      }
      default -> throw new IllegalArgumentException();
    }
  }
}
