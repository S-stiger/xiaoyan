/** 监控画面接口：全部走同域 /api，返回 envelope 中的 data。 */
import { api } from '../../shared/api/request';

export interface MonitorDevice {
  id: string;
  name: string;
  kind: 'APP' | 'CAMERA';
  online: boolean | null;
  talkback: boolean;
  lastFrameAt: string | null;
  fps: number;
  hlsUrl?: string;
}

export interface MonitorTicket {
  ticket: string;
  expiresIn: number;
}

export interface MediaTicket {
  token: string;
  expiresIn: number;
  hlsUrl: string;
}

/** 婴儿看护：检测框（归一化 0~1，相对画面）。 */
export interface BabyBox {
  x: number;
  y: number;
  w: number;
  h: number;
}

/** 婴儿看护状态：state=OFF/NO_BABY/QUIET/MOVING。 */
export interface BabyActivity {
  state: 'OFF' | 'NO_BABY' | 'QUIET' | 'MOVING';
  hasBaby: boolean;
  box?: BabyBox;
  sinceMs: number;
}

export interface BabyStatus {
  available: boolean;
  enabled: boolean;
}

export const monitorApi = {
  access: () => api<{ allowed: boolean }>('/monitor/access'),
  devices: () => api<MonitorDevice[]>('/monitor/devices'),
  ticket: (deviceId: string) => api<MonitorTicket>('/monitor/ticket', {
    method: 'POST',
    body: { deviceId },
  }),
  mediaTicket: (sourceId: string) => api<MediaTicket>('/monitor/media-ticket', {
    method: 'POST',
    body: { sourceId },
  }),
  speak: (deviceId: string, pcmBase64: string) => api<{ seq: number }>('/monitor/audio/speak', {
    method: 'POST',
    body: { deviceId, pcm: pcmBase64 },
  }),
  babyStatus: (deviceId: string) => api<BabyStatus>(
    `/monitor/baby/status?deviceId=${encodeURIComponent(deviceId)}`,
  ),
  babySwitch: (deviceId: string, enabled: boolean) => api<{ enabled: boolean }>('/monitor/baby/switch', {
    method: 'POST',
    body: { deviceId, enabled },
  }),
};
