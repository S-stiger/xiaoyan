<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue';
import * as THREE from 'three';

interface Props {
  species?: string;
  level?: number;
  weapon?: string;
  active?: boolean;
}

const props = withDefaults(defineProps<Props>(), {
  species: 'ink',
  level: 1,
  weapon: '',
  active: true,
});

const emit = defineEmits<{ (e: 'cheer'): void }>();

const host = ref<HTMLDivElement | null>(null);
const canvas = ref<HTMLCanvasElement | null>(null);
const failed = ref(false);

interface Palette {
  body: number;
  belly: number;
  ear: number;
  accent: number;
  dark: number;
  blush: number;
}

const PALETTES: Record<string, Palette> = {
  ink: { body: 0x49464b, belly: 0xe9dfcc, ear: 0x5d585f, accent: 0xa83232, dark: 0x2b2118, blush: 0xcf7b76 },
  feather: { body: 0x6f9c8f, belly: 0xf3ead3, ear: 0x89b3a4, accent: 0xd08b45, dark: 0x2b2118, blush: 0xd08f83 },
  claw: { body: 0xd18852, belly: 0xf9ebd1, ear: 0xb96c45, accent: 0xa83232, dark: 0x3a2a20, blush: 0xc86b62 },
};

let renderer: THREE.WebGLRenderer | null = null;
let scene: THREE.Scene | null = null;
let camera: THREE.PerspectiveCamera | null = null;
let petRoot: THREE.Group | null = null;
let headGroup: THREE.Group | null = null;
let tailGroup: THREE.Group | null = null;
let armLeft: THREE.Group | null = null;
let armRight: THREE.Group | null = null;
let weaponPivot: THREE.Group | null = null;
let orbitGroup: THREE.Group | null = null;
let eyeLeft: THREE.Group | null = null;
let eyeRight: THREE.Group | null = null;
let shadow: THREE.Mesh | null = null;
let resizeObserver: ResizeObserver | null = null;
let frame = 0;
let rotationTarget = 0;
let rotationCurrent = 0;
let dragging = false;
let pointerMoved = false;
let pointerX = 0;
let pointerStartX = 0;
let pointerStartY = 0;
let cheerUntil = 0;
const clock = new THREE.Clock();

function palette(): Palette {
  return PALETTES[props.species] || PALETTES.ink;
}

function addPart(
  parent: THREE.Object3D,
  geometry: THREE.BufferGeometry,
  color: number,
  position: [number, number, number],
  scale: [number, number, number] = [1, 1, 1],
  outline = 0.028,
  emissive = 0x000000,
): THREE.Mesh {
  const mesh = new THREE.Mesh(geometry, new THREE.MeshToonMaterial({ color, emissive }));
  mesh.position.set(...position);
  mesh.scale.set(...scale);
  mesh.castShadow = true;
  mesh.receiveShadow = true;
  if (outline > 0) {
    const line = new THREE.Mesh(
      geometry,
      new THREE.MeshBasicMaterial({ color: palette().dark, side: THREE.BackSide }),
    );
    line.scale.setScalar(1 + outline);
    mesh.add(line);
  }
  parent.add(mesh);
  return mesh;
}

function clearGroup(group: THREE.Object3D): void {
  const geometries = new Set<THREE.BufferGeometry>();
  const materials = new Set<THREE.Material>();
  group.traverse((obj) => {
    if (!(obj instanceof THREE.Mesh)) return;
    geometries.add(obj.geometry);
    const mats = Array.isArray(obj.material) ? obj.material : [obj.material];
    mats.forEach((m) => materials.add(m));
  });
  group.clear();
  geometries.forEach((g) => g.dispose());
  materials.forEach((m) => m.dispose());
}

