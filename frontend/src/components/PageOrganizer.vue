<script setup lang="ts">
import { computed, nextTick, ref, shallowRef } from "vue";
import type { PDFDocumentProxy } from "pdfjs-dist";
import type { EditablePage } from "../types/pdf";
import AppIcon from "./AppIcon.vue";
import PdfThumbnail from "./PdfThumbnail.vue";

const props = defineProps<{
  pdf: PDFDocumentProxy;
  order: string;
  rotation: number;
  edits: EditablePage[] | null;
  name: string;
}>();
const emit = defineEmits<{
  change: [pages: EditablePage[] | null];
  reset: [];
  rename: [name: string];
}>();
const outputLimit = 300;
const actions = [
  { id: "left", label: "左旋", icon: "undo" },
  { id: "right", label: "右旋", icon: "redo" },
  { id: "copy", label: "复制", icon: "duplicate" },
  { id: "remove", label: "删除", icon: "trash" },
] as const;
type Action = (typeof actions)[number]["id"];
let nextId = Math.max(
  props.pdf.numPages,
  ...(props.edits ?? []).map(({ id }) => id),
);

const tiles = computed(() => {
  if (props.edits) return props.edits;
  const pages: EditablePage[] = [];
  const seen = new Set<number>();
  for (const part of (props.order.trim() || `1-${props.pdf.numPages}`).split(
    ",",
  )) {
    const match = /^(\d+)(?:\s*-\s*(\d+))?$/.exec(part.trim());
    if (!match) return null;
    const first = Number(match[1]);
    const last = Number(match[2] ?? match[1]);
    if (first < 1 || last < first || last > props.pdf.numPages) return null;
    for (let number = first; number <= last; number++) {
      if (seen.has(number)) return null;
      seen.add(number);
      pages.push({ id: number, number, rotation: 0 });
    }
  }
  return pages;
});
const previous = shallowRef<(EditablePage[] | null)[]>([]);
const following = shallowRef<(EditablePage[] | null)[]>([]);
const selected = shallowRef(new Set<number>());
const picked = computed(() =>
  (tiles.value ?? []).filter(({ id }) => selected.value.has(id)),
);
const changed = computed(
  () =>
    !!tiles.value &&
    (!!props.edits ||
      props.rotation !== 0 ||
      tiles.value.length !== props.pdf.numPages ||
      tiles.value.some((item, index) => item.number !== index + 1)),
);
const wraps = ref(true);
const zooms = [154, 202, 248];
const zoom = ref(1);
const size = computed(() => zooms[zoom.value]!);
const moving = ref<number | null>(null);
const over = ref<number | null>(null);
const dialog = ref<HTMLDialogElement | null>(null);
const previewIndex = ref(0);
const previewPage = computed(() => tiles.value?.[previewIndex.value]);
const renaming = ref(false);
const renameValue = ref("");
const nameInput = ref<HTMLInputElement | null>(null);

