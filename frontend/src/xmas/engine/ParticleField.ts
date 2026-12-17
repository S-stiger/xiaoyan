/**
 * 粒子系统：几何 + 自写 ShaderMaterial + morph 驱动
 * 依赖 three（项目现成依赖）与 domain 纯函数产物。
 */
import * as THREE from 'three';
import { XMAS_PARAMS } from '../config';
import { approach, buildTreeGeometry } from '../domain/treeShape';
import type { TreeGeometryData, TreePalette } from '../domain/types';
import { TREE_FRAGMENT_SHADER, TREE_VERTEX_SHADER } from './shaders';

export class ParticleField {
  readonly points: THREE.Points;
  private geometry: THREE.BufferGeometry;
  private material: THREE.ShaderMaterial;
  private data: TreeGeometryData;
  private currentMorph = 0;

  constructor(count: number, palette: TreePalette, seed: number, flicker: boolean) {
    const p = XMAS_PARAMS;
    this.data = buildTreeGeometry({
      count,
      height: p.particles.height,
      radius: p.particles.radius,
      tiers: p.particles.tiers,
      scatterInner: p.particles.scatterInner,
      scatterSpan: p.particles.scatterSpan,
      delayWindow: p.morph.delayWindow,
      seed,
      palette,
    });

    this.geometry = new THREE.BufferGeometry();
    this.geometry.setAttribute('position', new THREE.BufferAttribute(this.data.tree, 3));
    this.geometry.setAttribute('aScatter', new THREE.BufferAttribute(this.data.scatter, 3));
    this.geometry.setAttribute('aColor', new THREE.BufferAttribute(this.data.color, 3));
    this.geometry.setAttribute('aSize', new THREE.BufferAttribute(this.data.size, 1));
    this.geometry.setAttribute('aPhase', new THREE.BufferAttribute(this.data.phase, 1));
    this.geometry.setAttribute('aDelay', new THREE.BufferAttribute(this.data.delay, 1));

    this.material = new THREE.ShaderMaterial({
      uniforms: {
        uTime: { value: 0 },
        uMorph: { value: 0 },
        uAlpha: { value: 1 },
        uSizeScale: { value: p.point.sizeScale },
        uPixelRatio: { value: 1 },
        uDelayWindow: { value: p.morph.delayWindow },
        uFloatMin: { value: p.morph.floatMin },
        uFloatMax: { value: p.morph.floatMax },
        uFlickerPow: { value: flicker ? p.point.flickerPow : 0.001 },
      },
      vertexShader: TREE_VERTEX_SHADER,
      fragmentShader: TREE_FRAGMENT_SHADER,
      transparent: true,
      depthWrite: false,
      blending: THREE.AdditiveBlending,
    });

    this.points = new THREE.Points(this.geometry, this.material);
    this.points.frustumCulled = false;
  }

  /** 设置像素比（随 renderer 变化）。 */
  setPixelRatio(ratio: number): void {
    this.material.uniforms.uPixelRatio.value = ratio;
  }

  /** 主题切换：只更新粒子色板 attribute，不重建几何。 */
  setPalette(palette: TreePalette): void {
    const g = buildTreeGeometry({
      count: this.data.count,
      height: XMAS_PARAMS.particles.height,
      radius: XMAS_PARAMS.particles.radius,
      tiers: XMAS_PARAMS.particles.tiers,
      scatterInner: XMAS_PARAMS.particles.scatterInner,
      scatterSpan: XMAS_PARAMS.particles.scatterSpan,
      delayWindow: XMAS_PARAMS.morph.delayWindow,
      seed: 1,
      palette,
    });
    // 只取颜色数组；坐标/相位由 seed 决定，切换时保持不变
    const colorAttr = this.geometry.getAttribute('aColor') as THREE.BufferAttribute;
    (colorAttr.array as Float32Array).set(g.color);
    colorAttr.needsUpdate = true;
  }

  /** 更新每帧：目标 morph（0 树 / 1 星尘）+ 时间。 */
  update(targetMorph: number, time: number, dt: number): void {
    this.currentMorph = approach(
      this.currentMorph,
      targetMorph,
      XMAS_PARAMS.morph.damping,
      dt,
    );
    this.material.uniforms.uTime.value = time;
    this.material.uniforms.uMorph.value = this.currentMorph;
    // 散开时装饰略淡出，避免喧宾夺主
    this.material.uniforms.uAlpha.value = 1 - 0.06 * this.currentMorph;
  }

  get morph(): number {
    return this.currentMorph;
  }

  /** 释放 GPU 资源。 */
  dispose(): void {
    this.geometry.dispose();
    this.material.dispose();
  }
}
