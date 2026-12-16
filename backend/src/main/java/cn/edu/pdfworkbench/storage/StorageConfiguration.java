package cn.edu.pdfworkbench.storage;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * 封装 存储Configuration 的状态与操作，供所属模块复用。
 */
@Configuration(proxyBeanMethods = false)
public class StorageConfiguration {
  // 两个独立迁移入口共用连接规则，迁移目标与模式仍由各入口校验。
  /**
   * 迁移Data源数据。
   *
   * @return 本次操作得到的 DriverManagerDataSource
   */
  static DriverManagerDataSource migrationDataSource() {
    var env = System.getenv();
    return new DriverManagerDataSource(
        env.getOrDefault("DATABASE_URL", "jdbc:postgresql://127.0.0.1:15432/pdf_workbench"),
        env.getOrDefault("DATABASE_USER", "pdf_workbench"),
        env.getOrDefault("DATABASE_PASSWORD", env.get("POSTGRES_PASSWORD")));
  }

  /**
   * 对象Store。
   *
   * @param endpoint 传入的 String 类型参数 endpoint
   * @param region 要处理的页面选区；是否允许为空由此方法决定
   * @param bucket 本次处理使用的存储桶
   * @param accessKey 本次处理使用的访问权键
   * @param secretKey 本次处理使用的secret键
   * @return 本次操作得到的 S3ObjectStore
   */
  @Bean
  S3ObjectStore objectStore(
      @Value("${storage.endpoint}") String endpoint,
      @Value("${storage.region}") String region,
      @Value("${storage.bucket}") String bucket,
      @Value("${storage.access-key}") String accessKey,
      @Value("${storage.secret-key}") String secretKey) {
    return new S3ObjectStore(new S3Settings(endpoint, region, bucket, accessKey, secretKey));
  }

  /**
   * 文档存储。
   *
   * @param jdbc 本次处理使用的数据库
   * @param objects 本次处理使用的对象
   * @return 本次操作得到的 DocumentStorage
   */
  @Bean
  DocumentStorage documentStorage(JdbcTemplate jdbc, S3ObjectStore objects) {
    return new DocumentStorage(jdbc, objects);
  }
}
