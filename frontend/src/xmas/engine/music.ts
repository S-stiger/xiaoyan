/**
 * 内置音乐播放（F10）：<audio loop> 按主题切文件 + 交叉淡入淡出
 * 音频文件为全网下载的欢快歌曲，见 public/xmas-assets/audio/SOURCES.md
 */
import { XMAS_PARAMS } from '../config';
import type { XmasTheme } from '../domain/types';

const BASE = `${import.meta.env.BASE_URL}xmas-assets/audio`;

export class XmasMusic {
  private audio: HTMLAudioElement | null = null;
  private fadeTimer = 0;
  private muted = false;
  private currentThemeId = '';

  /** 首次用户交互后调用，尝试播放当前主题音乐。 */
  async start(theme: XmasTheme): Promise<void> {
    this.currentThemeId = theme.id;
    if (!this.audio) {
      this.audio = new Audio();
      this.audio.loop = true;
      this.audio.preload = 'auto';
      this.audio.volume = this.muted ? 0 : XMAS_PARAMS.music.volume;
    }
    this.setSource(theme);
    await this.playSafe();
  }

  private setSource(theme: XmasTheme): void {
    if (!this.audio) return;
    const src = `${BASE}/${theme.audio}`;
    if (this.audio.src !== new URL(src, window.location.href).href) {
      this.audio.src = src;
    }
  }

  private async playSafe(): Promise<void> {
    if (!this.audio || this.muted) return;
    try {
      await this.audio.play();
    } catch {
      // 浏览器自动播放策略拦截：静默，等下次用户交互再试
    }
  }

  /** 切主题：淡出 → 换 src → 淡入，不重建 DOM。 */
  switchTheme(theme: XmasTheme): void {
    if (theme.id === this.currentThemeId) return;
    this.currentThemeId = theme.id;
    if (!this.audio) {
      this.start(theme);
      return;
    }
    window.clearInterval(this.fadeTimer);
    const target = this.muted ? 0 : XMAS_PARAMS.music.volume;
    const durationMs = XMAS_PARAMS.music.crossfade * 1000;
    const steps = 12;
    const stepMs = durationMs / steps / 2;
    const from = this.audio.volume;
    let i = 0;

    // 淡出
    this.fadeTimer = window.setInterval(() => {
      i += 1;
      if (this.audio) this.audio.volume = from * (1 - i / steps);
      if (i >= steps) {
        window.clearInterval(this.fadeTimer);
        this.setSource(theme);
        void this.audio?.play().catch(() => {});
        // 淡入
        let j = 0;
        this.fadeTimer = window.setInterval(() => {
          j += 1;
          if (this.audio) this.audio.volume = target * (j / steps);
          if (j >= steps) {
            window.clearInterval(this.fadeTimer);
            if (this.audio) this.audio.volume = target;
          }
        }, stepMs);
      }
    }, stepMs);
  }

  /** 开/关音乐：关则静音并暂停，开则恢复播放。 */
  toggleMute(): boolean {
    this.muted = !this.muted;
    if (!this.audio) return this.muted;
    if (this.muted) {
      this.audio.pause();
    } else {
      this.audio.volume = XMAS_PARAMS.music.volume;
      void this.playSafe();
    }
    return this.muted;
  }

  get isMuted(): boolean {
    return this.muted;
  }

  /** 离开页面：停止播放并释放。 */
  stop(): void {
    window.clearInterval(this.fadeTimer);
    this.fadeTimer = 0;
    if (this.audio) {
      this.audio.pause();
      this.audio.currentTime = 0;
      this.audio.removeAttribute('src');
      this.audio.load();
      this.audio = null;
    }
    this.currentThemeId = '';
  }
}
