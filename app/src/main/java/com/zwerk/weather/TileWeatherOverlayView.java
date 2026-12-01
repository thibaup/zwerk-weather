package com.zwerk.weather;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Build;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.HorizontalScrollView;

import java.lang.ref.WeakReference;
import java.util.ArrayList;

/**
 * Single hardware-accelerated overlay that renders snow accumulation, side-gliding snow clumps,
 * rain wetness, water beads, and edge droplets across visible weather tiles without invalidating
 * tile Views or triggering GlassSourceScrollView re-recordings.
 */
final class TileWeatherOverlayView extends View {
    private static final int FG_COUNT = 24;

    private static final class TileEntry {
        final WeakReference<View> viewRef;
        final float cornerRadiusPx;
        final int seed;
        final TileWeatherPhysics.TileState state = new TileWeatherPhysics.TileState();
        float left;
        float top;
        float right;
        float bottom;
        float alpha;
        boolean resolved;
        boolean newlyResolved;
        boolean inViewport;
        boolean inPhysicsWindow;
        float snowExposure = 1f;
        float rainTime;
        boolean seededStatic;

        TileEntry(View view, float cornerRadiusPx, int seed) {
            this.viewRef = new WeakReference<>(view);
            this.cornerRadiusPx = cornerRadiusPx;
            this.seed = seed;
            this.rainTime = TileWeatherPhysics.hash01(seed, 3, 143) * 12f;
        }
    }

    // Forecast tiles have their own weather and allocate physics once they come into view.
    private static final class ForecastTile {
        final WeakReference<View> viewRef;
        final int seed;
        float radius;
        int mode;
        float intensity;
        boolean allowRainSplashes = true;
        TileEntry effects;

        ForecastTile(View view, int seed) {
            viewRef = new WeakReference<>(view);
            this.seed = seed;
        }
    }

    // The expanded hour has independent physics keyed to its own forecast scene.
    private static final class SelectedHourTile {
        final TileEntry entry;
        final int mode;
        final float intensity;

        SelectedHourTile(View view, float cornerRadiusPx, int mode, float intensity, int seed) {
            entry = new TileEntry(view, cornerRadiusPx, seed);
            this.mode = mode;
            this.intensity = intensity;
        }
    }

    private final ViewGroup coordinateRoot;
    private final View viewportHost;
    private final boolean foregroundParticles;
    private final float density;
    private final ArrayList<TileEntry> tiles = new ArrayList<>();
    private final ArrayList<ForecastTile> forecastTiles = new ArrayList<>();
    private SelectedHourTile selectedHourTile;
    private boolean forecastPageActive;
    private long forecastAnimationTime;
    private int nextTileSeedSeq = 1;

    private SceneSpec activeSpec = new SceneSpec("day", "none", true, "Clear");
    private int targetMode = TileWeatherPhysics.MODE_NONE;
    private float targetIntensity;
    private long thunderStarted;
    private boolean paused;
    private View transitionClipPage;
    private boolean animationRunning = true;
    private long lastFrameUptimeMs = -1L;
    private long animationFrameIntervalMs;
    private final AnimationPace.FrameScheduler frameScheduler = new AnimationPace.FrameScheduler(this);
    private boolean exposureDirty = true;
    private boolean gradualSnow;
    private int lastExposureMode = TileWeatherPhysics.MODE_NONE;

    private final float[] fgX = new float[FG_COUNT];
    private final float[] fgY = new float[FG_COUNT];
    private final float[] fgSpeed = new float[FG_COUNT];
    private final float[] fgSize = new float[FG_COUNT];
    private final float[] fgPhase = new float[FG_COUNT];
    private int lastViewportW;
    private int lastViewportH;

    // Pre-allocated Paint / Path / Shader objects (zero heap allocations in onDraw).
    private final Paint snowFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint snowCrestPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint snowShadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wetSheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wetRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dropPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fgParticlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Path snowCapPath = new Path();
    private final Path snowCrestPath = new Path();
    private final Path wetRimPath = new Path();
    private final Path clipRoundPath = new Path();
    private final Path dropPath = new Path();
    private final Path unitTeardropPath = new Path();
    private final Paint forecastFlakePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF forecastBounds = new RectF();
    private final RectF forecastClip = new RectF();

    private final RectF tempRect = new RectF();
    private final RectF cornerRect = new RectF();
    private final Matrix shaderMatrix = new Matrix();
    private final Matrix snowTextureMatrix = new Matrix();
    private final float[] tempPoint = new float[4];
    private final float[] trailX = new float[6];
    private final float[] trailY = new float[6];
    private final float[] trailHalfW = new float[6];

    private static final int SNOW_TEX_SIZE = 128;
    private static volatile Bitmap cachedSnowTexture;

    private final BitmapShader snowTextureShader;
    private final LinearGradient snowShadeShader;
    private final LinearGradient snowCrestFadeShader;
    private final LinearGradient snowShadowFadeShader;
    private final LinearGradient wetSheenShader;
    private final LinearGradient wetRimFadeShader;
    private final LinearGradient wetTrailShader;

    TileWeatherOverlayView(Context context, ViewGroup coordinateRoot, View viewportHost) {
        this(context, coordinateRoot, viewportHost, true);
    }

    TileWeatherOverlayView(Context context, ViewGroup coordinateRoot, View viewportHost,
            boolean foregroundParticles) {
        super(context);
        this.coordinateRoot = coordinateRoot;
        this.viewportHost = viewportHost;
        this.foregroundParticles = foregroundParticles;
        this.density = Math.max(1f, context.getResources().getDisplayMetrics().density);
        this.animationFrameIntervalMs = AnimationPace.frameIntervalMs(context);

        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        setVisibility(View.GONE);

        snowFillPaint.setStyle(Paint.Style.FILL);
        snowCrestPaint.setStyle(Paint.Style.STROKE);
        snowCrestPaint.setStrokeCap(Paint.Cap.ROUND);
        snowCrestPaint.setStrokeJoin(Paint.Join.ROUND);
        snowShadowPaint.setStyle(Paint.Style.FILL);

        wetSheenPaint.setStyle(Paint.Style.FILL);
        wetRimPaint.setStyle(Paint.Style.STROKE);
        wetRimPaint.setStrokeCap(Paint.Cap.ROUND);

        dropPaint.setStrokeCap(Paint.Cap.ROUND);
        fgParticlePaint.setStrokeCap(Paint.Cap.ROUND);

        snowTextureShader = new BitmapShader(
                ensureSnowTexture(), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);

        snowShadeShader = new LinearGradient(
                0f, 0f, 0f, 1f,
                new int[]{
                        Color.argb(46, 255, 255, 255),
                        Color.argb(0, 224, 240, 254),
                        Color.argb(128, 118, 162, 206)
                },
                new float[]{0f, 0.48f, 1f},
                Shader.TileMode.CLAMP);

        snowCrestFadeShader = new LinearGradient(
                0f, 0f, 1f, 0f,
                new int[]{
                        Color.argb(0, 255, 255, 255),
                        Color.argb(140, 255, 255, 255),
                        Color.argb(255, 255, 255, 255),
                        Color.argb(255, 255, 255, 255),
                        Color.argb(140, 255, 255, 255),
                        Color.argb(0, 255, 255, 255)
                },
                new float[]{0f, 0.14f, 0.28f, 0.72f, 0.86f, 1f},
                Shader.TileMode.CLAMP);

        snowShadowFadeShader = new LinearGradient(
                0f, 0f, 1f, 0f,
                new int[]{
                        Color.argb(0, 10, 32, 66),
                        Color.argb(150, 10, 32, 66),
                        Color.argb(255, 10, 32, 66),
                        Color.argb(255, 10, 32, 66),
                        Color.argb(150, 10, 32, 66),
                        Color.argb(0, 10, 32, 66)
                },
                new float[]{0f, 0.12f, 0.24f, 0.76f, 0.88f, 1f},
                Shader.TileMode.CLAMP);

        wetSheenShader = new LinearGradient(
                0f, 0f, 0f, 1f,
                new int[]{
                        Color.argb(42, 224, 243, 255),
                        Color.argb(16, 212, 236, 255),
                        Color.argb(0, 200, 228, 255)
                },
                new float[]{0f, 0.45f, 1f},
                Shader.TileMode.CLAMP);

        wetRimFadeShader = new LinearGradient(
                0f, 0f, 1f, 0f,
                new int[]{
                        Color.argb(0, 224, 244, 255),
                        Color.argb(140, 224, 244, 255),
                        Color.argb(255, 224, 244, 255),
                        Color.argb(255, 224, 244, 255),
                        Color.argb(140, 224, 244, 255),
                        Color.argb(0, 224, 244, 255)
                },
                new float[]{0f, 0.09f, 0.22f, 0.78f, 0.91f, 1f},
                Shader.TileMode.CLAMP);

        wetTrailShader = new LinearGradient(
                0f, 0f, 0f, 1f,
                new int[]{
                        Color.argb(0, 214, 240, 255),
                        Color.argb(60, 216, 242, 255),
                        Color.argb(132, 228, 246, 255)
                },
                new float[]{0f, 0.55f, 1f},
                Shader.TileMode.CLAMP);

        for (int i = 0; i < FG_COUNT; i++) {
            fgX[i] = TileWeatherPhysics.hash01(i, 1, 13);
            fgY[i] = TileWeatherPhysics.hash01(i, 2, 17);
            fgSpeed[i] = 0.72f + 0.58f * TileWeatherPhysics.hash01(i, 3, 19);
            fgSize[i] = 0.85f + 0.65f * TileWeatherPhysics.hash01(i, 4, 23);
            fgPhase[i] = TileWeatherPhysics.hash01(i, 5, 29) * 6.28318f;
        }

        unitTeardropPath.moveTo(0f, -1f);
        unitTeardropPath.cubicTo(0.42f, -0.45f, 1.05f, 0f, 0.92f, 0.42f);
        unitTeardropPath.cubicTo(0.80f, 0.98f, 0.35f, 1f, 0f, 1f);
        unitTeardropPath.cubicTo(-0.35f, 1f, -0.80f, 0.98f, -0.92f, 0.42f);
        unitTeardropPath.cubicTo(-1.05f, 0f, -0.42f, -0.45f, 0f, -1f);
        unitTeardropPath.close();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        return false;
    }

    private int nextTileSeed(View view) {
        int seq = nextTileSeedSeq++;
        int h = System.identityHashCode(view) ^ (seq * 0x9e3779b9);
        h ^= (h >>> 16);
        h *= 0x7feb352d;
        h ^= (h >>> 15);
        return h;
    }

