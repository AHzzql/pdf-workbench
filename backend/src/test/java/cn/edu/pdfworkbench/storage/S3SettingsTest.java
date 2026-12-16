package cn.edu.pdfworkbench.storage;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * 覆盖 S3配置 的预期行为、边界与失败分支。
 */
class S3SettingsTest {
  /**
   * 验证「composeInternal对象Store允许HTTP」场景的行为与断言。
   */
  @Test
  void composeInternalObjectStoreAllowsHttp() {
    assertDoesNotThrow(() -> settings("http://objects:8333"));
  }

  /**
   * 验证「externalHTTP对象Store是Rejected」场景的行为与断言。
   */
  @Test
  void externalHttpObjectStoreIsRejected() {
    assertThrows(IllegalArgumentException.class, () -> settings("http://example.com:8333"));
    assertThrows(IllegalArgumentException.class, () -> settings("http://objects.example.com:8333"));
  }

  /**
   * 验证「remoteHttps对象StoreRemainsValid」场景的行为与断言。
   */
  @Test
  void remoteHttpsObjectStoreRemainsValid() {
    assertDoesNotThrow(() -> settings("https://s3.example.com"));
  }

  /**
   * 配置，供相关断言复用。
   *
   * @param endpoint 传入的 String 类型参数 endpoint
   * @return 本次操作得到的 S3Settings
   */
  private static S3Settings settings(String endpoint) {
    return new S3Settings(endpoint, "us-east-1", "pdf-workbench-private",
        "test-access", "test-secret");
  }
}
