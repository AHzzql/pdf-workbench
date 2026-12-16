package cn.edu.pdfworkbench.ai;

import static cn.edu.pdfworkbench.ai.AiTypes.*;

import cn.edu.pdfworkbench.exception.ApiException;
import java.io.IOException;
import java.util.*;
import java.util.function.Consumer;
import org.springframework.stereotype.Service;

/**
 * 分代构建索引，在指定原文范围内融合关键词检索和向量检索。
 */
@Service
public class AiRetrieval {
  private final AiRepository repository;
  private final AiModelClient models;
  private final AiSettings settings;
  private final ElasticsearchIndex index;

  /**
   * 构造 AiRetrieval，保存该组件运行时使用的依赖或初始参数。
   *
   * @param repository 本组件使用的数据仓储
   * @param models 传入的 AiModelClient 类型参数 models
   * @param settings 当前组件的配置对象
   * @param index 目标索引或元素位置
   */
  public AiRetrieval(
      AiRepository repository,
      AiModelClient models,
      AiSettings settings,
      ElasticsearchIndex index) {
    this.repository = repository;
    this.models = models;
    this.settings = settings;
    this.index = index;
  }

  /**
   * 核对文档状态、索引版本和已发布代次的片段数量。
   *
   * @param id 当前资源的唯一标识
   * @param chunks 本次处理使用的文本块
   * @return 布尔判断结果；true 表示当前条件成立
   */
  public boolean ready(String id, int chunks) {
    var document = repository.document(id);
    return document.status().equals("READY")
        && document.version().equals(settings.indexVersion())
        && index.ready(
            repository.owner(),
            id,
            repository.indexGeneration(id),
            settings.indexVersion(),
            chunks);
  }

  /**
   * 用同一个令牌标记租约和索引代次，分批写入后刷新并按片段数验收，再发布。
   *
   * @param id 当前资源的唯一标识
   * @param chunks 参与本次处理的文本块集合
   * @param progress 由本方法按约定调用的progress回调
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public void index(String id, List<Chunk> chunks, Consumer<String> progress) throws IOException {
    index(
        id,
        chunks,
        progress,
        token -> repository.completeIndex(id, token, settings.indexVersion()));
  }

  /**
   * 用同一个令牌标记租约和索引代次，分批写入后刷新并按片段数验收，再发布。
   *
   * @param id 当前资源的唯一标识
   * @param chunks 参与本次处理的文本块集合
   * @param progress 由本方法按约定调用的progress回调
   * @param publish 由本方法按约定调用的发布回调
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public void index(
      String id,
      List<Chunk> chunks,
      Consumer<String> progress,
      java.util.function.Function<String, Boolean> publish)
      throws IOException {
    // 令牌同时标识本次构建的租约和索引代次；分批写入、刷新并核对数量后才发布给检索。
    String token = UUID.randomUUID().toString();
    boolean complete = false;
    try {
      if (!repository.claimIndex(id, token))
        throw new ApiException(409, "INDEX_BUSY", "文档索引正在构建或清理");
      index.ensureIndex();
      for (int start = 0; start < chunks.size(); start += 8) {
        renew(id, token);
        var batch = chunks.subList(start, Math.min(start + 8, chunks.size()));
        var vectors = models.embed(batch.stream().map(Chunk::text).toList());
        renew(id, token);
        index.write(repository.owner(), id, token, settings.indexVersion(), batch, vectors);
        progress.accept("建立检索索引 " + Math.min(start + 8, chunks.size()) + " / " + chunks.size());
      }
      renew(id, token);
      index.refresh();
      if (!index.ready(repository.owner(), id, token, settings.indexVersion(), chunks.size()))
        throw new ApiException(503, "SEARCH_INDEX_FAILED", "文档索引不完整，请稍后重试");
      if (!publish.apply(token)) throw lostLease();
      complete = true;
    } finally {
      cleanup(id, token, complete);
    }
  }

  /**
   * 释放本次构建租约，尝试删除未发布索引，并恢复线程的中断标记。
   *
   * @param id 当前资源的唯一标识
   * @param token 代表本次执行或构建的令牌
   * @param complete 是否启用「complete」所对应的行为
   */
  private void cleanup(String id, String token, boolean complete) {
    // JDBC on a virtual thread can close its connection on interruption; release using a fresh
    // connection.
    boolean interrupted = Thread.interrupted();
    try {
      try {
        repository.releaseIndex(id, token);
      } catch (org.springframework.dao.DataAccessException e) {
        if (!Thread.interrupted()) throw e;
        interrupted = true;
        repository.releaseIndex(id, token);
      }
      if (!complete) {
        try {
          index.delete(repository.owner(), id, token);
        } catch (RuntimeException e) {
          /* 未发布代次不参与查询；清理失败时保留数据。 */
        }
      }
    } finally {
      if (interrupted) Thread.currentThread().interrupt();
    }
  }

