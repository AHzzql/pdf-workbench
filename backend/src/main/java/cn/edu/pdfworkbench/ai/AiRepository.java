package cn.edu.pdfworkbench.ai;

import static cn.edu.pdfworkbench.ai.AiTypes.*;

import cn.edu.pdfworkbench.exception.ApiException;
import cn.edu.pdfworkbench.storage.DocumentStorage;
import cn.edu.pdfworkbench.util.Identifiers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.*;
import java.util.List;
import java.util.function.BooleanSupplier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * 按工作区隔离文档、会话和消息，协调文档行锁与检索索引租约。
 */
@Repository
public class AiRepository {
  private final AiSettings settings;
  private final ObjectMapper json;
  private final JdbcTemplate database;
  private final DocumentStorage files;
  private final org.springframework.transaction.support.TransactionTemplate transactions;

  // 空间与访问校验必须成对切换，嵌套任务退出时一起恢复。
  /**
   * 承载 工作区 的结构化数据，字段由构造参数定义。
   */
  private record Workspace(String owner, BooleanSupplier access) {}

  private final ThreadLocal<Workspace> workspace = new ThreadLocal<>();

  /**
   * 处理 智能阅读Repository 中的 归属方 操作。
   *
   * @return 本次操作得到的 String
   */
  public String owner() {
    var current = workspace.get();
    if (current == null) throw new ApiException(503, "CHAT_SPACE_REQUIRED", "聊天空间未初始化");
    return current.owner();
  }

  /**
   * 处理 智能阅读Repository 中的 访问权 操作。
   *
   * @return 本次操作得到的 BooleanSupplier
   */
  public BooleanSupplier access() {
    var current = workspace.get();
    return current == null ? () -> true : current.access();
  }

  /**
   * 计算或读取root，供本类的调用方使用。
   *
   * @return 本次操作得到的 Path
   */
  public Path root() {
    return settings.root().resolve("users").resolve(owner());
  }

  /**
   * 把工作区和访问判定绑定到当前线程，关闭时恢复上层上下文。
   *
   * @param value 要检查、转换或保存的输入值
   * @param guard 由本方法按约定调用的guard回调
   * @return 本次操作得到的 Scope
   */
  public Scope scope(String value, BooleanSupplier guard) {
    Identifiers.requireUuid(value);
    return new Scope(new Workspace(value, guard));
  }

  /**
   * 封装 访问范围 的状态与操作，供所属模块复用。
   */
  public final class Scope implements AutoCloseable {
    private final Workspace previous = workspace.get();

    /**
     * 构造 Scope，保存该组件运行时使用的依赖或初始参数。
     *
     * @param current 目前已知的内容、对象或状态
     */
    private Scope(Workspace current) {
      workspace.set(current);
    }

    /**
     * 关闭当前对象持有的资源，结束后不再继续使用该实例。
     */
    @Override
    public void close() {
      if (previous == null) workspace.remove();
      else workspace.set(previous);
    }
  }

  /**
   * 构造 AiRepository，保存该组件运行时使用的依赖或初始参数。
   *
   * @param settings 当前组件的配置对象
   * @param json 用于对象与 JSON 相互转换的映射器
   * @param database 传入的 JdbcTemplate 类型参数 database
   * @param files 本次处理使用的文件
   */
  public AiRepository(
      AiSettings settings, ObjectMapper json, JdbcTemplate database, DocumentStorage files) {
    this.settings = settings;
    this.json = json;
    this.database = database;
    this.files = files;
    this.transactions =
        new org.springframework.transaction.support.TransactionTemplate(
            new org.springframework.jdbc.datasource.DataSourceTransactionManager(
                java.util.Objects.requireNonNull(database.getDataSource())));
  }

  /**
   * legacy文档路径。
   *
   * @param id 当前资源的唯一标识
   * @return 本次操作得到的 Path
   */
  public Path legacyDocumentPath(String id) {
    Identifiers.requireUuid(id);
    return root().resolve(id + ".pdf");
  }

  /**
   * legacy内容路径。
   *
   * @param id 当前资源的唯一标识
   * @return 本次操作得到的 Path
   */
  public Path legacyContentPath(String id) {
    Identifiers.requireUuid(id);
    return root().resolve(id + ".json");
  }

