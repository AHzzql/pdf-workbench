package cn.edu.pdfworkbench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;

/**
 * 覆盖 Application 的预期行为、边界与失败分支。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
@Tag("compose")
class ApplicationTest {
  static final TestServices SERVICES = new TestServices();

  /**
   * properties，供相关断言复用。
   *
   * @param r 传入的 org.springframework.test.context.DynamicPropertyRegistry 类型参数 r
   */
  @org.springframework.test.context.DynamicPropertySource
  static void properties(org.springframework.test.context.DynamicPropertyRegistry r) { SERVICES.register(r); }

  /**
   * 关闭Services，供相关断言复用。
   */
  @org.junit.jupiter.api.AfterAll
  static void closeServices() { SERVICES.close(); }

  @Autowired private TestRestTemplate client;

  /**
   * 验证「serves打开API来自RunningServer」场景的行为与断言。
   */
  @Test
  void servesOpenApiFromRunningServer() {
    var response = client.getForEntity("/v3/api-docs", String.class);
    assertEquals(200, response.getStatusCode().value());
    assertTrue(response.getBody().contains("\"openapi\""));
  }
}
