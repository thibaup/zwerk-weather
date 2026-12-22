package com.zwerk.weather;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewOutlineProvider;

/**
 * Shared animated sky view used by the day expansion sheet, settings backdrop,
 * and scene preview dialog so atmosphere, stars, and precipitation share one pipeline.
 */
final class SkySceneView extends View {
    enum Style {
        DAY_SHEET,
        PREVIEW,
        SETTINGS_BACKDROP
    }

    private final Style style;
    private final WeatherAtmosphereRenderer atmosphere;
    private final float density;
    private final boolean drawSkyBitmap;
    private final int skySampleSize;
    private final float starOpacity;
    private final float particleOpacity;
    private final int fallbackColor;
    private final SkyRenderLayer ambientLayer;
    private final AnimationPace.FrameScheduler frameScheduler = new AnimationPace.FrameScheduler(this);
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Rect sourceRect = new Rect();
    private final RectF destinationRect = new RectF();

    private SceneSpec scene;
    private final boolean allowAnimations;
    private boolean animated;
    private long animationFrameIntervalMs;
    private float skyRenderScale;
    private long frozenTime = SystemClock.uptimeMillis();
    private long thunderStarted = frozenTime;
    private Shader backdropShade;
    private int assetRevision;
    private String cachedSkyKey;
    private Bitmap cachedSkyBitmap;