function buildWeapon(code: string): void {
  if (!weaponPivot) return;
  const g = new THREE.Group();
  const wood = 0x8a5a3b;
  const steel = 0xc4cbd0;
  switch (code) {
    case 'brick':
      addPart(g, new THREE.BoxGeometry(0.42, 0.26, 0.2), 0xa85a4b, [0, 0, 0], [1, 1, 1], 0.035);
      break;
    case 'pan':
      addPart(g, new THREE.CylinderGeometry(0.3, 0.31, 0.09, 24), 0x4a4a50, [0, 0, 0], [1, 1, 1], 0.03);
      addPart(g, new THREE.CylinderGeometry(0.04, 0.04, 0.48, 10), wood, [0, -0.34, 0], [1, 1, 1], 0.04);
      break;
    case 'spear':
      addPart(g, new THREE.CylinderGeometry(0.035, 0.035, 1.05, 10), wood, [0, 0, 0], [1, 1, 1], 0.04);
      addPart(g, new THREE.ConeGeometry(0.1, 0.28, 12), steel, [0, 0.66, 0], [1, 1, 1], 0.035);
      addPart(g, new THREE.SphereGeometry(0.08, 12, 10), 0xa83232, [0, 0.44, 0], [1, 0.7, 1], 0);
      break;
    case 'tornado':
      for (let i = 0; i < 3; i += 1) {
        addPart(g, new THREE.ConeGeometry(0.26 - i * 0.06, 0.34, 14), 0x9fc8d6, [0, i * 0.22 - 0.2, 0], [1, 1, 1], 0.02);
      }
      break;
    case 'bat':
      addPart(g, new THREE.CylinderGeometry(0.055, 0.075, 0.9, 12), 0xb88455, [0, 0, 0], [1, 1, 1], 0.035);
      addPart(g, new THREE.SphereGeometry(0.09, 12, 10), wood, [0, -0.46, 0], [1, 0.7, 1], 0.03);
      break;
    case 'meteor':
      addPart(g, new THREE.SphereGeometry(0.2, 18, 14), 0x8d6ab0, [0, 0, 0], [1, 1, 1], 0.03, 0x3a1d4b);
      addPart(g, new THREE.TorusGeometry(0.28, 0.035, 8, 28), 0xe0b06a, [0, 0, 0], [1, 1, 1], 0.02);
      break;
    case 'pen':
      addPart(g, new THREE.CylinderGeometry(0.045, 0.055, 0.72, 10), 0x2f3338, [0, 0, 0], [1, 1, 1], 0.035);
      addPart(g, new THREE.ConeGeometry(0.055, 0.18, 10), steel, [0, -0.45, 0], [1, 1, 1], 0.03);
      break;
    case 'scratch':
      addPart(g, new THREE.SphereGeometry(0.17, 14, 12), 0x7fa8bd, [0, 0, 0], [1.4, 0.8, 0.8], 0.03);
      addPart(g, new THREE.ConeGeometry(0.1, 0.18, 8), 0x7fa8bd, [-0.25, 0, 0], [1, 1, 1], 0.02).rotation.z = Math.PI / 2;
      break;
    default:
      addPart(g, new THREE.CylinderGeometry(0.05, 0.06, 0.7, 10), wood, [0, 0, 0], [1, 1, 1], 0.035);
  }
  g.rotation.z = -0.38;
  weaponPivot.add(g);
}

