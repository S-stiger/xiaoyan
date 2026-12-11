/** 宝宝醒了的语音提醒：检测到“有动作”时播放内嵌 mp3。
 *
 * 与对讲音频（pcm.ts）分开：这是主动提醒，不受“关闭声音”静音开关影响，
 * 只要宝宝检测开着、状态变为 MOVING 就播报一次。
 *
 * 移动端（iOS Safari / 微信 WebView）自动播放限制：AudioContext 必须在用户
 * 手势的同步调用栈里 resume 并真实播放一段音频才算解锁。所以开启检测、
 * 打开声音、按住说话这些按钮手势里都会调 unlockAlert() 预解锁。
 */
import alertUrl from './baby-awake.mp3?url';

type AudioContextCtor = typeof AudioContext;

/** 两次播报的最小间隔：状态机抖动时（QUIET↔MOVING 快速切换）只播一次，避免吵。 */
export const ANNOUNCE_COOLDOWN_MS = 15000;

let ctx: AudioContext | null = null;
let buffer: AudioBuffer | null = null;
let unlocked = false;
let loading = false;
let lastAnnounceMs = 0;

/** 是否应该播报：纯函数，便于单测。检测开、状态为有动作、且过了冷却期才播。 */
export function shouldAnnounce(
  state: string,
  enabled: boolean,
  nowMs: number,
  lastPlayMs: number,
  cooldownMs: number = ANNOUNCE_COOLDOWN_MS,
): boolean {
  if (!enabled || state !== 'MOVING') return false;
  return nowMs - lastPlayMs >= cooldownMs;
}

/**
 * 是否发生了「醒来」状态转换：从非 MOVING 变为 MOVING。
 * prevState 为 null 表示刚接入还没收到过状态（此时 SSE 补发的可能是旧 MOVING），
 * 不算醒来；持续 MOVING 也不算新的醒来，避免宝宝一直动时反复播报。
 */
export function isWakeTransition(prevState: string | null, state: string): boolean {
  return prevState !== null && prevState !== 'MOVING' && state === 'MOVING';
}

function getCtx(): AudioContext | null {
  const scope = window as Window & { webkitAudioContext?: AudioContextCtor };
  const Ctor: AudioContextCtor | undefined = window.AudioContext ?? scope.webkitAudioContext;
  if (!Ctor) return null;
  if (!ctx) {
    try {
      ctx = new Ctor();
    } catch {
      return null;
    }
  }
  return ctx;
}

/** 提前解码 mp3 到内存；重复调用只加载一次。 */
export function preloadAlert(): void {
  const c = getCtx();
  if (!c || buffer || loading) return;
  loading = true;
  fetch(alertUrl)
    .then((r) => r.arrayBuffer())
    .then((ab) => new Promise<AudioBuffer>((resolve, reject) => {
      c.decodeAudioData(ab, resolve, reject);
    }))
    .then((b) => { buffer = b; })
    .catch(() => { /* 解码失败时保持静默，不影响观看 */ })
    .finally(() => { loading = false; });
}

/** 在用户手势同步栈里调用：解锁 AudioContext，移动端首次播报才能出声。 */
export function unlockAlert(): void {
  const c = getCtx();
  if (!c) return;
  if (c.state === 'suspended' || c.state === 'interrupted') {
    const p = c.resume();
    if (p && typeof p.catch === 'function') p.catch(() => {});
  }
  if (!unlocked) {
    // 播一段 1 帧静音 buffer 才真正解锁（iOS 要求手势里播放）
    const buf = c.createBuffer(1, 1, c.sampleRate);
    const src = c.createBufferSource();
    src.buffer = buf;
    src.connect(c.destination);
    try { src.start(0); } catch { /* 忽略 */ }
    unlocked = true;
  }
  preloadAlert();
}

function playAlert(): void {
  const c = getCtx();
  if (!c || !buffer) return;
  if (c.state === 'suspended' || c.state === 'interrupted') {
    const p = c.resume();
    if (p && typeof p.catch === 'function') p.catch(() => {});
  }
  const src = c.createBufferSource();
  src.buffer = buffer;
  src.connect(c.destination);
  try { src.start(0); } catch { /* 忽略播放失败 */ }
}

/** 检测回调里调用：满足条件才播报一次，并刷新冷却起点。返回是否实际播报。 */
export function announceIfNeeded(
  state: string,
  enabled: boolean,
  nowMs: number = Date.now(),
): boolean {
  if (!shouldAnnounce(state, enabled, nowMs, lastAnnounceMs)) return false;
  lastAnnounceMs = nowMs;
  playAlert();
  return true;
}

/** 切换设备、关闭检测或离开页面时重置冷却，下次有动作能立即提醒。 */
export function resetAlert(): void {
  lastAnnounceMs = 0;
}
