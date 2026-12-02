<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from "vue";
import AppIcon from "./AppIcon.vue";

const key = "paperwork:click-sound";
function preference() {
  try {
    return localStorage.getItem(key) !== "off";
  } catch {
    return true;
  }
}

const enabled = ref(preference());
const voices = [
  { shape: "sine", high: 1820, low: 1210, duration: 0.076, gain: 0.048 },
  { shape: "triangle", high: 820, low: 590, duration: 0.053, gain: 0.024 },
] as const;
let audio: AudioContext | undefined;
let lastClick = -Infinity;

async function playClick() {
  if (!enabled.value || performance.now() - lastClick < 45) return;
  lastClick = performance.now();
  try {
    const context = (audio ??= new AudioContext());
    if (context.state !== "running") await context.resume();
    if (!enabled.value || context.state !== "running") return;
    const start = context.currentTime;
    for (const voice of voices) {
      const oscillator = context.createOscillator();
      const volume = context.createGain();
      const end = start + voice.duration;
      oscillator.type = voice.shape;
      oscillator.frequency.setValueAtTime(voice.high, start);
      oscillator.frequency.exponentialRampToValueAtTime(voice.low, end);
      volume.gain.setValueAtTime(0.0001, start);
      volume.gain.linearRampToValueAtTime(voice.gain, start + 0.002);
      volume.gain.exponentialRampToValueAtTime(0.0001, end);
      oscillator.connect(volume).connect(context.destination);
      oscillator.onended = () => {
        oscillator.disconnect();
        volume.disconnect();
      };
      oscillator.start(start);
      oscillator.stop(end);
    }
  } catch {
    // Audio availability must not affect the workbench actions.
  }
}

function click(event: MouseEvent) {
  if (!event.isTrusted || !(event.target instanceof Element)) return;
  const control = event.target.closest(
    'button, a[href], input[type="submit"], [role="button"]',
  );
  if (
    control &&
    !control.matches(':disabled, [aria-disabled="true"], .click-sound-toggle')
  )
    void playClick();
}

function toggle() {
  enabled.value = !enabled.value;
  try {
    localStorage.setItem(key, enabled.value ? "on" : "off");
  } catch {
    // The switch still applies in this window.
  }
  if (enabled.value) void playClick();
}

onMounted(() => document.addEventListener("click", click, true));
onBeforeUnmount(() => {
  document.removeEventListener("click", click, true);
  void audio?.close().catch(() => {});
});
</script>

<template>
  <button
    class="click-sound-toggle"
    type="button"
    aria-label="点击音效"
    :aria-pressed="enabled"
    :title="enabled ? '关闭点击音效' : '开启点击音效'"
    @click="toggle"
  >
    <AppIcon :name="enabled ? 'sound' : 'mute'" />
  </button>
</template>

<style scoped>
.click-sound-toggle {
  position: fixed;
  right: 32px;
  bottom: 88px;
  z-index: 1009;
  display: grid;
  width: 42px;
  height: 42px;
  place-items: center;
  border: 1px solid #dedfdf;
  border-radius: 50%;
  background: white;
  color: #323635;
  box-shadow: 0 3px 12px #18212014;
}
.click-sound-toggle:hover {
  background: #f0f3f2;
}
.click-sound-toggle svg {
  width: 20px;
  height: 20px;
}
@media (max-width: 600px) {
  .click-sound-toggle {
    right: 22px;
    bottom: 77px;
  }
}
</style>
