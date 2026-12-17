<script setup lang="ts">
import NavBar from '../../shared/components/NavBar.vue';
import { app, go, type Screen } from '../stores/app';
import { auth, ensureAuth, openLogin } from '../stores/auth';

async function enterFeature(screen: Screen): Promise<void> {
  await ensureAuth();
  if (!auth.loggedIn) {
    openLogin(() => go(screen));
    return;
  }
  go(screen);
}
</script>

<template>
  <section class="screen menu-screen" v-show="app.screen === 'menu'">
    <NavBar title="功能菜单" />

    <div class="feature-list">
      <button class="feature-card" type="button" @click="enterFeature('home')">
        <span class="feature-icon">
          <svg viewBox="0 0 48 48" aria-hidden="true">
            <circle cx="24" cy="24" r="20" fill="none" stroke="#C9B896" stroke-width="1" />
            <circle cx="24" cy="24" r="16" fill="none" stroke="#D8C9A8" stroke-width=".8" />
            <path d="M24 8 A16 16 0 0 1 24 40 A8 8 0 0 1 24 24 A8 8 0 0 0 24 8 Z" fill="#2B2B2B" />
            <circle cx="24" cy="16" r="3.4" fill="#2B2B2B" />
            <circle cx="24" cy="32" r="3.4" fill="#F7F4ED" />
          </svg>
        </span>
        <span class="feature-body">
          <b>算一卦</b>
          <small>铜钱六爻 · 文化参考</small>
        </span>
        <span class="feature-arrow" aria-hidden="true">›</span>
      </button>

      <button class="feature-card" type="button" @click="enterFeature('slot')">
        <span class="feature-icon">
          <svg viewBox="0 0 48 48" aria-hidden="true">
            <rect x="7" y="8" width="34" height="32" rx="5" fill="none" stroke="#B8873A" stroke-width="2" />
            <rect x="11" y="12" width="26" height="16" rx="2" fill="#F7F4ED" stroke="#D8C9A8" stroke-width="1" />
            <circle cx="18" cy="20" r="3.2" fill="#A83232" />
            <circle cx="24" cy="20" r="3.2" fill="#B8873A" />
            <circle cx="30" cy="20" r="3.2" fill="#3E7A46" />
            <rect x="14" y="32" width="20" height="4" rx="2" fill="#B9A982" />
          </svg>
        </span>
        <span class="feature-body">
          <b>老虎机</b>
          <small>街机跑灯 · 水果机</small>
        </span>
        <span class="feature-arrow" aria-hidden="true">›</span>
      </button>

      <button class="feature-card" type="button" @click="enterFeature('petBattle')">
        <span class="feature-icon">
          <svg viewBox="0 0 48 48" aria-hidden="true">
            <circle cx="24" cy="27" r="13" fill="#F7F4ED" stroke="#B8873A" stroke-width="1.6" />
            <circle cx="19" cy="25" r="1.8" fill="#2B2B2B" />
            <circle cx="29" cy="25" r="1.8" fill="#2B2B2B" />
            <path d="M21 32c2 2 4 2 6 0" fill="none" stroke="#A83232" stroke-width="1.6" stroke-linecap="round" />
            <path d="M15 14l3 5M33 14l-3 5" stroke="#A83232" stroke-width="1.6" stroke-linecap="round" />
          </svg>
        </span>
        <span class="feature-body">
          <b>宠物大乐斗</b>
          <small>AI 托管历练 · 战力排行</small>
        </span>
        <span class="feature-arrow" aria-hidden="true">›</span>
      </button>

      <button class="feature-card" type="button" @click="enterFeature('xmas')">
        <span class="feature-icon">
          <svg viewBox="0 0 48 48" aria-hidden="true">
            <path d="M24 6L14 20h5l-7 11h9v7h6v-7h9l-7-11h5z" fill="#3E7A46" />
            <path d="M24 6L18 18h4l-5 9h5v9h4v-9h5l-5-9h4z" fill="#2B5E38" opacity=".7" />
            <path d="M24 5l1.8 4.2 4.5.4-3.4 3 1 4.4L24 15l-3.9 2 1-4.4-3.4-3 4.5-.4z" fill="#D4A44C" />
            <circle cx="24" cy="17" r="1.4" fill="#A83232" />
            <circle cx="19" cy="23" r="1.2" fill="#D4A44C" />
            <circle cx="29" cy="26" r="1.2" fill="#A83232" />
          </svg>
        </span>
        <span class="feature-body">
          <b>星光圣诞树</b>
          <small>手势互动 · 聚散星光</small>
        </span>
        <span class="feature-arrow" aria-hidden="true">›</span>
      </button>

      <button v-if="auth.monitorAllowed" class="feature-card" type="button" @click="enterFeature('monitor')">
        <span class="feature-icon">
          <svg viewBox="0 0 48 48" aria-hidden="true">
            <rect x="6" y="13" width="30" height="22" rx="4" fill="none" stroke="#B8873A" stroke-width="2" />
            <circle cx="21" cy="24" r="6" fill="none" stroke="#A83232" stroke-width="1.6" />
            <circle cx="21" cy="24" r="2" fill="#A83232" />
            <path d="M36 19l6-3v16l-6-3z" fill="#2B2B2B" />
          </svg>
        </span>
        <span class="feature-body">
          <b>监控画面</b>
          <small>实时画面 · 指定邮箱可见</small>
        </span>
        <span class="feature-arrow" aria-hidden="true">›</span>
      </button>

      <button v-if="auth.role === 'ADMIN'" class="feature-card" type="button" @click="enterFeature('adminCodes')">
        <span class="feature-icon">
          <svg viewBox="0 0 48 48" aria-hidden="true">
            <rect x="7" y="11" width="34" height="26" rx="5" fill="none" stroke="#B8873A" stroke-width="2" />
            <path d="M14 20h6M14 27h10" stroke="#A83232" stroke-width="2" stroke-linecap="round" />
            <circle cx="32" cy="25" r="5" fill="none" stroke="#A83232" stroke-width="2" />
            <path d="M32 22v6M29.5 25h5" stroke="#A83232" stroke-width="1.5" stroke-linecap="round" />
          </svg>
        </span>
        <span class="feature-body">
          <b>生成兑换码</b>
          <small>管理员 · 生成并复制兑换码</small>
        </span>
        <span class="feature-arrow" aria-hidden="true">›</span>
      </button>
    </div>

    <div class="menu-foot">
      <div class="bagua-chars">☰ ☱ ☲ ☳ ☴ ☵ ☶ ☷</div>
      <div class="home-ornament">◆ ───── ◆</div>
      <p class="disclaimer">文化参考 · 非命运预测</p>
    </div>
  </section>
