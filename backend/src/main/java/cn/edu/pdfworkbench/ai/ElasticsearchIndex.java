package cn.edu.pdfworkbench.ai;

import cn.edu.pdfworkbench.ai.AiTypes.Chunk;
import cn.edu.pdfworkbench.exception.ApiException;
import cn.edu.pdfworkbench.util.Identifiers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.apache.commons.codec.digest.DigestUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 管理原文片段的索引映射、批量写入、双路检索和按代次清理。
 */
@Component
public class ElasticsearchIndex {
  private final ElasticsearchSettings settings;
  private final ObjectMapper json;
  private final HttpClient http =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
  private final String authorization;
  private final Duration requestTimeout;

  /**
   * 承载 Reply 的结构化数据，字段由构造参数定义。
   */
  private record Reply(int status, JsonNode body) {}

  /**
   * 构造 ElasticsearchIndex，保存该组件运行时使用的依赖或初始参数。
   *
   * @param settings 当前组件的配置对象
   * @param json 用于对象与 JSON 相互转换的映射器
   */
  @Autowired
  public ElasticsearchIndex(ElasticsearchSettings settings, ObjectMapper json) {
    this(settings, json, Duration.ofSeconds(30));
  }

  /**
   * 构造 ElasticsearchIndex，保存该组件运行时使用的依赖或初始参数。
   *
   * @param settings 当前组件的配置对象
   * @param json 用于对象与 JSON 相互转换的映射器
   * @param requestTimeout 本次处理使用的请求超时
   */
  public ElasticsearchIndex(
      ElasticsearchSettings settings, ObjectMapper json, Duration requestTimeout) {
    if (requestTimeout.isZero()
        || requestTimeout.isNegative()
        || requestTimeout.compareTo(Duration.ofSeconds(30)) > 0)
      throw new IllegalArgumentException("Invalid search request timeout");
    this.requestTimeout = requestTimeout;
    this.settings = settings;
    this.json = json;
    authorization =
        "Basic "
            + Base64.getEncoder()
                .encodeToString(
                    (settings.username() + ":" + settings.password())
                        .getBytes(StandardCharsets.UTF_8));
  }

