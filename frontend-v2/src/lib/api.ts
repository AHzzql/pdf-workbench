import type {
  AccountSession,
  AccountUser,
  AiDocument,
  AiMessage,
  Conversation,
  Download,
} from "../types";

export class ApiError extends Error {
  constructor(
    message: string,
    public status = 0,
    public code = "ERROR",
  ) {
    super(message);
  }
}

/* ── PDF 处理 ─────────────────────────────────────── */

export type FieldValue = string | number | boolean | File | null | undefined;

export interface PdfOutcome {
  data: unknown;
  download: Download | null;
}

export async function runPdf(
  endpoint: string,
  file: File,
  fields: Record<string, FieldValue>,
  signal?: AbortSignal,
): Promise<PdfOutcome> {
  const body = new FormData();
  body.append("file", file);
  for (const [name, value] of Object.entries(fields)) {
    if (value === null || value === undefined) continue;
    body.append(name, value instanceof File ? value : String(value));
  }
  const response = await fetch(`/api/v1/pdf/${endpoint}`, {
    method: "POST",
    body,
    signal,
  });
  if (!response.ok) {
    const detail = await response.json().catch(() => null);
    throw new ApiError(
      detail?.message || `作业失败（${response.status}）`,
      response.status,
    );
  }
  if (response.headers.get("content-type")?.includes("application/json")) {
    return { data: await response.json(), download: null };
  }
  const name =
    response.headers
      .get("content-disposition")
      ?.match(/filename="([^"]+)"/)?.[1] || "result.pdf";
  const total = Number(response.headers.get("X-Images-Total"));
  const exported = Number(response.headers.get("X-Images-Exported"));
  const note =
    Number.isInteger(total) && Number.isInteger(exported) && total >= 0
      ? `发现 ${total} 个图片资源，成功转换 ${exported} 个${
          exported < total ? "；部分资源仅保留原始流，详见 ZIP 清单" : ""
        }`
      : undefined;
  const blob = await response.blob();
  return {
    data: null,
    download: { url: URL.createObjectURL(blob), name, note },
  };
}

/* ── 账户 ─────────────────────────────────────────── */

let csrf: { headerName: string; token: string } | null = null;

function clearCsrf() {
  csrf = null;
}

async function accountRequest<T>(
  path: string,
  method = "GET",
  body?: unknown,
): Promise<T> {
  const response = await fetch(`/api/v1/account${path}`, {
    method,
    headers: {
      ...(body === undefined ? {} : { "Content-Type": "application/json" }),
      ...(method === "GET" || !csrf ? {} : { [csrf.headerName]: csrf.token }),
    },
    body: body === undefined ? undefined : JSON.stringify(body),
    cache: "no-store",
  });
  if (!response.ok) {
    const detail = await response.json().catch(() => ({}));
    if (response.status === 403) clearCsrf();
    throw new ApiError(
      detail?.message || "账户服务暂不可用，请稍后重试",
      response.status,
      detail?.code || "ACCOUNT_ERROR",
    );
  }
  if (response.status === 204) return undefined as T;
  return (await response.json()) as T;
}

async function ensureCsrf(): Promise<Record<string, string>> {
  if (!csrf) csrf = await accountRequest<{ headerName: string; token: string }>("/csrf");
  return { [csrf.headerName]: csrf.token };
}

async function accountWrite<T>(path: string, method: string, body?: unknown) {
  await ensureCsrf();
  try {
    return await accountRequest<T>(path, method, body);
  } finally {
    if (["/login", "/logout", "/password"].includes(path)) clearCsrf();
  }
}

export const account = {
  session: () => accountRequest<AccountSession>("/session"),
  login: (email: string, password: string) =>
    accountWrite<AccountSession>("/login", "POST", { email, password }),
  register: (email: string, displayName: string, password: string) =>
    accountWrite<AccountUser>("/register", "POST", {
      email,
      displayName,
      password,
    }),
  rename: (displayName: string) =>
    accountWrite<AccountUser>("/profile", "PATCH", { displayName }),
  changePassword: (currentPassword: string, newPassword: string) =>
    accountWrite("/password", "POST", { currentPassword, newPassword }),
  logout: () => accountWrite("/logout", "POST"),
};

/* ── 智能阅读 ─────────────────────────────────────── */

const AI_BASE = "/api/v1/pdf/ai";
let chatSpace = "";

export function setChatSpace(space: string) {
  chatSpace = space;
}

export function currentChatSpace() {
  return chatSpace;
}

async function aiRequest<T>(
  path: string,
  method = "GET",
  body?: unknown,
): Promise<T> {
  if (!chatSpace) throw new ApiError("聊天会话尚未建立，请稍后重试", 0, "NO_SPACE");
  const response = await fetch(AI_BASE + path, {
    method,
    headers: {
      "X-Chat-Space": chatSpace,
      ...(method === "GET" ? {} : await ensureCsrf()),
      ...(body instanceof FormData || body === undefined
        ? {}
        : { "Content-Type": "application/json" }),
    },
    body:
      body === undefined
        ? undefined
        : body instanceof FormData
          ? body
          : JSON.stringify(body),
    cache: "no-store",
  });
  if (!response.ok) {
    const detail = await response.json().catch(() => ({}));
    if (response.status === 403) clearCsrf();
    throw new ApiError(
      detail?.message || `请求失败（${response.status}）`,
      response.status,
      detail?.code || "AI_ERROR",
    );
  }
  const text = await response.text();
  return text ? (JSON.parse(text) as T) : (undefined as T);
}

export const ai = {
  status: () => aiRequest<{ configured: boolean }>("/status"),
  openDocument: (file: File, password: string) => {
    const form = new FormData();
    form.append("file", file);
    form.append("password", password);
    return aiRequest<AiDocument>("/documents", "POST", form);
  },
  chapters: (documentId: string) =>
    aiRequest<{ id: string; title: string; page: number }[]>(
      `/documents/${documentId}/chapters`,
    ),
  createConversation: (documentId: string) =>
    aiRequest<Conversation>("/conversations", "POST", { documentId }),
  messages: (conversationId: string) =>
    aiRequest<AiMessage[]>(`/conversations/${conversationId}/messages`),
  ask: (conversationId: string, mode: string, question: string) =>
    aiRequest<AiMessage>(`/conversations/${conversationId}/messages`, "POST", {
      requestId: crypto.randomUUID(),
      mode,
      question,
      pages: null,
      chapterId: null,
    }),
  cancel: (runId: string) =>
    aiRequest<AiMessage>(`/runs/${runId}/cancel`, "POST"),
  history: () => aiRequest<Conversation[]>("/conversations"),
  eventSource: (runId: string) => new EventSource(`${AI_BASE}/runs/${runId}/events`),
};