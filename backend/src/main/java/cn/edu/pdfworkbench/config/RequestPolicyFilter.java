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

@Component
public class RequestPolicyFilter extends OncePerRequestFilter {
  private static final Set<String> HOSTS = Set.of("localhost", "127.0.0.1", "[::1]", "::1");
  private final ObjectMapper json;

  public RequestPolicyFilter(ObjectMapper json) {
    this.json = json;
  }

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
      if (request.getQueryString() != null) {
        new ErrorBody(400, "BODY_PARAMETERS_REQUIRED", "参数必须放入请求正文").writeTo(response, json);
        return;
      }
    }
    chain.doFilter(request, response);
  }
}
