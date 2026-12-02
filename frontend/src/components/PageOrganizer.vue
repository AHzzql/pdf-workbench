<script setup lang="ts">
import { computed, ref } from "vue";
import type { PDFDocumentProxy } from "pdfjs-dist";
import AppIcon from "./AppIcon.vue";
import PdfThumbnail from "./PdfThumbnail.vue";

const props = defineProps<{
  pdf: PDFDocumentProxy;
  order: string;
  rotation: number;
}>();
const emit = defineEmits<{ change: [order: string] }>();
const allPages = computed(() =>
  Array.from({ length: props.pdf.numPages }, (_, i) => i + 1),
);
const numbers = computed(() => {
  if (!props.order.trim()) return allPages.value;
  const ordered: number[] = [];
  for (const item of props.order.split(",")) {
    const match = /^(\d+)(?:\s*-\s*(\d+))?$/.exec(item.trim());
    if (!match) return null;
    const first = Number(match[1]);
    const last = Number(match[2] ?? match[1]);
    if (first < 1 || last > props.pdf.numPages || last < first) return null;
    for (let number = first; number <= last; number++) ordered.push(number);
  }
  return new Set(ordered).size === ordered.length ? ordered : null;
});
const moving = ref<number | null>(null);
const over = ref<number | null>(null);
function move(from: number, to: number) {
  const order = numbers.value?.slice();
  if (!order || from === to || from < 0 || to < 0 || to >= order.length) return;
  order.splice(to, 0, order.splice(from, 1)[0]!);
  emit("change", order.join(","));
}
function startDrag(event: DragEvent, index: number) {
  moving.value = index;
  event.dataTransfer?.setData("text/plain", String(index));
  if (event.dataTransfer) event.dataTransfer.effectAllowed = "move";
}
function endDrag() {
  moving.value = null;
  over.value = null;
}
function dragOver(event: DragEvent, index?: number) {
  if (moving.value === null) return;
  event.preventDefault();
  event.stopPropagation();
  over.value = index ?? null;
}
function drop(event: DragEvent, index?: number) {
  if (moving.value === null) return;
  event.preventDefault();
  event.stopPropagation();
  if (index !== undefined) move(moving.value, index);
  endDrag();
}
</script>

<template>
  <div class="organizer-bar">
    <span
      ><AppIcon name="organize" />页面缩略图
      <strong>{{ numbers?.length ?? 0 }} / {{ pdf.numPages }}</strong></span
    >
    <button
      class="text-button"
      type="button"
      @click="emit('change', '1-' + pdf.numPages)"
    >
      恢复原顺序与页面
    </button>
  </div>
  <div
    class="organizer-scroll"
    @dragover="dragOver($event)"
    @drop="drop($event)"
  >
    <p v-if="!numbers" class="preview-message" role="status">
      请检查右侧页序：只填写文档中的页码，且页码不能重复。
    </p>
    <template v-else>
      <p class="organizer-hint">
        拖动缩略图调整输出顺序，也可使用左右移动按钮。
      </p>
      <ol class="page-tiles" aria-label="输出页面顺序">
        <li
          v-for="(number, index) in numbers"
          :key="number"
          class="page-tile"
          :class="{ 'tile-target': over === index && moving !== index }"
          draggable="true"
          @dragstart="startDrag($event, index)"
          @dragover="dragOver($event, index)"
          @dragend="endDrag"
          @drop="drop($event, index)"
        >
          <div class="thumbnail-stage">
            <PdfThumbnail :pdf="pdf" :number="number" :rotation="rotation" />
          </div>
          <footer>
            <span>原第 {{ number }} 页</span>
            <div>
              <button
                type="button"
                :aria-label="'前移原第 ' + number + ' 页'"
                title="前移此页"
                :disabled="index === 0"
                @click="move(index, index - 1)"
              >
                <AppIcon name="left" />
              </button>
              <button
                type="button"
                :aria-label="'后移原第 ' + number + ' 页'"
                title="后移此页"
                :disabled="index === numbers.length - 1"
                @click="move(index, index + 1)"
              >
                <AppIcon name="right" />
              </button>
              <button
                type="button"
                :aria-label="'移除原第 ' + number + ' 页'"
                title="移除此页"
                :disabled="numbers.length === 1"
                @click="
                  emit(
                    'change',
                    numbers.filter((page) => page !== number).join(','),
                  )
                "
              >
                <AppIcon name="close" />
              </button>
            </div>
          </footer>
        </li>
      </ol>
    </template>
  </div>
</template>
