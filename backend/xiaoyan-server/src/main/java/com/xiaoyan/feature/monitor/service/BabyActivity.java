package com.xiaoyan.feature.monitor.service;

/**
 * 婴儿看护状态值对象，供 SSE activity 事件序列化。
 * 检测框坐标为归一化 0~1（相对整幅画面），便于 H5 按画面比例叠加框。
 */
public final class BabyActivity {

    /** NO_BABY：未检测到宝宝；QUIET：检测到但静止；MOVING：检测到且有动作。 */
    public final String state;
    public final boolean hasBaby;
    /** 检测框（归一化坐标），未检测到时为 null。 */
    public final Box box;
    /** 当前状态起始时间戳（毫秒）。 */
    public final long sinceMs;

    public BabyActivity(String state, boolean hasBaby, Box box, long sinceMs) {
        this.state = state;
        this.hasBaby = hasBaby;
        this.box = box;
        this.sinceMs = sinceMs;
    }

    public static final class Box {
        /** 左上角 x，归一化 0~1。 */
        public final double x;
        /** 左上角 y，归一化 0~1。 */
        public final double y;
        /** 宽度，归一化 0~1。 */
        public final double w;
        /** 高度，归一化 0~1。 */
        public final double h;

        public Box(double x, double y, double w, double h) {
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
        }
    }
}
