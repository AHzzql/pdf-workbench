package cn.edu.pdfworkbench.storage;

import cn.edu.pdfworkbench.util.Identifiers;
import cn.edu.pdfworkbench.exception.ApiException;
import java.io.IOException;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.*;

/** 文件清单与跨资源发布；网络操作在数据库事务之外执行。 */
public final class DocumentStorage {
  /**
   * 承载 清单 的结构化数据，字段由构造参数定义。
   */
  public record Manifest(
      String workspace,
      String document,
      String generation,
      String bucket,
      String state,
      S3ObjectStore.ObjectRef pdf,
      S3ObjectStore.ObjectRef content,
      boolean verified) {}

  /**
   * 承载 清理 的结构化数据，字段由构造参数定义。
   */
  private record Cleanup(Manifest manifest, String token) {}

  private final JdbcTemplate jdbc;
  private final TransactionTemplate transactions;
  private final S3ObjectStore objects;
  private final String bucket;

  /**
   * 绑定文档清单仓储和对象存储，供后续上传与发布使用。
   *
   * @param jdbc 本次处理使用的数据库
   * @param objects 本次处理使用的对象
   */
  public DocumentStorage(JdbcTemplate jdbc, S3ObjectStore objects) {
    this.jdbc = jdbc;
    this.objects = objects;
    this.bucket = objects.bucket();
    transactions =
        new TransactionTemplate(
            new DataSourceTransactionManager(Objects.requireNonNull(jdbc.getDataSource())));
  }

  /**
   * 处理 文档存储 中的 行 操作。
   *
   * @param r 传入的 ResultSet 类型参数 r
   * @param n 传入的 int 类型参数 n
   * @return 本次操作得到的 Manifest
   * @throws SQLException 数据库访问或语句执行失败
   */
  private Manifest row(ResultSet r, int n) throws SQLException {
    String workspace = r.getString("workspace_id"),
        document = r.getString("document_id"),
        generation = r.getString("generation");
    return new Manifest(
        workspace,
        document,
        generation,
        r.getString("bucket"),
        r.getString("state"),
        new S3ObjectStore.ObjectRef(
            new S3ObjectStore.Key(workspace, document, generation, S3ObjectStore.Kind.PDF),
            r.getLong("pdf_bytes"),
            r.getString("pdf_sha256")),
        new S3ObjectStore.ObjectRef(
            new S3ObjectStore.Key(workspace, document, generation, S3ObjectStore.Kind.CONTENT),
            r.getLong("content_bytes"),
            r.getString("content_sha256")),
        r.getTimestamp("verified_at") != null);
  }

  /**
   * 给 PDF 与解析结果分配独立代次，核对摘要并在容量许可时登记上传租约。
   *
   * @param workspace 要访问的工作区；用于限制查询或写入范围
   * @param document 待处理的文档或文档标识
   * @param expectedPdfHash 本次处理使用的expectedPDF摘要
   * @param pdf 输入 PDF 文档或其字节内容
   * @param content 解析、检索或存储所用的文档内容
   * @return 本次操作得到的 Manifest
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public Manifest stage(
      String workspace, String document, String expectedPdfHash, Path pdf, Path content)
      throws IOException {
    Identifiers.requireUuid(workspace);
    Identifiers.requireUuid(document);
    outsideTransaction();
    // 每次上传用独立的代号。原件和解析结果成对发布，清理旧批次不会误删刚上传的新文件。
    String generation = UUID.randomUUID().toString();
    var source =
        objects.inspect(
            new S3ObjectStore.Key(workspace, document, generation, S3ObjectStore.Kind.PDF), pdf);
    var derived =
        objects.inspect(
            new S3ObjectStore.Key(workspace, document, generation, S3ObjectStore.Kind.CONTENT),
            content);
    if (!source.sha256().equals(expectedPdfHash))
      throw new ApiException(422, "SOURCE_HASH_MISMATCH", "原始文件与文档校验值不一致");
    return transactions.execute(status -> {
      jdbc.execute("SET LOCAL lock_timeout='3s'");
      jdbc.queryForObject("SELECT pg_advisory_xact_lock(736281941)", Object.class);
      readableDocumentIfPresent(workspace, document, true);
      if (jdbc.queryForObject(
                  "SELECT COUNT(*) FROM document_files WHERE state='STAGING'", Integer.class)
              >= 64
          || jdbc.queryForObject(
                  "SELECT COUNT(*) FROM document_files WHERE state='STAGING' AND workspace_id=?::uuid",
                  Integer.class,
                  workspace)
              >= 4) throw new ApiException(503, "UPLOAD_CAPACITY", "文件上传繁忙，请稍后重试");
      jdbc.update(
          "INSERT INTO document_files(workspace_id,document_id,generation,bucket,state,pdf_bytes,pdf_sha256,content_bytes,content_sha256,lease_until)"
              + " VALUES(?::uuid,?::uuid,?::uuid,?,'STAGING',?,?,?,?,clock_timestamp()+interval '10 minutes')",
          workspace,
          document,
          generation,
          bucket,
          source.bytes(),
          source.sha256(),
          derived.bytes(),
          derived.sha256());
      return get(workspace, document, generation, false);
    });
  }

  /** 上传失败或发布事务回滚时回收暂存清单，保留最初的异常。 */
  public void uploadAndPublish(
      Manifest value, Path pdf, Path content, Runnable checkAccess, Runnable save)
      throws IOException {
    try {
      // 上传结束先检查访问权，进入发布事务后再查一次，避免等待期间权限发生变化。
      upload(value, pdf, content);
      checkAccess.run();
      publish(
          value,
          () -> {
            checkAccess.run();
            save.run();
          });
    } catch (IOException | RuntimeException error) {
      try {
        abandon(value);
      } catch (RuntimeException cleanup) {
        error.addSuppressed(cleanup);
      }
      throw error;
    }
  }

