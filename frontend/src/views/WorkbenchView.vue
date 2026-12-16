<script setup lang="ts">
import {
  computed,
  nextTick,
  onBeforeUnmount,
  onMounted,
  reactive,
  ref,
  shallowRef,
  watch,
} from "vue";
import { useRoute, useRouter } from "vue-router";
import PdfOperationsPanel from "../components/PdfOperationsPanel.vue";
import ToolCatalog from "../components/ToolCatalog.vue";
import StudioMark from "../components/StudioMark.vue";
import { tools } from "../config/workbenchTools";
import {
  maxSourceBytes,
  maxSourceFiles,
  sourceBatchTooLarge,
  sourceProblem,
} from "../config/sourceFiles";
import AccountDialog from "../components/AccountDialog.vue";
import { chatSpace, useAccount } from "../composables/useAccount";
import { usePdfLibrary, type LibraryPdf } from "../composables/usePdfLibrary";
import AppIcon from "../components/AppIcon.vue";
import { useResizeHandle } from "../composables/useResizeHandle";
import PasswordInput from "../components/PasswordInput.vue";
import PdfPreview from "../components/PdfPreview.vue";
import DocumentPassword from "../components/DocumentPassword.vue";
import ResultPanel from "../components/ResultPanel.vue";
import FilePicker from "../components/FilePicker.vue";
import AiAssistant from "../components/AiAssistant.vue";
import { useDocument } from "../composables/useDocument";
import type { EditablePage, Selection } from "../types/pdf";
import type { Field } from "../api/pdf";
const account = useAccount();
const library = usePdfLibrary();
const accountOpen = ref(false);
const assistant = ref<InstanceType<typeof AiAssistant> | null>(null);
const route = useRoute(),
  router = useRouter(),
  tool = computed(() => String(route.params.tool || "text"));
const active = computed(
  () => tools.find((item) => item.id === tool.value) ?? tools[0]!,
);
const catalogOpen = ref(tool.value === "text");
const mobilePane = ref<"files" | "canvas" | "tools">("canvas");
const libraryHidden = ref(false);
const toolQuery = ref("");
const searchBox = ref<HTMLInputElement | null>(null);
const opsPanel = ref<InstanceType<typeof PdfOperationsPanel> | null>(null);
const imageTool = computed(() => tool.value === "images-to-pdf");
const wordTool = computed(() => tool.value === "word-to-pdf");
const pdfMode = computed(() => !imageTool.value && !wordTool.value);
const queueTool = computed(() => imageTool.value || tool.value === "merge");
const pdfs = shallowRef<File[]>([]);
const images = shallowRef<File[]>([]);
const word = shallowRef<File | null>(null);
const openingSaved = ref("");
const savedNotOpen = computed(() => {
  const open = new Set(pdfs.value.map(library.id));
  return library.entries.value.filter((entry) => !open.has(entry.id));
});
const sourceInfo = computed(() => {
  if (wordTool.value)
    return {
      library: "Word 文档",
      add: "添加 DOCX",
      choose: "选择 DOCX 文件",
      drop: "将 Word DOCX 拖入此处",
      accept:
        ".docx,application/vnd.openxmlformats-officedocument.wordprocessingml.document",
      icon: "word-to-pdf",
    };
  if (imageTool.value)
    return {
      library: "图片库",
      add: "添加图片",
      choose: "选择图片文件",
      drop: "将 PNG 或 JPEG 拖入此处",
      accept: "image/png,image/jpeg,.png,.jpg,.jpeg",
      icon: "images",
    };
  return {
    library: "PDF 文件库",
    add: "添加文件",
    choose: "选择 PDF 文件",
    drop: "将 PDF 拖入此处",
    accept: ".pdf,application/pdf",
    icon: "text",
  };
});
const imageIndex = ref(0);
const organizedPages = ref("");
// 分开保存选页范围和有顺序的编辑操作，返回同一工具时恢复该工具的草稿。
const ranges = ref<Record<string, string>>({});
const pages = computed({
  get: () =>
    tool.value === "organize"
      ? organizedPages.value
      : (ranges.value[tool.value] ?? ""),
  set: (value: string) => {
    if (tool.value === "organize") organizedPages.value = value;
    else ranges.value[tool.value] = value;
  },
});
const spaceRevision = ref(0);
const pageEdits = ref<EditablePage[] | null>(null);
const organizedName = ref("");
const rotation = ref(0);
const previewPage = ref(1);
const sourceError = ref("");
const {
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
} = useDocument();
const downloadName = computed(() =>
  tool.value === "organize" && organizedName.value
    ? organizedName.value
    : download.value?.name,
);
const workingFiles = computed({
  get: () =>
    wordTool.value
      ? word.value
        ? [word.value]
        : []
      : imageTool.value
        ? images.value
        : pdfs.value,
  set: (files: File[]) => {
    if (wordTool.value) {
      word.value = files[0] ?? null;
    } else if (imageTool.value) {
      const index = previewFile.value ? files.indexOf(previewFile.value) : -1;
      images.value = files;
      imageIndex.value = Math.max(0, index);
    } else {
      const added = files.filter((entry) => !pdfs.value.includes(entry));
      pdfs.value = files;
      if (!file.value || !files.includes(file.value))
        activatePdf(files[0] ?? null);
      for (const entry of added) void library.save(entry);
    }
  },
});
const previewFile = computed(() =>
  wordTool.value
    ? word.value
    : imageTool.value
      ? (images.value[imageIndex.value] ?? null)
      : file.value,
);
const previewImageUrl = ref("");
watch(
  () => (imageTool.value ? previewFile.value : null),
  (image, _previous, cleanup) => {
    previewImageUrl.value = image ? URL.createObjectURL(image) : "";
    if (previewImageUrl.value) {
      const url = previewImageUrl.value;
      cleanup(() => URL.revokeObjectURL(url));
    }
  },
);
const selectedIndex = computed(() =>
  wordTool.value
    ? word.value
      ? 0
      : -1
    : imageTool.value
      ? imageIndex.value
      : file.value
        ? pdfs.value.indexOf(file.value)
        : -1,
);
function showTool() {
  toolQuery.value = "";
  catalogOpen.value = false;
  mobilePane.value = "tools";
}
function showCatalog() {
  catalogOpen.value = true;
  mobilePane.value = "tools";
}
async function openTextSearch() {
  if (tool.value !== "text") await router.push("/text");
  showTool();
  mode.value = "keyword";
  await nextTick();
  workspaceElement.value
    ?.querySelector<HTMLInputElement>(".keyword-entry")
    ?.focus();
}
function shortcut(event: KeyboardEvent) {
  if (
    (!event.ctrlKey && !event.metaKey) ||
    document.querySelector("dialog[open]")
  )
    return;
  const key = event.key.toLowerCase();
  if (key === "k") {
    event.preventDefault();
    catalogOpen.value = true;
    const compact = window.matchMedia("(max-width: 850px)").matches;
    if (compact) mobilePane.value = "tools";
    void nextTick(() =>
      (compact
        ? workspaceElement.value?.querySelector<HTMLInputElement>(
            ".phone-search input",
          )
        : searchBox.value
      )?.focus(),
    );
  }
}
onMounted(() => {
  void account.refresh();
  window.addEventListener("keydown", shortcut);
});
onBeforeUnmount(() => window.removeEventListener("keydown", shortcut));
function locate(value: Selection) {
  selection.value = value;
  mobilePane.value = "canvas";
}
const workspaceElement = ref<HTMLElement | null>(null);
const previewWidth = ref<string | undefined>();
function setPreviewWidth(width: number) {
  const total = workspaceElement.value?.clientWidth ?? 0;
  if (total < 450) return;
  previewWidth.value =
    (Math.max(180, Math.min(width, total - 240)) / total) * 100 + "%";
}
const splitResize = useResizeHandle(() => {
  const width =
    workspaceElement.value
      ?.querySelector(".preview-panel")
      ?.getBoundingClientRect().width ?? 0;
  return (dx) => setPreviewWidth(width + dx);
});
function splitKey(e: KeyboardEvent) {
  if (e.key !== "ArrowLeft" && e.key !== "ArrowRight") return;
  e.preventDefault();
  setPreviewWidth(
    (workspaceElement.value
      ?.querySelector(".preview-panel")
      ?.getBoundingClientRect().width ?? 0) +
      (e.key === "ArrowRight" ? 20 : -20),
  );
}
const input = ref<HTMLInputElement | null>(null),
  dragging = ref(false),
  selection = ref<Selection | null>(null),
  mode = ref("extract");
