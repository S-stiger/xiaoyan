import { reactive } from 'vue';
import type { YaoValue } from '../../divination/domain/types';
import { api } from '../../shared/api/request';
import { clearHistory, loadHistory, saveHistory, type CastRecord } from '../../divination/utils/storage';
import { auth } from './auth';

export type Screen = 'menu' | 'home' | 'ask' | 'cast' | 'result' | 'history' | 'slot' | 'slotAgent' | 'admin' | 'points' | 'adminCodes' | 'leaderboard' | 'petBattle' | 'monitor' | 'xmas';

export interface ModalState {
  title: string;
  text: string;
  onOk: () => void;
}

interface AppState {
  screen: Screen;
  question: string;
  history: CastRecord[];
  current: number;
  readonly: boolean;
  toast: string;
  modal: ModalState | null;
  /** 每次开启新的起卦会话自增，供起卦页重置状态 */
  sessionId: number;
  /** 归书动画期间拦截返回与重复起卦 */
  bookBusy: boolean;
  bookVisible: boolean;
  bookCast: YaoValue[];
}

export const app = reactive<AppState>({
  screen: 'menu',
  question: '',
  history: loadHistory(),
  current: -1,
  readonly: false,
  toast: '',
  modal: null,
  sessionId: 0,
  bookBusy: false,
  bookVisible: false,
  bookCast: [],
});

let toastTimer: number | undefined;

export function showToast(text: string): void {
  app.toast = text;
  if (toastTimer) window.clearTimeout(toastTimer);
  toastTimer = window.setTimeout(() => { app.toast = ''; }, 1800);
}

export function confirmBox(title: string, text: string, onOk: () => void): void {
  app.modal = { title, text, onOk };
}

export function closeModal(): void {
  app.modal = null;
}

export function go(screen: Screen): void {
  if (screen === 'result' && app.current < 0) {
    showToast('请先完成一次起卦');
    return;
  }
  app.screen = screen;
}

export function startCasting(question: string): void {
  app.question = question;
  app.sessionId += 1;
  app.readonly = false;
  app.bookBusy = false;
  app.bookVisible = false;
  app.bookCast = [];
  app.screen = 'cast';
}

export function openRecord(index: number, readonlyMode = true): void {
  if (!app.history[index]) return;
  app.current = index;
  app.readonly = readonlyMode;
  app.screen = 'result';
}

export function showBook(cast: readonly YaoValue[]): void {
  app.bookCast = [...cast];
  app.bookVisible = true;
  app.bookBusy = true;
}

export function closeBook(): void {
  app.bookVisible = false;
  app.bookBusy = false;
  app.bookCast = [];
  go('result');
}

/** 后端只做持久化备份；前端历史仍以 localStorage 为准，不跳转、不刷新列表。 */
function reportRecord(record: CastRecord): void {
  if (!auth.loggedIn) return;
  void api<{ id: number }>('/divination/records', {
    method: 'POST',
    body: {
      question: record.question,
      cast: record.cast,
      holds: record.holds,
      ben: record.ben,
      bian: record.bian,
      clientTime: record.time,
    },
  }).catch(() => {
    // 静默失败：网络或后端不可用时不影响本地缓存与当前流程
  });
}

export function addRecord(record: CastRecord): number {
  app.history.push(record);
  if (app.history.length > 100) app.history.splice(0, app.history.length - 100);
  if (!saveHistory(app.history)) showToast('本次记录未能保存');
  reportRecord(record);
  return app.history.length - 1;
}

export function clearAllRecords(): void {
  app.history = [];
  app.current = -1;
  clearHistory();
}
