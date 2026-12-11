/** 自研手机的 SSE 画面源：申请临时票据收帧，票据失效后退避重连。 */
import { API_BASE } from '../../shared/api/request';
import { monitorApi, type BabyActivity } from '../api/monitorApi';
import { fromBase64 } from '../audio/pcm';

export type StreamState = 'ONLINE' | 'OFFLINE';

export interface StreamHandlers {
  onFrame: (jpeg: string) => void;
  onAudio: (pcm: Int16Array) => void;
  onActivity: () => void;
  onBabyActivity?: (activity: BabyActivity) => void;
  onStatus: (state: StreamState, fps: number, waitingSeconds: number) => void;
  onReconnecting: () => void;
  onError: () => void;
}

const BACKOFF = [1000, 2000, 4000] as const;

function parseData(raw: string): Record<string, unknown> | null {
  try {
    const parsed: unknown = JSON.parse(raw);
    return parsed && typeof parsed === 'object' ? parsed as Record<string, unknown> : null;
  } catch {
    return null;
  }
}

export class AppStreamSource {
  private es: EventSource | null = null;
  private retryTimer: number | undefined;
  private retries = 0;
  private active = true;

  constructor(
    private readonly deviceId: string,
    private readonly handlers: StreamHandlers,
  ) {}

  start(): void {
    void this.connect();
  }

  private async connect(): Promise<void> {
    if (!this.active) return;
    try {
      const { ticket } = await monitorApi.ticket(this.deviceId);
      if (!this.active) return;
      this.open(ticket);
    } catch {
      this.retry();
    }
  }

  private open(ticket: string): void {
    const url = `${API_BASE}/monitor/stream/${encodeURIComponent(this.deviceId)}`
      + `?ticket=${encodeURIComponent(ticket)}`;
    const es = new EventSource(url);
    this.es = es;

    es.addEventListener('frame', (event) => {
      const data = parseData((event as MessageEvent).data);
      if (typeof data?.jpeg !== 'string') return;
      this.retries = 0;
      this.handlers.onFrame(data.jpeg);
      this.handlers.onActivity();
    });

    es.addEventListener('audio', (event) => {
      const data = parseData((event as MessageEvent).data);
      if (typeof data?.pcm !== 'string') return;
      this.retries = 0;
      this.handlers.onAudio(fromBase64(data.pcm));
      this.handlers.onActivity();
    });

    es.addEventListener('activity', (event) => {
      const data = parseData((event as MessageEvent).data);
      if (typeof data?.state !== 'string') return;
      const state = data.state;
      if (state !== 'OFF' && state !== 'NO_BABY' && state !== 'QUIET' && state !== 'MOVING') return;
      const box = data.box && typeof data.box === 'object'
        ? data.box as Record<string, unknown>
        : undefined;
      const parsed: BabyActivity = {
        state,
        hasBaby: data.hasBaby === true,
        sinceMs: typeof data.sinceMs === 'number' ? data.sinceMs : Date.now(),
      };
      if (box && typeof box.x === 'number' && typeof box.y === 'number'
        && typeof box.w === 'number' && typeof box.h === 'number') {
        parsed.box = { x: box.x, y: box.y, w: box.w, h: box.h };
      }
      this.handlers.onBabyActivity?.(parsed);
    });

    es.addEventListener('status', (event) => {
      const data = parseData((event as MessageEvent).data);
      if (data?.state !== 'ONLINE' && data?.state !== 'OFFLINE') return;
      this.handlers.onStatus(
        data.state,
        typeof data.fps === 'number' ? data.fps : 0,
        typeof data.waitingSeconds === 'number' ? data.waitingSeconds : 0,
      );
    });

    es.addEventListener('ping', () => {
      // 心跳只用于保活，无需处理
    });

    es.onerror = () => {
      // 旧票据已失效：先关闭，杜绝 EventSource 拿旧票据自动重连
      es.close();
      if (this.es === es) this.es = null;
      this.retry();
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
    this.es?.close();
    this.es = null;
  }
}
