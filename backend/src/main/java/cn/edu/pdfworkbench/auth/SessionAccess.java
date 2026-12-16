package cn.edu.pdfworkbench.auth;

import org.springframework.security.core.context.SecurityContext;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.stereotype.Component;

/**
 * 异步操作重新校验账户或游客会话的入口；无法验证时拒绝访问。
 */
@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
public class SessionAccess {
  private final SessionRepository<? extends Session> sessions;
  private final AccountService accounts;

  /**
   * 构造 SessionAccess，保存该组件运行时使用的依赖或初始参数。
   *
   * @param sessions 本次处理使用的会话
   * @param accounts 本次处理使用的账户
   */
  public SessionAccess(SessionRepository<? extends Session> sessions, AccountService accounts) {
    this.sessions = sessions;
    this.accounts = accounts;
  }

  /**
   * 重新读取会话；游客复核派生空间，账户复核身份和凭据版本，异常或过期都视为无效。
   *
   * @param sessionId 会话的标识，用于定位本次操作对象
   * @param expected 需要满足的期望内容或状态
   * @param owner 资源的归属方
   * @return 布尔判断结果；true 表示当前条件成立
   */
  public boolean active(String sessionId, AccountTypes.Identity expected, String owner) {
    try {
      // 重新走会话存储，而不是只信请求进来时的认证快照；用于检查长寿命操作的访问权限。
      var session = sessions.findById(sessionId);
      if (session == null || session.isExpired()) return false;
      var context = session.getAttribute("SPRING_SECURITY_CONTEXT");
      var principal =
          context instanceof SecurityContext c && c.getAuthentication() != null
              ? c.getAuthentication().getPrincipal()
              : null;
      if (expected == null)
        return !(principal instanceof AccountTypes.Identity)
            && ChatWorkspace.guest(sessionId).equals(owner);
      return expected.equals(principal) && accounts.current(expected) != null;
    } catch (Exception e) {
      return false;
    }
  }
}
