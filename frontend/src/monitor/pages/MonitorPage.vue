<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import NavBar from '../../shared/components/NavBar.vue';
import { app, go, showToast } from '../../app/stores/app';
import { auth, openLogin } from '../../app/stores/auth';
import { onScreenEnter } from '../../app/stores/screenEnter';
import { monitorApi, type MonitorDevice, type BabyActivity } from '../api/monitorApi';
import { canCapture, capture, playChunk, resetAudioClock, toBase64 } from '../audio/pcm';
import { announceIfNeeded, isWakeTransition, resetAlert, unlockAlert } from '../audio/babyAlert';
import { AppStreamSource, type StreamState } from '../source/AppStreamSource';
import { CameraHlsSource } from '../source/CameraHlsSource';
import { boxPercent, containRect } from '../utils/babyBox';
import '../styles/monitor.css';

const devices = ref<MonitorDevice[]>([]);
const currentId = ref('');
const current = computed(() => devices.value.find((d) => d.id === currentId.value) ?? null);
const frameSrc = ref('');
const videoEl = ref<HTMLVideoElement | null>(null);
/** APK 画面自然尺寸，用于把检测框贴合 object-fit:contain 的实际显示区域。 */
const frameSize = ref({ w: 0, h: 0 });

const connecting = ref(false);
const reconnecting = ref(false);
const failed = ref(false);
const streamState = ref<StreamState>('OFFLINE');
const cameraReady = ref(false);
const fps = ref(0);
const talking = ref(false);
const micAvailable = ref(canCapture());
const muted = ref(true);
const lastFrameMs = ref(0);
const openedAt = ref(0);
const nowMs = ref(Date.now());

// 婴儿看护：检测开关 + 状态角标 + 画面上的检测框
const babyAvailable = ref(false);
const babyEnabled = ref(false);
const babySwitching = ref(false);
const babyActivity = ref<BabyActivity | null>(null);
/**
 * 上一次收到的 baby 状态，用于识别「安静/没宝宝 → 有动作」的醒来瞬间。
 * null = 刚接入还没收到过状态（此时 SSE 补发的可能是旧 MOVING），不算醒来。
 */
let lastBabyState: string | null = null;
/** 检测是否在跑（开且设备在线），用于按钮文案与角标显隐。 */
const babyActive = computed(() => babyEnabled.value && online.value);
/** 角标文案与颜色：仅在检测开启且在线时显示。 */
const babyBadge = computed(() => {
  if (!babyActive.value || !babyActivity.value) return null;
  const a = babyActivity.value;
  // 有无宝宝一律以 hasBaby 为准（与画框同源），state 只区分动静。
  // 这样即使后端 state 偶发滞后，也不会出现「有框却说未看到宝宝」。
  if (!a.hasBaby) return { text: '未看到宝宝', tone: 'none' };
  if (a.state === 'MOVING') return { text: '检测到宝宝 · 有动作', tone: 'move' };
  return { text: '检测到宝宝 · 安静', tone: 'quiet' };
});
/** stage 固定 4:3；检测框样式：把归一化坐标映射进 contain 显示矩形。 */
const STAGE_ASPECT = 4 / 3;
const babyBoxStyle = computed(() => {
  if (!babyActive.value || !babyActivity.value?.box || !babyActivity.value.hasBaby) return null;
  const { w, h } = frameSize.value;
  const rect = containRect(w, h, STAGE_ASPECT);
  const pct = boxPercent(babyActivity.value.box, rect);
  return {
    left: `${pct.left}%`,
    top: `${pct.top}%`,
    width: `${pct.width}%`,
    height: `${pct.height}%`,
  };
});

const online = computed(() => current.value?.kind === 'CAMERA'
  ? cameraReady.value
  : streamState.value === 'ONLINE' && nowMs.value - lastFrameMs.value < 10000);

