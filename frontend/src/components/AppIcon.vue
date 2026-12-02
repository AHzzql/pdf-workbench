<script setup lang="ts">
defineProps<{ name: string }>();
const paths: Record<string, string> = {
  user: "M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8 M5 21v-2a7 7 0 0 1 14 0v2",
  text: "M6 3h9l4 4v14H6z M14 3v5h5 M9 12h7 M9 16h5",
  tables: "M3 4h18v16H3z M3 9h18 M9 4v16 M3 14h18",
  images: "M3 4h18v16H3z M3 16l5-5 4 4 3-3 6 6 M16 8h.01",
  annotate: "M4 4h16v12h-9l-5 4v-4H4z M8 8h8 M8 12h5",
  merge: "M4 3v4c0 4 8 3 8 8v6 M20 3v4c0 4-8 3-8 8 M8 17l4 4 4-4",
  split:
    "M12 21v-5c0-5-7-4-7-9V3 M12 16c0-5 7-4 7-9V3 M2 6l3-3 3 3 M16 6l3-3 3 3",
  organize: "M3 3h7v8H3z M14 3h7v8h-7z M3 15h7v6H3z M14 18h7 M18 15l3 3-3 3",
  "pdf-to-images":
    "M3 3h10l3 3v3 M3 3v15h4 M9 11h12v10H9z M9 18l4-4 3 3 2-2 3 3",
  "images-to-pdf":
    "M3 3h12v8H3z M3 10l4-4 4 4 M9 14v7h12V10l-4-4 M17 7v4h4 M12 16h6",
  "word-to-pdf": "M5 3h10l4 4v14H5z M14 3v5h5 M8 12l1 5 3-3 3 3 1-5",
  "pdf-to-word":
    "M4 3h10l4 4v14H4z M13 3v5h5 M7 12h7 M7 16h4 M16 15h6 M19 12l3 3-3 3",
  search: "M17 10a7 7 0 1 1-14 0 7 7 0 0 1 14 0z M15 15l6 6",
  files: "M3 6h7l2 3h9v11H3z M3 6V4h7l2 2h7",
  reader:
    "M12 6v14 M12 6C9 4 6 4 3 5v14c3-1 6-1 9 1 3-2 6-2 9-1V5c-3-1-6-1-9 1z",
  panel: "M3 4h18v16H3z M9 4v16",
  fit: "M4 5v14 M20 5v14 M7 12h10 M10 9l-3 3 3 3 M14 9l3 3-3 3",
  left: "M15 6l-6 6 6 6",
  right: "M9 6l6 6-6 6",
  encrypt: "M5 10h14v11H5z M8 10V6a4 4 0 0 1 8 0v4 M12 14v3",
  signatures: "M14 4a5 5 0 1 1-2 9l-7 7H2v-3l7-7a5 5 0 0 1 5-6z M16 7h.01",
  watermark: "M12 2S5 10 5 15a7 7 0 0 0 14 0c0-5-7-13-7-13z",
  info: "M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18z M12 11v6 M12 7h.01",
  upload: "M12 16V3 M7 8l5-5 5 5 M4 15v6h16v-6",
  arrow: "M5 12h14 M14 7l5 5-5 5",
  check: "M4 12l5 5L20 6",
  outline: "M4 5h2 M10 5h10 M4 12h2 M10 12h10 M4 19h2 M10 19h10",
  idea: "M9 18h6 M10 21h4 M8 14a6 6 0 1 1 8 0c-1 1-1 2-1 2H9s0-1-1-2",
  plus: "M12 5v14 M5 12h14",
  history: "M4 5v5h5 M4 10a8 8 0 1 1 0 5 M12 7v5l3 2",
  expand: "M4 9V4h5 M15 4h5v5 M20 15v5h-5 M9 20H4v-5",
  collapse: "M4 9h5V4 M15 4v5h5 M20 15h-5v5 M9 20v-5H4",
  minimize: "M5 12h14",
  send: "M12 20V4 M6 10l6-6 6 6",
  close: "M6 6l12 12 M6 18L18 6",
  download: "M12 3v13 M7 11l5 5 5-5 M4 17v4h16v-4",
  sound: "M3 9h4l5-4v14l-5-4H3z M16 9a4 4 0 0 1 0 6 M19 6a8 8 0 0 1 0 12",
  mute: "M3 9h4l5-4v14l-5-4H3z M16 9l5 6 M21 9l-5 6",
  eye: "M2 12s4-6 10-6 10 6 10 6-4 6-10 6S2 12 2 12z M15 12a3 3 0 1 1-6 0 3 3 0 0 1 6 0z",
  pencil: "M4 16l11-11 4 4L8 20H4z M13 7l4 4",
  undo: "M4 5v6h6 M4 11a8 8 0 1 1 2 8",
  redo: "M20 5v6h-6 M20 11a8 8 0 1 0-2 8",
  duplicate: "M15 7V4H4v12h3 M8 8h12v12H8z M11 14h6 M14 11v6",
  trash: "M4 6h16 M9 6V3h6v3 M6 6l1 15h10l1-15 M10 10v7 M14 10v7",
  "select-all": "M4 8V4h4 M16 4h4v4 M20 16v4h-4 M8 20H4v-4 M8 8h8v8H8z",
};
</script>
<template>
  <svg
    viewBox="0 0 24 24"
    fill="none"
    stroke="currentColor"
    stroke-width="1.6"
    stroke-linecap="round"
    stroke-linejoin="round"
    aria-hidden="true"
  >
    <path :d="paths[name] || paths.text" />
  </svg>
</template>
