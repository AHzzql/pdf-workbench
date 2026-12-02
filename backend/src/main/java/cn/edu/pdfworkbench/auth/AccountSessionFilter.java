package cn.edu.pdfworkbench.auth;

import cn.edu.pdfworkbench.ai.AiRepository;
import cn.edu.pdfworkbench.exception.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.function.BooleanSupplier;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

public class AccountSessionFilter extends OncePerRequestFilter {
  private final AccountService service;
  private final AiRepository repository;
  private final ObjectMapper json;
  private final SessionAccess sessions;

  public AccountSessionFilter(AccountService service, AiRepository repository, ObjectMapper json, SessionAccess sessions) {
    this.service = service;
    this.repository = repository;
    this.json = json;
    this.sessions = sessions;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String path = request.getRequestURI();
    boolean scoped = path.startsWith("/api/v1/pdf/ai/") || path.equals("/api/v1/pdf/library");
    try {
      var identity = AccountController.identity();
      boolean check =
          scoped
              || path.endsWith("/session")
              || path.endsWith("/profile")
              || path.endsWith("/password");
      if (identity != null && check && service.current(identity) == null) {
        var session = request.getSession(false);
        if (session != null) session.invalidate();
        SecurityContextHolder.clearContext();
        identity = null;
        if (scoped) throw new ApiException(401, "ACCOUNT_LOGIN_REQUIRED", "账户会话已失效，请重新登录或继续游客使用");
      }
      if (!scoped) {
        chain.doFilter(request, response);
        return;
      }
      String owner = ChatWorkspace.owner(request, identity);
      String expected = request.getHeader("X-Chat-Space");
      if (expected != null && !expected.equals(owner))
        throw new ApiException(409, "CHAT_SPACE_CHANGED", "工作空间已切换，请重新操作");
      final var account = identity;
      final var sessionId = request.getSession(false).getId();
      BooleanSupplier access = () -> sessions.active(sessionId, account, owner);
      try (var scope = repository.scope(owner, access)) {
        chain.doFilter(request, response);
      }
    } catch (ApiException e) {
      response.setStatus(e.status());
      response.setContentType("application/json;charset=UTF-8");
      json.writeValue(
          response.getWriter(),
          new ApiExceptionHandler.ErrorBody(e.status(), e.code(), e.getMessage()));
    }
  }
}
