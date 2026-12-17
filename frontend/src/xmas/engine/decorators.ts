/**
 * 场景装饰：飘雪 / 星云 / 地面辉光 / 螺旋灯带 / 金属挂饰 / 顶星
 *
 * 视觉对齐 starlit-christmas-tree 的 dream-gold（暖金）版本：
 * - 螺旋灯带用实体细管（TubeGeometry），不是 1px 细线（WebGL 线宽恒为 1，几乎看不见）
 * - 挂饰用金属反光材质（MeshStandardMaterial + envMap），不是平涂发光球
 * - 顶星用实心五角星（ExtrudeGeometry）+ 双层光晕 + 点光源 + 呼吸动画
 * - 地面光池用两层程序化径向纹理贴片
 * 颜色一律由主题 palette 注入，切主题重建，四套主题都保住。
 */
import * as THREE from 'three';
import { XMAS_PARAMS } from '../config';
import { createRandom } from '../domain/treeShape';
import type { TreePalette } from '../domain/types';
import { makeGlowTexture } from './textures';

/** 通用：收集对象树里所有 geometry/material 以便 dispose。 */
export function disposeObject(root: THREE.Object3D): void {
  const geometries = new Set<THREE.BufferGeometry>();
  const materials = new Set<THREE.Material>();
  root.traverse((obj) => {
    if (obj instanceof THREE.Mesh || obj instanceof THREE.Points || obj instanceof THREE.Line) {
      if (obj.geometry) geometries.add(obj.geometry);
      const mats = Array.isArray(obj.material) ? obj.material : [obj.material];
      mats.forEach((m) => materials.add(m));
    }
  });
  geometries.forEach((g) => g.dispose());
  materials.forEach((m) => m.dispose());
}

function cssRgb(rgb: [number, number, number], alpha: number): string {
  return `rgba(${Math.round(rgb[0] * 255)}, ${Math.round(rgb[1] * 255)}, ${Math.round(rgb[2] * 255)}, ${alpha})`;
}

/**
 * 远景星场：两层大小不同的星点，铺在大球壳上不随相机缩放（sizeAttenuation:false）。
 * 参数对齐源项目：1500 细星 + 180 亮星，半径 210/200。
 */
export function createStarfield(starColors: number[], seed = 7): {
  group: THREE.Group;
  glowTex: THREE.CanvasTexture;
} {
  const glowTex = makeGlowTexture(64);
  const group = new THREE.Group();
  const layers = [
    { n: 1500, size: 1.5, opacity: 0.85, radius: 210 },
    { n: 180, size: 3.2, opacity: 0.95, radius: 200 },
  ];
  layers.forEach((L, li) => {
    const rand = createRandom(seed + li * 31);
    const pos = new Float32Array(L.n * 3);
    const col = new Float32Array(L.n * 3);
    const palette = starColors.map((c) => new THREE.Color(c));
    for (let i = 0; i < L.n; i += 1) {
      const th = rand() * Math.PI * 2;
      const ph = Math.acos(2 * rand() - 1);
      const r = L.radius * (0.85 + rand() * 0.15);
      pos[i * 3] = r * Math.sin(ph) * Math.cos(th);
      pos[i * 3 + 1] = r * Math.cos(ph);
      pos[i * 3 + 2] = r * Math.sin(ph) * Math.sin(th);
      if (pos[i * 3 + 1] < -40) pos[i * 3 + 1] *= 0.2;
      const c = palette[Math.floor(rand() * palette.length)];
      col[i * 3] = c.r; col[i * 3 + 1] = c.g; col[i * 3 + 2] = c.b;
    }
    const geo = new THREE.BufferGeometry();
    geo.setAttribute('position', new THREE.BufferAttribute(pos, 3));
    geo.setAttribute('color', new THREE.BufferAttribute(col, 3));
    const mat = new THREE.PointsMaterial({
      size: L.size,
      map: glowTex,
      vertexColors: true,
      transparent: true,
      opacity: L.opacity,
      blending: THREE.AdditiveBlending,
      depthWrite: false,
      sizeAttenuation: false,
      fog: false,
    });
    const points = new THREE.Points(geo, mat);
    points.frustumCulled = false;
    group.add(points);
  });
  return { group, glowTex };
}

