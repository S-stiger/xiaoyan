/**
 * 场景总控：renderer / 辉光后期管线 / camera / scene / 粒子 / 装饰 / 烟花 / 主循环
 *
 * 视觉核心：ACES 色调映射 + UnrealBloomPass 辉光 + 渐变天空 + 指数雾 + 树心内发光。
 * 生命周期严格对齐 PetAvatar3D.vue：离开即 stop + dispose，绝不后台空转。
 */
import * as THREE from 'three';
import { EffectComposer } from 'three/examples/jsm/postprocessing/EffectComposer.js';
import { RenderPass } from 'three/examples/jsm/postprocessing/RenderPass.js';
import { UnrealBloomPass } from 'three/examples/jsm/postprocessing/UnrealBloomPass.js';
import { OutputPass } from 'three/examples/jsm/postprocessing/OutputPass.js';
import { RoomEnvironment } from 'three/examples/jsm/environments/RoomEnvironment.js';
import { FEATURES, XMAS_PARAMS, DEFAULT_SEED } from '../config';
import { approach } from '../domain/treeShape';
import type { XmasTheme } from '../domain/types';
import {
  createDecorSet,
  createInnerGlows,
  createStarfield,
  type DecorSet,
} from './decorators';
import { Fireworks } from './fireworks';
import { ParticleField } from './ParticleField';
import { makeSkyTexture } from './textures';

export class TreeScene {
  private host: HTMLElement | null = null;
  private renderer: THREE.WebGLRenderer | null = null;
  private composer: EffectComposer | null = null;
  private bloomPass: UnrealBloomPass | null = null;
  private scene: THREE.Scene | null = null;
  private camera: THREE.PerspectiveCamera | null = null;
  private root: THREE.Group | null = null;
  private field: ParticleField | null = null;
  private decor: DecorSet | null = null;
  private fireworks: Fireworks | null = null;
  /** 多张照片挂饰：各自持有 sprite 与纹理，统一释放 */
  private photoSprites: THREE.Sprite[] = [];
  private photoTextures: THREE.Texture[] = [];

  /** 氛围层：随主题重建，单独持有便于释放 */
  private skyTexture: THREE.Texture | null = null;
  private starfield: { group: THREE.Group; glowTex: THREE.Texture } | null = null;
  private innerGlows: THREE.Sprite[] = [];
  /** PMREM 环境贴图：金属挂饰与照片反光用 */
  private envTexture: THREE.Texture | null = null;

  private resizeObserver: ResizeObserver | null = null;
  private raf = 0;
  private clock = new THREE.Clock();
  private disposed = false;

  private targetMorph = 0;
  private rotX = 0;
  private rotY = 0;
  private targetRotX = 0;
  private targetRotY = 0;
  private followHand = false;
  private lastFireworkAt = 0;
  private theme: XmasTheme;

  constructor(theme: XmasTheme) {
    this.theme = theme;
  }

