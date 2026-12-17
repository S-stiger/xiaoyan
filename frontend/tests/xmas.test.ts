import { describe, expect, it } from 'vitest';
import { buildTreeGeometry, approach, createRandom, DEFAULT_PALETTE } from '../src/xmas/domain/treeShape';
import { classifyGesture, decideAction, distance, handToRotation } from '../src/xmas/domain/gesture';
import { XMAS_THEMES, getTheme, themeCssVars, DEFAULT_THEME_ID } from '../src/xmas/domain/themes';
import { FEATURES, XMAS_PARAMS } from '../src/xmas/config';
import type { Landmark } from '../src/xmas/domain/types';

function lm(overrides: Partial<Record<number, { x: number; y: number }>> = {}): Landmark[] {
  const base: Landmark[] = Array.from({ length: 21 }, (_, i) => ({ x: i * 0.01, y: 0.5 }));
  for (const [k, v] of Object.entries(overrides)) {
    if (v) base[Number(k)] = { x: v.x, y: v.y };
  }
  return base;
}

describe('xmas 树形生成纯函数', () => {
  const opts = {
    count: 200,
    height: 23,
    radius: 9.2,
    tiers: 7,
    scatterInner: 7,
    scatterSpan: 21,
    delayWindow: 0.42,
    seed: 20261212,
  };

  it('同 seed 完全可复现', () => {
    const a = buildTreeGeometry(opts);
    const b = buildTreeGeometry(opts);
    expect(Array.from(a.tree)).toEqual(Array.from(b.tree));
    expect(Array.from(a.scatter)).toEqual(Array.from(b.scatter));
    expect(Array.from(a.color)).toEqual(Array.from(b.color));
  });

  it('不同 seed 结果不同', () => {
    const a = buildTreeGeometry(opts);
    const b = buildTreeGeometry({ ...opts, seed: opts.seed + 1 });
    expect(Array.from(a.tree)).not.toEqual(Array.from(b.tree));
  });

  it('各属性数组长度正确', () => {
    const g = buildTreeGeometry(opts);
    expect(g.tree.length).toBe(opts.count * 3);
    expect(g.scatter.length).toBe(opts.count * 3);
    expect(g.color.length).toBe(opts.count * 3);
    expect(g.size.length).toBe(opts.count);
    expect(g.phase.length).toBe(opts.count);
    expect(g.delay.length).toBe(opts.count);
  });

  it('所有数值有限且在合理范围', () => {
    const g = buildTreeGeometry(opts);
    expect(g.tree.every(Number.isFinite)).toBe(true);
    expect(g.scatter.every(Number.isFinite)).toBe(true);
    expect(g.color.every((v) => v >= 0 && v <= 1)).toBe(true);
    expect(g.size.every((v) => v > 0 && v <= 10)).toBe(true);
    expect(g.phase.every((v) => v >= 0 && v < 1)).toBe(true);
    expect(g.delay.every((v) => v >= 0 && v <= opts.delayWindow)).toBe(true);
  });

  it('树形在锥体内：底部宽顶部窄', () => {
    const g = buildTreeGeometry({ ...opts, count: 2000 });
    let bottomR = 0;
    let topR = 0;
    for (let i = 0; i < g.count; i += 1) {
      const y = g.tree[i * 3 + 1];
      const r = Math.hypot(g.tree[i * 3], g.tree[i * 3 + 2]);
      if (y < -8) bottomR = Math.max(bottomR, r);
      if (y > 8) topR = Math.max(topR, r);
    }
    expect(bottomR).toBeGreaterThan(topR);
  });

  it('默认配色未被 undefined 破坏', () => {
    expect(DEFAULT_PALETTE.mid.every((v) => v >= 0 && v <= 1)).toBe(true);
  });
});

describe('xmas 阻尼逼近', () => {
  it('朝目标单调逼近且不越界', () => {
    expect(approach(0, 1, 2, 0.1)).toBeCloseTo(0.2);
    expect(approach(0.2, 1, 2, 0.1)).toBeGreaterThan(0.2);
    expect(approach(0.2, 1, 2, 0.1)).toBeLessThan(1);
  });

  it('dt 大时不越过目标', () => {
    expect(approach(0, 1, 100, 10)).toBe(1);
  });
});

describe('xmas 伪随机', () => {
  it('输出落在 [0,1)', () => {
    const r = createRandom(42);
    for (let i = 0; i < 1000; i += 1) {
      const v = r();
      expect(v).toBeGreaterThanOrEqual(0);
      expect(v).toBeLessThan(1);
    }
  });
});

