import { reactive } from 'vue';
import { petApi, type PetSummary, type PetAttributes, type PetSkills, type BattleRow,
  type TaskRow, type RankRow, type EventRow, type ConnectionInfo } from '../api/petApi';

export type PetTab = 'pet' | 'battle' | 'task' | 'rank' | 'agent';

interface PetBattleState {
  tab: PetTab;
  loading: boolean;
  error: string;
  hasPet: boolean;
  summary: PetSummary | null;
  attributes: PetAttributes | null;
  skills: PetSkills | null;
  battles: BattleRow[];
  battleMode: 'all' | 'pve' | 'pvp';
  currentTask: TaskRow | null;
  tasks: TaskRow[];
  rankType: 'power' | 'wins' | 'points';
  rankings: RankRow[];
  events: EventRow[];
  connection: ConnectionInfo | null;
  updatedAt: string;
}

export const petBattle = reactive<PetBattleState>({
  tab: 'pet',
  loading: true,
  error: '',
  hasPet: false,
  summary: null,
  attributes: null,
  skills: null,
  battles: [],
  battleMode: 'all',
  currentTask: null,
  tasks: [],
  rankType: 'power',
  rankings: [],
  events: [],
  connection: null,
  updatedAt: '',
});

function stamp(): void {
  petBattle.updatedAt = new Date().toLocaleTimeString('zh-CN', { hour12: false });
}

/** 每次进入页面/页签都刷新对应数据，失败只提示不抛出。 */
export async function refreshPetTab(tab: PetTab = petBattle.tab): Promise<void> {
  petBattle.error = '';
  try {
    const summary = await petApi.me();
    petBattle.hasPet = !!summary && !!summary.id;
    if (!petBattle.hasPet) {
      petBattle.loading = false;
      stamp();
      return;
    }
    petBattle.summary = summary;
    if (tab === 'pet') {
      const [attrs, skills, evts] = await Promise.all([
        petApi.attributes(), petApi.skills(), petApi.events(),
      ]);
      petBattle.attributes = attrs;
      petBattle.skills = skills;
      petBattle.events = evts.list;
    } else if (tab === 'battle') {
      const { list } = await petApi.battles(petBattle.battleMode);
      petBattle.battles = list;
    } else if (tab === 'task') {
      const data = await petApi.tasks();
      petBattle.currentTask = data.current;
      petBattle.tasks = data.history;
    } else if (tab === 'rank') {
      const data = await petApi.rankings(petBattle.rankType);
      petBattle.rankings = data.list;
    } else if (tab === 'agent') {
      petBattle.connection = await petApi.connection();
    }
    petBattle.loading = false;
    stamp();
  } catch (e) {
    petBattle.loading = false;
    petBattle.error = e instanceof Error ? e.message : '加载失败';
  }
}

export async function switchPetTab(tab: PetTab): Promise<void> {
  petBattle.tab = tab;
  petBattle.loading = true;
  await refreshPetTab(tab);
}

export async function setBattleMode(mode: 'all' | 'pve' | 'pvp'): Promise<void> {
  petBattle.battleMode = mode;
  await refreshPetTab('battle');
}

export async function setRankType(type: 'power' | 'wins' | 'points'): Promise<void> {
  petBattle.rankType = type;
  await refreshPetTab('rank');
}

export async function createPet(name: string, species: string): Promise<void> {
  await petApi.create(name, species);
  petBattle.hasPet = true;
  await switchPetTab('agent');
}

/** 主人可一键断开当前智能体连接、强制其从零重连，链接不变。 */
export async function freeAgentLease(): Promise<void> {
  petBattle.connection = await petApi.freeLease();
  await refreshPetTab('agent');
}

export async function pauseAgent(): Promise<void> {
  petBattle.connection = await petApi.pause();
  await refreshPetTab('agent');
}

export async function resetAgent(): Promise<void> {
  petBattle.connection = await petApi.reset();
  await refreshPetTab('agent');
}

export async function enableAgent(): Promise<void> {
  petBattle.connection = await petApi.enable();
  await refreshPetTab('agent');
}
