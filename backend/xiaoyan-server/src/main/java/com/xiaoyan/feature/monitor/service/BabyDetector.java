package com.xiaoyan.feature.monitor.service;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;
import com.xiaoyan.feature.monitor.config.MonitorProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 婴儿检测：YOLO11n ONNX 推理封装（单类别 baby）。
 *
 * <p>JPEG → letterbox 缩放到 imgsz → RGB/归一化 → NCHW → 推理 → 置信度过滤 → NMS → 归一化框。
 * 兼容 Ultralytics 导出的两种输出布局 [1, 5, N] 与 [1, N, 5]。</p>
 *
 * <p>模型缺失 / 加载失败 / 推理异常时统一返回 null 并只记日志，绝不抛到实时链路。</p>
 */
public class BabyDetector {

    private static final Logger log = LoggerFactory.getLogger(BabyDetector.class);
    private static final float LETTERBOX_FILL = 114f;

    /** 候选框：中心 x/y、宽高（letterbox 像素）+ 置信度。 */
    private static final class Candidate {
        float cx, cy, w, h, conf;
    }

    private final MonitorProperties.Baby props;
    private final OrtEnvironment env;
    private OrtSession session;
    private volatile boolean available;

    public BabyDetector(MonitorProperties.Baby props) {
        this.props = props;
        OrtEnvironment env0 = null;
        try {
            String modelPath = props.getModelPath();
            if (modelPath == null || modelPath.trim().isEmpty() || !Files.exists(Paths.get(modelPath))) {
                log.warn("婴儿检测模型不存在：{}（忽略检测，实时观看不受影响）", modelPath);
            } else {
                env0 = OrtEnvironment.getEnvironment();
                OrtSession.SessionOptions opts = new OrtSession.SessionOptions();
                // CPU 推理；线程数交给 ONNX Runtime 自动，避免小机器争抢
                this.session = env0.createSession(modelPath, opts);
                this.available = true;
                log.info("婴儿检测模型已加载：{}", modelPath);
            }
        } catch (Throwable t) {
            log.warn("婴儿检测模型加载失败，检测功能不可用：{}", t.getMessage());
        }
        this.env = env0;
    }

    public boolean isAvailable() { return available; }

