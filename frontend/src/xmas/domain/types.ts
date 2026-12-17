/** 星光圣诞树 · 领域类型（不依赖 UI 与浏览器 API） */

/** 一棵树的全部粒子属性，均为等长 Float32Array。 */
export interface TreeGeometryData {
  /** 聚拢态（树形）坐标，长度 count*3 */
  tree: Float32Array;
  /** 散开态（星尘）坐标，长度 count*3 */
  scatter: Float32Array;
  /** 每点颜色 RGB（0~1），长度 count*3 */
  color: Float32Array;
  /** 每点尺寸，长度 count */
  size: Float32Array;
  /** 每点相位（0~1），长度 count */
  phase: Float32Array;
  /** 每点错峰延迟（0~delayWindow），长度 count */
  delay: Float32Array;
  count: number;
}

export interface TreeShapeOptions {
  count: number;
  height: number;
  radius: number;
  tiers: number;
  scatterInner: number;
  scatterSpan: number;
  delayWindow: number;
  seed: number;
  /** 可选：主题主色（RGB 0~1）注入粒子配色；不传则用默认暖金骨架 */
  palette?: TreePalette;
}

/** 粒子配色（RGB 0~1 三元组）。 */
export interface TreePalette {
  /** 树心暗部（内层体积底色） */
  deep: [number, number, number];
  /** 中层骨架色 */
  mid: [number, number, number];
  /** 亮部辉光色 */
  glow: [number, number, number];
  /** 近白暖光（大颗闪光） */
  warm: [number, number, number];
  /** 主题强调色 */
  accent: [number, number, number];
  /** 松针骨架色（表面次亮，撑出树的体积感） */
  pine: [number, number, number];
  /** 点缀色一（如朱红挂饰） */
  violet: [number, number, number];
  /** 点缀色二（如暖橙花饰） */
  rose: [number, number, number];
}

/** 场景氛围配色（天空渐变 + 雾 + 树心内发光），主题化。 */
export interface XmasAtmosphere {
  /** 天空渐变色标，0=顶 1=底 */
  sky: {
    top: string;
    upper: string;
    mid: string;
    lower: string;
    bottom: string;
    hazeRgb: string;
  };
  /** 指数雾颜色（十六进制数字，如 0x0b0703） */
  fogColor: number;
  /** 雾密度 */
  fogDensity: number;
  /** 树心内发光颜色（十六进制数字） */
  innerGlow: number;
  /** 远景星点色调（十六进制数字数组，随机取） */
  starColors: number[];
}

/** MediaPipe HandLandmarker 输出的 21 个关键点（归一化 x/y）。 */
export interface Landmark {
  x: number;
  y: number;
  z?: number;
}

/** 手势几何特征（掌宽归一后）。 */
export interface GestureFeatures {
  /** 伸展的手指数（0~4） */
  extended: number;
  /** 掌宽（腕点 0 → 中指根 9），已归一 */
  palm: number;
  /** 捏合比（拇指尖 4 ↔ 食指尖 8 距离 / 掌宽） */
  pinch: number;
  /** 食指是否张开 */
  indexOpen: boolean;
}

/** 由手势判定的动作。 */
export type GestureAction = 'GATHER' | 'SCATTER' | 'ROTATE' | 'FOCUS' | null;

/** 画面状态（状态机）。 */
export type XmasMode = 'READY' | 'SCATTER' | 'FOCUS';

/** 主题定义。 */
export interface XmasTheme {
  id: string;
  name: string;
  /** CSS 变量表现色 */
  accent: string;
  glow: string;
  bg: string;
  /** 粒子配色 */
  palette: TreePalette;
  /** 场景氛围（天空/雾/内发光） */
  atmosphere: XmasAtmosphere;
  /** 音频文件名（相对 audio 目录） */
  audio: string;
}