  /**
   * 逐一上传、续租并回读核对两份文件，确认成功后登记验证时间。
   *
   * @param value 要检查、转换或保存的输入值
   * @param pdf 输入 PDF 文档或其字节内容
   * @param content 解析、检索或存储所用的文档内容
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public void upload(Manifest value, Path pdf, Path content) throws IOException {
    outsideTransaction();
    var current = get(value.workspace, value.document, value.generation, false);
    requireBucket(current);
    renew(current);
    // 分别上传与核对原件、解析结果，两份文件都通过校验且租约有效，才能标记已验证。
    putOrVerify(current.pdf, pdf);
    renew(current);
    putOrVerify(current.content, content);
    renew(current);
    objects.verify(current.pdf);
    renew(current);
    objects.verify(current.content);
    if (jdbc.update(
            "UPDATE document_files SET verified_at=clock_timestamp() WHERE workspace_id=?::uuid AND document_id=?::uuid AND generation=?::uuid"
                + " AND state='STAGING' AND lease_until>clock_timestamp()",
            current.workspace,
            current.document,
            current.generation)
        != 1) throw expired();
  }

  /**
   * put或Verify。
   *
   * <p>调用对象存储的 put 方法取得处理结果。
   *
   * @param ref 传入的 S3ObjectStore.ObjectRef 类型参数 ref
   * @param path 本次操作涉及的路径
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  private void putOrVerify(S3ObjectStore.ObjectRef ref, Path path) throws IOException {
    try {
      objects.put(ref, path);
    } catch (ApiException e) {
      if (!e.code().equals("OBJECT_EXISTS")) throw e;
      objects.verify(ref);
    }
  }

  /**
   * renew。
   *
   * <p>调用数据库的 update 方法取得处理结果。
   *
   * @param value 要检查、转换或保存的输入值
   */
  private void renew(Manifest value) {
    if (jdbc.update(
            "UPDATE document_files SET lease_until=clock_timestamp()+interval '10 minutes' WHERE workspace_id=?::uuid AND document_id=?::uuid AND generation=?::uuid"
                + " AND state='STAGING' AND lease_until>clock_timestamp()",
            value.workspace,
            value.document,
            value.generation)
        != 1) throw expired();
  }

