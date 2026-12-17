<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { getTheme } from '../domain/themes';
import { TreeScene } from '../engine/TreeScene';

interface Props {
  themeId: string;
  morph: 0 | 1;
  handRotation: { x: number; y: number } | null;
  photoUrls: string[];
}

const props = defineProps<Props>();
const emit = defineEmits<{
  (e: 'ready'): void;
  (e: 'error', message: string): void;
  (e: 'tap'): void;
}>();

const host = ref<HTMLDivElement | null>(null);
const canvas = ref<HTMLCanvasElement | null>(null);
const fxCanvas = ref<HTMLCanvasElement | null>(null);

let scene: TreeScene | null = null;
let dragging = false;
let moved = false;
let lastX = 0;
let lastY = 0;
let startX = 0;
let startY = 0;

function onPointerDown(e: PointerEvent): void {
  dragging = true;
  moved = false;
  lastX = startX = e.clientX;
  lastY = startY = e.clientY;
  host.value?.setPointerCapture?.(e.pointerId);
}

function onPointerMove(e: PointerEvent): void {
  if (!dragging) return;
  const dx = e.clientX - lastX;
  const dy = e.clientY - lastY;
  lastX = e.clientX;
  lastY = e.clientY;
  if (Math.abs(e.clientX - startX) > 6 || Math.abs(e.clientY - startY) > 6) moved = true;
  scene?.addDragRotation(dx, dy);
}

function onPointerUp(e: PointerEvent): void {
  if (!dragging) return;
  dragging = false;
  host.value?.releasePointerCapture?.(e.pointerId);
  if (!moved) emit('tap');
}

onMounted(() => {
  if (!host.value || !canvas.value || !fxCanvas.value) return;
  scene = new TreeScene(getTheme(props.themeId));
  const ok = scene.mount(host.value, canvas.value, fxCanvas.value);
  if (!ok) {
    scene = null;
    emit('error', '当前设备不支持 3D 渲染');
    return;
  }
  scene.start();
  emit('ready');
  host.value.addEventListener('pointerdown', onPointerDown);
  host.value.addEventListener('pointermove', onPointerMove);
  host.value.addEventListener('pointerup', onPointerUp);
  host.value.addEventListener('pointercancel', onPointerUp);
});

watch(() => props.themeId, (id) => scene?.setTheme(getTheme(id)));
watch(() => props.morph, (m) => scene?.setMorph(m));
watch(() => props.handRotation, (r) => scene?.setHandRotation(r));
watch(() => props.photoUrls, (urls) => scene?.setPhotos(urls));

onBeforeUnmount(() => {
  if (host.value) {
    host.value.removeEventListener('pointerdown', onPointerDown);
    host.value.removeEventListener('pointermove', onPointerMove);
    host.value.removeEventListener('pointerup', onPointerUp);
    host.value.removeEventListener('pointercancel', onPointerUp);
  }
  scene?.dispose();
  scene = null;
});
</script>

<template>
  <div ref="host" class="xmas-canvas-container" aria-label="星光圣诞树画面" role="img">
    <canvas ref="canvas" class="xmas-canvas"></canvas>
    <canvas ref="fxCanvas" id="xmas-fireworks" class="xmas-fx-canvas"></canvas>
  </div>
</template>