  /** 挂载并初始化 WebGL 场景；返回是否成功。 */
  mount(host: HTMLElement, canvas: HTMLCanvasElement, fxCanvas: HTMLCanvasElement): boolean {
    this.host = host;
    try {
      this.renderer = new THREE.WebGLRenderer({
        canvas,
        alpha: false,
        antialias: true,
        powerPreference: 'high-performance',
      });
    } catch {
      return false;
    }
    const mobile = window.innerWidth < 640;
    const maxPr = mobile
      ? XMAS_PARAMS.render.pixelRatioMaxMobile
      : XMAS_PARAMS.render.pixelRatioMaxDesktop;
    const pr = Math.min(window.devicePixelRatio || 1, maxPr);
    this.renderer.setPixelRatio(pr);
    this.renderer.outputColorSpace = THREE.SRGBColorSpace;
    // ACES 色调映射：高光柔和不过曝，是辉光质感的前提
    this.renderer.toneMapping = THREE.ACESFilmicToneMapping;
    this.renderer.toneMappingExposure = XMAS_PARAMS.render.exposure;

    this.scene = new THREE.Scene();
    this.camera = new THREE.PerspectiveCamera(XMAS_PARAMS.camera.fov, 1, 0.1, 1000);
    this.camera.position.set(0, 2, XMAS_PARAMS.camera.z);
    this.camera.lookAt(0, 0, 0);

    // 氛围层：天空 + 雾 + 远景星场 + 树心内发光
    this.applyAtmosphere(this.theme);

    // 环境反射：RoomEnvironment → PMREM，金属挂饰/照片靠它产生真实高光
    const pmrem = new THREE.PMREMGenerator(this.renderer);
    this.envTexture = pmrem.fromScene(new RoomEnvironment(), 0.04).texture;
    this.scene.environment = this.envTexture;
    pmrem.dispose();

    // 粒子自发光，灯光主要照顾挂饰/照片等 Standard 材质
    this.scene.add(new THREE.AmbientLight(0xffffff, 1.15));
    const keyWarm = new THREE.SpotLight(0xffd0a0, 900);
    keyWarm.position.set(26, 34, 38);
    keyWarm.angle = 0.6;
    keyWarm.penumbra = 0.7;
    this.scene.add(keyWarm);
    const rimCool = new THREE.SpotLight(0x88a8ff, 420);
    rimCool.position.set(-30, 18, -28);
    this.scene.add(rimCool);

    this.root = new THREE.Group();
    this.root.position.y = -1.5;
    this.scene.add(this.root);

    const count = mobile ? XMAS_PARAMS.particles.countMobile : XMAS_PARAMS.particles.count;
    this.field = new ParticleField(count, this.theme.palette, DEFAULT_SEED, FEATURES.flicker);
    this.field.setPixelRatio(pr);
    this.root.add(this.field.points);

    this.rebuildDecor();

    this.fireworks = new Fireworks(this.theme.palette);
    this.fireworks.attach(fxCanvas);

    // 辉光后期管线：RenderPass → UnrealBloomPass → OutputPass
    const renderPass = new RenderPass(this.scene, this.camera);
    this.bloomPass = new UnrealBloomPass(
      new THREE.Vector2(host.clientWidth || 390, host.clientHeight || 844),
      XMAS_PARAMS.render.bloomStrength,
      XMAS_PARAMS.render.bloomRadius,
      XMAS_PARAMS.render.bloomThreshold,
    );
    this.composer = new EffectComposer(this.renderer);
    this.composer.addPass(renderPass);
    this.composer.addPass(this.bloomPass);
    this.composer.addPass(new OutputPass());

    // 树心内发光放进 root：随树旋转，从内部透出暖光
    const sceneRoot = this.root;
    this.innerGlows.forEach((sp) => sceneRoot?.add(sp));

    this.resize();
    this.resizeObserver = new ResizeObserver(() => this.resize());
    this.resizeObserver.observe(host);
    return true;
  }

  /**
   * 装配/重建装饰层。顶星、挂饰、灯带、地面光池都带主题配色，
   * 切主题时必须整体重建，否则会残留上一套主题的金色装饰。
   */
  private rebuildDecor(): void {
    if (!this.scene || !this.root) return;
    if (this.decor) {
      const old = this.decor;
      if (old.snow) this.scene.remove(old.snow.points);
      if (old.nebula) this.scene.remove(old.nebula);
      if (old.groundGlow) this.scene.remove(old.groundGlow);
      if (old.ribbon) this.root.remove(old.ribbon);
      if (old.baubles) this.root.remove(old.baubles);
      if (old.topStar) this.root.remove(old.topStar);
      old.dispose();
      this.decor = null;
    }
    if (FEATURES.decor.snow || FEATURES.decor.nebula || FEATURES.decor.groundGlow
      || FEATURES.decor.ribbon || FEATURES.decor.baubles || FEATURES.decor.topStar) {
      this.decor = createDecorSet(this.theme.palette, DEFAULT_SEED, this.envTexture);
      const d = this.decor;
      if (!FEATURES.decor.snow && d.snow) { this.scene.remove(d.snow.points); d.snow = undefined; }
      if (!FEATURES.decor.nebula && d.nebula) { this.scene.remove(d.nebula); d.nebula = undefined; }
      if (!FEATURES.decor.groundGlow && d.groundGlow) { this.scene.remove(d.groundGlow); d.groundGlow = undefined; }
      if (!FEATURES.decor.ribbon && d.ribbon) { this.root.remove(d.ribbon); d.ribbon = undefined; }
      if (!FEATURES.decor.baubles && d.baubles) { this.root.remove(d.baubles); d.baubles = undefined; }
      if (!FEATURES.decor.topStar && d.topStar) { this.root.remove(d.topStar); d.topStar = undefined; }
      if (d.snow) this.scene.add(d.snow.points);
      if (d.nebula) this.scene.add(d.nebula);
      if (d.groundGlow) this.scene.add(d.groundGlow);
      if (d.ribbon) this.root.add(d.ribbon);
      if (d.baubles) this.root.add(d.baubles);
      if (d.topStar) this.root.add(d.topStar);
    }
  }