/** 树心内发光：两片叠加的暖光 sprite，让树"从里面亮起来"。 */
export function createInnerGlows(glowTex: THREE.Texture, color: number): THREE.Sprite[] {
  const make = (opacity: number, scale: [number, number], pos: [number, number, number]): THREE.Sprite => {
    const sp = new THREE.Sprite(new THREE.SpriteMaterial({
      map: glowTex,
      color,
      transparent: true,
      opacity,
      blending: THREE.AdditiveBlending,
      depthWrite: false,
      depthTest: false,
      fog: false,
    }));
    sp.position.set(...pos);
    sp.scale.set(scale[0], scale[1], 1);
    sp.userData.baseOpacity = opacity;
    return sp;
  };
  return [
    make(0.10, [19, 24], [0, -2.0, -2.5]),
    make(0.07, [30, 30], [0, -2.0, -3.0]),
  ];
}

/** 飘雪：点精灵缓缓下落，贴图与色值对齐源项目。 */
export function createSnow(glowTex: THREE.Texture, count = XMAS_PARAMS.snow.count, seed = 1): {
  points: THREE.Points;
  velocities: Float32Array;
} {
  const rand = createRandom(seed);
  const pos = new Float32Array(count * 3);
  const vel = new Float32Array(count);
  for (let i = 0; i < count; i += 1) {
    pos[i * 3] = (rand() - 0.5) * 90;
    pos[i * 3 + 1] = (rand() - 0.5) * 90 + 8;
    pos[i * 3 + 2] = (rand() - 0.5) * 90;
    vel[i] = 0.4 + rand() * 0.5;
  }
  const geo = new THREE.BufferGeometry();
  geo.setAttribute('position', new THREE.BufferAttribute(pos, 3));
  const mat = new THREE.PointsMaterial({
    color: 0xffeec2,
    size: 0.38,
    map: glowTex,
    transparent: true,
    opacity: 0.32,
    depthWrite: false,
    blending: THREE.AdditiveBlending,
    fog: false,
  });
  const points = new THREE.Points(geo, mat);
  points.frustumCulled = false;
  return { points, velocities: vel };
}

/** 更新飘雪位置。 */
export function updateSnow(points: THREE.Points, vel: Float32Array, dt: number, time: number): void {
  const pos = (points.geometry.getAttribute('position') as THREE.BufferAttribute).array as Float32Array;
  const speed = XMAS_PARAMS.snow.speed;
  for (let i = 0; i < vel.length; i += 1) {
    pos[i * 3 + 1] -= vel[i] * dt * 4.2 * speed;
    pos[i * 3] += Math.sin(time * 0.5 + i) * 0.014;
    if (pos[i * 3 + 1] < -22) pos[i * 3 + 1] = 42;
  }
  (points.geometry.getAttribute('position') as THREE.BufferAttribute).needsUpdate = true;
}

/** 星云背景：三团大范围半透明辉光光斑，铺在树后方制造纵深。位置对齐源项目。 */
export function createNebula(palette: TreePalette, glowTex: THREE.Texture, seed = 5): THREE.Group {
  const rand = createRandom(seed);
  const group = new THREE.Group();
  const blobs = [
    { x: -95, y: 46, z: -170, s: 210, c: palette.mid, o: 0.11 },
    { x: 105, y: 22, z: -190, s: 230, c: palette.violet, o: 0.09 },
    { x: 10, y: -60, z: -160, s: 250, c: palette.glow, o: 0.07 },
  ];
  blobs.forEach((b) => {
    const mat = new THREE.SpriteMaterial({
      map: glowTex,
      color: new THREE.Color(b.c[0], b.c[1], b.c[2]),
      transparent: true,
      opacity: b.o,
      blending: THREE.AdditiveBlending,
      depthWrite: false,
      fog: false,
    });
    mat.userData.baseOpacity = b.o;
    const sp = new THREE.Sprite(mat);
    // 用 seeded 抖动代替纯随机，保证可复现
    sp.position.set(b.x + (rand() - 0.5) * 12, b.y + (rand() - 0.5) * 12, b.z);
    sp.scale.set(b.s, b.s, 1);
    group.add(sp);
  });
  return group;
}

