package com.xiaoyan.monitor;

import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.graphics.YuvImage;

import java.io.ByteArrayOutputStream;

/**
 * 把 Camera.PreviewCallback 回调的 NV21 帧编码为 JPEG 裸字节。
 * 使用 Android 框架自带的 YuvImage，不依赖任何第三方库。
 */
public final class FrameEncoder {

    /**
     * @param nv21    NV21 数据，长度应不小于 width*height*3/2
     * @param width   预览宽
     * @param height  预览高
     * @param quality JPEG 质量 1~100，建议 60~80
     * @return JPEG 字节；失败返回 null
     */
    public byte[] encodeToJpeg(byte[] nv21, int width, int height, int quality) {
        if (nv21 == null || width <= 0 || height <= 0) return null;
        if (nv21.length < width * height * 3 / 2) return null;
        try {
            YuvImage image = new YuvImage(nv21, ImageFormat.NV21, width, height, null);
            ByteArrayOutputStream bos = new ByteArrayOutputStream(width * height / 4);
            if (!image.compressToJpeg(new Rect(0, 0, width, height), quality, bos)) {
                return null;
            }
            return bos.toByteArray();
        } catch (Throwable t) {
            // 旧机上 YuvImage 偶发异常，绝不让采集线程崩溃
            return null;
        }
    }
}
