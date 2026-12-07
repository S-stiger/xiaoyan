<script setup lang="ts">
/** 积分兑换页：普通用户输入管理员发来的兑换码，一次性兑换积分。 */
import { ref } from 'vue';
import NavBar from '../../shared/components/NavBar.vue';
import { pointsApi, slotApi } from '../api/slotApi';
import { app, go, showToast } from '../../app/stores/app';
import { auth, openLogin } from '../../app/stores/auth';
import { onScreenEnter } from '../../app/stores/screenEnter';

const code = ref('');
const points = ref(0);
const lastGain = ref<number | null>(null);
const busy = ref(false);
const loading = ref(true);

async function load(): Promise<void> {
  loading.value = true;
  try {
    points.value = (await slotApi.account()).points;
  } catch (e) {
    showToast(e instanceof Error ? e.message : '积分加载失败');
  } finally {
    loading.value = false;
  }
}

async function redeem(): Promise<void> {
  const value = code.value.trim();
  if (!value) {
    showToast('请输入兑换码');
    return;
  }
  busy.value = true;
  try {
    const result = await pointsApi.redeem(value);
    points.value = result.points;
    lastGain.value = result.granted;
    code.value = '';
    showToast(`兑换成功，积分 +${result.granted}`);
  } catch (e) {
    showToast(e instanceof Error ? e.message : '兑换失败');
  } finally {
    busy.value = false;
  }
}

onScreenEnter('points', () => {
  code.value = '';
  lastGain.value = null;
  if (!auth.loggedIn) {
    loading.value = false;
    go('slot');
    openLogin(() => go('points'));
    return;
  }
  void load();
});
</script>

<template>
  <section class="screen points-screen" v-show="app.screen === 'points'">
    <NavBar title="积 分 兑 换" back @back="go('slot')" />

    <div class="points-body">
      <div class="balance-card">
        <small>当前积分</small>
        <strong>{{ loading ? '—' : points.toLocaleString() }}</strong>
        <span>老虎机账户余额</span>
      </div>

      <div class="exchange-card">
        <h3>输入兑换码</h3>
        <p>管理员生成的兑换码形如 SYG-XXXX-XXXX-XXXX，不区分大小写。</p>
        <input v-model.trim="code" type="text" autocomplete="off" spellcheck="false"
               placeholder="SYG-XXXX-XXXX-XXXX" :disabled="busy"
               @keyup.enter="redeem" />
        <button class="primary" type="button" :disabled="busy || !code" @click="redeem">
          {{ busy ? '兑换中…' : '确 认 兑 换' }}
        </button>
        <p v-if="lastGain !== null" class="success">上次兑换成功：+{{ lastGain }} 积分</p>
      </div>

      <div class="note">
        <p><b>说明</b></p>
        <p>每个兑换码只能兑换一次，兑换后积分立即到账。</p>
        <p v-if="auth.role === 'ADMIN'">管理员可在菜单「生成兑换码」中创建并复制兑换码。</p>
      </div>
    </div>
  </section>
</template>

<style scoped>
.points-screen { display: flex; flex-direction: column; }
.points-body { flex: 1; min-height: 0; padding: clamp(16px, 4vh, 32px) 20px 20px; }
.balance-card { display: flex; flex-direction: column; align-items: center; gap: 4px; padding: 18px 12px; border: 1px solid var(--gold, #B8873A); border-radius: 16px; background: linear-gradient(160deg, #FBF6E9, #F1E4C8); }
.balance-card small { font-size: 12px; letter-spacing: 2px; color: var(--muted); }
.balance-card strong { font-size: 38px; line-height: 1.2; color: var(--accent); font-variant-numeric: tabular-nums; }
.balance-card span { font-size: 10px; color: var(--hint); letter-spacing: 1px; }
.exchange-card { margin-top: 16px; border: 1px solid var(--border); border-radius: 16px; background: var(--card); padding: 14px; }
.exchange-card h3 { font-family: serif; font-size: 16px; letter-spacing: 2px; margin: 0 0 4px; }
.exchange-card p { font-size: 11px; color: var(--muted); line-height: 1.6; margin: 0 0 10px; }
.exchange-card input { width: 100%; box-sizing: border-box; border: 1px solid var(--border); border-radius: 10px; padding: 11px 12px; font-size: 14px; letter-spacing: 1px; text-align: center; background: #FBF8F0; color: var(--ink); }
.exchange-card .primary { width: 100%; margin-top: 12px; min-height: 44px; font-size: 15px; letter-spacing: 3px; }
.exchange-card .success { color: var(--accent); margin: 10px 0 0; }
.note { margin-top: 18px; padding: 10px 12px; border-radius: 12px; background: var(--accent-soft); }
.note p { font-size: 11px; color: var(--muted); line-height: 1.7; margin: 0; }
.note b { color: var(--accent); }
</style>
