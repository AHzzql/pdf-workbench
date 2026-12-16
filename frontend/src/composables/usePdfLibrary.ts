import { ref, shallowReactive, shallowRef, watch } from "vue";
import { AI_BASE, documentFile, workspaceFetch } from "../api/ai";
import { chatSpace, ensureChatSpace } from "./useAccount";

const path = `${AI_BASE}/library`;
export interface LibraryPdf {
  id: string;
  name: string;
  size: number;
  createdAt: number;
}

export function usePdfLibrary() {
  const entries = shallowRef<LibraryPdf[]>([]);
  const ids = shallowRef(shallowReactive(new WeakMap<File, string>()));
  const saving = shallowReactive(new Set<File>());
  const loading = ref(false);
  const error = ref("");
  let listing: Promise<void> | undefined;
  let epoch = 0;
  let listVersion = 0;
  const removing = new Set<string>();
  // 保存响应可能晚于刷新及删除。只在有保存请求时记录已删除的标识。
  const deletedDuringSave = new Set<string>();

  // 写操作成功后，写入前发出的列表请求不能再覆盖本地结果。
  function invalidateList() {
    listVersion++;
    listing = undefined;
    loading.value = false;
  }

  function message(cause: unknown) {
    return cause instanceof Error ? cause.message : "文件库暂不可用";
  }

  function refresh(space: string) {
    if (!space || space !== chatSpace.value) return;
    const version = ++listVersion;
    loading.value = true;
    error.value = "";
    listing = (async () => {
      try {
        const response = await workspaceFetch(path, "GET", undefined, space);
        const result = (await response.json()) as LibraryPdf[];
        if (version === listVersion) entries.value = result;
      } catch (cause) {
        if (version === listVersion) error.value = message(cause);
      } finally {
        if (version === listVersion) loading.value = false;
      }
    })();
  }

  watch(
    chatSpace,
    (space, previous) => {
      if (previous) {
        epoch++;
        invalidateList();
        removing.clear();
        deletedDuringSave.clear();
        entries.value = [];
        ids.value = shallowReactive(new WeakMap());
        saving.clear();
        error.value = "";
      }
      if (space) refresh(space);
    },
    { immediate: true, flush: "sync" },
  );

  async function save(file: File) {
    if (ids.value.has(file) || saving.has(file)) return;
    const current = epoch;
    let space = chatSpace.value;
    if (!saving.size) error.value = "";
    saving.add(file);
    try {
      space ||= await ensureChatSpace();
      await listing;
      if (current !== epoch || space !== chatSpace.value) return;
      const form = new FormData();
      form.set("file", file);
      const response = await workspaceFetch(path, "POST", form, space);
      const saved = (await response.json()) as LibraryPdf;
      if (current !== epoch || space !== chatSpace.value) return;
      if (deletedDuringSave.has(saved.id)) return;
      invalidateList();
      remember(file, saved.id);
      entries.value = [
        saved,
        ...entries.value.filter((entry) => entry.id !== saved.id),
      ];
    } catch (cause) {
      if (current === epoch && space === chatSpace.value)
        error.value = `未保存 ${file.name}：${message(cause)}`;
    } finally {
      if (current === epoch) {
        saving.delete(file);
        if (!saving.size) deletedDuringSave.clear();
      }
    }
  }

  function id(file: File) {
    return ids.value.get(file);
  }
  function remember(file: File, documentId: string) {
    ids.value.set(file, documentId);
  }
  async function open(entry: LibraryPdf) {
    return documentFile(entry.id, entry.name, chatSpace.value);
  }
  async function remove(entry: LibraryPdf) {
    if (removing.has(entry.id)) return;
    removing.add(entry.id);
    const current = epoch;
    const space = chatSpace.value;
    try {
      await workspaceFetch(
        `${AI_BASE}/documents/${entry.id}`,
        "DELETE",
        undefined,
        space,
      );
      if (current === epoch && space === chatSpace.value) {
        if (saving.size) deletedDuringSave.add(entry.id);
        invalidateList();
        entries.value = entries.value.filter(({ id }) => id !== entry.id);
      }
    } catch (cause) {
      if (current === epoch && space === chatSpace.value)
        error.value = message(cause);
    } finally {
      if (current === epoch) removing.delete(entry.id);
    }
  }
  return {
    entries,
    loading,
    error,
    saving,
    save,
    id,
    remember,
    open,
    remove,
    refresh,
  };
}
