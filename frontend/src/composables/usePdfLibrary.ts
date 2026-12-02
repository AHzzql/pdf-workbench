import { ref, shallowReactive, shallowRef, watch } from "vue";
import { AI_BASE, documentFile, workspaceFetch } from "../api/ai";
import { chatSpace, ensureChatSpace } from "./useAccount";

const path = "/api/v1/pdf/library";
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

  function message(cause: unknown) {
    return cause instanceof Error ? cause.message : "文件库暂不可用";
  }

  function refresh(space: string) {
    loading.value = true;
    error.value = "";
    listing = (async () => {
      try {
        const response = await workspaceFetch(path, "GET", undefined, space);
        const result = (await response.json()) as LibraryPdf[];
        if (space === chatSpace.value) entries.value = result;
      } catch (cause) {
        if (space === chatSpace.value) error.value = message(cause);
      } finally {
        if (space === chatSpace.value) loading.value = false;
      }
    })();
  }

  watch(
    chatSpace,
    (space, previous) => {
      if (previous) {
        entries.value = [];
        ids.value = shallowReactive(new WeakMap());
        saving.clear();
        error.value = "";
        loading.value = false;
        listing = undefined;
      }
      if (space) refresh(space);
    },
    { immediate: true, flush: "sync" },
  );

  async function save(file: File) {
    if (ids.value.has(file) || saving.has(file)) return;
    let space = chatSpace.value;
    saving.add(file);
    try {
      space ||= await ensureChatSpace();
      await listing;
      if (space !== chatSpace.value || !saving.has(file)) return;
      const form = new FormData();
      form.set("file", file);
      const response = await workspaceFetch(path, "POST", form, space);
      const saved = (await response.json()) as LibraryPdf;
      if (space !== chatSpace.value) return;
      remember(file, saved.id);
      entries.value = [saved, ...entries.value];
      error.value = "";
    } catch (cause) {
      if (space === chatSpace.value && saving.has(file))
        error.value = `未保存 ${file.name}：${message(cause)}`;
    } finally {
      saving.delete(file);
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
    const space = chatSpace.value;
    try {
      await workspaceFetch(
        `${AI_BASE}/documents/${entry.id}`,
        "DELETE",
        undefined,
        space,
      );
      if (space === chatSpace.value) {
        entries.value = entries.value.filter(({ id }) => id !== entry.id);
        error.value = "";
      }
    } catch (cause) {
      if (space === chatSpace.value) error.value = message(cause);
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
