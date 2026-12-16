package cn.edu.pdfworkbench.storage;

import cn.edu.pdfworkbench.ai.AiTypes.*;
import cn.edu.pdfworkbench.exception.ApiException;
import cn.edu.pdfworkbench.util.Identifiers;
import cn.edu.pdfworkbench.util.PdfFiles;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;

/** 将旧持久目录发布到私有对象存储，保留源文件与业务标识。 */
public final class MigrateDocumentFiles {
  /**
   * 承载 Counts 的结构化数据，字段由构造参数定义。
   */
  public record Counts(int migrated, int skipped) {}

  /**
   * 承载 行 的结构化数据，字段由构造参数定义。
   */
  private record Row(String workspace, String document, String payload) {}

  private final JdbcTemplate jdbc;
  private final ObjectMapper json;
  private final DocumentStorage files;

  /**
   * 构造 MigrateDocumentFiles，保存该组件运行时使用的依赖或初始参数。
   *
   * @param jdbc 本次处理使用的数据库
   * @param json 用于对象与 JSON 相互转换的映射器
   * @param files 本次处理使用的文件
   */
  public MigrateDocumentFiles(JdbcTemplate jdbc, ObjectMapper json, DocumentStorage files) {
    this.jdbc = jdbc;
    this.json = json;
    this.files = files;
  }

