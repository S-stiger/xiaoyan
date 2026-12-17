<script setup lang="ts">
interface Props {
  muted: boolean;
  enableMusic: boolean;
  /** 摄像头已就绪（授权成功即可用），显示摄像头预览开关 */
  cameraReady: boolean;
  /** 画中画预览是否显示 */
  cameraPreview: boolean;
  /** 是否提供摄像头预览开关（手势功能开启时） */
  enableCameraPreview: boolean;
}

defineProps<Props>();
const emit = defineEmits<{
  (e: 'toggle-music'): void;
  (e: 'toggle-camera'): void;
  (e: 'back'): void;
}>();
</script>

<template>
  <!-- 右上角：静音只保留图标，不占标题位置 -->
  <button
    v-if="enableMusic"
    type="button"
    class="xmas-sound-btn"
    :aria-label="muted ? '打开声音' : '关闭声音'"
    :title="muted ? '打开声音' : '关闭声音'"
    @click="emit('toggle-music')"
  >
    <svg v-if="!muted" viewBox="0 0 24 24" width="19" height="19" fill="none"
      stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
      <path d="M11 5 6 9H3v6h3l5 4V5z" />
      <path d="M15.5 8.5a5 5 0 0 1 0 7" />
      <path d="M18 6a8 8 0 0 1 0 12" />
    </svg>
    <svg v-else viewBox="0 0 24 24" width="19" height="19" fill="none"
      stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
      <path d="M11 5 6 9H3v6h3l5 4V5z" />
      <line x1="16" y1="9" x2="22" y2="15" />
      <line x1="22" y1="9" x2="16" y2="15" />
    </svg>
  </button>

  <!-- 左下角：摄像头画面开关 + 返回设置（不退出功能） -->
  <div class="xmas-entry">
    <button
      v-if="enableCameraPreview"
      type="button"
      class="xmas-entry-btn"
      :class="{ 'is-disabled': !cameraReady }"
      :disabled="!cameraReady"
      :aria-pressed="cameraPreview"
      :title="cameraReady ? '' : '摄像头不可用，请检查摄像头权限后重新点亮'"
      @click="emit('toggle-camera')"
    >{{ !cameraReady ? '画面不可用' : (cameraPreview ? '隐藏画面' : '显示画面') }}</button>
    <button type="button" class="xmas-entry-btn" @click="emit('back')">重新设置</button>
  </div>
</template>
