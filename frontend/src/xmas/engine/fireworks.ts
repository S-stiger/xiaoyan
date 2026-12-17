/**
 * 烟花特效（F11）：2D canvas 粒子系统，叠加在 3D 画面之上。
 * 自写实现，独立于 three，由 TreeScene 主循环驱动。
 */
import { createRandom } from '../domain/treeShape';
import type { TreePalette } from '../domain/types';

interface Spark {
  x: number;
  y: number;
  vx: number;
  vy: number;
  life: number;
  maxLife: number;
  color: string;
  size: number;
}

interface Rocket {
  x: number;
  y: number;
  targetY: number;
  vy: number;
  color: string;
  burst: () => void;
}

function rgbCss(c: [number, number, number], alpha = 1): string {
  return `rgba(${Math.round(c[0] * 255)},${Math.round(c[1] * 255)},${Math.round(c[2] * 255)},${alpha})`;
}

export class Fireworks {
  private ctx: CanvasRenderingContext2D | null = null;
  private sparks: Spark[] = [];
  private rockets: Rocket[] = [];
  private rand = createRandom(7);
  private w = 0;
  private h = 0;
  private palette: TreePalette;

  constructor(palette: TreePalette) {
    this.palette = palette;
  }

  attach(canvas: HTMLCanvasElement): void {
    this.ctx = canvas.getContext('2d');
  }

  resize(w: number, h: number, dpr = 1): void {
    this.w = w;
    this.h = h;
    if (!this.ctx) return;
    const canvas = this.ctx.canvas;
    canvas.width = Math.round(w * dpr);
    canvas.height = Math.round(h * dpr);
    this.ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
  }

  setPalette(palette: TreePalette): void {
    this.palette = palette;
  }

  /** 发射一枚烟花。 */
  launch(): void {
    if (!this.w || !this.h) return;
    const x = this.w * (0.15 + this.rand() * 0.7);
    const targetY = this.h * (0.12 + this.rand() * 0.3);
    const colors = [this.palette.glow, this.palette.accent, this.palette.warm];
    const color = colors[Math.floor(this.rand() * colors.length)];
    const burst = () => this.explode(x, targetY, color);
    this.rockets.push({ x, y: this.h, targetY, vy: -(this.h - targetY) / 0.55, color: rgbCss(color), burst });
  }

  private explode(x: number, y: number, color: [number, number, number]): void {
    const n = 46 + Math.floor(this.rand() * 30);
    for (let i = 0; i < n; i += 1) {
      const a = (i / n) * Math.PI * 2 + this.rand() * 0.15;
      const speed = 55 + this.rand() * 130;
      const life = 0.7 + this.rand() * 0.8;
      this.sparks.push({
        x, y,
        vx: Math.cos(a) * speed,
        vy: Math.sin(a) * speed,
        life,
        maxLife: life,
        color: rgbCss(this.rand() > 0.35 ? color : this.palette.warm),
        size: 1.5 + this.rand() * 2.2,
      });
    }
  }

  update(dt: number): void {
    if (!this.ctx) return;
    const ctx = this.ctx;
    ctx.clearRect(0, 0, this.w, this.h);
    ctx.globalCompositeOperation = 'lighter';

    // 上升的火箭
    for (let i = this.rockets.length - 1; i >= 0; i -= 1) {
      const r = this.rockets[i];
      r.y += r.vy * dt;
      r.vy += 60 * dt; // 重力减速
      ctx.fillStyle = r.color;
      ctx.beginPath();
      ctx.arc(r.x, r.y, 2.4, 0, Math.PI * 2);
      ctx.fill();
      if (r.y <= r.targetY || r.vy >= 0) {
        r.burst();
        this.rockets.splice(i, 1);
      }
    }

    // 爆开的火花
    for (let i = this.sparks.length - 1; i >= 0; i -= 1) {
      const s = this.sparks[i];
      s.life -= dt;
      if (s.life <= 0) {
        this.sparks.splice(i, 1);
        continue;
      }
      s.vy += 42 * dt;
      s.vx *= 0.99;
      s.x += s.vx * dt;
      s.y += s.vy * dt;
      const alpha = Math.max(0, s.life / s.maxLife);
      ctx.fillStyle = s.color.replace(/,[^,]*\)$/, `,${alpha})`);
      ctx.beginPath();
      ctx.arc(s.x, s.y, s.size * alpha, 0, Math.PI * 2);
      ctx.fill();
    }

    ctx.globalCompositeOperation = 'source-over';
  }

  clear(): void {
    this.sparks.length = 0;
    this.rockets.length = 0;
    this.ctx?.clearRect(0, 0, this.w, this.h);
  }
}