  /**
   * 按工作区和文档 ID 游标分批读，跳过删除中或已经发布的文档。
   *
   * @param root 传入的 Path 类型参数 root
   * @return 本次操作得到的 Counts
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public Counts migrate(Path root) throws IOException {
    Path base = root.toRealPath();
    String workspace = null, document = null;
    int migrated = 0, skipped = 0;
    while (true) {
      // 按工作区和文档 ID 组成的游标分批读取，不把所有文档一次装入内存。
      var batch =
          jdbc.query(
              "SELECT workspace_id::text,id::text,payload::text FROM ai_documents WHERE payload->>'status' IS DISTINCT FROM 'DELETING'"
                  + " AND (?::uuid IS NULL OR (workspace_id,id)>(?::uuid,?::uuid)) ORDER BY workspace_id,id LIMIT 64",
              (r, n) -> new Row(r.getString(1), r.getString(2), r.getString(3)),
              workspace,
              workspace,
              document);
      if (batch.isEmpty()) return new Counts(migrated, skipped);
      for (var row : batch) {
        workspace = row.workspace;
        document = row.document;
        Identifiers.requireUuid(workspace);
        Identifiers.requireUuid(document);
        var value = json.readValue(row.payload, Document.class);
        if (!document.equals(value.id())
            || value.hash() == null
            || !value.hash().matches("[a-f0-9]{64}")
            || value.pages() < 1
            || value.pages() > 200
            || value.status() == null) throw new IOException("Invalid legacy document record");
        try {
          files.ready(workspace, document);
          skipped++;
          continue;
        } catch (ApiException e) {
          if (!e.code().equals("FILES_NOT_PUBLISHED")) throw e;
        }
        Path pdf = source(base, workspace, document, ".pdf");
        Path content = source(base, workspace, document, ".json");
        if (Files.size(pdf) < 5 || Files.size(pdf) > 50L * 1024 * 1024)
          throw new IOException("Invalid legacy PDF size");
        if (!PdfFiles.hasHeader(pdf)) throw new IOException("Invalid legacy PDF header");
        var extracted = readContent(content, value.pages());
        Path snapshot = Files.createTempFile("pdf-content-migration-", ".json");
        try {
          json.writeValue(snapshot.toFile(), extracted);
          var manifest = files.stage(workspace, document, value.hash(), pdf, snapshot);
          // 离线迁移只发布已存在的业务记录，不创建新文档。
          files.uploadAndPublish(manifest, pdf, snapshot, () -> {}, () -> {});
          migrated++;
        } finally {
          Files.deleteIfExists(snapshot);
        }
      }
    }
  }

  /**
   * 处理 Migrate文档文件 中的 源数据 操作。
   *
   * @param base 传入的 Path 类型参数 base
   * @param workspace 要访问的工作区；用于限制查询或写入范围
   * @param document 待处理的文档或文档标识
   * @param suffix 传入的 String 类型参数 suffix
   * @return 本次操作得到的 Path
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  private Path source(Path base, String workspace, String document, String suffix)
      throws IOException {
    Path path = base.resolve("users").resolve(workspace).resolve(document + suffix).toRealPath();
    if (!path.startsWith(base) || !Files.isRegularFile(path))
      throw new IOException("Invalid legacy file path");
    return path;
  }

  /**
   * 读取内容。
   *
   * <p>调用JSON 映射器的 readValue 方法取得处理结果。
   *
   * @param path 本次操作涉及的路径
   * @param pages 待处理页面的选择范围
   * @return 本次操作得到的 Content
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  private Content readContent(Path path, int pages) throws IOException {
    byte[] bytes;
    try (var input = Files.newInputStream(path)) {
      bytes = input.readNBytes(32 * 1024 * 1024 + 1);
    }
    if (bytes.length == 0 || bytes.length > 32 * 1024 * 1024)
      throw new IOException("Invalid legacy content size");
    var value = json.readValue(bytes, Content.class);
    if (value == null
        || value.chunks() == null
        || value.chapters() == null
        || value.chunks().isEmpty()
        || value.chunks().size() > 4000
        || value.chapters().size() > 4000)
      throw new IOException("Invalid legacy content structure");
    long characters = 0;
    var ids = new HashSet<String>();
    for (var chunk : value.chunks()) {
      if (chunk == null
          || chunk.id() == null
          || chunk.text() == null
          || chunk.page() < 1
          || chunk.page() > pages
          || chunk.start() < 0
          || chunk.end() < chunk.start()
          || chunk.end() - chunk.start() != chunk.text().length()
          || chunk.text().length() > 1200
          || !chunk.id().equals("p" + chunk.page() + "-" + chunk.start())
          || !ids.add(chunk.id())
          || chunk.bounds() == null) throw new IOException("Invalid legacy content chunk");
      for (var bound : chunk.bounds())
        if (bound == null
            || !Double.isFinite(bound.x())
            || !Double.isFinite(bound.y())
            || !Double.isFinite(bound.width())
            || !Double.isFinite(bound.height())
            || bound.width() < 0
            || bound.height() < 0) throw new IOException("Invalid legacy content bounds");
      characters += chunk.text().length();
    }
    ids.clear();
    for (var chapter : value.chapters())
      if (chapter == null
          || chapter.id() == null
          || chapter.id().isBlank()
          || !ids.add(chapter.id())
          || chapter.title() == null
          || chapter.source() == null
          || chapter.page() < 1
          || chapter.page() > pages
          || chapter.endPage() < chapter.page()
          || chapter.endPage() > pages
          || chapter.offset() < 0
          || chapter.endOffset() < 0
          || (chapter.endPage() == chapter.page() && chapter.endOffset() < chapter.offset()))
        throw new IOException("Invalid legacy chapter");
    if (characters > 4_800_000) throw new IOException("Invalid legacy content length");
    return value;
  }

  /**
   * 应用入口，使用命令行参数选择当前进程的启动方式。
   *
   * @param args Java 进程收到的命令行参数
   */
  public static void main(String[] args) {
    if (args.length != 1) {
      System.err.println("Usage: MigrateDocumentFiles <source-directory>");
      System.exit(2);
    }
    try {
      var data = StorageConfiguration.migrationDataSource();
      String schema;
      try (var connection = data.getConnection()) {
        schema = connection.getSchema();
      }
      if (schema == null || !schema.matches("[a-z][a-z0-9_]{0,62}"))
        throw new IllegalStateException("Existing database schema required");
      Flyway.configure()
          .dataSource(data)
          .schemas(schema)
          .defaultSchema(schema)
          .cleanDisabled(true)
          .load()
          .migrate();
      var jdbc = new JdbcTemplate(data);
      try (var objects = new S3ObjectStore(S3Settings.environment(System.getenv()))) {
        var result =
            new MigrateDocumentFiles(jdbc, new ObjectMapper(), new DocumentStorage(jdbc, objects))
                .migrate(Path.of(args[0]));
        System.out.printf("Migrated=%d skipped=%d%n", result.migrated, result.skipped);
      }
    } catch (Exception e) {
      System.err.println("DOCUMENT_FILE_MIGRATION_FAILED");
      System.exit(1);
    }
  }
}