  /**
   * legacy索引路径。
   *
   * @param id 当前资源的唯一标识
   * @return 本次操作得到的 Path
   */
  public Path legacyIndexPath(String id) {
    Identifiers.requireUuid(id);
    return root().resolve("indexes").resolve(id);
  }

  /**
   * write 智能阅读Repository 对应的数据。
   *
   * <p>调用JSON 映射器的 writeValueAsString 方法取得处理结果。
   *
   * @param value 要检查、转换或保存的输入值
   * @return 本次操作得到的 String
   */
  private String write(Object value) {
    try {
      return json.writeValueAsString(value);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("无法保存 AI 数据", e);
    }
  }

  /**
   * read 智能阅读Repository 对应的数据。
   *
   * <p>调用JSON 映射器的 readValue 方法取得处理结果。
   *
   * @param <T> 此声明中使用的泛型类型参数
   * @param value 要检查、转换或保存的输入值
   * @param type 传入的 Class&lt;T&gt; 类型参数 type
   * @return 本次操作得到的 T
   */
  private <T> T read(String value, Class<T> type) {
    try {
      return json.readValue(value, type);
    } catch (JsonProcessingException e) {
      throw new ApiException(500, "AI_STORAGE_ERROR", "本机数据无法读取");
    }
  }

  /**
   * save。
   *
   * @param value 要检查、转换或保存的输入值
   */
  public void save(Document value) {
    database.update(
        "INSERT INTO ai_documents(workspace_id,id,payload) VALUES(?::uuid,?::uuid,?::jsonb)"
            + " ON CONFLICT(workspace_id,id) DO UPDATE SET payload=excluded.payload",
        owner(),
        value.id(),
        write(value));
  }

  /**
   * save。
   *
   * @param value 要检查、转换或保存的输入值
   */
  public void save(Conversation value) {
    database.update(
        "INSERT INTO ai_conversations(workspace_id,id,doc_id,updated,payload)"
            + " VALUES(?::uuid,?::uuid,?::uuid,?,?::jsonb) ON CONFLICT(workspace_id,id)"
            + " DO UPDATE SET doc_id=excluded.doc_id,updated=excluded.updated,payload=excluded.payload",
        owner(),
        value.id(),
        value.documentId(),
        value.updatedAt(),
        write(value));
  }

  /**
   * save。
   *
   * @param value 要检查、转换或保存的输入值
   */
  public void save(Message value) {
    database.update(
        "INSERT INTO ai_messages(workspace_id,id,conversation_id,created,payload)"
            + " VALUES(?::uuid,?::uuid,?::uuid,?,?::jsonb) ON CONFLICT(workspace_id,id)"
            + " DO UPDATE SET conversation_id=excluded.conversation_id,created=excluded.created,payload=excluded.payload",
        owner(),
        value.id(),
        value.conversationId(),
        value.createdAt(),
        write(value));
  }

  /**
   * 计算或读取文档，供本类的调用方使用。
   *
   * @param id 当前资源的唯一标识
   * @return 本次操作得到的 Document
   */
  public Document document(String id) {
    return byId(
        id,
        Document.class,
        "SELECT payload FROM ai_documents WHERE workspace_id=?::uuid AND id=?::uuid");
  }

  /**
   * 计算或读取对话，供本类的调用方使用。
   *
   * @param id 当前资源的唯一标识
   * @return 本次操作得到的 Conversation
   */
  public Conversation conversation(String id) {
    return byId(
        id,
        Conversation.class,
        "SELECT payload FROM ai_conversations WHERE workspace_id=?::uuid AND id=?::uuid");
  }

  /**
   * 计算或读取消息，供本类的调用方使用。
   *
   * @param id 当前资源的唯一标识
   * @return 本次操作得到的 Message
   */
  public Message message(String id) {
    return byId(
        id,
        Message.class,
        "SELECT payload FROM ai_messages WHERE workspace_id=?::uuid AND id=?::uuid");
  }

  /**
   * 按Id。
   *
   * @param <T> 此声明中使用的泛型类型参数
   * @param id 当前资源的唯一标识
   * @param type 传入的 Class&lt;T&gt; 类型参数 type
   * @param sql 本次处理使用的SQL
   * @return 本次操作得到的 T
   */
  private <T> T byId(String id, Class<T> type, String sql) {
    Identifiers.requireUuid(id);
    return one(database.query(sql, (row, n) -> read(row.getString(1), type), owner(), id));
  }

