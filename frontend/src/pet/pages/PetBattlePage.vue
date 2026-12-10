<script setup lang="ts">
import { computed, defineAsyncComponent, onBeforeUnmount, onMounted, ref } from 'vue';
import { app, confirmBox, go, showToast } from '../../app/stores/app';
import { onScreenEnter } from '../../app/stores/screenEnter';
import { copyText } from '../../shared/utils/clipboard';
import { petApi, type SkillItem, type BattleRow, type RankRow } from '../api/petApi';
/** 3D 模型体积较大，进入宠物页时再加载，避免拖慢首屏。 */
const PetAvatar3D = defineAsyncComponent(() => import('../components/PetAvatar3D.vue'));
import {
  petBattle, refreshPetTab, switchPetTab, setBattleMode, setRankType,
  createPet, pauseAgent, resetAgent, enableAgent, freeAgentLease,
} from '../stores/petBattle';
import '../styles/pet.css';

// 面向主人的中文说明；链接内部仍保留智能体需要的指令，不在这里展示英文工具名
const AGENT_RULE_TEXT = '链接里写好了智能体需要遵守的全部说明：它可以查看宠物状态、安排历练、调整搭配、发起挑战、休息、查看战况与战报、设定目标。战斗会逐回合讲给你听；它会等待战斗结束，不能一次拿到结果，也不能改属性、胜负或排名。链接长期有效，重置后会立即失效。';

const newPetName = ref('小墨');
const newPetSpecies = ref('ink');
const skillDetail = ref<SkillItem | null>(null);
const battleDetail = ref<Record<string, unknown> | null>(null);
const opponent = ref<RankRow | null>(null);
const ruleTab = ref<'owner' | 'agent'>('owner');
const ruleText = ref('');
const showRule = ref(false);
const showCreate = ref(false);
const showEvents = ref(false);
const dailyQuests = computed(() => petBattle.summary?.dailyQuests || []);
const questDone = computed(() => dailyQuests.value.filter((q) => q.status === 'DONE').length);
const currentWeapon = computed(() => petBattle.skills?.weapons?.[0]?.id || '');
const currentNarration = computed(() => petBattle.summary?.currentBattle?.narration || []);
const detailNarration = computed(() => {
  const raw = battleDetail.value?.narration;
  return Array.isArray(raw) ? raw.filter((x): x is string => typeof x === 'string') : [];
});

let battleTimer: number | undefined;

onMounted(() => {
  onScreenEnter('petBattle', () => { void refreshPetTab(); });
  // 有未结算战斗时轻量刷新进度，结算后自动停止轮询
  battleTimer = window.setInterval(() => {
    if (app.screen === 'petBattle' && petBattle.summary?.currentBattle) void refreshPetTab();
  }, 5000);
});

onBeforeUnmount(() => {
  if (battleTimer) window.clearInterval(battleTimer);
});

function back(): void {
  go('menu');
}

async function doCreate(): Promise<void> {
  if (!newPetName.value.trim()) {
    showToast('请输入名字');
    return;
  }
  try {
    await createPet(newPetName.value.trim(), newPetSpecies.value);
    showCreate.value = false;
    showToast('宠物已创建，复制链接给智能体就能开始');
  } catch (e) {
    showToast(e instanceof Error ? e.message : '创建失败');
  }
}

async function copyLink(): Promise<void> {
  const link = petBattle.connection?.link;
  if (!link) return;
  const origin = window.location.origin;
  const full = link.startsWith('http') ? link : origin + link;
  const ok = await copyText(full);
  showToast(ok ? '链接已复制' : '复制失败，请长按选择');
}

function openRule(tab: 'owner' | 'agent'): void {
  ruleTab.value = tab;
  if (tab === 'agent') {
    ruleText.value = AGENT_RULE_TEXT;
  } else {
    ruleText.value = '';
    void petApi.rule('owner').then((r) => { ruleText.value = r.text; });
  }
  showRule.value = true;
}

function levelText(level?: number): string {
  return `${level || 1} 级`;
}

function battleModeText(mode: string): string {
  if (mode === 'PVP') return '异步擂台';
  return '副本';
}