    void registerTile(View view, float cornerRadiusPx) {
        if (view == null) return;
        for (int i = tiles.size() - 1; i >= 0; i--) {
            View existing = tiles.get(i).viewRef.get();
            if (existing == null) {
                tiles.remove(i);
            } else if (existing == view) {
                return;
            }
        }
        int seed = nextTileSeed(view);
        TileEntry entry = new TileEntry(view, Math.max(0f, cornerRadiusPx), seed);
        tiles.add(entry);
        if (targetMode != TileWeatherPhysics.MODE_NONE) {
            updateOverlayVisibility();
            if (!paused) {
                if (isActivelyAnimating()) frameScheduler.schedule(animationFrameIntervalMs);
                else invalidate();
            }
        }
    }

    void registerForecastTile(View view, float cornerRadiusPx, SceneSpec spec) {
        registerForecastTile(view, cornerRadiusPx, spec, true);
    }

    void registerForecastTile(View view, float cornerRadiusPx, SceneSpec spec,
            boolean allowRainSplashes) {
        if (view == null) return;
        int mode = spec == null ? TileWeatherPhysics.MODE_NONE : TileWeatherPhysics.modeForEffect(spec.effect);
        int index = -1;
        for (int i = forecastTiles.size() - 1; i >= 0; i--) {
            View existing = forecastTiles.get(i).viewRef.get();
            if (existing == view) {
                index = i;
                break;
            }
            if (existing == null) forecastTiles.remove(i);
        }
        if (mode == TileWeatherPhysics.MODE_NONE) {
            if (index < 0) return;
            forecastTiles.remove(index);
        } else {
            ForecastTile tile = index < 0
                    ? new ForecastTile(view, nextTileSeed(view)) : forecastTiles.get(index);
            float intensity = TileWeatherPhysics.intensityForSpec(spec);
            float radius = Math.max(0f, cornerRadiusPx);
            if (tile.mode == mode && tile.intensity == intensity && tile.radius == radius
                    && tile.allowRainSplashes == allowRainSplashes) {
                return;
            }
            if (tile.mode != mode || tile.radius != radius
                    || tile.allowRainSplashes != allowRainSplashes) {
                tile.effects = null;
            }
            tile.mode = mode;
            tile.radius = radius;
            tile.intensity = intensity;
            tile.allowRainSplashes = allowRainSplashes;
            if (index < 0) forecastTiles.add(tile);
        }
        if (forecastPageActive) {
            updateOverlayVisibility();
            if (!paused) invalidate();
        }
    }

    void registerSelectedHourTile(View view, float cornerRadiusPx, SceneSpec spec) {
        if (view == null) return;
        int mode = spec == null ? TileWeatherPhysics.MODE_NONE : TileWeatherPhysics.modeForEffect(spec.effect);
        if (mode == TileWeatherPhysics.MODE_NONE && selectedHourTile == null) return;
        selectedHourTile = mode == TileWeatherPhysics.MODE_NONE ? null : new SelectedHourTile(
                view, Math.max(0f, cornerRadiusPx), mode,
                TileWeatherPhysics.intensityForSpec(spec), nextTileSeed(view));
        if (forecastPageActive) {
            updateOverlayVisibility();
            if (!paused) invalidate();
        }
    }

    void setForecastPageActive(boolean active) {
        if (forecastPageActive == active) return;
        forecastPageActive = active;
        updateOverlayVisibility();
        if (!paused) invalidate();
    }

    void unregisterSubtree(View root) {
        if (root == null) return;
        for (int i = tiles.size() - 1; i >= 0; i--) {
            View view = tiles.get(i).viewRef.get();
            if (view == null || view == root || isDescendantOf(view, root)) {
                tiles.remove(i);
            }
        }
        boolean changed = false;
        for (int i = forecastTiles.size() - 1; i >= 0; i--) {
            View view = forecastTiles.get(i).viewRef.get();
            if (view == null || view == root || isDescendantOf(view, root)) {
                forecastTiles.remove(i);
                changed = true;
            }
        }
        if (selectedHourTile != null) {
            View view = selectedHourTile.entry.viewRef.get();
            if (view == null || view == root || isDescendantOf(view, root)) {
                selectedHourTile = null;
                changed = true;
            }
        }
        if (changed) {
            updateOverlayVisibility();
            if (!paused) invalidate();
        }
    }

    void clearTiles() {
        tiles.clear();
        forecastTiles.clear();
        selectedHourTile = null;
        updateOverlayVisibility();
    }

    void setGradualSnow(boolean gradual) {
        gradualSnow = gradual;
    }

    void setScene(SceneSpec spec, long thunderStarted) {
        if (spec == null) spec = new SceneSpec("day", "none", true, "Clear");
        this.activeSpec = spec;
        this.thunderStarted = thunderStarted;
        int nextMode = TileWeatherPhysics.modeForEffect(spec.effect);
        float nextIntensity = TileWeatherPhysics.intensityForSpec(spec);
        boolean modeChanged = nextMode != targetMode;
        targetMode = nextMode;
        targetIntensity = nextIntensity;

        if (modeChanged) {
            for (int i = 0; i < tiles.size(); i++) {
                tiles.get(i).seededStatic = false;
            }
            if (!isActivelyAnimating()) {
                for (int i = 0; i < tiles.size(); i++) {
                    TileWeatherPhysics.reset(tiles.get(i).state);
                }
            }
        }

        updateOverlayVisibility();
        if (!paused) {
            if (isActivelyAnimating() && (targetMode != TileWeatherPhysics.MODE_NONE
                    || hasAnyVisibleTileEffect() || hasSelectedHourWeather())) {
                lastFrameUptimeMs = -1L;
                frameScheduler.schedule(animationFrameIntervalMs);
            } else {
                frameScheduler.cancel();
                invalidate();
            }
        }
    }

    void setThunderStarted(long thunderStarted) {
        this.thunderStarted = thunderStarted;
    }

    void setTransitionClipPage(View page) {
        transitionClipPage = page;
    }

    void markExposureDirty() {
        exposureDirty = true;
        if (!paused) invalidate();
    }

    void setPaused(boolean paused) {
        if (this.paused == paused) return;
        this.paused = paused;
        lastFrameUptimeMs = -1L;
        if (paused) {
            frameScheduler.cancel();
            for (TileEntry entry : tiles) entry.resolved = false;
            setVisibility(View.INVISIBLE);
        } else {
            exposureDirty = true;
            updateOverlayVisibility();
            if (getVisibility() == View.VISIBLE) {
                if (isActivelyAnimating()) {
                    frameScheduler.schedule(animationFrameIntervalMs);
                } else {
                    invalidate();
                }
            }
        }
    }

    void setAnimationRunning(boolean running) {
        boolean allowed = running && isEnabledInPreferences();
        if (animationRunning == allowed) {
            if (!paused && isActivelyAnimating() && (targetMode != TileWeatherPhysics.MODE_NONE
                    || hasAnyVisibleTileEffect() || hasSelectedHourWeather())) {
                frameScheduler.schedule(animationFrameIntervalMs);
            }
            return;
        }
        animationRunning = allowed;
        lastFrameUptimeMs = -1L;
        updateOverlayVisibility();
        if (!paused) {
            if (isActivelyAnimating() && (targetMode != TileWeatherPhysics.MODE_NONE
                    || hasAnyVisibleTileEffect() || hasSelectedHourWeather())) {
                frameScheduler.schedule(animationFrameIntervalMs);
            } else {
                frameScheduler.cancel();
                invalidate();
            }
        }
    }

    boolean needsPageScrollSync() {
        return !paused && (hasForecastTiles() || hasSelectedHourWeather()
                || (!isActivelyAnimating() && hasAnyVisibleTileEffect()));
    }