  /**
   * 处理 智能阅读Repository 中的 one 操作。
   *
   * @param <T> 此声明中使用的泛型类型参数
   * @param values 参与本次处理的values集合
   * @return 本次操作得到的 T
   */
  private <T> T one(List<T> values) {
    if (values.isEmpty()) throw new ApiException(404, "NOT_FOUND", "记录不存在或已删除");
    return values.getFirst();
  }

  /**
   * 计算或读取文档，供本类的调用方使用。
   *
   * @return 按当前筛选或转换规则得到的 List&lt;Document&gt;
   */
  public List<Document> documents() {
    return database.query(
        "SELECT payload FROM ai_documents WHERE workspace_id=?::uuid",
        (r, n) -> read(r.getString(1), Document.class),
        owner());
  }

  /**
   * 计算或读取library，供本类的调用方使用。
   *
   * @return 按当前筛选或转换规则得到的 List&lt;LibraryPdf&gt;
   */
  public List<LibraryPdf> library() {
    return libraryFiles().stream().map(LibraryFile::entry).toList();
  }

  // 摘要仅供当前空间内的保存操作判重，不通过列表接口暴露。
  /**
   * 承载 Library文件 的结构化数据，字段由构造参数定义。
   */
  record LibraryFile(LibraryPdf entry, String hash) {}

  /**
   * library文件。
   *
   * @return 按当前筛选或转换规则得到的 List&lt;LibraryFile&gt;
   */
  List<LibraryFile> libraryFiles() {
    requireAccess();
    return database.query(
        "SELECT d.payload, f.pdf_bytes FROM ai_documents d JOIN document_files f"
            + " ON f.workspace_id=d.workspace_id AND f.document_id=d.id AND f.state='READY'"
            + " WHERE d.workspace_id=?::uuid AND d.payload->>'status'='LIBRARY'"
            + " ORDER BY (d.payload->>'createdAt')::bigint DESC,d.id",
        (row, n) -> {
          var doc = read(row.getString(1), Document.class);
          return new LibraryFile(
              new LibraryPdf(doc.id(), doc.name(), row.getLong(2), doc.createdAt()), doc.hash());
        },
        owner());
  }

  /**
   * 计算或读取对话，供本类的调用方使用。
   *
   * @return 按当前筛选或转换规则得到的 List&lt;Conversation&gt;
   */
  public List<Conversation> conversations() {
    return database.query(
        "SELECT payload FROM ai_conversations WHERE workspace_id=?::uuid ORDER BY updated DESC,id",
        (r, n) -> read(r.getString(1), Conversation.class),
        owner());
  }

  /**
   * 处理 智能阅读Repository 中的 消息 操作。
   *
   * @param id 当前资源的唯一标识
   * @return 按当前筛选或转换规则得到的 List&lt;Message&gt;
   */
  public List<Message> messages(String id) {
    conversation(id);
    return database.query(
        "SELECT payload FROM ai_messages WHERE workspace_id=?::uuid AND conversation_id=?::uuid ORDER BY created,id",
        (r, n) -> read(r.getString(1), Message.class),
        owner(),
        id);
  }