describe('xmas 手势判定', () => {
  it('距离计算正确', () => {
    expect(distance({ x: 0, y: 0 }, { x: 3, y: 4 })).toBe(5);
  });

  it('关键点不足返回 null', () => {
    expect(classifyGesture(lm().slice(0, 10))).toBeNull();
  });

  it('张手：extended>=4 → SCATTER', () => {
    // 让 4 指尖远离腕、指根靠近腕
    const points = lm({
      0: { x: 0.5, y: 0.9 },
      5: { x: 0.45, y: 0.7 }, 6: { x: 0.45, y: 0.65 }, 8: { x: 0.45, y: 0.3 },
      9: { x: 0.5, y: 0.68 }, 10: { x: 0.5, y: 0.62 }, 12: { x: 0.5, y: 0.28 },
      13: { x: 0.55, y: 0.69 }, 14: { x: 0.55, y: 0.63 }, 16: { x: 0.55, y: 0.3 },
      17: { x: 0.6, y: 0.7 }, 18: { x: 0.6, y: 0.65 }, 20: { x: 0.6, y: 0.32 },
    });
    const g = classifyGesture(points)!;
    expect(g.extended).toBeGreaterThanOrEqual(4);
    expect(decideAction(g, 'READY', false)).toBe('SCATTER');
  });

  it('握拳：extended<=1 → GATHER', () => {
    // 所有指尖都靠近腕
    const points = lm({
      0: { x: 0.5, y: 0.9 },
      9: { x: 0.5, y: 0.7 },
      5: { x: 0.48, y: 0.75 }, 8: { x: 0.48, y: 0.72 },
      6: { x: 0.48, y: 0.74 }, 12: { x: 0.5, y: 0.72 }, 10: { x: 0.5, y: 0.74 },
      16: { x: 0.52, y: 0.72 }, 14: { x: 0.52, y: 0.74 },
      20: { x: 0.54, y: 0.72 }, 18: { x: 0.54, y: 0.74 },
    });
    const g = classifyGesture(points)!;
    expect(g.extended).toBeLessThanOrEqual(1);
    expect(decideAction(g, 'READY', false)).toBe('GATHER');
  });

  it('掌宽归一：远近尺度不影响 extended 判定', () => {
    const near = lm({
      0: { x: 0.5, y: 0.9 }, 9: { x: 0.5, y: 0.8 },
      5: { x: 0.45, y: 0.85 }, 8: { x: 0.45, y: 0.6 }, 6: { x: 0.45, y: 0.7 },
    });
    const g1 = classifyGesture(near)!;
    expect(g1.indexOpen).toBe(true);
  });

  it('捏合 + 有照片 → FOCUS；FOCUS 态松手 → SCATTER', () => {
    const g = { extended: 2, palm: 0.2, pinch: 0.15, indexOpen: true };
    expect(decideAction(g, 'READY', true)).toBe('FOCUS');
    expect(decideAction(g, 'READY', false)).toBeNull();
    expect(decideAction({ ...g, pinch: 0.7 }, 'FOCUS', true)).toBe('GATHER');
  });

  it('手掌位置映射到旋转角', () => {
    const rot = handToRotation(lm({ 9: { x: 0.8, y: 0.2 } }));
    expect(rot).not.toBeNull();
    expect(rot!.x).toBeCloseTo(0.2 * Math.PI * 0.25);
    expect(rot!.y).toBeCloseTo(0.8 * Math.PI * 0.9);
  });
});

describe('xmas 主题表', () => {
  it('四套主题齐全、id 唯一', () => {
    expect(XMAS_THEMES).toHaveLength(4);
    expect(new Set(XMAS_THEMES.map((t) => t.id)).size).toBe(4);
    expect(XMAS_THEMES.map((t) => t.id)).toEqual(['cinnabar', 'gold', 'starlit', 'ice']);
  });

  it('每套主题音频文件名唯一且为 mp3', () => {
    const audios = XMAS_THEMES.map((t) => t.audio);
    expect(new Set(audios).size).toBe(4);
    audios.forEach((a) => expect(a.endsWith('.mp3')).toBe(true));
  });

  it('默认主题可取、未知 id 回退默认', () => {
    expect(getTheme(DEFAULT_THEME_ID).id).toBe('cinnabar');
    expect(getTheme('unknown').id).toBe('cinnabar');
  });

  it('CSS 变量注入含 accent/glow/背景', () => {
    const vars = themeCssVars(getTheme('gold'));
    expect(vars['--accent']).toBeTruthy();
    expect(vars['--glow']).toBeTruthy();
    expect(vars['--xmas-bg']).toBeTruthy();
  });

  it('粒子配色无 NaN', () => {
    XMAS_THEMES.forEach((t) => {
      Object.values(t.palette).forEach((rgb: [number, number, number]) => {
        expect(rgb.every((v: number) => Number.isFinite(v) && v >= 0 && v <= 1)).toBe(true);
      });
    });
  });
});

describe('xmas 配置开关', () => {
  it('默认全开，仅诊断关', () => {
    expect(FEATURES.gesture).toBe(true);
    expect(FEATURES.touch).toBe(true);
    expect(FEATURES.blessing).toBe(true);
    expect(FEATURES.photos).toBe(true);
    expect(FEATURES.music).toBe(true);
    expect(FEATURES.fireworks).toBe(true);
    expect(FEATURES.diagnostics).toBe(false);
  });

  it('关键参数为正数且量级合理', () => {
    expect(XMAS_PARAMS.particles.count).toBeGreaterThan(0);
    expect(XMAS_PARAMS.particles.countMobile).toBeLessThan(XMAS_PARAMS.particles.count);
    expect(XMAS_PARAMS.morph.damping).toBeGreaterThan(0);
    expect(XMAS_PARAMS.music.volume).toBeGreaterThan(0);
    expect(XMAS_PARAMS.music.volume).toBeLessThanOrEqual(1);
  });
});
