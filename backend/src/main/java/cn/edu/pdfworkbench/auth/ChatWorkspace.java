package cn.edu.pdfworkbench.auth;

import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * 封装 Chat工作区 的状态与操作，供所属模块复用。
 */
final class ChatWorkspace {
  /**
   * 构造 ChatWorkspace，使用类中定义的默认初始状态。
   */
  private ChatWorkspace() {}

  /**
   * 计算或读取游客，供本类的调用方使用。
   *
   * @param sessionId 会话的标识，用于定位本次操作对象
   * @return 本次操作得到的 String
   */
  static String guest(String sessionId) {
    return UUID.nameUUIDFromBytes(
            ("pdf-workbench/guest/" + sessionId).getBytes(StandardCharsets.UTF_8))
        .toString();
  }

  /**
   * 计算或读取归属方，供本类的调用方使用。
   *
   * @param request 调用方提交的请求及输入参数
   * @param identity 本次处理使用的身份
   * @return 本次操作得到的 String
   */
  static String owner(HttpServletRequest request, AccountTypes.Identity identity) {
    return identity == null ? guest(request.getSession(true).getId()) : identity.id();
  }
}