  /**
   * 暂存上传原文和解析结果，再在发布回调里写入文档元数据。
   *
   * @param document 待处理的文档或文档标识
   * @param pdf 输入 PDF 文档或其字节内容
   * @param value 要检查、转换或保存的输入值
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public void publishDocument(Document document, Path pdf, Content value) throws IOException {
    requireAccess();
    Files.createDirectories(root());
    var temp = Files.createTempFile(root(), "content-", ".tmp");
    try {
      json.writeValue(temp.toFile(), value);
      var manifest = files.stage(owner(), document.id(), document.hash(), pdf, temp);
      files.uploadAndPublish(manifest, pdf, temp, this::requireAccess, () -> save(document));
    } finally {
      Files.deleteIfExists(temp);
    }
  }

  /**
   * 读取前后分别复查访问权限，解析后核对片段和章节集合。
   *
   * @param id 当前资源的唯一标识
   * @return 本次操作得到的 Content
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public Content content(String id) throws IOException {
    requireAccess();
    byte[] bytes = files.content(owner(), id);
    requireAccess();
    try {
      var value = json.readValue(bytes, Content.class);
      if (value == null || value.chunks() == null || value.chapters() == null)
        throw new ApiException(502, "CONTENT_INVALID", "持久文档内容无法读取");
      return value;
    } catch (JsonProcessingException e) {
      throw new ApiException(502, "CONTENT_INVALID", "持久文档内容无法读取");
    }
  }

  /**
   * 通过文档存储的 pdf 方法处理PDF请求。
   *
   * @param id 当前资源的唯一标识
   * @param destination 传入的 Path 类型参数 destination
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public void pdf(String id, Path destination) throws IOException {
    requireAccess();
    files.pdf(owner(), id, destination);
    try {
      requireAccess();
    } catch (RuntimeException e) {
      Files.deleteIfExists(destination);
      throw e;
    }
  }

  /**
   * 文件发布状态。
   *
   * <p>调用文档存储的 ready 方法取得处理结果。
   *
   * @param id 当前资源的唯一标识
   * @return 处理或检查成功时为 true；未通过或未应用时为 false
   */
  public boolean filesReady(String id) {
    requireAccess();
    try {
      files.ready(owner(), id);
      return true;
    } catch (ApiException e) {
      if (e.status() == 404
          || e.code().equals("FILES_NOT_PUBLISHED")
          || e.code().equals("DOCUMENT_DELETING")) return false;
      throw e;
    }
  }

  /**
   * 检查线程工作区、中断状态和权限，避免异步任务沿用失效访问权。
   */
  public void requireAccess() {
    owner();
    if (Thread.currentThread().isInterrupted())
      throw new java.util.concurrent.CancellationException();
    if (!access().getAsBoolean()) throw new ApiException(403, "CHAT_ACCESS_REVOKED", "聊天空间访问已失效");
  }

  /**
   * 删除对话。
   *
   * @param id 当前资源的唯一标识
   */
  public void deleteConversation(String id) {
    Identifiers.requireUuid(id);
    if (database.update(
            "DELETE FROM ai_conversations WHERE workspace_id=?::uuid AND id=?::uuid", owner(), id)
        == 0) throw new ApiException(404, "NOT_FOUND", "记录不存在或已删除");
  }

