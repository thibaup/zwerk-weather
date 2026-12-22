package com.zwerk.weather;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;

import java.util.HashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;

/**
 * Thread-safe process cache for sky backdrops (RGB_565, optional sampleSize) and shared
 * cover drawing helper used by SkyLayout and SkySceneView.
 */
final class SkyAssetCache {
    private static final Object LOCK = new Object();
    private static final HashMap<String, Bitmap> CACHE = new HashMap<>();
    private static final HashMap<String, FutureTask<Bitmap>> DECODING = new HashMap<>();

    private SkyAssetCache() { }

    static Bitmap get(Context context, String base) {
        return get(context, base, 1);
    }

    /** Starts decoding away from the UI thread, so the first frame that needs the sky finds it ready. */
    static void preload(Context context, String base, int sampleSize) {
        if (context == null) return;
        String keyBase = normalizeBase(base);
        int safeSample = Math.max(1, sampleSize);
        String cacheKey = keyBase + "@" + safeSample;
        FutureTask<Bitmap> task;
        synchronized (LOCK) {
            Bitmap cached = CACHE.get(cacheKey);
            if (cached != null && !cached.isRecycled() || DECODING.containsKey(cacheKey)) return;
            task = decodeTask(context, keyBase, safeSample, cacheKey);
        }
        new Thread(task, "sky-decode").start();
    }

    /** Returns the sky, waiting for a decode that is already running instead of starting a second one. */
    static Bitmap get(Context context, String base, int sampleSize) {
        if (context == null) return null;
        String keyBase = normalizeBase(base);
        int safeSample = Math.max(1, sampleSize);
        String cacheKey = keyBase + "@" + safeSample;
        FutureTask<Bitmap> task;
        boolean mine = false;
        synchronized (LOCK) {
            Bitmap cached = CACHE.get(cacheKey);
            if (cached != null && !cached.isRecycled()) return cached;
            task = DECODING.get(cacheKey);
            if (task == null) {
                task = decodeTask(context, keyBase, safeSample, cacheKey);
                mine = true;
            }
        }
        if (mine) task.run();
        boolean interrupted = false;
        try {
            while (true) {
                try {
                    return task.get();
                } catch (InterruptedException retry) {
                    interrupted = true;
                } catch (ExecutionException failed) {
                    return null;
                }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    /** Registers a decode. Call with {@link #LOCK} held. */
    private static FutureTask<Bitmap> decodeTask(
            Context context, String keyBase, int sampleSize, String cacheKey) {
        Context app = context.getApplicationContext();
        FutureTask<Bitmap> task = new FutureTask<>(() -> {
            try {
                return decode(app, keyBase, sampleSize, cacheKey);
            } finally {
                synchronized (LOCK) {
                    DECODING.remove(cacheKey);
                }
            }
        });
        DECODING.put(cacheKey, task);
        return task;
    }

    private static Bitmap decode(Context context, String keyBase, int safeSample, String cacheKey) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inPreferredConfig = Bitmap.Config.RGB_565;
        options.inSampleSize = safeSample;
        Bitmap decoded = null;
        try {
            decoded = BitmapFactory.decodeResource(
                    context.getResources(),
                    drawableForBase(keyBase),
                    options);
        } catch (OutOfMemoryError ignored) {
            trimMemory();
            try {
                options.inSampleSize = Math.max(2, safeSample * 2);
                decoded = BitmapFactory.decodeResource(
                        context.getResources(),
                        drawableForBase(keyBase),
                        options);
            } catch (OutOfMemoryError ignoredAgain) {
                return null;
            }
        }
        if (decoded == null) return null;
        synchronized (LOCK) {
            Bitmap existing = CACHE.get(cacheKey);
            if (existing != null && !existing.isRecycled()) return existing;
            CACHE.put(cacheKey, decoded);
            return decoded;
        }
    }

    /** Clears cached references so GC reclaims unused backdrops without recycling in-flight frames. */
    static void trimMemory() {
        synchronized (LOCK) {
            CACHE.clear();
        }
    }

    static String normalizeBase(String base) {
        if ("night".equals(base)) return "night";
        if ("rain".equals(base)) return "rain";
        if ("snow".equals(base)) return "snow";
        return "day";
    }

    private static int drawableForBase(String base) {
        if ("night".equals(base)) return R.drawable.weather_sky_night;
        if ("rain".equals(base)) return R.drawable.weather_sky_rain;
        if ("snow".equals(base)) return R.drawable.weather_sky_snow;
        return R.drawable.weather_sky_day;
    }

    static void drawCover(Canvas canvas, Bitmap bitmap, float w, float h, int alpha,
            long now, boolean drift, Rect sourceRect, RectF destinationRect, Paint paint) {
        if (bitmap == null || bitmap.isRecycled() || bitmap.getWidth() <= 0
                || bitmap.getHeight() <= 0 || w <= 0f || h <= 0f) {
            return;
        }
        float destinationRatio = w / h;
        float sourceRatio = bitmap.getWidth() / (float) bitmap.getHeight();
        if (sourceRatio > destinationRatio) {
            int sourceWidth = Math.round(bitmap.getHeight() * destinationRatio);
            int left = (bitmap.getWidth() - sourceWidth) / 2;
            sourceRect.set(left, 0, left + sourceWidth, bitmap.getHeight());
        } else {
            int sourceHeight = Math.round(bitmap.getWidth() / destinationRatio);
            int top = (bitmap.getHeight() - sourceHeight) / 2;
            sourceRect.set(0, top, bitmap.getWidth(), top + sourceHeight);
        }
        if (drift) {
            // Overscan the moving sky so its edges stay offscreen.
            float marginX = w * 0.018f;
            float marginY = h * 0.018f;
            float driftX = (float) Math.sin(now * 0.000045) * marginX * 0.70f;
            float driftY = (float) Math.sin(now * 0.000032 + 1.2) * marginY * 0.70f;
            destinationRect.set(-marginX + driftX, -marginY + driftY,
                    w + marginX + driftX, h + marginY + driftY);
        } else {
            destinationRect.set(0f, 0f, w, h);
        }
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setAlpha(Math.max(0, Math.min(255, alpha)));
        canvas.drawBitmap(bitmap, sourceRect, destinationRect, paint);
        paint.setAlpha(255);
    }

}
