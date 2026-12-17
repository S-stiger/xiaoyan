<script setup lang="ts">
import { computed, defineAsyncComponent, onBeforeUnmount, ref, watch } from 'vue';
import { app, go } from '../../app/stores/app';
import { onScreenEnter } from '../../app/stores/screenEnter';
import { FEATURES } from '../config';
import { decideAction } from '../domain/gesture';
import { DEFAULT_THEME_ID, getTheme } from '../domain/themes';
import type { GestureAction, XmasMode } from '../domain/types';
import { HandTracking, type HandTrackingResult } from '../engine/handTracking';
import { XmasMusic } from '../engine/music';
import XmasControls from '../components/XmasControls.vue';
import XmasSetup from '../components/XmasSetup.vue';
import '../styles/xmas.css';

// 3D 画布异步加载：进入页面才拉取含 three + 引擎的 chunk，菜单首屏不受影响
const XmasCanvas = defineAsyncComponent(() => import('../components/XmasCanvas.vue'));

type Phase = 'SETUP' | 'SHOW';

const phase = ref<Phase>('SETUP');
const active = ref(false);
const canvasReady = ref(false);
const webglFailed = ref(false);
const themeId = ref(DEFAULT_THEME_ID);
const mode = ref<XmasMode>('READY');
const blessing = ref('');
/** 选中的照片（object URL 数组），多选；释放由页面统一负责 */
const photoUrls = ref<string[]>([]);
const focusPhotoIndex = ref(0);
const handRotation = ref<{ x: number; y: number } | null>(null);
/** 摄像头就绪（授权成功即可用），与手势识别是否成功解耦，控制画面显示 */
const cameraReady = ref(false);
const muted = ref(false);
/** 摄像头画中画预览开关：默认关，只隐藏画面，不停止手势 */
const cameraPreview = ref(false);
/** 画中画显示专用 video；推理用独立 video，避免 display:none 暂停解码 */
const previewVideo = ref<HTMLVideoElement | null>(null);
const loading = ref(true);
const diag = ref('');

const setupRef = ref<InstanceType<typeof XmasSetup> | null>(null);

const morph = computed<0 | 1>(() => (mode.value === 'READY' ? 0 : 1));
const theme = computed(() => getTheme(themeId.value));
// 源项目行为：祝福语即标题，未填写则用默认 "MERRY CHRISTMAS"
const title = computed(() => blessing.value || 'MERRY CHRISTMAS');
const hasPhoto = computed(() => photoUrls.value.length > 0);

let hand: HandTracking | null = null;
let music: XmasMusic | null = null;

function onGestureFrame(result: HandTrackingResult): void {
  if (FEATURES.diagnostics && result.features) {
    const g = result.features;
    diag.value = `手势: ${result.landmarks ? '已检测' : '未检测'}\n伸展: ${g.extended}\n捏合: ${g.pinch.toFixed(2)}\n掌心宽: ${g.palm.toFixed(3)}`;
  }
  if (!result.landmarks) {
    handRotation.value = null;
    return;
  }
  if (result.rotation) {
    handRotation.value = result.rotation;
  }
  if (result.features) {
    const action: GestureAction = decideAction(result.features, mode.value, hasPhoto.value);
    applyAction(action);
  }
}

function applyAction(action: GestureAction): void {
  if (action === 'SCATTER') mode.value = 'SCATTER';
  else if (action === 'GATHER') mode.value = 'READY';
  else if (action === 'FOCUS') mode.value = 'FOCUS';
}

async function startExperience(payload: { blessing: string; photoUrls: string[] }): Promise<void> {
  blessing.value = payload.blessing;
  photoUrls.value = [...payload.photoUrls];
  focusPhotoIndex.value = 0;
  phase.value = 'SHOW';
  mode.value = 'READY';
  void startMusic();
  void startGesture();
}

async function startMusic(): Promise<void> {
  if (!FEATURES.music || music) return;
  music = new XmasMusic();
  await music.start(theme.value);
}

