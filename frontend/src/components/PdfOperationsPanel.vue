<script setup lang="ts">
import { computed, ref, watch } from "vue";
import type { Field } from "../api/pdf";
import type { EditablePage } from "../types/pdf";
import {
  maxSourceFiles,
  sourceBatchTooLarge,
  sourceProblem,
} from "../config/sourceFiles";
import AppIcon from "./AppIcon.vue";
import DocumentPassword from "./DocumentPassword.vue";

const props = defineProps<{
  tool: string;
  file: File | null;
  busy: boolean;
  currentPage?: number;
  pageEdits?: EditablePage[] | null;
}>();
const password = defineModel<string>("password", { default: "" });
const queue = defineModel<File[]>("sources", { required: true });
const pages = defineModel<string>("pages", { default: "" });
const rotation = defineModel<number>("rotation", { default: 0 });
const emit = defineEmits<{
  execute: [
    endpoint: string,
    fields: Record<string, Field>,
    sources?: File | File[],
  ];
  invalidate: [];
}>();
const actions: Record<string, string> = {
  annotate: "写入批注",
  merge: "合并 PDF",
  split: "拆分并打包",
  organize: "生成整理后的 PDF",
  "pdf-to-images": "导出页面图片",
  "images-to-pdf": "生成 PDF",
  "word-to-pdf": "转换为 PDF",
  "pdf-to-word": "导出 Word",
};
const isMerge = computed(() => props.tool === "merge");
const isQueue = computed(() => isMerge.value || props.tool === "images-to-pdf");
const queueError = ref("");
const chooser = ref<HTMLInputElement | null>(null);
const page = ref(props.currentPage ?? 1),
  text = ref(""),
  cuts = ref("");
const format = ref("PNG");
watch(
  () => props.file,
  () => {
    page.value = props.currentPage ?? 1;
    cuts.value = "";
    text.value = "";
  },
);
const minFiles = computed(() => (isMerge.value ? 2 : 1));
const withinLimits = computed(
  () =>
    queue.value.length <= maxSourceFiles && !sourceBatchTooLarge(queue.value),
);
const ready = computed(() => {
  if (props.busy) return false;
  if (isQueue.value)
    return queue.value.length >= minFiles.value && withinLimits.value;
  if (!props.file) return false;
  if (props.tool === "annotate")
    return (
      Number.isInteger(page.value) && page.value > 0 && !!text.value.trim()
    );
  if (props.tool === "split") return !!cuts.value.trim();
  if (props.tool === "organize")
    return !!props.pageEdits?.length || !!pages.value.trim();
  return ["pdf-to-images", "word-to-pdf", "pdf-to-word"].includes(props.tool);
});

function updateQueue(next: File[]) {
  queueError.value = "";
  emit("invalidate");
  queue.value = next;
}

function addFiles(files: File[]) {
  if (!isQueue.value || props.busy || !files.length) return;
  for (const file of files) {
    const problem = sourceProblem(file, isMerge.value ? "pdf" : "image");
    if (problem) {
      queueError.value = `未添加“${file.name}”：${problem}。`;
      return;
    }
  }
  const next = [...queue.value, ...files];
  if (next.length > maxSourceFiles || sourceBatchTooLarge(next)) {
    queueError.value = "每次最多 20 份文件，合计不能超过 50 MiB。";
    return;
  }
  updateQueue(next);
}
defineExpose({ addFiles });

