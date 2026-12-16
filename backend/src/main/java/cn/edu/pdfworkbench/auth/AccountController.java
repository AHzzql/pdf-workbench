package cn.edu.pdfworkbench.auth;

import static cn.edu.pdfworkbench.auth.AccountTypes.*;

import cn.edu.pdfworkbench.exception.ApiException;
import jakarta.servlet.http.*;
import java.util.*;
import org.springframework.http.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.*;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.*;
import org.springframework.web.bind.annotation.*;

/**
 * 处理注册、登录、退出与资料变更，在账户身份变化时更新会话边界。
 */
@RestController
@RequestMapping("/api/v1/account")
@org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
public class AccountController {
  private final AccountService service;
  private final HttpSessionSecurityContextRepository contexts =
      new HttpSessionSecurityContextRepository();

  /**
   * 构造 AccountController，保存该组件运行时使用的依赖或初始参数。
   *
   * @param service 处理此接口业务的服务对象
   */
  public AccountController(AccountService service) {
    this.service = service;
  }

  /**
   * 处理 账户Controller 中的 身份 操作。
   *
   * @return 本次操作得到的 Identity
   */
  public static Identity identity() {
    var a = SecurityContextHolder.getContext().getAuthentication();
    return a != null && a.getPrincipal() instanceof Identity i ? i : null;
  }

  /**
   * 处理 账户Controller 中的 required 操作。
   *
   * @return 本次操作得到的 Identity
   */
  private Identity required() {
    var i = identity();
    if (i == null) throw new ApiException(401, "ACCOUNT_LOGIN_REQUIRED", "请先登录账户");
    return i;
  }

  /**
   * 通过业务服务的 current 方法处理会话请求。
   *
   * @param request 调用方提交的请求及输入参数
   * @return 本次操作得到的 Session
   */
  @GetMapping("/session")
  public Session session(HttpServletRequest request) {
    var i = identity();
    var row = i == null ? null : service.current(i);
    if (i != null && row == null) {
      logout(request);
      i = null;
    }
    return new Session(
        row != null, row == null ? null : row.user(), ChatWorkspace.owner(request, i));
  }

  /**
   * 处理 账户Controller 中的 csrf 操作。
   *
   * @param request 调用方提交的请求及输入参数
   * @return 按当前筛选或转换规则得到的 Map&lt;String, String&gt;
   */
  @GetMapping("/csrf")
  public Map<String, String> csrf(HttpServletRequest request) {
    var token = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
    return Map.of("headerName", token.getHeaderName(), "token", token.getToken());
  }

  /**
   * register。
   *
   * <p>调用业务服务的 register 方法取得处理结果。
   *
   * @param value 要检查、转换或保存的输入值
   * @param request 调用方提交的请求及输入参数
   * @return 本次操作得到的 User
   */
  @PostMapping("/register")
  @ResponseStatus(HttpStatus.CREATED)
  public User register(@RequestBody Register value, HttpServletRequest request) {
    return service.register(value, request.getRemoteAddr());
  }

  /**
   * 校验凭据后更换会话标识并记录账户和凭据版本，同时清除旧会话校验令牌。
   *
   * @param value 要检查、转换或保存的输入值
   * @param request 调用方提交的请求及输入参数
   * @param response 当前 HTTP 响应，用于写回结果
   * @return 本次操作得到的 Session
   */
  @PostMapping("/login")
  public Session login(
      @RequestBody Login value, HttpServletRequest request, HttpServletResponse response) {
    var row = service.login(value, request.getRemoteAddr());
    request.getSession(true);
    request.changeSessionId();
    var context = SecurityContextHolder.createEmptyContext();
    context.setAuthentication(
        UsernamePasswordAuthenticationToken.authenticated(
            new Identity(row.id(), row.version()), null, List.of()));
    SecurityContextHolder.setContext(context);
    contexts.saveContext(context, request, response);
    new HttpSessionCsrfTokenRepository().saveToken(null, request, response);
    return new Session(true, row.user(), row.id());
  }

  /**
   * 通过业务服务的 current 方法处理profile请求。
   *
   * @return 本次操作得到的 User
   */
  @GetMapping("/profile")
  public User profile() {
    var row = service.current(required());
    if (row == null) throw new ApiException(401, "ACCOUNT_LOGIN_REQUIRED", "请重新登录账户");
    return row.user();
  }

  /**
   * 通过业务服务的 profile 方法处理rename请求。
   *
   * @param value 要检查、转换或保存的输入值
   * @return 本次操作得到的 User
   */
  @PatchMapping("/profile")
  public User rename(@RequestBody Profile value) {
    return service.profile(required(), value);
  }

  /**
   * 通过业务服务的 changePassword 方法处理密码请求。
   *
   * @param value 要检查、转换或保存的输入值
   * @param request 调用方提交的请求及输入参数
   */
  @PostMapping("/password")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void password(@RequestBody Password value, HttpServletRequest request) {
    service.changePassword(required(), value, request.getRemoteAddr());
    logout(request);
  }

  /**
   * 处理 账户Controller 中的 logout 操作。
   *
   * @param request 调用方提交的请求及输入参数
   */
  @PostMapping("/logout")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void logout(HttpServletRequest request) {
    var session = request.getSession(false);
    if (session != null) session.invalidate();
    SecurityContextHolder.clearContext();
  }
}