async function startGesture(): Promise<void> {
  if (!FEATURES.gesture || hand) return;
  hand = new HandTracking({
    onFrame: onGestureFrame,
    // 摄像头就绪即置位，画面可用；不再等 MediaPipe 加载结果
    onCameraReady: () => { cameraReady.value = true; },
    // 手势识别加载失败：摄像头仍可用，只记录诊断，不禁用画面
    onGestureError: (msg) => {
      if (FEATURES.diagnostics) diag.value = `手势识别不可用：${msg}\n画面仍可观看，可用触屏操作`;
    },
    // 摄像头彻底失败（拒绝授权/不支持）才禁用画面
    onError: () => {
      cameraReady.value = false;
      cameraPreview.value = false;
      if (FEATURES.diagnostics) diag.value = '摄像头不可用，已切换触屏';
    },
  });
  // 先绑定画中画显示 video（只显示），再启动推理；推理用独立 video，不受显隐影响
  hand.attachPreview(previewVideo.value);
  const ok = await hand.start();
  cameraReady.value = ok;
}

function onThemeChange(id: string): void {
  themeId.value = id;
  music?.switchTheme(getTheme(id));
}

function onTap(): void {
  if (!FEATURES.touch) return;
  if (mode.value === 'FOCUS') {
    mode.value = 'READY';
    return;
  }
  mode.value = mode.value === 'READY' ? 'SCATTER' : 'READY';
}

function toggleMusic(): void {
  muted.value = music?.toggleMute() ?? false;
}

/** 开关摄像头画中画：只切显示，不停止手势推理。 */
function toggleCamera(): void {
  cameraPreview.value = !cameraPreview.value;
}

/** setup 组件在 SHOW 阶段已卸载，由页面兜底释放全部照片 object URL。 */
function releasePhotoUrls(): void {
  photoUrls.value.forEach((u) => {
    if (u.startsWith('blob:')) URL.revokeObjectURL(u);
  });
  photoUrls.value = [];
  focusPhotoIndex.value = 0;
}

/** FOCUS 浮层切换照片（多张时左右轮换）。 */
function stepPhoto(step: number): void {
  const n = photoUrls.value.length;
  if (n <= 1) return;
  focusPhotoIndex.value = (focusPhotoIndex.value + step + n) % n;
}

function onCanvasReady(): void {
  canvasReady.value = true;
  loading.value = false;
}

function onCanvasError(message: string): void {
  webglFailed.value = true;
  loading.value = false;
  if (FEATURES.diagnostics) diag.value = message;
}

/** 离开页面：停渲染/摄像头/音乐、释放照片 URL，销毁异步画布。 */
function cleanup(): void {
  active.value = false;
  phase.value = 'SETUP';
  canvasReady.value = false;
  webglFailed.value = false;
  loading.value = true;
  mode.value = 'READY';
  cameraReady.value = false;
  handRotation.value = null;
  cameraPreview.value = false;
  releasePhotoUrls();
  blessing.value = '';
  diag.value = '';
  hand?.stop();
  hand = null;
  music?.stop();
  music = null;
  muted.value = false;
  setupRef.value?.releasePhoto();
}

/** 返回设置页重新配置：画布/音乐/手势留在后台，不退出本功能。 */
function onBack(): void {
  phase.value = 'SETUP';
  mode.value = 'READY';
  cameraPreview.value = false;
  blessing.value = '';
  handRotation.value = null;
  releasePhotoUrls();
  setupRef.value?.releasePhoto();
  // 回到设置层即停音乐，下次点亮按当前主题重新起播
  music?.stop();
  music = null;
  muted.value = false;
}

/** WebGL 不可用时无处可回，直接退回菜单。 */
function exitPage(): void {
  go('menu');
}

onScreenEnter('xmas', () => {
  active.value = true;
});

// v-show 页面离开时不会触发 onScreenEnter，需单独监听离开做清理
watch(() => app.screen, (screen) => {
  if (screen !== 'xmas' && active.value) cleanup();
});

