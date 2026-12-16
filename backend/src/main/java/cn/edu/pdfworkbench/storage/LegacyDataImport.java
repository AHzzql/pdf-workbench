package cn.edu.pdfworkbench.storage;

import cn.edu.pdfworkbench.util.Identifiers;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 封装 LegacyDataImport 的状态与操作，供所属模块复用。
 */
public final class LegacyDataImport {
  /**
   * 承载 Counts 的结构化数据，字段由构造参数定义。
   */
  public record Counts(int accounts, int documents, int conversations, int messages) {}

  private final JdbcTemplate target;
  private final ObjectMapper json;

  /**
   * 构造 LegacyDataImport，保存该组件运行时使用的依赖或初始参数。
   *
   * @param target 输出目标
   * @param json 用于对象与 JSON 相互转换的映射器
   */
  public LegacyDataImport(JdbcTemplate target, ObjectMapper json) {
    this.target = target;
    this.json = json;
  }

  /**
   * 在目标库导入历史记录，未分配归属的历史按源路径派生隔离空间；文件复制不随事务回滚。
   *
   * @param accountSource 本次处理使用的账户源数据
   * @param aiSource 本次处理使用的智能阅读源数据
   * @param fileTarget 本次处理使用的文件目标
   * @return 本次操作得到的 Counts
   */
  public Counts importData(Path accountSource, Path aiSource, Path fileTarget) {
    var transaction =
        new TransactionTemplate(
            new DataSourceTransactionManager(Objects.requireNonNull(target.getDataSource())));
    return transaction.execute(status -> {
      int[] counts = new int[4];
      boolean present = false;
      if (Files.isRegularFile(accountSource.resolve("account.mv.db"))) {
        present = true;
        source(accountSource.resolve("account"))
            .query(
                "SELECT * FROM accounts",
                (org.springframework.jdbc.core.RowCallbackHandler)
                    row -> {
                      String id = row.getString("id");
                      Identifiers.requireUuid(id);
                      String email = row.getString("email");
                      int added =
                          target.update(
                              "INSERT INTO accounts(id,email,display_name,password_hash,credential_version)"
                                  + " VALUES(?::uuid,?,?,?,?) ON CONFLICT DO NOTHING",
                              id,
                              email,
                              row.getString("display_name"),
                              row.getString("password_hash"),
                              row.getLong("credential_version"));
                      if (added == 0
                          && target.queryForObject(
                                  "SELECT COUNT(*) FROM accounts WHERE id=?::uuid AND email=?",
                                  Integer.class,
                                  id,
                                  email)
                              != 1) throw new IllegalStateException("LEGACY_ACCOUNT_CONFLICT");
                      counts[0] += added;
                    });
      }
      if (Files.isRegularFile(aiSource.resolve("history.mv.db"))) {
        present = true;
        // 用源路径为无明确归属的历史记录派生固定隔离空间，重跑时不会给同一批记录换归属。
        String quarantine =
            UUID.nameUUIDFromBytes(
                    ("legacy-quarantine:" + aiSource.toAbsolutePath().normalize())
                        .getBytes(StandardCharsets.UTF_8))
                .toString();
        workspace(aiSource, fileTarget, quarantine, counts);
      }
      Path users = aiSource.resolve("users");
      if (Files.isDirectory(users)) {
        try (var directories = Files.list(users)) {
          for (var directory : directories.filter(Files::isDirectory).toList()) {
            String owner = directory.getFileName().toString();
            Identifiers.requireUuid(owner);
            if (Files.isRegularFile(directory.resolve("history.mv.db"))) {
              present = true;
              workspace(directory, fileTarget, owner, counts);
            }
          }
        } catch (java.io.IOException e) {
          throw new IllegalStateException("LEGACY_STORAGE_UNAVAILABLE");
        }
      }
      if (!present) throw new IllegalStateException("LEGACY_DATABASE_MISSING");
      return new Counts(counts[0], counts[1], counts[2], counts[3]);
    });
  }

  /**
   * 计算或读取源数据，供本类的调用方使用。
   *
   * @param file 本次操作使用的文件
   * @return 本次操作得到的 JdbcTemplate
   */
  private JdbcTemplate source(Path file) {
    return new JdbcTemplate(
        new DriverManagerDataSource(
            "jdbc:h2:file:"
                + file.toAbsolutePath().normalize().toString().replace('\\', '/')
                + ";IFEXISTS=TRUE;ACCESS_MODE_DATA=r;DB_CLOSE_ON_EXIT=FALSE",
            "sa",
            ""));
  }

