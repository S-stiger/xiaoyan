<script setup lang="ts">
import { onMounted } from 'vue';
import BookTransition from '../divination/components/BookTransition.vue';
import LoginModal from '../shared/components/LoginModal.vue';
import AskPage from '../divination/pages/AskPage.vue';
import CastingPage from '../divination/pages/CastingPage.vue';
import HistoryPage from '../divination/pages/HistoryPage.vue';
import HomePage from '../divination/pages/HomePage.vue';
import MenuPage from './pages/MenuPage.vue';
import ResultPage from '../divination/pages/ResultPage.vue';
import SlotMachinePage from '../slot/pages/SlotMachinePage.vue';
import SlotAgentPage from '../slot/pages/SlotAgentPage.vue';
import AdminConfigPage from '../slot/pages/AdminConfigPage.vue';
import AdminCodesPage from '../slot/pages/AdminCodesPage.vue';
import PointsPage from '../slot/pages/PointsPage.vue';
import LeaderboardPage from '../slot/pages/LeaderboardPage.vue';
import PetBattlePage from '../pet/pages/PetBattlePage.vue';
import XmasPage from '../xmas/pages/XmasPage.vue';
import MonitorPage from '../monitor/pages/MonitorPage.vue';
import { app, closeBook, closeModal, go } from './stores/app';
import { auth, initAuth, openLogin } from './stores/auth';

function confirmOk(): void {
  const fn = app.modal?.onOk;
  closeModal();
  fn?.();
}

onMounted(() => {
  void initAuth().then(() => {
    if (!auth.loggedIn) {
      // 首次进入先落到功能菜单，登录层浮在菜单之上
      go('menu');
      openLogin();
    }
  });
});
</script>

<template>
  <!-- 铜钱渐变全局定义：SVG 与飞行动画的克隆共用 -->
  <svg width="0" height="0" style="position:absolute" aria-hidden="true">
    <defs>
      <radialGradient id="coinGold" cx="34%" cy="28%" r="78%">
        <stop offset="0" stop-color="#F8EDC8" />
        <stop offset="0.5" stop-color="#DCC17E" />
        <stop offset="1" stop-color="#A5843F" />
      </radialGradient>
      <radialGradient id="coinGoldDark" cx="34%" cy="28%" r="78%">
        <stop offset="0" stop-color="#EAD49A" />
        <stop offset="0.55" stop-color="#C3A05A" />
        <stop offset="1" stop-color="#8A6C31" />
      </radialGradient>
    </defs>
  </svg>

  <div class="app-shell">
    <MenuPage />
    <HomePage />
    <AskPage />
    <CastingPage />
    <ResultPage />
    <HistoryPage />
    <SlotMachinePage />
    <SlotAgentPage />
    <AdminConfigPage />
    <AdminCodesPage />
    <PointsPage />
    <LeaderboardPage />
    <PetBattlePage />
    <XmasPage />
    <MonitorPage />

    <div id="flyLayer"></div>

    <div class="toast" :class="{ show: !!app.toast }">{{ app.toast }}</div>

    <div v-if="app.modal" class="mask">
      <div class="modal">
        <h3>{{ app.modal.title }}</h3>
        <p>{{ app.modal.text }}</p>
        <div class="row">
          <button class="btn ghost" type="button" @click="closeModal">取消</button>
          <button class="btn primary" style="font-size:14px" type="button" @click="confirmOk">确定</button>
        </div>
      </div>
    </div>

    <BookTransition v-if="app.bookVisible" :cast="app.bookCast" @done="closeBook" />

    <LoginModal />
  </div>
</template>