onBeforeUnmount(cleanup);
</script>

<template>
  <section class="screen xmas-page" v-show="app.screen === 'xmas'">
    <div class="phone">
      <XmasCanvas
        v-if="active && !webglFailed"
        :theme-id="themeId"
        :morph="morph"
        :hand-rotation="handRotation"
        :photo-urls="photoUrls"
        @ready="onCanvasReady"
        @error="onCanvasError"
        @tap="onTap"
      />

      <!-- 摄像头画中画 + 手势说明：共用显示条件，关闭画面即一并隐藏；不使用 emoji -->
      <div
        v-show="phase === 'SHOW' && cameraReady && cameraPreview"
        class="xmas-camera-panel"
      >
        <!-- 与手势推理共用同一 video，关闭只隐藏画面，不影响手势 -->
        <video
          ref="previewVideo"
          class="xmas-camera-preview"
          playsinline
          muted
          autoplay
        ></video>
        <div class="xmas-gesture-help">
          <div class="xmas-gesture-help-title">手势说明</div>
          <div class="xmas-gesture-help-row"><span>握拳</span>聚成树</div>
          <div class="xmas-gesture-help-row"><span>张手</span>散成星</div>
          <div class="xmas-gesture-help-row"><span>移掌</span>转一转</div>
          <div v-if="FEATURES.photos && hasPhoto" class="xmas-gesture-help-row"><span>捏合</span>看照片</div>
        </div>
      </div>

      <div id="xmas-ui-layer">
        <h1 class="xmas-title">{{ title }}</h1>
        <div
          v-if="FEATURES.photos && hasPhoto && mode === 'FOCUS'"
          class="xmas-photo-focus"
        >
          <img :src="photoUrls[focusPhotoIndex]" alt="放大的照片" />
          <div v-if="photoUrls.length > 1" class="xmas-photo-nav">
            <button type="button" @click.stop="stepPhoto(-1)">‹ 上一张</button>
            <span>{{ focusPhotoIndex + 1 }} / {{ photoUrls.length }}</span>
            <button type="button" @click.stop="stepPhoto(1)">下一张 ›</button>
          </div>
          <span class="xmas-photo-back" @click="mode = 'READY'">轻触返回</span>
        </div>
      </div>

      <!-- 设置层：进入后先配置祝福语/照片/主题 -->
      <XmasSetup
        v-if="active && phase === 'SETUP'"
        ref="setupRef"
        :theme-id="themeId"
        :enable-blessing="FEATURES.blessing"
        :enable-photos="FEATURES.photos"
        :enable-themes="FEATURES.themes"
        @start="startExperience"
        @theme="onThemeChange"
        @skip="startExperience({ blessing: '', photoUrls: [] })"
        @exit="exitPage"
      />

      <!-- 加载态 -->
      <div v-if="loading && phase === 'SHOW' && !webglFailed" class="xmas-overlay" style="z-index:110">
        <div class="xmas-spinner"></div>
        <div class="xmas-loader-text">正在点亮星光…</div>
      </div>

      <!-- WebGL 不可用提示 -->
      <div v-if="webglFailed" class="xmas-overlay" style="z-index:120">
        <div class="xmas-loader-text">当前设备不支持 3D 渲染</div>
        <button type="button" class="xmas-action-btn" @click="exitPage">返回</button>
      </div>

      <!-- 控制区 -->
      <XmasControls
        v-if="active && phase === 'SHOW' && canvasReady"
        :muted="muted"
        :enable-music="FEATURES.music"
        :camera-ready="cameraReady"
        :camera-preview="cameraPreview"
        :enable-camera-preview="FEATURES.gesture"
        @toggle-music="toggleMusic"
        @toggle-camera="toggleCamera"
        @back="onBack"
      />

      <!-- 诊断面板 F12 -->
      <div v-if="FEATURES.diagnostics" id="xmas-diag">{{ diag }}</div>

      <!-- 入场淡入 -->
      <div class="xmas-fade-in"></div>
    </div>
  </section>
</template>
