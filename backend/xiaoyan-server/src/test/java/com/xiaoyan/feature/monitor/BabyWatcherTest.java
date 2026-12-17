package com.xiaoyan.feature.monitor;

import com.xiaoyan.feature.monitor.service.BabyActivity;
import com.xiaoyan.feature.monitor.service.MotionAnalyzer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 婴儿看护纯逻辑单测：ROI 扩展、帧差判定、状态机；不依赖 ONNX 模型与 Spring 容器。 */
class BabyWatcherTest {

    private static final int GRAY_W = 48;
    private static final int GRAY_H = 36;

    // ---------------- ROI 扩展 ----------------

    @Test
    void roiExpandsDownAndClampsToCanvas() {
        BabyActivity.Box box = new BabyActivity.Box(0.4, 0.2, 0.2, 0.1);
        MotionAnalyzer.Region r = MotionAnalyzer.expandRoi(box, 100, 100, 1.2, 2.0);
        // 修正后：脸框顶 y=0.2 为 ROI 上边界，向下扩 2 倍框高=0.2；
        // 中心 x=0.5、宽 0.24 → x:[38,62] y:[20,40]（真正覆盖脸下方被子区域）
        assertEquals(38, r.x0);
        assertEquals(62, r.x1);
        assertEquals(20, r.y0);
        assertEquals(40, r.y1);
    }

    @Test
    void roiStartsAtFaceTopNotAbove() {
        // 回归：原来以脸框中心对称扩展，ROI 上边界跑到脸上方、下边界只到脸下方半格，
        // 漏掉被子起伏。现在上边界必须正好是脸框顶部。
        BabyActivity.Box box = new BabyActivity.Box(0.3, 0.3, 0.2, 0.1);
        MotionAnalyzer.Region r = MotionAnalyzer.expandRoi(box, 100, 100, 1.0, 3.0);
        assertEquals(30, r.y0, "ROI 上边界应为脸框顶部");
        assertEquals(60, r.y1, "ROI 应向下覆盖 3 倍框高");
    }

    @Test
    void roiNeverExceedsCanvas() {
        BabyActivity.Box box = new BabyActivity.Box(0.9, 0.9, 0.2, 0.3);
        MotionAnalyzer.Region r = MotionAnalyzer.expandRoi(box, 100, 100, 1.2, 2.0);
        assertTrue(r.x0 >= 0 && r.y0 >= 0);
        assertTrue(r.x1 <= 100 && r.y1 <= 100);
        assertTrue(r.width() >= 1 && r.height() >= 1);
    }

    // ---------------- 帧差判定 ----------------

    @Test
    void idleFramesGiveZeroRatio() {
        int[] a = gray(0);
        int[] b = gray(0);
        double ratio = MotionAnalyzer.changedRatio(a, b,
                new BabyActivity.Box(0.25, 0.25, 0.5, 0.5),
                GRAY_W, GRAY_H, 25, 1.2, 2.0);
        assertEquals(0.0, ratio, 1e-9);
    }

    @Test
    void changedRoiPixelsRaiseRatio() {
        int[] a = gray(0);
        int[] b = gray(0);
        // 在 ROI（画面中央）内改动一批像素超过阈值
        for (int y = 15; y < 25; y++) {
            for (int x = 18; x < 30; x++) b[y * GRAY_W + x] = 100;
        }
        double ratio = MotionAnalyzer.changedRatio(a, b,
                new BabyActivity.Box(0.25, 0.25, 0.5, 0.5),
                GRAY_W, GRAY_H, 25, 1.2, 2.0);
        assertTrue(ratio > 0.05, "ROI 内大量变化应显著抬高比例，实际 " + ratio);
    }

    @Test
    void changesOutsideRoiAreIgnored() {
        int[] a = gray(0);
        int[] b = gray(0);
        // 改动画面左上角（ROI 之外，模拟窗帘/光影）
        for (int y = 0; y < 5; y++) {
            for (int x = 0; x < 5; x++) b[y * GRAY_W + x] = 255;
        }
        double ratio = MotionAnalyzer.changedRatio(a, b,
                new BabyActivity.Box(0.3, 0.3, 0.3, 0.3),
                GRAY_W, GRAY_H, 25, 1.2, 2.0);
        assertEquals(0.0, ratio, 1e-9, "ROI 外变化不应计入");
    }

    @Test
    void nullOrMismatchedFramesTreatedAsIdle() {
        int[] a = gray(0);
        assertEquals(0.0, MotionAnalyzer.changedRatio(null, a,
                new BabyActivity.Box(0.2, 0.2, 0.4, 0.4),
                GRAY_W, GRAY_H, 25, 1.2, 2.0), 1e-9);
        assertEquals(0.0, MotionAnalyzer.changedRatio(a, new int[3],
                new BabyActivity.Box(0.2, 0.2, 0.4, 0.4),
                GRAY_W, GRAY_H, 25, 1.2, 2.0), 1e-9);
    }

    // ---------------- 状态机 ----------------