</template>

<style scoped>
.menu-screen { display: flex; flex-direction: column; }

.feature-list { display: flex; flex-direction: column; gap: var(--gap); margin-top: clamp(12px, 2.5vh, 24px); }
.feature-card { display: flex; align-items: center; gap: 14px; width: 100%; min-height: clamp(66px, 11vh, 88px); padding: 12px 14px; border: 1px solid var(--border); border-radius: 16px; background: var(--card); box-shadow: 0 4px 18px rgba(43, 43, 43, .05); text-align: left; color: var(--ink); transition: border-color .15s, transform .1s; }
.feature-card:not(.coming):active { transform: scale(.99); }
.feature-card:not(.coming):hover { border-color: var(--accent); }
.feature-icon { display: flex; align-items: center; justify-content: center; width: clamp(42px, 7vh, 54px); height: clamp(42px, 7vh, 54px); flex: 0 0 auto; border-radius: 12px; background: linear-gradient(140deg, #FBF6E9, #EFE5CE); }
.feature-icon svg { width: 100%; height: 100%; display: block; }
.feature-icon.placeholder { font-size: 22px; color: #B9A982; border: 1px dashed #D8C9A8; background: transparent; }
.feature-body { display: flex; flex-direction: column; gap: 4px; min-width: 0; }
.feature-body b { font-family: serif; font-size: clamp(16px, 2.4vh, 19px); letter-spacing: 2px; font-weight: 600; }
.feature-body small { font-size: clamp(11px, 1.7vh, 13px); color: var(--muted); }
.feature-arrow { margin-left: auto; font-size: 22px; color: var(--accent); }
.feature-badge { margin-left: auto; font-size: 11px; color: var(--hint); border: 1px dashed var(--border); border-radius: 999px; padding: 3px 8px; white-space: nowrap; }
.coming { opacity: .62; border-style: dashed; }
.coming .feature-badge { color: var(--muted); }

.menu-foot { margin-top: auto; text-align: center; }
.menu-foot .bagua-chars { margin: 0; }
.menu-foot .disclaimer { margin: calc(var(--gap) * .6) 0 0; }
</style>
