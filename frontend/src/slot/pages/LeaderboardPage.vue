<script setup lang="ts">
/** 积分排行榜：所有登录用户可见，数据来自服务端 laohuji 账户。 */
import { ref } from 'vue';
import NavBar from '../../shared/components/NavBar.vue';
import { slotApi, type LeaderboardData } from '../api/slotApi';
import { app, go, showToast } from '../../app/stores/app';
import { auth, openLogin } from '../../app/stores/auth';
import { onScreenEnter } from '../../app/stores/screenEnter';

const data = ref<LeaderboardData>({ list: [], me: null });
const loading = ref(true);

async function load(): Promise<void> {
  loading.value = true;
  try {
    data.value = await slotApi.leaderboard();
  } catch (e) {
    showToast(e instanceof Error ? e.message : '排行榜加载失败');
  } finally {
    loading.value = false;
  }
}

onScreenEnter('leaderboard', () => {
  if (!auth.loggedIn) {
    loading.value = false;
    go('slot');
    openLogin(() => go('leaderboard'));
    return;
  }
  void load();
});
</script>

<template>
  <section class="screen rank-screen" v-show="app.screen === 'leaderboard'">
    <NavBar title="积 分 排 行 榜" back @back="go('slot')" />

    <div v-if="loading" class="loading">加载中…</div>
    <div v-else class="rank-body">
      <div class="me-card">
        <div>
          <small>我的名次</small>
          <strong v-if="data.me">第 {{ data.me.rank }} 名</strong>
          <strong v-else>— 暂未上榜 —</strong>
        </div>
        <span>{{ data.me ? data.me.points.toLocaleString() + ' 分' : '先玩一局试试' }}</span>
      </div>

      <div class="rank-list">
        <div v-if="!data.list.length" class="empty">还没有玩家上榜</div>
        <div v-for="item in data.list" :key="item.rank"
             :class="['rank-row', { top1: item.rank === 1, top2: item.rank === 2, top3: item.rank === 3, mine: data.me?.rank === item.rank }]">
          <span class="no">{{ item.rank }}</span>
          <span class="nm">{{ item.name }}</span>
          <span class="pts">{{ item.points.toLocaleString() }}</span>
        </div>
      </div>

      <p class="note">按老虎机账户积分从高到低排列；名称在登录 / 注册时填写，老账号显示脱敏邮箱。</p>
    </div>
  </section>
</template>

<style scoped>
.rank-screen { display: flex; flex-direction: column; }
.loading { flex: 1; display: flex; align-items: center; justify-content: center; color: var(--muted); }
.rank-body { flex: 1; min-height: 0; display: flex; flex-direction: column; overflow-y: auto; padding: clamp(10px, 2.5vh, 20px) 18px 16px; scrollbar-width: none; }
.rank-body::-webkit-scrollbar { display: none; }
.me-card { display: flex; align-items: center; justify-content: space-between; flex: none; padding: 12px 14px; border: 1px solid var(--gold, #B8873A); border-radius: 14px; background: linear-gradient(160deg, #FBF6E9, #F1E4C8); }
.me-card div { display: flex; flex-direction: column; gap: 3px; }
.me-card small { font-size: 11px; letter-spacing: 2px; color: var(--muted); }
.me-card strong { font-family: serif; font-size: 19px; color: var(--accent); }
.me-card span { font-size: 13px; color: var(--accent); font-variant-numeric: tabular-nums; }
.rank-list { flex: none; margin-top: 12px; border: 1px solid var(--border); border-radius: 14px; background: var(--card); overflow: hidden; }
.rank-row { display: flex; align-items: center; gap: 10px; min-height: 38px; padding: 5px 12px; border-bottom: 1px dashed var(--border); }
.rank-row:last-child { border-bottom: 0; }
.rank-row .no { width: 24px; height: 24px; flex: none; display: flex; align-items: center; justify-content: center; border-radius: 50%; background: #F3EDE0; color: var(--muted); font-size: 11px; font-variant-numeric: tabular-nums; }
.rank-row.top1 .no { background: var(--accent); color: #FFFDF8; }
.rank-row.top2 .no { background: #C9A24A; color: #FFFDF8; }
.rank-row.top3 .no { background: #8A9A86; color: #FFFDF8; }
.rank-row .nm { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: 13px; }
.rank-row .pts { font-family: serif; font-size: 14px; color: var(--accent); font-variant-numeric: tabular-nums; }
.rank-row.mine { background: var(--accent-soft); }
.mine .nm::after { content: " · 我"; font-size: 10px; color: var(--accent); }
.empty { padding: 24px; text-align: center; font-size: 12px; color: var(--hint); }
.note { flex: none; margin: 10px 2px 0; font-size: 10px; line-height: 1.6; color: var(--hint); }
</style>