/** 地面光池：程序化径向纹理贴片（源项目色标），由主题色着色。 */
function makeGroundTexture(glow: [number, number, number], accent: [number, number, number]): THREE.CanvasTexture {
  const size = 256;
  const c = document.createElement('canvas');
  c.width = c.height = size;
  const ctx = c.getContext('2d')!;
  const g = ctx.createRadialGradient(size / 2, size / 2, 0, size / 2, size / 2, size / 2);
  g.addColorStop(0.00, cssRgb(glow, 0.92));
  g.addColorStop(0.26, cssRgb(accent, 0.38));
  g.addColorStop(0.55, cssRgb(accent, 0.12));
  g.addColorStop(1.00, 'rgba(0, 0, 0, 0)');
  ctx.fillStyle = g;
  ctx.fillRect(0, 0, size, size);
  const tex = new THREE.CanvasTexture(c);
  tex.colorSpace = THREE.SRGBColorSpace;
  return tex;
}

/** 双层地面光池：外层大范围托住树，内层更紧更亮的核心。 */
export function createGroundGlow(palette: TreePalette): { group: THREE.Group; texture: THREE.Texture } {
  const tex = makeGroundTexture(palette.glow, palette.accent);
  const group = new THREE.Group();
  const h = XMAS_PARAMS.particles.height;
  const layers = [
    { size: 46, opacity: 0.26, y: -h / 2 - 2.2 },
    { size: 17, opacity: 0.11, y: -h / 2 - 2.1 },
  ];
  layers.forEach((L) => {
    const mesh = new THREE.Mesh(
      new THREE.PlaneGeometry(L.size, L.size),
      new THREE.MeshBasicMaterial({
        map: tex,
        transparent: true,
        opacity: L.opacity,
        blending: THREE.AdditiveBlending,
        depthWrite: false,
        fog: false,
      }),
    );
    mesh.rotation.x = -Math.PI / 2;
    mesh.position.y = L.y;
    group.add(mesh);
  });
  return { group, texture: tex };
}

/**
 * 螺旋灯带：实体细管 + 沿线灯珠。
 * 源项目用 CatmullRomCurve3 + TubeGeometry；这里用等价的加密采样点构造曲线。
 */
export function createRibbon(palette: TreePalette, glowTex: THREE.Texture): {
  group: THREE.Group;
  tube: THREE.Mesh;
  dots: THREE.Points;
} {
  const group = new THREE.Group();
  const h = XMAS_PARAMS.particles.height;
  const r = XMAS_PARAMS.particles.radius;
  const turns = 4.6;
  const N = 700;
  const pts: THREE.Vector3[] = [];
  for (let i = 0; i < N; i += 1) {
    const t = 0.05 + (i / (N - 1)) * 0.89;
    const y = -h / 2 + t * h;
    const rM = r * Math.pow(1 - t, 0.94) * 0.73;
    const a = (t - 0.05) * turns * Math.PI * 2;
    pts.push(new THREE.Vector3(Math.cos(a) * rM, y, Math.sin(a) * rM));
  }
  const curve = new THREE.CatmullRomCurve3(pts);

  const tube = new THREE.Mesh(
    new THREE.TubeGeometry(curve, 640, 0.034, 6, false),
    new THREE.MeshBasicMaterial({
      color: new THREE.Color(palette.accent[0], palette.accent[1] * 0.75, palette.accent[2] * 0.4),
      transparent: true,
      opacity: 0.27,
      blending: THREE.AdditiveBlending,
      depthWrite: false,
      fog: false,
    }),
  );
  group.add(tube);

  const dots = 460;
  const dpos = new Float32Array(dots * 3);
  for (let i = 0; i < dots; i += 1) {
    const p = curve.getPoint(i / (dots - 1));
    dpos[i * 3] = p.x; dpos[i * 3 + 1] = p.y; dpos[i * 3 + 2] = p.z;
  }
  const dGeo = new THREE.BufferGeometry();
  dGeo.setAttribute('position', new THREE.BufferAttribute(dpos, 3));
  const dotPoints = new THREE.Points(dGeo, new THREE.PointsMaterial({
    size: 0.30,
    map: glowTex,
    color: new THREE.Color(palette.warm[0], palette.warm[1], palette.warm[2]),
    transparent: true,
    opacity: 0.60,
    blending: THREE.AdditiveBlending,
    depthWrite: false,
    fog: false,
  }));
  dotPoints.frustumCulled = false;
  group.add(dotPoints);
  return { group, tube, dots: dotPoints };
}