function buildPet(): void {
  if (!petRoot) return;
  clearGroup(petRoot);
  const p = palette();
  const sphere = new THREE.SphereGeometry(1, 26, 20);
  const smallSphere = new THREE.SphereGeometry(1, 16, 12);
  const cone = new THREE.ConeGeometry(1, 1, 14);

  // 身体与肚皮
  addPart(petRoot, sphere, p.body, [0, 0.78, 0], [0.78, 0.85, 0.68]);
  addPart(petRoot, sphere, p.belly, [0, 0.72, 0.58], [0.5, 0.56, 0.16], 0.012);

  // 脚
  addPart(petRoot, sphere, p.body, [-0.35, 0.12, 0.28], [0.33, 0.19, 0.4]);
  addPart(petRoot, sphere, p.body, [0.35, 0.12, 0.28], [0.33, 0.19, 0.4]);
  addPart(petRoot, smallSphere, p.belly, [-0.35, 0.14, 0.59], [0.15, 0.08, 0.08], 0);
  addPart(petRoot, smallSphere, p.belly, [0.35, 0.14, 0.59], [0.15, 0.08, 0.08], 0);

  // 头
  headGroup = new THREE.Group();
  headGroup.position.set(0, 1.55, 0.02);
  petRoot.add(headGroup);
  addPart(headGroup, sphere, p.body, [0, 0, 0], [0.72, 0.64, 0.62]);
  addPart(headGroup, smallSphere, p.belly, [0, -0.2, 0.52], [0.34, 0.2, 0.15], 0.01);

  // 眼睛、腮红、嘴
  eyeLeft = new THREE.Group();
  eyeRight = new THREE.Group();
  eyeLeft.position.set(-0.25, 0.08, 0.52);
  eyeRight.position.set(0.25, 0.08, 0.52);
  headGroup.add(eyeLeft, eyeRight);
  for (const eye of [eyeLeft, eyeRight]) {
    addPart(eye, smallSphere, 0xfffdf7, [0, 0, 0], [0.18, 0.21, 0.09], 0);
    addPart(eye, smallSphere, 0x242126, [0, -0.005, 0.085], [0.095, 0.125, 0.05], 0);
    addPart(eye, smallSphere, 0xffffff, [-0.035, 0.055, 0.12], [0.035, 0.045, 0.02], 0);
  }
  addPart(headGroup, smallSphere, p.blush, [-0.46, -0.1, 0.45], [0.13, 0.075, 0.045], 0);
  addPart(headGroup, smallSphere, p.blush, [0.46, -0.1, 0.45], [0.13, 0.075, 0.045], 0);
  addPart(headGroup, smallSphere, p.dark, [0, -0.08, 0.65], [0.055, 0.04, 0.035], 0);
  const mouth = addPart(headGroup, new THREE.TorusGeometry(0.11, 0.022, 8, 20, Math.PI), p.dark, [0, -0.15, 0.62], [1, 1, 1], 0);
  mouth.rotation.z = Math.PI;

  // 手臂
  armLeft = new THREE.Group();
  armLeft.position.set(-0.7, 0.95, 0.14);
  armRight = new THREE.Group();
  armRight.position.set(0.7, 0.95, 0.14);
  petRoot.add(armLeft, armRight);
  addPart(armLeft, sphere, p.body, [0, 0, 0], [0.24, 0.31, 0.25]);
  addPart(armRight, sphere, p.body, [0, 0, 0], [0.24, 0.31, 0.25]);
  addPart(armLeft, smallSphere, p.belly, [-0.02, -0.22, 0.12], [0.14, 0.11, 0.12], 0.02);
  addPart(armRight, smallSphere, p.belly, [0.02, -0.22, 0.12], [0.14, 0.11, 0.12], 0.02);

  weaponPivot = new THREE.Group();
  weaponPivot.position.set(0.12, -0.2, 0.24);
  armRight.add(weaponPivot);
  buildWeapon(props.weapon);

  // 尾巴
  tailGroup = new THREE.Group();
  tailGroup.position.set(0, 0.52, -0.58);
  petRoot.add(tailGroup);
  addPart(tailGroup, cone, p.body, [0, 0.22, -0.12], [0.18, 0.62, 0.18], 0.025).rotation.x = 1.05;

  // 三种形象差异
  if (props.species === 'feather') {
    for (let i = -1; i <= 1; i += 1) {
      addPart(headGroup, cone, p.ear, [i * 0.18, 0.62 - Math.abs(i) * 0.06, -0.02], [0.12, 0.42, 0.12], 0.02)
        .rotation.z = i * 0.28;
    }
    addPart(headGroup, cone, p.accent, [0, -0.02, 0.66], [0.16, 0.3, 0.14], 0.02).rotation.x = Math.PI / 2;
    addPart(petRoot, sphere, p.ear, [-0.72, 0.78, 0.02], [0.18, 0.38, 0.24], 0.025).rotation.z = -0.35;
    addPart(petRoot, sphere, p.ear, [0.72, 0.78, 0.02], [0.18, 0.38, 0.24], 0.025).rotation.z = 0.35;
  } else if (props.species === 'claw') {
    for (const s of [-1, 1]) {
      addPart(headGroup, cone, p.body, [s * 0.45, 0.58, 0], [0.22, 0.44, 0.2], 0.03).rotation.z = -s * 0.25;
      addPart(headGroup, cone, p.blush, [s * 0.45, 0.56, 0.14], [0.11, 0.26, 0.08], 0).rotation.z = -s * 0.25;
    }
    addPart(headGroup, new THREE.BoxGeometry(0.09, 0.16, 0.03), p.ear, [-0.2, 0.38, 0.55], [1, 1, 1], 0.01).rotation.z = -0.3;
    addPart(headGroup, new THREE.BoxGeometry(0.09, 0.16, 0.03), p.ear, [0.2, 0.38, 0.55], [1, 1, 1], 0.01).rotation.z = 0.3;
  } else {
    for (const s of [-1, 1]) {
      addPart(headGroup, sphere, p.ear, [s * 0.58, 0.28, -0.04], [0.22, 0.42, 0.18], 0.03).rotation.z = s * 0.32;
      addPart(headGroup, sphere, p.blush, [s * 0.59, 0.26, 0.1], [0.1, 0.24, 0.06], 0).rotation.z = s * 0.32;
    }
    addPart(headGroup, cone, p.ear, [0, 0.58, -0.05], [0.13, 0.3, 0.13], 0.02).rotation.z = 0.25;
  }

  // 等级星环
  orbitGroup = new THREE.Group();
  petRoot.add(orbitGroup);
  const orbCount = Math.min(7, 3 + Math.floor(props.level / 5));
  for (let i = 0; i < orbCount; i += 1) {
    const a = (i / orbCount) * Math.PI * 2;
    const orb = new THREE.Mesh(
      new THREE.OctahedronGeometry(0.07, 0),
      new THREE.MeshBasicMaterial({ color: p.accent, transparent: true, opacity: 0.85 }),
    );
    orb.position.set(Math.cos(a) * 1.08, 0.55 + Math.sin(a * 2) * 0.28, Math.sin(a) * 0.92);
    orbitGroup.add(orb);
  }
}