    @Test
    void consecutiveActiveFramesTriggerMoving() {
        String s = "QUIET";
        long now = 1000;
        // 第 1、2 次超阈值：仍保持 QUIET（未达 activeFrames=3）
        s = MotionAnalyzer.nextState(s, 0.2, 0.08, 1, 3, 5000, now, now);
        assertEquals("QUIET", s);
        s = MotionAnalyzer.nextState(s, 0.2, 0.08, 2, 3, 5000, now, now);
        assertEquals("QUIET", s);
        // 第 3 次达到阈值：MOVING
        s = MotionAnalyzer.nextState(s, 0.2, 0.08, 3, 3, 5000, now, now);
        assertEquals("MOVING", s);
    }

    @Test
    void quietAfterTimeoutReturnsQuiet() {
        long lastActive = 1000;
        String s = MotionAnalyzer.nextState("MOVING", 0.01, 0.08, 0, 3, 5000, lastActive, 5999);
        assertEquals("MOVING", s, "未到静默时长应保持 MOVING");
        s = MotionAnalyzer.nextState("MOVING", 0.01, 0.08, 0, 3, 5000, lastActive, 6000);
        assertEquals("QUIET", s, "静默达到 quietMs 应回到 QUIET");
    }

    @Test
    void belowThresholdWhileQuietStaysQuiet() {
        String s = MotionAnalyzer.nextState("QUIET", 0.01, 0.08, 0, 3, 5000, 0, 9000);
        assertEquals("QUIET", s);
    }

    @Test
    void firstQuietBabyIsQuietNeverNoBaby() {
        // 回归：状态初值是 NO_BABY，首次检测到宝宝但静止时曾返回 NO_BABY，
        // 与 hasBaby=true + 检测框自相矛盾，导致 H5「有框却显示未看到宝宝」。
        String s = MotionAnalyzer.nextState("NO_BABY", 0.01, 0.08, 0, 3, 5000, 0, 9000);
        assertEquals("QUIET", s);
    }

    @Test
    void firstActiveBabyBecomesMoving() {
        String s = MotionAnalyzer.nextState("NO_BABY", 0.2, 0.08, 3, 3, 5000, 9000, 9000);
        assertEquals("MOVING", s);
    }

    // ---------------- 高斯模糊降噪 ----------------

    @Test
    void blurSuppressesSaltPepperNoise() {
        // 孤立单点噪点经两遍 3x3（灰度流程实际用两遍）应压到帧差阈值 25 以内
        int w = 24, h = 24;
        int[] noisy = new int[w * h];
        java.util.Arrays.fill(noisy, 100);
        noisy[12 * w + 12] = 255;
        int[] blurred = MotionAnalyzer.blur3x3(MotionAnalyzer.blur3x3(noisy, w, h), w, h);
        assertTrue(blurred[12 * w + 12] - 100 <= 25,
                "孤立噪点应被压到阈值内，实际偏差 " + (blurred[12 * w + 12] - 100));
        // 大面积真实变化不会被抹掉
        int[] block = new int[w * h];
        java.util.Arrays.fill(block, 100);
        for (int y = 6; y < 18; y++) for (int x = 6; x < 18; x++) block[y * w + x] = 220;
        int[] blurredBlock = MotionAnalyzer.blur3x3(MotionAnalyzer.blur3x3(block, w, h), w, h);
        assertTrue(blurredBlock[12 * w + 12] > 200, "大块真实变化应保留");
    }

    // ---------------- 指纹：框抖动抵消 ----------------

    @Test
    void fingerprintCancelsBoxJitter() {
        // 两帧画面内容完全相同，但检测框平移了几像素。各自取指纹后应几乎一致，
        // 不能因为框抖动误判为宝宝在动。用平滑渐变模拟真实被褥/床面（低频为主）。
        int gw = 48, gh = 36;
        int[] frame = smoothField(gw, gh);
        BabyActivity.Box boxA = new BabyActivity.Box(0.2f, 0.2f, 0.4f, 0.4f);
        BabyActivity.Box boxB = new BabyActivity.Box(0.24f, 0.22f, 0.4f, 0.4f); // 抖动
        int[] fpA = MotionAnalyzer.roiFingerprint(frame, gw, gh, boxA, 20, 20, 1.2, 2.0);
        int[] fpB = MotionAnalyzer.roiFingerprint(frame, gw, gh, boxB, 20, 20, 1.2, 2.0);
        double jitterRatio = MotionAnalyzer.changedRatio(fpA, fpB, 25);
        // 关键判据：框抖动造成的比例必须低于动作阈值 0.08（否则会误报）
        assertTrue(jitterRatio < 0.08, "相同画面下框抖动不应触发动作阈值，实际 " + jitterRatio);
    }

