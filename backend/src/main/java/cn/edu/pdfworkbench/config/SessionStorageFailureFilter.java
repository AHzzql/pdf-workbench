package cn.edu.pdfworkbench.config;

import cn.edu.pdfworkbench.exception.ApiExceptionHandler.ErrorBody;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.session.web.http.SessionRepositoryFilter;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 封装 会话存储失败筛选条件 的状态与操作，供所属模块复用。
 */
@Component
@Order(SessionRepositoryFilter.DEFAULT_ORDER - 1)
public class SessionStorageFailureFilter extends OncePerRequestFilter {
  private final ObjectMapper json;

  /**
   * 构造 SessionStorageFailureFilter，保存该组件运行时使用的依赖或初始参数。
   *
   * @param json 用于对象与 JSON 相互转换的映射器
   */
  public SessionStorageFailureFilter(ObjectMapper json) {
    this.json = json;
  }

  /**
   * 执行筛选条件Internal。
   *
   * @param request 调用方提交的请求及输入参数
   * @param response 当前 HTTP 响应，用于写回结果
   * @param chain 下一个过滤器或最终接口处理器
   * @throws ServletException 后续过滤器或请求处理器执行失败
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    try {
      chain.doFilter(request, response);
    } catch (DataAccessException e) {
      if (response.isCommitted()) throw e;
      response.reset();
      response.setHeader("Cache-Control", "no-store");
      new ErrorBody(503, "SESSION_STORAGE_UNAVAILABLE", "会话服务暂不可用，请稍后重试").writeTo(response, json);
    }
  }
}