const statusText = computed(() => {
  if (failed.value) return '暂时无法查看监控';
  if (!current.value) return '暂无可查看的画面';
  if (reconnecting.value) return '观看凭证已过期，正在重连…';
  if (talking.value) return '正在说话（松开结束）';
  if (connecting.value) return '正在连接监控…';
  if (online.value) return '实时画面';
  return '设备离线，等待画面…';
});

const showMask = computed(() => statusText.value !== '实时画面' && statusText.value !== '正在说话（松开结束）');
const fpsText = computed(() => online.value && fps.value > 0 ? `${fps.value} 帧/秒` : '');

type ActiveSource = AppStreamSource | CameraHlsSource;
let source: ActiveSource | null = null;
let stopCapture: (() => void) | null = null;
let tickTimer: number | undefined;
let loadSeq = 0;
let lastListRefreshMs = 0;

function back(): void {
  go('menu');
}

function closeSource(): void {
  source?.close();
  source = null;
  frameSrc.value = '';
  cameraReady.value = false;
  babyEnabled.value = false;
  babyAvailable.value = false;
  babyActivity.value = null;
  lastBabyState = null;   // 重新接入时忽略 SSE 补发的旧状态，避免误播报
  resetAudioClock();
  resetAlert();
}

/** 切换婴儿看护检测：调后端开关，成功后由 SSE 的 activity 事件驱动角标与框。 */
async function toggleBaby(): Promise<void> {
  const device = current.value;
  if (!device || device.kind !== 'APP' || !babyAvailable.value || babySwitching.value) return;
  const target = !babyEnabled.value;
  // 开启检测时借这次点击手势解锁音频，后续 SSE 触发的播报才能出声
  if (target) unlockAlert();
  babySwitching.value = true;
  try {
    await monitorApi.babySwitch(device.id, target);
    babyEnabled.value = target;
    if (target) {
      // 新开检测视为从「没宝宝」起步，宝宝此刻正醒着也能立刻提醒一次
      lastBabyState = 'NO_BABY';
    } else {
      babyActivity.value = null;
      lastBabyState = null;
      resetAlert();
    }
  } catch (e) {
    showToast(e instanceof Error ? e.message : '检测开关失败');
  } finally {
    babySwitching.value = false;
  }
}

/** 打开设备时同步该设备的检测可用性与开关状态。 */
async function loadBabyStatus(deviceId: string): Promise<void> {
  try {
    const status = await monitorApi.babyStatus(deviceId);
    babyAvailable.value = status.available;
    babyEnabled.value = status.enabled;
  } catch {
    babyAvailable.value = false;
    babyEnabled.value = false;
  }
}

/** 静音只影响听：屏蔽 APK 上行语音与摄像头音轨，不干扰按住说话。 */
function toggleMute(): void {
  // 点声音按钮也是一次手势，顺手解锁提示音（避免用户从不开检测直接听不到播报）
  unlockAlert();
  muted.value = !muted.value;
  if (muted.value) resetAudioClock();
  if (videoEl.value) videoEl.value.muted = muted.value;
}

function stopTalk(): void {
  window.removeEventListener('pointerup', endTalk);
  stopCapture?.();
  stopCapture = null;
  talking.value = false;
}

function endTalk(): void {
  if (talking.value) stopTalk();
}

