package com.xiaoyan.feature.monitor.service;

import java.awt.image.BufferedImage;

/**
 * 动静判定：以检测框为锚点向下扩展成 ROI，对 ROI 内的灰度图做帧差，
 * 统计变化像素比例。被子起伏、伸腿翻身落在 ROI 内，窗帘/光影在 ROI 外，从而隔离误报。
 *
 * <p>本类只做纯计算，不依赖 ONNX，便于单元测试。</p>
 *
 * <p>判定准确性的三个关键点（12-14 修正）：
 * <ol>
 *   <li>ROI 从脸框<b>顶部向下</b>扩展覆盖身体/被子，而不是以脸框中心对称扩展（原来只覆盖脸，漏掉翻身）；</li>
 *   <li>灰度缩放后做 3x3 高斯模糊，抑制 JPEG 压缩噪点与传感器噪点（原来直接裸帧差，静止也被噪点判定为动）；</li>
 *   <li>帧差比较时对比两帧各自 ROI 的<b>结构</b>，由调用方用各自检测框提取，避免框抖动被算成画面变化。</li>
 * </ol>
 * </p>
 */
public final class MotionAnalyzer {

    private MotionAnalyzer() {}

    /** 动静判定 ROI 的像素边界（含上下左右，左闭右开）。 */
    public static final class Region {
        public final int x0, y0, x1, y1;

        public Region(int x0, int y0, int x1, int y1) {
            this.x0 = x0;
            this.y0 = y0;
            this.x1 = x1;
            this.y1 = y1;
        }

        public int width() { return x1 - x0; }
        public int height() { return y1 - y0; }
    }

    /**
     * 把检测框（归一化 0~1）扩展成 ROI。
     *
     * <p>关键修正：脸框顶部 y=box.y 作为 ROI 上边界，向下扩展 expandDown 倍框高，
     * 覆盖宝宝躺着时的身体与被子区域。伸腿/翻身时被子里看不到肢体，但床面会起伏；
     * 脸框本身几乎不变，所以 ROI 必须落在脸框<b>下方</b>才抓得到动作。
     * 水平方向以框中心对称拓宽 expandWidth 倍。全部裁剪到画面内。</p>
     */
    public static Region expandRoi(BabyActivity.Box box, int imgW, int imgH,
                                   double expandWidth, double expandDown) {
        double cx = (box.x + box.w / 2.0) * imgW;
        double top = box.y * imgH;                       // 脸框顶部
        double w = box.w * imgW * expandWidth;
        double h = box.h * imgH * expandDown;            // 从顶部向下覆盖的高度
        int x0 = clamp((int) Math.floor(cx - w / 2.0), 0, imgW);
        int x1 = clamp((int) Math.ceil(cx + w / 2.0), 0, imgW);
        int y0 = clamp((int) Math.floor(top), 0, imgH);
        int y1 = clamp((int) Math.ceil(top + h), 0, imgH);
        // 至少留 1 像素，避免空区域除零
        if (x1 <= x0) x1 = Math.min(imgW, x0 + 1);
        if (y1 <= y0) y1 = Math.min(imgH, y0 + 1);
        return new Region(x0, y0, x1, y1);
    }

    /**
     * 把图像缩成小尺寸灰度数组并做 3x3 高斯模糊（降低噪声、省算力）。
     *
     * <p>模糊是关键：摄像头在暗光下的传感器噪点与 JPEG 压缩块效应会让静止画面的像素
     * 逐帧抖动，裸帧差会把这些噪点当成"有动作"。3x3 高斯核 [1,2,1;2,4,2;1,2,1]/16
     * 足以抹平高频噪点，同时保留翻身/伸腿这种大面积灰度变化。</p>
     */
    public static int[] gray(BufferedImage image, int outW, int outH) {
        BufferedImage scaled = new BufferedImage(outW, outH, BufferedImage.TYPE_BYTE_GRAY);
        java.awt.Graphics2D g = scaled.createGraphics();
        try {
            g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION,
                    java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(image, 0, 0, outW, outH, null);
        } finally {
            g.dispose();
        }
        int[] raw = new int[outW * outH];
        for (int y = 0; y < outH; y++) {
            for (int x = 0; x < outW; x++) {
                raw[y * outW + x] = scaled.getRGB(x, y) & 0xFF;
            }
        }
        // 两遍 3x3：等效更宽的高斯核，把孤立亮点/暗点噪点压到阈值以下；
        // 翻身/伸腿是大面积灰度变化，两遍模糊后仍完整保留。
        return blur3x3(blur3x3(raw, outW, outH), outW, outH);
    }