/**
 * 立体挂饰：朱红 / 赤金反光小球，撑起"富贵"分量。
 * 用 MeshStandardMaterial + envMap（由 TreeScene 注入 PMREM 环境贴图）。
 */
export function createBaubles(palette: TreePalette, envMap: THREE.Texture | null, seed = 3): {
  group: THREE.Group;
  mats: THREE.MeshStandardMaterial[];
} {
  const rand = createRandom(seed);
  const h = XMAS_PARAMS.particles.height;
  const r = XMAS_PARAMS.particles.radius;
  const y0 = -h / 2;
  const geo = new THREE.SphereGeometry(1, 16, 12);

  const matRed = new THREE.MeshStandardMaterial({
    color: new THREE.Color(palette.violet[0], palette.violet[1], palette.violet[2]),
    metalness: 0.92, roughness: 0.12,
    emissive: new THREE.Color(palette.violet[0] * 0.12, 0.01, 0.01),
    emissiveIntensity: 0.35,
    transparent: true, opacity: 1, envMapIntensity: 1.6,
  });
  const matGold = new THREE.MeshStandardMaterial({
    color: new THREE.Color(palette.accent[0], palette.accent[1], palette.accent[2]),
    metalness: 1.0, roughness: 0.10,
    emissive: new THREE.Color(palette.accent[0] * 0.1, palette.accent[1] * 0.08, 0),
    emissiveIntensity: 0.35,
    transparent: true, opacity: 1, envMapIntensity: 2.0,
  });
  if (envMap) { matRed.envMap = envMap; matGold.envMap = envMap; }
  const mats = [matRed, matGold];

  const group = new THREE.Group();
  const count = 72;
  for (let i = 0; i < count; i += 1) {
    const t = Math.pow(rand(), 0.92);
    const y = y0 + t * h;
    const tierScale = 1 - 0.34 * ((t * 7) % 1);
    let rMax = r * Math.pow(1 - t, 0.94) * tierScale;
    if (rMax < 0.9) rMax = 0.9;
    const a = rand() * Math.PI * 2;
    const rr = rMax * (0.88 + rand() * 0.12);
    const m = new THREE.Mesh(geo, rand() < 0.60 ? matRed : matGold);
    const sc = 0.17 + rand() * 0.14;
    m.scale.setScalar(sc);
    m.position.set(Math.cos(a) * rr, y, Math.sin(a) * rr);
    m.rotation.set(rand() * 3, rand() * 3, rand() * 3);
    group.add(m);
  }
  return { group, mats };
}

/** 五角星轮廓（源项目 starShape）。 */
function starShape(outer: number, inner: number): THREE.Shape {
  const shape = new THREE.Shape();
  const spikes = 5;
  for (let i = 0; i < spikes * 2; i += 1) {
    const rad = i % 2 === 0 ? outer : inner;
    const ang = -Math.PI / 2 + (i * Math.PI) / spikes;
    const x = Math.cos(ang) * rad;
    const y = Math.sin(ang) * rad;
    if (i === 0) shape.moveTo(x, y); else shape.lineTo(x, y);
  }
  shape.closePath();
  return shape;
}

export interface TopStarRig {
  group: THREE.Group;
  star: THREE.Mesh;
  halo1: THREE.Sprite;
  halo2: THREE.Sprite;
  light: THREE.PointLight;
}

/** 顶端五角星：实心挤出网格 + 双层光晕 + 点光源（呼吸动画见 DecorSet.update）。 */
export function createTopStar(palette: TreePalette, glowTex: THREE.Texture): TopStarRig {
  const h = XMAS_PARAMS.particles.height;
  const group = new THREE.Group();
  group.position.y = h / 2 + 0.62;

  const geo = new THREE.ExtrudeGeometry(starShape(2.45, 0.96), { depth: 0.22, bevelEnabled: false });
  geo.center();
  const star = new THREE.Mesh(geo, new THREE.MeshBasicMaterial({
    color: new THREE.Color(palette.warm[0], palette.warm[1], palette.warm[2]),
    fog: false, transparent: true, opacity: 1,
  }));
  group.add(star);

  const halo1 = new THREE.Sprite(new THREE.SpriteMaterial({
    map: glowTex,
    color: new THREE.Color(palette.accent[0], palette.accent[1], palette.accent[2]),
    transparent: true, opacity: 0.16,
    blending: THREE.AdditiveBlending, depthWrite: false, depthTest: false, fog: false,
  }));
  halo1.position.copy(star.position);
  halo1.scale.set(5.0, 5.0, 1);
  group.add(halo1);

  const halo2 = new THREE.Sprite(new THREE.SpriteMaterial({
    map: glowTex,
    color: new THREE.Color(palette.warm[0], palette.warm[1], palette.warm[2]),
    transparent: true, opacity: 0.20,
    blending: THREE.AdditiveBlending, depthWrite: false, depthTest: false, fog: false,
  }));
  halo2.position.copy(star.position);
  halo2.scale.set(2.9, 2.9, 1);
  group.add(halo2);

  const light = new THREE.PointLight(
    new THREE.Color(palette.accent[0], palette.accent[1], palette.accent[2]).getHex(),
    300, 90, 2,
  );
  light.position.copy(star.position);
  group.add(light);

  return { group, star, halo1, halo2, light };
}