function pick(event: Event) {
  const input = event.target as HTMLInputElement;
  addFiles(Array.from(input.files || []));
  input.value = "";
}
function move(index: number, offset: number) {
  const next = queue.value.slice();
  next.splice(index + offset, 0, next.splice(index, 1)[0]);
  updateQueue(next);
}
function submit() {
  if (!ready.value) return;
  switch (props.tool) {
    case "annotate":
      emit("execute", "annotations", {
        page: page.value,
        text: text.value.trim(),
        password: null,
      });
      break;
    case "split":
      emit("execute", "pages/split", {
        cuts: cuts.value.trim(),
        password: null,
      });
      break;
    case "organize":
      emit("execute", "pages/organize", {
        pages: pages.value.trim(),
        rotation: rotation.value,
        ...(props.pageEdits
          ? {
              pageEdits: props.pageEdits
                .map(({ number, rotation }) => `${number}@${rotation}`)
                .join(","),
            }
          : {}),
        password: null,
      });
      break;
    case "pdf-to-images":
      emit("execute", "convert/pdf-to-images", {
        pages: pages.value.trim(),
        format: format.value,
      });
      break;
    case "pdf-to-word":
      emit("execute", "convert/pdf-to-word", { pages: pages.value.trim() });
      break;
    case "word-to-pdf":
      if (props.file) emit("execute", "convert/word-to-pdf", {}, props.file);
      break;
    case "merge":
    case "images-to-pdf":
      emit(
        "execute",
        isMerge.value ? "pages/merge" : "convert/images-to-pdf",
        {},
        queue.value.slice(),
      );
      break;
  }
}
</script>

<template>
  <form class="parameters pdf-operations" @submit.prevent="submit">
    <div class="panel-heading"><h2>处理设置</h2></div>
    <fieldset :disabled="busy">
      <template v-if="isQueue">
        <div class="queue-heading">
          <strong>文件顺序</strong
          ><span>{{ queue.length }} / {{ maxSourceFiles }}</span>
        </div>
        <p class="parameter-note">
          {{
            isMerge
              ? "合并至少两份 PDF。结果按以下顺序排列。"
              : "每张图片生成一页 PDF，按以下顺序装订。"
          }}
        </p>
        <ol v-if="queue.length" class="file-order" aria-label="输出顺序">
          <li v-for="(entry, index) in queue" :key="index">
            <span class="queue-number">{{ index + 1 }}</span>
            <span class="queue-name" :title="entry.name">{{ entry.name }}</span>
            <button
              type="button"
              :aria-label="`上移第 ${index + 1} 个文件`"
              :disabled="index === 0"
              @click="move(index, -1)"
            >
              ↑
            </button>
            <button
              type="button"
              :aria-label="`下移第 ${index + 1} 个文件`"
              :disabled="index === queue.length - 1"
              @click="move(index, 1)"
            >
              ↓
            </button>
            <button
              type="button"
              :aria-label="`移除第 ${index + 1} 个文件`"
              @click="updateQueue(queue.filter((_, i) => i !== index))"
            >
              ×
            </button>
          </li>
        </ol>
        <button
          class="secondary queue-add"
          type="button"
          @click="chooser?.click()"
        >
          <AppIcon name="upload" />{{ isMerge ? "添加 PDF 文件" : "添加图片" }}
        </button>
        <input
          ref="chooser"
          class="visually-hidden"
          tabindex="-1"
          type="file"
          multiple
          :accept="
            isMerge
              ? '.pdf,application/pdf'
              : '.png,.jpg,.jpeg,image/png,image/jpeg'
          "
          :aria-label="isMerge ? '选择要合并的 PDF' : '选择 PNG 或 JPEG 图片'"
          @change="pick"
        />
        <p class="parameter-note">
          最多 20 份，合计 50 MiB。{{
            isMerge
              ? "使用未加密、未签名且不含表单的 PDF。"
              : "支持 PNG、JPEG，单张最多 1600 万像素。"
          }}
        </p>
        <p v-if="queueError || !withinLimits" class="error-banner" role="alert">
          {{ queueError || "文件数量或总大小已超限，请移除部分文件。" }}
        </p>
      </template>
      <template v-else-if="tool === 'annotate'">
        <label class="field"
          >批注页码<input
            v-model.number="page"
            type="number"
            min="1"
            step="1"
            required
            @input="emit('invalidate')"
        /></label>
        <label class="field"
          >批注内容<textarea
            v-model="text"
            required
            maxlength="2000"
            rows="4"
            placeholder="输入要保存在页面上的文字批注"
            @input="emit('invalidate')"
          /><small>{{ text.length }} / 2000</small></label
        >
        <p class="parameter-note">
          将文字便笺写入 PDF
          副本，可在支持批注的阅读器中打开。仅支持未加密、未签名的 PDF。
        </p>
      </template>
      <template v-else-if="tool === 'split'">
        <label class="field"
          >切分位置<input
            v-model="cuts"
            placeholder="例如 2,5"
            required
            @input="emit('invalidate')"
          />
          <small
            >从小到大填写页码。例如 2,5 表示分别在第 2 页和第 5
            页之后分开；最后一页无需填写。</small
          ></label
        >
        <p class="parameter-note">
          各段 PDF 按原页序打包为 ZIP。使用未加密、未签名且不含表单的 PDF。
        </p>
      </template>
      <template v-else-if="tool === 'organize'">
        <p v-if="pageEdits" class="parameter-note">
          按预览区排列导出 {{ pageEdits.length }} 页。恢复原稿后可按页码编辑。
        </p>
        <label v-else class="field"
          >保留页面及顺序<input
            v-model="pages"
            required
            placeholder="例如 3,1-2"
            @input="emit('invalidate')"
          />
          <small
            >按填写顺序生成副本。未列出的页面将移除，同一页只可填写一次。</small
          ></label
        >
        <label class="field"
          >顺时针旋转<select
            v-model.number="rotation"
            @change="emit('invalidate')"
          >
            <option :value="0">保留原方向</option>
            <option :value="90">90°</option>
            <option :value="180">180°</option>
            <option :value="270">270°</option></select
          ><small>旋转角度加在所有保留页的原方向上。</small></label
        >
        <p class="parameter-note">使用未加密、未签名且不含表单的 PDF。</p>
      </template>
      <template v-else-if="tool === 'pdf-to-images' || tool === 'pdf-to-word'">
        <DocumentPassword
          v-model="password"
          :document="file"
          @update:model-value="emit('invalidate')"
        />
        <label class="field"
          >导出页面<input
            v-model="pages"
            placeholder="全部页，例如 1,3-5"
            @input="emit('invalidate')"
        /></label>
        <label v-if="tool === 'pdf-to-images'" class="field"
          >图片格式<select v-model="format" @change="emit('invalidate')">
            <option>PNG</option>
            <option>JPEG</option>
          </select></label
        >
        <p v-if="tool === 'pdf-to-images'" class="parameter-note">
          以 144 DPI 将整页渲染为图片，按页打包为 ZIP。
        </p>
        <p v-else class="parameter-note">
          导出可编辑的文字和段落，按原页分隔。不复刻图片、表格版式，不识别扫描图片中的文字。
        </p>
      </template>
      <template v-else-if="tool === 'word-to-pdf'">
        <p class="parameter-note">
          支持无宏的 DOCX 文件。文档中嵌入的表格和图片随页面排版导出。
        </p>
      </template>
      <button type="submit" class="primary run-button" :disabled="!ready">
        <span v-if="busy" class="spinner"></span
        ><AppIcon v-else name="arrow" />{{ busy ? "正在处理…" : actions[tool] }}
      </button>
    </fieldset>
  </form>
