import { useState } from "react";
import { account } from "../lib/api";
import { actions, update, useWorkspace } from "../store";
import { Icon } from "./Icons";

type Panel = "login" | "register" | "profile" | "security";

export function AccountSheet() {
  const { accountOpen, user, accountOffline } = useWorkspace();
  const [panel, setPanel] = useState<Panel>("login");
  const [email, setEmail] = useState("");
  const [name, setName] = useState("");
  const [password, setPassword] = useState("");
  const [confirm, setConfirm] = useState("");
  const [current, setCurrent] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");

  if (!accountOpen) return null;

  const active: Panel = user
    ? panel === "register" || panel === "login"
      ? "profile"
      : panel
    : panel === "profile" || panel === "security"
      ? "login"
      : panel;

  function close() {
    update({ accountOpen: false });
    setError("");
    setNotice("");
  }

  async function submit(event: React.FormEvent) {
    event.preventDefault();
    if (busy) return;
    setBusy(true);
    setError("");
    setNotice("");
    try {
      if (active === "login") {
        await account.login(email.trim(), password);
        await actions.refreshSession();
        setPassword("");
        setNotice("已登录，聊天记录将保存在当前账户");
      } else if (active === "register") {
        if (password !== confirm) throw new Error("两次输入的密码不一致");
        await account.register(email.trim(), name.trim(), password);
        await account.login(email.trim(), password);
        await actions.refreshSession();
        setPassword("");
        setConfirm("");
        setNotice("账户已创建并登录");
      } else if (active === "profile") {
        await account.rename(name.trim());
        await actions.refreshSession();
        setNotice("昵称已更新");
      } else {
        if (password !== confirm) throw new Error("两次输入的新密码不一致");
        await account.changePassword(current, password);
        await actions.refreshSession();
        setCurrent("");
        setPassword("");
        setConfirm("");
        setNotice("密码已更新，其他会话需要重新登录");
      }
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : "操作失败，请稍后重试");
    } finally {
      setBusy(false);
    }
  }

  async function logout() {
    setBusy(true);
    try {
      await account.logout();
      await actions.refreshSession();
      setNotice("已退出登录，当前为游客空间");
      setPanel("login");
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : "退出失败");
    } finally {
      setBusy(false);
    }
  }

  return (
    <div
      className="backdrop"
      role="presentation"
      onMouseDown={(event) => {
        if (event.target === event.currentTarget) close();
      }}
    >
      <div
        className="sheet-modal"
        role="dialog"
        aria-modal="true"
        aria-labelledby="account-title"
        onKeyDown={(event) => {
          if (event.key === "Escape") close();
        }}
      >
        <header className="sheet-modal__head">
          <strong>ACCOUNT · 账户</strong>
          <button type="button" aria-label="关闭账户面板" onClick={close}>
            <Icon name="close" />
          </button>
        </header>
        <div className="sheet-modal__body">
          <div>
            <span className="eyebrow">
              {user ? "SIGNED IN / 已登录" : "YOUR DOCUMENT SPACE"}
            </span>
            <h2 id="account-title">
              {user ? `你好，${user.displayName}` : active === "register" ? "建立账户" : "欢迎回来"}
            </h2>
            <p className="lead">
              {user
                ? "账户之间的聊天记录互不可见；文档处理始终在本机服务完成。"
                : "登录后聊天记录随账户保存，也可以继续以游客方式使用全部工具。"}
            </p>
          </div>

          {user ? (
            <div className="modal-tabs" aria-label="账户面板">
              <button
                type="button"
                aria-pressed={active === "profile"}
                onClick={() => setPanel("profile")}
              >
                资料
              </button>
              <button
                type="button"
                aria-pressed={active === "security"}
                onClick={() => setPanel("security")}
              >
                密码
              </button>
            </div>
          ) : null}

          {accountOffline ? (
            <p className="notice notice--error" role="status">
              账户服务暂时不可用，文档处理不受影响。
            </p>
          ) : null}
          {error ? (
            <p className="notice notice--error" role="alert">
              {error}
            </p>
          ) : null}
          {notice ? (
            <p className="notice notice--ok" role="status">
              {notice}
            </p>
          ) : null}

          <form onSubmit={submit} style={{ display: "grid", gap: 12 }}>
            {active === "register" ? (
              <label className="field">
                <span className="field__label">昵称</span>
                <input
                  className="input"
                  name="displayName"
                  value={name}
                  required
                  maxLength={40}
                  autoComplete="nickname"
                  placeholder="怎么称呼你"
                  onChange={(event) => setName(event.target.value)}
                />
              </label>
            ) : null}

            {active === "login" || active === "register" ? (
              <label className="field">
                <span className="field__label">邮箱</span>
                <input
                  className="input"
                  name="email"
                  type="email"
                  value={email}
                  required
                  autoComplete="username"
                  placeholder="name@example.com"
                  onChange={(event) => setEmail(event.target.value)}
                />
              </label>
            ) : null}

            {active === "profile" ? (
              <div className="field">
                <span className="field__label">登录邮箱</span>
                <p className="readonly">{user?.email}</p>
              </div>
            ) : null}

            {active === "security" ? (
              <label className="field">
                <span className="field__label">当前密码</span>
                <input
                  className="input"
                  type="password"
                  name="currentPassword"
                  value={current}
                  required
                  autoComplete="current-password"
                  onChange={(event) => setCurrent(event.target.value)}
                />
              </label>
            ) : null}

            {active !== "profile" ? (
              <label className="field">
                <span className="field__label">
                  {active === "security" ? "新密码" : "密码"}
                </span>
                <input
                  className="input"
                  type="password"
                  name="password"
                  value={password}
                  required
                  minLength={12}
                  maxLength={128}
                  autoComplete={active === "login" ? "current-password" : "new-password"}
                  placeholder={active === "login" ? "请输入密码" : "12–128 个字符"}
                  onChange={(event) => setPassword(event.target.value)}
                />
              </label>
            ) : null}

            {active === "register" || active === "security" ? (
              <label className="field">
                <span className="field__label">确认密码</span>
                <input
                  className="input"
                  type="password"
                  name="confirmPassword"
                  value={confirm}
                  required
                  autoComplete="new-password"
                  placeholder="再次输入"
                  onChange={(event) => setConfirm(event.target.value)}
                />
              </label>
            ) : null}

            <button className="btn btn--ink" type="submit" disabled={busy}>
              {busy
                ? "提交中…"
                : active === "login"
                  ? "登录"
                  : active === "register"
                    ? "创建账户"
                    : active === "profile"
                      ? "保存昵称"
                      : "更新密码"}
              <Icon name="arrow" />
            </button>
          </form>

          {user ? (
            <button
              type="button"
              className="btn btn--ghost btn--sm"
              disabled={busy}
              onClick={() => void logout()}
            >
              退出登录
            </button>
          ) : (
            <p style={{ fontSize: 11, color: "var(--ink-3)", textAlign: "center" }}>
              {active === "register" ? "已有账户？" : "还没有账户？"}
              <button
                type="button"
                onClick={() =>
                  setPanel(active === "register" ? "login" : "register")
                }
                style={{
                  marginLeft: 6,
                  color: "var(--blue)",
                  borderBottom: "1px solid rgba(27,63,224,.5)",
                  fontWeight: 600,
                }}
              >
                {active === "register" ? "返回登录" : "创建账户"}
              </button>
            </p>
          )}

          <p className="field-note">
            游客记录不会自动迁移到账户；账户间的对话与文档互不可见。
          </p>
        </div>
      </div>
    </div>
  );
}