async function open(device: MonitorDevice): Promise<void> {
  closeSource();
  stopTalk();
  currentId.value = device.id;
  connecting.value = true;
  reconnecting.value = false;
  failed.value = false;
  cameraReady.value = false;
  streamState.value = device.online === true ? 'ONLINE' : 'OFFLINE';
  fps.value = device.fps > 0 ? device.fps : 0;
  lastFrameMs.value = 0;
  openedAt.value = Date.now();
  nowMs.value = openedAt.value;

  if (device.kind === 'APP') {
    void loadBabyStatus(device.id);
    source = new AppStreamSource(device.id, {
      onFrame: (jpeg) => { frameSrc.value = `data:image/jpeg;base64,${jpeg}`; },
      onAudio: (pcm) => { if (!muted.value && !talking.value) playChunk(pcm); },
      onActivity: () => {
        nowMs.value = Date.now();
        lastFrameMs.value = nowMs.value;
        streamState.value = 'ONLINE';
        connecting.value = false;
        reconnecting.value = false;
      },
      onBabyActivity: (activity) => {
        // 检测被关闭（OFF）时清掉框与角标；其余状态交给 computed 按开关显隐
        babyActivity.value = activity.state === 'OFF' ? null : activity;
        const prev = lastBabyState;
        lastBabyState = activity.state === 'OFF' ? null : activity.state;
        // 只在「安静/没宝宝 → 有动作」的瞬间播报：刚接入时 prev=null（SSE 补发的
        // 可能是旧 MOVING）不播，持续有动作也不反复播；说话中静默避免自声叠加。
        if (babyEnabled.value && !talking.value
            && isWakeTransition(prev, activity.state)) {
          announceIfNeeded(activity.state, babyEnabled.value);
        }
      },
      onStatus: (state, rate) => {
        streamState.value = state;
        if (rate > 0) fps.value = rate;
      },
      onReconnecting: () => { reconnecting.value = true; },
      onError: () => {
        failed.value = true;
        connecting.value = false;
        reconnecting.value = false;
        streamState.value = 'OFFLINE';
      },
    });
    source.start();
    return;
  }

  await nextTick();
  if (!videoEl.value) {
    connecting.value = false;
    failed.value = true;
    return;
  }
  source = new CameraHlsSource(device.id, videoEl.value, {
    onReady: () => {
      cameraReady.value = true;
      connecting.value = false;
      reconnecting.value = false;
    },
    onReconnecting: () => { reconnecting.value = true; },
    onError: () => {
      failed.value = true;
      connecting.value = false;
      reconnecting.value = false;
      cameraReady.value = false;
    },
  });
  source.start();
}

async function load(): Promise<void> {
  const seq = ++loadSeq;
  if (!auth.loggedIn) {
    go('menu');
    openLogin(() => go('monitor'));
    return;
  }
  if (!auth.monitorAllowed) {
    go('menu');
    showToast('当前邮箱无权查看监控');
    return;
  }
  closeSource();
  stopTalk();
  connecting.value = true;
  failed.value = false;
  reconnecting.value = false;
  try {
    const list = await monitorApi.devices();
    if (seq !== loadSeq || app.screen !== 'monitor') return;
    lastListRefreshMs = Date.now();
    devices.value = list;
    const first = list[0] ?? null;
    currentId.value = first?.id ?? '';
    if (first) {
      await open(first);
    } else {
      connecting.value = false;
    }
  } catch (e) {
    if (seq !== loadSeq || app.screen !== 'monitor') return;
    connecting.value = false;
    failed.value = true;
    showToast(e instanceof Error ? e.message : '画面加载失败');
  }
}

/** 页面停留时刷新设备列表：新手机连进来后直接多一个可点标签。 */
async function refreshDevices(): Promise<void> {
  if (!auth.loggedIn || !auth.monitorAllowed || app.screen !== 'monitor') return;
  try {
    const list = await monitorApi.devices();
    if (app.screen !== 'monitor') return;
    devices.value = list;
    if (!currentId.value) {
      const first = list[0] ?? null;
      if (first) await open(first);
      return;
    }
    if (!list.some((d) => d.id === currentId.value)) {
      closeSource();
      stopTalk();
      currentId.value = '';
      const first = list[0] ?? null;
      if (first) await open(first);
    }
  } catch {
    // 后台静默刷新失败不打断当前观看
  }
}

async function startTalk(): Promise<void> {
  if (!current.value?.talkback || talking.value) return;
  if (!micAvailable.value) {
    showToast('当前环境不支持语音对讲，请用 HTTPS 打开页面');
    return;
  }
  talking.value = true;
  unlockAlert();
  window.addEventListener('pointerup', endTalk);
  const deviceId = current.value.id;
  try {
    stopCapture = await capture((pcm) => {
      if (!talking.value || app.screen !== 'monitor') return;
      void monitorApi.speak(deviceId, toBase64(pcm)).catch(() => {
        // 发送失败不打断观看，松开后可重试
      });
    });
    if (!talking.value) stopTalk();
  } catch {
    stopTalk();
    showToast('请允许使用麦克风后再说话');
  }
}

