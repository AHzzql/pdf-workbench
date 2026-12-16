package cn.edu.pdfworkbench.storage;

import java.net.URI;
import java.util.Map;
import java.util.Set;

/**
 * 承载 S3配置 的结构化数据，字段由构造参数定义。
 */
public record S3Settings(
    String endpoint, String region, String bucket, String accessKey, String secretKey) {
  /**
   * 构造 S3Settings，保存该组件运行时使用的依赖或初始参数。
   *
   * @param endpoint 传入的 String 类型参数 endpoint
   * @param region 要处理的页面选区；是否允许为空由此方法决定
   * @param bucket 本次处理使用的存储桶
   * @param accessKey 本次处理使用的访问权键
   * @param secretKey 本次处理使用的secret键
   */
  public S3Settings {
    var uri = URI.create(endpoint);
    if (!Set.of("http", "https").contains(uri.getScheme())
        || uri.getHost() == null
        || uri.getUserInfo() != null
        || uri.getQuery() != null
        || uri.getFragment() != null
        || !Set.of("", "/").contains(uri.getPath())
        || (uri.getScheme().equals("http")
            && !Set.of("127.0.0.1", "localhost", "[::1]", "objects").contains(uri.getHost())))
      throw new IllegalArgumentException("Invalid S3 endpoint; remote connections require HTTPS");
    if (bucket == null
        || !bucket.matches("pdf-workbench-[a-z0-9-]{1,48}")
        || region == null
        || !region.matches("[a-z0-9-]{1,40}"))
      throw new IllegalArgumentException("Invalid S3 bucket or region");
    if (accessKey == null
        || !accessKey.matches("[\\x21-\\x7e]{1,256}")
        || secretKey == null
        || !secretKey.matches("[\\x21-\\x7e]{1,256}"))
      throw new IllegalArgumentException("S3 credentials are required");
    endpoint = endpoint.endsWith("/") ? endpoint.substring(0, endpoint.length() - 1) : endpoint;
  }

  /**
   * 计算或读取environment，供本类的调用方使用。
   *
   * @param values 参与本次处理的values集合
   * @return 本次操作得到的 S3Settings
   */
  public static S3Settings environment(Map<String, String> values) {
    return new S3Settings(
        values.getOrDefault("S3_ENDPOINT", "http://127.0.0.1:18333"),
        values.getOrDefault("S3_REGION", "us-east-1"),
        values.getOrDefault("S3_BUCKET", "pdf-workbench-private"),
        values.get("S3_ACCESS_KEY"),
        values.get("S3_SECRET_KEY"));
  }

  /**
   * 生成便于日志或调试阅读的文本表示。
   *
   * @return 本次操作得到的 String
   */
  @Override
  public String toString() {
    return "S3Settings[bucket=" + bucket + "]";
  }
}
