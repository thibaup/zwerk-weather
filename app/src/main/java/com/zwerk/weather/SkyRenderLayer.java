package com.zwerk.weather;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Build;

import androidx.annotation.RequiresApi;

/**
 * Offscreen scaled compositing helper for soft sky/cloud ambient layers while keeping
 * sharp foreground vectors and typography at native display resolution.
 */
final class SkyRenderLayer {
    interface Drawer {
        void draw(Canvas canvas);
    }

    private final String name;
    private final Paint upscalePaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private final RectF destRect = new RectF();

    private float blurRadiusPx;
    private float alpha = 1f;
    private Object renderNode;
    private Object blurEffect;
    private float cachedBlurRx = -1f;
    private float cachedBlurRy = -1f;
    private boolean nodeUsingLayer;
    private boolean platformLayerDisabled;
    private Object layerBlur;
    private boolean lastRecordedLayerBlur;
    private final SoftwareBlur softwareBlur = new SoftwareBlur();
    private Bitmap fallbackBitmap;
    private Canvas fallbackCanvas;
    private Object recordedKey;
    private boolean lastRecordedHardware;
    private int recordedFullWidth = -1;
    private int recordedFullHeight = -1;
    private int nodeWidth = -1;
    private int nodeHeight = -1;

    SkyRenderLayer(String name) {
        this.name = name == null ? "ZwerkSkyLayer" : name;
    }

    void setBlurRadiusPx(float radiusPx) {
        blurRadiusPx = Math.max(0f, radiusPx);
    }

    void setAlpha(float alpha) {
        this.alpha = Math.max(0f, Math.min(1f, alpha));
    }

    void draw(Canvas canvas, int fullWidth, int fullHeight, float renderScale, Drawer drawer) {
        if (canvas == null || drawer == null || fullWidth <= 0 || fullHeight <= 0) return;
        if (renderScale >= 0.999f && blurRadiusPx <= 0.1f && alpha >= 0.999f) {
            drawer.draw(canvas);
            return;
        }
        if (record(fullWidth, fullHeight, renderScale, canvas.isHardwareAccelerated(), drawer)
                && drawRecorded(canvas, fullWidth, fullHeight)) {
            return;
        }
        drawer.draw(canvas);
    }

    /** Like {@link #draw}, but keeps the previous recording while {@code key} stays the same. */
    void drawCached(Canvas canvas, int fullWidth, int fullHeight, float renderScale,
            Object key, Drawer drawer) {
        if (key != null && key.equals(recordedKey) && canvas != null
                && canvas.isHardwareAccelerated() == lastRecordedHardware
                && hasRecording(fullWidth, fullHeight)
                && drawRecorded(canvas, fullWidth, fullHeight)) {
            return;
        }
        recordedKey = key;
        draw(canvas, fullWidth, fullHeight, renderScale, drawer);
    }

    boolean record(int fullWidth, int fullHeight, float renderScale,
            boolean hardwareAccelerated, Drawer drawer) {
        if (drawer == null || fullWidth <= 0 || fullHeight <= 0) return false;
        int scaledW = WeatherPreferences.scaledDimension(fullWidth, renderScale);
        int scaledH = WeatherPreferences.scaledDimension(fullHeight, renderScale);
        boolean downscaled = scaledW < fullWidth || scaledH < fullHeight;

        lastRecordedLayerBlur = false;
        boolean blurred = blurRadiusPx > 0.5f;
        if (blurred && !BlurTier.effect()) {
            if (hardwareAccelerated && !platformLayerDisabled && BlurTier.layers()
                    && Build.VERSION.SDK_INT >= 29) {
                try {
                    Api29.recordBlur(this, fullWidth, fullHeight, renderScale, drawer);
                    lastRecordedHardware = true;
                    lastRecordedLayerBlur = true;
                    recordedFullWidth = fullWidth;
                    recordedFullHeight = fullHeight;
                    nodeWidth = fullWidth;
                    nodeHeight = fullHeight;
                    return true;
                } catch (Throwable ignored) {
                    platformLayerDisabled = true;
                    discardHardwareNode();
                }
            }
        } else if (hardwareAccelerated && !platformLayerDisabled && Build.VERSION.SDK_INT >= 29) {
            try {
                boolean recorded = Api29.record(
                        this, fullWidth, fullHeight, scaledW, scaledH, downscaled, drawer);
                if (recorded) {
                    lastRecordedHardware = true;
                    recordedFullWidth = fullWidth;
                    recordedFullHeight = fullHeight;
                    nodeWidth = scaledW;
                    nodeHeight = scaledH;
                    return true;
                }
            } catch (Throwable ignored) {
                platformLayerDisabled = true;
                discardHardwareNode();
            }
        }

        // A blurred sky carries no fine detail, so an eighth of the resolution is enough.
        int fbW = blurred ? Math.max(1, (fullWidth + 7) / 8) : scaledW;
        int fbH = blurred ? Math.max(1, (fullHeight + 7) / 8) : scaledH;
        boolean fallbackNeeded = fbW < fullWidth || fbH < fullHeight || alpha < 0.999f;
        if (!fallbackNeeded) return false;
        // Android 9 draws an unblurred sky faster on the GPU than through a CPU bitmap.
        if (hardwareAccelerated && !blurred && alpha >= 0.999f) return false;
        if (!ensureFallbackBitmap(fbW, fbH)) return false;

        fallbackBitmap.eraseColor(Color.TRANSPARENT);
        int saved = fallbackCanvas.save();
        try {
            fallbackCanvas.scale(fbW / (float) fullWidth, fbH / (float) fullHeight);
            drawer.draw(fallbackCanvas);
        } finally {
            fallbackCanvas.restoreToCount(saved);
        }
        if (blurred) {
            float sigma = BlurTier.sigmaForRadius(blurRadiusPx);
            softwareBlur.apply(fallbackBitmap,
                    sigma * fbW / fullWidth, sigma * fbH / fullHeight);
        }
        lastRecordedHardware = false;
        recordedFullWidth = fullWidth;
        recordedFullHeight = fullHeight;
        nodeWidth = fbW;
        nodeHeight = fbH;
        return true;
    }

