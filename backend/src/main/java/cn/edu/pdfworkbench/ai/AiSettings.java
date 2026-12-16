package cn.edu.pdfworkbench.ai;

import java.nio.file.Path;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 集中配置模型服务与数据目录，通过向量模型和维度区分索引版本。
 */
@Component
public record AiSettings(
    @Value("${ai.data-directory:${user.home}/.pdf-workbench}") String dataDirectory,
    @Value("${ai.api-key:}") String apiKey,
    @Value("${ai.base-url:https://dashscope.aliyuncs.com/compatible-mode}") String baseUrl,
    @Value(
            "${ai.rerank-url:https://dashscope.aliyuncs.com/api/v1/services/rerank/text-rerank/text-rerank}")
        String rerankUrl,
    @Value("${ai.chat-model:qwen-plus}") String chatModel,
    @Value("${ai.embedding-model:text-embedding-v3}") String embeddingModel,
    @Value("${ai.rerank-model:gte-rerank-v2}") String rerankModel) {
  /**
   * 计算或读取root，供本类的调用方使用。
   *
   * @return 本次操作得到的 Path
   */
  public Path root() {
    return Path.of(dataDirectory).toAbsolutePath().normalize();
  }

  /**
   * 计算或读取configured，供本类的调用方使用。
   *
   * @return 布尔判断结果；true 表示当前条件成立
   */
  public boolean configured() {
    return apiKey != null && !apiKey.isBlank();
  }

  /**
   * 用分词方案、向量模型和维度标识版本，避免误用不兼容的索引。
   *
   * @return 本次操作得到的 String
   */
  public String indexVersion() {
    return "pdf-v2-es-cjk-" + embeddingModel + "-1024";
  }

  /**
   * 生成便于日志或调试阅读的文本表示。
   *
   * @return 本次操作得到的 String
   */
  @Override
  public String toString() {
    return "AiSettings[chatModel=" + chatModel + ", configured=" + configured() + "]";
  }
}