    /** 3x3 可分离高斯模糊，边界用最近像素夹取。纯计算，便于单测。 */
    public static int[] blur3x3(int[] src, int w, int h) {
        if (src == null || src.length != w * h || w <= 0 || h <= 0) return src;
        int[] tmp = new int[src.length];
        int[] dst = new int[src.length];
        // 水平 [1,2,1]/4
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int l = src[y * w + Math.max(0, x - 1)];
                int c = src[y * w + x];
                int r = src[y * w + Math.min(w - 1, x + 1)];
                tmp[y * w + x] = (l + 2 * c + r + 2) / 4;
            }
        }
        // 垂直 [1,2,1]/4
        for (int y = 0; y < h; y++) {
            int yu = Math.max(0, y - 1);
            int yd = Math.min(h - 1, y + 1);
            for (int x = 0; x < w; x++) {
                int u = tmp[yu * w + x];
                int c = tmp[y * w + x];
                int d = tmp[yd * w + x];
                dst[y * w + x] = (u + 2 * c + d + 2) / 4;
            }
        }
        return dst;
    }

    /**
     * 提取 ROI 灰度指纹：把指定区域重新采样成固定 gridW x gridH 的灰度数组。
     *
     * <p>为什么按 ROI 各自提取：YOLO 每帧检测框会抖动几像素，若把两帧放在同一画面坐标下
     * 逐像素比较，框的位移会被误算成画面变化（宝宝明明没动却被判有动作）。
     * 调用方对 prev 用上一帧的框、对 cur 用当前帧的框分别提取指纹，比较的是
     * "各自宝宝区域内部的结构变化"，框的整体平移被抵消，只剩肢体的真实动作。</p>
     */
    public static int[] roiFingerprint(int[] gray, int grayW, int grayH, BabyActivity.Box box,
                                       int gridW, int gridH, double expandWidth, double expandDown) {
        if (gray == null || gray.length != grayW * grayH) return null;
        Region r = expandRoi(box, grayW, grayH, expandWidth, expandDown);
        int[] out = new int[gridW * gridH];
        for (int gy = 0; gy < gridH; gy++) {
            // 采样点落在 ROI 内的相对位置（中心对齐，避免正好踩边界）
            double sy = r.y0 + (gy + 0.5) * r.height() / gridH;
            for (int gx = 0; gx < gridW; gx++) {
                double sx = r.x0 + (gx + 0.5) * r.width() / gridW;
                int px = clamp((int) Math.floor(sx), 0, grayW - 1);
                int py = clamp((int) Math.floor(sy), 0, grayH - 1);
                out[gy * gridW + gx] = gray[py * grayW + px];
            }
        }
        return out;
    }

    /**
     * 计算两个 ROI 指纹的变化像素比例。任一数组为 null 或尺寸不符返回 0（首帧/异常按静止处理）。
     */
    public static double changedRatio(int[] prevFp, int[] curFp, int threshold) {
        if (prevFp == null || curFp == null || prevFp.length != curFp.length || prevFp.length == 0) {
            return 0;
        }
        int changed = 0;
        for (int i = 0; i < prevFp.length; i++) {
            if (Math.abs(prevFp[i] - curFp[i]) > threshold) changed++;
        }
        return (double) changed / prevFp.length;
    }

    /**
     * 兼容旧调用的单画面帧差：两帧共用同一检测框（两帧框相同或忽略框抖动时使用）。
     * 新链路请分别用 roiFingerprint 取两帧指纹再调 changedRatio，以免框抖动误报。
     */
    public static double changedRatio(int[] prev, int[] cur, BabyActivity.Box box,
                                      int grayW, int grayH, int threshold,
                                      double expandWidth, double expandDown) {
        int gridW = 16, gridH = 16;
        int[] a = roiFingerprint(prev, grayW, grayH, box, gridW, gridH, expandWidth, expandDown);
        int[] b = roiFingerprint(cur, grayW, grayH, box, gridW, gridH, expandWidth, expandDown);
        return changedRatio(a, b, threshold);
    }

    /**
     * 更新"有动作"累计计数。原来是单帧不达标就清零，导致翻身/伸腿这种 1 秒内的短促动作
     * 永远凑不满连续 activeFrames 次；改为达标 +1、不达标 -1 的衰减计数：
     * 偶发噪点被衰减消化，持续/密集动作能累积达标，同时封顶避免无限增长。
     */
    public static int nextActiveCount(int current, double ratio, double motionRatio, int activeFrames) {
        int c = ratio >= motionRatio ? current + 1 : current - 1;
        if (c < 0) c = 0;
        if (c > activeFrames) c = activeFrames;
        return c;
    }

    /**
     * 动静判定状态机：连续 activeFrames 次超阈值 → MOVING；静默超过 quietMs → QUIET。
     *
     * <p>只在「已检测到宝宝」时调用，所以绝不能返回 NO_BABY。状态初值是 NO_BABY，
     * 首次检测到宝宝但静止时会落到末尾分支；这里把 NO_BABY 归一成 QUIET，
     * 保证发出的 state 与 hasBaby / box 自洽，避免 H5 出现
     * 「画面里有框、右上角却显示未看到宝宝」。</p>
     */
    public static String nextState(String currentState, double ratio, double motionRatio,
                                   int activeCount, int activeFrames, long quietMs,
                                   long lastActiveAt, long now) {
        boolean over = ratio >= motionRatio;
        if (over) {
            if (activeCount >= activeFrames) return "MOVING";
            return "NO_BABY".equals(currentState) ? "QUIET" : currentState;
        }
        if ("MOVING".equals(currentState) && now - lastActiveAt >= quietMs) {
            return "QUIET";
        }
        return "NO_BABY".equals(currentState) ? "QUIET" : currentState;
    }

    private static int clamp(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
