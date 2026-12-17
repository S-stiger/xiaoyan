/**
 * 程序化纹理：径向辉光贴图 + 主题化天空渐变贴图 + 十字星芒贴图
 *
 * 全部用 canvas 2D 现场生成、不依赖任何图片文件（离线可用、无素材体积）。
 * 算法思路参考 starlit-christmas-tree 的 makeRadialTexture / makeSkyTexture，
 * 此处为本项目独立实现，并参数化为主题色以支持四套主题切换。
 */
import * as THREE from 'three';

/** 天空渐变色标（0=顶 → 1=底），由主题注入。 */
export interface SkyStops {
  top: string;
  upper: string;
  mid: string;
  lower: string;
  bottom: string;
  /** 地平线暖雾 rgb 三元组，如 '140, 84, 28' */
  hazeRgb: string;
}

/** 径向辉光纹理：中心白 → 暖 → 透明。用于光斑、灯珠、树心内发光、星点。 */
export function makeGlowTexture(size = 128): THREE.CanvasTexture {
  const c = document.createElement('canvas');
  c.width = c.height = size;
  const ctx = c.getContext('2d')!;
  const g = ctx.createRadialGradient(size / 2, size / 2, 0, size / 2, size / 2, size / 2);
  g.addColorStop(0.0, 'rgba(255,255,255,1)');
  g.addColorStop(0.18, 'rgba(255,250,236,0.78)');
  g.addColorStop(0.45, 'rgba(255,228,182,0.24)');
  g.addColorStop(1.0, 'rgba(255,210,150,0)');
  ctx.fillStyle = g;
  ctx.fillRect(0, 0, size, size);
  const tex = new THREE.CanvasTexture(c);
  tex.colorSpace = THREE.SRGBColorSpace;
  return tex;
}

/**
 * 天空渐变纹理：夜空自上而下渐变 + 地平线一层极淡暖雾托住树。
 * 主题化：色标由 SkyStops 注入，切主题时重建并替换 scene.background。
 */
export function makeSkyTexture(stops: SkyStops): THREE.CanvasTexture {
  const W = 512;
  const H = 1024;
  const c = document.createElement('canvas');
  c.width = W;
  c.height = H;
  const ctx = c.getContext('2d')!;

  const g = ctx.createLinearGradient(0, 0, 0, H);
  g.addColorStop(0.0, stops.top);
  g.addColorStop(0.38, stops.upper);
  g.addColorStop(0.62, stops.mid);
  g.addColorStop(0.84, stops.lower);
  g.addColorStop(1.0, stops.bottom);
  ctx.fillStyle = g;
  ctx.fillRect(0, 0, W, H);

  // 地平线暖雾：贴着树根位置的一团极淡辉光，让树"坐"在光里
  const rg = ctx.createRadialGradient(W / 2, H * 0.79, 0, W / 2, H * 0.79, H * 0.55);
  rg.addColorStop(0, `rgba(${stops.hazeRgb}, 0.26)`);
  rg.addColorStop(0.5, `rgba(${stops.hazeRgb}, 0.1)`);
  rg.addColorStop(1, 'rgba(0,0,0,0)');
  ctx.fillStyle = rg;
  ctx.fillRect(0, 0, W, H);

  const tex = new THREE.CanvasTexture(c);
  tex.colorSpace = THREE.SRGBColorSpace;
  return tex;
}

/**
 * 十字星芒纹理：中心亮核 + 水平/垂直两道柔光。用于顶星光晕、大颗闪光。
 */
export function makeStarTexture(size = 128): THREE.CanvasTexture {
  const c = document.createElement('canvas');
  c.width = c.height = size;
  const ctx = c.getContext('2d')!;
  const half = size / 2;

  // 中心径向核
  const core = ctx.createRadialGradient(half, half, 0, half, half, half * 0.5);
  core.addColorStop(0, 'rgba(255,255,255,1)');
  core.addColorStop(0.3, 'rgba(255,244,214,0.7)');
  core.addColorStop(1, 'rgba(255,220,160,0)');
  ctx.fillStyle = core;
  ctx.fillRect(0, 0, size, size);

  // 横竖两道渐变光芒
  const beamV = ctx.createLinearGradient(0, 0, 0, size);
  beamV.addColorStop(0, 'rgba(255,235,190,0)');
  beamV.addColorStop(0.5, 'rgba(255,245,215,0.85)');
  beamV.addColorStop(1, 'rgba(255,235,190,0)');
  ctx.fillStyle = beamV;
  ctx.fillRect(half - 1.6, 0, 3.2, size);

  const beamH = ctx.createLinearGradient(0, 0, size, 0);
  beamH.addColorStop(0, 'rgba(255,235,190,0)');
  beamH.addColorStop(0.5, 'rgba(255,245,215,0.85)');
  beamH.addColorStop(1, 'rgba(255,235,190,0)');
  ctx.fillStyle = beamH;
  ctx.fillRect(0, half - 1.6, size, 3.2);

  const tex = new THREE.CanvasTexture(c);
  tex.colorSpace = THREE.SRGBColorSpace;
  return tex;
}
