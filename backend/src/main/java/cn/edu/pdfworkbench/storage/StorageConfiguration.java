package cn.edu.pdfworkbench.storage;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@Configuration(proxyBeanMethods=false)
public class StorageConfiguration {
  // 两个独立迁移入口共用连接规则，迁移目标与模式仍由各入口校验。
  static DriverManagerDataSource migrationDataSource() {
    var env = System.getenv();
    return new DriverManagerDataSource(
        env.getOrDefault("DATABASE_URL", "jdbc:postgresql://127.0.0.1:15432/pdf_workbench"),
        env.getOrDefault("DATABASE_USER", "pdf_workbench"),
        env.getOrDefault("DATABASE_PASSWORD", env.get("POSTGRES_PASSWORD")));
  }

  @Bean S3ObjectStore objectStore(@Value("${storage.endpoint}") String endpoint,
      @Value("${storage.region}") String region, @Value("${storage.bucket}") String bucket,
      @Value("${storage.access-key}") String accessKey, @Value("${storage.secret-key}") String secretKey) {
    return new S3ObjectStore(new S3Settings(endpoint,region,bucket,accessKey,secretKey));
  }
  @Bean DocumentStorage documentStorage(JdbcTemplate jdbc, S3ObjectStore objects) {
    return new DocumentStorage(jdbc,objects);
  }
}