    @Test
    void fingerprintFollowsBabyPosition() {
        // 核心场景：宝宝整体挪了位置（框跟着从 A 到 B），但宝宝自身的纹理不变。
        // 用局部纹理块模拟宝宝：两帧各在自己的框位置画同样的纹理。
        // 按各自框取指纹应认出"还是同一个宝宝"→ 比例低；
        // 若沿用上一帧的旧框去裁当前帧，裁到的是背景 → 比例高（旧做法的误报）。
        int gw = 48, gh = 36;
        BabyActivity.Box boxA = new BabyActivity.Box(0.2f, 0.2f, 0.25f, 0.25f);
        BabyActivity.Box boxB = new BabyActivity.Box(0.55f, 0.3f, 0.25f, 0.25f);
        int[] frameA = babyAt(boxA, gw, gh);   // 宝宝在 A
        int[] frameB = babyAt(boxB, gw, gh);   // 宝宝挪到 B

        int[] fpA = MotionAnalyzer.roiFingerprint(frameA, gw, gh, boxA, 20, 20, 1.2, 2.0);
        int[] fpB = MotionAnalyzer.roiFingerprint(frameB, gw, gh, boxB, 20, 20, 1.2, 2.0);
        double followRatio = MotionAnalyzer.changedRatio(fpA, fpB, 25);

        int[] wrongB = MotionAnalyzer.roiFingerprint(frameB, gw, gh, boxA, 20, 20, 1.2, 2.0); // 旧框裁新帧
        double staleRatio = MotionAnalyzer.changedRatio(fpA, wrongB, 25);

        assertTrue(followRatio < staleRatio,
                "按各自框取指纹(" + followRatio + ")应比沿用旧框(" + staleRatio + ")更能抵抗位移");
    }

    @Test
    void fingerprintDetectsRealMotionInRoi() {
        int gw = 48, gh = 36;
        int[] f1 = smoothField(gw, gh);
        int[] f2 = smoothField(gw, gh);
        // 在脸框下方被子区域制造大面积变化（ baby 翻身）
        for (int y = 14; y < 26; y++) for (int x = 12; x < 36; x++) f2[y * gw + x] = 230;
        BabyActivity.Box box = new BabyActivity.Box(0.25f, 0.2f, 0.5f, 0.3f);
        int[] fp1 = MotionAnalyzer.roiFingerprint(f1, gw, gh, box, 20, 20, 1.2, 2.0);
        int[] fp2 = MotionAnalyzer.roiFingerprint(f2, gw, gh, box, 20, 20, 1.2, 2.0);
        double ratio = MotionAnalyzer.changedRatio(fp1, fp2, 25);
        assertTrue(ratio > 0.15, "被子区域大幅变化应被检出，实际 " + ratio);
    }

    // ---------------- 衰减计数 ----------------

    @Test
    void decayCountSurvivesSingleDip() {
        // 短促动作：达标-达标-偶发不达标-达标，应累积到 2；清零式逻辑会在这里断掉
        int c = MotionAnalyzer.nextActiveCount(0, 0.2, 0.08, 2); // 1
        c = MotionAnalyzer.nextActiveCount(c, 0.2, 0.08, 2);     // 2
        assertEquals(2, c);
        c = MotionAnalyzer.nextActiveCount(c, 0.01, 0.08, 2);    // 1（衰减而非清零）
        assertEquals(1, c);
        c = MotionAnalyzer.nextActiveCount(c, 0.2, 0.08, 2);     // 2
        assertEquals(2, c);
    }

    @Test
    void decayCountCapsAtActiveFrames() {
        int c = 0;
        for (int i = 0; i < 10; i++) c = MotionAnalyzer.nextActiveCount(c, 0.3, 0.08, 2);
        assertEquals(2, c, "计数应封顶在 activeFrames");
        for (int i = 0; i < 10; i++) c = MotionAnalyzer.nextActiveCount(c, 0, 0.08, 2);
        assertEquals(0, c, "持续静止应回落到 0");
    }

    /** 平滑渐变场：模拟真实被褥/床面的低频灰度，无锯齿。 */
    private static int[] smoothField(int w, int h) {
        int[] a = new int[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                a[y * w + x] = 40 + (int) (120.0 * (x / (double) w)) + (int) (30.0 * (y / (double) h));
            }
        }
        return a;
    }

    /** 在给定框的 ROI 区域画一块固定纹理模拟宝宝，其余为暗背景。 */
    private static int[] babyAt(BabyActivity.Box box, int w, int h) {
        int[] a = new int[w * h];
        java.util.Arrays.fill(a, 30);
        MotionAnalyzer.Region r = MotionAnalyzer.expandRoi(box, w, h, 1.2, 2.0);
        for (int y = r.y0; y < r.y1; y++) {
            for (int x = r.x0; x < r.x1; x++) {
                // 固定空间纹理，保证两个位置的宝宝"长得一样"
                a[y * w + x] = 120 + ((x - r.x0) * 7 + (y - r.y0) * 5) % 60;
            }
        }
        return a;
    }

    private static int[] gray(int base) {
        int[] a = new int[GRAY_W * GRAY_H];
        java.util.Arrays.fill(a, base);
        return a;
    }
}