  /** 发布回调只包含同数据源的业务写入；重复确认不会再次执行回调。 */
  public boolean publish(Manifest value, Runnable businessWrite) {
    return Boolean.TRUE.equals(
        transactions.execute(status -> {
          jdbc.execute("SET LOCAL lock_timeout='3s'");
          boolean present = readableDocumentIfPresent(value.workspace, value.document, true);
          var current = get(value.workspace, value.document, value.generation, true);
          requireBucket(current);
          if (current.state.equals("READY")) {
            if (!present) throw expired();
            checkDocumentHash(current);
            return false;
          }
          if (!current.state.equals("STAGING") || !current.verified || !validLease(current))
            throw expired();
          // 业务记录与 READY 状态在同一事务中提交；回调完成后再检查文档哈希。
          businessWrite.run();
          if (!readableDocumentIfPresent(current.workspace, current.document, false))
            throw new ApiException(409, "DOCUMENT_NOT_PUBLISHED", "业务文档尚未发布");
          checkDocumentHash(current);
          if (jdbc.update(
                  "UPDATE document_files SET state='READY',lease_until=NULL WHERE workspace_id=?::uuid AND document_id=?::uuid AND generation=?::uuid"
                      + " AND state='STAGING' AND lease_until>clock_timestamp()",
                  current.workspace,
                  current.document,
                  current.generation)
              != 1) throw expired();
          return true;
        }));
  }

  /**
   * valid租约。
   *
   * <p>调用数据库的 queryForObject 方法取得处理结果。
   *
   * @param value 要检查、转换或保存的输入值
   * @return 布尔判断结果；true 表示当前条件成立
   */
  private boolean validLease(Manifest value) {
    return Boolean.TRUE.equals(
        jdbc.queryForObject(
            "SELECT lease_until>clock_timestamp() FROM document_files WHERE workspace_id=?::uuid AND document_id=?::uuid AND generation=?::uuid",
            Boolean.class,
            value.workspace,
            value.document,
            value.generation));
  }

  /**
   * 通过数据库的 query 方法处理发布状态请求。
   *
   * @param workspace 要访问的工作区；用于限制查询或写入范围
   * @param document 待处理的文档或文档标识
   * @return 本次操作得到的 Manifest
   */
  public Manifest ready(String workspace, String document) {
    Identifiers.requireUuid(workspace);
    Identifiers.requireUuid(document);
    if (!readableDocumentIfPresent(workspace, document, false))
      throw new ApiException(404, "NOT_FOUND", "记录不存在或已删除");
    var rows =
        jdbc.query(
            "SELECT * FROM document_files WHERE workspace_id=?::uuid AND document_id=?::uuid AND state='READY'",
            this::row,
            workspace,
            document);
    if (rows.isEmpty()) throw new ApiException(503, "FILES_NOT_PUBLISHED", "文档文件尚未完成存储发布");
    var value = rows.getFirst();
    requireBucket(value);
    checkDocumentHash(value);
    return value;
  }

  /**
   * 将已发布的 PDF 下载到指定路径，返回前确认文档可读且发布代次未变化。
   *
   * @param workspace 要访问的工作区；用于限制查询或写入范围
   * @param document 待处理的文档或文档标识
   * @param destination 传入的 Path 类型参数 destination
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public void pdf(String workspace, String document, Path destination) throws IOException {
    outsideTransaction();
    var value = ready(workspace, document);
    objects.get(value.pdf, destination);
    try {
      ensureCurrent(value);
    } catch (RuntimeException e) {
      Files.deleteIfExists(destination);
      throw e;
    }
  }

  /**
   * 通过对象存储的 getContent 方法处理内容请求。
   *
   * @param workspace 要访问的工作区；用于限制查询或写入范围
   * @param document 待处理的文档或文档标识
   * @return 本次操作得到的 byte[]
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public byte[] content(String workspace, String document) throws IOException {
    outsideTransaction();
    var value = ready(workspace, document);
    var content = objects.getContent(value.content);
    ensureCurrent(value);
    return content;
  }

  /**
   * 通过数据库的 update 方法处理abandon请求。
   *
   * @param value 要检查、转换或保存的输入值
   */
  public void abandon(Manifest value) {
    jdbc.update(
        "UPDATE document_files SET state='GARBAGE',lease_until=NULL,cleanup_at=clock_timestamp() WHERE workspace_id=?::uuid AND document_id=?::uuid AND generation=?::uuid AND state='STAGING'",
        value.workspace,
        value.document,
        value.generation);
  }

