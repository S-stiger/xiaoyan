/**
 * 树形/星尘粒子坐标生成（纯函数，可单测）
 *
 * 算法思路参考 starlit-christmas-tree（Apache-2.0）的"底密顶疏 + 分层裙边 +
 * 表面偏置立体积 + 球面散开"，此处为独立实现：注入 seed 的伪随机保证可复现，
 * 所有参数由外部传入，不依赖浏览器/three。
 */
import type { TreeGeometryData, TreePalette, TreeShapeOptions } from './types';

/** 默认暖金骨架配色（RGB 0~1），与主题无关时兜底。 */
export const DEFAULT_PALETTE: TreePalette = {
  deep: [0.24, 0.16, 0.06],
  pine: [0.56, 0.38, 0.09],
  mid: [0.79, 0.56, 0.17],
  glow: [1.0, 0.87, 0.61],
  warm: [1.0, 0.99, 0.95],
  accent: [1.0, 0.76, 0.28],
  violet: [0.85, 0.21, 0.17],
  rose: [1.0, 0.60, 0.43],
};

/** xorshift32：轻量可复现伪随机，返回 [0,1)。 */
export function createRandom(seed: number): () => number {
  let state = seed >>> 0 || 0x9e3779b9;
  return () => {
    state ^= state << 13;
    state ^= state >>> 17;
    state ^= state << 5;
    state >>>= 0;
    return state / 0x100000000;
  };
}

/**
 * 按阈值从配色中挑一色（表面点亮色概率更高）。
 * 概率分布参考源项目：表面以 mid/pine 为骨架、warm/glow/accent 闪光、violet/rose 点缀；
 * 内层以 deep → pine → mid 撑出体积，避免"空心壳"。
 */
function pickColor(rand: () => number, nearSurface: boolean, pal: TreePalette): [number, number, number] {
  const r = rand();
  if (nearSurface) {
    if (r < 0.28) return pal.mid;
    if (r < 0.50) return pal.pine;
    if (r < 0.66) return pal.warm;
    if (r < 0.84) return pal.glow;
    if (r < 0.915) return pal.violet;
    if (r < 0.972) return pal.rose;
    return pal.accent;
  }
  if (r < 0.45) return pal.deep;
  if (r < 0.85) return pal.pine;
  return pal.mid;
}

/**
 * 生成一棵树的全部粒子属性。
 * 纯函数：相同 options 必得相同结果（seed 决定），无副作用。
 */
export function buildTreeGeometry(options: TreeShapeOptions): TreeGeometryData {
  const {
    count, height, radius, tiers, scatterInner, scatterSpan, delayWindow, seed,
  } = options;
  const pal = options.palette ?? DEFAULT_PALETTE;
  const rand = createRandom(seed);

  const tree = new Float32Array(count * 3);
  const scatter = new Float32Array(count * 3);
  const color = new Float32Array(count * 3);
  const size = new Float32Array(count);
  const phase = new Float32Array(count);
  const delay = new Float32Array(count);
  const y0 = -height / 2;

  for (let i = 0; i < count; i += 1) {
    // t: 0 底 → 1 顶；指数 >1 让底部更密
    const t = Math.pow(rand(), 1.22);
    const y = y0 + t * height;

    let rMax = radius * Math.pow(1 - t, 0.94);
    if (rMax < 1.15) rMax = 1.15;

    // 分层裙边：每层半径向下收、层间重置，形成冷杉分枝轮廓
    const tp = (t * tiers) % 1;
    const tierScale = (1 - 0.34 * tp) * (1 + 0.035 * (rand() - 0.5));
    rMax *= tierScale;

    // 表面偏置：多数点贴近轮廓立形，同时保留内部体积
    const shellF = 0.34 + 0.66 * Math.pow(rand(), 0.52);
    const nearSurface = shellF > 0.7;

    // 针叶毛边：径向甩出并略微下垂
    const frond = Math.pow(rand(), 2.6) * (nearSurface ? 1.9 : 0.7);
    const r = rMax * shellF + frond;
    const angle = rand() * Math.PI * 2;

    tree[i * 3] = Math.cos(angle) * r;
    tree[i * 3 + 1] = y - frond * 0.62 + (rand() - 0.5) * 0.22;
    tree[i * 3 + 2] = Math.sin(angle) * r;

    // 散开目标：中心密、边缘疏的松散星云（球面均匀采样）
    const rr = scatterInner + Math.pow(rand(), 1.55) * scatterSpan;
    const theta = rand() * Math.PI * 2;
    const phi = Math.acos(2 * rand() - 1);
    scatter[i * 3] = rr * Math.sin(phi) * Math.cos(theta);
    scatter[i * 3 + 1] = rr * Math.cos(phi) * 0.74 + 2;
    scatter[i * 3 + 2] = rr * Math.sin(phi) * Math.sin(theta);

    // 尺寸：表面点略大，极少数为闪光大颗；点缀色加体积，从骨架里"跳"出来
    let s = nearSurface ? 2.0 + rand() * 2.0 : 1.0 + rand() * 0.9;
    const big = rand() < 0.009;
    if (big) s = 3.6 + rand() * 2.8;

    const c = pickColor(rand, nearSurface, pal);
    if (c === pal.violet) s = 2.6 + rand() * 1.8;
    else if (c === pal.rose) s = 2.0 + rand() * 1.2;
    size[i] = s;

    // 大颗闪光用近白暖色，制造"星"而非"点"
    const final = big ? pal.warm : c;
    color[i * 3] = final[0];
    color[i * 3 + 1] = final[1];
    color[i * 3 + 2] = final[2];

    phase[i] = rand();
    delay[i] = rand() * delayWindow;
  }

  return { tree, scatter, color, size, phase, delay, count };
}

/** 阻尼逼近：供渲染循环调用，target 为 0~1，dt 为秒。 */
export function approach(current: number, target: number, rate: number, dt: number): number {
  const k = Math.min(1, rate * dt);
  return current + (target - current) * k;
}
