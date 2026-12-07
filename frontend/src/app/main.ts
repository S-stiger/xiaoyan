import { createApp } from 'vue';
import App from './App.vue';
import './styles/global.css';

// 按钮长按不弹系统菜单/框选；全页禁止拖拽元素
document.addEventListener('contextmenu', (e) => {
  if ((e.target as HTMLElement | null)?.closest('button')) e.preventDefault();
});
document.addEventListener('dragstart', (e) => e.preventDefault());

// 用真实可视高度驱动布局：微信等内置浏览器底部工具栏会占用视口，
// 但 env(safe-area-inset-bottom) 在微信里多为 0，直接 100dvh 会让底部按钮被工具栏遮住。
// visualViewport.height 是工具栏占用后的实际可见高度，优先用它；不支持时回退 innerHeight。
const LOGIN_KEYBOARD_CLASS = 'login-keyboard';
let stableHeight = 0;

function currentHeight(): number {
  const vv = window.visualViewport;
  return vv && vv.height > 0 ? vv.height : window.innerHeight;
}

function isEditable(el: Element | null): boolean {
  if (!el) return false;
  return el.matches('input, textarea, [contenteditable="true"]') || (el as HTMLElement).isContentEditable;
}

function isLoginField(el: Element | null): boolean {
  if (!isEditable(el)) return false;
  const mask = document.querySelector('.login-mask');
  return !!mask && mask.contains(el);
}

function applyLoginKeyboardVars(): void {
  const doc = document.documentElement;
  const vv = window.visualViewport;
  // 登录输入时冻结应用高度，避免软键盘把整页压缩、重新居中。
  doc.style.setProperty('--app-vh', `${stableHeight}px`);
  doc.style.setProperty('--keyboard-vh', `${currentHeight()}px`);
  doc.style.setProperty('--keyboard-offset', `${vv?.offsetTop ?? 0}px`);
  doc.classList.add(LOGIN_KEYBOARD_CLASS);
}

function syncViewport(): void {
  const doc = document.documentElement;
  const h = currentHeight();
  const loginEditing = isLoginField(document.activeElement);
  const keyboardVisible = loginEditing && stableHeight > 0 && h < stableHeight - 100;

  if (keyboardVisible) {
    applyLoginKeyboardVars();
  } else {
    if (!loginEditing) stableHeight = h;
    doc.style.setProperty('--app-vh', `${h}px`);
    doc.classList.remove(LOGIN_KEYBOARD_CLASS);
  }
  doc.classList.toggle('in-wechat', /MicroMessenger/i.test(navigator.userAgent));
}

// 触屏设备在键盘真正弹出前就先把登录弹窗锚到可视区，避免浏览器为了找输入框而移动视觉视口。
document.addEventListener('focusin', (event) => {
  if (!isLoginField(event.target as Element)) return;
  if (!stableHeight) stableHeight = currentHeight();
  if (window.matchMedia?.('(pointer: coarse)').matches) {
    applyLoginKeyboardVars();
    return;
  }
  syncViewport();
});

document.addEventListener('focusout', (event) => {
  if (!isLoginField(event.target as Element)) return;
  window.setTimeout(() => {
    if (isLoginField(document.activeElement)) return;
    const h = currentHeight();
    // 键盘可能比失焦晚一点收起；等可视高度恢复后再更新基准，避免中途跳一下。
    if (h >= stableHeight - 100) {
      stableHeight = h;
      syncViewport();
    }
  }, 120);
});

syncViewport();
window.addEventListener('resize', syncViewport);
window.addEventListener('orientationchange', syncViewport);
if (window.visualViewport) {
  window.visualViewport.addEventListener('resize', syncViewport);
  window.visualViewport.addEventListener('scroll', syncViewport);
}

createApp(App).mount('#app');