  /**
   * 检查中断和访问权后再续租，续租失败即停止后续写入。
   *
   * @param id 当前资源的唯一标识
   * @param token 代表本次执行或构建的令牌
   */
  private void renew(String id, String token) {
    if (Thread.currentThread().isInterrupted() || !repository.access().getAsBoolean())
      throw new java.util.concurrent.CancellationException();
    if (!repository.renewIndex(id, token)) throw lostLease();
  }

  /**
   * lost租约。
   *
   * @return 本次操作得到的 ApiException
   */
  private ApiException lostLease() {
    return new ApiException(409, "INDEX_LEASE_LOST", "索引构建执行权已失效");
  }

  /**
   * 移除所属工作区文档的检索代次，不直接删除原 PDF。
   *
   * @param id 当前资源的唯一标识
   */
  public void delete(String id) {
    index.delete(repository.owner(), id, null);
  }

  /**
   * 在允许的片段中融合关键词与向量排名，取前 30 个候选重排后返回原文。
   *
   * @param documentId 文档唯一标识
   * @param question 传入的 String 类型参数 question
   * @param allowed 参与本次处理的allowed集合
   * @return 按当前筛选或转换规则得到的 List&lt;Chunk&gt;
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public List<Chunk> search(String documentId, String question, List<Chunk> allowed)
      throws IOException {
    var document = repository.document(documentId);
    document.requireReadable();
    if (allowed.isEmpty()) return List.of();
    String generation = repository.indexGeneration(documentId);
    if (generation == null
        || !document.status().equals("READY")
        || !document.version().equals(settings.indexVersion()))
      throw new ApiException(409, "INDEX_NOT_READY", "文档索引尚未就绪");
    var vectors = models.embed(List.of(question));
    if (vectors.size() != 1) throw new ApiException(503, "AI_EMBEDDING_INVALID", "嵌入向量格式不正确");
    var ranks = new HashMap<String, Double>();
    var byId = new HashMap<String, Chunk>();
    allowed.forEach(c -> byId.put(c.id(), c));
    for (var route :
        index.ranks(
            repository.owner(),
            documentId,
            generation,
            settings.indexVersion(),
            question,
            vectors.getFirst(),
            allowed))
      for (int i = 0; i < route.size(); i++) {
        String id = route.get(i);
        if (!byId.containsKey(id))
          throw new ApiException(503, "SEARCH_RESULT_INVALID", "检索结果范围不正确");
        // 倒数排名融合（RRF）只累加各路名次贡献，不直接比较不同检索器的原始分数。
        ranks.merge(id, 1.0 / (60 + i + 1), Double::sum);
      }
    // 取融合排名靠前的分块重排，再按返回的下标取回带页码和坐标的原始证据。
    var candidates =
        ranks.entrySet().stream()
            .sorted(
                Map.Entry.<String, Double>comparingByValue()
                    .reversed()
                    .thenComparing(Map.Entry::getKey))
            .limit(30)
            .map(e -> byId.get(e.getKey()))
            .toList();
    return models.rerank(question, candidates.stream().map(Chunk::text).toList()).stream()
        .map(candidates::get)
        .toList();
  }
}