    void setAnimationFrameIntervalMs(long intervalMs) {
        long clamped = Math.max(0L, intervalMs);
        if (animationFrameIntervalMs == clamped) return;
        animationFrameIntervalMs = clamped;
        frameScheduler.resetPendingForIntervalChange();
        if (!paused && isActivelyAnimating() && (targetMode != TileWeatherPhysics.MODE_NONE
                || hasAnyVisibleTileEffect() || hasSelectedHourWeather())) {
            frameScheduler.schedule(animationFrameIntervalMs);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        frameScheduler.cancel();
        super.onDetachedFromWindow();
    }

    void release() {
        animationRunning = false;
        paused = true;
        frameScheduler.cancel();
        tiles.clear();
        forecastTiles.clear();
        selectedHourTile = null;
        setVisibility(View.GONE);
    }

    private boolean isEnabledInPreferences() {
        Context ctx = getContext();
        if (ctx instanceof WeatherActivityFoundation) {
            return ((WeatherActivityFoundation) ctx).animationsAllowed();
        }
        return true;
    }

    private boolean isActivelyAnimating() {
        return animationRunning && !paused && isEnabledInPreferences();
    }

    private boolean hasAnyVisibleTileEffect() {
        for (int i = 0; i < tiles.size(); i++) {
            if (TileWeatherPhysics.hasVisibleEffect(tiles.get(i).state)) return true;
        }
        return false;
    }

    private boolean hasForecastTiles() {
        return forecastPageActive && !forecastTiles.isEmpty();
    }

    private void updateOverlayVisibility() {
        if (paused) {
            setVisibility(View.INVISIBLE);
            return;
        }
        boolean active = hasForecastTiles() || targetMode != TileWeatherPhysics.MODE_NONE
                || hasAnyVisibleTileEffect() || hasSelectedHourWeather();
        setVisibility(active ? View.VISIBLE : View.GONE);
    }

    private boolean hasSelectedHourWeather() {
        return forecastPageActive && selectedHourTile != null;
    }

    private void syncForegroundViewport(int visW, int visH) {
        if (visW <= 0 || visH <= 0 || (visW == lastViewportW && visH == lastViewportH)) return;
        for (int i = 0; i < FG_COUNT; i++) {
            float xf = fgX[i] <= 1.0f ? fgX[i] : (fgX[i] / Math.max(1f, lastViewportW));
            float yf = fgY[i] <= 1.0f ? fgY[i] : (fgY[i] / Math.max(1f, lastViewportH));
            fgX[i] = Math.max(0f, Math.min(1f, xf)) * visW;
            fgY[i] = Math.max(0f, Math.min(1f, yf)) * visH;
        }
        lastViewportW = visW;
        lastViewportH = visH;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int viewW = getWidth();
        int viewH = getHeight();
        if (paused || viewW <= 0 || viewH <= 0) {
            frameScheduler.cancel();
            lastFrameUptimeMs = -1L;
            return;
        }

        int visTop = viewportHost != null ? viewportHost.getScrollY() : 0;
        int visW = viewportHost != null && viewportHost.getWidth() > 0 ? viewportHost.getWidth() : viewW;
        int visH = viewportHost != null && viewportHost.getHeight() > 0 ? viewportHost.getHeight() : viewH;
        int visBottom = visTop + visH;
        if (foregroundParticles) syncForegroundViewport(visW, visH);

        boolean animating = isActivelyAnimating();
        long now = SystemClock.uptimeMillis();
        boolean stepFrame = animating;
        float dt = 0f;
        if (animating) {
            if (animationFrameIntervalMs > 0L
                    && lastFrameUptimeMs >= 0L
                    && now >= lastFrameUptimeMs
                    && (now - lastFrameUptimeMs) < animationFrameIntervalMs) {
                stepFrame = false;
            } else {
                dt = lastFrameUptimeMs < 0L ? 0.016f : (now - lastFrameUptimeMs) / 1000f;
                dt = Math.max(0.001f, Math.min(TileWeatherPhysics.MAX_DT_SECONDS, dt));
                lastFrameUptimeMs = now;
            }
        } else {
            lastFrameUptimeMs = -1L;
        }
        long visualNow = AnimationPace.quantizedUptimeMs(now, animationFrameIntervalMs);

        float lightningFlash = (targetMode == TileWeatherPhysics.MODE_THUNDER && animating)
                ? WeatherAtmosphereRenderer.lightningStrengthAt(visualNow, thunderStarted)
                : 0f;

        boolean layoutChanged = false;
        boolean anyNewlyEnteredPhysics = false;
        for (int i = tiles.size() - 1; i >= 0; i--) {
            TileEntry entry = tiles.get(i);
            View tileView = entry.viewRef.get();
            if (tileView == null) {
                tiles.remove(i);
                layoutChanged = true;
                continue;
            }
            boolean wasResolved = entry.resolved;
            boolean wasInPhysics = entry.inPhysicsWindow;
            float prevLeft = entry.left;
            float prevTop = entry.top;
            float prevRight = entry.right;
            float prevBottom = entry.bottom;
            entry.resolved = resolveTileBounds(entry, tileView, visTop, visBottom, visW);
            entry.newlyResolved = (entry.resolved && !wasResolved)
                    || (entry.inPhysicsWindow && !wasInPhysics);
            if (entry.resolved != wasResolved
                    || (entry.resolved && (Math.abs(entry.left - prevLeft) > 0.5f
                            || Math.abs(entry.top - prevTop) > 0.5f
                            || Math.abs(entry.right - prevRight) > 0.5f
                            || Math.abs(entry.bottom - prevBottom) > 0.5f))) {
                layoutChanged = true;
            }
            if (entry.newlyResolved) anyNewlyEnteredPhysics = true;
        }
        if (layoutChanged || anyNewlyEnteredPhysics) {
            exposureDirty = true;
        }

        // Compute graded exposure by counting overlapping tiles stacked directly above each tile.
        int tileCount = tiles.size();
        if (targetMode == TileWeatherPhysics.MODE_SNOW) {
            if (exposureDirty || lastExposureMode != TileWeatherPhysics.MODE_SNOW) {
                for (int i = 0; i < tileCount; i++) {
                    TileEntry entry = tiles.get(i);
                    entry.snowExposure = 1f;
                    if (!entry.resolved) continue;
                    float entryWidth = entry.right - entry.left;
                    if (entryWidth <= 0f) continue;
                    int aboveCount = 0;
                    for (int j = 0; j < tileCount; j++) {
                        if (i == j) continue;
                        TileEntry other = tiles.get(j);
                        if (!other.resolved) continue;
                        if (other.bottom <= entry.top + 8f * density) {
                            float overlap = Math.min(entry.right, other.right)
                                    - Math.max(entry.left, other.left);
                            if (overlap > entryWidth * 0.35f) {
                                aboveCount++;
                            }
                        }
                    }
                    entry.snowExposure = aboveCount == 0 ? 1.0f
                            : aboveCount == 1 ? 0.54f
                            : aboveCount == 2 ? 0.42f : 0.34f;
                }
                exposureDirty = false;
            }
            lastExposureMode = TileWeatherPhysics.MODE_SNOW;
        } else {
            lastExposureMode = targetMode;
        }

        boolean anyVisibleEffect = false;
        for (int i = 0; i < tileCount; i++) {
            TileEntry entry = tiles.get(i);
            boolean hasEffect = TileWeatherPhysics.hasVisibleEffect(entry.state);
            if (!entry.resolved) {
                if (hasEffect) anyVisibleEffect = true;
                continue;
            }
            if (targetMode != TileWeatherPhysics.MODE_NONE && !entry.inPhysicsWindow) {
                if (hasEffect) anyVisibleEffect = true;
                continue;
            }
            if (targetMode == TileWeatherPhysics.MODE_NONE && !hasEffect) {
                continue;
            }
            float wDp = (entry.right - entry.left) / density;
            float hDp = (entry.bottom - entry.top) / density;
            float rDp = entry.cornerRadiusPx / density;
            boolean needsInitialEffect = animating
                    ? entry.newlyResolved && !hasEffect
                    : !entry.seededStatic;
            boolean growSnow = gradualSnow && animating && targetMode == TileWeatherPhysics.MODE_SNOW;
            if (targetMode != TileWeatherPhysics.MODE_NONE && needsInitialEffect && !growSnow) {
                TileWeatherPhysics.seedStatic(
                        entry.state, targetMode, targetIntensity,
                        wDp, hDp, rDp, entry.seed, entry.snowExposure);
                entry.seededStatic = true;
            }
            if (stepFrame) {
                TileWeatherPhysics.stepTile(
                        entry.state, dt, targetMode, targetIntensity,
                        wDp, hDp, rDp, entry.seed, entry.snowExposure);
            }
            if (TileWeatherPhysics.hasVisibleEffect(entry.state)) anyVisibleEffect = true;
        }

        if (stepFrame && targetMode == TileWeatherPhysics.MODE_SNOW) {
            transferFallingSnowClumps(tileCount);
        }

        int clipSave = -1;
        if (transitionClipPage != null) {
            // Forecast pages span the overlay width and move horizontally during the swipe.
            float left = transitionClipPage.getX();
            clipSave = canvas.save();
            canvas.clipRect(left, visTop, left + transitionClipPage.getWidth(), visBottom);
        }
        if (foregroundParticles && animating && targetMode != TileWeatherPhysics.MODE_NONE) {
            stepAndDrawForegroundParticles(canvas, dt, visTop, visW, visH, visualNow, lightningFlash);
        }

        for (int i = 0; i < tiles.size(); i++) {
            TileEntry entry = tiles.get(i);
            if (!entry.resolved || !entry.inViewport) continue;
            if (!TileWeatherPhysics.hasVisibleEffect(entry.state)) continue;
            drawTileEffects(canvas, entry, lightningFlash);
        }
        boolean anySelectedHourEffect = drawSelectedHourTile(canvas, visTop, visBottom, visW,
                animating, dt, lightningFlash);
        boolean hasVisibleForecastTile = false;
        if (hasForecastTiles()) {
            if (stepFrame) forecastAnimationTime += Math.round(dt * 1000f);
            hasVisibleForecastTile = drawForecastTiles(canvas, visTop, visBottom, visW, animating, dt);
        }
        if (clipSave >= 0) canvas.restoreToCount(clipSave);

        boolean ambientAnimating = targetMode != TileWeatherPhysics.MODE_NONE || anyVisibleEffect;
        if (animating && isAttachedToWindow()
                && (ambientAnimating || anySelectedHourEffect || hasVisibleForecastTile)) {
            frameScheduler.schedule(animationFrameIntervalMs);
        } else {
            frameScheduler.cancel();
            lastFrameUptimeMs = -1L;
            if (!ambientAnimating && !hasForecastTiles() && !hasSelectedHourWeather()) {
                setVisibility(View.GONE);
            }
        }
    }

    private boolean drawSelectedHourTile(Canvas canvas, int visTop, int visBottom, int visW,
            boolean animating, float dt, float lightningFlash) {
        if (!hasSelectedHourWeather()) return false;
        SelectedHourTile tile = selectedHourTile;
        TileEntry entry = tile.entry;
        View view = entry.viewRef.get();
        if (view == null) {
            selectedHourTile = null;
            return false;
        }
        if (!resolveTileBounds(entry, view, visTop, visBottom, visW) || !entry.inViewport) return false;
        stepIndependentTile(entry, tile.mode, tile.intensity, animating, dt);
        int save = canvas.save();
        // The snow cap and runoff can extend beyond the card edge.
        canvas.clipRect(0, visTop, visW, visBottom);
        clipSelectedHourExpansion(canvas, view, entry.left, entry.top);
        float flash = tile.mode == TileWeatherPhysics.MODE_THUNDER ? lightningFlash : 0f;
        if (animating && isRainMode(tile.mode)) {
            drawIndependentRain(canvas, entry, tile.intensity, dt, flash);
        }
        drawTileEffects(canvas, entry, flash);
        canvas.restoreToCount(save);
        return true;
    }

    private void stepIndependentTile(TileEntry entry, int mode, float intensity,
            boolean animating, float dt) {
        float wDp = (entry.right - entry.left) / density;
        float hDp = (entry.bottom - entry.top) / density;
        float rDp = entry.cornerRadiusPx / density;
        if (!entry.seededStatic && (!animating || mode != TileWeatherPhysics.MODE_SNOW)) {
            TileWeatherPhysics.seedStatic(
                    entry.state, mode, intensity, wDp, hDp, rDp, entry.seed, 1f);
            entry.seededStatic = true;
        }
        if (animating) {
            TileWeatherPhysics.stepTile(entry.state, dt, mode, intensity,
                    wDp, hDp, rDp, entry.seed);
        }
    }

    private boolean drawForecastTiles(Canvas canvas, int visTop, int visBottom, int visW,
            boolean animating, float dt) {
        boolean visible = false;
        for (int i = 0; i < forecastTiles.size(); i++) {
            ForecastTile tile = forecastTiles.get(i);
            View view = tile.viewRef.get();
            if (view == null) {
                forecastTiles.remove(i--);
                continue;
            }
            float alpha = resolveForecastBounds(view, visTop, visBottom, visW);
            if (alpha <= 0f) continue;
            visible = true;
            drawForecastEffects(canvas, tile, view, alpha, animating, dt);
        }
        return visible;
    }

    /** Locate the tile in overlay coordinates and intersect it with its scroll viewports. */
    private float resolveForecastBounds(View tile, int visTop, int visBottom, int visW) {
        if (!tile.isAttachedToWindow() || tile.getWidth() <= 0 || tile.getHeight() <= 0) return 0f;
        float x = 0f;
        float y = 0f;
        float alpha = tile.getAlpha();
        // Leave the gutters available for snow buildup and runoff inside the scroll viewport.
        float side = 3f * density;
        forecastClip.set(-side, -8f * density, tile.getWidth() + side,
                tile.getHeight() + 13f * density);
        View child = tile;
        while (child != coordinateRoot) {
            if (child.getVisibility() != View.VISIBLE || alpha <= 0.01f) return 0f;
            if (!(child.getParent() instanceof View parent)) return 0f;
            x += child.getX() - parent.getScrollX();
            y += child.getY() - parent.getScrollY();
            alpha *= parent.getAlpha();
            if (parent instanceof WeatherOverviewRenderingActivity.ForecastExpansionHost expansion
                    && expansion.isAnimatingHeight()
                    && !forecastClip.intersect(-x, -y, parent.getWidth() - x, parent.getHeight() - y)) {
                return 0f;
            }
            if (parent instanceof HorizontalScrollView scroller) {
                boolean padded = scroller.getClipToPadding();
                float left = padded ? scroller.getPaddingLeft() : 0f;
                float top = padded ? scroller.getPaddingTop() : 0f;
                float right = scroller.getWidth() - (padded ? scroller.getPaddingRight() : 0f);
                float bottom = scroller.getHeight() - (padded ? scroller.getPaddingBottom() : 0f);
                if (!forecastClip.intersect(left - x, top - y, right - x, bottom - y)) return 0f;
            }
            child = parent;
        }
        forecastClip.offset(x, y);
        if (!forecastClip.intersect(0f, visTop, visW, visBottom)) return 0f;
        forecastBounds.set(x, y, x + tile.getWidth(), y + tile.getHeight());
        return alpha;
    }

    private void clipSelectedHourExpansion(Canvas canvas, View tile, float x, float y) {
        View child = tile;
        while (child != coordinateRoot && child.getParent() instanceof View parent) {
            x -= child.getX() - parent.getScrollX();
            y -= child.getY() - parent.getScrollY();
            if (parent instanceof WeatherOverviewRenderingActivity.ForecastExpansionHost expansion
                    && expansion.isAnimatingHeight()) {
                canvas.clipRect(x, y - 8f * density, x + parent.getWidth(), y + parent.getHeight());
            }
            child = parent;
        }
    }

    private void drawForecastEffects(Canvas canvas, ForecastTile tile, View view, float alpha,
            boolean animating, float dt) {
        if (tile.effects == null) tile.effects = new TileEntry(view, tile.radius, tile.seed);
        TileEntry entry = tile.effects;
        entry.left = forecastBounds.left;
        entry.top = forecastBounds.top;
        entry.right = forecastBounds.right;
        entry.bottom = forecastBounds.bottom;
        entry.alpha = alpha;
        stepIndependentTile(entry, tile.mode, tile.intensity, animating, dt);
        float flash = tile.mode == TileWeatherPhysics.MODE_THUNDER && animating
                ? WeatherAtmosphereRenderer.lightningStrengthAt(
                        (tile.seed & 0x7fff) + forecastAnimationTime, 0L)
                : 0f;
        int saved = canvas.save();
        canvas.clipRect(forecastClip);
        if (tile.mode == TileWeatherPhysics.MODE_SNOW) {
            drawForecastFlakes(canvas, tile, alpha);
        } else if (tile.allowRainSplashes) {
            if (animating) drawIndependentRain(canvas, entry, tile.intensity, dt, flash);
        } else {
            drawForecastRain(canvas, tile, alpha, flash);
        }
        drawTileEffects(canvas, entry, flash);
        canvas.restoreToCount(saved);
    }

    private static boolean isRainMode(int mode) {
        return mode == TileWeatherPhysics.MODE_RAIN || mode == TileWeatherPhysics.MODE_THUNDER;
    }

    /** Short incoming streaks use the same roof impacts as the Overview particle field. */
    private void drawIndependentRain(Canvas canvas, TileEntry entry, float intensity, float dt,
            float lightningFlash) {
        float width = entry.right - entry.left;
        float previous = entry.rainTime;
        entry.rainTime += dt;
        int count = Math.max(2, Math.min(7, Math.round(width / (58f * density) * intensity)));
        float radius = clampedRadius(entry);
        for (int i = 0; i < count; i++) {
            float interval = (0.52f + 0.60f * TileWeatherPhysics.hash01(entry.seed, i, 137))
                    / (0.8f + 0.35f * intensity);
            float offset = TileWeatherPhysics.hash01(entry.seed, i, 139);
            float phase = entry.rainTime / interval + offset;
            int cycle = (int) phase;
            int lastCycle = (int) (previous / interval + offset);
            if (cycle != lastCycle) {
                float u = independentRainPosition(entry.seed, i, cycle);
                TileWeatherPhysics.registerRainImpact(entry.state, u, intensity);
                continue;
            }

            float timeToHit = (1f - (phase - cycle)) * interval;
            if (timeToHit > 0.045f) continue;
            float u = independentRainPosition(entry.seed, i, cycle + 1);
            float impactX = entry.left + u * width;
            float impactY = topRimY(impactX, entry.left, entry.right, entry.top, radius);
            float variation = TileWeatherPhysics.hash01(entry.seed, i, 151);
            float length = (8f + 5f * variation) * density;
            float distance = timeToHit * (420f + 240f * variation) * density;
            float tail = distance + length;
            drawRainStreak(canvas, impactX + tail * 0.22f, impactY - tail,
                    variation, intensity, lightningFlash, entry.alpha);
        }
    }

    private static float independentRainPosition(int seed, int drop, int cycle) {
        return 0.08f + 0.84f * TileWeatherPhysics.hash01(seed, drop, cycle);
    }

    private void drawForecastFlakes(Canvas canvas, ForecastTile tile, float alpha) {
        float left = forecastBounds.left;
        float top = forecastBounds.top;
        float width = forecastBounds.width();
        float height = forecastBounds.height();
        float radius = Math.min(tile.radius, Math.min(width, height) * 0.5f);
        double seconds = forecastAnimationTime / 1000.0;
        float strength = tile.intensity * alpha;
        int save = canvas.save();
        clipRoundPath.rewind();
        clipRoundPath.addRoundRect(forecastBounds, radius, radius, Path.Direction.CW);
        canvas.clipPath(clipRoundPath);

        int count = Math.max(4, Math.min(11, Math.round(
                (3f + width * height / (density * density * 3000f)) * tile.intensity)));
        float margin = 12f * density;
        float travel = height + margin * 2f;
        float drift = Math.min(7f * density, width * 0.08f);
        forecastFlakePaint.setColor(Color.argb(Math.round(Math.min(1f, strength) * 142f), 245, 250, 255));
        for (int i = 0; i < count; i++) {
            float position = TileWeatherPhysics.hash01(tile.seed, i, 31);
            float start = TileWeatherPhysics.hash01(tile.seed, i, 79);
            float variety = TileWeatherPhysics.hash01(tile.seed, i, 107);
            float speed = (25f + variety * 24f) * density;
            float y = top - margin + (float) SkyMotionMath.positiveModulo(start * travel + speed * seconds, travel);
            float x = left + drift + position * (width - drift * 2f);
            x += (float) Math.sin(seconds * 1.4 + start * 6.283185) * drift;
            canvas.drawCircle(x, y, (0.75f + variety * 0.68f) * density, forecastFlakePaint);
        }
        canvas.restoreToCount(save);
    }

    private void drawForecastRain(Canvas canvas, ForecastTile tile, float alpha, float lightningFlash) {
        float left = forecastBounds.left;
        float top = forecastBounds.top;
        float width = forecastBounds.width();
        float height = forecastBounds.height();
        float radius = Math.min(tile.radius, Math.min(width, height) * 0.5f);
        double seconds = forecastAnimationTime / 1000.0;
        int save = canvas.save();
        clipRoundPath.rewind();
        clipRoundPath.addRoundRect(forecastBounds, radius, radius, Path.Direction.CW);
        canvas.clipPath(clipRoundPath);

        int count = Math.max(4, Math.min(12, Math.round(
                (3.5f + width * height / (density * density * 2400f)) * tile.intensity)));
        float margin = 18f * density;
        float travel = height + margin * 2f;
        float horizontalSpan = width + margin * 2f;
        float slantRatio = 0.22f;
        fgParticlePaint.setShader(null);
        fgParticlePaint.setStyle(Paint.Style.STROKE);
        for (int i = 0; i < count; i++) {
            float position = TileWeatherPhysics.hash01(tile.seed, i, 37);
            float start = TileWeatherPhysics.hash01(tile.seed, i, 73);
            float variety = TileWeatherPhysics.hash01(tile.seed, i, 109);
            float speed = (175f + variety * 115f) * density * (0.85f + 0.25f * tile.intensity);
            float y = top - margin + (float) SkyMotionMath.positiveModulo(
                    start * travel + speed * seconds, travel);
            float x = left - margin + (float) SkyMotionMath.positiveModulo(
                    position * horizontalSpan - (y - top) * slantRatio, horizontalSpan);
            float length = (8f + variety * 5f) * density;
            float opacity = Math.min(190f, 58f + 42f * tile.intensity + 75f * lightningFlash);
            fgParticlePaint.setStrokeWidth((0.80f + 0.28f * variety) * density);
            fgParticlePaint.setColor(Color.argb(Math.round(opacity * alpha), 218, 238, 255));
            canvas.drawLine(x, y, x - length * slantRatio, y + length, fgParticlePaint);
        }
        canvas.restoreToCount(save);
    }

    private void transferFallingSnowClumps(int tileCount) {
        for (int i = 0; i < tileCount; i++) {
            TileEntry upper = tiles.get(i);
            if (!upper.resolved || !upper.inPhysicsWindow) continue;
            float upperR = clampedRadius(upper);
            float sideLenDp = TileWeatherPhysics.sidePathDp(
                    (upper.bottom - upper.top) / density, upperR / density);
            TileWeatherPhysics.TileState us = upper.state;
            for (int s = 0; s < TileWeatherPhysics.MAX_SNOW_SLIDES; s++) {
                if (!us.slideActive[s] || us.slideDelivered[s]) continue;
                if (us.slideDistDp[s] <= sideLenDp) continue;
                edgePoint(us.slideDistDp[s] * density, us.slideSide[s],
                        upper.left, upper.top, upper.right, upper.bottom, upperR, tempPoint);
                float cx = tempPoint[0];
                float cy = tempPoint[1];
                for (int j = 0; j < tileCount; j++) {
                    if (i == j) continue;
                    TileEntry lower = tiles.get(j);
                    if (!lower.resolved) continue;
                    if (lower.top >= upper.bottom - 2f * density
                            && cy >= lower.top - 2f * density
                            && cy <= lower.top + 26f * density
                            && cx >= lower.left - 8f * density
                            && cx <= lower.right + 8f * density) {
                        us.slideDelivered[s] = true;
                        us.slideActive[s] = false;
                        float hitU = (cx - lower.left) / Math.max(1f, lower.right - lower.left);
                        TileWeatherPhysics.registerDroppedSnowClump(lower.state, hitU, us.slideMass[s]);
                        break;
                    }
                }
            }
        }
    }

    private boolean resolveTileBounds(TileEntry entry, View tileView, int visTop, int visBottom, int visW) {
        if (!tileView.isAttachedToWindow() || tileView.getVisibility() != View.VISIBLE
                || tileView.getWidth() <= 0 || tileView.getHeight() <= 0) {
            entry.inViewport = false;
            entry.inPhysicsWindow = false;
            return false;
        }
        float alpha = tileView.getAlpha();
        if (alpha <= 0.01f) {
            entry.inViewport = false;
            entry.inPhysicsWindow = false;
            return false;
        }
        float x = 0f;
        float y = 0f;
        View cur = tileView;
        while (cur != null && cur != coordinateRoot) {
            x += cur.getLeft() + cur.getTranslationX();
            y += cur.getTop() + cur.getTranslationY();
            ViewParent vp = cur.getParent();
            if (!(vp instanceof View)) {
                entry.inViewport = false;
                entry.inPhysicsWindow = false;
                return false;
            }
            View parent = (View) vp;
            if (parent.getVisibility() != View.VISIBLE) {
                entry.inViewport = false;
                entry.inPhysicsWindow = false;
                return false;
            }
            alpha *= parent.getAlpha();
            if (alpha <= 0.01f) {
                entry.inViewport = false;
                entry.inPhysicsWindow = false;
                return false;
            }
            x -= parent.getScrollX();
            y -= parent.getScrollY();
            cur = parent;
        }
        if (cur != coordinateRoot) {
            entry.inViewport = false;
            entry.inPhysicsWindow = false;
            return false;
        }

        entry.left = x;
        entry.top = y;
        entry.right = x + tileView.getWidth();
        entry.bottom = y + tileView.getHeight();
        entry.alpha = alpha;
        float margin = 24f * density;
        boolean horizVisible = entry.right >= -margin && entry.left <= visW + margin;
        entry.inViewport = horizVisible
                && entry.bottom >= visTop - margin
                && entry.top <= visBottom + margin;
        float physicsMargin = 220f * density;
        entry.inPhysicsWindow = horizVisible
                && entry.bottom >= visTop - physicsMargin
                && entry.top <= visBottom + physicsMargin;
        return true;
    }

    private void stepAndDrawForegroundParticles(
            Canvas canvas, float dt, int visTop, int visW, int visH, long now, float lightningFlash) {
        boolean isSnow = targetMode == TileWeatherPhysics.MODE_SNOW;
        int activeCount = isSnow
                ? Math.round(14 + 8 * Math.min(1.3f, targetIntensity))
                : Math.round(12 + 10 * Math.min(1.3f, targetIntensity));
        activeCount = Math.max(6, Math.min(FG_COUNT, activeCount));
        double seconds = now / 1000.0;

        fgParticlePaint.setShader(null);
        for (int i = 0; i < activeCount; i++) {
            float prevX = fgX[i];
            float prevY = fgY[i];
            float nextX;
            float nextY;
            if (isSnow) {
                float fallSpeed = (44f + fgSpeed[i] * 28f) * density;
                nextY = prevY + fallSpeed * dt;
                float sway = (float) Math.sin(seconds * (1.2 + (i % 5) * 0.18) + fgPhase[i])
                        * (11f * density) * dt;
                nextX = prevX + sway;
            } else {
                float fallSpeed = (420f + fgSpeed[i] * 240f) * density * (0.85f + 0.25f * targetIntensity);
                nextY = prevY + fallSpeed * dt;
                nextX = prevX - fallSpeed * 0.22f * dt;
            }

            if (nextY > visH + 16f * density || nextX < -24f * density || nextX > visW + 24f * density) {
                nextY = -8f * density - TileWeatherPhysics.hash01(i, (int) (now & 0xffff), 193) * (36f * density);
                nextX = TileWeatherPhysics.hash01(i, (int) (now & 0xffff), 197) * (visW + 40f * density) - 10f * density;
                fgX[i] = nextX;
                fgY[i] = nextY;
                continue;
            }

            float prevWorldY = visTop + prevY;
            float nextWorldY = visTop + nextY;
            boolean hitTile = false;
            if (prevY < nextY) {
                for (int t = 0; t < tiles.size(); t++) {
                    TileEntry entry = tiles.get(t);
                    if (!entry.resolved || !entry.inViewport) continue;
                    float edgeTop = entry.top;
                    if (prevWorldY <= edgeTop + 2f * density && nextWorldY >= edgeTop) {
                        float r = clampedRadius(entry);
                        float usableLeft = entry.left + r * 0.25f;
                        float usableRight = entry.right - r * 0.25f;
                        if (nextX >= usableLeft && nextX <= usableRight) {
                            if (isSnow) {
                                int mod = (i + t + (int) (now / 40L)) & 3;
                                boolean catchFlake = entry.snowExposure >= 0.85f ? mod != 3 : mod == 0;
                                if (!catchFlake) continue;
                                float u = (nextX - entry.left) / Math.max(1f, entry.right - entry.left);
                                TileWeatherPhysics.registerSnowImpact(
                                        entry.state, u, targetIntensity * entry.snowExposure);
                            } else {
                                if (((i + t + (int) (now / 40L)) & 1) != 0) continue;
                                float u = (nextX - entry.left) / Math.max(1f, entry.right - entry.left);
                                TileWeatherPhysics.registerRainImpact(entry.state, u, targetIntensity);
                            }
                            hitTile = true;
                            break;
                        }
                    }
                }
            }

            if (hitTile) {
                fgY[i] = -10f * density - TileWeatherPhysics.hash01(i, (int) (now & 0xffff), 211) * (28f * density);
                fgX[i] = TileWeatherPhysics.hash01(i, (int) (now & 0xffff), 223) * (visW + 30f * density);
                continue;
            }

            fgX[i] = nextX;
            fgY[i] = nextY;

            if (isSnow) {
                fgParticlePaint.setStyle(Paint.Style.FILL);
                fgParticlePaint.setColor(Color.argb(122, 255, 255, 255));
                canvas.drawCircle(nextX, nextWorldY, fgSize[i] * 1.45f * density, fgParticlePaint);
            } else {
                drawRainStreak(canvas, nextX, nextWorldY, fgSize[i], targetIntensity, lightningFlash, 1f);
            }
        }
    }

    private void drawRainStreak(Canvas canvas, float x, float y, float size,
            float intensity, float lightningFlash, float alpha) {
        float length = (8f + size * 5f) * density;
        fgParticlePaint.setStyle(Paint.Style.STROKE);
        fgParticlePaint.setStrokeWidth(0.95f * density);
        float opacity = Math.min(180f, 52f + 36f * intensity + 75f * lightningFlash);
        fgParticlePaint.setColor(Color.argb(Math.round(opacity * alpha), 218, 238, 255));
        canvas.drawLine(x, y, x - length * 0.22f, y + length, fgParticlePaint);
    }

    private void drawTileEffects(Canvas canvas, TileEntry entry, float lightningFlash) {
        TileWeatherPhysics.TileState s = entry.state;
        float r = clampedRadius(entry);
        float alphaScale = entry.alpha;
        if (s.snowPresence > 0.005f || hasActiveSnowDynamics(s)) {
            drawTileSnow(canvas, entry, r, alphaScale);
        }
        if (s.wetness > 0.005f || hasActiveRainDynamics(s)) {
            drawTileRain(canvas, entry, r, alphaScale, lightningFlash);
        }
    }

    private static boolean hasActiveSnowDynamics(TileWeatherPhysics.TileState s) {
        for (int i = 0; i < TileWeatherPhysics.MAX_SNOW_SLIDES; i++) {
            if (s.slideActive[i]) return true;
        }
        for (int i = 0; i < TileWeatherPhysics.MAX_SPLASHES; i++) {
            if (s.splashActive[i] && s.splashIsSnow[i]) return true;
        }
        return false;
    }

    private static boolean hasActiveRainDynamics(TileWeatherPhysics.TileState s) {
        if (s.rimRipple > 0.005f) return true;
        for (int i = 0; i < TileWeatherPhysics.MAX_EDGE_DROPS; i++) {
            if (s.edgeDropActive[i]) return true;
        }
        for (int i = 0; i < TileWeatherPhysics.MAX_SURFACE_DROPS; i++) {
            if (s.surfDropActive[i]) return true;
        }
        for (int i = 0; i < TileWeatherPhysics.MAX_SPLASHES; i++) {
            if (s.splashActive[i] && !s.splashIsSnow[i]) return true;
        }
        return false;
    }

    private float clampedRadius(TileEntry entry) {
        float w = entry.right - entry.left;
        float h = entry.bottom - entry.top;
        return Math.max(4f * density, Math.min(entry.cornerRadiusPx, Math.min(w, h) * 0.45f));
    }

    private void drawTileSnow(Canvas canvas, TileEntry entry, float r, float alphaScale) {
        TileWeatherPhysics.TileState s = entry.state;
        float left = entry.left;
        float top = entry.top;
        float right = entry.right;
        float bottom = entry.bottom;
        float width = right - left;
        if (width <= 12f * density) return;

        float presence = smoothstep(s.snowPresence);
        if (presence > 0.005f) {
            float startX = left + r * 0.34f;
            float endX = right - r * 0.34f;
            float span = Math.max(1f, endX - startX);
            int n = TileWeatherPhysics.SNOW_BINS;
            float texScale = Math.max(0.75f, density * 0.36f);

            int idx = 0;
            while (idx < n) {
                if (s.snowBins[idx] <= 0.03f) {
                    idx++;
                    continue;
                }
                int runStart = idx;
                while (idx + 1 < n && s.snowBins[idx + 1] > 0.03f) {
                    idx++;
                }
                int runEnd = idx;
                idx++;

                float rStartX = runStart == 0 ? startX : startX + (runStart / (float) n) * span;
                float rEndX = runEnd == n - 1 ? endX : startX + ((runEnd + 1) / (float) n) * span;
                float rStartY = topRimY(rStartX, left, right, top, r);
                float rEndY = topRimY(rEndX, left, right, top, r);
                float runSpanX = Math.max(2f * density, rEndX - rStartX);

                snowCapPath.reset();
                snowCrestPath.reset();
                snowCapPath.moveTo(rStartX, rStartY);
                snowCrestPath.moveTo(rStartX, rStartY);

                float prevX = rStartX;
                float prevY = rStartY;
                float minCapY = rStartY;
                float maxCapY = rStartY;

                for (int i = runStart; i <= runEnd; i++) {
                    float u = (i + 0.5f) / n;
                    float bx = startX + u * span;
                    float by = snowCrestYForRun(
                            s, i, bx, left, right, top, r, presence, runStart, runEnd, n);
                    if (by < minCapY) minCapY = by;
                    float midX = (prevX + bx) * 0.5f;
                    float midY = (prevY + by) * 0.5f;
                    snowCapPath.quadTo(prevX, prevY, midX, midY);
                    snowCrestPath.quadTo(prevX, prevY, midX, midY);
                    prevX = bx;
                    prevY = by;
                }
                snowCapPath.quadTo(prevX, prevY, rEndX, rEndY);
                snowCrestPath.quadTo(prevX, prevY, rEndX, rEndY);

                // Organic overhanging bottom lip hugging the tile's upper glass edge.
                float pBottomX = rEndX;
                float pBottomY = rEndY;
                int runLen = runEnd - runStart + 1;
                for (int i = runEnd; i >= runStart; i--) {
                    float u = (i + 0.5f) / n;
                    float bx = startX + u * span;
                    float baseY = topRimY(bx, left, right, top, r);
                    float localU = (i - runStart + 0.5f) / runLen;
                    float runFade = (float) Math.sin(Math.PI * localU);
                    float scallop = 0.55f + 0.45f * (float) Math.sin(u * 23.0 + (entry.seed & 255));
                    float droop = (0.8f + 2.8f * s.snowBins[i] * scallop) * presence * runFade * density;
                    float by = baseY + droop;
                    if (by > maxCapY) maxCapY = by;
                    float midX = (pBottomX + bx) * 0.5f;
                    float midY = (pBottomY + by) * 0.5f;
                    snowCapPath.quadTo(pBottomX, pBottomY, midX, midY);
                    pBottomX = bx;
                    pBottomY = by;
                }
                snowCapPath.quadTo(pBottomX, pBottomY, rStartX, rStartY);
                snowCapPath.close();

                shaderMatrix.reset();
                shaderMatrix.setScale(runSpanX, 1f);
                shaderMatrix.postTranslate(rStartX, 0f);
                snowShadowFadeShader.setLocalMatrix(shaderMatrix);
                snowShadowPaint.setShader(snowShadowFadeShader);
                snowShadowPaint.setAlpha(Math.round(62f * presence * alphaScale));
                canvas.save();
                canvas.translate(0f, 1.4f * density);
                canvas.drawPath(snowCapPath, snowShadowPaint);
                canvas.restore();
                snowShadowPaint.setShader(null);
                snowShadowPaint.setAlpha(255);

                snowTextureMatrix.reset();
                snowTextureMatrix.setScale(texScale, texScale);
                snowTextureMatrix.postTranslate(
                        left + (entry.seed & 63) * density,
                        top + ((entry.seed >>> 6) & 63) * density);
                snowTextureShader.setLocalMatrix(snowTextureMatrix);
                snowFillPaint.setShader(snowTextureShader);
                snowFillPaint.setAlpha(Math.round(244f * presence * alphaScale));
                canvas.drawPath(snowCapPath, snowFillPaint);

                float gradTop = minCapY - 0.5f * density;
                float gradH = Math.max(2f * density, (maxCapY - gradTop) + 0.5f * density);
                shaderMatrix.reset();
                shaderMatrix.setScale(1f, gradH);
                shaderMatrix.postTranslate(0f, gradTop);
                snowShadeShader.setLocalMatrix(shaderMatrix);
                snowFillPaint.setShader(snowShadeShader);
                snowFillPaint.setAlpha(Math.round(235f * presence * alphaScale));
                canvas.drawPath(snowCapPath, snowFillPaint);
                snowFillPaint.setShader(null);

                shaderMatrix.reset();
                shaderMatrix.setScale(runSpanX, 1f);
                shaderMatrix.postTranslate(rStartX, 0f);
                snowCrestFadeShader.setLocalMatrix(shaderMatrix);
                snowCrestPaint.setShader(snowCrestFadeShader);
                snowCrestPaint.setStrokeWidth(0.95f * density);
                snowCrestPaint.setAlpha(Math.round(178f * presence * alphaScale));
                canvas.drawPath(snowCrestPath, snowCrestPaint);
                snowCrestPaint.setShader(null);
                snowCrestPaint.setAlpha(255);
            }

            // Powdery frost granules & loose snow flecks strictly where snow is settled.
            int dustCount = Math.min(20, Math.max(10, Math.round(width / (18f * density))));
            for (int d = 0; d < dustCount; d++) {
                float u = (d + 0.35f + 0.55f * TileWeatherPhysics.hash01(entry.seed, d, 181)) / dustCount;
                u = Math.max(0.03f, Math.min(0.97f, u));
                int bin = Math.min(n - 1, Math.max(0, (int) (u * n)));
                if (s.snowBins[bin] <= 0.04f) continue;
                float gx = startX + u * span;
                float rimY = topRimY(gx, left, right, top, r);
                float localThick = s.snowBins[bin] * presence;
                float yJitter = TileWeatherPhysics.hash01(entry.seed, d, 191);
                float gy = rimY + (yJitter < 0.45f
                        ? (-0.8f - localThick * 3.6f * yJitter) * density
                        : (0.4f + localThick * 3.0f * (yJitter - 0.35f)) * density);
                float dotR = (0.55f + 1.00f * TileWeatherPhysics.hash01(entry.seed, d, 199)) * density;
                boolean cool = ((d + entry.seed) & 3) == 0;
                int dustAlpha = Math.round((95f + 100f * TileWeatherPhysics.hash01(entry.seed, d, 211))
                        * Math.min(1f, localThick * 2.2f) * alphaScale);
                snowFillPaint.setShader(null);
                snowFillPaint.setColor(cool
                        ? Color.argb(dustAlpha, 192, 220, 245)
                        : Color.argb(dustAlpha, 248, 252, 255));
                canvas.drawCircle(gx, gy, dotR, snowFillPaint);
            }

            // Delicate ice-crystal sparkle glints along snow-covered ridge sections.
            snowFillPaint.setShader(null);
            snowFillPaint.setColor(Color.argb(Math.round(220f * presence * alphaScale), 255, 255, 255));
            for (int g = 0; g < 4; g++) {
                float u = 0.14f + 0.24f * g + 0.08f * TileWeatherPhysics.hash01(entry.seed, g, 173);
                int bin = Math.min(n - 1, Math.max(0, (int) (u * n)));
                if (s.snowBins[bin] <= 0.12f) continue;
                float twinkle = 0.5f + 0.5f * (float) Math.sin(s.shimmerPhase * 2.1 + g * 2.3 + entry.seed);
                if (twinkle > 0.58f) {
                    float gx = startX + u * span;
                    float gy = snowCrestY(s, bin, gx, left, right, top, r, presence) + 0.9f * density;
                    canvas.drawCircle(gx, gy, (0.70f + 0.50f * twinkle) * density, snowFillPaint);
                }
            }
        }

        // Organic, crumbly snow clusters peeling down the left & right shoulders and edges.
        for (int i = 0; i < TileWeatherPhysics.MAX_SNOW_SLIDES; i++) {
            if (!s.slideActive[i]) continue;
            float a = s.slideAlpha[i] * alphaScale;
            if (a <= 0.02f) continue;

            float distPx = s.slideDistDp[i] * density;
            float mass = s.slideMass[i];

            // Powdery broken frost crumb trail behind the sliding cluster.
            for (int crumb = 1; crumb <= 5; crumb++) {
                float cDist = distPx - crumb * (3.8f + 1.6f * mass) * density;
                if (cDist <= 0f) break;
                edgePoint(cDist, s.slideSide[i], left, top, right, bottom, r, tempPoint);
                float cFade = 1f - crumb / 6.2f;
                float jx = (TileWeatherPhysics.hash01(entry.seed + i, crumb, 227) - 0.5f) * 2.2f * density;
                float jy = (TileWeatherPhysics.hash01(entry.seed + i, crumb, 229) - 0.5f) * 1.4f * density;
                float cr = (0.7f + 0.85f * cFade) * density * Math.min(1.2f, mass);
                snowFillPaint.setShader(null);
                snowFillPaint.setColor(Color.argb(Math.round(135f * cFade * a),
                        (crumb & 1) == 0 ? 205 : 242, (crumb & 1) == 0 ? 228 : 249, 255));
                canvas.drawCircle(tempPoint[0] + jx, tempPoint[1] + jy, cr, snowFillPaint);
            }

            edgePoint(distPx, s.slideSide[i], left, top, right, bottom, r, tempPoint);
            float cx = tempPoint[0];
            float cy = tempPoint[1];
            float angleDeg = tempPoint[2];
            float baseR = (1.75f + 0.85f * mass) * density;

            snowTextureMatrix.reset();
            snowTextureMatrix.setScale(Math.max(0.75f, density * 0.36f), Math.max(0.75f, density * 0.36f));
            snowTextureMatrix.postTranslate(cx + entry.seed, cy);
            snowTextureShader.setLocalMatrix(snowTextureMatrix);

            canvas.save();
            canvas.translate(cx, cy);
            canvas.rotate(angleDeg);

            snowShadowPaint.setColor(Color.argb(Math.round(62f * a), 12, 36, 70));
            drawSnowClusterLobes(canvas, snowShadowPaint, 0f, 1.1f * density, baseR, entry.seed + i);

            snowFillPaint.setShader(snowTextureShader);
            snowFillPaint.setAlpha(Math.round(242f * a));
            drawSnowClusterLobes(canvas, snowFillPaint, 0f, 0f, baseR, entry.seed + i);
            snowFillPaint.setShader(null);

            snowFillPaint.setColor(Color.argb(Math.round(215f * a), 255, 255, 255));
            canvas.drawCircle(-baseR * 0.22f, -baseR * 0.85f, baseR * 0.46f, snowFillPaint);
            canvas.drawCircle(s.slideSide[i] * baseR * 1.15f, -baseR * 0.2f, 0.75f * density, snowFillPaint);

            canvas.restore();
        }

        // Delicate snow landing puffs along the crest.
        for (int i = 0; i < TileWeatherPhysics.MAX_SPLASHES; i++) {
            if (!s.splashActive[i] || !s.splashIsSnow[i]) continue;
            float progress = s.splashDuration[i] > 0f ? s.splashAge[i] / s.splashDuration[i] : 1f;
            if (progress >= 1f) continue;
            float puffAlpha = (1f - progress) * alphaScale;
            float px = left + s.splashU[i] * width;
            float py = topRimY(px, left, right, top, r) - progress * 3.5f * density;
            float radius = (1.0f + progress * s.splashSizeDp[i]) * density;
            snowFillPaint.setShader(null);
            snowFillPaint.setColor(Color.argb(Math.round(155f * puffAlpha), 248, 252, 255));
            canvas.drawCircle(px, py, radius, snowFillPaint);
        }
    }

    private static void drawSnowClusterLobes(
            Canvas canvas, Paint paint, float ox, float oy, float baseR, int seed) {
        float h1 = TileWeatherPhysics.hash01(seed, 1, 241);
        float h2 = TileWeatherPhysics.hash01(seed, 2, 251);
        float dx1 = (h1 - 0.5f) * baseR * 0.7f;
        float dx2 = (h2 - 0.5f) * baseR * 0.8f;
        canvas.drawCircle(ox + dx1, oy - baseR * 1.05f, baseR * 0.86f, paint);
        canvas.drawCircle(ox, oy, baseR * 1.06f, paint);
        canvas.drawCircle(ox + dx2, oy + baseR * 1.05f, baseR * 0.78f, paint);
        canvas.drawCircle(ox - dx1 * 0.6f, oy + baseR * 0.40f, baseR * 0.70f, paint);
    }

    private float snowCrestY(TileWeatherPhysics.TileState s, int bin, float x,
            float left, float right, float top, float r, float presence) {
        return snowCrestYForRun(s, bin, x, left, right, top, r, presence,
                0, TileWeatherPhysics.SNOW_BINS - 1, TileWeatherPhysics.SNOW_BINS);
    }

    private float snowCrestYForRun(TileWeatherPhysics.TileState s, int bin, float x,
            float left, float right, float top, float r, float presence,
            int runStart, int runEnd, int totalBins) {
        float base = topRimY(x, left, right, top, r);
        float u = (bin + 0.5f) / totalBins;
        float globalFade = smoothstep(Math.min(1f, Math.min(u, 1f - u) * 5.2f));
        float runLen = (runEnd - runStart + 1);
        float runU = (bin - runStart + 0.5f) / runLen;
        float localFade = (runStart == 0 && runEnd == totalBins - 1)
                ? globalFade
                : Math.min(globalFade, smoothstep(Math.min(1f, Math.min(runU, 1f - runU) * 3.0f)));
        float heightDp = (0.7f + 5.9f * s.snowBins[bin]) * presence * localFade;
        return base - heightDp * density;
    }

    private void drawTileRain(Canvas canvas, TileEntry entry, float r, float alphaScale, float lightningFlash) {
        TileWeatherPhysics.TileState s = entry.state;
        float left = entry.left;
        float top = entry.top;
        float right = entry.right;
        float bottom = entry.bottom;
        float width = right - left;
        float height = bottom - top;
        if (width <= 12f * density || height <= 12f * density) return;

        float wetness = Math.max(0f, Math.min(1f, s.wetness));
        float flashBoost = lightningFlash * 0.65f;

        // Clip inside rounded glass tile for glossy top wetness wash and sliding face droplets.
        tempRect.set(left, top, right, bottom);
        clipRoundPath.reset();
        clipRoundPath.addRoundRect(tempRect, r, r, Path.Direction.CW);

        int save = canvas.save();
        canvas.clipPath(clipRoundPath);

        if (wetness > 0.005f) {
            float washHeight = Math.min(28f * density, height * 0.22f);
            shaderMatrix.reset();
            shaderMatrix.setScale(1f, Math.max(1f, washHeight));
            shaderMatrix.postTranslate(0f, top);
            wetSheenShader.setLocalMatrix(shaderMatrix);
            wetSheenPaint.setShader(wetSheenShader);
            int sheenAlpha = Math.min(255, Math.round((215f * wetness + 90f * flashBoost) * alphaScale));
            wetSheenPaint.setAlpha(sheenAlpha);
            canvas.drawRect(left, top, right, top + washHeight, wetSheenPaint);
            wetSheenPaint.setShader(null);
        }

        // Condensation & sliding water beads across the glass tile face.
        float tallReadabilityScale = height > 220f * density ? 0.82f : 1.0f;
        for (int i = 0; i < TileWeatherPhysics.MAX_SURFACE_DROPS; i++) {
            if (!s.surfDropActive[i]) continue;
            float da = s.surfDropAlpha[i] * alphaScale * tallReadabilityScale;
            if (da <= 0.02f) continue;

            float x = left + s.surfDropU[i] * width;
            float y = top + r * 0.25f + s.surfDropV[i] * Math.max(8f * density, height - r * 0.5f);
            float rad = s.surfDropSizeDp[i] * density;
            float trail = s.surfDropTrailDp[i] * density;

            if (trail > 1.5f * density && s.surfDropHold[i] <= 0f) {
                drawSurfaceWaterTrail(canvas, x, y, trail, rad, s.surfDropWobble[i],
                        entry.seed + i, da, flashBoost, 0.68f);
            }

            canvas.save();
            canvas.translate(x, y);
            float lenY = s.surfDropHold[i] <= 0f ? rad * 1.48f : rad * 1.10f;
            drawTeardropHead(canvas, rad * 0.96f, lenY,
                    Math.min(220, Math.round((64f + 48f * flashBoost) * da)),
                    Math.round(34f * da),
                    Math.round(Math.min(240f, 142f + 68f * flashBoost) * da));
            canvas.restore();
        }
        canvas.restoreToCount(save);

        // Glossy wet rim hugging the top rounded corners and gradually fading out at the edges.
        if (wetness > 0.005f) {
            wetRimPath.reset();
            float rimInset = 0.7f * density;
            cornerRect.set(left + rimInset, top + rimInset,
                    left + r * 2f - rimInset, top + r * 2f - rimInset);
            wetRimPath.arcTo(cornerRect, 180f, 90f, true);
            wetRimPath.lineTo(right - r, top + rimInset);
            cornerRect.set(right - r * 2f + rimInset, top + rimInset,
                    right - rimInset, top + r * 2f - rimInset);
            wetRimPath.arcTo(cornerRect, 270f, 90f, false);

            float ripple = s.rimRipple;
            int rimAlpha = Math.min(245, Math.round(
                    (78f * wetness + 55f * ripple + 110f * flashBoost) * alphaScale));
            shaderMatrix.reset();
            shaderMatrix.setScale(Math.max(1f, width), 1f);
            shaderMatrix.postTranslate(left, 0f);
            wetRimFadeShader.setLocalMatrix(shaderMatrix);
            wetRimPaint.setShader(wetRimFadeShader);
            wetRimPaint.setStrokeWidth((1.25f + 0.55f * ripple) * density);
            wetRimPaint.setAlpha(rimAlpha);
            canvas.drawPath(wetRimPath, wetRimPaint);
            wetRimPaint.setShader(null);
            wetRimPaint.setAlpha(255);
        }

        // Rain droplets pooling on upper corners and gliding down left/right tile edges with organic trails.
        for (int i = 0; i < TileWeatherPhysics.MAX_EDGE_DROPS; i++) {
            if (!s.edgeDropActive[i]) continue;
            float da = s.edgeDropAlpha[i] * alphaScale;
            if (da <= 0.02f) continue;

            float distPx = s.edgeDropDistDp[i] * density;
            float rad = s.edgeDropSizeDp[i] * density;
            float trail = s.edgeDropTrailDp[i] * density;

            if (trail > 1.5f * density && s.edgeDropHold[i] <= 0f) {
                drawEdgeWaterTrail(canvas, entry, r, distPx, trail, s.edgeDropSide[i],
                        rad, entry.seed + i, da, flashBoost);
            }

            edgePoint(distPx, s.edgeDropSide[i], left, top, right, bottom, r, tempPoint);
            float cx = tempPoint[0];
            float cy = tempPoint[1];
            float angleDeg = tempPoint[2];

            canvas.save();
            canvas.translate(cx, cy);
            canvas.rotate(angleDeg);
            float lenY = s.edgeDropHold[i] <= 0f ? rad * 1.62f : rad * 1.15f;
            drawTeardropHead(canvas, rad * 0.88f, lenY,
                    Math.min(245, Math.round((152f + 78f * flashBoost) * da)),
                    Math.round(70f * da),
                    Math.round(Math.min(255f, 220f + 35f * flashBoost) * da));
            canvas.restore();
        }

        // Top-edge raindrop impact micro-splashes.
        for (int i = 0; i < TileWeatherPhysics.MAX_SPLASHES; i++) {
            if (!s.splashActive[i] || s.splashIsSnow[i]) continue;
            float progress = s.splashDuration[i] > 0f ? s.splashAge[i] / s.splashDuration[i] : 1f;
            if (progress >= 1f) continue;

            float splashAlpha = (1f - progress) * alphaScale;
            float originX = left + s.splashU[i] * width;
            float originY = topRimY(originX, left, right, top, r);
            float spread = (1.5f + s.splashSizeDp[i] * 1.9f * progress) * density;
            float arcY = (4.5f * s.splashSizeDp[i] * 0.35f * (4f * progress * (1f - progress))) * density;
            float beadR = Math.max(0.65f * density, (1.15f - 0.55f * progress) * density);

            dropPaint.setShader(null);
            dropPaint.setStyle(Paint.Style.FILL);
            dropPaint.setColor(Color.argb(Math.round((165f + 70f * flashBoost) * splashAlpha), 232, 247, 255));
            canvas.drawCircle(originX - spread, originY - arcY, beadR, dropPaint);
            canvas.drawCircle(originX + spread, originY - arcY, beadR, dropPaint);
        }
    }

    private void drawEdgeWaterTrail(Canvas canvas, TileEntry entry, float r, float distPx,
            float trail, int side, float rad, int seed, float da, float flashBoost) {
        final int steps = 6;
        for (int k = 0; k < steps; k++) {
            float frac = k / (float) (steps - 1);
            float d = Math.max(0f, distPx - (1f - frac) * trail);
            edgePoint(d, side, entry.left, entry.top, entry.right, entry.bottom, r, tempPoint);
            trailX[k] = tempPoint[0];
            trailY[k] = tempPoint[1];
            float flutter = 0.86f + 0.14f * (float) Math.sin(k * 2.1 + seed);
            trailHalfW[k] = rad * (0.08f + 0.54f * (frac * frac * 0.65f + frac * 0.35f)) * flutter;
        }
        drawTaperedWaterWakeAndBeads(canvas, steps, rad, seed, da, flashBoost, 1.0f);
    }

    private void drawSurfaceWaterTrail(Canvas canvas, float headX, float headY, float trail,
            float rad, float wobblePhase, int seed, float da, float flashBoost, float trailAlphaScale) {
        final int steps = 6;
        for (int k = 0; k < steps; k++) {
            float frac = k / (float) (steps - 1);
            float dy = (1f - frac) * trail;
            float wiggle = (float) Math.sin(dy * 0.22 + wobblePhase) * (0.8f * density) * (1f - frac);
            trailX[k] = headX - wiggle;
            trailY[k] = headY - dy;
            float flutter = 0.88f + 0.12f * (float) Math.cos(k * 2.3 + seed);
            trailHalfW[k] = rad * (0.07f + 0.46f * (frac * frac * 0.6f + frac * 0.4f)) * flutter;
        }
        drawTaperedWaterWakeAndBeads(canvas, steps, rad, seed, da, flashBoost, trailAlphaScale);
    }

    private void drawTaperedWaterWakeAndBeads(
            Canvas canvas, int steps, float rad, int seed, float da, float flashBoost, float trailAlphaScale) {
        dropPath.reset();
        for (int k = 0; k < steps; k++) {
            int nextIdx = Math.min(steps - 1, k + 1);
            int prevIdx = Math.max(0, k - 1);
            float dx = trailX[nextIdx] - trailX[prevIdx];
            float dy = trailY[nextIdx] - trailY[prevIdx];
            float len = (float) Math.hypot(dx, dy);
            float nx = len > 0.001f ? -dy / len : 1f;
            float ny = len > 0.001f ? dx / len : 0f;
            float px = trailX[k] + nx * trailHalfW[k];
            float py = trailY[k] + ny * trailHalfW[k];
            if (k == 0) dropPath.moveTo(px, py);
            else dropPath.lineTo(px, py);
        }
        for (int k = steps - 1; k >= 0; k--) {
            int nextIdx = Math.min(steps - 1, k + 1);
            int prevIdx = Math.max(0, k - 1);
            float dx = trailX[nextIdx] - trailX[prevIdx];
            float dy = trailY[nextIdx] - trailY[prevIdx];
            float len = (float) Math.hypot(dx, dy);
            float nx = len > 0.001f ? -dy / len : 1f;
            float ny = len > 0.001f ? dx / len : 0f;
            dropPath.lineTo(trailX[k] - nx * trailHalfW[k], trailY[k] - ny * trailHalfW[k]);
        }
        dropPath.close();

        float spanY = Math.max(2f * density, trailY[steps - 1] - trailY[0]);
        shaderMatrix.reset();
        shaderMatrix.setScale(1f, spanY);
        shaderMatrix.postTranslate(0f, trailY[0]);
        wetTrailShader.setLocalMatrix(shaderMatrix);

        dropPaint.setStyle(Paint.Style.FILL);
        dropPaint.setShader(wetTrailShader);
        dropPaint.setAlpha(Math.min(255, Math.round((195f + 50f * flashBoost) * da * trailAlphaScale)));
        canvas.drawPath(dropPath, dropPaint);
        dropPaint.setShader(null);
        dropPaint.setAlpha(255);

        // Pinched-off residual micro-beads clinging along the wet trail behind the droplet.
        for (int b = 1; b <= 3; b++) {
            float h = TileWeatherPhysics.hash01(seed, b, 263);
            if (h < 0.25f) continue;
            float bx = trailX[b] + (TileWeatherPhysics.hash01(seed, b, 269) - 0.5f) * 0.35f * rad;
            float by = trailY[b];
            float beadFade = (b / 4f);
            float br = rad * (0.20f + 0.16f * h);
            dropPaint.setColor(Color.argb(Math.round((105f + 55f * flashBoost) * beadFade * da * trailAlphaScale),
                    216, 241, 255));
            canvas.drawCircle(bx, by, br, dropPaint);
            dropPaint.setColor(Color.argb(Math.round(165f * beadFade * da * trailAlphaScale), 255, 255, 255));
            canvas.drawCircle(bx - br * 0.25f, by - br * 0.25f, Math.max(0.4f, br * 0.38f), dropPaint);
        }
    }

    private void drawTeardropHead(
            Canvas canvas, float rad, float lenY, int bodyAlpha, int shadowAlpha, int specAlpha) {
        if (rad <= 0.01f || lenY <= 0.01f) return;
        dropPaint.setShader(null);
        dropPaint.setStyle(Paint.Style.FILL);

        if (shadowAlpha > 0) {
            canvas.save();
            canvas.translate(0f, 0.55f * density);
            canvas.scale(rad, lenY);
            dropPaint.setColor(Color.argb(shadowAlpha, 8, 22, 46));
            canvas.drawPath(unitTeardropPath, dropPaint);
            canvas.restore();
        }

        canvas.save();
        canvas.scale(rad, lenY);
        dropPaint.setColor(Color.argb(bodyAlpha, 214, 240, 255));
        canvas.drawPath(unitTeardropPath, dropPaint);
        canvas.restore();

        dropPaint.setColor(Color.argb(specAlpha, 255, 255, 255));
        canvas.drawCircle(-rad * 0.26f, lenY * 0.10f, Math.max(0.65f, rad * 0.34f), dropPaint);
    }

    private static float topRimY(float x, float left, float right, float top, float r) {
        if (x < left + r) {
            float dx = (left + r) - x;
            float dy = (float) Math.sqrt(Math.max(0f, r * r - dx * dx));
            return top + r - dy;
        } else if (x > right - r) {
            float dx = x - (right - r);
            float dy = (float) Math.sqrt(Math.max(0f, r * r - dx * dx));
            return top + r - dy;
        }
        return top;
    }

    /**
     * Maps distance along the rounded top shoulder, vertical side edge, and bottom curve into
     * view coordinates `(out[0], out[1])` and tangent tilt `out[2]` in degrees.
     */
    private static void edgePoint(float distPx, int side, float left, float top,
            float right, float bottom, float r, float[] out) {
        float dir = side < 0 ? -1f : 1f;
        float topArc = (float) (Math.PI * 0.42 * r);
        float verticalLen = Math.max(1f, (bottom - r) - (top + r));
        float bottomArc = (float) (Math.PI * 0.35 * r);

        if (distPx <= topArc) {
            float frac = topArc > 0f ? distPx / topArc : 1f;
            double theta = (frac - 1.0) * (Math.PI * 0.42); // -0.42*PI -> 0
            float cx = side < 0 ? (left + r) : (right - r);
            float cy = top + r;
            out[0] = cx + dir * r * (float) Math.cos(theta);
            out[1] = cy + r * (float) Math.sin(theta);
            out[2] = dir * (float) Math.toDegrees(theta);
            return;
        }
        float afterTop = distPx - topArc;
        if (afterTop <= verticalLen) {
            out[0] = side < 0 ? left : right;
            out[1] = (top + r) + afterTop;
            out[2] = 0f;
            return;
        }
        float afterVertical = afterTop - verticalLen;
        if (afterVertical <= bottomArc) {
            float frac = bottomArc > 0f ? afterVertical / bottomArc : 1f;
            double theta = frac * (Math.PI * 0.35); // 0 -> +0.35*PI
            float cx = side < 0 ? (left + r) : (right - r);
            float cy = bottom - r;
            out[0] = cx + dir * r * (float) Math.cos(theta);
            out[1] = cy + r * (float) Math.sin(theta);
            out[2] = dir * (float) Math.toDegrees(theta);
            return;
        }
        // Free-falling off the lower shoulder of the tile.
        float freeDist = afterVertical - bottomArc;
        double endTheta = Math.PI * 0.35;
        float cx = side < 0 ? (left + r) : (right - r);
        float cy = bottom - r;
        out[0] = cx + dir * r * (float) Math.cos(endTheta);
        out[1] = cy + r * (float) Math.sin(endTheta) + freeDist;
        out[2] = 0f;
    }

    private static float smoothstep(float t) {
        float c = Math.max(0f, Math.min(1f, t));
        return c * c * (3f - 2f * c);
    }

    private static Bitmap ensureSnowTexture() {
        Bitmap existing = cachedSnowTexture;
        if (existing != null && !existing.isRecycled()) return existing;
        synchronized (TileWeatherOverlayView.class) {
            if (cachedSnowTexture != null && !cachedSnowTexture.isRecycled()) {
                return cachedSnowTexture;
            }
            int size = SNOW_TEX_SIZE;
            int[] pixels = new int[size * size];
            for (int y = 0; y < size; y++) {
                float v = y / (float) size;
                for (int x = 0; x < size; x++) {
                    float u = x / (float) size;
                    float broad = periodicValueNoise(u * 4f, v * 4f, 4, 17);
                    float clump = periodicValueNoise(u * 12f, v * 12f, 12, 41);
                    float fine = periodicValueNoise(u * 32f, v * 32f, 32, 79);
                    float grain = TileWeatherPhysics.hash01(x, y, 137);
                    float ridge = broad * 0.42f + clump * 0.36f + fine * 0.22f;
                    // Add crisp crystalline frost sparkles and tiny recessed pockets.
                    float value = ridge + (grain - 0.5f) * 0.18f;
                    if (grain > 0.92f) value += 0.22f;
                    value = Math.max(0f, Math.min(1f, value));

                    int red = Math.round(172f + value * 83f);
                    int green = Math.round(204f + value * 51f);
                    int blue = Math.round(234f + value * 21f);
                    int alpha = Math.round(218f + value * 37f);
                    pixels[y * size + x] = Color.argb(
                            Math.max(0, Math.min(255, alpha)),
                            Math.max(0, Math.min(255, red)),
                            Math.max(0, Math.min(255, green)),
                            Math.max(0, Math.min(255, blue)));
                }
            }
            Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            bmp.setPixels(pixels, 0, size, 0, 0, size, size);
            cachedSnowTexture = bmp;
            return bmp;
        }
    }

    private static float periodicValueNoise(float x, float y, int period, int seed) {
        int x0 = (int) Math.floor(x);
        int y0 = (int) Math.floor(y);
        float fx = smoothstep(x - x0);
        float fy = smoothstep(y - y0);
        int xa = ((x0 % period) + period) % period;
        int xb = (xa + 1) % period;
        int ya = ((y0 % period) + period) % period;
        int yb = (ya + 1) % period;
        float n00 = TileWeatherPhysics.hash01(xa, ya, seed);
        float n10 = TileWeatherPhysics.hash01(xb, ya, seed);
        float n01 = TileWeatherPhysics.hash01(xa, yb, seed);
        float n11 = TileWeatherPhysics.hash01(xb, yb, seed);
        float top = n00 + (n10 - n00) * fx;
        float bottom = n01 + (n11 - n01) * fx;
        return top + (bottom - top) * fy;
    }

    private static boolean isDescendantOf(View view, View ancestor) {
        ViewParent p = view.getParent();
        while (p instanceof View) {
            if (p == ancestor) return true;
            p = p.getParent();
        }
        return false;
    }
}
