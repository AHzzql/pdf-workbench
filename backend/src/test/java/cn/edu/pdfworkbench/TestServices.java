package cn.edu.pdfworkbench;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.DriverManager;
import java.util.*;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * 为测试提供 TestServices 相关的夹具或本地替身。
 */
final class TestServices implements AutoCloseable {
  final String schema = "wb_test_" + UUID.randomUUID().toString().replace("-", "");
  final String namespace = "pdf-workbench:test:" + schema;
  private final Map<String, String> credentials;
  private final HikariDataSource source;
  private boolean closed;
  private cn.edu.pdfworkbench.storage.S3ObjectStore objects;

  /**
   * 构造 TestServices，使用类中定义的默认初始状态。
   */
  TestServices() {
    try {
      credentials = ComposeTestSettings.environment();
      try (var connection = DriverManager.getConnection(baseUrl(), "pdf_workbench", password());
          var statement = connection.createStatement()) {
        statement.execute("CREATE SCHEMA " + schema);
      }
      var config = new HikariConfig();
      config.setJdbcUrl(url());
      config.setUsername("pdf_workbench");
      config.setPassword(password());
      config.setMaximumPoolSize(2);
      config.setMinimumIdle(1);
      config.setConnectionTimeout(5000);
      source = new HikariDataSource(config);
      Flyway.configure().dataSource(source).defaultSchema(schema).cleanDisabled(true).load().migrate();
    } catch (Exception e) {
      throw new IllegalStateException("Local PostgreSQL/Redis fixtures require Docker Compose services", e);
    }
  }

  /**
   * baseURL，供相关断言复用。
   *
   * @return 本次操作得到的 String
   */
  private String baseUrl() {
    return "jdbc:postgresql://127.0.0.1:15432/pdf_workbench";
  }

  /**
   * URL，供相关断言复用。
   *
   * @return 本次操作得到的 String
   */
  String url() { return baseUrl() + "?currentSchema=" + schema; }
  /**
   * 密码，供相关断言复用。
   *
   * @return 本次操作得到的 String
   */
  String password() { return credentials.get("POSTGRES_PASSWORD"); }
  /**
   * 对象配置，供相关断言复用。
   *
   * @return 本次操作得到的 cn.edu.pdfworkbench.storage.S3Settings
   */
  cn.edu.pdfworkbench.storage.S3Settings objectSettings() {
    return cn.edu.pdfworkbench.storage.S3Settings.environment(credentials);
  }
  /**
   * 检索配置，供相关断言复用。
   *
   * @return 本次操作得到的 cn.edu.pdfworkbench.ai.ElasticsearchSettings
   */
  cn.edu.pdfworkbench.ai.ElasticsearchSettings searchSettings() {
    return new cn.edu.pdfworkbench.ai.ElasticsearchSettings("http://127.0.0.1:19200", "elastic",
        credentials.get("ELASTIC_PASSWORD"), "pdf-workbench-test-" + schema.substring("wb_test_".length()));
  }
  /**
   * 任务命名空间，供相关断言复用。
   *
   * @return 本次操作得到的 String
   */
  String taskNamespace() { return "pdf-workbench.test." + schema.substring("wb_test_".length()); }
  /**
   * rabbit，供相关断言复用。
   *
   * @return 本次操作得到的 org.springframework.amqp.rabbit.connection.CachingConnectionFactory
   */
  org.springframework.amqp.rabbit.connection.CachingConnectionFactory rabbit() {
    var factory = new org.springframework.amqp.rabbit.connection.CachingConnectionFactory("127.0.0.1",5672);
    factory.setUsername("workbench"); factory.setPassword(credentials.get("RABBITMQ_PASSWORD")); factory.setVirtualHost("workbench");
    factory.setPublisherConfirmType(org.springframework.amqp.rabbit.connection.CachingConnectionFactory.ConfirmType.CORRELATED);
    factory.setPublisherReturns(true);
    return factory;
  }
  /**
   * 数据库，供相关断言复用。
   *
   * @return 本次操作得到的 JdbcTemplate
   */
  JdbcTemplate jdbc() { return new JdbcTemplate(source); }
  /**
   * 对象，供相关断言复用。
   *
   * @return 本次操作得到的 cn.edu.pdfworkbench.storage.S3ObjectStore
   */
  synchronized cn.edu.pdfworkbench.storage.S3ObjectStore objects() {
    if (objects==null) objects=new cn.edu.pdfworkbench.storage.S3ObjectStore(objectSettings());
    return objects;
  }
  /**
   * 文件，供相关断言复用。
   *
   * @return 本次操作得到的 cn.edu.pdfworkbench.storage.DocumentStorage
   */
  cn.edu.pdfworkbench.storage.DocumentStorage files() {
    return new cn.edu.pdfworkbench.storage.DocumentStorage(jdbc(),objects());
  }