onMounted(() => {
  onScreenEnter('monitor', () => { void load(); });
  watch(() => app.screen, (screen) => {
    if (screen !== 'monitor') {
      closeSource();
      stopTalk();
    }
  });
  tickTimer = window.setInterval(() => {
    if (app.screen !== 'monitor') return;
    nowMs.value = Date.now();
    if (nowMs.value - lastListRefreshMs >= 5000) {
      lastListRefreshMs = nowMs.value;
      void refreshDevices();
    }
    if (current.value?.kind !== 'APP' || failed.value) return;
    if (lastFrameMs.value && nowMs.value - lastFrameMs.value > 10000) {
      streamState.value = 'OFFLINE';
    } else if (!lastFrameMs.value && nowMs.value - openedAt.value > 10000) {
      connecting.value = false;
      streamState.value = 'OFFLINE';
    }
  }, 1000);
});

onBeforeUnmount(() => {
  if (tickTimer !== undefined) window.clearInterval(tickTimer);
  closeSource();
  stopTalk();
});
</script>

<template>
  <section class="screen monitor-screen" v-show="app.screen === 'monitor'">
    <NavBar title="监控画面" back @back="back" />

    <div class="monitor-tabs">
      <button v-for="device in devices" :key="device.id" type="button"
        class="monitor-tab" :class="{ on: device.id === currentId }"
        @click="open(device)">{{ device.name }}</button>
    </div>

    <div class="monitor-stage">
      <img v-if="current?.kind === 'APP' && frameSrc" :src="frameSrc" alt="实时画面"
        @load="frameSize = { w: ($event.target as HTMLImageElement).naturalWidth, h: ($event.target as HTMLImageElement).naturalHeight }" />
      <video v-else-if="current?.kind === 'CAMERA'" ref="videoEl" playsinline :muted="muted"></video>
      <!-- 婴儿检测框与状态角标：仅检测开启且在线时显示 -->
      <template v-if="babyActive">
        <div v-if="babyBoxStyle" class="baby-box" :style="babyBoxStyle">
          <span class="baby-box-label">宝宝</span>
        </div>
        <div v-if="babyBadge" class="baby-badge" :class="babyBadge.tone">
          <i class="baby-dot"></i><span>{{ babyBadge.text }}</span>
        </div>
      </template>
      <div v-if="showMask" class="monitor-mask">
        <span>{{ statusText }}</span>
        <button v-if="failed" class="monitor-retry" type="button" @click="load()">重新连接</button>
      </div>
    </div>

    <div class="monitor-status">
      <i class="monitor-dot" :class="{ on: online }"></i>
      <span>{{ statusText }}</span>
      <span class="monitor-fps">{{ fpsText }}</span>
    </div>

    <div class="monitor-controls">
      <button class="monitor-ctl" type="button" @click="toggleMute">
        {{ muted ? '打开声音' : '关闭声音' }}
      </button>
      <button v-if="current?.talkback" class="talk-btn" :class="{ holding: talking }"
        type="button" @pointerdown.prevent="startTalk" @pointerup="endTalk" @pointercancel="endTalk">
        {{ talking ? '松开结束' : '按住说话' }}
      </button>
    </div>
    <div v-if="current?.kind === 'APP'" class="monitor-baby-row">
      <button class="baby-switch" :class="{ on: babyEnabled, disabled: !babyAvailable }"
        type="button" :disabled="!babyAvailable || babySwitching || !online" @click="toggleBaby">
        <i class="baby-switch-dot"></i>
        {{ babySwitching ? '切换中…' : babyEnabled ? '关闭宝宝检测' : '开启宝宝检测' }}
      </button>
      <span v-if="!babyAvailable" class="baby-hint">检测器尚未就绪</span>
    </div>
    <p class="monitor-note">仅指定邮箱可见 · 画面与语音不保存</p>
  </section>
</template>
