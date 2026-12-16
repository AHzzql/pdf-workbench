package cn.edu.pdfworkbench.storage;

import cn.edu.pdfworkbench.exception.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.util.*;
import java.util.function.Supplier;
import software.amazon.awssdk.services.s3.model.S3Exception;

/** 本机部署探针；随机对象标识与业务文档无关。 */
public final class ObjectStoreProbe {
  private static final byte[] SAMPLE =
      "private-storage-integrity-probe\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);

  /**
   * 应用入口，使用命令行参数选择当前进程的启动方式。
   *
   * @param args Java 进程收到的命令行参数
   */
  public static void main(String[] args) {
    if (args.length != 2 || !Set.of("write", "verify", "delete", "missing").contains(args[0])) {
      System.err.println("Usage: ObjectStoreProbe <write|verify|delete|missing> <probe-directory>");
      System.exit(2);
    }
    try {
      var settings = S3Settings.environment(System.getenv());
      var directory = Path.of(args[1]);
      switch (args[0]) {
        case "write" -> write(settings, directory);
        case "verify" -> verify(settings, directory);
        case "delete" -> delete(settings, directory);
        case "missing" -> missing(settings, directory);
        default -> throw new IllegalArgumentException();
      }
      System.out.println("PASS private object storage " + args[0]);
    } catch (Exception e) {
      System.err.println("OBJECT_STORAGE_PROBE_FAILED");
      System.exit(1);
    }
  }

  /**
   * write 对象StoreProbe 对应的数据。
   *
   * <p>调用存储层的 inspect 方法取得处理结果。
   *
   * @param settings 当前组件的配置对象
   * @param directory 用于读写本次文件的目录
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  static void write(S3Settings settings, Path directory) throws Exception {
    Files.createDirectories(directory);
    var key =
        new S3ObjectStore.Key(
            UUID.randomUUID().toString(),
            UUID.randomUUID().toString(),
            UUID.randomUUID().toString(),
            S3ObjectStore.Kind.CONTENT);
    var source = directory.resolve("sample.json");
    Files.write(source, SAMPLE, StandardOpenOption.CREATE_NEW);
    try (var store = new S3ObjectStore(settings)) {
      var ref = store.inspect(key, source);
      // 上传前留下清理标识，确认丢失仍可删除本次随机探针对象。
      new ObjectMapper().writeValue(directory.resolve("manifest.json").toFile(), ref);
      store.put(ref, source);
    }
  }

  /**
   * verify。
   *
   * <p>调用存储层的 getContent 方法取得处理结果。
   *
   * @param settings 当前组件的配置对象
   * @param directory 用于读写本次文件的目录
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  static void verify(S3Settings settings, Path directory) throws Exception {
    var ref = manifest(directory);
    try (var store = new S3ObjectStore(settings)) {
      if (!Arrays.equals(SAMPLE, store.getContent(ref)))
        throw new IllegalStateException("Probe content differs");
      try {
        store.put(ref, directory.resolve("sample.json"));
        throw new IllegalStateException("Conditional put overwrote an object");
      } catch (ApiException e) {
        if (e.status() != 409) throw e;
      }
      if (!Arrays.equals(SAMPLE, store.getContent(ref)))
        throw new IllegalStateException("Object was changed");
    }
    permissions(settings, ref.key());
  }

  /**
   * 处理 对象StoreProbe 中的 permissions 操作。
   *
   * @param settings 当前组件的配置对象
   * @param key 本次处理使用的键
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  static void permissions(S3Settings settings, S3ObjectStore.Key key) throws Exception {
    var request =
        java.net.http.HttpRequest.newBuilder(
                java.net.URI.create(
                    settings.endpoint() + "/" + settings.bucket() + "/" + key.path()))
            .timeout(java.time.Duration.ofSeconds(5))
            .GET()
            .build();
    try (var client = java.net.http.HttpClient.newHttpClient()) {
      if (client.send(request, java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode()
          != 403) throw new IllegalStateException("Anonymous object access was allowed");
    }
    try (var client = S3ObjectStore.client(settings)) {
      var other = "pdf-workbench-denied-" + UUID.randomUUID().toString().substring(0, 8);
      denied(() -> client.createBucket(b -> b.bucket(other)));
      denied(() -> client.getObject(b -> b.bucket(other).key(key.path())));
      denied(() -> client.putBucketPolicy(b -> b.bucket(settings.bucket()).policy("{")));
    }
    var invalid =
        new S3Settings(
            settings.endpoint(),
            settings.region(),
            settings.bucket(),
            settings.accessKey(),
            UUID.randomUUID().toString());
    try (var client = S3ObjectStore.client(invalid)) {
      denied(() -> client.headObject(b -> b.bucket(settings.bucket()).key(key.path())));
    }
  }

  /**
   * 处理 对象StoreProbe 中的 denied 操作。
   *
   * @param request 调用方提交的请求及输入参数
   */
  private static void denied(Supplier<?> request) {
    try {
      request.get();
    } catch (S3Exception e) {
      if (e.statusCode() == 403) return;
      throw e;
    }
    throw new IllegalStateException("Private storage permission was not enforced");
  }

  /**
   * delete。
   *
   * <p>调用存储层的 delete 方法取得处理结果。
   *
   * @param settings 当前组件的配置对象
   * @param directory 用于读写本次文件的目录
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  static void delete(S3Settings settings, Path directory) throws Exception {
    var ref = manifest(directory);
    try (var store = new S3ObjectStore(settings)) {
      store.delete(ref.key());
      store.delete(ref.key());
      try {
        store.getContent(ref);
        throw new IllegalStateException("Deleted object remains readable");
      } catch (ApiException e) {
        if (e.status() != 404) throw e;
      }
    }
  }

  /**
   * 计算或读取清单，供本类的调用方使用。
   *
   * @param directory 用于读写本次文件的目录
   * @return 本次操作得到的 S3ObjectStore.ObjectRef
   * @throws java.io.IOException 读取、写入或关闭输入输出资源失败
   */
  private static S3ObjectStore.ObjectRef manifest(Path directory) throws java.io.IOException {
    return new ObjectMapper()
        .readValue(directory.resolve("manifest.json").toFile(), S3ObjectStore.ObjectRef.class);
  }

  /**
   * 通过存储层的 getContent 方法处理缺少请求。
   *
   * @param settings 当前组件的配置对象
   * @param directory 用于读写本次文件的目录
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  private static void missing(S3Settings settings, Path directory) throws Exception {
    try (var store = new S3ObjectStore(settings)) {
      try {
        store.getContent(manifest(directory));
      } catch (ApiException e) {
        if (e.status() == 404) return;
        throw e;
      }
      throw new IllegalStateException("Object remains readable");
    }
  }
}