function resize(): void {
  if (!renderer || !camera || !host.value) return;
  const w = host.value.clientWidth;
  const h = host.value.clientHeight;
  if (!w || !h) return;
  renderer.setSize(w, h, false);
  camera.aspect = w / h;
  camera.updateProjectionMatrix();
}

function animate(): void {
  frame = window.requestAnimationFrame(animate);
  if (!renderer || !scene || !camera || !petRoot) return;
  if (document.visibilityState !== 'visible') return;

  const t = clock.getElapsedTime();
  rotationCurrent += (rotationTarget - rotationCurrent) * 0.12;
  const cheer = performance.now() < cheerUntil ? Math.sin((cheerUntil - performance.now()) / 900 * Math.PI) : 0;

  petRoot.position.y = Math.sin(t * 1.7) * 0.045 + cheer * 0.2;
  petRoot.rotation.y = rotationCurrent + Math.sin(t * 0.55) * 0.07;
  if (headGroup) {
    headGroup.rotation.z = Math.sin(t * 1.25) * 0.035;
    headGroup.rotation.y = Math.sin(t * 0.8) * 0.06;
  }
  if (tailGroup) tailGroup.rotation.z = Math.sin(t * 2.8) * 0.28;
  if (armLeft) armLeft.rotation.z = -0.25 + Math.sin(t * 1.9) * 0.12 - cheer * 0.35;
  if (armRight) armRight.rotation.z = 0.25 - Math.sin(t * 1.9) * 0.12 + cheer * 0.35;
  if (weaponPivot) weaponPivot.rotation.y = Math.sin(t * 1.3) * 0.18;
  if (orbitGroup) orbitGroup.rotation.y = t * 0.32;
  const blink = Math.sin(t * 0.9) > 0.985 ? 0.18 : 1;
  if (eyeLeft) eyeLeft.scale.y = blink;
  if (eyeRight) eyeRight.scale.y = blink;
  renderer.render(scene, camera);
}

function start(): void {
  if (frame || !props.active) return;
  clock.start();
  frame = window.requestAnimationFrame(animate);
}

function stop(): void {
  if (!frame) return;
  window.cancelAnimationFrame(frame);
  frame = 0;
}

function onPointerDown(e: PointerEvent): void {
  if (!host.value) return;
  dragging = true;
  pointerMoved = false;
  pointerX = e.clientX;
  pointerStartX = e.clientX;
  pointerStartY = e.clientY;
  host.value.setPointerCapture?.(e.pointerId);
}

