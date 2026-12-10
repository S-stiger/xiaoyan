<script setup lang="ts">
/** 智能体托管页：生成一条链接，交给能调用工具的智能体自动打老虎机。 */
import { computed, onMounted, ref } from 'vue';
import { app, confirmBox, go, showToast } from '../../app/stores/app';
import { auth, openLogin } from '../../app/stores/auth';
import { onScreenEnter } from '../../app/stores/screenEnter';
import { copyText } from '../../shared/utils/clipboard';
import { slotAgentApi, slotApi, type SlotAgentConnection, type SlotAgentReport } from '../api/slotApi';

const connection = ref<SlotAgentConnection | null>(null);
const balance = ref<number | null>(null);
const lossHint = ref('100');
const savedHint = ref<number | null>(100);
const busy = ref(false);
const loading = ref(true);
const report = ref<SlotAgentReport | null>(null);
const showReport = ref(false);

const enabled = computed(() => connection.value?.status === 'ACTIVE');
const statusText = computed(() => {
  const s = connection.value?.status;
  return s === 'ACTIVE' ? '进行中' : s === 'PAUSED' ? '已暂停' : '未开启';
});
const aiStatusText = computed(() => {
  const s = connection.value?.aiStatus;
  return s === 'ONLINE' ? '在线' : s === 'OFFLINE' ? '离线' : s === 'PAUSED' ? '已暂停' : '未连接';
});
const lastReadText = computed(() => {
  const t = connection.value?.lastUsedAt;
  return t ? formatTime(t) : '智能体尚未读取链接';
});
const linkUrl = computed(() => {
  const link = connection.value?.link || '';
  return link.startsWith('http') ? link : window.location.origin + link;
});
const hintValue = computed<number | null>(() => {
  const raw = lossHint.value.trim();
  if (!raw) return null;
  const n = Number(raw);
  return Number.isFinite(n) && n >= 0 ? Math.floor(n) : null;
});
const hintDirty = computed(() => hintValue.value !== savedHint.value);

function formatTime(value: string | null): string {
  if (!value) return '';
  const d = new Date(value.replace(' ', 'T'));
  return Number.isNaN(d.getTime()) ? value : d.toLocaleString('zh-CN', { hour12: false });
}

function signed(n: number): string {
  return n > 0 ? '+' + n.toLocaleString('zh-CN') : n.toLocaleString('zh-CN');
}

async function load(): Promise<void> {
  loading.value = true;
  try {
    const [conn, acc] = await Promise.all([slotAgentApi.connection(), slotApi.account()]);
    connection.value = conn;
    balance.value = acc.points;
    const hint = conn.lossHint ?? 100;
    savedHint.value = hint;
    lossHint.value = String(hint);
  } catch (e) {
    showToast(e instanceof Error ? e.message : '加载失败');
  } finally {
    loading.value = false;
  }
}

/** 开启或更新提示线：开启时生成链接，已开启时更新现有链接的建议值。 */
async function applyEnable(message: string): Promise<void> {
  const raw = lossHint.value.trim();
  if (raw && !Number.isFinite(Number(raw))) {
    showToast('提示线请填写数字');
    return;
  }
  busy.value = true;
  try {
    const conn = await slotAgentApi.enable(hintValue.value);
    connection.value = conn;
    savedHint.value = conn.lossHint;
    showToast(message);
  } catch (e) {
    showToast(e instanceof Error ? e.message : '操作失败');
  } finally {
    busy.value = false;
  }
}

function saveHint(): void { void applyEnable('设置已保存'); }
function enableAgent(): void { void applyEnable('托管已开启'); }

/** 发链接前若提示线被改动，先把新值同步给服务端，再执行后续动作。 */
async function syncHint(): Promise<void> {
  if (!hintDirty.value) return;
  await applyEnable('设置已保存');
}

async function copyLink(): Promise<void> {
  if (!connection.value?.link) return;
  await syncHint();
  const ok = await copyText(linkUrl.value);
  showToast(ok ? '链接已复制' : '复制失败，请长按选择');
}