  // 先标记对象不可再发布，后续再删除文件，避免事务回滚时已经删掉原件。
  /**
   * 确认文档仍待删除或记录不存在后标记批次待回收，事务内不物理删除对象。
   *
   * @param workspace 要访问的工作区；用于限制查询或写入范围
   * @param document 待处理的文档或文档标识
   */
  public void retire(String workspace, String document) {
    Identifiers.requireUuid(workspace);
    Identifiers.requireUuid(document);
    transactions.executeWithoutResult(status -> {
      var states =
          jdbc.query(
              "SELECT payload->>'status' FROM ai_documents WHERE workspace_id=?::uuid AND id=?::uuid FOR UPDATE",
              (r, n) -> r.getString(1),
              workspace,
              document);
      if (!states.isEmpty() && !states.getFirst().equals("DELETING"))
        throw new ApiException(409, "DOCUMENT_NOT_DELETING", "文档尚未进入清理状态");
      jdbc.update(
          "UPDATE document_files SET state='GARBAGE',lease_until=NULL,cleanup_at=clock_timestamp() WHERE workspace_id=?::uuid AND document_id=?::uuid AND state IN ('STAGING','READY')",
          workspace,
          document);
    });
  }

  /**
   * clean文档。
   *
   * <p>调用数据库的 query 方法取得处理结果。
   *
   * @param workspace 要访问的工作区；用于限制查询或写入范围
   * @param document 待处理的文档或文档标识
   */
  public void cleanDocument(String workspace, String document) {
    outsideTransaction();
    Identifiers.requireUuid(workspace);
    Identifiers.requireUuid(document);
    var rows =
        jdbc.query(
            "SELECT * FROM document_files WHERE workspace_id=?::uuid AND document_id=?::uuid",
            this::row,
            workspace,
            document);
    if (rows.stream().anyMatch(value -> !value.state.equals("GARBAGE")))
      throw new ApiException(409, "FILES_NOT_RETIRED", "文档文件尚未进入清理状态");
    for (var value : rows) {
      requireBucket(value);
      removeObjects(value);
      jdbc.update(
          "UPDATE document_files SET cleanup_at=clock_timestamp()+interval '1 day' WHERE workspace_id=?::uuid AND document_id=?::uuid AND generation=?::uuid AND state='GARBAGE'",
          workspace,
          document,
          value.generation);
    }
  }

  /** GARBAGE 不再发布；保留清理标识并周期复查，以覆盖旧上传者的迟到写入。 */
  public int reap(int limit) {
    outsideTransaction();
    if (limit < 1 || limit > 32) throw new IllegalArgumentException("Invalid cleanup batch size");
    jdbc.update(
        "UPDATE document_files SET state='GARBAGE',lease_until=NULL,cleanup_at=clock_timestamp() WHERE (workspace_id,document_id,generation) IN"
            + " (SELECT workspace_id,document_id,generation FROM document_files WHERE bucket=? AND state='STAGING' AND lease_until<=clock_timestamp()"
            + " ORDER BY lease_until LIMIT 100 FOR UPDATE SKIP LOCKED)",
        bucket);
    int completed = 0;
    for (int i = 0; i < limit; i++) {
      var claim = claimCleanup();
      if (claim == null) break;
      var value = claim.manifest;
      boolean removed = false;
      try {
        removeObjects(value);
        completed++;
        removed = true;
      } finally {
        // 失败保留短租约，阻止立即重复请求；成功的每日复查保留精确对象标识。
        if (removed)
          jdbc.update(
              "UPDATE document_files SET cleanup_token=NULL,cleanup_lease_until=NULL,cleanup_at=clock_timestamp()+interval '1 day'"
                  + " WHERE workspace_id=?::uuid AND document_id=?::uuid AND generation=?::uuid AND cleanup_token=?::uuid",
              value.workspace,
              value.document,
              value.generation,
              claim.token);
      }
    }
    return completed;
  }

  /**
   * 认领清理。
   *
   * <p>调用数据库的 query 方法取得处理结果。
   *
   * @return 处理得到的 Cleanup；没有可用结果时返回 null
   */
  private Cleanup claimCleanup() {
    return transactions.execute(status -> {
      var rows =
          jdbc.query(
              "SELECT * FROM document_files WHERE bucket=? AND state='GARBAGE' AND cleanup_at<=clock_timestamp()"
                  + " AND (cleanup_lease_until IS NULL OR cleanup_lease_until<=clock_timestamp()) ORDER BY cleanup_at,generation LIMIT 1 FOR UPDATE SKIP LOCKED",
              this::row,
              bucket);
      if (rows.isEmpty()) return null;
      var value = rows.getFirst();
      String token = UUID.randomUUID().toString();
      jdbc.update(
          "UPDATE document_files SET cleanup_token=?::uuid,cleanup_lease_until=clock_timestamp()+interval '5 minutes' WHERE workspace_id=?::uuid AND document_id=?::uuid AND generation=?::uuid",
          token,
          value.workspace,
          value.document,
          value.generation);
      return new Cleanup(value, token);
    });
  }

