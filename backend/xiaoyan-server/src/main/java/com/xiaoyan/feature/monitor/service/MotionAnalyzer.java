package com.xiaoyan.feature.monitor.service;

import java.awt.image.BufferedImage;

/**
 * 动静判定：以检测框为锚点向下扩展成 ROI，对 ROI 内的灰度图做帧差，
 * 统计变化像素比例。被子起伏、伸腿翻身落在 ROI 内，窗帘/光影在 ROI 外，从而隔离误报。
 *
 * <p>本类只做纯计算，不依赖 ONNX，便于单元测试。</p>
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
     * 把检测框（归一化 0~1）扩展成 ROI：水平按 roiExpandWidth 拓宽、向下按 roiExpandDown 延长，
     * 且不越出画面边界。伸腿翻身时脸框几乎不变，但被子起伏在被扩展覆盖的区域内。
     */
    public static Region expandRoi(BabyActivity.Box box, int imgW, int imgH,
                                   double expandWidth, double expandDown) {
        // 归一化坐标先换算成像素，再扩展与裁剪
        double cx = (box.x + box.w / 2.0) * imgW;
        double cy = (box.y + box.h / 2.0) * imgH;
        double w = box.w * imgW * expandWidth;
        // 向下扩展：以框中心为基准，向下多覆盖 (expandDown-1) 个框高
        double h = box.h * imgH * expandDown;
        int x0 = clamp((int) Math.floor(cx - w / 2.0), 0, imgW);
        int x1 = clamp((int) Math.ceil(cx + w / 2.0), 0, imgW);
        int y0 = clamp((int) Math.floor(cy - h / 2.0), 0, imgH);
        int y1 = clamp((int) Math.ceil(cy + h / 2.0), 0, imgH);
        // 至少留 1 像素，避免空区域除零
        if (x1 <= x0) x1 = Math.min(imgW, x0 + 1);
        if (y1 <= y0) y1 = Math.min(imgH, y0 + 1);
        return new Region(x0, y0, x1, y1);
    }

    /** 把图像缩成小尺寸灰度数组（降低噪声、省算力）。 */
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
        int[] out = new int[outW * outH];
        for (int y = 0; y < outH; y++) {
            for (int x = 0; x < outW; x++) {
                out[y * outW + x] = scaled.getRGB(x, y) & 0xFF;
            }
        }
        return out;
    }

    /**
     * 计算两帧灰度图在 ROI 内的变化像素比例。任一数组为 null 或尺寸不符返回 0（首帧/异常按静止处理）。
     * grayW/grayH 是灰度图尺寸，roi 的归一化坐标需先按该尺寸换算。
     */
    public static double changedRatio(int[] prev, int[] cur, BabyActivity.Box box,
                                      int grayW, int grayH, int threshold,
                                      double expandWidth, double expandDown) {
        if (prev == null || cur == null || prev.length != grayW * grayH || cur.length != grayW * grayH) {
            return 0;
        }
        Region r = expandRoi(box, grayW, grayH, expandWidth, expandDown);
        int changed = 0;
        int total = 0;
        for (int y = r.y0; y < r.y1; y++) {
            for (int x = r.x0; x < r.x1; x++) {
                int idx = y * grayW + x;
                if (Math.abs(prev[idx] - cur[idx]) > threshold) changed++;
                total++;
            }
        }
        return total == 0 ? 0 : (double) changed / total;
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
