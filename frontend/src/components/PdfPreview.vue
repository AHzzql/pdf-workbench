<script setup lang="ts">
import {
  computed,
  ref,
  shallowRef,
  watch,
  onBeforeUnmount,
  nextTick,
} from "vue";
import {
  getDocument,
  GlobalWorkerOptions,
  type PDFDocumentProxy,
  type PDFDocumentLoadingTask,
} from "pdfjs-dist";
import workerUrl from "pdfjs-dist/build/pdf.worker.min.mjs?url";
import PdfPage from "./PdfPage.vue";
import PageOrganizer from "./PageOrganizer.vue";
import AppIcon from "./AppIcon.vue";
import type { EditablePage, Selection } from "../types/pdf";
GlobalWorkerOptions.workerSrc = workerUrl;
const props = defineProps<{
  file: File | null;
  password: string;
  selection: Selection | null;
  organizing?: boolean;
  rotation?: number;
}>();
const order = defineModel<string>("order", { default: "" });
const pageEdits = defineModel<EditablePage[] | null>("pageEdits", {
  default: null,
});
const exportName = defineModel<string>("exportName", { default: "" });
const emit = defineEmits<{
  pageChanged: [page: number];
  orderChanged: [];
  resetEditor: [fullOrder: string];
}>();
const page = ref(1),
  total = ref(0),
  zoomSetting = ref("fit"),
  error = ref(""),
  loading = ref(false);
const document = shallowRef<PDFDocumentProxy | null>(null);
const scrollArea = ref<HTMLElement | null>(null);
const viewWidth = ref(0);
const pageWidth = ref(0);
const zoom = computed(() =>
  zoomSetting.value === "fit"
    ? Math.min(
        2,
        Math.max(
          0.2,
          viewWidth.value && pageWidth.value
            ? (viewWidth.value - 32) / pageWidth.value
            : 1,
        ),
      )
    : Number(zoomSetting.value),
);
const pageInput = ref("1");
watch(page, (current) => {
  pageInput.value = String(current);
  emit("pageChanged", current);
});
let task: PDFDocumentLoadingTask | null = null,
  version = 0;
