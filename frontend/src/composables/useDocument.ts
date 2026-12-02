import { onBeforeUnmount, ref, shallowRef } from "vue";
import { processPdf, type Field } from "../api/pdf";
import type { TextResult } from "../types/pdf";

function textDownload(result: TextResult, filename: string) {
  if (!result.pages.some(({ text }) => text.trim())) return null;
  const text = result.pages
    .map(({ page, text }) => `第 ${page} 页\n${text}`)
    .join("\n\n");
  const basename = filename.replace(/\.pdf$/i, "") || "文本";
  return {
    blob: new Blob([text], { type: "text/plain;charset=utf-8" }),
    name: basename + ".txt",
    note: undefined,
  };
}

export function useDocument() {
  const file = shallowRef<File | null>(null),
    password = ref(""),
    busy = ref(false),
    error = ref(""),
    result = shallowRef<unknown>(null);
  const completed = ref(false),
    download = shallowRef<{
      url: string;
      name: string;
      blob: Blob;
      note?: string;
    } | null>(null);
  let controller: AbortController | null = null,
    revision = 0;
  function clear() {
    revision++;
    controller?.abort();
    controller = null;
    busy.value = false;
    error.value = "";
    result.value = null;
    completed.value = false;
    if (download.value) URL.revokeObjectURL(download.value.url);
    download.value = null;
  }
  function select(value: File | null) {
    clear();
    password.value = "";
    file.value = value;
  }
  async function execute(
    endpoint: string,
    fields: Record<string, Field> = {},
    sources?: File | File[],
  ) {
    const input = sources ?? file.value;
    if (!input || busy.value) return;
    const retained = endpoint === "tables/csv" ? result.value : null;
    clear();
    const current = revision;
    controller = new AbortController();
    busy.value = true;
    try {
      const response = await processPdf(
        endpoint,
        input,
        sources ? fields : { password: password.value, ...fields },
        controller.signal,
      );
      if (current !== revision) return;
      result.value = response.data ?? retained;
      const artifact =
        response.download ??
        (endpoint === "text" && response.data && !Array.isArray(input)
          ? textDownload(response.data as TextResult, input.name)
          : null);
      if (artifact)
        download.value = {
          url: URL.createObjectURL(artifact.blob),
          name: artifact.name,
          blob: artifact.blob,
          note: artifact.note,
        };
      completed.value = true;
    } catch (reason) {
      if (
        current === revision &&
        !(reason instanceof DOMException && reason.name === "AbortError")
      )
        error.value = reason instanceof Error ? reason.message : "请求失败";
    } finally {
      if (current === revision) busy.value = false;
    }
  }
  onBeforeUnmount(clear);
  return {
    file,
    password,
    busy,
    error,
    result,
    completed,
    download,
    select,
    clear,
    execute,
  };
}