  /** 应用主题氛围：天空渐变、指数雾、远景星场、树心内发光颜色。 */
  private applyAtmosphere(theme: XmasTheme): void {
    if (!this.scene) return;
    const atm = theme.atmosphere;

    // 天空纹理（先释放旧的）
    this.skyTexture?.dispose();
    this.skyTexture = makeSkyTexture(atm.sky);
    this.scene.background = this.skyTexture;
    this.scene.fog = new THREE.FogExp2(atm.fogColor, atm.fogDensity);

    // 远景星场（先移除旧的）
    if (this.starfield) {
      this.scene.remove(this.starfield.group);
      this.starfield.group.traverse((o) => {
        if (o instanceof THREE.Points) {
          o.geometry.dispose();
          (o.material as THREE.Material).dispose();
        }
      });
      this.starfield.glowTex.dispose();
      this.starfield = null;
    }
    this.starfield = createStarfield(atm.starColors, DEFAULT_SEED);
    this.scene.add(this.starfield.group);

    // 树心内发光：首次创建，之后只换颜色与贴图引用（星场纹理随主题重建，需同步）
    if (this.innerGlows.length === 0) {
      this.innerGlows = createInnerGlows(this.starfield.glowTex, atm.innerGlow);
    } else {
      this.innerGlows.forEach((sp) => {
        const mat = sp.material as THREE.SpriteMaterial;
        mat.color.setHex(atm.innerGlow);
        mat.map = this.starfield!.glowTex;
        mat.needsUpdate = true;
      });
    }
  }

  start(): void {
    if (this.raf || this.disposed) return;
    this.clock.start();
    this.raf = window.requestAnimationFrame(this.animate);
  }

  stop(): void {
    if (!this.raf) return;
    window.cancelAnimationFrame(this.raf);
    this.raf = 0;
  }

  /** 视觉反馈：聚拢(0) / 散开(1)。 */
  setMorph(target: 0 | 1): void {
    this.targetMorph = target;
  }

  /** 手势跟随：散开态随手掌旋转。 */
  setHandRotation(rotation: { x: number; y: number } | null): void {
    this.followHand = !!rotation;
    if (rotation) {
      this.targetRotX = rotation.x;
      this.targetRotY = rotation.y;
    }
  }

  /** 触屏拖动旋转。 */
  addDragRotation(dx: number, dy: number): void {
    this.targetRotY += dx * 0.008;
    this.targetRotX += dy * 0.005;
    this.followHand = false;
  }

  /** 切主题：更新粒子配色、氛围、装饰配色、CSS 变量、烟花配色。 */
  setTheme(theme: XmasTheme): void {
    this.theme = theme;
    this.field?.setPalette(theme.palette);
    this.fireworks?.setPalette(theme.palette);
    this.applyAtmosphere(theme);
    this.rebuildDecor();
    if (this.host) {
      Object.entries({
        '--accent': theme.accent,
        '--glow': theme.glow,
        '--xmas-bg': theme.bg,
      }).forEach(([k, v]) => this.host?.style.setProperty(k, v));
    }
  }

  /**
   * 把用户选的多张照片作为挂饰贴到树上（object URL，不落盘）。
   * 按黄金角分散在树冠不同高度/角度，避免重叠；贴近树表正面，尺寸足够清晰。
   */
  setPhotos(urls: string[]): void {
    this.clearPhotos();
    if (!urls.length || !this.scene || !this.renderer) return;
    const loader = new THREE.TextureLoader();
    const maxAniso = this.renderer.capabilities.getMaxAnisotropy();
    const h = XMAS_PARAMS.particles.height;
    const r = XMAS_PARAMS.particles.radius;
    const golden = Math.PI * (3 - Math.sqrt(5));

    urls.forEach((url, i) => {
      loader.load(url, (texture) => {
        if (this.disposed) {
          texture.dispose();
          return;
        }
        // 清晰度：sRGB + 各向异性过滤 + 线性 mipmap，避免斜视角下发糊
        texture.colorSpace = THREE.SRGBColorSpace;
        texture.anisotropy = maxAniso;
        texture.minFilter = THREE.LinearMipmapLinearFilter;
        texture.magFilter = THREE.LinearFilter;
        texture.generateMipmaps = true;
        this.photoTextures.push(texture);

        const mat = new THREE.SpriteMaterial({
          map: texture,
          transparent: true,
          opacity: 1,
          depthWrite: false,
          fog: false,
        });
        const sprite = new THREE.Sprite(mat);
        // 尺寸：随张数微调，1 张最大、多张略小但仍清晰
        const size = urls.length === 1 ? 6.2 : 5.4;
        sprite.scale.set(size, size, 1);
        // 分布：树冠中上部，高度错落；绕轴按黄金角散开，半径贴树表
        const t = urls.length === 1 ? 0.55 : (i + 1) / (urls.length + 1);
        const y = h * (0.12 + t * 0.34);
        const angle = golden * i + 0.6;
        const ring = r * (0.62 + (i % 3) * 0.1);
        sprite.position.set(Math.sin(angle) * ring, y, Math.cos(angle) * ring);
        this.photoSprites.push(sprite);
        this.root?.add(sprite);
      });
    });
  }

  /** 移除全部照片挂饰并释放纹理。 */
  private clearPhotos(): void {
    this.photoSprites.forEach((s) => {
      this.root?.remove(s);
      s.material.dispose();
    });
    this.photoSprites = [];
    this.photoTextures.forEach((t) => t.dispose());
    this.photoTextures = [];
  }