    /** True while the last recording still matches this size and can be drawn again as is. */
    boolean hasRecording(int fullWidth, int fullHeight) {
        if (recordedFullWidth != fullWidth || recordedFullHeight != fullHeight) return false;
        if (!lastRecordedHardware) return fallbackBitmap != null && !fallbackBitmap.isRecycled();
        return Build.VERSION.SDK_INT >= 29 && Api29.hasRecording(this, fullWidth, fullHeight);
    }

    boolean drawRecorded(Canvas canvas, int fullWidth, int fullHeight) {
        if (canvas == null || fullWidth <= 0 || fullHeight <= 0
                || recordedFullWidth != fullWidth || recordedFullHeight != fullHeight
                || nodeWidth <= 0 || nodeHeight <= 0) {
            return false;
        }
        if (lastRecordedHardware && Build.VERSION.SDK_INT >= 29 && canvas.isHardwareAccelerated()) {
            return Api29.draw(this, canvas, fullWidth, fullHeight);
        }
        if (!lastRecordedHardware && fallbackBitmap != null && !fallbackBitmap.isRecycled()) {
            destRect.set(0f, 0f, fullWidth, fullHeight);
            upscalePaint.setAlpha(Math.round(255f * alpha));
            canvas.drawBitmap(fallbackBitmap, null, destRect, upscalePaint);
            upscalePaint.setAlpha(255);
            return true;
        }
        return false;
    }

    void release() {
        discardHardwareNode();
        nodeUsingLayer = false;
        blurEffect = null;
        cachedBlurRx = -1f;
        cachedBlurRy = -1f;
        fallbackCanvas = null;
        fallbackBitmap = null;
        softwareBlur.release();
        recordedKey = null;
        lastRecordedHardware = false;
        lastRecordedLayerBlur = false;
        recordedFullWidth = -1;
        recordedFullHeight = -1;
        nodeWidth = -1;
        nodeHeight = -1;
    }

    private void discardHardwareNode() {
        if (Build.VERSION.SDK_INT >= 29) {
            if (renderNode != null) Api29.discard(renderNode);
            if (layerBlur != null) ((LayerBlur) layerBlur).release();
        }
        layerBlur = null;
        renderNode = null;
        blurEffect = null;
        cachedBlurRx = -1f;
        cachedBlurRy = -1f;
        nodeUsingLayer = false;
    }

    private boolean ensureFallbackBitmap(int width, int height) {
        if (fallbackBitmap != null && !fallbackBitmap.isRecycled()
                && fallbackBitmap.getWidth() == width
                && fallbackBitmap.getHeight() == height
                && fallbackCanvas != null) {
            return true;
        }
        fallbackCanvas = null;
        fallbackBitmap = null;
        try {
            fallbackBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            fallbackCanvas = new Canvas(fallbackBitmap);
            return true;
        } catch (RuntimeException | OutOfMemoryError unavailable) {
            fallbackCanvas = null;
            fallbackBitmap = null;
            return false;
        }
    }

    @RequiresApi(29)
    private static final class Api29 {
        private Api29() { }

