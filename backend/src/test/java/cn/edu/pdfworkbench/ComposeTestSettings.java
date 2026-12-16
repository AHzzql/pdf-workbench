package cn.edu.pdfworkbench;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * 为测试提供 ComposeTest配置 相关的夹具或本地替身。
 */
public final class ComposeTestSettings {
  /**
   * 构造 ComposeTestSettings，使用类中定义的默认初始状态。
   */
  private ComposeTestSettings() {}

  /**
   * environment，供相关断言复用。
   *
   * @return 按当前筛选或转换规则得到的 Map&lt;String, String&gt;
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public static Map<String, String> environment() throws IOException {
    Path file = Path.of(".env");
    if (!Files.isRegularFile(file)) file = Path.of("../.env");
    var values = new HashMap<String, String>();
    for (String line : Files.readAllLines(file)) {
      var pair = line.split("=", 2);
      if (pair.length == 2) values.put(pair[0], pair[1]);
    }
    String port = values.getOrDefault("S3_HOST_PORT", "").strip();
    // The objects hostname is only available to containers on the Compose network.
    values.put("S3_ENDPOINT", "http://127.0.0.1:" + (port.isEmpty() ? "18333" : port));
    return values;
  }
}