  /**
   * 移除对象。
   *
   * <p>调用对象存储的 delete 方法取得处理结果。
   *
   * @param value 要检查、转换或保存的输入值
   */
  private void removeObjects(Manifest value) {
    requireBucket(value);
    objects.delete(value.pdf.key());
    objects.delete(value.content.key());
  }

  /**
   * get。
   *
   * @param workspace 要访问的工作区；用于限制查询或写入范围
   * @param document 待处理的文档或文档标识
   * @param generation 索引或存储对象的代次标识
   * @param lock 是否启用「lock」所对应的行为
   * @return 本次操作得到的 Manifest
   */
  private Manifest get(String workspace, String document, String generation, boolean lock) {
    Identifiers.requireUuid(workspace);
    Identifiers.requireUuid(document);
    Identifiers.requireUuid(generation);
    var rows =
        jdbc.query(
            "SELECT * FROM document_files WHERE workspace_id=?::uuid AND document_id=?::uuid AND generation=?::uuid"
                + (lock ? " FOR UPDATE" : ""),
            this::row,
            workspace,
            document,
            generation);
    if (rows.isEmpty()) throw expired();
    return rows.getFirst();
  }

  /**
   * readable文档IfPresent。
   *
   * <p>调用数据库的 query 方法取得处理结果。
   *
   * @param workspace 要访问的工作区；用于限制查询或写入范围
   * @param document 待处理的文档或文档标识
   * @param lock 是否启用「lock」所对应的行为
   * @return 布尔判断结果；true 表示当前条件成立
   */
  private boolean readableDocumentIfPresent(String workspace, String document, boolean lock) {
    var states =
        jdbc.query(
            "SELECT payload->>'status' FROM ai_documents WHERE workspace_id=?::uuid AND id=?::uuid"
                + (lock ? " FOR UPDATE" : ""),
            (r, n) -> r.getString(1),
            workspace,
            document);
    if (!states.isEmpty() && states.getFirst().equals("DELETING"))
      throw new ApiException(409, "DOCUMENT_DELETING", "文档正在清理");
    return !states.isEmpty();
  }

  /**
   * 检查文档摘要。
   *
   * <p>调用数据库的 queryForObject 方法取得处理结果。
   *
   * @param value 要检查、转换或保存的输入值
   */
  private void checkDocumentHash(Manifest value) {
    if (!Boolean.TRUE.equals(
        jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM ai_documents WHERE workspace_id=?::uuid AND id=?::uuid AND payload->>'hash'=?)",
            Boolean.class,
            value.workspace,
            value.document,
            value.pdf.sha256())))
      throw new ApiException(503, "DOCUMENT_FILE_MISMATCH", "业务文档与文件清单不一致");
  }

  // 下载没有持有数据库锁。返回前核对文档仍可读、且当前发布的还是下载时那一批。
  /**
   * 确认当前状态。
   *
   * @param value 要检查、转换或保存的输入值
   */
  private void ensureCurrent(Manifest value) {
    if (!ready(value.workspace, value.document).generation.equals(value.generation))
      throw new ApiException(409, "DOCUMENT_CHANGED", "文档文件已变更，请重新读取");
  }

  /**
   * require存储桶。
   *
   * @param value 要检查、转换或保存的输入值
   */
  private void requireBucket(Manifest value) {
    if (!bucket.equals(value.bucket))
      throw new ApiException(503, "STORAGE_BUCKET_MISMATCH", "文件存储配置与清单不一致");
  }

  /**
   * outside事务。
   */
  private static void outsideTransaction() {
    if (TransactionSynchronizationManager.isActualTransactionActive())
      throw new IllegalStateException("Object transfer cannot run inside a database transaction");
  }

  /**
   * 计算或读取过期，供本类的调用方使用。
   *
   * @return 本次操作得到的 ApiException
   */
  private static ApiException expired() {
    return new ApiException(409, "UPLOAD_LEASE_LOST", "文件上传已失效，请重新导入");
  }
}
