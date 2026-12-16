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

/**
 * 为受保护的请求校验账户状态和聊天空间，在仓储操作期间绑定访问范围。
 */
public class AccountSessionFilter extends OncePerRequestFilter {
  private final AccountService service;
  private final AiRepository repository;
  private final ObjectMapper json;
  private final SessionAccess sessions;

  /**
   * 构造 AccountSessionFilter，保存该组件运行时使用的依赖或初始参数。
   *
   * @param service 处理此接口业务的服务对象
   * @param repository 本组件使用的数据仓储
   * @param json 用于对象与 JSON 相互转换的映射器
   * @param sessions 本次处理使用的会话
   */
  public AccountSessionFilter(
      AccountService service, AiRepository repository, ObjectMapper json, SessionAccess sessions) {
    this.service = service;
    this.repository = repository;
    this.json = json;
    this.sessions = sessions;
  }

  /**
   * 复核账户的凭据版本，把由服务器确定的聊天空间与会话复核回调绑定到本次请求。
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
    String path = request.getRequestURI();
    boolean ai = path.startsWith("/api/v1/pdf/ai/");
    try {
      var identity = AccountController.identity();
      boolean check =
          ai
              || path.endsWith("/session")
              || path.endsWith("/profile")
              || path.endsWith("/password");
      if (identity != null && check && service.current(identity) == null) {
        var session = request.getSession(false);
        if (session != null) session.invalidate();
        SecurityContextHolder.clearContext();
        identity = null;
        if (ai) throw new ApiException(401, "ACCOUNT_LOGIN_REQUIRED", "账户会话已失效，请重新登录或继续游客使用");
      }
      if (!ai) {
        chain.doFilter(request, response);
        return;
      }
      // 聊天空间由服务端根据账号或游客会话确定；客户端空间头只用来检查页面是否仍在旧空间。
      String owner = ChatWorkspace.owner(request, identity);
      String expected = request.getHeader("X-Chat-Space");
      if (expected != null && !expected.equals(owner))
        throw new ApiException(409, "CHAT_SPACE_CHANGED", "聊天空间已切换，请重新打开智能助手");
      final var account = identity;
      final var sessionId = request.getSession(false).getId();
      BooleanSupplier access = () -> sessions.active(sessionId, account, owner);
      // 把空间归属和会话有效性一起传给存储层，请求退出时释放作用域。
      try (var scope = repository.scope(owner, access)) {
        chain.doFilter(request, response);
      }
    } catch (ApiException e) {
      new ApiExceptionHandler.ErrorBody(e.status(), e.code(), e.getMessage())
          .writeTo(response, json);
    }
  }
}