  private resize(): void {
    if (!this.host || !this.renderer || !this.camera || !this.composer) return;
    const w = this.host.clientWidth;
    const h = this.host.clientHeight;
    if (!w || !h) return;
    this.renderer.setSize(w, h, false);
    this.composer.setSize(w, h);
    this.bloomPass?.setSize(w, h);
    this.camera.aspect = w / h;
    // 按树高/树宽精确 fit：窄屏自动拉远，保证顶星与裙边完整入镜
    const vFov = THREE.MathUtils.degToRad(this.camera.fov);
    const aspect = w / h;
    const hFov = 2 * Math.atan(Math.tan(vFov / 2) * aspect);
    const treeH = XMAS_PARAMS.particles.height + XMAS_PARAMS.camera.fitHeightPad;
    const treeW = XMAS_PARAMS.particles.radius * 2 + XMAS_PARAMS.camera.fitWidthPad;
    const dH = (treeH / 2) / Math.tan(vFov / 2);
    const dW = (treeW / 2) / Math.tan(hFov / 2);
    this.camera.position.z = Math.max(XMAS_PARAMS.camera.z, dH, dW);
    this.camera.updateProjectionMatrix();
    this.fireworks?.resize(w, h, this.renderer.getPixelRatio());
  }

  private animate = (): void => {
    this.raf = window.requestAnimationFrame(this.animate);
    if (!this.composer || !this.scene || !this.camera) return;
    if (document.visibilityState !== 'visible') return;

    const dt = Math.min(this.clock.getDelta(), 0.05);
    const t = this.clock.elapsedTime;

    this.field?.update(this.targetMorph, t, dt);

    // 装饰随聚散存留
    const solid = 1 - (this.field?.morph ?? 0);
    this.decor?.setSolid(solid);
    this.decor?.update(dt, t);
    // 树心内发光同步淡出（散开时不能留一团悬空光斑）
    this.innerGlows.forEach((sp) => {
      const base = Number(sp.userData.baseOpacity ?? 0.1);
      (sp.material as THREE.SpriteMaterial).opacity = base * solid;
    });
    // 照片挂饰随聚散淡出，散开时不留悬空照片
    this.photoSprites.forEach((sp) => {
      (sp.material as THREE.SpriteMaterial).opacity = solid;
    });

    // 相机旋转：散开态跟手/跟触摸，聚拢态缓慢自转
    if (this.targetMorph === 1 && this.followHand) {
      this.rotX = approach(this.rotX, this.targetRotX, 3, dt);
      this.rotY = approach(this.rotY, this.targetRotY, 3, dt);
    } else if (this.targetMorph === 0) {
      this.rotY += 0.26 * dt;
      this.rotX *= 0.95;
    } else {
      this.rotY += 0.1 * dt;
    }
    if (this.root) {
      this.root.rotation.x = this.rotX;
      this.root.rotation.y = this.rotY;
    }

    // 烟花
    if (FEATURES.fireworks && t - this.lastFireworkAt > XMAS_PARAMS.fireworksIntervalMs / 1000) {
      this.lastFireworkAt = t;
      this.fireworks?.launch();
    }
    this.fireworks?.update(dt);

    // 相机轻微呼吸
    this.camera.position.x = Math.sin(t * 0.17) * 0.7;
    this.camera.position.y = 2 + Math.sin(t * 0.23) * 0.38;

    // 经辉光管线渲染（而非直接 renderer.render）
    this.composer.render();
  };

  dispose(): void {
    this.stop();
    this.disposed = true;
    this.resizeObserver?.disconnect();
    this.resizeObserver = null;
    if (this.host) {
      Object.keys({ '--accent': 1, '--glow': 1, '--xmas-bg': 1 })
        .forEach((k) => this.host?.style.removeProperty(k));
    }
    this.clearPhotos();
    this.field?.dispose();
    this.decor?.dispose();
    this.fireworks?.clear();

    // 氛围层释放
    this.skyTexture?.dispose();
    this.skyTexture = null;
    this.envTexture?.dispose();
    this.envTexture = null;
    if (this.scene) this.scene.environment = null;
    if (this.starfield) {
      this.starfield.glowTex.dispose();
      this.starfield = null;
    }
    this.innerGlows.forEach((sp) => (sp.material as THREE.Material).dispose());
    this.innerGlows = [];

    // 后期管线释放
    this.bloomPass?.dispose();
    this.composer?.dispose();
    this.bloomPass = null;
    this.composer = null;

    this.renderer?.dispose();
    this.field = null;
    this.decor = null;
    this.fireworks = null;
    this.renderer = null;
    this.scene = null;
    this.camera = null;
    this.root = null;
    this.host = null;
  }
}
