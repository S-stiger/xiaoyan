<script setup lang="ts">
/**
 * 老虎机页面：视觉与动画沿用交互原型，所有结果由服务端决定。
 * 每局开始前先拉取最新配置（管理员改动即时生效），再播放动画。
 */
import { onMounted, onBeforeUnmount, ref } from 'vue';
import { slotApi } from '../api/slotApi';
import { createSlotGame, type SlotGameController } from '../engine/slotGame';
import '../styles/slot.css';
import { app, go } from '../../app/stores/app';
import { auth, openLogin } from '../../app/stores/auth';
import { onScreenEnter } from '../../app/stores/screenEnter';

const root = ref<HTMLElement | null>(null);
let controller: SlotGameController | null = null;

// 只创建一次引擎（事件绑定一次）；每次进入页面再刷新配置与账户
onMounted(() => {
  if (!root.value) return;
  const scope = root.value;
  const $ = (id: string) => scope.querySelector<HTMLElement>('#' + id)!;
  controller = createSlotGame({
    root: scope,
    $,
    api: slotApi,
    goBack: () => go('menu'),
    openAdmin: () => go('admin'),
    openPoints: () => go('points'),
    openLeaderboard: () => go('leaderboard'),
    openAgent: () => go('slotAgent'),
    isAdmin: () => auth.role === 'ADMIN',
  });
});

onScreenEnter('slot', () => {
  if (!auth.loggedIn) {
    go('menu');
    openLogin(() => go('slot'));
    return;
  }
  void controller?.start();
});

onBeforeUnmount(() => controller?.destroy());
</script>

<template>
  <section class="screen slot-screen slot-page" v-show="app.screen === 'slot'" ref="root">
    <div class="phone">
      <!-- 顶栏 -->
      <header class="navbar">
        <button class="nav-back" id="backBtn" aria-label="返回"></button>
        <div class="nav-title">老 虎 机</div>
        <div class="nav-side">
          <button class="nav-btn" id="pointsBtn">兑换</button>
          <button class="nav-btn" id="rankBtn">排行</button>
          <button v-if="auth.role === 'ADMIN'" class="nav-btn" id="debugBtn">调参</button>
          <button class="nav-btn" id="rulesBtn">规则</button>
        </div>
      </header>

      <!-- 积分 -->
      <div class="points-row">
        <div class="points-main"><span class="points-label">积分</span><span class="points-num" id="pointsNum">20</span></div>
        <div class="points-actions">
          <button class="relief-btn" id="reliefBtn" style="display:none">领取救济金 +500</button>
          <button class="relief-btn agent-entry" id="agentBtn">AI 托管</button>
        </div>
      </div>

      <!-- 灯盘 -->
      <div class="board" id="board">
        <div class="hub" id="hub">
          <div class="hub-state" id="hubState">准 备 中</div>
          <div class="hub-ico" id="hubIco"></div>
          <div class="hub-name" id="hubName">—</div>
          <div class="hub-odds" id="hubOdds"></div>
          <div class="hub-score" id="hubScore"></div>
        </div>
      </div>

      <!-- 赔率 -->
      <div class="odds-line" id="oddsLine">上轮赔率：— <span class="sep">·</span> 押分后点「跑一次」</div>

      <!-- 押注 -->
      <div class="bet-panel" id="betPanel"></div>
      <div class="bet-foot">
        <span class="total">总押注 <b id="totalBet">0</b></span>
        <button class="clear-btn" id="clearBtn" style="display:none">全部押分 +1</button>
      </div>

      <button class="spin-btn" id="spinBtn" disabled>请 先 押 分</button>

      <div class="toast" id="toast"></div>
      <div class="win-pop" id="winPop"><div class="big" id="winBig">+0</div><div class="small" id="winSmall">本次获得</div></div>

      <!-- 规则 -->
      <div class="overlay" id="rulesOverlay">
        <div class="modal">
          <div class="modal-head"><h3>玩 法 规 则</h3><button class="modal-close" data-close="rulesOverlay">×</button></div>
          <div class="modal-body" id="rulesBody"></div>
          <div class="modal-foot"><button class="primary" data-close="rulesOverlay">知道了</button></div>
        </div>
      </div>

      <!-- 特殊奖演出 -->
      <div class="overlay" id="awardOverlay">
        <div class="award-modal" id="awardBox"></div>
      </div>

      <!-- 比倍 -->
      <div class="overlay" id="doubleOverlay">
        <div class="modal double-modal">
          <div class="modal-head"><h3>比 倍 猜 大 小</h3><button class="modal-close" id="doubleSkipTop">×</button></div>
          <div class="modal-body">
            <div class="double-stake"><div class="lbl">当前比倍本金</div><div class="num" id="doubleStake">0</div></div>
            <div class="double-reveal">
              <div class="dice" id="dice">?</div>
              <div class="dice-hint" id="diceHint">猜小 = 1~6　猜大 = 7~12</div>
            </div>
            <div class="double-result" id="doubleResult"></div>
            <div class="double-btns">
              <button class="guess" id="guessSmall">猜 小 (1-6)</button>
              <button class="guess" id="guessBig">猜 大 (7-12)</button>
            </div>
            <div class="double-btns">
              <button id="cashoutBtn">收手落袋</button>
            </div>
            <div class="debug-note" id="doubleNote">最多连猜 5 次；猜错本金清零。本金未落袋前不计入积分。</div>
          </div>
        </div>
      </div>

      <!-- 二次确认 -->
      <div class="overlay" id="confirmOverlay">
        <div class="modal" style="width:82%">
          <div class="modal-head"><h3>提 示</h3></div>
          <div class="modal-body" style="text-align:center;padding:22px 16px" id="confirmText">确定放弃本次动画吗？</div>
          <div class="modal-foot"><button id="confirmNo">继续</button><button class="primary" id="confirmYes">放弃</button></div>
        </div>
      </div>

    </div>
  </section>
</template>

<style>
.slot-screen { padding: 0; overflow: hidden; }
.slot-screen .phone { width: 100%; height: 100%; max-height: none; border-radius: 0; box-shadow: none; }
</style>