function navigate(target: number) {
  const root = scrollArea.value,
    el = root?.querySelector<HTMLElement>(`[data-page="${target}"]`);
  if (!root || !el) return;
  root.scrollTop +=
    el.getBoundingClientRect().top - root.getBoundingClientRect().top - 16;
  page.value = target;
}
function jump() {
  const target = Number(pageInput.value);
  if (Number.isInteger(target) && target >= 1 && target <= total.value)
    navigate(target);
  pageInput.value = String(page.value);
}
async function changeZoom(setting: string) {
  const current = page.value;
  zoomSetting.value = setting;
  await nextTick();
  navigate(current);
}
function changeOrder(value: EditablePage[] | null) {
  pageEdits.value = value;
  emit("orderChanged");
}
function scrolled() {
  const root = scrollArea.value;
  if (!root) return;
  const top = root.getBoundingClientRect().top;
  const pages = Array.from(root.querySelectorAll<HTMLElement>("[data-page]"));
  const current = pages.find(
    (el) => el.getBoundingClientRect().bottom > top + 32,
  );
  if (current) page.value = Number(current.dataset.page);
}
function destroy() {
  version++;
  void task?.destroy();
  task = null;
  document.value = null;
  total.value = 0;
  pageWidth.value = 0;
}
async function load() {
  destroy();
  error.value = "";
  if (!props.file) return;
  const current = version;
  loading.value = true;
  try {
    const data = new Uint8Array(await props.file.arrayBuffer());
    if (current !== version) return;
    const loadingTask = getDocument({ data, password: props.password });
    task = loadingTask;
    const pdf = await loadingTask.promise;
    if (current !== version) {
      await loadingTask.destroy();
      return;
    }
    document.value = pdf;
    total.value = pdf.numPages;
    const firstPage = await pdf.getPage(1);
    if (current !== version) return;
    pageWidth.value = firstPage.getViewport({ scale: 1 }).width;
    page.value =
      props.selection?.page && props.selection.page <= pdf.numPages
        ? props.selection.page
        : 1;
    await nextTick();
    navigate(page.value);
  } catch (reason) {
    if (current === version)
      error.value =
        reason instanceof Error && reason.name === "PasswordException"
          ? (reason as Error & { code?: number }).code === 1
            ? "此 PDF 需要打开密码，请输入后点击确认密码"
            : "密码不正确，请修改后重新确认"
          : "预览加载失败，请检查 PDF 文件";
  } finally {
    if (current === version) loading.value = false;
  }
}
watch(() => [props.file, props.password], load, { immediate: true });
watch(scrollArea, (area, _old, cleanup) => {
  if (!area) return;
  const observer = new ResizeObserver(() => {
    viewWidth.value = area.clientWidth;
  });
  viewWidth.value = area.clientWidth;
  observer.observe(area);
  cleanup(() => observer.disconnect());
});
watch(
  [() => props.organizing, total],
  ([organizing, count]) => {
    if (organizing && count && !order.value)
      order.value = count === 1 ? "1" : "1-" + count;
  },
  { flush: "post" },
);
watch(
  () => props.selection,
  async () => {
    if (props.selection) {
      await nextTick();
      navigate(props.selection.page);
    }
  },
);
onBeforeUnmount(destroy);
</script>
<template>
  <PageOrganizer
    v-if="organizing && document && !error"
    :key="version"
    :pdf="document"
    :order="order"
    :rotation="rotation ?? 0"
    :edits="pageEdits"
    :name="exportName || file?.name || 'PDF'"
    @change="changeOrder"
    @reset="emit('resetEditor', '1-' + total)"
    @rename="exportName = $event"
  />
  <template v-else>
    <div class="preview-toolbar">
      <span class="section-label">文档预览</span>
      <div class="preview-actions"><slot name="actions" /></div>
    </div>
    <div ref="scrollArea" class="preview-scroll" @scroll.passive="scrolled">
      <p v-if="loading" class="preview-message">正在加载文档…</p>
      <p v-if="error" class="preview-message error" role="status">
        {{ error }}
      </p>
      <template v-if="document && !error">
        <PdfPage
          v-for="n in total"
          :key="version + ':' + n"
          :pdf="document"
          :number="n"
          :zoom="zoom"
          :selection="selection"
        />
      </template>
    </div>
    <div v-if="total && !error" class="preview-dock">
      <div class="preview-controls" aria-label="页码与缩放">
        <button
          type="button"
          aria-label="上一页"
          title="上一页"
          :disabled="page <= 1"
          @click="navigate(page - 1)"
        >
          <AppIcon name="left" />
        </button>
        <form class="page-jump" @submit.prevent="jump">
          <input
            v-model="pageInput"
            aria-label="跳转到页码"
            inputmode="numeric"
            @blur="jump"
          />
          <span>/ {{ total }}</span>
        </form>
        <button
          type="button"
          aria-label="下一页"
          title="下一页"
          :disabled="page >= total"
          @click="navigate(page + 1)"
        >
          <AppIcon name="right" />
        </button>
        <button
          type="button"
          aria-label="适应宽度"
          title="适应宽度"
          :aria-pressed="zoomSetting === 'fit'"
          @click="changeZoom('fit')"
        >
          <AppIcon name="fit" />
        </button>
        <select
          :value="zoomSetting"
          aria-label="预览缩放"
          @change="changeZoom(($event.target as HTMLSelectElement).value)"
        >
          <option value="fit">适应宽度</option>
          <option value="0.75">75%</option>
          <option value="1">100%</option>
          <option value="1.25">125%</option>
          <option value="1.5">150%</option>
        </select>
      </div>
    </div>
  </template>
</template>