function onPointerMove(e: PointerEvent): void {
  if (!dragging) return;
  const dx = e.clientX - pointerX;
  pointerX = e.clientX;
  if (Math.abs(dx) > 0.5) rotationTarget += dx * 0.012;
  if (Math.abs(e.clientX - pointerStartX) > 5 || Math.abs(e.clientY - pointerStartY) > 5) pointerMoved = true;
}

function onPointerUp(e: PointerEvent): void {
  if (!dragging) return;
  dragging = false;
  host.value?.releasePointerCapture?.(e.pointerId);
  if (!pointerMoved) {
    cheerUntil = performance.now() + 900;
    emit('cheer');
  }
}

function onContextLost(e: Event): void {
  e.preventDefault();
  failed.value = true;
  stop();
}

onMounted(() => {
  if (!canvas.value || !host.value) return;
  try {
    renderer = new THREE.WebGLRenderer({
      canvas: canvas.value,
      alpha: true,
      antialias: true,
      powerPreference: 'low-power',
    });
  } catch {
    failed.value = true;
    return;
  }
  renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2));
  renderer.setClearColor(0x000000, 0);
  renderer.outputColorSpace = THREE.SRGBColorSpace;

  scene = new THREE.Scene();
  camera = new THREE.PerspectiveCamera(34, 1, 0.1, 100);
  camera.position.set(0, 1.25, 5.5);
  camera.lookAt(0, 0.95, 0);

  scene.add(new THREE.HemisphereLight(0xfff6e8, 0x8b7a5f, 2.1));
  const key = new THREE.DirectionalLight(0xffffff, 2.2);
  key.position.set(-3, 5, 4);
  scene.add(key);
  const fill = new THREE.DirectionalLight(0xe9c9a8, 0.7);
  fill.position.set(3, 2, -3);
  scene.add(fill);

  shadow = new THREE.Mesh(
    new THREE.CircleGeometry(1.05, 40),
    new THREE.MeshBasicMaterial({ color: 0x2b2118, transparent: true, opacity: 0.14, depthWrite: false }),
  );
  shadow.rotation.x = -Math.PI / 2;
  shadow.position.y = -0.02;
  scene.add(shadow);

  petRoot = new THREE.Group();
  scene.add(petRoot);
  buildPet();
  resize();

  resizeObserver = new ResizeObserver(resize);
  resizeObserver.observe(host.value);
  canvas.value.addEventListener('webglcontextlost', onContextLost);
  host.value.addEventListener('pointerdown', onPointerDown);
  host.value.addEventListener('pointermove', onPointerMove);
  host.value.addEventListener('pointerup', onPointerUp);
  host.value.addEventListener('pointercancel', onPointerUp);
  start();
});

watch(() => [props.species, props.weapon, props.level], () => {
  buildPet();
});

watch(() => props.active, (active) => {
  if (active) start(); else stop();
});

onBeforeUnmount(() => {
  stop();
  resizeObserver?.disconnect();
  if (host.value) {
    host.value.removeEventListener('pointerdown', onPointerDown);
    host.value.removeEventListener('pointermove', onPointerMove);
    host.value.removeEventListener('pointerup', onPointerUp);
    host.value.removeEventListener('pointercancel', onPointerUp);
  }
  canvas.value?.removeEventListener('webglcontextlost', onContextLost);
  if (petRoot) clearGroup(petRoot);
  if (shadow) {
    shadow.geometry.dispose();
    (shadow.material as THREE.Material).dispose();
  }
  renderer?.dispose();
  renderer = null;
  scene = null;
  camera = null;
  petRoot = null;
});
</script>

<template>
  <div ref="host" class="pet-3d" :class="{ 'is-failed': failed }" aria-label="宠物 3D 形象" role="img">
    <canvas ref="canvas" class="pet-3d-canvas"></canvas>
    <div v-if="failed" class="pet-3d-fallback" aria-hidden="true">
      <div class="pet-3d-fallback-face">
        <i></i><i></i><b></b>
      </div>
      <span>3D 形象加载失败</span>
    </div>
    <div class="pet-3d-hint">轻触互动 · 左右拖动转向</div>
  </div>
</template>