        static boolean record(SkyRenderLayer owner, int fullWidth, int fullHeight,
                int scaledW, int scaledH, boolean downscaled, Drawer drawer) {
            android.graphics.RenderNode node = owner.renderNode instanceof android.graphics.RenderNode
                    ? (android.graphics.RenderNode) owner.renderNode : null;
            if (node == null) {
                node = new android.graphics.RenderNode(owner.name);
                owner.renderNode = node;
                node.setUseCompositingLayer(downscaled, downscaled ? owner.upscalePaint : null);
                owner.nodeUsingLayer = downscaled;
            } else if (owner.nodeUsingLayer != downscaled) {
                node.setUseCompositingLayer(downscaled, downscaled ? owner.upscalePaint : null);
                owner.nodeUsingLayer = downscaled;
            }
            node.setAlpha(owner.alpha);
            if (Build.VERSION.SDK_INT >= 31 && BlurTier.effect()) {
                Api31Blur.apply(owner, node, owner.blurRadiusPx,
                        fullWidth, fullHeight, scaledW, scaledH);
            }
            node.setPosition(0, 0, scaledW, scaledH);
            android.graphics.RecordingCanvas recording = node.beginRecording(scaledW, scaledH);
            try {
                if (downscaled) {
                    recording.scale(scaledW / (float) fullWidth, scaledH / (float) fullHeight);
                }
                drawer.draw(recording);
            } finally {
                node.endRecording();
            }
            return true;
        }

        static boolean hasRecording(SkyRenderLayer owner, int fullWidth, int fullHeight) {
            if (owner.lastRecordedLayerBlur) {
                return owner.layerBlur != null
                        && ((LayerBlur) owner.layerBlur).isRecorded(fullWidth, fullHeight);
            }
            return owner.renderNode instanceof android.graphics.RenderNode
                    && ((android.graphics.RenderNode) owner.renderNode).hasDisplayList();
        }

        static void recordBlur(SkyRenderLayer owner, int fullWidth, int fullHeight,
                float renderScale, Drawer drawer) {
            LayerBlur blur = (LayerBlur) owner.layerBlur;
            if (blur == null) {
                blur = new LayerBlur(owner.name + "Blur", 1f, Math.min(0.5f, renderScale));
                owner.layerBlur = blur;
            }
            blur.setAlpha(owner.alpha);
            blur.record(fullWidth, fullHeight,
                    BlurTier.sigmaForRadius(owner.blurRadiusPx), drawer::draw);
        }

        static boolean draw(SkyRenderLayer owner, Canvas canvas, int fullWidth, int fullHeight) {
            if (owner.lastRecordedLayerBlur) {
                LayerBlur blur = (LayerBlur) owner.layerBlur;
                if (blur == null || !blur.isRecorded(fullWidth, fullHeight)) return false;
                blur.draw(canvas);
                return true;
            }
            android.graphics.RenderNode node = owner.renderNode instanceof android.graphics.RenderNode
                    ? (android.graphics.RenderNode) owner.renderNode : null;
            if (node == null || !node.hasDisplayList()
                    || node.getWidth() != owner.nodeWidth
                    || node.getHeight() != owner.nodeHeight) {
                return false;
            }
            if (owner.nodeWidth != fullWidth || owner.nodeHeight != fullHeight) {
                int saved = canvas.save();
                canvas.scale(fullWidth / (float) owner.nodeWidth,
                        fullHeight / (float) owner.nodeHeight);
                canvas.drawRenderNode(node);
                canvas.restoreToCount(saved);
            } else {
                canvas.drawRenderNode(node);
            }
            return true;
        }

        static void discard(Object node) {
            if (node instanceof android.graphics.RenderNode) {
                ((android.graphics.RenderNode) node).discardDisplayList();
            }
        }
    }

    @RequiresApi(31)
    private static final class Api31Blur {
        private Api31Blur() { }

        static void apply(SkyRenderLayer owner, android.graphics.RenderNode node,
                float blurRadiusPx, int fullWidth, int fullHeight, int scaledW, int scaledH) {
            if (blurRadiusPx <= 0.1f) {
                if (owner.blurEffect != null) {
                    node.setRenderEffect(null);
                    owner.blurEffect = null;
                    owner.cachedBlurRx = -1f;
                    owner.cachedBlurRy = -1f;
                }
                return;
            }
            float rx = Math.max(0.1f,
                    Math.round(blurRadiusPx * (scaledW / (float) fullWidth) * 2f) / 2f);
            float ry = Math.max(0.1f,
                    Math.round(blurRadiusPx * (scaledH / (float) fullHeight) * 2f) / 2f);
            android.graphics.RenderEffect effect =
                    owner.blurEffect instanceof android.graphics.RenderEffect
                            ? (android.graphics.RenderEffect) owner.blurEffect
                            : null;
            if (effect == null
                    || Math.abs(rx - owner.cachedBlurRx) >= 0.5f
                    || Math.abs(ry - owner.cachedBlurRy) >= 0.5f) {
                effect = android.graphics.RenderEffect.createBlurEffect(
                        rx, ry, android.graphics.Shader.TileMode.CLAMP);
                owner.blurEffect = effect;
                owner.cachedBlurRx = rx;
                owner.cachedBlurRy = ry;
                node.setRenderEffect(effect);
            }
        }
    }
}
