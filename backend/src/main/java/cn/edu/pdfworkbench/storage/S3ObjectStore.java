package cn.edu.pdfworkbench.storage;

import cn.edu.pdfworkbench.exception.ApiException;
import java.io.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.Semaphore;
import org.apache.commons.codec.digest.DigestUtils;
import software.amazon.awssdk.auth.credentials.*;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.retries.StandardRetryStrategy;
import software.amazon.awssdk.services.s3.*;
import software.amazon.awssdk.services.s3.model.*;

/** 私有文件传输；对象所有权和发布状态由 PostgreSQL 清单约束。 */
public final class S3ObjectStore implements AutoCloseable {
  /**
   * 定义生成、索引和清理任务以及各自使用的消息路由。
   */
  public enum Kind {
    PDF("source.pdf", "application/pdf", 50L * 1024 * 1024),
    CONTENT("content.json", "application/json", 32L * 1024 * 1024);

    final String filename;
    final String contentType;
    final long limit;

    /**
     * 构造 Kind，保存该组件运行时使用的依赖或初始参数。
     *
     * @param filename 传入的 String 类型参数 filename
     * @param contentType 本次处理使用的内容Type
     * @param limit 本次操作允许的上限
     */
    Kind(String filename, String contentType, long limit) {
      this.filename = filename;
      this.contentType = contentType;
      this.limit = limit;
    }
  }

  /**
   * 承载 键 的结构化数据，字段由构造参数定义。
   */
  public record Key(String workspace, String document, String generation, Kind kind) {
    /**
     * 构造 Key，保存该组件运行时使用的依赖或初始参数。
     *
     * @param workspace 要访问的工作区；用于限制查询或写入范围
     * @param document 待处理的文档或文档标识
     * @param generation 索引或存储对象的代次标识
     * @param kind 传入的 Kind 类型参数 kind
     */
    public Key {
      for (var value : new String[] {workspace, document, generation})
        if (!cn.edu.pdfworkbench.util.Identifiers.isUuid(value))
          throw new IllegalArgumentException("Invalid object identity");
      Objects.requireNonNull(kind);
    }

    /**
     * 计算或读取路径，供本类的调用方使用。
     *
     * @return 本次操作得到的 String
     */
    public String path() {
      return "v1/workspaces/"
          + workspace
          + "/documents/"
          + document
          + "/"
          + generation
          + "/"
          + kind.filename;
    }
  }

  /**
   * 承载 对象Ref 的结构化数据，字段由构造参数定义。
   */
  public record ObjectRef(Key key, long bytes, String sha256) {
    /**
     * 构造 ObjectRef，保存该组件运行时使用的依赖或初始参数。
     *
     * @param key 本次处理使用的键
     * @param bytes 实际输入的原始字节
     * @param sha256 本次处理使用的摘要256
     */
    public ObjectRef {
      Objects.requireNonNull(key);
      if (bytes < 1 || bytes > key.kind.limit || sha256 == null || !sha256.matches("[a-f0-9]{64}"))
        throw new IllegalArgumentException("Invalid object manifest");
    }
  }

  private final S3Client client;
  private final String bucket;
  private final Semaphore transfers = new Semaphore(4);

  /**
   * 构造 S3ObjectStore，保存该组件运行时使用的依赖或初始参数。
   *
   * @param settings 当前组件的配置对象
   */
  public S3ObjectStore(S3Settings settings) {
    this.client = client(settings);
    this.bucket = settings.bucket();
  }

  /**
   * 读取当前对象中保存的存储桶。
   *
   * @return 本次操作得到的 String
   */
  public String bucket() {
    return bucket;
  }

  /**
   * 计算或读取client，供本类的调用方使用。
   *
   * @param settings 当前组件的配置对象
   * @return 本次操作得到的 S3Client
   */
  static S3Client client(S3Settings settings) {
    return S3Client.builder()
        .endpointOverride(java.net.URI.create(settings.endpoint()))
        .region(Region.of(settings.region()))
        .credentialsProvider(
            StaticCredentialsProvider.create(
                AwsBasicCredentials.create(settings.accessKey(), settings.secretKey())))
        .serviceConfiguration(
            S3Configuration.builder()
                .pathStyleAccessEnabled(true)
                .chunkedEncodingEnabled(false)
                .build())
        .httpClientBuilder(
            UrlConnectionHttpClient.builder()
                .connectionTimeout(Duration.ofSeconds(2))
                .socketTimeout(Duration.ofSeconds(5))
                .proxyConfiguration(
                    p -> p.useSystemPropertyValues(false).useEnvironmentVariablesValues(false)))
        .overrideConfiguration(c ->
            c.apiCallTimeout(Duration.ofSeconds(60))
                .apiCallAttemptTimeout(Duration.ofSeconds(30))
                .retryStrategy(StandardRetryStrategy.builder().maxAttempts(2).build()))
        .build();
  }