    /**
     * 检测一张 JPEG，返回置信度最高的 baby 框（归一化 0~1）；未检测到或不可用时返回 null。
     */
    public BabyActivity.Box detect(byte[] jpeg) {
        if (!available || jpeg == null || jpeg.length == 0) return null;
        try {
            BufferedImage img = ImageIO.read(new ByteArrayInputStream(jpeg));
            if (img == null || img.getWidth() <= 0 || img.getHeight() <= 0) return null;
            int imgsz = Math.max(64, props.getImgSize());
            float[] input = letterbox(img, imgsz);

            long[] shape = new long[]{1, 3, imgsz, imgsz};
            float[][] raw;
            try (OnnxTensor tensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(input), shape)) {
                Map<String, OnnxTensor> inputs = Collections.singletonMap("images", tensor);
                try (OrtSession.Result result = session.run(inputs)) {
                    Object value = result.get(0).getValue();
                    raw = toRows(value);
                }
            }
            List<Candidate> boxes = parse(raw, imgsz);
            List<Candidate> kept = nms(boxes, props.getNmsIoU());
            if (kept.isEmpty()) return null;
            Candidate best = kept.get(0);
            // letterbox 反算回原图归一化坐标
            int ow = img.getWidth(), oh = img.getHeight();
            double r = Math.min((double) imgsz / ow, (double) imgsz / oh);
            double padX = (imgsz - ow * r) / 2.0;
            double padY = (imgsz - oh * r) / 2.0;
            double x = (best.cx - best.w / 2.0 - padX) / r / ow;
            double y = (best.cy - best.h / 2.0 - padY) / r / oh;
            double w = best.w / r / ow;
            double h = best.h / r / oh;
            return new BabyActivity.Box(clamp01(x), clamp01(y), clamp01(w), clamp01(h));
        } catch (Throwable t) {
            log.warn("婴儿检测推理失败：{}", t.getMessage());
            return null;
        }
    }

    /** 把 ONNX 输出统一转成每行的 float[]。支持 [1,L,N]（float[][][]）与 [1,N,L]（float[][][] 转置在 parse 处理）。 */
    private static float[][] toRows(Object value) {
        if (value instanceof float[][][]) {
            float[][][] v = (float[][][]) value;
            return v.length > 0 ? v[0] : new float[0][];
        }
        if (value instanceof float[][]) {
            return (float[][]) value;
        }
        return new float[0][];
    }

    /**
     * 解析输出行。Ultralytics 单类别输出 L=5：cx,cy,w,h,conf。
     * rows 为 [L][N] 时按列取anchor；为 [N][L] 时按行取anchor，自动识别。
     */
    private static List<Candidate> parse(float[][] rows, int imgsz) {
        List<Candidate> out = new ArrayList<>();
        if (rows == null || rows.length == 0) return out;
        int rowsCount = rows.length;
        int colsCount = rows[0].length;
        // [1,5,N] -> float[5][N]：第一维=5、第二维是 anchor 数（通常 8400）
        // [1,N,5] -> float[N][5]：第二维=5、第一维是 anchor 数
        if (colsCount == 5 && rowsCount != 5) {
            for (int a = 0; a < rowsCount; a++) {
                out.add(candidate(rows[a][0], rows[a][1], rows[a][2], rows[a][3], maxConfRow(rows[a])));
            }
        } else {
            // [5][N]
            if (rowsCount < 5) return out;
            for (int a = 0; a < colsCount; a++) {
                out.add(candidate(rows[0][a], rows[1][a], rows[2][a], rows[3][a], maxConf(rows, a)));
            }
        }
        List<Candidate> kept = new ArrayList<>();
        for (Candidate c : out) {
            if (c != null && c.conf >= 0 && c.w > 0 && c.h > 0) kept.add(c);
        }
        return kept;
    }

    private static Candidate candidate(float cx, float cy, float w, float h, float conf) {
        Candidate c = new Candidate();
        c.cx = cx; c.cy = cy; c.w = w; c.h = h; c.conf = conf;
        return c;
    }

    /** [L][N] 布局：第 a 个 anchor 的最大类别分数（单类别即 rows[4][a]）。 */
    private static float maxConf(float[][] rows, int a) {
        float m = 0;
        for (int k = 4; k < rows.length; k++) {
            if (a < rows[k].length && rows[k][a] > m) m = rows[k][a];
        }
        return m;
    }

    /** [N][L] 布局：单行的最大类别分数。 */
    private static float maxConfRow(float[] row) {
        float m = 0;
        for (int k = 4; k < row.length; k++) {
            if (row[k] > m) m = row[k];
        }
        return m;
    }

    /** 非极大值抑制，按置信度降序保留。 */
    private List<Candidate> nms(List<Candidate> in, float iouThreshold) {
        List<Candidate> boxes = new ArrayList<>(in);
        boxes.sort(Comparator.comparingDouble(c -> -c.conf));
        List<Candidate> out = new ArrayList<>();
        for (Candidate c : boxes) {
            if (c.conf < props.getConfidence()) continue;
            boolean suppress = false;
            for (Candidate kept : out) {
                if (iou(c, kept) >= iouThreshold) { suppress = true; break; }
            }
            if (!suppress) out.add(c);
        }
        return out;
    }

    private static float iou(Candidate a, Candidate b) {
        float ax0 = a.cx - a.w / 2, ax1 = a.cx + a.w / 2;
        float ay0 = a.cy - a.h / 2, ay1 = a.cy + a.h / 2;
        float bx0 = b.cx - b.w / 2, bx1 = b.cx + b.w / 2;
        float by0 = b.cy - b.h / 2, by1 = b.cy + b.h / 2;
        float ix0 = Math.max(ax0, bx0), ix1 = Math.min(ax1, bx1);
        float iy0 = Math.max(ay0, by0), iy1 = Math.min(ay1, by1);
        float inter = Math.max(0, ix1 - ix0) * Math.max(0, iy1 - iy0);
        float areaA = a.w * a.h, areaB = b.w * b.h;
        float union = areaA + areaB - inter;
        return union <= 0 ? 0 : inter / union;
    }

    /** letterbox：等比缩放 + 居中填充 114，RGB/归一化/NCHW。 */
    private static float[] letterbox(BufferedImage src, int imgsz) {
        int ow = src.getWidth(), oh = src.getHeight();
        double r = Math.min((double) imgsz / ow, (double) imgsz / oh);
        int nw = Math.max(1, (int) Math.round(ow * r));
        int nh = Math.max(1, (int) Math.round(oh * r));
        int padX = (imgsz - nw) / 2;
        int padY = (imgsz - nh) / 2;
        BufferedImage scaled = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D g = scaled.createGraphics();
        try {
            g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION,
                    java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(src, 0, 0, nw, nh, null);
        } finally {
            g.dispose();
        }
        float[] out = new float[3 * imgsz * imgsz];
        // 先整块填 114
        java.util.Arrays.fill(out, LETTERBOX_FILL / 255f);
        int plane = imgsz * imgsz;
        for (int y = 0; y < nh; y++) {
            for (int x = 0; x < nw; x++) {
                int rgb = scaled.getRGB(x, y);
                int rr = (rgb >> 16) & 0xFF;
                int gg = (rgb >> 8) & 0xFF;
                int bb = rgb & 0xFF;
                int idx = (y + padY) * imgsz + (x + padX);
                out[idx] = rr / 255f;
                out[plane + idx] = gg / 255f;
                out[2 * plane + idx] = bb / 255f;
            }
        }
        return out;
    }

    private static double clamp01(double v) {
        return v < 0 ? 0 : (v > 1 ? 1 : v);
    }
}
