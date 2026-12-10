/** 摄像头 HLS 源：临时凭证换取播放地址，优先 hls.js，不支持时用原生播放。 */
import type Hls from 'hls.js';
import { monitorApi } from '../api/monitorApi';

export interface CameraHandlers {
  onReady: () => void;
  onReconnecting: () => void;
  onError: () => void;
}

const BACKOFF = [1000, 2000, 4000] as const;

function withToken(url: string, token: string): string {
  const join = url.includes('?') ? '&' : '?';
  return `${url}${join}token=${encodeURIComponent(token)}`;
}

export class CameraHlsSource {
  private hls: Hls | null = null;
  private retryTimer: number | undefined;
  private retries = 0;
  private active = true;

  constructor(
    private readonly sourceId: string,
    private readonly video: HTMLVideoElement,
    private readonly handlers: CameraHandlers,
  ) {}

  start(): void {
    void this.connect();
  }

  private async connect(): Promise<void> {
    if (!this.active) return;
    try {
      const media = await monitorApi.mediaTicket(this.sourceId);
      if (!this.active) return;
      const url = withToken(media.hlsUrl, media.token);
      // 按需加载播放内核，避免拖慢首屏；凭证每次重新申请，不复用过期地址
      const { default: HlsCtor } = await import('hls.js');
      if (!this.active) return;
      if (HlsCtor.isSupported()) {
        this.attachHls(HlsCtor, url);
      } else {
        this.attachNative(url);
      }
    } catch {
      this.retry();
    }
  }

  private attachHls(HlsCtor: typeof Hls, url: string): void {
    const hls = new HlsCtor();
    this.hls = hls;
    hls.loadSource(url);
    hls.attachMedia(this.video);
    hls.on(HlsCtor.Events.MANIFEST_PARSED, () => {
      if (!this.active) return;
      void this.video.play().catch(() => {});
      this.handlers.onReady();
    });
    hls.on(HlsCtor.Events.ERROR, (_event, data) => {
      if (!data.fatal || !this.active) return;
      hls.destroy();
      if (this.hls === hls) this.hls = null;
      this.retry();
    });
  }

  private attachNative(url: string): void {
    // 原生 HLS 兜底：iOS Safari 等环境直接播放 m3u8，无需额外内核
    this.video.src = url;
    this.video.onloadeddata = () => {
      if (!this.active) return;
      void this.video.play().catch(() => {});
      this.handlers.onReady();
    };
    this.video.onerror = () => {
      if (this.active) this.retry();
    };
  }

  private retry(): void {
    if (!this.active) return;
    if (this.retries >= BACKOFF.length) {
      this.handlers.onError();
      return;
    }
    const delay = BACKOFF[this.retries];
    this.retries += 1;
    this.handlers.onReconnecting();
    this.retryTimer = window.setTimeout(() => { void this.connect(); }, delay);
  }

  close(): void {
    this.active = false;
    if (this.retryTimer !== undefined) window.clearTimeout(this.retryTimer);
    this.retryTimer = undefined;
    this.hls?.destroy();
    this.hls = null;
    this.video.onloadeddata = null;
    this.video.onerror = null;
    this.video.pause();
    this.video.removeAttribute('src');
    this.video.load();
  }
}
