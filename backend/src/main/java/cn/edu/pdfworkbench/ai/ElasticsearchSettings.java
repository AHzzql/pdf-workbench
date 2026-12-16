package cn.edu.pdfworkbench.ai;

import java.net.URI;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 校验搜索服务地址与别名，并派生物理索引名。
 */
@Component
public record ElasticsearchSettings(
    @Value("${search.url:http://127.0.0.1:19200}") String url,
    @Value("${search.username:elastic}") String username,
    @Value("${search.password:}") String password,
    @Value("${search.alias:pdf-workbench-chunks}") String alias) {
  /**
   * 构造 ElasticsearchSettings，保存该组件运行时使用的依赖或初始参数。
   *
   * @param url 本次处理使用的URL
   * @param username 传入的 String 类型参数 username
   * @param password 用于本次文档或账户校验的口令
   * @param alias 传入的 String 类型参数 alias
   */
  public ElasticsearchSettings {
    var uri = URI.create(url);
    if (!java.util.Set.of("http", "https").contains(uri.getScheme())
        || uri.getHost() == null
        || uri.getUserInfo() != null
        || uri.getQuery() != null
        || uri.getFragment() != null
        || !java.util.Set.of("", "/").contains(uri.getPath()))
      throw new IllegalArgumentException("Invalid Elasticsearch endpoint");
    if (alias == null || !alias.matches("pdf-workbench-[a-z0-9-]{1,160}"))
      throw new IllegalArgumentException("Invalid Elasticsearch alias");
    url = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
  }

  /**
   * physical索引。
   *
   * @return 本次操作得到的 String
   */
  public String physicalIndex() {
    return alias + "-v1";
  }

  /**
   * 生成便于日志或调试阅读的文本表示。
   *
   * @return 本次操作得到的 String
   */
  @Override
  public String toString() {
    return "ElasticsearchSettings[alias=" + alias + "]";
  }
}
