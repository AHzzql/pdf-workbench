<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from "vue";
import type { PDFDocumentProxy, PDFPageProxy, RenderTask } from "pdfjs-dist";

const props = defineProps<{
  pdf: PDFDocumentProxy;
  number: number;
  rotation: number;
  width: number;
  height: number;
}>();
const canvas = ref<HTMLCanvasElement | null>(null);
const visible = ref(false);
let page: PDFPageProxy | undefined;
let task: RenderTask | undefined;
let observer: IntersectionObserver | undefined;
let revision = 0;

watch(
  [visible, () => props.rotation, () => props.width, () => props.height],
  async () => {
    const current = ++revision;
    if (task) {
      task.cancel();
      await task.promise.catch(() => {});
    }
    if (!visible.value || !canvas.value || current !== revision) return;
    try {
      page ??= await props.pdf.getPage(props.number);
      if (!canvas.value || current !== revision) return;
      const rotation = (page.rotate + props.rotation) % 360;
      const initial = page.getViewport({ scale: 1, rotation });
      const ratio = Math.min(window.devicePixelRatio || 1, 2);
      const scale = Math.min(
        props.width / initial.width,
        props.height / initial.height,
      );
      const viewport = page.getViewport({
        scale: scale * ratio,
        rotation,
      });
      canvas.value.width = Math.ceil(viewport.width);
      canvas.value.height = Math.ceil(viewport.height);
      canvas.value.style.width = `${viewport.width / ratio}px`;
      task = page.render({ canvas: canvas.value, viewport });
      await task.promise;
    } catch {
      // Keep the page number and editing controls available if its thumbnail cannot render.
    }
  },
);

onMounted(() => {
  observer = new IntersectionObserver(
    ([entry]) => {
      visible.value = entry?.isIntersecting ?? false;
    },
    { rootMargin: "180px" },
  );
  if (canvas.value) observer.observe(canvas.value);
});
onBeforeUnmount(() => {
  revision++;
  observer?.disconnect();
  task?.cancel();
});
</script>

<template>
  <canvas
    ref="canvas"
    class="page-thumbnail"
    width="88"
    height="116"
    aria-hidden="true"
  />
</template>
