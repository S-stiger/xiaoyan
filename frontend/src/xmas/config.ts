/**
 * 星光圣诞树 · 特性开关与参数默认值
 *
 * 玩法思路参考自 starlit-christmas-tree（Apache-2.0），实现为本项目自写。
 * 裁剪功能只改 FEATURES 开关，不动架构、不动 domain/ 纯函数。
 */

/** F0~F12 特性开关：默认全开，仅 diagnostics（F12）默认关。 */
export interface XmasFeatures {
  /** F3 手势控制：关闭则不加载 MediaPipe（可省约 17MB 资源），需保证 touch 开 */
  gesture: boolean;
  /** F4 触屏降级：无摄像头/拒绝授权时的兜底交互 */
  touch: boolean;
  /** F5 星芒闪烁：关闭则粒子为朴素光点 */
  flicker: boolean;
  /** F6 多主题：关闭则只保留朱砂一套 */
  themes: boolean;
  /** F7 装饰开关（逐项） */
  decor: {
    snow: boolean;
    nebula: boolean;
    groundGlow: boolean;
    ribbon: boolean;
    baubles: boolean;
    topStar: boolean;
  };
  /** F8 祝福语 */
  blessing: boolean;
  /** F9 照片 */
  photos: boolean;
  /** F10 内置音乐 */
  music: boolean;
  /** F11 烟花 */
  fireworks: boolean;
  /** F12 诊断面板（调试用，默认关） */
  diagnostics: boolean;
}

export const FEATURES: XmasFeatures = {
  gesture: true,
  touch: true,
  flicker: true,
  themes: true,
  decor: {
    snow: true,
    nebula: true,
    groundGlow: true,
    ribbon: true,
    baubles: true,
    topStar: true,
  },
  blessing: true,
  photos: true,
  music: true,
  fireworks: true,
  diagnostics: false,
};

/** 粒子/形态/相机/渲染参数，均为可调常量，不写死在算法里。 */
export const XMAS_PARAMS = {
  particles: {
    /** 桌面粒子数；移动端会自动减半 */
    count: 42000,
    countMobile: 20000,
    height: 23,
    radius: 9.2,
    tiers: 7,
    /** 星尘散开半径 [内, 随机跨度] */
    scatterInner: 7,
    scatterSpan: 21,
  },
  morph: {
    /** 逐点错峰窗口（着色器 smoothstep 用） */
    delayWindow: 0.42,
    /** 阻尼逼近系数：cur += (target-cur)*min(1, rate*dt) */
    damping: 1.9,
    /** 漂浮幅度：聚拢态 ~0.05，散开态 ~1.0 */
    floatMin: 0.05,
    floatMax: 1.0,
  },
  point: {
    sizeScale: 1,
    maxPointSize: 40,
    /** 闪烁指数 */
    flickerPow: 1.9,
  },
  camera: {
    z: 52,
    /** 视场角：与源项目一致，树的透视感自然 */
    fov: 42,
    /** fit 时树高的额外余量、树宽的额外余量（保证顶星/裙边完整入镜） */
    fitHeightPad: 10,
    fitWidthPad: 7,
  },
  render: {
    pixelRatioMaxDesktop: 2,
    pixelRatioMaxMobile: 1.6,
    /** ACES色调映射曝光（辉光管线下决定整体明暗） */
    exposure: 1.06,
    /** UnrealBloomPass 辉光：强度/半径/阈值 */
    bloomStrength: 0.72,
    bloomRadius: 0.62,
    bloomThreshold: 0.5,
  },
  snow: {
    count: 480,
    speed: 0.9,
  },
  music: {
    volume: 0.35,
    /** 切主题交叉淡入淡出时长（秒） */
    crossfade: 1.2,
  },
  /** 烟花触发间隔（毫秒） */
  fireworksIntervalMs: 9000,
} as const;

/** domain 伪随机数种子；固定值让刷新视觉稳定、单测可复现。 */
export const DEFAULT_SEED = 20261212;
