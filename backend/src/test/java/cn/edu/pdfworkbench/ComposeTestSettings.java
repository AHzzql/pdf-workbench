package cn.edu.pdfworkbench;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

public final class ComposeTestSettings {
  private ComposeTestSettings() {}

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
