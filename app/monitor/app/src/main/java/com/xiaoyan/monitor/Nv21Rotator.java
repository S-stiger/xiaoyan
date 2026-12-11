package com.xiaoyan.monitor;

/**
 * NV21 帧旋转（纯字节操作，Android 框架自带，无第三方依赖）。
 *
 * <p>摄像头 onPreviewFrame 回调的 NV21 是传感器原始方向，部分机型竖持时
 * 拍出来是横躺的。在编码 JPEG 之前旋转，让上传和本地预览都拿到正向画面；
 * 这样 H5 端不必用 CSS 旋转，婴儿检测框的归一化坐标也不会错位。</p>
 *
 * <p>NV21 布局：前 w*h 字节是 Y 平面，后 w*h/2 字节是 V/U 交错色度平面（V 在前）。</p>
 */
public final class Nv21Rotator {

    private Nv21Rotator() {}

    /**
     * 逆时针旋转 90°：输入 NV21 (w,h) → 输出 NV21 (h,w)。
     *
     * @param src 输入 NV21，长度 >= w*h*3/2
     * @param w   输入宽
     * @param h   输入高
     * @param dst 复用的输出缓冲；为 null 或容量不足时新建
     * @return 旋转后的 NV21（尺寸 h×w），可直接交给 YuvImage 编码
     */
    public static byte[] rotateCCW(byte[] src, int w, int h, byte[] dst) {
        int outW = h;
        int outH = w;
        int need = outW * outH * 3 / 2;
        if (src == null || w <= 0 || h <= 0 || src.length < w * h * 3 / 2) return null;
        if (dst == null || dst.length < need) dst = new byte[need];

        int yLen = w * h;

        // ---- Y 平面 ----
        // 逆时针：输入 (x,y) → 输出 (x'=y, y'=w-1-x)
        // 逆映射：输出 (x',y') 取自输入 (x=w-1-y', y=x')
        for (int yp = 0; yp < outH; yp++) {
            int srcX = w - 1 - yp;
            int dstRow = yp * outW;
            for (int xp = 0; xp < outW; xp++) {
                dst[dstRow + xp] = src[xp * w + srcX];
            }
        }

        // ---- VU 交错色度平面 ----
        // 色度分辨率各减半：cw=w/2, ch=h/2，旋转后 outCw=ch, outCh=cw
        int cw = w / 2;
        int ch = h / 2;
        int outCw = ch;
        int outCh = cw;
        for (int cyp = 0; cyp < outCh; cyp++) {
            int srcCx = cw - 1 - cyp;
            int dstRow = cyp * outCw;
            for (int cxp = 0; cxp < outCw; cxp++) {
                int srcCy = cxp;
                int srcIdx = yLen + (srcCy * cw + srcCx) * 2;
                int dstIdx = yLen + (dstRow + cxp) * 2;
                dst[dstIdx] = src[srcIdx];         // V
                dst[dstIdx + 1] = src[srcIdx + 1]; // U
            }
        }
        return dst;
    }

    /**
     * 顺时针旋转 90°：输入 NV21 (w,h) → 输出 NV21 (h,w)。
     * 由统一入口 rotate(..., 270, ...) 调用，一般无需直接使用。
     */
    public static byte[] rotateCW(byte[] src, int w, int h, byte[] dst) {
        int outW = h;
        int outH = w;
        int need = outW * outH * 3 / 2;
        if (src == null || w <= 0 || h <= 0 || src.length < w * h * 3 / 2) return null;
        if (dst == null || dst.length < need) dst = new byte[need];

        int yLen = w * h;

        // 顺时针：输入 (x,y) → 输出 (x'=h-1-y, y'=x)，输出尺寸 h×w
        // 逆映射：输出 (x',y') 取自输入 (x=y', y=h-1-x')
        for (int yp = 0; yp < outH; yp++) {       // yp = y' ∈ [0,w)
            int srcX = yp;                        // x = y'
            int dstRow = yp * outW;
            for (int xp = 0; xp < outW; xp++) {   // xp = x' ∈ [0,h)
                int srcY = h - 1 - xp;            // y = h-1-x'
                dst[dstRow + xp] = src[srcY * w + srcX];
            }
        }

        int cw = w / 2;
        int ch = h / 2;
        int outCw = ch;
        int outCh = cw;
        for (int cyp = 0; cyp < outCh; cyp++) {   // cyp = cy' ∈ [0,cw)
            int srcCx = cyp;                      // cx = cy'
            int dstRow = cyp * outCw;
            for (int cxp = 0; cxp < outCw; cxp++) { // cxp = cx' ∈ [0,ch)
                int srcCy = ch - 1 - cxp;         // cy = ch-1-cx'
                int srcIdx = yLen + (srcCy * cw + srcCx) * 2;
                int dstIdx = yLen + (dstRow + cxp) * 2;
                dst[dstIdx] = src[srcIdx];
                dst[dstIdx + 1] = src[srcIdx + 1];
            }
        }
        return dst;
    }

    /** 旋转 180°：宽高不变，Y 与色度平面都中心对称。 */
    public static byte[] rotate180(byte[] src, int w, int h, byte[] dst) {
        int need = w * h * 3 / 2;
        if (src == null || w <= 0 || h <= 0 || src.length < need) return null;
        if (dst == null || dst.length < need) dst = new byte[need];

        int yLen = w * h;
        for (int yp = 0; yp < h; yp++) {
            int srcRow = (h - 1 - yp) * w;
            int dstRow = yp * w;
            for (int xp = 0; xp < w; xp++) {
                dst[dstRow + xp] = src[srcRow + (w - 1 - xp)];
            }
        }

        int cw = w / 2;
        int ch = h / 2;
        for (int cy = 0; cy < ch; cy++) {
            int srcRow = (ch - 1 - cy) * cw;
            int dstRow = cy * cw;
            for (int cx = 0; cx < cw; cx++) {
                int si = yLen + (srcRow + (cw - 1 - cx)) * 2;
                int di = yLen + (dstRow + cx) * 2;
                dst[di] = src[si];
                dst[di + 1] = src[si + 1];
            }
        }
        return dst;
    }

    /**
     * 统一旋转入口。degrees 为逆时针角度，只接受 0/90/180/270（其他值按 0 处理）。
     * 0° 时直接返回 src（不复制）；其余方向返回的数组尺寸为：90/270 时 h×w，180 时 w×h。
     */
    public static byte[] rotate(byte[] src, int w, int h, int degrees, byte[] dst) {
        if (degrees == 90) return rotateCCW(src, w, h, dst);
        if (degrees == 180) return rotate180(src, w, h, dst);
        if (degrees == 270) return rotateCW(src, w, h, dst);
        return degrees == 0 ? src : null;
    }

    /** 旋转后帧的宽高：90/270 时宽高互换，0/180 时不变。 */
    public static int[] outSize(int w, int h, int degrees) {
        return (degrees == 90 || degrees == 270)
                ? new int[]{h, w}
                : new int[]{w, h};
    }
}
