package cn.edu.pdfworkbench.ai;

import cn.edu.pdfworkbench.exception.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.function.Consumer;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.document.MetadataMode;
import org.springframework.ai.openai.*;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.client.reactive.JdkClientHttpConnector;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** 官方模型适配器处理对话与向量协议，排序接口单独调用百炼服务。 */
@Component
public class AiModelClient {
  private final AiSettings settings;
  private final ObjectMapper json;
  private final HttpClient http =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
  private volatile OpenAiApi api;

  /**
   * 构造 AiModelClient，保存该组件运行时使用的依赖或初始参数。
   *
   * @param settings 当前组件的配置对象
   * @param json 用于对象与 JSON 相互转换的映射器
   */
  public AiModelClient(AiSettings settings, ObjectMapper json) {
    this.settings = settings;
    this.json = json;
  }

  /**
   * requireConfigured。
   */
  public void requireConfigured() {
    if (!settings.configured()) throw new ApiException(503, "AI_NOT_CONFIGURED", "尚未配置 AI 模型密钥");
  }

  /**
   * 处理 智能阅读模型Client 中的 API 操作。
   *
   * @return 本次操作得到的 OpenAiApi
   */
  private synchronized OpenAiApi api() {
    requireConfigured();
    if (api == null) {
      var factory = new JdkClientHttpRequestFactory(http);
      factory.setReadTimeout(Duration.ofSeconds(90));
      api =
          OpenAiApi.builder()
              .baseUrl(settings.baseUrl())
              .apiKey(settings.apiKey())
              .restClientBuilder(RestClient.builder().requestFactory(factory))
              .build();
    }
    return api;
  }

  /**
   * 为原文片段或检索问题请求向量；线程中断时不继续调用。
   *
   * @param texts 参与本次处理的texts集合
   * @return 按当前筛选或转换规则得到的 List&lt;float[]&gt;
   */
  public List<float[]> embed(List<String> texts) {
    if (Thread.currentThread().isInterrupted())
      throw new java.util.concurrent.CancellationException();
    try {
      return new OpenAiEmbeddingModel(
              api(),
              MetadataMode.NONE,
              OpenAiEmbeddingOptions.builder()
                  .model(settings.embeddingModel())
                  .dimensions(1024)
                  .build(),
              RetryTemplate.builder().maxAttempts(1).build())
          .embed(texts);
    } catch (RuntimeException e) {
      throw modelError(e);
    }
  }

  /**
   * 逐段交付模型输出，分别限制相邻响应间隔和整次生成时长。
   *
   * @param system 传入的 String 类型参数 system
   * @param user 传入的 String 类型参数 user
   * @param consumer 由本方法按约定调用的消费者回调
   */
  public void stream(String system, String user, Consumer<String> consumer) {
    var transport = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
    try {
      var streamApi =
          api()
              .mutate()
              .webClientBuilder(
                  WebClient.builder().clientConnector(new JdkClientHttpConnector(transport)))
              .build();
      var model =
          OpenAiChatModel.builder()
              .openAiApi(streamApi)
              .defaultOptions(
                  OpenAiChatOptions.builder()
                      .model(settings.chatModel())
                      .temperature(0.2)
                      .maxTokens(4000)
                      .build())
              .retryTemplate(RetryTemplate.builder().maxAttempts(1).build())
              .build();
      // 流式请求同时限制等待下一段输出的时长，以及整次生成的总时长。
      model.stream(new Prompt(List.of(new SystemMessage(system), new UserMessage(user))))
          .timeout(Duration.ofSeconds(90))
          .doOnNext(response -> {
            if (response.getResult() != null && response.getResult().getOutput().getText() != null)
              consumer.accept(response.getResult().getOutput().getText());
          })
          .blockLast(Duration.ofMinutes(8));
    } catch (RuntimeException e) {
      throw modelError(e);
    } finally {
      // The framework caches the JDK response body; cancellation alone can leave it draining.
      transport.shutdownNow();
    }
  }

  /**
   * 聚合流式输出为完整文本，超过字符限额时中断。
   *
   * @param system 传入的 String 类型参数 system
   * @param user 传入的 String 类型参数 user
   * @return 本次操作得到的 String
   */
  public String complete(String system, String user) {
    var out = new StringBuilder();
    stream(
        system,
        user,
        s -> {
          if (out.length() + s.length() > 20000)
            throw new ApiException(413, "AI_OUTPUT_LIMIT", "模型输出超过限制");
          out.append(s);
        });
    return out.toString();
  }

  /**
   * 重排证据候选并核对响应下标，返回候选位置而不是模型生成的正文。
   *
   * @param query 本次处理使用的查询
   * @param documents 参与本次处理的文档集合
   * @return 按当前筛选或转换规则得到的 List&lt;Integer&gt;
   */
  public List<Integer> rerank(String query, List<String> documents) {
    requireConfigured();
    if (documents.isEmpty()) return List.of();
    try {
      var body =
          Map.of(
              "model",
              settings.rerankModel(),
              "input",
              Map.of("query", query, "documents", documents),
              "parameters",
              Map.of("top_n", Math.min(8, documents.size()), "return_documents", false));
      var request =
          HttpRequest.newBuilder(URI.create(settings.rerankUrl()))
              .timeout(Duration.ofSeconds(90))
              .header("Authorization", "Bearer " + settings.apiKey())
              .header("Content-Type", "application/json")
              .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
              .build();
      var response = http.send(request, HttpResponse.BodyHandlers.ofString());
      if (response.statusCode() != 200)
        throw new ApiException(502, "AI_PROVIDER_ERROR", "重排序服务请求失败，请检查模型权限或稍后重试");
      var results = json.readTree(response.body()).path("output").path("results");
      if (!results.isArray()) throw new IllegalStateException("Invalid rerank response");
      var indexes = new ArrayList<Integer>();
      for (var result : results) {
        int i = result.path("index").asInt(-1);
        if (i < 0 || i >= documents.size() || indexes.contains(i))
          throw new IllegalStateException("Invalid rerank index");
        indexes.add(i);
      }
      return indexes;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new java.util.concurrent.CancellationException();
    } catch (Exception e) {
      throw modelError(e);
    }
  }

  /**
   * 模型错误。
   *
   * @param e 捕获到的异常实例
   * @return 本次操作得到的 RuntimeException
   */
  private RuntimeException modelError(Exception e) {
    if (e instanceof ApiException a) return a;
    if (Thread.currentThread().isInterrupted())
      return new java.util.concurrent.CancellationException();
    return new ApiException(502, "AI_PROVIDER_ERROR", "模型调用失败，请检查网络、密钥、额度和模型权限后重试");
  }
}