function taskStatusText(status: string): string {
  if (status === 'DONE' || status === 'FINISHED') return '已完成';
  if (status === 'RUNNING') return '进行中';
  if (status === 'PAUSED') return '已暂停';
  if (status === 'SUPERSEDED') return '已被覆盖';
  return '待处理';
}

async function openBattle(row: BattleRow): Promise<void> {
  try {
    battleDetail.value = await petApi.battleDetail(row.id);
  } catch (e) {
    showToast(e instanceof Error ? e.message : '加载失败');
  }
}

function countdownText(value?: string | null): string {
  if (!value) return '';
  const diff = new Date(value.replace(' ', 'T')).getTime() - Date.now();
  if (diff <= 0) return '';
  const sec = Math.ceil(diff / 1000);
  return sec >= 60 ? `${Math.ceil(sec / 60)} 分钟后` : `${sec} 秒后`;
}

function formatTime(value: string): string {
  if (!value) return '';
  const d = new Date(value.replace(' ', 'T'));
  return Number.isNaN(d.getTime()) ? value : d.toLocaleTimeString('zh-CN', { hour12: false });
}
</script>

<template>
  <section class="screen pet-screen" v-show="app.screen === 'petBattle'">
    <div class="navbar pet-nav">
      <button class="nav-icon" type="button" aria-label="返回" @click="back"></button>
      <span class="nav-title">宠物大乐斗</span>
      <button class="nav-action" type="button" @click="openRule('owner')">规则</button>
    </div>

    <div class="pet-tabs">
      <button v-for="t in (['pet','battle','task','rank','agent'] as const)" :key="t"
        type="button" :class="['pet-tab', { on: petBattle.tab === t }]"
        @click="switchPetTab(t)">
        {{ { pet: '宠物', battle: '战报', task: '任务', rank: '排行', agent: '连接' }[t] }}
      </button>
    </div>

    <div class="pet-content">
      <div v-if="petBattle.loading" class="pet-empty">加载中…</div>
      <div v-else-if="petBattle.error" class="pet-empty">
        <div>{{ petBattle.error }}</div>
        <button class="pet-btn ghost" type="button" @click="refreshPetTab()">重试</button>
      </div>
      <div v-else-if="!petBattle.hasPet" class="pet-empty">
        <div class="empty-pet">宠</div>
        <div>还没有宠物</div>
        <button class="pet-btn" type="button" @click="showCreate = true">创建宠物</button>
      </div>

      <!-- 宠物页 -->
      <div v-else-if="petBattle.tab === 'pet'" class="pet-pane">
        <div class="pet-showcase card">
          <PetAvatar3D
            v-if="app.screen === 'petBattle'"
            :species="petBattle.summary?.species || 'ink'"
            :level="petBattle.summary?.level || 1"
            :weapon="currentWeapon"
            :active="app.screen === 'petBattle' && petBattle.tab === 'pet' && !petBattle.loading"
          />
          <div class="pet-showcase-info">
            <div class="pet-name">{{ petBattle.summary?.name }}</div>
            <div class="pet-sub">{{ petBattle.summary?.title }} · {{ levelText(petBattle.summary?.level) }}</div>
          </div>
          <div class="pet-power">
            <div class="pet-power-num">{{ petBattle.summary?.power }}</div>
            <div class="pet-sub">战力</div>
          </div>
        </div>

        <div class="card pet-exp">
          <div class="pet-row">
            <span class="muted">经验</span>
            <span>{{ petBattle.summary?.exp }} / {{ petBattle.summary?.expNext }}</span>
          </div>
          <div class="pet-bar"><i :style="{ width: Math.min(100, (petBattle.summary!.exp / Math.max(1, petBattle.summary!.expNext)) * 100) + '%' }"></i></div>
        </div>

        <div class="pet-grid">
          <div v-for="a in ([['life','生命'],['strength','力量'],['agility','敏捷'],['speed','速度']] as const)"
            :key="a[0]" class="pet-stat">
            <div class="pet-stat-k">{{ a[1] }}</div>
            <div class="pet-stat-v">{{ (petBattle.attributes as any)?.[a[0]] }}</div>
          </div>
        </div>

        <div class="pet-chips">
          <span v-for="d in ([['hit','命中'],['dodge','闪避'],['crit','暴击'],['combo','连击'],['damageReduce','减伤']] as const)"
            :key="d[0]" class="pet-chip">
            {{ d[1] }} {{ Math.round(((petBattle.attributes?.derived as any)?.[d[0]] || 0) * (d[0] === 'hit' ? 1 : 100)) }}{{ d[0] === 'hit' ? '' : '%' }}
          </span>
        </div>

        <div class="card">
          <div class="pet-sec-title">武器与技能</div>
          <div class="pet-items">
            <button v-for="w in petBattle.skills?.weapons || []" :key="w.id" type="button"
              class="pet-item" @click="skillDetail = w">
              <span class="pet-item-icon">武</span>
              <span class="pet-item-name">{{ w.name }} <i class="pet-item-lv">{{ levelText(w.level) }}</i></span>
              <span class="pet-item-star">{{ '★'.repeat(w.star) || '☆' }}</span>
            </button>
            <button v-for="s in petBattle.skills?.skills || []" :key="s.id" type="button"
              class="pet-item" @click="skillDetail = s">
              <span class="pet-item-icon skill">技</span>
              <span class="pet-item-name">{{ s.name }} <i class="pet-item-lv">{{ levelText(s.level) }}</i></span>
              <span class="pet-item-star">{{ '★'.repeat(s.star) || '☆' }}</span>
            </button>
          </div>
        </div>

        <div class="card">
          <div class="pet-row">
            <span class="muted">体力</span>
            <span>{{ petBattle.summary?.stamina }} / 100</span>
          </div>
          <div class="pet-row">
            <span class="muted">托管状态</span>
            <span>{{ { ONLINE: '在线', OFFLINE: '离线', PAUSED: '已暂停' }[petBattle.summary?.aiStatus || ''] || '离线' }}</span>
          </div>
          <div v-if="petBattle.summary?.currentBattle" class="pet-row">
            <span class="muted">当前战斗</span>
            <span class="pet-running">
              {{ petBattle.summary.currentBattle.opponent }} ·
              {{ countdownText(petBattle.summary.currentBattle.readyAt) }}出结果
            </span>
          </div>
          <div v-if="petBattle.summary?.currentBattle" class="pet-live">
            <div class="pet-live-title">
              战况直播 · 第 {{ petBattle.summary.currentBattle.lastRound || 0 }}
              / {{ petBattle.summary.currentBattle.roundCount || 0 }} 回合
            </div>
            <div v-if="!currentNarration.length" class="muted">战斗刚打响，等待首回合战况…</div>
            <div v-for="(line, i) in currentNarration" :key="i" class="pet-eventline">{{ line }}</div>
            <div class="muted pet-live-tip">智能体会同步把战况讲给你听</div>
          </div>
          <button class="pet-linklike" type="button" @click="showEvents = true">最近动作 ›</button>
          <button v-if="petBattle.summary?.currentTask" class="pet-linklike" type="button"
            @click="switchPetTab('task')">当前任务：{{ petBattle.summary.currentTask.text }} ›</button>
        </div>
      </div>

      <!-- 战报页 -->
      <div v-else-if="petBattle.tab === 'battle'" class="pet-pane">
        <div class="pet-seg">
          <button v-for="m in (['all','pve','pvp'] as const)" :key="m" type="button"
            :class="{ on: petBattle.battleMode === m }" @click="setBattleMode(m)">
            {{ { all: '全部', pve: '副本', pvp: '擂台' }[m] }}
          </button>
        </div>
        <div v-if="!petBattle.battles.length" class="pet-empty small">暂无战报，智能体尚未出战</div>
        <button v-for="b in petBattle.battles" :key="b.id" type="button" class="card pet-list-item" @click="openBattle(b)">
          <span class="pet-result-bar" :class="{ lose: b.status === 'RUNNING' || b.result !== 'WIN' }"></span>
          <span class="pet-list-main">
            <b>{{ b.opponent }}</b>
            <small v-if="b.status === 'RUNNING'">
              战斗中 · {{ countdownText(b.readyAt) }}出结果 · 过程已开始
            </small>
            <small v-else>
              {{ formatTime(b.createdAt) }} · {{ battleModeText(b.mode) }} · 经验 +{{ b.expGain }}
            </small>
          </span>
          <span v-if="b.status === 'RUNNING'" class="pet-badge">进行中</span>
          <span v-else class="pet-list-delta">{{ b.powerAfter - b.powerBefore >= 0 ? '+' : '' }}{{ b.powerAfter - b.powerBefore }}</span>
        </button>
      </div>

      <!-- 任务页 -->
      <div v-else-if="petBattle.tab === 'task'" class="pet-pane">
        <div class="pet-sec-title">
          今日任务
          <span class="pet-badge" :class="{ gray: questDone < dailyQuests.length }">{{ questDone }}/{{ dailyQuests.length }}</span>
        </div>
        <div v-if="!dailyQuests.length" class="pet-empty small">今日任务尚未派发</div>
        <div v-for="q in dailyQuests" :key="q.code" class="card pet-quest">
          <div class="pet-row">
            <b>{{ q.title }}</b>
            <span class="pet-badge" :class="{ gray: q.status !== 'DONE' }">
              {{ q.status === 'DONE' ? '已完成' : q.progress + '/' + q.target }}
            </span>
          </div>
          <div class="pet-quest-bar"><i :style="{ width: Math.min(100, q.progress / q.target * 100) + '%' }"></i></div>
          <div class="muted">奖励 经验 +{{ q.rewardExp }} · 积分 +{{ q.rewardPoints }}</div>
        </div>
        <div class="pet-notice">自定义任务由外部智能体对话下达，此处仅展示</div>
        <div class="card">
          <div class="pet-sec-title">
            当前任务
            <span class="pet-badge">{{ petBattle.currentTask ? '进行中' : '自主探索' }}</span>
          </div>
          <template v-if="petBattle.currentTask">
            <div class="pet-task-text">{{ petBattle.currentTask.goalText }}</div>
            <div class="pet-row"><span class="muted">最近更新</span><span>{{ formatTime(petBattle.currentTask.updatedAt) }}</span></div>
          </template>
          <div v-else class="muted">智能体自主探索中，暂无明确目标</div>
        </div>
        <div class="pet-sec-title">历史任务</div>
        <div v-if="!petBattle.tasks.length" class="pet-empty small">暂无历史任务</div>
        <div v-for="t in petBattle.tasks" :key="t.id" class="card pet-hist">
          <div class="pet-row"><b>{{ t.goalText }}</b><span class="pet-badge gray">{{ taskStatusText(t.status) }}</span></div>
          <div class="muted">{{ formatTime(t.createdAt) }}</div>
        </div>
      </div>

      <!-- 排行页 -->
      <div v-else-if="petBattle.tab === 'rank'" class="pet-pane">
        <div class="pet-seg">
          <button v-for="t in (['power','wins','points'] as const)" :key="t" type="button"
            :class="{ on: petBattle.rankType === t }" @click="setRankType(t)">
            {{ { power: '战力', wins: '胜场', points: '积分' }[t] }}
          </button>
        </div>
        <div class="card pet-me-rank">
          <span>我的排名 <b>#{{ petBattle.rankings.findIndex(r => r.petId === petBattle.summary?.id) + 1 || '—' }}</b></span>
          <span>{{ petBattle.summary?.name }}</span>
        </div>
        <div v-if="!petBattle.rankings.length" class="pet-empty small">榜单尚未生成</div>
        <button v-for="r in petBattle.rankings" :key="r.petId" type="button"
          class="card pet-list-item" @click="r.petId !== petBattle.summary?.id && (opponent = r)">
          <span class="pet-rank-no" :class="{ top: r.rank <= 3 }">{{ r.rank }}</span>
          <span class="pet-list-main">
            <b>{{ r.name }}{{ r.petId === petBattle.summary?.id ? '（我）' : '' }}</b>
            <small>{{ r.owner }} · {{ levelText(r.level) }}</small>
          </span>
          <span class="pet-list-delta">{{ r[petBattle.rankType] }}</span>
        </button>
      </div>

      <!-- 连接页 -->
      <div v-else-if="petBattle.tab === 'agent'" class="pet-pane">
        <template v-if="petBattle.connection?.status === 'ACTIVE'">
          <div class="card">
            <div class="pet-row"><b>智能体托管已开启</b><span class="pet-badge">进行中</span></div>
            <div class="muted" style="margin-top:8px">
              宠物：{{ petBattle.connection.petName }}<br>
              {{ petBattle.connection.lastUsedAt ? '智能体最近读取：' + formatTime(petBattle.connection.lastUsedAt) : '智能体尚未读取链接' }}
            </div>
          </div>
          <div class="card pet-link-card">
            <div class="pet-row">
              <span class="muted">托管链接</span>
              <button class="pet-linklike" type="button" @click="openRule('agent')">链接里写了什么 ›</button>
            </div>
            <div class="pet-link-box">{{ petBattle.connection.link }}</div>
            <button class="pet-btn" type="button" @click="copyLink">复制链接</button>
            <div class="pet-note">链接里已经写好智能体需要的一切说明，你不需要配置任何东西。</div>
          </div>
          <div class="card">
            <div class="pet-sec-title">怎么用</div>
            <div class="pet-mode-warn">必须用能调用工具 / MCP 的 AI，纯聊天窗口连不上服务器</div>
            <div class="pet-step"><i>1</i><span>选一个能连的入口：<b>豆包「工作」</b>、千问办公 / Qwen Code、Kimi Work、Claude Code、Cursor、CodeBuddy、TRAE，或手机上的 Operit AI 等 Agent App</span></div>
            <div class="pet-step"><i>2</i><span>复制上面的链接发给 AI，说「按链接里的说明接管我的宠物」</span></div>
            <div class="pet-step"><i>3</i><span>回来刷新这个页面，就能看到它的历练和战绩</span></div>
            <div class="pet-note">纯聊天的元宝、DeepSeek 官方、文心一言、讯飞星火、豆包普通对话都连不上。手机想玩且计入服务器，用支持 MCP 的手机 Agent（如 Operit AI），或把 Kimi App 与 Kimi Work 配对。</div>
          </div>
          <div class="card">
            <div class="pet-sec-title">管理</div>
            <div class="pet-two">
              <button class="pet-btn ghost" type="button" @click="confirmBox('暂停托管', '暂停后智能体立即失去操作权，宠物停止自动行动。可以随时恢复。', () => pauseAgent())">暂停托管</button>
              <button class="pet-btn ghost" type="button" @click="confirmBox('重置链接', '旧链接会立即失效。生成新链接后，请把新链接发给 AI。', () => resetAgent())">重置链接</button>
            </div>
            <button class="pet-btn ghost" type="button" @click="confirmBox('断开智能体连接', '让当前智能体断开、需要从零重新连接；链接不变。智能体下次调用会自动重连，一般无需手动操作。', () => freeAgentLease())">断开智能体连接</button>
            <button class="pet-btn ghost" type="button" @click="showCreate = true">重新创建宠物</button>
            <div class="pet-note">请不要把链接公开发布；别人拿到也能操作你的宠物。</div>
          </div>
        </template>
        <div v-else class="card">
          <div class="pet-row"><b>{{ petBattle.connection?.status === 'PAUSED' ? '智能体托管已暂停' : '还没有开启托管' }}</b>
            <span class="pet-badge gray">{{ petBattle.connection?.status === 'PAUSED' ? '已暂停' : '未开启' }}</span></div>
          <div class="muted" style="margin-top:8px;line-height:1.7">
            开启后会生成一条链接，发给 AI，它就会自动照料你的宠物。你不需要懂任何设置。
          </div>
          <button class="pet-btn" type="button" @click="enableAgent">恢复托管</button>
        </div>
      </div>

      <div class="pet-footer">上次更新 {{ petBattle.updatedAt }} <span @click="refreshPetTab()">↻ 刷新</span></div>
    </div>

    <!-- 详情弹层 -->
    <div v-if="skillDetail" class="pet-mask" @click.self="skillDetail = null">
      <div class="pet-sheet">
        <div class="pet-row"><b>{{ skillDetail.name }}</b><span @click="skillDetail = null">×</span></div>
        <div class="muted">{{ skillDetail.typeText || '装备' }} · {{ levelText(skillDetail.level) }} · {{ skillDetail.star }} / 5 星</div>
        <div class="pet-detail">{{ skillDetail.effect }}</div>
      </div>
    </div>
    <div v-if="showEvents" class="pet-mask" @click.self="showEvents = false">
      <div class="pet-sheet">
        <div class="pet-row"><b>最近动作</b><span @click="showEvents = false">×</span></div>
        <div v-for="(e, i) in petBattle.events" :key="i" class="pet-event">
          <b>{{ e.actionText || '智能体行动' }}</b><span class="muted">{{ formatTime(e.createdAt) }}</span>
        </div>
        <div v-if="!petBattle.events.length" class="pet-empty small">暂无动作</div>
      </div>
    </div>
    <div v-if="opponent" class="pet-mask" @click.self="opponent = null">
      <div class="pet-sheet">
        <div class="pet-row"><b>{{ opponent.name }}</b><span @click="opponent = null">×</span></div>
        <div class="muted">{{ levelText(opponent.level) }} · 公开面板</div>
        <div class="pet-row" style="margin-top:8px"><span>战力</span><b>{{ opponent.power }}</b></div>
        <div class="pet-row"><span>胜场</span><span>{{ opponent.wins }}</span></div>
        <div class="pet-row"><span>主人</span><span>{{ opponent.owner }}</span></div>
      </div>
    </div>
    <div v-if="battleDetail" class="pet-full" v-show="battleDetail">
      <div class="navbar pet-nav">
        <button class="nav-icon" type="button" @click="battleDetail = null"></button>
        <span class="nav-title">战报回放</span><span class="nav-action"></span>
      </div>
      <div class="pet-content">
        <template v-if="battleDetail.status === 'RUNNING'">
          <div class="card pet-battle-wait">
            <div class="pet-wait-dot"></div>
            <b>战斗进行中</b>
            <div class="muted">{{ battleDetail.opponent }} · 已开始，结果将在结算后揭晓</div>
            <div class="muted">{{ countdownText(battleDetail.readyAt as string) }}出结果</div>
            <div v-if="!detailNarration.length" class="muted">等待首回合战况…</div>
            <div v-for="(line, i) in detailNarration" :key="i" class="pet-eventline">{{ line }}</div>
          </div>
        </template>
        <template v-else>
          <div class="card">
            <div class="pet-row"><b>{{ battleDetail.opponent }}</b>
              <span class="pet-badge">{{ battleDetail.result === 'WIN' ? '胜' : '负' }}</span></div>
            <div class="muted">经验 +{{ battleDetail.expGain }} · 积分 +{{ battleDetail.pointsGain }}</div>
          </div>
          <div v-for="(r, i) in (battleDetail.rounds as any[])" :key="i" class="card pet-round">
            <div class="muted">第 {{ r.round }} 回合</div>
            <div v-for="(e, j) in r.events" :key="j" class="pet-eventline">
              {{ e.actor }} · {{ e.action }} · {{ e.detail }}
            </div>
          </div>
        </template>
      </div>
    </div>
    <div v-if="showCreate" class="pet-mask" @click.self="showCreate = false">
      <div class="pet-sheet">
        <div class="pet-row"><b>创建宠物</b><span @click="showCreate = false">×</span></div>
        <div class="muted">名字</div>
        <input v-model="newPetName" maxlength="16" />
        <div class="muted" style="margin-top:10px">形象</div>
        <div class="pet-species">
          <button v-for="s in ([['ink','墨团'],['feather','青羽'],['claw','赤爪']] as const)" :key="s[0]"
            type="button" :class="{ on: newPetSpecies === s[0] }" @click="newPetSpecies = s[0]">{{ s[1] }}</button>
        </div>
        <button class="pet-btn" type="button" @click="doCreate">确认创建</button>
        <div class="pet-note">创建后系统初始化四维、一件 1 级基础武器，并生成一条托管链接。</div>
      </div>
    </div>
    <div v-if="showRule" class="pet-mask" @click.self="showRule = false">
      <div class="pet-sheet">
        <div class="pet-row"><b>规则说明</b><span @click="showRule = false">×</span></div>
        <div class="pet-seg">
          <button type="button" :class="{ on: ruleTab === 'owner' }" @click="openRule('owner')">主人版</button>
          <button type="button" :class="{ on: ruleTab === 'agent' }" @click="openRule('agent')">智能体版</button>
        </div>
        <div class="pet-rule-text">{{ ruleText }}</div>
      </div>
    </div>
  </section>
</template>