  /**
   * 判断是否具有消息。
   *
   * @param id 当前资源的唯一标识
   * @return 条件满足时为 true，否则为 false
   */
  boolean hasMessages(String id) {
    return Boolean.TRUE.equals(
        database.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM ai_messages WHERE workspace_id=?::uuid AND conversation_id=?::uuid)",
            Boolean.class,
            owner(),
            id));
  }

  /**
   * 判断是否具有对话。
   *
   * @param documentId 文档唯一标识
   * @return 条件满足时为 true，否则为 false
   */
  boolean hasConversations(String documentId) {
    return Boolean.TRUE.equals(
        database.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM ai_conversations WHERE workspace_id=?::uuid AND doc_id=?::uuid)",
            Boolean.class,
            owner(),
            documentId));
  }

  /**
   * 索引代次。
   *
   * @param id 当前资源的唯一标识
   * @return 本次操作得到的 String
   */
  public String indexGeneration(String id) {
    Identifiers.requireUuid(id);
    return one(
        database.query(
            "SELECT index_generation::text FROM ai_documents WHERE workspace_id=?::uuid AND id=?::uuid",
            (row, n) -> row.getString(1),
            owner(),
            id));
  }

  /**
   * 仅在文档未进入删除流程且没有有效租约时取得索引构建权。
   *
   * @param id 当前资源的唯一标识
   * @param token 代表本次执行或构建的令牌
   * @return 布尔判断结果；true 表示当前条件成立
   */
  public boolean claimIndex(String id, String token) {
    Identifiers.requireUuid(id);
    Identifiers.requireUuid(token);
    return database.update(
            "UPDATE ai_documents SET index_build_token=?::uuid,index_lease_until=clock_timestamp()+interval '10 minutes'"
                + " WHERE workspace_id=?::uuid AND id=?::uuid AND payload->>'status'<>'DELETING'"
                + " AND (index_build_token IS NULL OR index_lease_until<clock_timestamp())",
            token,
            owner(),
            id)
        == 1;
  }

  /**
   * 仅为令牌匹配、租约未过期且文档仍可用的构建续租。
   *
   * @param id 当前资源的唯一标识
   * @param token 代表本次执行或构建的令牌
   * @return 布尔判断结果；true 表示当前条件成立
   */
  public boolean renewIndex(String id, String token) {
    return database.update(
            "UPDATE ai_documents SET index_lease_until=clock_timestamp()+interval '10 minutes'"
                + " WHERE workspace_id=?::uuid AND id=?::uuid AND index_build_token=?::uuid"
                + " AND index_lease_until>clock_timestamp() AND payload->>'status'<>'DELETING'",
            owner(),
            id,
            token)
        == 1;
  }

  // 用一次条件更新切换索引代次并释放租约，旧任务晚到也无法覆盖新的发布结果。
  /**
   * 用一次条件更新切换检索代次、记录就绪并释放租约，防止过期构建覆盖新版。
   *
   * @param id 当前资源的唯一标识
   * @param token 代表本次执行或构建的令牌
   * @param version 待校验或写入的版本
   * @return 布尔判断结果；true 表示当前条件成立
   */
  public boolean completeIndex(String id, String token, String version) {
    return database.update(
            "UPDATE ai_documents SET index_generation=?::uuid,index_build_token=NULL,index_lease_until=NULL,"
                + " payload=jsonb_set(jsonb_set(payload,'{status}','\"READY\"'),'{version}',to_jsonb(?::text))"
                + " WHERE workspace_id=?::uuid AND id=?::uuid AND index_build_token=?::uuid"
                + " AND index_lease_until>clock_timestamp() AND payload->>'status'<>'DELETING'",
            token,
            version,
            owner(),
            id,
            token)
        == 1;
  }

  /**
   * 只释放本次构建的匹配租约，不影响已经接手的任务。
   *
   * @param id 当前资源的唯一标识
   * @param token 代表本次执行或构建的令牌
   */
  public void releaseIndex(String id, String token) {
    database.update(
        "UPDATE ai_documents SET index_build_token=NULL,index_lease_until=NULL"
            + " WHERE workspace_id=?::uuid AND id=?::uuid AND index_build_token=?::uuid",
        owner(),
        id,
        token);
  }

  // 新建会话与标记删除共用文档行锁，避免刚确认没有会话就被另一个请求插入。
  /**
   * 锁住所属工作区中的文档行，让新建会话与标记删除互斥。
   *
   * @param id 当前资源的唯一标识
   * @return 本次操作得到的 Document
   */
  private Document lockDocument(String id) {
    return byId(
        id,
        Document.class,
        "SELECT payload FROM ai_documents WHERE workspace_id=?::uuid AND id=?::uuid FOR UPDATE");
  }

  /**
   * 创建对话。
   *
   * @param value 要检查、转换或保存的输入值
   * @return 本次操作得到的 Conversation
   */
  public Conversation createConversation(Conversation value) {
    return transactions.execute(status -> {
      var document = lockDocument(value.documentId());
      document.requireReadable();
      if (LIBRARY_VERSION.equals(document.version()))
        throw new ApiException(422, "READING_NOT_PREPARED", "请先将 PDF 载入智能助手");
      save(value);
      return value;
    });
  }

  /**
   * 持有文档行锁时复查关联会话，确认无人使用后撤销索引租约并标记待清理。
   *
   * @param id 当前资源的唯一标识
   */
  public void markDeleting(String id) {
    transactions.executeWithoutResult(status -> {
      lockDocument(id);
      if (hasConversations(id)) throw new ApiException(409, "DOCUMENT_IN_USE", "文档仍有关联会话");
      database.update(
          "UPDATE ai_documents SET index_build_token=NULL,index_lease_until=NULL,"
              + " payload=jsonb_set(payload,'{status}','\"DELETING\"') WHERE workspace_id=?::uuid AND id=?::uuid",
          owner(),
          id);
    });
  }

  /**
   * 删除文档Record。
   *
   * @param id 当前资源的唯一标识
   */
  public void deleteDocumentRecord(String id) {
    Identifiers.requireUuid(id);
    database.update(
        "DELETE FROM ai_documents WHERE workspace_id=?::uuid AND id=?::uuid", owner(), id);
  }
}