async function openLink(): Promise<void> {
  if (!connection.value?.link) return;
  await syncHint();
  window.open(linkUrl.value, '_blank', 'noopener');
}

function confirmFreeLease(): void {
  confirmBox('断开智能体连接', '让当前智能体断开、需要从零重新连接；链接不变。智能体下次调用会自动重连，一般无需手动操作。', () => { void doFreeLease(); });
}

async function doFreeLease(): Promise<void> {
  busy.value = true;
  try {
    connection.value = await slotAgentApi.freeLease();
    showToast('已断开智能体连接');
  } catch (e) {
    showToast(e instanceof Error ? e.message : '断开连接失败');
  } finally {
    busy.value = false;
  }
}

function confirmPause(): void {
  confirmBox('暂停托管', '暂停后智能体立即失去操作权，链接暂不可用；可以随时恢复。', () => { void doPause(); });
}

async function doPause(): Promise<void> {
  busy.value = true;
  try {
    connection.value = await slotAgentApi.pause();
    showToast('已暂停托管');
  } catch (e) {
    showToast(e instanceof Error ? e.message : '暂停失败');
  } finally {
    busy.value = false;
  }
}

function confirmReset(): void {
  confirmBox('重置链接', '旧链接会立即失效。生成新链接后，请把新链接发给智能体。', () => { void doReset(); });
}

async function doReset(): Promise<void> {
  busy.value = true;
  try {
    const conn = await slotAgentApi.reset(hintValue.value);
    connection.value = conn;
    savedHint.value = conn.lossHint;
    showToast('新链接已生成');
  } catch (e) {
    showToast(e instanceof Error ? e.message : '重置失败');
  } finally {
    busy.value = false;
  }
}

async function viewReport(): Promise<void> {
  try {
    report.value = await slotAgentApi.report();
    showReport.value = true;
  } catch (e) {
    showToast(e instanceof Error ? e.message : '战绩加载失败');
  }
}

onMounted(() => {
  onScreenEnter('slotAgent', () => {
    if (!auth.loggedIn) {
      go('menu');
      openLogin(() => go('slotAgent'));
      return;
    }
    void load();
  });
});
</script>