  /**
   * register，供相关断言复用。
   *
   * @param properties 传入的 DynamicPropertyRegistry 类型参数 properties
   */
  void register(DynamicPropertyRegistry properties) {
    properties.add("spring.datasource.url", this::url);
    properties.add("spring.datasource.username", () -> "pdf_workbench");
    properties.add("spring.datasource.password", this::password);
    properties.add("spring.datasource.hikari.maximum-pool-size", () -> 4);
    properties.add("spring.flyway.default-schema", () -> schema);
    properties.add("spring.data.redis.host", () -> "127.0.0.1");
    properties.add("spring.data.redis.port", () -> 16379);
    properties.add("spring.data.redis.username", () -> "workbench");
    properties.add("spring.data.redis.password", () -> credentials.get("REDIS_PASSWORD"));
    properties.add("spring.session.redis.namespace", () -> namespace);
    properties.add("tasks.namespace", this::taskNamespace);
    properties.add("spring.rabbitmq.port", () -> 5672);
    properties.add("spring.rabbitmq.password", () -> credentials.get("RABBITMQ_PASSWORD"));
    properties.add("search.url", () -> "http://127.0.0.1:19200");
    properties.add("search.password", () -> searchSettings().password());
    properties.add("search.alias", () -> searchSettings().alias());
    properties.add("storage.endpoint", () -> objectSettings().endpoint());
    properties.add("storage.access-key", () -> credentials.get("S3_ACCESS_KEY"));
    properties.add("storage.secret-key", () -> credentials.get("S3_SECRET_KEY"));
    properties.add("spring.config.import", () -> "optional:classpath:test-no-local.yml");
    properties.add("ai.api-key", () -> "");
    properties.add("ai.base-url", () -> "http://127.0.0.1:9");
    properties.add("ai.rerank-url", () -> "http://127.0.0.1:9");
  }

  /**
   * close，供相关断言复用。
   */
  public void close() {
    if (closed) return;
    closed = true;
    if (!schema.matches("wb_test_[a-f0-9]{32}")) throw new IllegalStateException("Invalid test schema");
    try {
      var rows=jdbc().query("SELECT workspace_id::text,document_id::text,generation::text FROM document_files",(r,n)->new String[]{r.getString(1),r.getString(2),r.getString(3)});
      for (var row : rows) for (var kind : cn.edu.pdfworkbench.storage.S3ObjectStore.Kind.values())
        objects().delete(new cn.edu.pdfworkbench.storage.S3ObjectStore.Key(row[0],row[1],row[2],kind));
    } finally { if (objects!=null) objects.close(); }
    source.close();
    var rabbit = rabbit();
    try {
      var admin = new org.springframework.amqp.rabbit.core.RabbitAdmin(rabbit);
      for (String route : List.of("reading","index","cleanup","dead")) admin.deleteQueue(taskNamespace()+"."+route);
      admin.deleteExchange(taskNamespace());
    } finally { rabbit.destroy(); }
    var search = searchSettings();
    if (!search.physicalIndex().matches("pdf-workbench-test-[a-f0-9]{32}-v1"))
      throw new IllegalStateException("Invalid test index");
    try {
      var request = java.net.http.HttpRequest.newBuilder(java.net.URI.create(search.url() + "/" + search.physicalIndex()))
          .timeout(java.time.Duration.ofSeconds(10)).header("Authorization", "Basic " + Base64.getEncoder()
              .encodeToString((search.username() + ":" + search.password()).getBytes(java.nio.charset.StandardCharsets.UTF_8)))
          .DELETE().build();
      var result = java.net.http.HttpClient.newHttpClient().send(request, java.net.http.HttpResponse.BodyHandlers.discarding());
      if (result.statusCode() != 200 && result.statusCode() != 404) throw new IllegalStateException("Test index cleanup failed");
    } catch (Exception e) { throw new IllegalStateException("Test index cleanup failed", e); }
    if (!schema.matches("wb_test_[a-f0-9]{32}")) throw new IllegalStateException("Invalid test schema");
    try (var connection = DriverManager.getConnection(baseUrl(), "pdf_workbench", password());
        var statement = connection.createStatement()) {
      statement.execute("DROP SCHEMA " + schema + " CASCADE");
    } catch (Exception e) {
      throw new IllegalStateException("Test schema cleanup failed", e);
    }
  }
}
