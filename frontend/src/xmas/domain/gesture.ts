/**
 * 手势几何判定（纯函数，可单测）
 *
 * 算法思路参考 starlit-christmas-tree（Apache-2.0）的"掌宽归一"，独立实现。
 * 输入 MediaPipe 的 21 个归一化关键点，输出与物理距离无关的几何特征。
 */
import type { GestureAction, GestureFeatures, Landmark, XmasMode } from './types';

const EPS = 1e-6;

/** 两点欧氏距离（只用 x/y，归一化坐标）。 */
export function distance(a: Landmark, b: Landmark): number {
  return Math.hypot(a.x - b.x, a.y - b.y);
}

/**
 * 由 21 关键点提取手势特征。
 * - palm = 腕点(0)→中指根(9) 距离，作尺度基准
 * - extended = 伸展手指数（指尖到腕 > 指根到腕 * 1.22）
 * - pinch = 拇指尖(4)↔食指尖(8) / palm
 */
export function classifyGesture(lm: readonly Landmark[]): GestureFeatures | null {
  if (!lm || lm.length < 21) return null;
  const wrist = lm[0];
  const palm = Math.max(distance(wrist, lm[9]), EPS);
  let extended = 0;
  const tipPipPairs: Array<[number, number]> = [
    [8, 6], [12, 10], [16, 14], [20, 18],
  ];
  for (const [tip, pip] of tipPipPairs) {
    if (distance(lm[tip], wrist) > distance(lm[pip], wrist) * 1.22) extended += 1;
  }
  const indexOpen = distance(lm[8], wrist) > distance(lm[5], wrist) * 1.10;
  const pinch = distance(lm[4], lm[8]) / palm;
  return { extended, palm, pinch, indexOpen };
}

/**
 * 由手势特征决定动作。
 * @param g 手势特征
 * @param mode 当前画面状态
 * @param hasPhoto 是否有照片可聚焦
 */
export function decideAction(
  g: GestureFeatures,
  mode: XmasMode,
  hasPhoto: boolean,
): GestureAction {
  if (mode === 'FOCUS') return g.pinch > 0.55 ? 'GATHER' : null;
  if (g.pinch < 0.30 && g.indexOpen) return hasPhoto ? 'FOCUS' : null;
  if (g.extended >= 4) return 'SCATTER';
  if (g.extended <= 1) return 'GATHER';
  return null;
}

/** 手掌位置 → 旋转目标（归一化坐标映射到弧度）。 */
export function handToRotation(lm: readonly Landmark[]): { x: number; y: number } | null {
  if (!lm || lm.length < 21) return null;
  return {
    x: lm[9].y * Math.PI * 0.25,
    y: lm[9].x * Math.PI * 0.9,
  };
}
