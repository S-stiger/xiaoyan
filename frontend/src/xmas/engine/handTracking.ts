/**
 * 手势识别：摄像头 + MediaPipe HandLandmarker 封装（F3）
 *
 * - 识别库动态 import，GPU delegate 失败回退 CPU
 * - wasm 与模型走本地资源（public/xmas-assets/），不走 CDN
 * - 摄像头画面仅本地处理，不上传、不落盘
 */
import { classifyGesture, handToRotation } from '../domain/gesture';
import type { GestureFeatures, Landmark } from '../domain/types';

const BASE = `${import.meta.env.BASE_URL}xmas-assets`;

export interface HandTrackingResult {
  landmarks: Landmark[] | null;
  features: GestureFeatures | null;
  rotation: { x: number; y: number } | null;
}

export interface HandTrackingCallbacks {
  onFrame(result: HandTrackingResult): void;
  /** 摄像头彻底失败（授权拒绝/不支持），画面不可用 */
  onError(message: string): void;
  /** 摄像头已就绪、画面可显示；与手势识别是否成功解耦 */
  onCameraReady?(): void;
  /** 手势识别（wasm/模型）失败，但摄像头画面仍可观看 */
  onGestureError?(message: string): void;
}

/**
 * 手势追踪器。start() 成功后持续回调 onFrame；stop() 彻底释放摄像头与推理器。
 */
export class HandTracking {
  /** 推理专用 video：始终独立、不插入 DOM，绝不受页面 v-show/display:none 影响解码。 */
  private video: HTMLVideoElement | null = null;
  /** 画中画显示专用 video：与 stream 共享同一摄像头流，只显示不参与推理。 */
  private previewVideo: HTMLVideoElement | null = null;
  private stream: MediaStream | null = null;
  private landmarker: { detectForVideo(video: HTMLVideoElement, ts: number): { landmarks: Landmark[][] }; close(): void } | null = null;
  private raf = 0;
  private lastVideoTime = -1;
  private stopped = true;
  /** 摄像头是否就绪（与手势识别解耦） */
  private cameraStarted = false;
  private callbacks: HandTrackingCallbacks;

  constructor(callbacks: HandTrackingCallbacks) {
    this.callbacks = callbacks;
  }

  get active(): boolean {
    return !this.stopped;
  }

  /** 摄像头是否就绪（画面可用），与手势识别是否成功无关。 */
  get cameraReady(): boolean {
    return this.cameraStarted;
  }

  /**
   * 绑定画中画显示 video。可在 start 前或成功后调用；若流已就绪则立即接上并播放。
   * 注意：它只用于显示，推理始终走独立的内部 video，避免 display:none 暂停解码。
   */
  attachPreview(video: HTMLVideoElement | null): void {
    this.previewVideo = video;
    if (video && this.stream) {
      video.playsInline = true;
      video.muted = true;
      video.srcObject = this.stream;
      void video.play().catch(() => { /* 自动播放被拦截时静默，不影响推理 */ });
    }
  }

  /**
   * 启动摄像头 + 手势识别。返回「摄像头是否就绪」，与手势识别结果解耦：
   * 只要摄像头授权成功就返回 true、画面可用；MediaPipe 加载失败只回调 onGestureError，
   * 不拖垮摄像头状态。这样授权成功后「显示画面」立即生效，不会被识别库的加载结果卡住。
   */
  async start(): Promise<boolean> {
    this.stopped = false;
    // 1. 摄像头：失败才算整体失败
    try {
      if (!navigator.mediaDevices?.getUserMedia) {
        throw new Error('当前环境不支持摄像头');
      }
      this.stream = await navigator.mediaDevices.getUserMedia({
        video: { facingMode: 'user', width: { ideal: 640 }, height: { ideal: 480 } },
        audio: false,
      });
      // 推理 video 独立创建、不插 DOM：即使页面画中画隐藏也能持续解码
      this.video = document.createElement('video');
      this.video.playsInline = true;
      this.video.muted = true;
      this.video.autoplay = true;
      this.video.srcObject = this.stream;
      await this.video.play();
      // 若页面已绑定画中画 video，立即共享流显示
      this.attachPreview(this.previewVideo);
      this.cameraStarted = true;
      this.callbacks.onCameraReady?.();
    } catch (err) {
      const msg = err instanceof Error ? err.message : '摄像头启动失败';
      this.callbacks.onError(msg);
      this.stop();
      return false;
    }

    // 2. 手势识别：失败不影响摄像头画面可用性
    try {
      const vision = await import('@mediapipe/tasks-vision');
      const fileset = await vision.FilesetResolver.forVisionTasks(`${BASE}/wasm`);
      const modelPath = `${BASE}/models/hand_landmarker.task`;
      try {
        this.landmarker = await vision.HandLandmarker.createFromOptions(fileset, {
          baseOptions: { modelAssetPath: modelPath, delegate: 'GPU' },
          runningMode: 'VIDEO',
          numHands: 1,
        });
      } catch {
        // GPU 失败回退 CPU
        this.landmarker = await vision.HandLandmarker.createFromOptions(fileset, {
          baseOptions: { modelAssetPath: modelPath, delegate: 'CPU' },
          runningMode: 'VIDEO',
          numHands: 1,
        });
      }
      this.lastVideoTime = -1;
      this.loop();
    } catch (err) {
      const msg = err instanceof Error ? err.message : '手势识别加载失败';
      // 不 stop 摄像头：画面仍可用，仅手势不可用
      this.callbacks.onGestureError?.(msg);
    }
    return true;
  }

  private loop = (): void => {
    if (this.stopped) return;
    this.raf = window.requestAnimationFrame(this.loop);
    if (!this.video || !this.landmarker || this.video.readyState < 2) return;
    if (this.video.currentTime === this.lastVideoTime) return;
    this.lastVideoTime = this.video.currentTime;
    try {
      const result = this.landmarker.detectForVideo(this.video, performance.now());
      const lm = result.landmarks?.[0] ?? null;
      this.callbacks.onFrame({
        landmarks: lm,
        features: lm ? classifyGesture(lm) : null,
        rotation: lm ? handToRotation(lm) : null,
      });
    } catch {
      // 单帧推理失败不中断整体，下一帧继续
    }
  };

  stop(): void {
    this.stopped = true;
    this.cameraStarted = false;
    if (this.raf) window.cancelAnimationFrame(this.raf);
    this.raf = 0;
    try { this.landmarker?.close(); } catch { /* ignore */ }
    this.landmarker = null;
    if (this.stream) {
      this.stream.getTracks().forEach((t) => t.stop());
      this.stream = null;
    }
    if (this.video) {
      this.video.pause();
      this.video.srcObject = null;
      this.video = null;
    }
    if (this.previewVideo) {
      this.previewVideo.pause();
      this.previewVideo.srcObject = null;
      this.previewVideo = null;
    }
  }
}