  /**
   * 通过JSON 映射器的 createObjectNode 方法处理请求请求。
   *
   * @param method 传入的 String 类型参数 method
   * @param path 本次操作涉及的路径
   * @param body 请求、响应或消息的正文
   * @param contentType 本次处理使用的内容Type
   * @return 本次操作得到的 Reply
   */
  private Reply request(String method, String path, String body, String contentType) {
    CompletableFuture<HttpResponse<byte[]>> pending = null;
    try {
      var publisher =
          body == null
              ? HttpRequest.BodyPublishers.noBody()
              : HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8);
      var request =
          HttpRequest.newBuilder(URI.create(settings.url() + path))
              .timeout(requestTimeout)
              .header("Authorization", authorization)
              .header("Content-Type", contentType)
              .method(method, publisher)
              .build();
      pending = http.sendAsync(request, ignored -> new BoundedHttpBody(8 * 1024 * 1024));
      var response = pending.get(requestTimeout.toNanos(), TimeUnit.NANOSECONDS);
      var bytes = response.body();
      return new Reply(
          response.statusCode(),
          bytes.length == 0 ? json.createObjectNode() : json.readTree(bytes));
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new CancellationException();
    } catch (IOException | ExecutionException | TimeoutException e) {
      throw unavailable();
    } finally {
      if (pending != null && !pending.isDone()) pending.cancel(true);
    }
  }

  /**
   * 通过JSON 映射器的 writeValueAsString 方法处理请求请求。
   *
   * @param method 传入的 String 类型参数 method
   * @param path 本次操作涉及的路径
   * @param body 请求、响应或消息的正文
   * @return 本次操作得到的 Reply
   */
  private Reply request(String method, String path, Object body) {
    try {
      return request(
          method, path, body == null ? null : json.writeValueAsString(body), "application/json");
    } catch (IOException e) {
      throw unavailable();
    }
  }

  /**
   * 处理 Elasticsearch索引 中的 successful 操作。
   *
   * @param reply 传入的 Reply 类型参数 reply
   * @return 本次操作得到的 JsonNode
   */
  private JsonNode successful(Reply reply) {
    if (reply.status() < 200 || reply.status() >= 300) throw unavailable();
    return reply.body();
  }

  /**
   * 处理 Elasticsearch索引 中的 exists 操作。
   *
   * @return 处理或检查成功时为 true；未通过或未应用时为 false
   */
  private boolean exists() {
    var reply = request("HEAD", "/_alias/" + settings.alias(), null);
    if (reply.status() == 404) return false;
    successful(reply);
    return true;
  }

  /**
   * 确认索引。
   */
  public void ensureIndex() {
    if (exists()) return;
    var fields = new LinkedHashMap<String, Object>();
    for (String field :
        List.of("workspace_id", "document_id", "generation", "index_version", "chunk_id"))
      fields.put(field, Map.of("type", "keyword"));
    for (String field : List.of("page", "start", "end"))
      fields.put(field, Map.of("type", "integer"));
    fields.put("text", Map.of("type", "text", "analyzer", "cjk"));
    fields.put(
        "vector",
        Map.of("type", "dense_vector", "dims", 1024, "index", true, "similarity", "cosine"));
    var reply =
        request(
            "PUT",
            "/" + settings.physicalIndex(),
            Map.of(
                "settings", Map.of("number_of_shards", 1, "number_of_replicas", 0),
                "mappings", Map.of("dynamic", "strict", "properties", fields),
                "aliases", Map.of(settings.alias(), Map.of("is_write_index", true))));
    if (reply.status() == 400
        && reply
            .body()
            .path("error")
            .path("type")
            .asText()
            .equals("resource_already_exists_exception")
        && exists()) return;
    successful(reply);
  }

  /**
   * 按版本和代次核对片段数量，分片故障时不把部分结果视为完整。
   *
   * @param workspace 要访问的工作区；用于限制查询或写入范围
   * @param document 待处理的文档或文档标识
   * @param generation 索引或存储对象的代次标识
   * @param version 待校验或写入的版本
   * @param expected 需要满足的期望内容或状态
   * @return 布尔判断结果；true 表示当前条件成立
   */
  public boolean ready(
      String workspace, String document, String generation, String version, int expected) {
    if (generation == null || !exists()) return false;
    var result =
        successful(
            request(
                "POST",
                "/" + settings.alias() + "/_count",
                Map.of("query", filter(workspace, document, generation, version, null))));
    if (result.path("_shards").path("failed").asInt() != 0 || !result.has("count"))
      throw unavailable();
    return result.path("count").asInt() == expected;
  }

  /**
   * write Elasticsearch索引 对应的数据。
   *
   * <p>调用JSON 映射器的 writeValueAsString 方法取得处理结果。
   *
   * @param workspace 要访问的工作区；用于限制查询或写入范围
   * @param document 待处理的文档或文档标识
   * @param generation 索引或存储对象的代次标识
   * @param version 待校验或写入的版本
   * @param chunks 参与本次处理的文本块集合
   * @param vectors 参与本次处理的vectors集合
   */
  public void write(
      String workspace,
      String document,
      String generation,
      String version,
      List<Chunk> chunks,
      List<float[]> vectors) {
    if (chunks.size() != vectors.size()) throw invalidEmbedding();
    var lines = new StringBuilder();
    try {
      for (int i = 0; i < chunks.size(); i++) {
        validateVector(vectors.get(i));
        var chunk = chunks.get(i);
        var key =
            workspace + ":" + document + ":" + generation + ":" + DigestUtils.sha256Hex(chunk.id());
        lines.append(json.writeValueAsString(Map.of("index", Map.of("_id", key)))).append('\n');
        var value = new LinkedHashMap<String, Object>();
        value.put("workspace_id", workspace);
        value.put("document_id", document);
        value.put("generation", generation);
        value.put("index_version", version);
        value.put("chunk_id", chunk.id());
        value.put("page", chunk.page());
        value.put("start", chunk.start());
        value.put("end", chunk.end());
        value.put("text", chunk.text());
        value.put("vector", vectors.get(i));
        lines.append(json.writeValueAsString(value)).append('\n');
      }
    } catch (IOException e) {
      throw unavailable();
    }
    var result =
        successful(
            request(
                "POST",
                "/" + settings.alias() + "/_bulk?require_alias=true",
                lines.toString(),
                "application/x-ndjson"));
    if (!result.has("errors")
        || result.path("errors").asBoolean()
        || !result.path("items").isArray()
        || result.path("items").size() != chunks.size()) throw indexFailed();
    for (var item : result.path("items")) {
      int status = item.path("index").path("status").asInt();
      if (status < 200 || status >= 300 || item.path("index").has("error")) throw indexFailed();
    }
  }

  /**
   * 处理 Elasticsearch索引 中的 refresh 操作。
   */
  public void refresh() {
    var result = successful(request("POST", "/" + settings.alias() + "/_refresh", null));
    if (result.path("_shards").path("failed").asInt() != 0) throw indexFailed();
  }

  /**
   * 在相同空间、文档、代次、版本及片段范围内计算关键词和向量两路排名。
   *
   * @param workspace 要访问的工作区；用于限制查询或写入范围
   * @param document 待处理的文档或文档标识
   * @param generation 索引或存储对象的代次标识
   * @param version 待校验或写入的版本
   * @param question 传入的 String 类型参数 question
   * @param vector 本次处理使用的向量
   * @param allowed 参与本次处理的allowed集合
   * @return 按当前筛选或转换规则得到的 List&lt;List&lt;String&gt;&gt;
   */
  public List<List<String>> ranks(
      String workspace,
      String document,
      String generation,
      String version,
      String question,
      float[] vector,
      List<Chunk> allowed) {
    validateVector(vector);
    // 关键词和向量检索共用空间、文档、索引代次等筛选条件，结果再交给融合层。
    var filter =
        filter(workspace, document, generation, version, allowed.stream().map(Chunk::id).toList());
    var lexical =
        Map.of(
            "size",
            20,
            "_source",
            List.of("chunk_id"),
            "track_total_hits",
            false,
            "query",
            Map.of(
                "bool",
                Map.of(
                    "filter",
                    List.of(filter),
                    "must",
                    List.of(Map.of("match", Map.of("text", question))))));
    var semantic =
        Map.of(
            "size",
            20,
            "_source",
            List.of("chunk_id"),
            "track_total_hits",
            false,
            "knn",
            Map.of(
                "field",
                "vector",
                "query_vector",
                vector,
                "k",
                20,
                "num_candidates",
                100,
                "filter",
                filter));
    var output = new ArrayList<List<String>>();
    for (var query : List.of(lexical, semantic)) {
      var result = successful(request("POST", "/" + settings.alias() + "/_search", query));
      if (result.path("timed_out").asBoolean()
          || result.path("_shards").path("failed").asInt() != 0
          || !result.path("hits").path("hits").isArray()) throw unavailable();
      var ids = new ArrayList<String>();
      for (var hit : result.path("hits").path("hits")) {
        String id = hit.path("_source").path("chunk_id").asText();
        if (!ids.contains(id)) ids.add(id);
      }
      output.add(ids);
    }
    return output;
  }

  /**
   * 承载 代次 的结构化数据，字段由构造参数定义。
   */
  public record Generation(String workspace, String document, String generation) {}

  /**
   * 承载 代次页面 的结构化数据，字段由构造参数定义。
   */
  public record GenerationPage(List<Generation> items, Map<String, String> after) {}

  /**
   * 按空间、文档和代次分组分页，返回本页结果和下一页游标。
   *
   * @param after 参与本次处理的之后集合
   * @param limit 本次操作允许的上限
   * @return 本次操作得到的 GenerationPage
   */
  public GenerationPage generations(Map<String, String> after, int limit) {
    if (limit < 1 || limit > 128)
      throw new IllegalArgumentException("Invalid generation scan limit");
    if (!exists()) return new GenerationPage(List.of(), Map.of());
    var composite = new LinkedHashMap<String, Object>();
    composite.put("size", limit);
    composite.put(
        "sources",
        List.of(
            Map.of("workspace", Map.of("terms", Map.of("field", "workspace_id"))),
            Map.of("document", Map.of("terms", Map.of("field", "document_id"))),
            Map.of("generation", Map.of("terms", Map.of("field", "generation")))));
    if (!after.isEmpty()) composite.put("after", generationKey(json.valueToTree(after)));
    var result =
        successful(
            request(
                "POST",
                "/" + settings.alias() + "/_search",
                Map.of(
                    "size",
                    0,
                    "track_total_hits",
                    false,
                    "aggs",
                    Map.of("generations", Map.of("composite", composite)))));
    var aggregation = result.path("aggregations").path("generations");
    if (result.path("timed_out").asBoolean()
        || result.path("_shards").path("failed").asInt() != 0
        || !aggregation.path("buckets").isArray()
        || aggregation.path("buckets").size() > limit) throw unavailable();
    var items = new ArrayList<Generation>();
    for (var bucket : aggregation.path("buckets")) {
      var key = generationKey(bucket.path("key"));
      items.add(new Generation(key.get("workspace"), key.get("document"), key.get("generation")));
    }
    var next =
        aggregation.has("after_key")
            ? generationKey(aggregation.path("after_key"))
            : Map.<String, String>of();
    if (!items.isEmpty() && (next.isEmpty() || next.equals(after))) throw unavailable();
    return new GenerationPage(List.copyOf(items), next);
  }

  /**
   * 代次键。
   *
   * @param key 本次处理使用的键
   * @return 按当前筛选或转换规则得到的 Map&lt;String, String&gt;
   */
  private Map<String, String> generationKey(JsonNode key) {
    if (!key.isObject() || key.size() != 3) throw unavailable();
    var result = new LinkedHashMap<String, String>();
    for (String name : List.of("workspace", "document", "generation")) {
      if (!key.path(name).isTextual() || !Identifiers.isUuid(key.path(name).asText()))
        throw unavailable();
      result.put(name, key.path(name).asText());
    }
    return Map.copyOf(result);
  }

  /**
   * delete。
   *
   * @param workspace 要访问的工作区；用于限制查询或写入范围
   * @param document 待处理的文档或文档标识
   * @param generation 索引或存储对象的代次标识
   */
  public void delete(String workspace, String document, String generation) {
    if (!exists()) return;
    var result =
        successful(
            request(
                "POST",
                "/" + settings.alias() + "/_delete_by_query?refresh=true",
                Map.of("query", filter(workspace, document, generation, null, null))));
    if (result.path("timed_out").asBoolean()
        || result.path("version_conflicts").asInt() != 0
        || !result.path("failures").isArray()
        || !result.path("failures").isEmpty()) throw indexFailed();
  }

  /**
   * 限定工作区、文档以及可选的索引代次、版本和证据编号。
   *
   * @param workspace 要访问的工作区；用于限制查询或写入范围
   * @param document 待处理的文档或文档标识
   * @param generation 索引或存储对象的代次标识
   * @param version 待校验或写入的版本
   * @param chunks 参与本次处理的文本块集合
   * @return 按当前筛选或转换规则得到的 Map&lt;String, Object&gt;
   */
  private Map<String, Object> filter(
      String workspace, String document, String generation, String version, List<String> chunks) {
    Identifiers.requireUuid(workspace);
    Identifiers.requireUuid(document);
    var terms = new ArrayList<Object>();
    terms.add(Map.of("term", Map.of("workspace_id", workspace)));
    terms.add(Map.of("term", Map.of("document_id", document)));
    if (generation != null) {
      Identifiers.requireUuid(generation);
      terms.add(Map.of("term", Map.of("generation", generation)));
    }
    if (version != null) terms.add(Map.of("term", Map.of("index_version", version)));
    if (chunks != null) terms.add(Map.of("terms", Map.of("chunk_id", chunks)));
    return Map.of("bool", Map.of("filter", terms));
  }

  /**
   * 确认维度正确，向量不含非有限值且模长不为零。
   *
   * @param vector 本次处理使用的向量
   */
  public static void validateVector(float[] vector) {
    if (vector == null || vector.length != 1024) throw invalidEmbedding();
    double norm = 0;
    for (float value : vector) {
      if (!Float.isFinite(value)) throw invalidEmbedding();
      norm += (double) value * value;
    }
    if (norm == 0) throw invalidEmbedding();
  }

  /**
   * 无效向量表示。
   *
   * @return 本次操作得到的 ApiException
   */
  private static ApiException invalidEmbedding() {
    return new ApiException(503, "AI_EMBEDDING_INVALID", "嵌入向量格式不正确");
  }

  /**
   * 计算或读取unavailable，供本类的调用方使用。
   *
   * @return 本次操作得到的 ApiException
   */
  private ApiException unavailable() {
    return new ApiException(503, "SEARCH_UNAVAILABLE", "检索服务暂不可用，请稍后重试");
  }

  /**
   * 索引Failed。
   *
   * @return 本次操作得到的 ApiException
   */
  private ApiException indexFailed() {
    return new ApiException(503, "SEARCH_INDEX_FAILED", "文档索引写入失败，请稍后重试");
  }
}