    SkySceneView(Context context, Style style, SceneSpec initialScene,
            boolean animated, int fallbackColor) {
        super(context);
        this.style = style == null ? Style.PREVIEW : style;
        this.scene = initialScene == null ? sceneForKey("day", true) : initialScene;
        this.allowAnimations = animated;
        this.animated = animated && ValueAnimator.areAnimatorsEnabled();
        this.fallbackColor = fallbackColor;
        this.density = Math.max(1f, getResources().getDisplayMetrics().density);
        this.animationFrameIntervalMs = AnimationPace.frameIntervalMs(context);
        this.skyRenderScale = new WeatherPreferences(context).skyRenderScale();
        this.atmosphere = new WeatherAtmosphereRenderer(density);
        this.atmosphere.setOnTexturesReady(() -> {
            assetRevision++;
            postInvalidate();
        });

        switch (this.style) {
            case DAY_SHEET -> {
                ambientLayer = new SkyRenderLayer("ZwerkSheetSky");
                ambientLayer.setAlpha(0.58f);
                ambientLayer.setBlurRadiusPx(WeatherVisualEffectsActivity.backgroundBlurRadius(
                        density, ForecastDaySheet.BACKDROP_BLUR_DEPTH));
                drawSkyBitmap = false;
                skySampleSize = 1;
                starOpacity = 0.88f;
                particleOpacity = 0.64f;
                setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            }
            case PREVIEW -> {
                ambientLayer = new SkyRenderLayer("ZwerkPreviewSky");
                drawSkyBitmap = true;
                skySampleSize = 2;
                starOpacity = 1f;
                particleOpacity = 1f;
                setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
                setOutlineProvider(new ViewOutlineProvider() {
                    @Override
                    public void getOutline(View view, Outline outline) {
                        outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), density * 22f);
                    }
                });
                setClipToOutline(true);
            }
            default -> {
                ambientLayer = new SkyRenderLayer("ZwerkSettingsSky");
                drawSkyBitmap = true;
                skySampleSize = 1;
                starOpacity = 1f;
                particleOpacity = 1f;
                setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            }
        }
    }

    static SceneSpec sceneForKey(String key, boolean daytime) {
        String normalized = key == null ? "day" : key;
        String effect = "day".equals(normalized) || "night".equals(normalized) ? "none" : normalized;
        String base;
        if ("night".equals(normalized)) {
            base = "night";
        } else if ("snow".equals(normalized)) {
            base = "snow";
        } else if ("rain".equals(normalized) || "thunder".equals(normalized)
                || "fog".equals(normalized)) {
            base = daytime ? "rain" : "night";
        } else {
            base = "day";
        }
        return new SceneSpec(base, effect, daytime, normalized);
    }

    @Override
    public boolean hasOverlappingRendering() {
        return style != Style.DAY_SHEET && super.hasOverlappingRendering();
    }

    void setScene(SceneSpec next) {
        setScene(next, SystemClock.uptimeMillis());
    }

    void setScene(SceneSpec next, long now) {
        if (next == null) return;
        boolean enteringThunder = "thunder".equals(next.effect)
                && (scene == null || !"thunder".equals(scene.effect));
        scene = next;
        if (drawSkyBitmap) SkyAssetCache.preload(getContext(), next.base, skySampleSize);
        if (enteringThunder) thunderStarted = now;
        invalidate();
        frameScheduler.resetPendingForIntervalChange();
        if (animated && isAttachedToWindow()) {
            frameScheduler.schedule(animationFrameIntervalMs);
        }
    }

    void setAnimationRunning(boolean running) {
        boolean next = running && allowAnimations && ValueAnimator.areAnimatorsEnabled();
        if (animated == next) {
            if (animated && isAttachedToWindow()) {
                frameScheduler.schedule(animationFrameIntervalMs);
            }
            return;
        }
        animated = next;
        if (!animated) {
            frozenTime = SystemClock.uptimeMillis();
            frameScheduler.cancel();
            invalidate();
        } else {
            thunderStarted = SystemClock.uptimeMillis();
            if (isAttachedToWindow()) {
                frameScheduler.schedule(animationFrameIntervalMs);
            }
        }
    }

    void setAnimationFrameIntervalMs(long intervalMs) {
        long clamped = Math.max(0L, intervalMs);
        if (animationFrameIntervalMs == clamped) return;
        animationFrameIntervalMs = clamped;
        frameScheduler.resetPendingForIntervalChange();
        if (animated && isAttachedToWindow()) {
            frameScheduler.schedule(animationFrameIntervalMs);
        }
    }

    void setSkyRenderScale(float scale) {
        float clamped = Math.max(0.25f, Math.min(1f, scale));
        if (Math.abs(skyRenderScale - clamped) < 0.001f) return;
        skyRenderScale = clamped;
        ambientLayer.release();
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w != oldw || h != oldh) {
            ambientLayer.release();
        }
        if (w <= 0 || h <= 0) return;
        atmosphere.onSizeChanged(w, h);
        if (style == Style.SETTINGS_BACKDROP) {
            backdropShade = new LinearGradient(0, 0, 0, h,
                    new int[]{Color.argb(34, 0, 24, 65), Color.argb(50, 3, 20, 48),
                            Color.argb(88, 3, 10, 24)},
                    new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) return;
        float w = width;
        float h = height;
        long rawNow = animated ? SystemClock.uptimeMillis() : frozenTime;
        long now = animated
                ? AnimationPace.quantizedUptimeMs(rawNow, animationFrameIntervalMs) : frozenTime;
        Bitmap resolvedSky = drawSkyBitmap ? skyBitmapFor(scene.base) : null;
        AmbientKey key = new AmbientKey(now, scene, animated, assetRevision, resolvedSky);
        ambientLayer.drawCached(canvas, width, height, skyRenderScale, key, target -> {
            if (drawSkyBitmap) {
                if (resolvedSky != null) {
                    SkyAssetCache.drawCover(target, resolvedSky, w, h, 255, now, false,
                            sourceRect, destinationRect, paint);
                } else {
                    target.drawColor(fallbackColor);
                }
                if (style == Style.PREVIEW) {
                    paint.setShader(null);
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(!scene.daytime
                            ? Color.argb(42, 0, 7, 20)
                            : Color.argb(22, 0, 26, 70));
                    target.drawRect(0, 0, w, h, paint);
                } else if (style == Style.SETTINGS_BACKDROP && backdropShade != null) {
                    paint.setShader(backdropShade);
                    paint.setStyle(Paint.Style.FILL);
                    target.drawRect(0, 0, w, h, paint);
                    paint.setShader(null);
                }
            }
            atmosphere.drawAmbientPass(target, w, h, now, scene, animated);
        });
        atmosphere.drawForegroundPass(canvas, w, h, now, scene,
                starOpacity, particleOpacity, thunderStarted, animated);

        if (animated && isAttachedToWindow()) {
            frameScheduler.schedule(animationFrameIntervalMs);
        } else {
            frameScheduler.cancel();
        }
    }

    private record AmbientKey(long now, SceneSpec scene, boolean animated, int assets, Bitmap sky) { }

    private Bitmap skyBitmapFor(String base) {
        String key = SkyAssetCache.normalizeBase(base);
        Bitmap sky = cachedSkyBitmap;
        if (!key.equals(cachedSkyKey) || sky == null || sky.isRecycled()) {
            sky = SkyAssetCache.get(getContext(), key, skySampleSize);
            cachedSkyKey = key;
            cachedSkyBitmap = sky;
        }
        return sky;
    }

    @Override
    protected void onDetachedFromWindow() {
        frameScheduler.cancel();
        ambientLayer.release();
        cachedSkyBitmap = null;
        cachedSkyKey = null;
        super.onDetachedFromWindow();
    }
}