function apply(pages: EditablePage[]) {
  previous.value = [...previous.value.slice(-49), props.edits];
  following.value = [];
  emit("change", pages);
}
function undo() {
  if (!previous.value.length) return;
  following.value = [props.edits, ...following.value];
  emit("change", previous.value.at(-1) ?? null);
  previous.value = previous.value.slice(0, -1);
}
function redo() {
  if (!following.value.length) return;
  previous.value = [...previous.value, props.edits];
  emit("change", following.value[0] ?? null);
  following.value = following.value.slice(1);
}
function reset() {
  previous.value = [];
  following.value = [];
  selected.value = new Set();
  emit("reset");
}
function choose(id: number, checked: boolean) {
  const next = new Set(selected.value);
  if (checked) next.add(id);
  else next.delete(id);
  selected.value = next;
}
function all() {
  selected.value = new Set(
    picked.value.length === tiles.value?.length
      ? []
      : tiles.value?.map(({ id }) => id),
  );
}
function actionDisabled(action: Action, count: number) {
  const total = tiles.value?.length ?? 0;
  return action === "remove"
    ? count >= total
    : action === "copy" && count + total > outputLimit;
}
function edit(action: Action, items: EditablePage[]) {
  const pages = tiles.value;
  if (!pages || !items.length || actionDisabled(action, items.length)) return;
  const ids = new Set(items.map(({ id }) => id));
  if (action === "remove") {
    apply(pages.filter(({ id }) => !ids.has(id)));
  } else if (action === "copy") {
    apply(
      pages.flatMap((page) =>
        ids.has(page.id) ? [page, { ...page, id: ++nextId }] : [page],
      ),
    );
  } else {
    const angle = action === "left" ? 270 : 90;
    apply(
      pages.map((page) =>
        ids.has(page.id)
          ? { ...page, rotation: (page.rotation + angle) % 360 }
          : page,
      ),
    );
  }
}
function move(from: number, to: number) {
  const pages = tiles.value?.slice();
  if (!pages || from === to || to < 0 || to >= pages.length) return;
  pages.splice(to, 0, pages.splice(from, 1)[0]!);
  apply(pages);
}
function startDrag(event: DragEvent, index: number) {
  moving.value = index;
  event.dataTransfer?.setData("application/x-paperwork-page", String(index));
  if (event.dataTransfer) event.dataTransfer.effectAllowed = "move";
}
function endDrag() {
  moving.value = null;
  over.value = null;
}
function dragOver(event: DragEvent, index: number) {
  if (moving.value === null) return;
  event.preventDefault();
  event.stopPropagation();
  over.value = index;
}
function drop(event: DragEvent, index: number) {
  if (moving.value === null) return;
  event.preventDefault();
  event.stopPropagation();
  move(moving.value, index);
  endDrag();
}
function openPage(index: number) {
  if (!tiles.value?.[index]) return;
  previewIndex.value = index;
  dialog.value?.showModal();
}
function step(offset: number) {
  const index = previewIndex.value + offset;
  if (tiles.value?.[index]) previewIndex.value = index;
}
function rename() {
  renameValue.value = props.name.replace(/\.pdf$/i, "");
  renaming.value = true;
  void nextTick(() => nameInput.value?.select());
}
function submitName() {
  if (!renaming.value) return;
  const name = renameValue.value
    .trim()
    .replace(/[\\/:*?"<>|]/g, "_")
    .replace(/\.pdf$/i, "");
  if (name) emit("rename", name + ".pdf");
  renaming.value = false;
}
</script>

<template>
  <section class="page-editor" aria-label="页面编辑器预览">
    <header class="organizer-bar">
      <div class="organizer-file">
        <form
          v-if="renaming"
          class="organizer-name"
          @submit.prevent="submitName"
        >
          <input
            ref="nameInput"
            v-model="renameValue"
            aria-label="输出文件名"
            maxlength="140"
            @blur="submitName"
            @keydown.esc.prevent="renaming = false"
          />
        </form>
        <strong v-else :title="name">{{ name }}</strong>
        <button
          v-if="!renaming"
          type="button"
          title="编辑输出文件名"
          aria-label="编辑输出文件名"
          @click="rename"
        >
          <AppIcon name="pencil" />
        </button>
        <small
          >{{ tiles?.length ?? 0 }} 页
          <template v-if="changed">· 已编辑</template></small
        >
        <button
          type="button"
          title="放大预览页面"
          aria-label="放大预览页面"
          :disabled="!tiles?.length"
          @click="openPage(0)"
        >
          <AppIcon name="eye" />
        </button>
      </div>
      <div class="organizer-actions">
        <button
          type="button"
          title="全选或取消全选"
          aria-label="全选或取消全选"
          :aria-pressed="!!tiles && picked.length === tiles.length"
          :disabled="!tiles?.length"
          @click="all"
        >
          <AppIcon name="select-all" />
        </button>
        <button
          type="button"
          title="切换自动换行"
          aria-label="自动换行"
          :aria-pressed="wraps"
          @click="wraps = !wraps"
        >
          <AppIcon name="organize" />
        </button>
        <button
          type="button"
          title="缩小缩略图"
          aria-label="缩小缩略图"
          :disabled="zoom === 0"
          @click="zoom--"
        >
          <AppIcon name="minimize" />
        </button>
        <button
          type="button"
          title="放大缩略图"
          aria-label="放大缩略图"
          :disabled="zoom === zooms.length - 1"
          @click="zoom++"
        >
          <AppIcon name="plus" />
        </button>
        <button
          type="button"
          title="撤销页面编辑"
          aria-label="撤销页面编辑"
          :disabled="!previous.length"
          @click="undo"
        >
          <AppIcon name="undo" />
        </button>
        <button
          type="button"
          title="重做页面编辑"
          aria-label="重做页面编辑"
          :disabled="!following.length"
          @click="redo"
        >
          <AppIcon name="redo" />
        </button>
        <button
          type="button"
          class="organizer-reset"
          title="恢复原顺序和方向"
          @click="reset"
        >
          恢复原稿
        </button>
      </div>
    </header>
    <div
      v-if="picked.length"
      class="organizer-selection"
      aria-label="批量页面操作"
    >
      <span>已选 {{ picked.length }} 页</span>
      <button
        v-for="action in actions"
        :key="action.id"
        type="button"
        :class="{ 'organizer-delete': action.id === 'remove' }"
        :title="action.label + '所选页面'"
        :aria-label="action.label + '所选页面'"
        :disabled="actionDisabled(action.id, picked.length)"
        @click="edit(action.id, picked)"
      >
        <AppIcon :name="action.icon" />
      </button>
      <button type="button" @click="selected = new Set()">取消选择</button>
    </div>
    <div class="organizer-scroll" :style="{ '--tile-size': size + 'px' }">
      <p v-if="!tiles" class="preview-message" role="status">
        请检查右侧页序：页码应在文档范围内，且手动输入时不能重复。
      </p>
      <ol
        v-else
        class="page-tiles"
        :class="{ 'keep-row': !wraps }"
        aria-label="输出页面缩略图"
      >
        <li
          v-for="(tile, index) in tiles"
          :key="tile.id"
          class="page-tile"
          :class="{
            'tile-target': over === index && moving !== index,
            'tile-selected': selected.has(tile.id),
          }"
          draggable="true"
          @dragstart="startDrag($event, index)"
          @dragover="dragOver($event, index)"
          @dragend="endDrag"
          @drop="drop($event, index)"
        >
          <div class="thumbnail-stage">
            <input
              class="tile-check"
              type="checkbox"
              :aria-label="`选择第 ${index + 1} 页`"
              :checked="selected.has(tile.id)"
              @change="
                choose(tile.id, ($event.target as HTMLInputElement).checked)
              "
            />
            <PdfThumbnail
              :pdf="pdf"
              :number="tile.number"
              :rotation="rotation + tile.rotation"
              :width="size - 10"
              :height="size + 12"
            />
            <button
              class="tile-nudge back"
              type="button"
              :disabled="index === 0"
              :aria-label="`前移第 ${index + 1} 页`"
              title="前移此页"
              @click="move(index, index - 1)"
            >
              <AppIcon name="left" />
            </button>
            <button
              class="tile-nudge forward"
              type="button"
              :disabled="index === tiles.length - 1"
              :aria-label="`后移第 ${index + 1} 页`"
              title="后移此页"
              @click="move(index, index + 1)"
            >
              <AppIcon name="right" />
            </button>
          </div>
          <div class="tile-actions">
            <button
              type="button"
              :aria-label="`预览第 ${index + 1} 页`"
              title="预览此页"
              @click="openPage(index)"
            >
              <AppIcon name="eye" />
            </button>
            <button
              v-for="action in actions"
              :key="action.id"
              type="button"
              :class="{ 'organizer-delete': action.id === 'remove' }"
              :aria-label="`${action.label}第 ${index + 1} 页`"
              :title="action.label + '此页'"
              :disabled="actionDisabled(action.id, 1)"
              @click="edit(action.id, [tile])"
            >
              <AppIcon :name="action.icon" />
            </button>
          </div>
          <span class="tile-page-number" :title="`原第 ${tile.number} 页`">{{
            index + 1
          }}</span>
        </li>
      </ol>
    </div>
    <dialog
      ref="dialog"
      class="organizer-preview"
      aria-label="页面大图预览"
      @keydown.left.prevent="step(-1)"
      @keydown.right.prevent="step(1)"
    >
      <header>
        <strong>第 {{ previewIndex + 1 }} 页 / {{ tiles?.length ?? 0 }}</strong>
        <button
          type="button"
          aria-label="关闭页面预览"
          title="关闭页面预览"
          @click="dialog?.close()"
        >
          <AppIcon name="close" />
        </button>
      </header>
      <div class="organizer-preview-body">
        <PdfThumbnail
          v-if="previewPage"
          :key="previewPage.id"
          :pdf="pdf"
          :number="previewPage.number"
          :rotation="rotation + previewPage.rotation"
          :width="850"
          :height="680"
        />
      </div>
      <footer>
        <button type="button" :disabled="previewIndex === 0" @click="step(-1)">
          <AppIcon name="left" />上一页
        </button>
        <button
          type="button"
          :disabled="previewIndex + 1 >= (tiles?.length ?? 0)"
          @click="step(1)"
        >
          下一页<AppIcon name="right" />
        </button>
      </footer>
    </dialog>
  </section>
</template>