<template>
  <section class="screen slot-page slot-agent-screen" v-show="app.screen === 'slotAgent'">
    <div class="phone">
      <header class="navbar agent-nav">
        <button class="nav-back" type="button" aria-label="返回" @click="go('slot')"></button>
        <div class="nav-title">智 能 体 托 管</div>
        <span class="nav-placeholder"></span>
      </header>

      <div v-if="loading" class="agent-loading">加载中…</div>

      <div v-else class="agent-body">
        <div class="agent-card agent-status">
          <div class="agent-row">
            <b>托管状态</b>
            <span class="agent-badge" :class="{ gray: !enabled }">{{ statusText }}</span>
          </div>
          <div class="agent-kv"><span>当前余额</span><b>{{ balance === null ? '—' : balance.toLocaleString('zh-CN') }}</b></div>
          <div class="agent-kv"><span>智能体状态</span><span>{{ aiStatusText }}</span></div>
          <div class="agent-kv"><span>最近读取</span><span>{{ lastReadText }}</span></div>
        </div>

        <div class="agent-card">
          <div class="agent-row">
            <div class="agent-title">授权设置</div>
            <button v-if="enabled" class="agent-mini" type="button" :disabled="busy || !hintDirty" @click="saveHint">保存设置</button>
          </div>
          <label class="agent-field">
            <span>亏损提示线</span>
            <input v-model="lossHint" type="number" min="0" inputmode="numeric" placeholder="100" />
          </label>
          <p class="agent-tip">只是写给智能体的建议，服务端不强制限制；你可随时暂停。</p>
        </div>

        <template v-if="enabled">
          <div class="agent-card">
            <div class="agent-title">托管链接</div>
            <div class="agent-link-box">{{ linkUrl }}</div>
            <div class="agent-two">
              <button class="agent-btn primary" type="button" :disabled="busy" @click="copyLink">复制链接</button>
              <button class="agent-btn ghost" type="button" :disabled="busy" @click="openLink">打开链接</button>
            </div>
            <p class="agent-tip">链接长期有效；请不要公开发布，别人拿到也能操作你的账户。</p>
          </div>

          <div class="agent-card">
            <div class="agent-title">怎么用</div>
            <div class="agent-warn">必须用能调用工具 / MCP 的 AI，纯聊天窗口连不上服务器</div>
            <div class="agent-step"><i>1</i><span>选一个能连的入口：豆包「工作」（doubao.com/work）、千问办公、Kimi 工作版、Claude Code、Cursor，或手机上的 Operit AI 等智能体应用</span></div>
            <div class="agent-step"><i>2</i><span>复制上面的链接发给智能体，说「按链接里的说明接管我的老虎机」</span></div>
            <div class="agent-step"><i>3</i><span>回来刷新这个页面，就能看到托管状态与本场战绩</span></div>
            <p class="agent-tip">纯聊天的对话窗口连不上服务器；手机上请使用支持工具调用的智能体应用。</p>
          </div>

          <div class="agent-card">
            <div class="agent-title">管理</div>
            <div class="agent-two">
              <button class="agent-btn ghost" type="button" :disabled="busy" @click="confirmPause">暂停托管</button>
              <button class="agent-btn ghost" type="button" :disabled="busy" @click="confirmReset">重置链接</button>
            </div>
            <button class="agent-btn ghost full" type="button" @click="viewReport">本场战绩</button>
            <button class="agent-btn ghost full" type="button" :disabled="busy" @click="confirmFreeLease">
              断开智能体连接
            </button>
          </div>
        </template>

        <div v-else class="agent-card">
          <div class="agent-row">
            <b>{{ connection?.status === 'PAUSED' ? '智能体托管已暂停' : '还没有开启托管' }}</b>
            <span class="agent-badge gray">{{ connection?.status === 'PAUSED' ? '已暂停' : '未开启' }}</span>
          </div>
          <p class="agent-tip">开启后会生成一条链接，发给智能体，它就会按链接里的说明自动玩老虎机。你不需要懂任何设置，随时可以暂停。</p>
          <button class="agent-btn primary full" type="button" :disabled="busy" @click="enableAgent">
            {{ connection?.status === 'PAUSED' ? '恢复托管' : '开启托管' }}
          </button>
        </div>

        <div class="agent-card">
          <div class="agent-title">说明</div>
          <p class="agent-tip">智能体领取救济金和你在页面领取是同一份，每天一次。</p>
          <p class="agent-tip">中奖概率不会告诉智能体，它只知道公开赔率。</p>
        </div>
      </div>

      <div v-if="showReport && report" class="agent-mask" @click.self="showReport = false">
        <div class="agent-sheet">
          <div class="agent-row"><b>本场战绩</b><span class="agent-sheet-close" @click="showReport = false">×</span></div>
          <div class="agent-kv"><span>开始时间</span><span>{{ formatTime(report.startedAt) || '—' }}</span></div>
          <div class="agent-kv"><span>跑灯次数</span><span>{{ report.spins ?? 0 }}</span></div>
          <div class="agent-kv"><span>比倍次数</span><span>{{ report.doubles ?? 0 }}</span></div>
          <div class="agent-kv"><span>落袋次数</span><span>{{ report.cashouts ?? 0 }}</span></div>
          <div class="agent-kv"><span>领救济金</span><span>{{ report.reliefs ?? 0 }} 次</span></div>
          <div class="agent-kv"><span>累计押注</span><span>{{ (report.betTotal ?? 0).toLocaleString('zh-CN') }}</span></div>
          <div class="agent-kv"><span>累计中奖</span><span>{{ (report.winTotal ?? 0).toLocaleString('zh-CN') }}</span></div>
          <div class="agent-kv"><span>净收益</span><b :class="(report.net ?? 0) >= 0 ? 'up' : 'down'">{{ signed(report.net ?? 0) }}</b></div>
          <div class="agent-kv"><span>当前积分</span><b>{{ (report.points ?? 0).toLocaleString('zh-CN') }}</b></div>
        </div>
      </div>
    </div>
  </section>
</template>
