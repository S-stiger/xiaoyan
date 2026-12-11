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
        // 中心 (0.5,0.25)，宽 0.24、高 0.2 → x:[38,62] y:[15,35]
        assertEquals(38, r.x0);
        assertEquals(62, r.x1);
        assertEquals(15, r.y0);
        assertEquals(35, r.y1);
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

    private static int[] gray(int base) {
        int[] a = new int[GRAY_W * GRAY_H];
        java.util.Arrays.fill(a, base);
        return a;
    }
}
