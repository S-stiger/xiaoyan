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
};
