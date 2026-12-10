/** 语音对讲音频工具：统一 8000Hz、16bit 小端单声道。 */

const TARGET_RATE = 8000;

type AudioContextCtor = typeof AudioContext;

function audioContext(): AudioContext | null {
  const scope = window as Window & { webkitAudioContext?: AudioContextCtor };
  const Ctor: AudioContextCtor | undefined = window.AudioContext ?? scope.webkitAudioContext;
  if (!Ctor) return null;
  if (!ctx) ctx = new Ctor();
  if (ctx.state === 'suspended') void ctx.resume();
  return ctx;
}

let ctx: AudioContext | null = null;

/** 线性插值重采样到 8k，并量化为 16bit 小端 PCM。 */
export function to8k(input: Float32Array, fromRate: number): Int16Array {
  if (!input.length || fromRate <= 0) return new Int16Array(0);
  const ratio = fromRate / TARGET_RATE;
  const length = Math.max(1, Math.round(input.length / ratio));
  const out = new Int16Array(length);
  for (let i = 0; i < length; i += 1) {
    const pos = i * ratio;
    const left = Math.min(Math.floor(pos), input.length - 1);
    const right = Math.min(left + 1, input.length - 1);
    const frac = pos - left;
    const sample = input[left] * (1 - frac) + input[right] * frac;
    const clamped = Math.max(-1, Math.min(1, sample));
    out[i] = clamped < 0 ? Math.round(clamped * 0x8000) : Math.round(clamped * 0x7fff);
  }
  return out;
}

/** 把 base64 的 16bit 小端 PCM 解成 Int16Array。 */
export function fromBase64(base64: string): Int16Array {
  let binary: string;
  try {
    binary = atob(base64);
  } catch {
    return new Int16Array(0);
  }
  const length = Math.floor(binary.length / 2);
  const out = new Int16Array(length);
  for (let i = 0; i < length; i += 1) {
    const low = binary.charCodeAt(i * 2);
    const high = binary.charCodeAt(i * 2 + 1);
    out[i] = (low | (high << 8)) << 16 >> 16;
  }
  return out;
}

/** 分块编码，避免大数组一次性 apply 造成栈溢出。 */
export function toBase64(pcm: Int16Array): string {
  const bytes = new Uint8Array(pcm.buffer, pcm.byteOffset, pcm.byteLength);
  const chunkSize = 8192;
  let binary = '';
  for (let i = 0; i < bytes.length; i += chunkSize) {
    const chunk = Array.from(bytes.subarray(i, i + chunkSize));
    binary += String.fromCharCode.apply(null, chunk);
  }
  return btoa(binary);
}

/** 连续播放的调度点：块与块之间不留空隙；落后太多时直接跳到当前时间，避免延迟累积。 */
let nextPlayAt = 0;

/** 播放一段 8k PCM；浏览器不支持 Web Audio 时静默跳过。 */
export function playChunk(pcm: Int16Array): void {
  if (!pcm.length) return;
  const context = audioContext();
  if (!context) return;
  const buffer = context.createBuffer(1, pcm.length, TARGET_RATE);
  const data = buffer.getChannelData(0);
  for (let i = 0; i < pcm.length; i += 1) data[i] = pcm[i] / 0x8000;
  const source = context.createBufferSource();
  source.buffer = buffer;
  source.connect(context.destination);
  const now = context.currentTime;
  // 超过 1 秒的积压直接丢弃（首块或静音后恢复也从当前时间开始）
  if (nextPlayAt < now || nextPlayAt > now + 1) nextPlayAt = now;
  source.start(nextPlayAt);
  nextPlayAt += buffer.duration;
}

/** 静音切换或切换设备时清空播放调度，恢复后不会补播积压语音。 */
export function resetAudioClock(): void {
  nextPlayAt = 0;
}

/** 是否具备语音对讲条件（麦克风与 Web Audio 均可用）。 */
export function canCapture(): boolean {
  if (typeof navigator === 'undefined' || typeof window === 'undefined') return false;
  const scope = window as Window & { webkitAudioContext?: AudioContextCtor };
  return !!navigator.mediaDevices?.getUserMedia
    && !!(window.AudioContext ?? scope.webkitAudioContext);
}

/**
 * 开始采集麦克风，每约 200ms 回调一段 8k PCM。
 * 返回停止函数；采集链路不回连扬声器，避免啸叫。
 */
export async function capture(onChunk: (pcm: Int16Array) => void): Promise<() => void> {
  const context = audioContext();
  if (!context || !navigator.mediaDevices?.getUserMedia) {
    throw new Error('当前环境不支持语音对讲');
  }
  const stream = await navigator.mediaDevices.getUserMedia({
    audio: { echoCancellation: true, noiseSuppression: true },
  });
  const sampleRate = context.sampleRate;
  const target = sampleRate * 0.2;
  const bufferSize = Math.min(16384, Math.max(256, 2 ** Math.round(Math.log2(target))));
  const input = context.createMediaStreamSource(stream);
  const processor = context.createScriptProcessor(bufferSize, 1, 1);
  const mute = context.createGain();
  mute.gain.value = 0;
  processor.onaudioprocess = (event) => {
    const samples = event.inputBuffer.getChannelData(0);
    onChunk(to8k(samples, sampleRate));
  };
  input.connect(processor);
  processor.connect(mute);
  mute.connect(context.destination);

  let stopped = false;
  return () => {
    if (stopped) return;
    stopped = true;
    processor.onaudioprocess = null;
    input.disconnect();
    processor.disconnect();
    mute.disconnect();
    stream.getTracks().forEach((track) => track.stop());
  };
}
