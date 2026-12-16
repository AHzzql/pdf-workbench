package cn.edu.pdfworkbench.config;

import cn.edu.pdfworkbench.exception.ApiExceptionHandler.ErrorBody;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 在进入 PDF 接口前应用响应缓存、访问来源和参数位置约定。
 */
@Component
public class RequestPolicyFilter extends OncePerRequestFilter {
  private static final Set<String> HOSTS = Set.of("localhost", "127.0.0.1", "[::1]", "::1");
  private final ObjectMapper json;

  /**
   * 构造 RequestPolicyFilter，保存该组件运行时使用的依赖或初始参数。
   *
   * @param json 用于对象与 JSON 相互转换的映射器
   */
  public RequestPolicyFilter(ObjectMapper json) {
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
    if (request.getRequestURI().startsWith("/api/v1/pdf")) {
      response.setHeader("Cache-Control", "no-store");
      response.setHeader("X-Content-Type-Options", "nosniff");
      if (request.getRequestURI().startsWith("/api/v1/pdf/ai/")) {
        String origin = request.getHeader("Origin");
        boolean validOrigin =
            origin == null
                || origin.matches("http://(localhost|127\\.0\\.0\\.1):(5173|5182|8080|8082)");
        if (!validOrigin || !HOSTS.contains(request.getServerName())) {
          new ErrorBody(403, "ORIGIN_DENIED", "不允许此访问来源").writeTo(response, json);
          return;
        }
      }
      // PDF 接口约定参数放正文；不接受 URL 参数，避免敏感值出现在地址和访问日志中。
      if (request.getQueryString() != null) {
        new ErrorBody(400, "BODY_PARAMETERS_REQUIRED", "参数必须放入请求正文").writeTo(response, json);
        return;
      }
    }
    chain.doFilter(request, response);
  }
}
