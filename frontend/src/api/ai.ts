import {
  chatSpace,
  ensureChatSpace,
  useAccount,
} from "../composables/useAccount";
import { accountCsrf, clearAccountToken } from "./account";
export const AI_BASE = "/api/v1/pdf/ai";
export async function workspaceFetch(
  path: string,
  method = "GET",
  body?: unknown,
  space?: string,
): Promise<Response> {
  space ??= await ensureChatSpace();
  const csrf = method !== "GET" ? await accountCsrf() : {};
  if (space !== chatSpace.value) throw new Error("聊天空间已切换");
  const response = await fetch(path, {
    method,
    headers: {
      "X-Chat-Space": space,
      ...csrf,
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
  if (space !== chatSpace.value) throw new Error("聊天空间已切换");
  if (!response.ok) {
    const error = await response.json().catch(() => ({}));
    if (response.status === 403) clearAccountToken();
    if (
      response.status === 401 ||
      response.status === 403 ||
      error.code === "CHAT_SPACE_CHANGED"
    )
      await useAccount().refresh();
    throw new Error(error.message || `请求失败（${response.status}）`);
  }
  return response;
}
export async function aiRequest<T>(
  path: string,
  method = "GET",
  body?: unknown,
): Promise<T> {
  const response = await workspaceFetch(AI_BASE + path, method, body);
  const text = await response.text();
  return text ? (JSON.parse(text) as T) : (undefined as T);
}

export async function documentFile(id: string, name: string, space: string) {
  const response = await workspaceFetch(
    `${AI_BASE}/documents/${id}/file`,
    "GET",
    undefined,
    space,
  );
  const blob = await response.blob();
  if (space !== chatSpace.value) throw new Error("聊天空间已切换");
  return new File([blob], name, { type: "application/pdf" });
}
