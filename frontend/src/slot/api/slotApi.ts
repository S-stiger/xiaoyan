/** 老虎机接口封装：沿用统一 api 客户端（自动带 token）。 */
import { api } from '../../shared/api/request';

export interface SlotCell {
  sym: string;
  size: 'small' | 'big' | 'lucky';
  /** 命中权重，实际概率 = 本格权重 / 24 格权重合计 */
  hitWeight: number;
}

export interface SlotOdds {
  small: number;
  big: number;
}

export interface SlotSpecial {
  id: string;
  name: string;
  weight: number;
  mult: number;
  cells: string;
}

export interface SlotConfig {
  version: number;
  board: SlotCell[];
  odds: Record<string, SlotOdds>;
  /** 幸运格结果池：6 种特殊奖 + id 为 eaten 的「被吃掉」，全部按 weight 抽取 */
  specials: SlotSpecial[];
  freeSpin: { p: number; times: { count: number; weight: number }[] };
  doubleRule: { winP: number; maxRounds: number; smallMax: number; bigMin: number; bigMax: number };
  economy: { initialPoints: number; reliefAmount: number };
}

export interface SlotAccount {
  points: number;
  reliefAvailable: boolean;
  dailyReliefUsed: boolean;
  doublePending: boolean;
  doubleStake: number;
  configVersion: number;
}

export interface SpinRound {
  stopIndex: number;
  stopSymbol: string;
  size: string;
  odds: number | null;
  bet: number;
  baseWin: number;
  luckyHit: boolean;
  special: string | null;
  specialWin: number;
  roundWin: number;
}

export interface SpinResult {
  rounds: SpinRound[];
  special: string | null;
  specialWin: number;
  freeSpins: number;
  canDouble: boolean;
  doubleBase: number;
  reward: number;
  totalBet: number;
  points: number;
  configVersion: number;
}

export interface LeaderboardItem {
  rank: number;
  name: string;
  points: number;
}

export interface LeaderboardData {
  list: LeaderboardItem[];
  me: LeaderboardItem | null;
}

export interface DoubleResult {
  number: number;
  guess: string;
  win: boolean;
  stake: number;
  nextStake: number;
  canDouble: boolean;
  settled?: number;
  lost?: number;
  points?: number;
}

export const slotApi = {
  account: () => api<SlotAccount>('/laohuji/account'),
  config: () => api<SlotConfig>('/laohuji/config'),
  spin: (clientId: string, bets: Record<string, number>) =>
    api<SpinResult>('/laohuji/spin', { method: 'POST', body: { clientId, bets } }),
  double: (guess: 'small' | 'big') =>
    api<DoubleResult>('/laohuji/double', { method: 'POST', body: { guess } }),
  cashout: () => api<{ settled: number; points: number }>('/laohuji/cashout', { method: 'POST' }),
  relief: () => api<{ granted: number; points: number }>('/laohuji/relief', { method: 'POST' }),
  balance: () => api<{ points: number }>('/laohuji/balance'),
  /** 积分排行榜：所有登录用户可读 */
  leaderboard: () => api<LeaderboardData>('/laohuji/leaderboard'),
};

/** 智能体托管连接状态 */
export interface SlotAgentConnection {
  status: 'NONE' | 'ACTIVE' | 'PAUSED';
  link: string;           // /s/SLOT_...
  createdAt: string | null;
  lastUsedAt: string | null;
  aiStatus: 'ONLINE' | 'OFFLINE' | 'PAUSED' | 'NONE';
  lossHint: number | null;
  occupied?: boolean;
  occupiedUntil?: string | null;
}
/** 智能体托管本场战绩 */
export interface SlotAgentReport {
  startedAt: string | null;
  spins: number; doubles: number; cashouts: number; reliefs: number;
  betTotal: number; winTotal: number; net: number;
  points: number;
}
/** 智能体托管接口 */
export const slotAgentApi = {
  connection: () => api<SlotAgentConnection>('/laohuji/agent/connection'),
  enable: (lossHint?: number | null) => api<SlotAgentConnection>('/laohuji/agent/connection/enable', { method: 'POST', body: { lossHint: lossHint ?? null } }),
  freeLease: () => api<SlotAgentConnection>('/laohuji/agent/connection/free', { method: 'POST', body: {} }),
  pause: () => api<SlotAgentConnection>('/laohuji/agent/connection/pause', { method: 'POST', body: {} }),
  reset: (lossHint?: number | null) => api<SlotAgentConnection>('/laohuji/agent/connection/reset', { method: 'POST', body: { lossHint: lossHint ?? null } }),
  report: () => api<SlotAgentReport>('/laohuji/agent/report'),
};

/** 管理员配置接口 */
export const adminApi = {
  saveConfig: (config: SlotConfig) =>
    api<SlotConfig>('/laohuji/config', { method: 'PUT', body: config }),
  resetConfig: () =>
    api<SlotConfig>('/laohuji/config/reset', { method: 'POST' }),
};

/** 积分兑换码：管理员生成/查看，普通用户兑换。 */
export interface PointsCode {
  id: number;
  code: string;
  points: number;
  used: boolean;
  usedBy: number | null;
  usedAt: string | null;
  createdAt: string | null;
}

export interface RedeemResult {
  code: string;
  granted: number;
  points: number;
}

export const pointsApi = {
  generate: (points: number) =>
    api<PointsCode>('/laohuji/codes', { method: 'POST', body: { points } }),
  list: () => api<PointsCode[]>('/laohuji/codes'),
  redeem: (code: string) =>
    api<RedeemResult>('/laohuji/codes/redeem', { method: 'POST', body: { code } }),
};
