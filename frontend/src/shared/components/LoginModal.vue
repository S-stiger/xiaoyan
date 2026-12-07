<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue';
import { auth, closeLogin, isEmailRegistered, loginWithCode, sendLoginCode } from '../../app/stores/auth';
import { ApiError } from '../api/request';

const email = ref('');
const displayName = ref('');
const code = ref('');
const error = ref('');
const busy = ref(false);
const sent = ref(false);
const devCode = ref('');
const countdown = ref(0);
const isNewUser = ref(false);
const emailChecked = ref(false);
let timer: number | undefined;

const emailOk = computed(() => /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email.value.trim()));
const codeOk = computed(() => /^\d{6}$/.test(code.value.trim()));

// 换邮箱后清掉上一次的判断，避免名称框沿用旧邮箱的结果
watch(email, () => {
  isNewUser.value = false;
  emailChecked.value = false;
  displayName.value = '';
});

// 登录层关闭时主动失焦，确保移动端软键盘一并收起、视口恢复
watch(() => auth.loginOpen, (open) => {
  if (!open && document.activeElement instanceof HTMLElement) document.activeElement.blur();
});

function messageOf(e: unknown): string {
  return e instanceof ApiError ? e.message : '操作失败，请稍后重试';
}

async function send(): Promise<void> {
  error.value = '';
  if (!emailOk.value) {
    error.value = '请输入有效的邮箱地址';
    return;
  }
  busy.value = true;
  try {
    // 点「获取验证码」时才校验是否新用户：仅新用户显示名称输入框
    const normalized = email.value.trim().toLowerCase();
    try {
      const registered = await isEmailRegistered(normalized);
      isNewUser.value = !registered;
      emailChecked.value = true;
    } catch {
      // 查询失败时先展示名称框，但不强制必填，避免后端不可用时卡住老用户
      isNewUser.value = true;
      emailChecked.value = false;
    }
    const localCode = await sendLoginCode(normalized);
    sent.value = true;
    devCode.value = localCode ?? '';
    if (localCode) code.value = localCode;
    countdown.value = 60;
    if (timer) window.clearInterval(timer);
    timer = window.setInterval(() => {
      countdown.value -= 1;
      if (countdown.value <= 0 && timer) {
        window.clearInterval(timer);
        timer = undefined;
      }
    }, 1000);
  } catch (e) {
    error.value = messageOf(e);
  } finally {
    busy.value = false;
  }
}

async function submit(): Promise<void> {
  error.value = '';
  if (!emailOk.value || !codeOk.value) {
    error.value = '请填写邮箱与 6 位验证码';
    return;
  }
  if (emailChecked.value && isNewUser.value && !displayName.value.trim()) {
    error.value = '请填写名称';
    return;
  }
  busy.value = true;
  try {
    await loginWithCode(email.value.trim().toLowerCase(), code.value.trim(), displayName.value.trim());
  } catch (e) {
    error.value = messageOf(e);
  } finally {
    busy.value = false;
  }
}

onUnmounted(() => {
  if (timer) window.clearInterval(timer);
});
</script>

<template>
  <div v-if="auth.loginOpen" class="login-mask" role="dialog" aria-modal="true" aria-label="登录">
    <div class="login-panel">
      <div class="seal">严</div>
      <h3>登录后开始使用</h3>
      <p class="lead">邮箱验证即注册 · 登录有效期 7 天</p>

      <label class="field">
        <span>邮箱</span>
        <input v-model="email" type="email" inputmode="email" autocomplete="email" placeholder="you@example.com" />
      </label>

      <label v-if="isNewUser" class="field">
        <span>名称</span>
        <input v-model="displayName" type="text" maxlength="32" autocomplete="nickname" placeholder="排行榜展示的名称" />
      </label>

      <div class="code-row">
        <label class="field">
          <span>验证码</span>
          <input v-model="code" type="text" inputmode="numeric" maxlength="6" autocomplete="one-time-code" placeholder="6 位数字" />
        </label>
        <button class="send-btn" type="button" :disabled="busy || !emailOk || countdown > 0" @click="send">
          {{ countdown > 0 ? `${countdown}s 后重发` : '获取验证码' }}
        </button>
      </div>

      <p v-if="devCode" class="dev-hint">开发模式验证码：{{ devCode }}</p>
      <p v-if="error" class="error">{{ error }}</p>

      <button class="btn primary submit" type="button" :disabled="busy || !emailOk || !codeOk" @click="submit">
        {{ busy ? '请稍候…' : '登录 / 注册' }}
      </button>
      <button class="skip" type="button" @click="closeLogin">稍后再说</button>
      <p class="tip">未注册邮箱验证后自动创建账号；名称用于积分排行榜展示，起卦记录仍保存在本机。</p>
    </div>
  </div>
</template>

<style scoped>
.login-mask {
  position: absolute;
  inset: 0;
  z-index: 40;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 18px;
  background: rgba(43, 43, 43, .48);
  backdrop-filter: blur(3px);
}
.login-panel {
  width: 100%;
  max-width: 320px;
  padding: 22px 20px 18px;
  border: 1px solid var(--border);
  border-radius: 18px;
  background: var(--card);
  box-shadow: 0 18px 44px rgba(30, 20, 10, .22);
  text-align: center;
}
.seal {
  width: 38px;
  height: 38px;
  margin: 0 auto 8px;
  border-radius: 10px;
  background: var(--accent);
  color: #FFFDF8;
  font-family: serif;
  font-size: 22px;
  line-height: 38px;
}
.login-panel h3 { font-family: serif; font-size: 18px; letter-spacing: 2px; margin: 0 0 3px; }
.lead { font-size: 11px; color: var(--muted); margin: 0 0 16px; }
.field { display: block; text-align: left; margin-bottom: 10px; }
.field span { display: block; font-size: 11px; color: var(--muted); margin-bottom: 4px; }
.field input {
  width: 100%;
  height: 40px;
  padding: 0 10px;
  border: 1px solid var(--border);
  border-radius: 10px;
  background: #FFFEFB;
  color: var(--ink);
  font-size: 14px;
  outline: none;
}
.field input:focus { border-color: var(--accent); }
.code-row { display: flex; align-items: flex-end; gap: 8px; }
/* 去掉 label 的下方外边距，否则按钮底部会比输入框低 10px */
.code-row .field { flex: 1; min-width: 0; margin-bottom: 0; }
.send-btn {
  height: 40px;
  padding: 0 10px;
  white-space: nowrap;
  border: 1px solid var(--accent);
  border-radius: 10px;
  background: transparent;
  color: var(--accent);
  font-size: 12px;
}
.send-btn:disabled { opacity: .45; }
.dev-hint { margin: 2px 0 0; font-size: 11px; color: #6B7A75; letter-spacing: 1px; }
.error { margin: 6px 0 0; font-size: 12px; color: var(--accent); }
.submit { margin-top: 14px; }
.skip { display: block; margin: 10px auto 0; border: 0; background: none; color: var(--hint); font-size: 12px; padding: 4px 8px; }
.tip { margin: 8px 0 0; font-size: 10px; line-height: 1.6; color: var(--hint); }
</style>
