package cn.edu.pdfworkbench;

import static org.junit.jupiter.api.Assertions.*;

import cn.edu.pdfworkbench.config.SessionStorageFailureFilter;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.mock.web.*;

/**
 * 覆盖 会话存储失败筛选条件 的预期行为、边界与失败分支。
 */
class SessionStorageFailureFilterTest {
  /**
   * 验证「unavailable会话Store返回StableNonCacheable错误不依赖CauseDetails」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test
  void unavailableSessionStoreReturnsStableNonCacheableErrorWithoutCauseDetails() throws Exception {
    var filter = new SessionStorageFailureFilter(new ObjectMapper());
    var response = new MockHttpServletResponse();
    filter.doFilter(new MockHttpServletRequest(), response, (request, result) -> {
      throw new RedisConnectionFailureException("internal-fixture-detail");
    });
    assertEquals(503, response.getStatus());
    assertEquals("no-store", response.getHeader("Cache-Control"));
    assertTrue(response.getContentAsString().contains("SESSION_STORAGE_UNAVAILABLE"));
    assertFalse(response.getContentAsString().contains("internal-fixture-detail"));
  }

  /**
   * 验证「committed流是不RewrittenAsJSON」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test
  void committedStreamIsNotRewrittenAsJson() throws Exception {
    var response = new MockHttpServletResponse();
    response.getWriter().write("data: fixture\n\n");
    response.flushBuffer();
    var filter = new SessionStorageFailureFilter(new ObjectMapper());
    assertThrows(RedisConnectionFailureException.class, () -> filter.doFilter(new MockHttpServletRequest(), response,
        (request, result) -> { throw new RedisConnectionFailureException("fixture"); }));
    assertEquals("data: fixture\n\n", response.getContentAsString());
  }
}
