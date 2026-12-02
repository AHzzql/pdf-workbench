import { useSyncExternalStore } from "react";
import { jobById } from "./jobs";
import { account, runPdf, setChatSpace } from "./lib/api";
import {
  buildFields,
  defaultsFor,
  initialState,
  type Value,
  type Workspace,
} from "./state";

let state: Workspace = initialState;
const listeners = new Set<() => void>();

function emit() {
  for (const listener of listeners) listener();
}

function subscribe(listener: () => void) {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}

export function useWorkspace(): Workspace {
  return useSyncExternalStore(
    subscribe,
    () => state,
    () => state,
  );
}

export function getWorkspace(): Workspace {
  return state;
}

export function update(
  patch: Partial<Workspace> | ((current: Workspace) => Partial<Workspace>),
) {
  state = { ...state, ...(typeof patch === "function" ? patch(state) : patch) };
  emit();
}

let toastTimer = 0;

export const actions = {
  selectJob(id: string) {
    const job = jobById(id);
    update({
      jobId: job.id,
      mode: job.modes?.[0]?.value ?? "extract",
      values: defaultsFor(job),
      result: null,
      completed: false,
      error: "",
      download: null,
    });
  },

  setMode(mode: string) {
    update({ mode, result: null, completed: false, error: "" });
  },

  setValue(name: string, value: Value) {
    update((current) => ({ values: { ...current.values, [name]: value } }));
  },

  loadFile(file: File) {
    update({
      file,
      result: null,
      completed: false,
      error: "",
      download: null,
      page: 1,
    });
  },

  setPage(page: number) {
    update({ page });
  },

  setZoom(zoom: number | "fit") {
    update({ zoom });
  },

  locate(selection: import("./types").Selection) {
    update({ selection, page: selection.page });
  },

  async run() {
    const current = getWorkspace();
    if (!current.file || current.busy) return;
    const job = jobById(current.jobId);
    const { endpoint, fields } = buildFields(job, {
      ...current.values,
      mode: current.mode,
    });
    if (current.download) URL.revokeObjectURL(current.download.url);
    update({
      busy: true,
      error: "",
      download: null,
      completed: false,
      result: null,
    });
    try {
      const outcome = await runPdf(endpoint, current.file, fields);
      update({
        busy: false,
        result: outcome.data,
        completed: true,
        download: outcome.download,
      });
    } catch (error) {
      update({
        busy: false,
        result: null,
        completed: false,
        error: error instanceof Error ? error.message : "处理失败，请稍后重试",
      });
    }
  },

  async refreshSession() {
    try {
      const session = await account.session();
      setChatSpace(session.workspaceId || session.user?.id || "");
      update({
        user: session.user,
        workspaceId: session.workspaceId,
        accountOffline: false,
      });
    } catch {
      update({ accountOffline: true });
    }
  },

  toast(message: string) {
    update({ toast: message });
    window.clearTimeout(toastTimer);
    toastTimer = window.setTimeout(() => update({ toast: "" }), 2400);
  },
};