  /**
   * 处理 LegacyDataImport 中的 工作区 操作。
   *
   * @param directory 用于读写本次文件的目录
   * @param fileTarget 本次处理使用的文件目标
   * @param owner 资源的归属方
   * @param counts 传入的 int[] 类型参数 counts
   */
  private void workspace(Path directory, Path fileTarget, String owner, int[] counts) {
    var source = source(directory.resolve("history"));
    source.query(
        "SELECT id,payload FROM ai_documents",
        (org.springframework.jdbc.core.RowCallbackHandler)
            row -> {
              var node = payload(row.getString("id"), row.getString("payload"));
              copy(directory, fileTarget, owner, node.path("id").asText());
              counts[1] +=
                  target.update(
                      "INSERT INTO ai_documents(workspace_id,id,payload) VALUES(?::uuid,?::uuid,?::jsonb)"
                          + " ON CONFLICT DO NOTHING",
                      owner,
                      node.path("id").asText(),
                      node.toString());
            });
    source.query(
        "SELECT id,doc_id,updated,payload FROM ai_conversations",
        (org.springframework.jdbc.core.RowCallbackHandler)
            row -> {
              var node = payload(row.getString("id"), row.getString("payload"));
              Identifiers.requireUuid(row.getString("doc_id"));
              if (!row.getString("doc_id").equals(node.path("documentId").asText()))
                throw new IllegalStateException("LEGACY_RECORD_INVALID");
              counts[2] +=
                  target.update(
                      "INSERT INTO ai_conversations(workspace_id,id,doc_id,updated,payload)"
                          + " VALUES(?::uuid,?::uuid,?::uuid,?,?::jsonb) ON CONFLICT DO NOTHING",
                      owner,
                      row.getString("id"),
                      row.getString("doc_id"),
                      row.getLong("updated"),
                      node.toString());
            });
    source.query(
        "SELECT id,conversation_id,created,payload FROM ai_messages",
        (org.springframework.jdbc.core.RowCallbackHandler)
            row -> {
              var node = payload(row.getString("id"), row.getString("payload"));
              Identifiers.requireUuid(row.getString("conversation_id"));
              if (!row.getString("conversation_id").equals(node.path("conversationId").asText()))
                throw new IllegalStateException("LEGACY_RECORD_INVALID");
              // 旧进程里的生成任务不会随数据恢复，导入时标记停止并更新版本，避免客户端继续空等。
              if (node.path("status").asText().equals("RUNNING")) {
                node.put("status", "STOPPED");
                node.put("error", "历史生成任务已中断");
                node.put("sequence", node.path("sequence").asLong() + 1);
              }
              counts[3] +=
                  target.update(
                      "INSERT INTO ai_messages(workspace_id,id,conversation_id,created,payload)"
                          + " VALUES(?::uuid,?::uuid,?::uuid,?,?::jsonb) ON CONFLICT DO NOTHING",
                      owner,
                      row.getString("id"),
                      row.getString("conversation_id"),
                      row.getLong("created"),
                      node.toString());
            });
  }

  /**
   * 通过JSON 映射器的 readTree 方法处理payload请求。
   *
   * @param id 当前资源的唯一标识
   * @param value 要检查、转换或保存的输入值
   * @return 本次操作得到的 ObjectNode
   */
  private ObjectNode payload(String id, String value) {
    Identifiers.requireUuid(id);
    try {
      var node = json.readTree(value);
      if (!(node instanceof ObjectNode object) || !id.equals(node.path("id").asText()))
        throw new IllegalStateException("LEGACY_RECORD_INVALID");
      return object;
    } catch (java.io.IOException e) {
      throw new IllegalStateException("LEGACY_RECORD_INVALID");
    }
  }

  /**
   * 只补缺失的文件；若 PDF 已存在则核对内容，已有 JSON 不覆盖。
   *
   * @param source 本次处理的源数据或路径
   * @param target 输出目标
   * @param owner 资源的归属方
   * @param id 当前资源的唯一标识
   */
  private void copy(Path source, Path target, String owner, String id) {
    var directory = target.toAbsolutePath().normalize().resolve("users").resolve(owner);
    try {
      Files.createDirectories(directory);
      for (String suffix : List.of(".pdf", ".json")) {
        var input = source.resolve(id + suffix);
        var output = directory.resolve(id + suffix);
        if (!Files.isRegularFile(input)) throw new IllegalStateException("LEGACY_FILE_MISSING");
        if (!Files.exists(output)) Files.copy(input, output);
        else if (suffix.equals(".pdf") && Files.mismatch(input, output) != -1)
          throw new IllegalStateException("LEGACY_FILE_CONFLICT");
      }
    } catch (java.io.IOException e) {
      throw new IllegalStateException("LEGACY_FILE_COPY_FAILED");
    }
  }

  /**
   * 应用入口，使用命令行参数选择当前进程的启动方式。
   *
   * @param args Java 进程收到的命令行参数
   */
  public static void main(String[] args) {
    if (args.length != 3) {
      System.err.println("Usage: LegacyDataImport <account-source> <reading-source> <file-target>");
      System.exit(2);
    }
    try {
      var data = StorageConfiguration.migrationDataSource();
      Flyway.configure().dataSource(data).cleanDisabled(true).load().migrate();
      var result =
          new LegacyDataImport(new JdbcTemplate(data), new ObjectMapper())
              .importData(Path.of(args[0]), Path.of(args[1]), Path.of(args[2]));
      System.out.printf(
          "Imported accounts=%d documents=%d conversations=%d messages=%d%n",
          result.accounts(), result.documents(), result.conversations(), result.messages());
    } catch (Exception e) {
      System.err.println("LEGACY_IMPORT_FAILED");
      System.exit(1);
    }
  }
}