const initialForm = () => ({
  preserveParagraphs: true,
  keyword: "",
  keywordCaseSensitive: false,
  pattern: "",
  flags: 0,
  format: "PNG",
  userPassword: "",
  ownerPassword: "",
  keyLength: 256,
  allowPrint: true,
  allowCopy: true,
  allowModify: true,
  certificatePassword: "",
  alias: "",
  reason: "",
  location: "",
  confirmRemoval: false,
  type: "TEXT",
  text: "",
  x: 60,
  y: 60,
  fontSize: 28,
  color: "#334155",
  width: 160,
  height: 100,
  angle: 30,
  opacity: 0.3,
});
const form = reactive(initialForm());
const certificate = ref<File | null>(null),
  trust = ref<File | null>(null),
  watermark = ref<File | null>(null);
let tableResultPages = "";
function resetSignature() {
  certificate.value = null;
  trust.value = null;
  form.certificatePassword = "";
  form.alias = "";
  form.reason = "";
  form.location = "";
  form.confirmRemoval = false;
}
watch(tool, () => {
  clear();
  sourceError.value = "";
  toolQuery.value = "";
  catalogOpen.value = false;
  selection.value = null;
  mode.value = tool.value === "signatures" ? "verify" : "extract";
  form.ownerPassword = "";
  form.userPassword = "";
  resetSignature();
});
watch(mode, () => {
  clear();
  selection.value = null;
  resetSignature();
});
watch(
  chatSpace,
  (space, previous) => {
    if (!previous && !account.user.value) return;
    // 切换空间时同时销毁子组件中的未提交密码、批注和文件选择器。
    spaceRevision.value++;
    Object.assign(form, initialForm());
    mode.value = tool.value === "signatures" ? "verify" : "extract";
    toolQuery.value = "";
    pdfs.value = [];
    images.value = [];
    word.value = null;
    imageIndex.value = 0;
    activatePdf(null);
    watermark.value = null;
    sourceError.value = "";
    openingSaved.value = "";
    if (!space) void account.refresh();
  },
  { flush: "sync" },
);
if (tool.value === "signatures") mode.value = "verify";
function activatePdf(value: File | null) {
  if (value && file.value === value) return;
  select(value);
  selection.value = null;
  previewPage.value = 1;
  organizedPages.value = "";
  ranges.value = {};
  tableResultPages = "";
  pageEdits.value = null;
  organizedName.value = "";
  rotation.value = 0;
  resetSignature();
  form.userPassword = "";
  form.ownerPassword = "";
}
function resetPageEditor(order: string) {
  pageEdits.value = null;
  organizedPages.value = order;
  organizedName.value = "";
  rotation.value = 0;
  clear();
}
function addPdfs(files: File[], save = true) {
  const extra = files.filter((entry) => !pdfs.value.includes(entry));
  for (const entry of extra) {
    const problem = sourceProblem(entry);
    if (problem) {
      sourceError.value = `“${entry.name}”：${problem}。`;
      return false;
    }
  }
  if (pdfs.value.length + extra.length > maxSourceFiles) {
    sourceError.value = "工作区最多打开 20 份 PDF，请先关闭一些文件。";
    return false;
  }
  if (
    tool.value === "merge" &&
    sourceBatchTooLarge([...pdfs.value, ...extra])
  ) {
    sourceError.value = "合并文件合计不能超过 50 MiB。";
    return false;
  }
  pdfs.value = [...pdfs.value, ...extra];
  activatePdf(files[0]!);
  catalogOpen.value = false;
  if (save) for (const entry of extra) void library.save(entry);
  return true;
}
async function restorePdf(value: File, current: () => boolean) {
  if (imageTool.value || wordTool.value) await router.push("/text");
  if (!current() || imageTool.value || wordTool.value) return false;
  sourceError.value = "";
  return addPdfs([value], false);
}
async function openSaved(entry: LibraryPdf) {
  if (openingSaved.value || (busy.value && queueTool.value)) return;
  const revision = spaceRevision.value;
  openingSaved.value = entry.id;
  sourceError.value = "";
  try {
    const saved = await library.open(entry);
    if (revision !== spaceRevision.value) return;
    library.remember(saved, entry.id);
    if (addPdfs([saved], false)) mobilePane.value = "canvas";
  } catch (cause) {
    if (revision === spaceRevision.value)
      sourceError.value =
        cause instanceof Error ? cause.message : "无法打开已保存的 PDF";
  } finally {
    if (revision === spaceRevision.value) openingSaved.value = "";
  }
}
function deleteSaved(entry: LibraryPdf) {
  if (window.confirm(`从当前文件库删除“${entry.name}”？`))
    void library.remove(entry);
}
function sizeLabel(size: number) {
  return size < 1024 * 1024
    ? (size / 1024).toFixed(1) + " KiB"
    : (size / 1024 / 1024).toFixed(2) + " MiB";
}
function openSource(index: number) {
  sourceError.value = "";
  if (imageTool.value) imageIndex.value = index;
  else if (!wordTool.value) activatePdf(pdfs.value[index] ?? null);
  mobilePane.value = "canvas";
}
function removeSource(index: number) {
  if (busy.value && queueTool.value) return;
  clear();
  workingFiles.value = workingFiles.value.filter(
    (_, current) => current !== index,
  );
}
function acceptFiles(files: File[]) {
  if (!files.length) return;
  sourceError.value = "";
  if (queueTool.value) {
    catalogOpen.value = false;
    opsPanel.value?.addFiles(files);
  } else if (wordTool.value) {
    const selected = files[0]!;
    const problem =
      files.length !== 1
        ? "一次只能转换一份 DOCX"
        : sourceProblem(selected, "word");
    if (problem) {
      sourceError.value = problem;
      return;
    }
    clear();
    word.value = selected;
    catalogOpen.value = false;
  } else {
    addPdfs(files);
  }
}
function choose(event: Event) {
  const target = event.target as HTMLInputElement;
  acceptFiles(Array.from(target.files || []));
  target.value = "";
}
function drop(event: DragEvent) {
  dragging.value = false;
  if (event.dataTransfer) acceptFiles(Array.from(event.dataTransfer.files));
}
const action = computed(() =>
  tool.value === "text" && mode.value !== "extract"
    ? "搜索文本"
    : tool.value === "signatures"
      ? { verify: "验证签名", sign: "签署文档", remove: "移除签名" }[
          mode.value
        ] || "验证签名"
      : active.value.action,
);
async function submit() {
  if (!file.value || busy.value) return;
  const fields: Record<string, Field> = {};
  if (["text", "tables", "watermark"].includes(tool.value))
    fields.pages = pages.value;
  let endpoint = tool.value;
  if (tool.value === "text") {
    if (mode.value !== "extract") {
      endpoint = "text/search";
      const isKeyword = mode.value === "keyword";
      fields.pattern = isKeyword
        ? form.keyword.replace(/[.*+?^${}()|[\]\\]/g, "\\$&")
        : form.pattern;
      fields.flags = isKeyword
        ? form.keywordCaseSensitive
          ? 0
          : 1
        : form.flags;
    } else fields.preserveParagraphs = form.preserveParagraphs;
  }
  if (tool.value === "tables") tableResultPages = pages.value;
  if (tool.value === "images") fields.format = form.format;
  if (tool.value === "encrypt")
    Object.assign(fields, {
      userPassword: form.userPassword,
      ownerPassword: form.ownerPassword,
      keyLength: form.keyLength,
      allowPrint: form.allowPrint,
      allowCopy: form.allowCopy,
      allowModify: form.allowModify,
    });
  if (tool.value === "signatures") {
    endpoint = `signatures/${mode.value}`;
    // 只允许当前操作需要的字段进入请求，空的可选参数不上传。
    fields.password = password.value || null;
    if (mode.value === "sign") {
      if (!certificate.value) return;
      fields.certificate = certificate.value;
      fields.certificatePassword = form.certificatePassword;
      fields.alias = form.alias || null;
      fields.reason = form.reason || null;
      fields.location = form.location || null;
    } else if (mode.value === "verify") {
      fields.trustCertificates = trust.value;
    } else if (mode.value === "remove" && form.confirmRemoval) {
      fields.password = null;
      fields.confirmRemoval = true;
    } else return;
  }
  if (tool.value === "watermark")
    Object.assign(fields, {
      type: form.type,
      text: form.text,
      image: watermark.value,
      x: form.x,
      y: form.y,
      fontSize: form.fontSize,
      rgb: parseInt(form.color.slice(1), 16),
      width: form.width,
      height: form.height,
      angle: form.angle,
      opacity: form.opacity,
    });
  await execute(endpoint, fields);
}
function csv(index: number) {
  void execute("tables/csv", { pages: tableResultPages, tableIndex: index });
}
async function openResult() {
  const revision = spaceRevision.value;
  const artifact = download.value;
  if (!artifact?.name.endsWith(".pdf")) return;
  if (pdfs.value.length >= maxSourceFiles) {
    sourceError.value = "工作区最多打开 20 份 PDF，请先关闭一些文件。";
    return;
  }
  if (artifact.blob.size > maxSourceBytes) {
    sourceError.value = "结果文件超过预览限制，请下载后打开。";
    return;
  }
  const resultFile = new File(
    [artifact.blob],
    downloadName.value ?? artifact.name,
    {
      type: "application/pdf",
    },
  );
  if (tool.value !== "text") await router.push("/text");
  if (revision !== spaceRevision.value) return;
  sourceError.value = "";
  if (addPdfs([resultFile])) mobilePane.value = "canvas";
}
</script>
<template>
  <div
    class="studio workbench"
    :class="{ 'library-collapsed': libraryHidden }"
    :data-pane="mobilePane"
  >
    <div class="mobile-bar">
      <StudioMark /><button
        v-for="pane in ['files', 'canvas', 'tools'] as const"
        :key="pane"
        type="button"
        :aria-pressed="mobilePane === pane"
        @click="mobilePane = pane"
      >
        {{ { files: "文件", canvas: "工作区", tools: "工具" }[pane] }}
      </button>
    </div>
    <nav class="studio-rail" aria-label="工作台导航">
      <RouterLink
        to="/text"
        class="rail-logo"
        aria-label="paperwork 工作台"
        @click="mobilePane = 'canvas'"
        ><StudioMark
      /></RouterLink>
      <button
        type="button"
        aria-label="文件栏"
        :title="libraryHidden ? '展开文件栏' : '收起文件栏'"
        :aria-pressed="!libraryHidden"
        @click="libraryHidden = !libraryHidden"
      >
        <AppIcon name="panel" />
      </button>
      <RouterLink
        to="/text"
        aria-label="阅读器"
        title="阅读器"
        :class="{ 'rail-current': tool === 'text' }"
        @click="showTool"
        ><AppIcon name="reader"
      /></RouterLink>
      <RouterLink
        to="/organize"
        aria-label="页面编辑器"
        title="页面编辑器"
        :class="{ 'rail-current': tool === 'organize' }"
        @click="showTool"
        ><AppIcon name="organize"
      /></RouterLink>
      <button
        type="button"
        aria-label="所有 PDF 工具"
        title="所有 PDF 工具"
        @click="showCatalog"
      >
        <AppIcon name="search" />
      </button>
      <div class="rail-spacer"></div>
      <button
        type="button"
        title="AI 阅读助手"
        aria-label="从侧栏打开 AI 阅读助手"
        @click="assistant?.open()"
      >
        <AppIcon name="idea" />
      </button>
      <a
        href="/swagger-ui/index.html"
        target="_blank"
        rel="noopener"
        aria-label="API 文档"
        title="API 文档"
        ><AppIcon name="info"
      /></a>
    </nav>
    <aside class="file-library" aria-label="工作区文件">
      <div class="library-brand">
        <RouterLink
          to="/text"
          aria-label="paperwork 工作台"
          @click="mobilePane = 'canvas'"
        >
          <b>paperwork</b>
        </RouterLink>
      </div>
      <div class="file-section">
        <div class="library-heading">
          <h2>
            {{ sourceInfo.library }}
            <small>{{
              workingFiles.length + (pdfMode ? savedNotOpen.length : 0)
            }}</small>
          </h2>
          <button
            class="add-source"
            type="button"
            :disabled="busy && queueTool"
            :aria-label="sourceInfo.add + '到文件库'"
            :title="sourceInfo.add"
            @click="input?.click()"
          >
            <AppIcon name="plus" />
          </button>
        </div>
        <p v-if="pdfMode" class="library-scope">
          {{ account.user.value ? "账户空间" : "游客空间 · 仅此会话可见" }}
        </p>
        <p
          v-if="pdfMode && library.loading.value"
          class="library-scope"
          role="status"
        >
          正在载入已保存的 PDF…
        </p>
        <div
          v-if="pdfMode && library.error.value"
          class="library-feedback"
          role="alert"
        >
          {{ library.error.value }}
          <button
            v-if="chatSpace"
            type="button"
            @click="library.refresh(chatSpace)"
          >
            刷新文件库
          </button>
        </div>
        <div
          v-if="!workingFiles.length && (!pdfMode || !savedNotOpen.length)"
          class="no-files"
        >
          <AppIcon name="files" /><b>暂无文件</b>
          <p>从电脑添加文件，或拖到工作区。</p>
        </div>
        <div
          v-for="(entry, i) in workingFiles"
          :key="i"
          class="source-row"
          :class="{ 'current-file': selectedIndex === i }"
        >
          <button
            type="button"
            class="source-item"
            :aria-pressed="selectedIndex === i"
            :title="entry.name"
            @click="openSource(i)"
          >
            <AppIcon :name="sourceInfo.icon" />
            <span
              ><strong>{{ entry.name }}</strong
              ><small
                >{{ sizeLabel(entry.size)
                }}<template v-if="pdfMode">{{
                  library.saving.has(entry)
                    ? " · 保存中"
                    : library.id(entry)
                      ? " · 已保存"
                      : " · 未保存"
                }}</template></small
              ></span
            >
          </button>
          <button
            v-if="pdfMode && !library.id(entry) && !library.saving.has(entry)"
            type="button"
            class="library-save"
            :aria-label="'保存到文件库：' + entry.name"
            @click="library.save(entry)"
          >
            保存
          </button>
          <button
            class="remove-source"
            type="button"
            :aria-label="'从文件库关闭第 ' + (i + 1) + ' 份文件'"
            :title="'关闭 ' + entry.name"
            :disabled="busy && queueTool"
            @click="removeSource(i)"
          >
            <AppIcon name="close" />
          </button>
        </div>
        <template v-if="pdfMode">
          <div
            v-for="entry in savedNotOpen"
            :key="entry.id"
            class="source-row saved-source"
          >
            <button
              class="source-item"
              type="button"
              :aria-label="'打开已保存 PDF：' + entry.name"
              :title="entry.name"
              :disabled="!!openingSaved || (busy && queueTool)"
              @click="openSaved(entry)"
            >
              <AppIcon name="text" />
              <span
                ><strong>{{ entry.name }}</strong
                ><small>{{
                  openingSaved === entry.id
                    ? "打开中…"
                    : sizeLabel(entry.size) + " · 已保存"
                }}</small></span
              >
            </button>
            <button
              class="remove-source"
              type="button"
              :aria-label="'从文件库删除：' + entry.name"
              :title="'从文件库删除 ' + entry.name"
              :disabled="!!openingSaved"
              @click="deleteSaved(entry)"
            >
              <AppIcon name="close" />
            </button>
          </div>
        </template>
      </div>
    </aside>
    <button
      class="account-entry studio-account"
      type="button"
      :aria-label="account.user.value ? '账户设置' : '登录'"
      :title="account.user.value?.displayName || '登录'"
      @click="accountOpen = true"
    >
      <AppIcon name="user" /><span>{{
        account.user.value?.displayName || "登录"
      }}</span>
    </button>
    <input
      ref="input"
      type="file"
      class="visually-hidden"
      tabindex="-1"
      :multiple="!wordTool"
      :accept="sourceInfo.accept"
      :aria-label="sourceInfo.choose"
      @change="choose"
    />
    <main
      ref="workspaceElement"
      class="workspace"
      :style="{ '--preview-width': previewWidth }"
    >
      <section
        class="preview-panel"
        :class="{ dragging, 'is-empty': !previewFile }"
        aria-label="文档预览区"
        @dragover.prevent="dragging = true"
        @dragleave.prevent="dragging = false"
        @drop.prevent="drop"
      >
        <div class="canvas-topbar" :class="{ floating: !previewFile }">
          <div v-if="previewFile" class="view-switch" aria-label="视图与工具">
            <RouterLink
              to="/text"
              aria-label="阅读器"
              :class="{ current: tool === 'text' }"
              @click="mobilePane = 'canvas'"
              ><AppIcon name="reader" /><span>阅读器</span></RouterLink
            >
            <RouterLink
              v-if="!imageTool && !wordTool"
              to="/organize"
              aria-label="页面编辑器"
              :class="{ current: tool === 'organize' }"
              @click="mobilePane = 'canvas'"
              ><AppIcon name="organize" /><span>页面编辑器</span></RouterLink
            >
          </div>
          <label class="studio-search"
            ><AppIcon name="search" />
            <input
              ref="searchBox"
              v-model="toolQuery"
              type="search"
              aria-label="搜索工具"
              placeholder="搜索 PDF 工具…"
              @focus="catalogOpen = true"
              @input="catalogOpen = true"
            />
            <kbd aria-hidden="true">Ctrl K</kbd>
          </label>
          <button
            class="compact-tools"
            type="button"
            aria-label="打开工具目录"
            @click="showCatalog"
          >
            <AppIcon name="search" />
          </button>
          <a
            v-if="download && tool !== 'text'"
            class="toolbar-download"
            :href="download.url"
            :download="downloadName"
            aria-label="下载当前结果"
            title="下载当前结果"
            ><AppIcon name="download"
          /></a>
        </div>
        <p v-if="sourceError" class="source-error error-banner" role="alert">
          {{ sourceError }}
        </p>
        <template v-if="previewFile">
          <template v-if="imageTool">
            <div class="preview-toolbar">
              <span class="section-label">图片预览</span
              ><span>{{ imageIndex + 1 }} / {{ workingFiles.length }}</span>
            </div>
            <div class="image-stage">
              <img :src="previewImageUrl" :alt="previewFile.name" />
            </div>
          </template>
          <div v-else-if="wordTool" class="studio-landing word-source">
            <AppIcon name="word-to-pdf" />
            <h2>{{ previewFile.name }}</h2>
            <p>DOCX 文档已就绪，转换后可在阅读器中预览 PDF。</p>
          </div>
          <PdfPreview
            v-else
            v-model:order="organizedPages"
            v-model:page-edits="pageEdits"
            v-model:export-name="organizedName"
            :file="previewFile"
            :password="password"
            :selection="selection"
            :organizing="tool === 'organize'"
            :rotation="rotation"
            @order-changed="clear"
            @reset-editor="resetPageEditor"
            @page-changed="previewPage = $event"
          >
            <template #actions>
              <button
                type="button"
                aria-label="在 PDF 中搜索"
                title="在 PDF 中搜索"
                @click="openTextSearch"
              >
                <AppIcon name="search" />
              </button>
              <RouterLink
                to="/annotate"
                aria-label="添加文字便签"
                title="添加文字便签"
                @click="showTool"
                ><AppIcon name="annotate"
              /></RouterLink>
              <RouterLink
                to="/info"
                aria-label="查看文档信息"
                title="查看文档信息"
                @click="showTool"
                ><AppIcon name="info"
              /></RouterLink>
            </template>
          </PdfPreview>
        </template>
        <div v-else class="studio-landing">
          <StudioMark />
          <div class="landing-wordmark">paperwork</div>
          <button
            type="button"
            class="primary landing-open"
            :disabled="busy && queueTool"
            @click="input?.click()"
          >
            <AppIcon name="plus" />{{ sourceInfo.add }}
          </button>
          <h2>
            {{ sourceInfo.drop }}
          </h2>
          <small>{{
            queueTool ? "最多 20 份文件，合计 50 MiB" : "单份文件最大 50 MiB"
          }}</small>
        </div>
      </section>
      <div
        class="workspace-splitter"
        role="separator"
        aria-label="调整预览与操作区宽度"
        aria-orientation="vertical"
        tabindex="0"
        @pointerdown="splitResize.down"
        @pointermove="splitResize.move"
        @pointerup="splitResize.end"
        @pointercancel="splitResize.end"
        @lostpointercapture="splitResize.end"
        @keydown="splitKey"
      />
      <aside class="studio-tools" aria-label="PDF 工具">
        <header class="tools-title">
          <div>
            <AppIcon :name="catalogOpen ? 'organize' : active.id" />
            <h1>{{ catalogOpen ? "PDF 工具" : active.title }}</h1>
          </div>
          <span v-if="catalogOpen" class="tool-count"
            >{{ tools.length }} 项</span
          >
          <button v-else type="button" class="all-tools" @click="showCatalog">
            全部工具 <span aria-hidden="true">›</span>
          </button>
        </header>
        <label v-if="catalogOpen" class="studio-search phone-search"
          ><AppIcon name="search" />
          <input
            v-model="toolQuery"
            type="search"
            aria-label="筛选工具"
            placeholder="搜索 PDF 工具…"
          />
        </label>
        <ToolCatalog
          v-show="catalogOpen"
          :tool="tool"
          :query="toolQuery"
          @choose="showTool"
          @reset="toolQuery = ''"
        />
        <div v-show="!catalogOpen" class="tool-details">
          <p class="active-hint">{{ active.hint }}</p>
          <div :key="spaceRevision" class="operation-panel">
            <div v-if="error" class="error-banner" role="alert">
              {{ error }}
            </div>
            <PdfOperationsPanel
              v-if="active.operation"
              :key="tool"
              ref="opsPanel"
              v-model:password="password"
              v-model:pages="pages"
              v-model:rotation="rotation"
              v-model:sources="workingFiles"
              :tool="tool"
              :file="wordTool ? word : file"
              :page-edits="pageEdits"
              :busy="busy"
              :current-page="previewPage"
              @execute="execute"
              @invalidate="clear"
            />
            <form v-else class="parameters" @submit.prevent="submit">
              <div class="panel-heading">
                <h2>处理设置</h2>
              </div>
              <fieldset :disabled="busy">
                <DocumentPassword v-model="password" :document="file" />
                <label
                  v-if="['text', 'tables', 'watermark'].includes(tool)"
                  class="field"
                  >页码范围<input
                    v-model="pages"
                    placeholder="全部页，例如 1,3-5"
                /></label>
                <template v-if="tool === 'text'"
                  ><div class="segmented">
                    <button
                      type="button"
                      :class="{ active: mode === 'extract' }"
                      :aria-pressed="mode === 'extract'"
                      @click="mode = 'extract'"
                    >
                      文本提取</button
                    ><button
                      type="button"
                      :class="{ active: mode === 'keyword' }"
                      :aria-pressed="mode === 'keyword'"
                      @click="mode = 'keyword'"
                    >
                      关键词搜索</button
                    ><button
                      type="button"
                      :class="{ active: mode === 'search' }"
                      :aria-pressed="mode === 'search'"
                      @click="mode = 'search'"
                    >
                      正则搜索
                    </button>
                  </div>
                  <label v-if="mode === 'extract'" class="check-field"
                    ><input
                      v-model="form.preserveParagraphs"
                      type="checkbox"
                    />保留段落结构</label
                  ><template v-else-if="mode === 'keyword'">
                    <label class="field">
                      关键词<input
                        v-model="form.keyword"
                        class="keyword-entry"
                        required
                        placeholder="输入关键词"
                      />
                      <small>标点和括号按原样匹配。</small>
                    </label>
                    <label class="check-field">
                      <input
                        v-model="form.keywordCaseSensitive"
                        type="checkbox"
                      />
                      区分大小写
                    </label> </template
                  ><template v-else
                    ><label class="field"
                      >正则表达式<input
                        v-model="form.pattern"
                        required
                        placeholder="输入搜索表达式" /></label
                    ><label class="field"
                      >匹配方式<select v-model.number="form.flags">
                        <option :value="0">区分大小写</option>
                        <option :value="1">忽略大小写</option>
                        <option :value="4">多行匹配</option>
                        <option :value="2">点匹配换行</option>
                      </select></label
                    ></template
                  ></template
                >
                <p v-if="tool === 'tables'" class="parameter-note">
                  识别横竖线构成的规则表格，支持单元格文本及 CSV 导出。
                </p>
                <label v-if="tool === 'images'" class="field"
                  >图片格式<select v-model="form.format">
                    <option>PNG</option>
                    <option>JPG</option></select
                  ><small>压缩包包含原始流、转换图片和来源清单。</small></label
                >
                <template v-if="tool === 'encrypt'"
                  ><label class="field"
                    >用户密码<PasswordInput
                      v-model="form.userPassword"
                      aria-label="用户密码"
                      autocomplete="new-password" /></label
                  ><label class="field"
                    >所有者密码<PasswordInput
                      v-model="form.ownerPassword"
                      aria-label="所有者密码"
                      required
                      autocomplete="new-password" /></label
                  ><label class="field"
                    >加密强度<select v-model.number="form.keyLength">
                      <option :value="256">AES 256 位</option>
                      <option :value="128">AES 128 位</option>
                    </select></label
                  >
                  <div class="permissions">
                    <label class="check-field"
                      ><input
                        v-model="form.allowPrint"
                        type="checkbox"
                      />允许打印</label
                    ><label class="check-field"
                      ><input
                        v-model="form.allowCopy"
                        type="checkbox"
                      />允许复制内容</label
                    ><label class="check-field"
                      ><input
                        v-model="form.allowModify"
                        type="checkbox"
                      />允许修改</label
                    >
                  </div></template
                >
                <template v-if="tool === 'signatures'"
                  ><div class="segmented">
                    <button
                      type="button"
                      :class="{ active: mode === 'verify' }"
                      @click="mode = 'verify'"
                    >
                      验证</button
                    ><button
                      type="button"
                      :class="{ active: mode === 'sign' }"
                      @click="mode = 'sign'"
                    >
                      签署</button
                    ><button
                      type="button"
                      :class="{ active: mode === 'remove' }"
                      @click="mode = 'remove'"
                    >
                      移除
                    </button>
                  </div>
                  <template v-if="mode === 'sign'"
                    ><label class="field"
                      >签名证书（PKCS#12）<FilePicker
                        v-model="certificate"
                        label="签名证书（PKCS#12）"
                        accept=".p12,.pfx"
                        required /></label
                    ><label class="field"
                      >证书密码<PasswordInput
                        v-model="form.certificatePassword"
                        aria-label="证书密码"
                        autocomplete="off" /></label
                    ><label class="field"
                      >证书别名 <span class="optional">可选</span
                      ><input v-model="form.alias" /></label
                    ><label class="field"
                      >签署原因<input v-model="form.reason" /></label
                    ><label class="field"
                      >签署地点<input
                        v-model="form.location" /></label></template
                  ><template v-else-if="mode === 'verify'"
                    ><label class="field"
                      >信任证书 <span class="optional">可选</span
                      ><FilePicker
                        v-model="trust"
                        label="信任证书"
                        accept=".cer,.crt,.pem"
                    /></label>
                    <p class="parameter-note">
                      分别检查完整性、后续修订、证书有效期与信任。未提供信任证书时不判定可信，未启用在线吊销检查。
                    </p></template
                  ><template v-else
                    ><p class="parameter-note">
                      生成移除全部签名的新副本。移除签名会改变文档，并影响其真实性与完整性验证。仅支持未加密文档，原文件保持不变。
                    </p>
                    <label class="check-field"
                      ><input
                        v-model="form.confirmRemoval"
                        type="checkbox"
                        required
                      />确认移除副本中的全部签名</label
                    ></template
                  ></template
                >
                <template v-if="tool === 'watermark'"
                  ><label class="field"
                    >水印类型<select v-model="form.type">
                      <option value="TEXT">文字水印</option>
                      <option value="IMAGE">图片水印</option>
                    </select></label
                  ><template v-if="form.type === 'TEXT'"
                    ><label class="field"
                      >水印文字<input
                        v-model="form.text"
                        required
                        maxlength="512"
                        placeholder="输入水印文字"
                    /></label>
                    <div class="field-grid">
                      <label class="field"
                        >字号<input
                          v-model.number="form.fontSize"
                          type="number"
                          min="1"
                          max="500"
                          required /></label
                      ><label class="field"
                        >颜色<input v-model="form.color" type="color"
                      /></label></div></template
                  ><template v-else
                    ><label class="field"
                      >水印图片<FilePicker
                        v-model="watermark"
                        label="水印图片"
                        accept="image/png,image/jpeg"
                        required
                    /></label>
                    <div class="field-grid">
                      <label class="field"
                        >最大宽度<input
                          v-model.number="form.width"
                          type="number"
                          min="1"
                          max="10000" /></label
                      ><label class="field"
                        >最大高度<input
                          v-model.number="form.height"
                          type="number"
                          min="1"
                          max="10000"
                      /></label></div
                  ></template>
                  <div class="field-grid">
                    <label class="field"
                      >位置 X<input
                        v-model.number="form.x"
                        type="number"
                        step="any"
                        required /></label
                    ><label class="field"
                      >位置 Y<input
                        v-model.number="form.y"
                        type="number"
                        step="any"
                        required /></label
                    ><label class="field"
                      >角度<input
                        v-model.number="form.angle"
                        type="number"
                        min="-360"
                        max="360"
                        required /></label
                    ><label class="field"
                      >不透明度<input
                        v-model.number="form.opacity"
                        type="number"
                        min="0"
                        max="1"
                        step="0.05"
                        required
                    /></label>
                  </div>
                  <p class="parameter-note">
                    位置采用 PDF 原始坐标轴，通常以左下角为原点。
                  </p></template
                >
                <div v-if="tool === 'info'" class="info-settings">
                  <h3>读取范围</h3>
                  <div class="scope-choice">
                    <span class="scope-radio"></span>
                    <div>
                      <strong>整份文档</strong><small>读取全部页面信息</small>
                    </div>
                  </div>
                  <p class="parameter-note">
                    读取文档元数据、书签、批注及 XMP 信息。
                  </p>
                  <h3>返回内容</h3>
                  <div class="response-chips">
                    <span
                      v-for="label in [
                        '标准元数据',
                        '自定义元数据',
                        '书签目录',
                        '批注位置',
                        'XMP',
                        '诊断信息',
                      ]"
                      :key="label"
                      >{{ label }}</span
                    >
                  </div>
                </div>
                <button
                  type="submit"
                  class="primary run-button"
                  :aria-label="busy ? '正在处理…' : action"
                  :disabled="!file || busy"
                >
                  <span v-if="busy" class="spinner"></span
                  ><AppIcon
                    v-else
                    :name="tool === 'signatures' ? 'signatures' : 'arrow'"
                  />{{ busy ? "正在处理…" : action }}
                </button>
              </fieldset>
            </form>
          </div>
          <section class="results" aria-live="polite">
            <ResultPanel
              :tool="tool"
              :mode="mode"
              :result="result"
              :completed="completed"
              :busy="busy"
              @locate="locate"
              @csv="csv"
            >
              <template #text-actions>
                <a
                  v-if="download"
                  class="text-button"
                  :href="download.url"
                  :download="download.name"
                  >下载 TXT</a
                >
              </template>
            </ResultPanel>
            <a
              v-if="download && tool !== 'text'"
              class="download-card"
              :href="download.url"
              :download="downloadName"
              ><span class="download-icon"><AppIcon name="download" /></span
              ><span
                ><strong>下载处理结果</strong><small>{{ downloadName }}</small
                ><small v-if="download.note">{{ download.note }}</small></span
              ><AppIcon name="arrow"
            /></a>
            <button
              v-if="download?.name.endsWith('.pdf')"
              type="button"
              class="secondary reopen-result"
              @click="openResult"
            >
              <AppIcon name="reader" /> 在阅读器打开结果
            </button>
          </section>
        </div>
      </aside>
    </main>
  </div>
  <AccountDialog :open="accountOpen" @close="accountOpen = false" />
  <AiAssistant
    ref="assistant"
    :file="file"
    :password="password"
    :restore-file="restorePdf"
    @locate="locate"
    @password="password = $event"
  />
</template>
