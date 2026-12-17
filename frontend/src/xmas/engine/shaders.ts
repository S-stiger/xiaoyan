/**
 * 星光圣诞树 · 自写顶点/片元着色器
 *
 * 形态插值（聚散）、漂浮、闪烁全部在 GPU；CPU 每帧只更新 uTime / uMorph。
 * 算法思路参考 starlit-christmas-tree（Apache-2.0），GLSL 为本项目独立编写。
 */

export const TREE_VERTEX_SHADER = /* glsl */ `
uniform float uTime;
uniform float uMorph;
uniform float uSizeScale;
uniform float uPixelRatio;
uniform float uDelayWindow;
uniform float uFloatMin;
uniform float uFloatMax;
uniform float uFlickerPow;

attribute vec3 aScatter;
attribute vec3 aColor;
attribute float aSize;
attribute float aPhase;
attribute float aDelay;

varying vec3 vColor;
varying float vTwinkle;

void main() {
  // 逐点错峰：每个粒子有自己的延迟，散开时像"炸开"而非齐步走
  float m = smoothstep(aDelay, aDelay + uDelayWindow, uMorph);

  vec3 p = mix(position, aScatter, m);

  // 漂浮：聚拢态只在原地轻颤，散开态漂得更远
  float drift = mix(uFloatMin, uFloatMax, m);
  p.x += sin(uTime * 0.55 + aPhase * 6.283) * drift;
  p.y += cos(uTime * 0.47 + aPhase * 5.113) * drift * 0.82;
  p.z += sin(uTime * 0.41 + aPhase * 4.271) * drift;

  vec4 mv = modelViewMatrix * vec4(p, 1.0);

  // 闪烁：sin 波取幂，制造"大部分暗、偶尔亮"的星光节奏
  float tw = 0.5 + 0.5 * sin(uTime * 2.4 + aPhase * 12.566);
  tw = pow(tw, uFlickerPow);
  vTwinkle = 0.16 + tw * 0.84;

  gl_PointSize = aSize * uSizeScale * uPixelRatio
    * (74.0 / max(-mv.z, 0.001))
    * (0.82 + 0.34 * tw)
    * (1.0 + m * 0.45);
  gl_PointSize = min(gl_PointSize, 40.0);

  gl_Position = projectionMatrix * mv;
  vColor = aColor;
}
`;

export const TREE_FRAGMENT_SHADER = /* glsl */ `
uniform float uAlpha;
varying vec3 vColor;
varying float vTwinkle;

void main() {
  vec2 uv = gl_PointCoord - vec2(0.5);
  float r = length(uv) * 2.0;
  if (r > 1.0) discard;

  // 径向亮核
  float core = pow(1.0 - r, 2.6);

  // 十字星芒：横竖两条细带，越靠中心越亮
  float rayX = max(0.0, 1.0 - abs(uv.y) * 26.0) * max(0.0, 1.0 - abs(uv.x) * 2.3);
  float rayY = max(0.0, 1.0 - abs(uv.x) * 26.0) * max(0.0, 1.0 - abs(uv.y) * 2.3);
  float rays = (rayX + rayY) * 0.42;

  float a = clamp((core + rays * 0.55) * vTwinkle, 0.0, 1.0);
  if (a < 0.004) discard;

  // 亮核推向纯白，边缘保留本色——"星光"而非"圆点"的关键
  vec3 col = mix(vColor, vec3(1.0), pow(core, 4.0) * 0.55);
  gl_FragColor = vec4(col * (0.55 + core * 0.9), a * 0.20 * uAlpha);
}
`;

export interface TreeUniformValues {
  uTime: number;
  uMorph: number;
  uAlpha: number;
  uSizeScale: number;
  uPixelRatio: number;
  uDelayWindow: number;
  uFloatMin: number;
  uFloatMax: number;
  uFlickerPow: number;
}