</template>

<style scoped>
.pdf-operations textarea {
  display: block;
  width: 100%;
  min-height: 6rem;
  margin-top: 7px;
  padding: 10px 11px;
  resize: vertical;
  font: inherit;
  font-weight: 400;
  color: inherit;
  border: 1px solid #dfe5ee;
  border-radius: 6px;
  background: #fcfdff;
}
.queue-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: 13px;
}
.queue-heading span,
.queue-number {
  color: #65748a;
  font-variant-numeric: tabular-nums;
  font-size: 11px;
}
.file-order {
  list-style: none;
  padding: 0;
  margin: 0 0 12px;
}
.file-order li {
  display: flex;
  align-items: center;
  gap: 4px;
  min-width: 0;
  padding: 7px 0;
  border-bottom: 1px solid #e6eaf0;
  font-size: 12px;
}
.queue-number {
  text-align: center;
  min-width: 1.4em;
}
.queue-name {
  flex: 1;
  min-width: 0;
  overflow-wrap: anywhere;
}
.file-order button {
  flex: none;
  min-width: 26px;
  min-height: 28px;
  border-radius: 4px;
  font-size: 16px;
}
.file-order button:disabled {
  opacity: 0.35;
}
.file-order button:hover:not(:disabled) {
  background: #edf3fd;
}
.queue-add {
  width: 100%;
  justify-content: center;
}
</style>
