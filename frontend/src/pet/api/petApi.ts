/** 宠物大乐斗展示接口：只做读取与连接管理，玩法全部由智能体经 MCP 完成。 */
import { api } from '../../shared/api/request';

/** 单场战斗节奏：challenge 只开战，readyAt 后 get_battle 才结算。 */
export interface BattlePacing {
  durationSeconds: number;
  pollSeconds: number;
}

export interface CurrentBattle {
  battleId: number;
  status: 'RUNNING' | 'FINISHED';
  mode: string;
  opponent: string;
  progress: number;
  readyAt?: string | null;
  nextPollAt: string;
  roundCount?: number;
  lastRound?: number;
  narration?: string[];
  newNarration?: string[];
}

export interface DailyQuest {
  code: string;
  title: string;
  target: number;
  progress: number;
  rewardExp: number;
  rewardPoints: number;
  status: 'RUNNING' | 'DONE';
}

export interface PetSummary {
  id: number;
  name: string;
  species: string;
  level: number;
  exp: number;
  expNext: number;
  title: string;
  power: number;
  stamina: number;
  staminaMax: number;
  points: number;
  wins: number;
  losses: number;
  aiStatus: string;
  currentTask: Record<string, unknown> | null;
  battlePacing?: BattlePacing;
  currentBattle?: CurrentBattle | null;
  dailyQuests?: DailyQuest[];
}

export interface PetAttributes {
  life: number;
  strength: number;
  agility: number;
  speed: number;
  derived: Record<string, number>;
}

export interface SkillItem {
  id: string;
  name: string;
  type: string;
  typeText?: string;
  star: number;
  level: number;
  damage?: number;
  effect: string;
}

export interface PetSkills {
  weapons: SkillItem[];
  skills: SkillItem[];
}

export interface BattleRow {
  id: number;
  mode: string;
  opponent: string;
  result: string;
  expGain: number;
  pointsGain: number;
  powerBefore: number;
  powerAfter: number;
  createdAt: string;
  status: 'RUNNING' | 'FINISHED';
  readyAt?: string | null;
}

export interface ConnectionInfo {
  status: 'NONE' | 'ACTIVE' | 'PAUSED';
  petName?: string;
  link?: string;
  createdAt?: string;
  lastUsedAt?: string;
  aiStatus?: string;
  occupied?: boolean;
  occupiedUntil?: string | null;
}

export interface RankRow {
  rank: number;
  petId: number;
  name: string;
  species: string;
  level: number;
  power: number;
  wins: number;
  points: number;
  owner: string;
}

export interface TaskRow {
  id: number;
  goalText: string;
  targetJson: Record<string, unknown> | null;
  status: string;
  progressJson: Record<string, unknown> | null;
  createdAt: string;
  updatedAt: string;
}

export interface EventRow {
  action: string;
  actionText?: string;
  payload: unknown;
  code: string | null;
  createdAt: string;
}

export const petApi = {
  me: () => api<PetSummary>('/pet/me'),
  attributes: () => api<PetAttributes>('/pet/me/attributes'),
  skills: () => api<PetSkills>('/pet/me/skills'),
  battles: (mode = 'all') => api<{ list: BattleRow[] }>(`/pet/me/battles?mode=${mode}`),
  battleDetail: (id: number) => api<Record<string, unknown>>(`/pet/me/battles/${id}`),
  tasks: () => api<{ current: TaskRow | null; history: TaskRow[] }>('/pet/me/tasks'),
  dailyQuests: () => api<{ list: DailyQuest[] }>('/pet/me/daily-quests'),
  events: () => api<{ list: EventRow[] }>('/pet/me/events?limit=5'),
  rankings: (type = 'power') => api<{ list: RankRow[]; type: string; me: PetSummary | null }>(
    `/pet/rankings?type=${type}`
  ),
  connection: () => api<ConnectionInfo>('/pet/agent/connection'),
  rule: (type: 'owner' | 'agent') => api<{ text: string }>(`/pet/rule?type=${type}`),
  create: (name: string, species: string) => api<PetSummary>('/pet', {
    method: 'POST',
    body: { name, species },
  }),
  freeLease: () => api<ConnectionInfo>('/pet/agent/connection/free', { method: 'POST', body: {} }),
  pause: () => api<ConnectionInfo>('/pet/agent/connection/pause', { method: 'POST', body: {} }),
  reset: () => api<ConnectionInfo>('/pet/agent/connection/reset', { method: 'POST', body: {} }),
  enable: () => api<ConnectionInfo>('/pet/agent/connection/enable', { method: 'POST', body: {} }),
};
