/**
 * 主题配置表（纯数据，可单测）
 *
 * 色板由小严视觉规范推导，不照抄源项目色值。切主题换 CSS 变量、粒子配色、天空/雾/内发光，
 * 不重建几何。音频文件为全网下载的欢快歌曲（见 design §9.6）。
 */
import type { TreePalette, XmasTheme } from './types';

function hexToRgb01(hex: string): [number, number, number] {
  const h = hex.replace('#', '');
  return [
    parseInt(h.slice(0, 2), 16) / 255,
    parseInt(h.slice(2, 4), 16) / 255,
    parseInt(h.slice(4, 6), 16) / 255,
  ];
}

/**
 * 粒子配色：由主题主色/辉光色推导出 8 档。
 * 骨架用 deep/pine/mid 撑体积，表面用 glow/warm/accent 闪光，violet/rose 做点缀。
 */
function paletteFrom(opts: {
  deep: string;
  pine: string;
  mid: string;
  glow: string;
  warm?: string;
  accent: string;
  violet: string;
  rose: string;
}): TreePalette {
  return {
    deep: hexToRgb01(opts.deep),
    pine: hexToRgb01(opts.pine),
    mid: hexToRgb01(opts.mid),
    glow: hexToRgb01(opts.glow),
    warm: hexToRgb01(opts.warm ?? '#fffdf2'),
    accent: hexToRgb01(opts.accent),
    violet: hexToRgb01(opts.violet),
    rose: hexToRgb01(opts.rose),
  };
}

export const XMAS_THEMES: readonly XmasTheme[] = [
  {
    id: 'cinnabar',
    name: '朱砂',
    accent: '#A83232',
    glow: 'rgba(196, 92, 72, 0.42)',
    bg: '#1a0d0a',
    palette: paletteFrom({
      deep: '#3a1410',
      pine: '#7a2420',
      mid: '#a83232',
      glow: '#e8896a',
      warm: '#fff3e6',
      accent: '#e8a05c',
      violet: '#c0392b',
      rose: '#f0835a',
    }),
    atmosphere: {
      sky: {
        top: '#140604', upper: '#210b07', mid: '#2c110a', lower: '#1a0a06', bottom: '#0a0403',
        hazeRgb: '150, 62, 34',
      },
      fogColor: 0x160705,
      fogDensity: 0.0052,
      innerGlow: 0xff7a3c,
      starColors: [0xfff2dc, 0xffd0a8, 0xffb38c, 0xffe0c0],
    },
    audio: 'cinnabar.mp3',
  },
  {
    id: 'gold',
    name: '鎏金',
    accent: '#D4A44C',
    glow: 'rgba(240, 192, 99, 0.42)',
    bg: '#0d0703',
    palette: paletteFrom({
      deep: '#3d2a10',
      pine: '#8f6218',
      mid: '#c98f2c',
      glow: '#ffdf9c',
      warm: '#fffdf2',
      accent: '#ffc247',
      violet: '#d8352c',
      rose: '#ff9a6e',
    }),
    atmosphere: {
      sky: {
        top: '#0b0603', upper: '#150c05', mid: '#1d1107', lower: '#120a04', bottom: '#070402',
        hazeRgb: '140, 84, 28',
      },
      fogColor: 0x0d0805,
      fogDensity: 0.0045,
      innerGlow: 0xff9f45,
      starColors: [0xfffaf0, 0xffd9a0, 0xffc4a8, 0xffe8b8],
    },
    audio: 'gold.mp3',
  },
  {
    id: 'starlit',
    name: '星夜',
    accent: '#7FD8B0',
    glow: 'rgba(127, 216, 176, 0.36)',
    bg: '#04060f',
    palette: paletteFrom({
      deep: '#0b2430',
      pine: '#1c5f63',
      mid: '#3f9d8c',
      glow: '#bff3e0',
      warm: '#f2fffb',
      accent: '#7fd8b0',
      violet: '#5aa9e6',
      rose: '#c6a8f0',
    }),
    atmosphere: {
      sky: {
        top: '#03050f', upper: '#071028', mid: '#0c1c3a', lower: '#081428', bottom: '#03060f',
        hazeRgb: '44, 96, 150',
      },
      fogColor: 0x061020,
      fogDensity: 0.0042,
      innerGlow: 0x59c8e0,
      starColors: [0xffffff, 0xcfe8ff, 0xa8d8ff, 0xe0f0ff],
    },
    audio: 'starlit.mp3',
  },
  {
    id: 'ice',
    name: '冰雪',
    accent: '#A8E4FF',
    glow: 'rgba(168, 228, 255, 0.42)',
    bg: '#03101f',
    palette: paletteFrom({
      deep: '#04121f',
      pine: '#0d3348',
      mid: '#2f7fd0',
      glow: '#bfeaff',
      warm: '#ffffff',
      accent: '#a8e4ff',
      violet: '#9fb8f0',
      rose: '#d8ccff',
    }),
    atmosphere: {
      sky: {
        top: '#01070f', upper: '#03101f', mid: '#0a2439', lower: '#061a2c', bottom: '#01070f',
        hazeRgb: '120, 190, 235',
      },
      fogColor: 0x05192a,
      fogDensity: 0.0052,
      innerGlow: 0xa8e4ff,
      starColors: [0xffffff, 0xd8f5ff, 0xa8e4ff, 0x9fd8f5],
    },
    audio: 'ice.mp3',
  },
] as const;

export const DEFAULT_THEME_ID = 'cinnabar';

export function getTheme(id: string): XmasTheme {
  return XMAS_THEMES.find((t) => t.id === id) ?? XMAS_THEMES[0];
}

/** 主题 CSS 变量注入（容器 setProperty 用）。 */
export function themeCssVars(theme: XmasTheme): Record<string, string> {
  return {
    '--accent': theme.accent,
    '--glow': theme.glow,
    '--xmas-bg': theme.bg,
  };
}
