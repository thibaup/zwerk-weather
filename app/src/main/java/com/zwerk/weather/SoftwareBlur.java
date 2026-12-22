package com.zwerk.weather;

import android.graphics.Bitmap;

/** Reuses working buffers for the pre-Android-12 backdrop blur. */
final class SoftwareBlur {
    private int[] pixels;
    private int[] scratch;

    void apply(Bitmap bitmap, float sigmaX, float sigmaY) {
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        int count = width * height;
        if (pixels == null || pixels.length != count) {
            pixels = new int[count];
            scratch = new int[count];
        }
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
        BlurKernel.blur(pixels, scratch, width, height, sigmaX, sigmaY);
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height);
    }

    /** Copies the pixels of the last {@link #apply} into a bitmap of the same size. */
    void copyLastResultTo(Bitmap target) {
        target.setPixels(pixels, 0, target.getWidth(), 0, 0, target.getWidth(), target.getHeight());
    }

    void release() { pixels = null; scratch = null; }
}