  /**
   * 处理 S3对象Store 中的 inspect 操作。
   *
   * @param key 本次处理使用的键
   * @param source 本次处理的源数据或路径
   * @return 本次操作得到的 ObjectRef
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public ObjectRef inspect(Key key, Path source) throws IOException {
    long size = Files.size(source);
    if (size < 1 || size > key.kind.limit)
      throw new ApiException(413, "OBJECT_SIZE_LIMIT", "文件大小超过存储限制");
    var digest = DigestUtils.getSha256Digest();
    try (var input = Files.newInputStream(source)) {
      byte[] buffer = new byte[8192];
      long total = 0;
      for (int n; (n = input.read(buffer)) != -1; ) {
        checkInterrupted();
        total += n;
        if (total > size) throw new IOException("Source changed during inspection");
        digest.update(buffer, 0, n);
      }
      if (total != size) throw new IOException("Source changed during inspection");
    }
    return new ObjectRef(key, size, HexFormat.of().formatHex(digest.digest()));
  }

  /**
   * 处理 S3对象Store 中的 put 操作。
   *
   * @param ref 传入的 ObjectRef 类型参数 ref
   * @param source 本次处理的源数据或路径
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public void put(ObjectRef ref, Path source) throws IOException {
    if (Files.size(source) != ref.bytes)
      throw new IOException("Source length differs from manifest");
    acquire();
    try {
      client.putObject(
          PutObjectRequest.builder()
              .bucket(bucket)
              .key(ref.key.path())
              .contentLength(ref.bytes)
              .contentType(ref.key.kind.contentType)
              .ifNoneMatch("*")
              .checksumSHA256(
                  Base64.getEncoder().encodeToString(HexFormat.of().parseHex(ref.sha256)))
              .build(),
          RequestBody.fromFile(source));
    } catch (S3Exception e) {
      if (e.statusCode() == 412 || e.statusCode() == 409)
        throw new ApiException(409, "OBJECT_EXISTS", "文件已存在，不能覆盖");
      throw unavailable();
    } catch (SdkException e) {
      checkInterrupted();
      throw unavailable();
    } finally {
      transfers.release();
    }
  }

  /** 目标文件须不存在；校验失败时只删除本次创建的部分副本。 */
  public void get(ObjectRef ref, Path destination) throws IOException {
    boolean created = false;
    boolean complete = false;
    try {
      try (var output =
          Files.newOutputStream(
              destination, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
        created = true;
        read(ref, output);
      }
      complete = true;
    } finally {
      if (created && !complete) Files.deleteIfExists(destination);
    }
  }

  // 回读校验与正常下载共用长度、摘要、超时和取消检查，不保留第二份文件。
  /**
   * verify。
   *
   * @param ref 传入的 ObjectRef 类型参数 ref
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  void verify(ObjectRef ref) throws IOException {
    read(ref, OutputStream.nullOutputStream());
  }

  /**
   * 读取内容。
   *
   * @param ref 传入的 ObjectRef 类型参数 ref
   * @return 本次操作得到的 byte[]
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public byte[] getContent(ObjectRef ref) throws IOException {
    if (ref.key.kind != Kind.CONTENT) throw new IllegalArgumentException("Content object required");
    var output = new ByteArrayOutputStream((int) Math.min(ref.bytes, 65536));
    read(ref, output);
    return output.toByteArray();
  }

  /**
   * 流式回读时分别核对声明长度、实际字节数和摘要，退出时释放传输名额。
   *
   * @param ref 传入的 ObjectRef 类型参数 ref
   * @param output 输出位置或输出流
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  private void read(ObjectRef ref, OutputStream output) throws IOException {
    acquire();
    ResponseInputStream<GetObjectResponse> input = null;
    boolean complete = false;
    try {
      input =
          client.getObject(GetObjectRequest.builder().bucket(bucket).key(ref.key.path()).build());
      // 先检查声明长度，再核对实际读取的字节数与摘要；长度相同并不保证内容一致。
      if (!Objects.equals(input.response().contentLength(), ref.bytes)) throw corrupt();
      long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
      var digest = DigestUtils.getSha256Digest();
      byte[] buffer = new byte[8192];
      long total = 0;
      for (int n; (n = input.read(buffer)) != -1; ) {
        checkInterrupted();
        if (System.nanoTime() > deadline) throw unavailable();
        total += n;
        if (total > ref.bytes) throw corrupt();
        digest.update(buffer, 0, n);
        output.write(buffer, 0, n);
      }
      if (total != ref.bytes || !HexFormat.of().formatHex(digest.digest()).equals(ref.sha256))
        throw corrupt();
      complete = true;
    } catch (S3Exception e) {
      if (e.statusCode() == 404) throw new ApiException(404, "OBJECT_MISSING", "持久文件不存在");
      throw unavailable();
    } catch (SdkException | IOException e) {
      checkInterrupted();
      throw unavailable();
    } finally {
      try {
        if (input != null) {
          if (!complete) input.abort();
          else input.close();
        }
      } finally {
        transfers.release();
      }
    }
  }

  /**
   * delete。
   *
   * @param key 本次处理使用的键
   */
  public void delete(Key key) {
    acquire();
    try {
      client.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(key.path()).build());
    } catch (SdkException e) {
      checkInterrupted();
      throw unavailable();
    } finally {
      transfers.release();
    }
  }

  /**
   * acquire。
   */
  private void acquire() {
    checkInterrupted();
    // 上传、下载和删除共用并发额度；额度用尽直接返回忙碌。
    if (!transfers.tryAcquire()) throw new ApiException(503, "OBJECT_STORE_BUSY", "文件传输繁忙，请稍后重试");
  }

  /**
   * 检查Interrupted。
   */
  private static void checkInterrupted() {
    if (Thread.currentThread().isInterrupted())
      throw new java.util.concurrent.CancellationException();
  }

  /**
   * 计算或读取unavailable，供本类的调用方使用。
   *
   * @return 本次操作得到的 ApiException
   */
  private static ApiException unavailable() {
    return new ApiException(503, "OBJECT_STORE_UNAVAILABLE", "文件存储暂不可用");
  }

  /**
   * 计算或读取corrupt，供本类的调用方使用。
   *
   * @return 本次操作得到的 ApiException
   */
  private static ApiException corrupt() {
    return new ApiException(502, "OBJECT_CORRUPT", "持久文件完整性校验失败");
  }

  /**
   * 关闭当前对象持有的资源，结束后不再继续使用该实例。
   */
  public void close() {
    client.close();
  }
}
