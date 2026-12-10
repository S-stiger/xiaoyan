import { reactive } from 'vue';
import { isTokenUsable } from '../../shared/authToken';
import {
  ApiError,
  api,
  cachedEmail,
  cachedName,
  cachedRole,
  clearSession,
  getToken,
  saveSession,
} from '../../shared/api/request';

interface AuthState {
  loggedIn: boolean;
  checking: boolean;
  email: string;
  name: string;
  role: string;
  loginOpen: boolean;
  /** 是否有权查看监控画面，由独立接口决定，失败一律按无权处理 */
  monitorAllowed: boolean;
}

export const auth = reactive<AuthState>({
  loggedIn: false,
  checking: true,
  email: '',
  name: '',
  role: 'USER',
  loginOpen: false,
  monitorAllowed: false,
});

let pendingAction: (() => void) | null = null;
let initPromise: Promise<void> | null = null;

export interface LoginData {
  token: string;
  email: string;
  name: string;
  role: string;
}

function resetUser(): void {
  auth.loggedIn = false;
  auth.email = '';
  auth.name = '';
  auth.role = 'USER';
  auth.monitorAllowed = false;
}

/** 监控权限独立查询；失败保守置 false，绝不影响登录主流程。 */
async function refreshMonitorAccess(): Promise<void> {
  auth.monitorAllowed = false;
  try {
    const data = await api<{ allowed: boolean }>('/monitor/access');
    auth.monitorAllowed = data.allowed === true;
  } catch {
    auth.monitorAllowed = false;
  }
}

async function doInitAuth(): Promise<void> {
  auth.checking = true;
  const token = getToken();
  if (!isTokenUsable(token)) {
    clearSession();
    resetUser();
    auth.checking = false;
    return;
  }
  // 先用缓存恢复展示，避免等待 /auth/me 期间被页面误判为未登录
  auth.email = cachedEmail();
  auth.name = cachedName();
  auth.role = cachedRole();
  try {
    const me = await api<{ email: string; name: string | null; role: string }>('/auth/me');
    auth.email = me.email;
    auth.name = me.name ?? '';
    auth.role = me.role;
    auth.loggedIn = true;
    await refreshMonitorAccess();
  } catch (e) {
    const transient = e instanceof ApiError && (e.code === -1 || e.code === -2);
    if (transient) {
      // 后端暂时不可用：保留本地 token 与缓存身份；后续请求失败会自然清退
      auth.email = cachedEmail();
      auth.name = cachedName();
      auth.role = cachedRole();
      auth.loggedIn = true;
      await refreshMonitorAccess();
    } else {
      clearSession();
      resetUser();
    }
  } finally {
    auth.checking = false;
  }
}

/** 应用启动时调用一次；重复调用返回同一个 Promise。 */
export function initAuth(): Promise<void> {
  if (!initPromise) initPromise = doInitAuth();
  return initPromise;
}

/** 点击功能时若仍在识别登录态，先等待结果再决定是否弹登录层。 */
export async function ensureAuth(): Promise<void> {
  if (auth.checking) await initAuth();
}

/** 打开登录层；onSuccess 用于"点功能时未登录"的续接动作。 */
export function openLogin(onSuccess?: () => void): void {
  pendingAction = onSuccess ?? null;
  auth.loginOpen = true;
}

export function closeLogin(): void {
  auth.loginOpen = false;
  pendingAction = null;
}

/** 邮箱是否已注册：新用户才需要填写名称。 */
export async function isEmailRegistered(email: string): Promise<boolean> {
  const data = await api<{ registered: boolean }>(
    `/auth/check-email?email=${encodeURIComponent(email)}`,
    { auth: false },
  );
  return data.registered === true;
}

export async function sendLoginCode(email: string): Promise<string | null> {
  const data = await api<{ sent: boolean; devCode: string | null }>('/auth/code', {
    method: 'POST',
    body: { email },
    auth: false,
  });
  return data.devCode ?? null;
}

export async function loginWithCode(email: string, code: string, name = ''): Promise<void> {
  const data = await api<LoginData>('/auth/login', {
    method: 'POST',
    body: { email, code, name },
    auth: false,
  });
  saveSession(data.token, data.email, data.role, data.name ?? '');
  auth.email = data.email;
  auth.name = data.name ?? '';
  auth.role = data.role;
  auth.loggedIn = true;
  // 先拿到监控权限再执行登录续接，避免刚登录就被监控页误判为无权
  await refreshMonitorAccess();
  const next = pendingAction;
  auth.loginOpen = false;
  pendingAction = null;
  next?.();
}

export function logout(): void {
  clearSession();
  auth.loggedIn = false;
  auth.email = '';
  auth.name = '';
  auth.role = 'USER';
  auth.monitorAllowed = false;
  auth.loginOpen = false;
  pendingAction = null;
}