/** 装饰集合，统一持有便于释放。 */
export interface DecorSet {
  snow?: { points: THREE.Points; velocities: Float32Array };
  nebula?: THREE.Group;
  groundGlow?: THREE.Group;
  ribbon?: THREE.Group;
  baubles?: THREE.Group;
  topStar?: THREE.Group;
  /** 装饰持有的纹理，随集合一起释放 */
  textures: THREE.Texture[];
  /** 聚拢度（1=树，0=散）驱动装饰存留 */
  setSolid(solid: number): void;
  update(dt: number, time: number): void;
  dispose(): void;
}

export function createDecorSet(
  palette: TreePalette,
  seed = 1,
  envMap: THREE.Texture | null = null,
): DecorSet {
  const glowTex = makeGlowTexture(128);
  const snow = createSnow(glowTex, XMAS_PARAMS.snow.count, seed + 11);
  const nebula = createNebula(palette, glowTex, seed + 17);
  const ground = createGroundGlow(palette);
  const ribbon = createRibbon(palette, glowTex);
  const baubles = createBaubles(palette, envMap, seed + 13);
  const topStar = createTopStar(palette, glowTex);
  let solid = 1;

  return {
    snow,
    nebula,
    groundGlow: ground.group,
    ribbon: ribbon.group,
    baubles: baubles.group,
    topStar: topStar.group,
    textures: [glowTex, ground.texture],
    setSolid(value: number): void {
      solid = value;
      (ribbon.tube.material as THREE.MeshBasicMaterial).opacity = 0.27 * solid;
      (ribbon.dots.material as THREE.PointsMaterial).opacity = 0.60 * solid;
      nebula.children.forEach((c) => {
        const m = (c as THREE.Sprite).material as THREE.SpriteMaterial;
        m.opacity = (m.userData.baseOpacity ?? m.opacity) * (0.4 + 0.6 * solid);
      });
      baubles.mats.forEach((m) => { m.opacity = solid; });
      baubles.group.visible = solid > 0.03;
      ground.group.visible = solid > 0.03;
    },
    update(dt: number, time: number): void {
      updateSnow(snow.points, snow.velocities, dt, time);
      if (!topStar.group.parent) return;
      const pulse = 0.82 + 0.18 * Math.sin(time * 1.6);
      (topStar.halo1.material as THREE.SpriteMaterial).opacity = (0.085 * pulse + 0.05) * solid;
      (topStar.halo2.material as THREE.SpriteMaterial).opacity = (0.14 * pulse + 0.07) * solid;
      const hs = 4.9 + Math.sin(time * 1.6) * 0.45;
      topStar.halo1.scale.set(hs, hs, 1);
      topStar.star.rotation.y = Math.sin(time * 0.45) * 0.13;
      topStar.star.rotation.z = Math.sin(time * 0.5) * 0.04;
      (topStar.star.material as THREE.MeshBasicMaterial).opacity = Math.min(1, solid * 1.6);
      topStar.light.intensity = 260 * solid;
      topStar.star.visible = solid > 0.03;
      topStar.halo1.visible = solid > 0.03;
      topStar.halo2.visible = solid > 0.03;
    },
    dispose(): void {
      [snow.points, nebula, ground.group, ribbon.group, baubles.group, topStar.group]
        .forEach((o) => disposeObject(o));
      this.textures.forEach((t) => t.dispose());
    },
  };
}
