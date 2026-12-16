package cn.edu.pdfworkbench;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import cn.edu.pdfworkbench.ai.*;
import cn.edu.pdfworkbench.ai.AiTypes.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.font.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.*;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.util.LinkedMultiValueMap;

/**
 * 覆盖 智能阅读API 的预期行为、边界与失败分支。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
@Tag("compose")
class AiApiTest {
  static final TestServices SERVICES = new TestServices();

  /**
   * 关闭Services，供相关断言复用。
   *
   * @param runtime 传入的 cn.edu.pdfworkbench.tasks.TaskRuntime 类型参数 runtime
   */
  @org.junit.jupiter.api.AfterAll
  static void closeServices(@Autowired cn.edu.pdfworkbench.tasks.TaskRuntime runtime) { runtime.stop(); SERVICES.close(); }

  static final Path ROOT;

  static {
    try {
      ROOT = Files.createTempDirectory("pdf-ai-api-");
    } catch (IOException e) {
      throw new ExceptionInInitializerError(e);
    }
  }

  /**
   * 配置，供相关断言复用。
   *
   * @param r 传入的 DynamicPropertyRegistry 类型参数 r
   */
  @DynamicPropertySource
  static void config(DynamicPropertyRegistry r) {
    SERVICES.register(r);
    r.add("tasks.role", () -> "all");
    r.add("ai.data-directory", ROOT::toString);
    r.add("ai.api-key", () -> "");
  }

  @Autowired TestRestTemplate http;
  @Autowired AiRepository repository;
  @Autowired AiRuns runs;
  @Autowired ElasticsearchIndex searchIndex;
  @Autowired cn.edu.pdfworkbench.storage.DocumentStorage fileStorage;
  @Autowired cn.edu.pdfworkbench.tasks.TaskStore taskStore;
  @MockitoBean AiModelClient models;
  final AtomicBoolean slow = new AtomicBoolean();
  final String base = "/api/v1/pdf/ai";

  AiRepository.Scope workspace;

  /**
   * models，供相关断言复用。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @BeforeEach
  void models() throws Exception {
    var cookies = new java.net.CookieManager(null, java.net.CookiePolicy.ACCEPT_ALL);
    var csrf = new java.util.HashMap<String, String>();
    http.getRestTemplate().setInterceptors(List.of((request, body, execution) -> {
      cookies.get(request.getURI(), Map.of()).forEach((name, values) -> request.getHeaders().put(name, values));
      if (!Set.of("GET", "HEAD", "OPTIONS", "TRACE").contains(request.getMethod().name()))
        csrf.forEach((name, value) -> request.getHeaders().set(name, value));
      var response = execution.execute(request, body);
      cookies.put(request.getURI(), response.getHeaders());
      return response;
    }));
    var session = http.getForObject("/api/v1/account/session", cn.edu.pdfworkbench.auth.AccountTypes.Session.class);
    workspace = repository.scope(session.workspaceId(), () -> true);
    var token = http.getForObject("/api/v1/account/csrf", com.fasterxml.jackson.databind.JsonNode.class);
    csrf.put(token.get("headerName").asText(), token.get("token").asText());
    slow.set(false);
    when(models.embed(anyList()))
        .thenAnswer(
            call ->
                ((List<String>) call.getArgument(0))
                    .stream()
                        .map(
                            s -> {
                              float[] v = new float[1024];
                              v[0] = 1;
                              v[1] = s.contains("Alpha") ? 1 : 0.1f;
                              return v;
                            })
                        .toList());
    when(models.rerank(anyString(), anyList()))
        .thenAnswer(
            call -> {
              List<String> list = call.getArgument(1);
              return java.util.stream.IntStream.range(0, Math.min(8, list.size())).boxed().toList();
            });
    when(models.complete(anyString(), anyString())).thenReturn("Alpha evidence [p1-0]");
    doAnswer(
        call -> {
          Consumer<String> output = call.getArgument(2);
          output.accept("Alpha is 42. ");
          if (slow.get()) Thread.sleep(30000);
          output.accept("[p1-0] [p999-0]");
          return null;
        })
        .when(models)
        .stream(anyString(), anyString(), any());
  }

  /**
   * PDF，供相关断言复用。
   *
   * @param content 解析、检索或存储所用的文档内容
   * @return 本次操作得到的 byte[]
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  byte[] pdf(String content) throws Exception {
    try (var pdf = new PDDocument();
        var out = new ByteArrayOutputStream()) {
      var page = new PDPage();
      pdf.addPage(page);
      try (var stream = new PDPageContentStream(pdf, page)) {
        stream.beginText();
        stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
        stream.newLineAtOffset(60, 700);
        stream.showText(content);
        stream.endText();
      }
      pdf.save(out);
      return out.toByteArray();
    }
  }

  /**
   * 验证「upload」场景的行为与断言。
   *
   * @param pdf 输入 PDF 文档或其字节内容
   * @return 本次操作得到的 Document
   */
  Document upload(byte[] pdf) {
    var body = new LinkedMultiValueMap<String, Object>();
    body.add(
        "file",
        new ByteArrayResource(pdf) {
          /**
           * 读取Filename，供相关断言复用。
           *
           * @return 本次操作得到的 String
           */
          @Override
          public String getFilename() {
            return "reading.pdf";
          }
        });
    var response = http.postForEntity(base + "/documents", body, Document.class);
    assertEquals(HttpStatus.OK, response.getStatusCode());
    return response.getBody();
  }

  /**
   * 对话，供相关断言复用。
   *
   * @param d 传入的 Document 类型参数 d
   * @return 本次操作得到的 Conversation
   */
  Conversation conversation(Document d) {
    return http.postForObject(
        base + "/conversations", new CreateConversation(d.id()), Conversation.class);
  }

  /**
   * 验证「ask」场景的行为与断言。
   *
   * @param c 传入的 Conversation 类型参数 c
   * @param mode 本次操作模式
   * @param pages 待处理页面的选择范围
   * @return 本次操作得到的 Message
   */
  Message ask(Conversation c, String mode, String pages) {
    var response =
        http.postForEntity(
            base + "/conversations/" + c.id() + "/messages",
            new Ask(UUID.randomUUID().toString(), mode, "What is Alpha?", pages, null),
            Message.class);
    assertEquals(HttpStatus.OK, response.getStatusCode());
    return response.getBody();
  }

  /**
   * await，供相关断言复用。
   *
   * @param id 当前资源的唯一标识
   * @return 本次操作得到的 Message
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  Message await(String id) throws Exception {
    long deadline = System.currentTimeMillis() + 20000;
    Message m;
    do {
      m = http.getForObject(base + "/runs/" + id, Message.class);
      if (!m.status().equals("RUNNING")) return m;
      Thread.sleep(30);
    } while (System.currentTimeMillis() < deadline);
    fail("Generation did not terminate");
    return m;
  }

  /**
   * 验证「welcome是Assistant仅和CannotBeDuplicated」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test
  void welcomeIsAssistantOnlyAndCannotBeDuplicated() throws Exception {
    var c = conversation(upload(pdf("Alpha is 42.")));
    var request = new Ask(UUID.randomUUID().toString(), "WELCOME", "", null, null);
    var initial =
        http.postForEntity(base + "/conversations/" + c.id() + "/messages", request, Message.class);
    assertEquals(HttpStatus.OK, initial.getStatusCode());
    assertEquals("COMPLETED", await(initial.getBody().id()).status());
    assertEquals(1, repository.messages(c.id()).size());
    assertEquals("assistant", repository.messages(c.id()).getFirst().role());
    assertEquals("新对话", repository.conversation(c.id()).title());
    assertEquals(
        HttpStatus.OK,
        http.postForEntity(base + "/conversations/" + c.id() + "/messages", request, Message.class)
            .getStatusCode());
    assertEquals(
        HttpStatus.CONFLICT,
        http.postForEntity(
                base + "/conversations/" + c.id() + "/messages",
                new Ask(UUID.randomUUID().toString(), "WELCOME", "", null, null),
                String.class)
            .getStatusCode());
  }

  /**
   * 验证「automatic摘要使用FullEvidence不依赖搜索」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test
  void automaticSummaryUsesFullEvidenceWithoutSearch() throws Exception {
    when(models.complete(anyString(), anyString()))
        .thenReturn(
            "{\"mode\":\"DETAILED\",\"pages\":\"\",\"chapterId\":\"\",\"clarification\":\"\"}");
    var c = conversation(upload(pdf("Alpha is 42.")));
    var request = new Ask(UUID.randomUUID().toString(), "AUTO", "详细总结全文", null, null);
    var m =
        http.postForObject(base + "/conversations/" + c.id() + "/messages", request, Message.class);
    assertEquals("COMPLETED", await(m.id()).status());
    verify(models, never()).rerank(anyString(), anyList());
    verify(models).stream(anyString(), contains("生成详细摘要"), any());
    assertEquals("详细总结全文", repository.messages(c.id()).getFirst().text());
  }

  /**
   * 验证「无效Automatic访问范围Clarifies不依赖回答代次」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test
  void invalidAutomaticScopeClarifiesWithoutAnswerGeneration() throws Exception {
    when(models.complete(anyString(), anyString()))
        .thenReturn(
            "{\"mode\":\"CHAPTER\",\"pages\":\"3-8\",\"chapterId\":\"\",\"clarification\":\"\"}");
    var c = conversation(upload(pdf("Alpha is 42.")));
    var request = new Ask(UUID.randomUUID().toString(), "AUTO", "分析第 3-8 页", null, null);
    var m =
        http.postForObject(base + "/conversations/" + c.id() + "/messages", request, Message.class);
    var answer = await(m.id());
    assertEquals("COMPLETED", answer.status());
    assertTrue(answer.text().contains("共 1 页"));
    assertTrue(answer.citations().isEmpty());
    verify(models, never()).stream(anyString(), anyString(), any());
    verify(models, never()).rerank(anyString(), anyList());
  }

  /**
   * 验证「auto拒绝为空Question和HiddenExplicit访问范围」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test
  void autoRejectsEmptyQuestionAndHiddenExplicitScope() throws Exception {
    var c = conversation(upload(pdf("Alpha is 42.")));
    for (var request :
        List.of(
            new Ask(UUID.randomUUID().toString(), "AUTO", "", null, null),
            new Ask(UUID.randomUUID().toString(), "AUTO", "全文摘要", "1", null))) {
      assertEquals(
          HttpStatus.BAD_REQUEST,
          http.postForEntity(base + "/conversations/" + c.id() + "/messages", request, String.class)
              .getStatusCode());
    }
    assertTrue(repository.messages(c.id()).isEmpty());
  }

  /**
   * 验证「completeFlow使用Real索引和Validated引用」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test
  void completeFlowUsesRealIndexAndValidatedCitation() throws Exception {
    byte[] source=pdf("Alpha is 42.");
    var d = upload(source);
    var c = conversation(d);
    var m = await(ask(c, "ASK", null).id());
    assertEquals("COMPLETED", m.status());
    assertEquals(1, m.citations().size());
    assertEquals(1, m.citations().getFirst().page());
    assertFalse(m.citations().getFirst().bounds().isEmpty());
    assertEquals("Alpha is 42.", m.citations().getFirst().quote().strip());
    assertFalse(m.text().contains("[p999-0]"));
    verify(models).rerank(anyString(), anyList());
    String events = http.getForObject(base + "/runs/" + m.id() + "/events", String.class);
    assertTrue(events.contains("event:snapshot"));
    assertTrue(events.contains("COMPLETED"));
    assertArrayEquals(
        source,
        http.getForObject(base + "/documents/" + d.id() + "/file", byte[].class));
  }

  /**
   * 验证「过期任务历史消息保留消息Idempotency和服务端事件流Snapshot」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test void expiredTaskHistoryPreservesMessagesIdempotencyAndSseSnapshot()throws Exception {
    var c=conversation(upload(pdf("Alpha is 42.")));
    var request=new Ask(UUID.randomUUID().toString(),"ASK","What is Alpha?",null,null);
    var submitted=http.postForObject(base+"/conversations/"+c.id()+"/messages",request,Message.class);
    var answer=await(submitted.id());assertEquals("COMPLETED",answer.status());
    var task=taskStore.forMessage(repository.owner(),answer.id());assertNotNull(task);
    SERVICES.jdbc().update("UPDATE work_tasks SET updated_at=clock_timestamp()-interval '31 days' WHERE id=?::uuid",task.id());
    SERVICES.jdbc().update("UPDATE task_outbox SET published_at=clock_timestamp()-interval '8 days',lease_id=NULL,lease_until=NULL WHERE task_id=?::uuid",task.id());
    var messages=repository.messages(c.id());
    taskStore.pruneHistory(new cn.edu.pdfworkbench.tasks.TaskRetentionSettings(7,30,30));
    assertNull(taskStore.forMessage(repository.owner(),answer.id()));
    assertEquals(messages,repository.messages(c.id()));
    var duplicate=http.postForObject(base+"/conversations/"+c.id()+"/messages",request,Message.class);
    assertEquals(answer,duplicate);assertEquals(answer,runs.snapshot(answer.id()));
    var events=http.getForObject(base+"/runs/"+answer.id()+"/events",String.class);
    assertTrue(events.contains("event:snapshot"));assertTrue(events.contains("COMPLETED"));
    verify(models,times(1)).stream(anyString(),anyString(),any());
  }

  /**
   * 验证「重复项ImportReuses文档But不Different内容」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test
  void duplicateImportReusesDocumentButNotDifferentContent() throws Exception {
    byte[] source = pdf("Duplicate sample Alpha");
    var a = upload(source);
    var b = upload(source);
    var c = upload(pdf("Different content"));
    assertEquals(a.id(), b.id());
    assertNotEquals(a.id(), c.id());
  }

  /**
   * 验证「head和GetDownloadsLeaveNoPersistentLocalCopy」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test void headAndGetDownloadsLeaveNoPersistentLocalCopy() throws Exception {
    byte[] source=pdf("download cleanup"); var document=upload(source);
    var head=http.headForHeaders(base+"/documents/"+document.id()+"/file");
    assertEquals(source.length,head.getContentLength());
    assertEquals(MediaType.APPLICATION_PDF,head.getContentType());
    assertArrayEquals(source,http.getForObject(base+"/documents/"+document.id()+"/file",byte[].class));
    var schema=http.getForObject("/v3/api-docs",com.fasterxml.jackson.databind.JsonNode.class);
    assertEquals("binary",schema.path("paths").path(base+"/documents/{id}/file").path("get").path("responses").path("200")
        .path("content").path("application/pdf").path("schema").path("format").asText());
    assertFalse(Files.exists(repository.legacyDocumentPath(document.id())));
    assertFalse(Files.exists(repository.legacyContentPath(document.id())));
    try (var paths=Files.list(repository.root())) { assertTrue(paths.findAny().isEmpty()); }
  }

  /**
   * 验证「历史消息Rename和DeletionCleanAssociated文件」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test
  void historyRenameAndDeletionCleanAssociatedFiles() throws Exception {
    var d = upload(pdf("Delete sample"));
    var manifest=fileStorage.ready(repository.owner(),d.id());
    var c = conversation(d);
    await(ask(c, "BRIEF", null).id());
    String generation = repository.indexGeneration(d.id());
    assertNotNull(generation);
    assertTrue(searchIndex.ready(repository.owner(), d.id(), generation, d.version(), 1));
    var response =
        http.exchange(
            base + "/conversations/" + c.id(),
            HttpMethod.PATCH,
            new HttpEntity<>(new Rename("研究摘要")),
            Conversation.class);
    assertEquals("研究摘要", response.getBody().title());
    var list =
        http.postForObject(
            base + "/conversations/search", new HistoryQuery("研究摘要"), Conversation[].class);
    assertEquals(1, list.length);
    http.exchange(
        base + "/conversations/" + c.id(),
        HttpMethod.DELETE,
        new HttpEntity<>(new DeleteConversation(true)),
        Void.class);
    awaitDeleted(d.id());
    assertEquals(404,assertThrows(cn.edu.pdfworkbench.exception.ApiException.class,()->SERVICES.objects().getContent(manifest.content())).status());
    assertFalse(Files.exists(repository.legacyIndexPath(d.id())));
    assertFalse(searchIndex.ready(repository.owner(), d.id(), generation, d.version(), 1));
    assertEquals(
        HttpStatus.NOT_FOUND,
        http.getForEntity(base + "/conversations/" + c.id() + "/messages", String.class)
            .getStatusCode());
  }

  /**
   * 验证「shared文档SurvivesDeletingOne对话」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test
  void sharedDocumentSurvivesDeletingOneConversation() throws Exception {
    var d = upload(pdf("Shared sample"));
    var a = conversation(d);
    conversation(d);
    http.exchange(
        base + "/conversations/" + a.id(),
        HttpMethod.DELETE,
        new HttpEntity<>(new DeleteConversation(true)),
        Void.class);
    assertTrue(repository.filesReady(d.id()));
    assertEquals(200,http.getForEntity(base+"/documents/"+d.id()+"/file",byte[].class).getStatusCode().value());
    assertEquals(
        HttpStatus.CONFLICT,
        http.exchange(
                base + "/documents/" + d.id(), HttpMethod.DELETE, HttpEntity.EMPTY, String.class)
            .getStatusCode());
  }

  /**
   * 验证「stopped代次Can重试不依赖DuplicatingQuestion」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test
  void stoppedGenerationCanRetryWithoutDuplicatingQuestion() throws Exception {
    slow.set(true);
    var c = conversation(upload(pdf("Cancel Alpha")));
    var m = ask(c, "ASK", null);
    assertEquals(
        HttpStatus.CONFLICT,
        http.exchange(
                base + "/conversations/" + c.id(),
                HttpMethod.DELETE,
                new HttpEntity<>(new DeleteConversation(true)),
                String.class)
            .getStatusCode());
    var stopped = http.postForObject(base + "/runs/" + m.id() + "/cancel", null, Message.class);
    assertEquals("STOPPED", stopped.status());
    slow.set(false);
    var retry =
        http.postForObject(
            base + "/messages/" + m.id() + "/retry",
            Map.of("requestId", UUID.randomUUID().toString()),
            Message.class);
    assertEquals("COMPLETED", await(retry.id()).status());
    assertEquals(
        1, repository.messages(c.id()).stream().filter(v -> v.role().equals("user")).count());
  }

  /**
   * 验证「repeated请求是Idempotent和ConflictsAreRejected」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test
  void repeatedRequestIsIdempotentAndConflictsAreRejected() throws Exception {
    var c = conversation(upload(pdf("Idempotent Alpha")));
    var request = new Ask(UUID.randomUUID().toString(), "ASK", "Alpha?", null, null);
    var first =
        http.postForObject(base + "/conversations/" + c.id() + "/messages", request, Message.class);
    var next =
        http.postForObject(base + "/conversations/" + c.id() + "/messages", request, Message.class);
    assertEquals(first.id(), next.id());
    await(first.id());
    var conflict = new Ask(request.requestId(), "ASK", "Other?", null, null);
    assertEquals(
        HttpStatus.CONFLICT,
        http.postForEntity(base + "/conversations/" + c.id() + "/messages", conflict, String.class)
            .getStatusCode());
  }

  /**
   * 验证「bad访问范围和Hostile请求来源AreRejected」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test
  void badScopeAndHostileOriginAreRejected() throws Exception {
    var c = conversation(upload(pdf("Scopes Alpha")));
    assertEquals(
        HttpStatus.BAD_REQUEST,
        http.postForEntity(
                base + "/conversations/" + c.id() + "/messages",
                new Ask(UUID.randomUUID().toString(), "ASK", "Alpha", "9", null),
                String.class)
            .getStatusCode());
    var headers = new HttpHeaders();
    headers.setOrigin("https://untrusted.example");
    assertEquals(
        HttpStatus.FORBIDDEN,
        http.exchange(base + "/status", HttpMethod.GET, new HttpEntity<>(headers), String.class)
            .getStatusCode());
    assertEquals(
        HttpStatus.BAD_REQUEST,
        http.getForEntity(base + "/status?key=not-a-secret", String.class).getStatusCode());
  }

  /**
   * 验证「blankPDF和格式有误正文AreRejected」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test
  void blankPdfAndMalformedBodyAreRejected() throws Exception {
    var body = new LinkedMultiValueMap<String, Object>();
    body.add(
        "file",
        new ByteArrayResource(pdf(" ")) {
          /**
           * 读取Filename，供相关断言复用。
           *
           * @return 本次操作得到的 String
           */
          @Override
          public String getFilename() {
            return "empty.pdf";
          }
        });
    assertEquals(
        HttpStatus.UNPROCESSABLE_ENTITY,
        http.postForEntity(base + "/documents", body, String.class).getStatusCode());
    var h = new HttpHeaders();
    h.setContentType(MediaType.APPLICATION_JSON);
    assertEquals(
        HttpStatus.BAD_REQUEST,
        http.postForEntity(base + "/conversations", new HttpEntity<>("{", h), String.class)
            .getStatusCode());
  }

  /**
   * 验证「provider失败是Saved和Retryable」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test
  void providerFailureIsSavedAndRetryable() throws Exception {
    doThrow(new cn.edu.pdfworkbench.exception.ApiException(502, "AI_PROVIDER_ERROR", "模型调用失败"))
        .when(models)
        .stream(anyString(), anyString(), any());
    var c = conversation(upload(pdf("Provider fail Alpha")));
    var m = await(ask(c, "ASK", null).id());
    assertEquals("FAILED", m.status());
    assertFalse(m.error().contains("sk-"));
  }

  /**
   * 验证「swaggerIncludesJSON和StreamingContracts」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test
  void swaggerIncludesJsonAndStreamingContracts() throws Exception {
    String spec = http.getForObject("/v3/api-docs", String.class);
    assertTrue(spec.contains("/api/v1/pdf/ai/runs/{id}/events"));
    assertTrue(spec.contains("text/event-stream"));
    assertTrue(spec.contains("application/json"));
    var json = new com.fasterxml.jackson.databind.ObjectMapper().readTree(spec);
    var upload = json.path("paths").path(base + "/documents").path("post");
    assertEquals(0, upload.path("parameters").size());
    var schema =
        upload.path("requestBody").path("content").path("multipart/form-data").path("schema");
    assertTrue(schema.path("properties").has("file"));
    assertTrue(schema.path("properties").has("password"));
    assertEquals(
        "binary",
        json.path("paths")
            .path(base + "/documents/{id}/file")
            .path("get")
            .path("responses")
            .path("200")
            .path("content")
            .path("application/pdf")
            .path("schema")
            .path("format")
            .asText());
    assertTrue(
        upload
            .path("responses")
            .path("403")
            .path("content")
            .path("application/json")
            .path("schema")
            .path("properties")
            .has("code"));
  }

  /**
   * 验证「已加密Import要求密码和ExtractionPermission」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test
  void encryptedImportRequiresPasswordAndExtractionPermission() throws Exception {
    byte[] encrypted;
    try (var doc = org.apache.pdfbox.Loader.loadPDF(pdf("Encrypted Alpha"));
        var out = new ByteArrayOutputStream()) {
      var permission = new org.apache.pdfbox.pdmodel.encryption.AccessPermission();
      permission.setCanExtractContent(false);
      var policy =
          new org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy(
              "owner-secret", "reader-secret", permission);
      policy.setEncryptionKeyLength(128);
      doc.protect(policy);
      doc.save(out);
      encrypted = out.toByteArray();
    }
    var body = new LinkedMultiValueMap<String, Object>();
    body.add(
        "file",
        new ByteArrayResource(encrypted) {
          /**
           * 读取Filename，供相关断言复用。
           *
           * @return 本次操作得到的 String
           */
          @Override
          public String getFilename() {
            return "encrypted.pdf";
          }
        });
    body.add("password", "wrong");
    assertEquals(
        HttpStatus.FORBIDDEN,
        http.postForEntity(base + "/documents", body, String.class).getStatusCode());
    body.set("password", "reader-secret");
    assertEquals(
        HttpStatus.FORBIDDEN,
        http.postForEntity(base + "/documents", body, String.class).getStatusCode());
    body.set("password", "owner-secret");
    var accepted = http.postForEntity(base + "/documents", body, Document.class);
    assertEquals(HttpStatus.OK, accepted.getStatusCode());
    assertTrue(accepted.getBody().encrypted());
    assertFalse(
        new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(repository.content(accepted.getBody().id())).contains("owner-secret"));
    body.set("password", "wrong");
    assertEquals(
        HttpStatus.FORBIDDEN,
        http.postForEntity(base + "/documents", body, String.class).getStatusCode());
  }

  /**
   * 验证「为空输出是失败InsteadOfCompleted」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test
  void emptyOutputIsFailureInsteadOfCompleted() throws Exception {
    doNothing().when(models).stream(anyString(), anyString(), any());
    var c = conversation(upload(pdf("Empty output")));
    assertEquals("FAILED", await(ask(c, "BRIEF", null).id()).status());
  }

  /**
   * 验证「null模式和Unscoped章节AreBad请求」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test
  void nullModeAndUnscopedChapterAreBadRequests() throws Exception {
    var c = conversation(upload(pdf("Invalid request")));
    for (String mode : Arrays.asList(null, "CHAPTER", "UNKNOWN")) {
      var response =
          http.postForEntity(
              base + "/conversations/" + c.id() + "/messages",
              new Ask(UUID.randomUUID().toString(), mode, "question", null, null),
              String.class);
      assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
    }
  }

  /**
   * 验证「请求IdsCannotOverwriteAnother对话」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test
  void requestIdsCannotOverwriteAnotherConversation() throws Exception {
    var d = upload(pdf("Request collision"));
    var a = conversation(d);
    var b = conversation(d);
    var first = await(ask(a, "BRIEF", null).id());
    var conflict = new Ask(first.id(), "BRIEF", "What is Alpha?", null, null);
    assertEquals(
        HttpStatus.CONFLICT,
        http.postForEntity(base + "/conversations/" + b.id() + "/messages", conflict, String.class)
            .getStatusCode());
    assertEquals(a.id(), repository.message(first.id()).conversationId());
  }

  /**
   * 验证「并发RunsAre有上限的和CancellationReleasesCapacity」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @RepeatedTest(3)
  void concurrentRunsAreBoundedAndCancellationReleasesCapacity() throws Exception {
    slow.set(true);
    var d = upload(pdf("Concurrent Alpha"));
    var a = conversation(d);
    var b = conversation(d);
    var c = conversation(d);
    var first = ask(a, "BRIEF", null);
    var second = ask(b, "BRIEF", null);
    var request = new Ask(UUID.randomUUID().toString(), "BRIEF", "", null, null);
    assertEquals(
        HttpStatus.TOO_MANY_REQUESTS,
        http.postForEntity(base + "/conversations/" + c.id() + "/messages", request, String.class)
            .getStatusCode());
    runs.cancel(first.id());
    runs.cancel(second.id());
    slow.set(false);
    assertEquals(
        "COMPLETED",
        await(
                http.postForObject(
                        base + "/conversations/" + c.id() + "/messages", request, Message.class)
                    .id())
            .status());
  }

  /**
   * 验证「cancellingProviderCalls确实不停止Shared队列Consumers」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test
  void cancellingProviderCallsDoesNotStopSharedQueueConsumers() throws Exception {
    var c=conversation(upload(pdf("Cancellation Alpha")));
    for(int round=0;round<4;round++) {
      slow.set(true);var message=ask(c,"BRIEF",null);
      long deadline=System.nanoTime()+java.time.Duration.ofSeconds(8).toNanos();
      while(snapshotText(message.id()).isBlank() && System.nanoTime()<deadline)Thread.sleep(25);
      assertFalse(snapshotText(message.id()).isBlank());
      assertEquals("STOPPED",runs.cancel(message.id()).status());
      slow.set(false);
      assertEquals("COMPLETED",await(ask(c,"BRIEF",null).id()).status());
    }
    var connection=SERVICES.rabbit();
    try {
      var admin=new org.springframework.amqp.rabbit.core.RabbitAdmin(connection);
      assertEquals(2,admin.getQueueInfo(SERVICES.taskNamespace()+".reading").getConsumerCount());
    } finally {connection.destroy();}
  }

  /**
   * snapshot文本，供相关断言复用。
   *
   * @param id 当前资源的唯一标识
   * @return 本次操作得到的 String
   */
  private String snapshotText(String id) { return http.getForObject(base+"/runs/"+id,Message.class).text(); }

  /**
   * 验证「deletionTombstoneBlocksDownloadsChapters和New对话」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test
  void deletionTombstoneBlocksDownloadsChaptersAndNewConversations() throws Exception {
    var d = upload(pdf("tombstone source"));
    repository.markDeleting(d.id());
    for (String path : List.of("/documents/" + d.id() + "/file", "/documents/" + d.id() + "/chapters"))
      assertEquals(HttpStatus.CONFLICT, http.getForEntity(base + path, String.class).getStatusCode());
    assertEquals(HttpStatus.CONFLICT, http.postForEntity(base + "/conversations", new CreateConversation(d.id()), String.class).getStatusCode());
    assertEquals(HttpStatus.OK, http.exchange(base + "/documents/" + d.id(), HttpMethod.DELETE, HttpEntity.EMPTY, Void.class).getStatusCode());
    awaitDeleted(d.id());
  }

  /**
   * 验证「awaitDeleted」场景的行为与断言。
   *
   * @param id 当前资源的唯一标识
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  private void awaitDeleted(String id) throws Exception {
    long deadline=System.nanoTime()+java.time.Duration.ofSeconds(10).toNanos();
    while (System.nanoTime()<deadline) {
      var response=http.getForEntity(base+"/documents/"+id,String.class);
      if (response.getStatusCode()==HttpStatus.NOT_FOUND) return;
      assertEquals(HttpStatus.OK,response.getStatusCode());
      assertTrue(response.getBody().contains("DELETING"));
      var file=http.getForEntity(base+"/documents/"+id+"/file",String.class);
      assertTrue(Set.of(HttpStatus.CONFLICT,HttpStatus.NOT_FOUND).contains(file.getStatusCode()));
      Thread.sleep(50);
    }
    fail("Background cleanup did not finish");
  }

  /**
   * 停止Remaining，供相关断言复用。
   */
  @AfterEach
  void stopRemaining() {
    try {
      if (workspace != null)
        for (var c : repository.conversations())
          for (var m : repository.messages(c.id()))
            if (m.status().equals("RUNNING")) runs.cancel(m.id());
    } finally {
      if (workspace != null) workspace.close();
      http.getRestTemplate().setInterceptors(List.of());
    }
  }
}
