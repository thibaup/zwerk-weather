package com.zwerk.weather;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;

abstract class WeatherVisualEffectsActivity extends WeatherActivityFoundation {
    SkyLayout skyLayout;
    HeaderGlassView headerGlass;
    HeaderGlassView bottomGlass;

    final class HeaderGlassView extends View {
        private final View source;
        private final boolean floating;
        private final int[] glassLocation = new int[2];
        private final int[] sourceLocation = new int[2];
        private final RectF glassBounds = new RectF();
        private final Path glassClip = new Path();
        private final View.OnLayoutChangeListener sourceLayoutListener;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        private final Paint edgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint blurMaskPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        private final Paint portableBlurPaint = new Paint(
                Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final RectF portableBlurDestination = new RectF();
        private final android.graphics.PorterDuffXfermode portableBlurMaskMode =
                new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN);
        private Shader blurMaskShader;
        private Shader pinnedTintShader;
        private int pinnedTintColour;
        private int fromTint;
        private int toTint;
        private long tintStarted;
        private boolean tintAnimating;
        private boolean effectBlurDisabled;
        private boolean layerBlurDisabled;
        private boolean released;
        /** Small enough for the CPU, but fine enough that moving text does not shimmer. */
        private static final float PORTABLE_DOWNSAMPLE = 6f;
        private static final long PORTABLE_ANIMATED_BLUR_MIN_INTERVAL_MS = 80L;
        private static final long HARDWARE_ANIMATED_BLUR_MIN_INTERVAL_MS = 50L;
        private boolean oemBackdropBlurActive;
        private Runnable oemBlurStateListener;
        private boolean blurDirty = true;
        private long lastPortableBlurMs;
        private long lastHardwareBlurMs;
        private Object gpuBlurState;
        private Bitmap portableBlurBitmap;
        private Bitmap portableSoftBitmap;
        private Shader portableSoftMask;
        private Canvas portableBlurCanvas;
        private final SoftwareBlur portableBlur = new SoftwareBlur();
        private final Runnable animatedRefresh = this::invalidate;
        private final AnimationPace.FrameScheduler tintFrameScheduler =
                new AnimationPace.FrameScheduler(this);
        private boolean genericBlurLogged;

        HeaderGlassView(Context context, View source) {
            this(context, source, false);
        }

        HeaderGlassView(Context context, View source, boolean floating) {
            super(context);
            this.source = source;
            this.floating = floating;
            fromTint = floating ? sceneTint("day") : Color.rgb(20, 85, 164);
            toTint = fromTint;
            this.sourceLayoutListener = (v, left, top, right, bottom,
                    oldLeft, oldTop, oldRight, oldBottom) -> requestBlurRefresh();
            if (source != null) source.addOnLayoutChangeListener(sourceLayoutListener);
            setWillNotDraw(false);
            setClickable(false);
            setFocusable(false);
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void setScene(SceneSpec scene, boolean animate) {
            int target = sceneTint(scene == null ? "day" : scene.headerScene());
            if (target == toTint) return;
            int visual = currentTint(SystemClock.uptimeMillis());
            if (visual == target && !tintAnimating) return;
            fromTint = visual;
            toTint = target;
            tintStarted = SystemClock.uptimeMillis();
            tintAnimating = animate && animationsAllowed();
            if (!tintAnimating) fromTint = toTint;
            requestBlurRefresh();
        }

        void requestBlurRefresh() {
            blurDirty = true;
            invalidate();
        }

        void setOemBlurStateListener(Runnable listener) {
            oemBlurStateListener = listener;
            if (listener != null) listener.run();
        }

        boolean isOemBackdropBlurActive() {
            return oemBackdropBlurActive;
        }

        private void notifyOemBlurStateChanged() {
            if (oemBlurStateListener != null) oemBlurStateListener.run();
        }

        void resetBackdropCapture() {
            // Invalidate derived captures when the visible page changes.
            discardGpuBlur();
            requestBlurRefresh();
        }

        void requestAnimatedBackdropRefresh(long frameDelayMs) {
            if (oemBackdropBlurActive || getVisibility() != VISIBLE) return;
            boolean softwarePath = !usesEffectBlur() && !usesLayerBlur();
            long perfIntervalMs = weatherPreferences == null
                    ? 0L : weatherPreferences.animationFrameIntervalMs();
            long calmOrThrottledIntervalMs = perfIntervalMs > 0L
                    ? Math.max(250L, perfIntervalMs * 5L)
                    : (skyLayout != null && !skyLayout.hasFastMotion()
                    ? 250L : (softwarePath ? PORTABLE_ANIMATED_BLUR_MIN_INTERVAL_MS
                    : HARDWARE_ANIMATED_BLUR_MIN_INTERVAL_MS));
            long now = SystemClock.uptimeMillis();
            if (softwarePath) {
                if (lastPortableBlurMs > 0L && now >= lastPortableBlurMs
                        && now - lastPortableBlurMs < calmOrThrottledIntervalMs) {
                    return;
                }
            } else {
                if (lastHardwareBlurMs > 0L && now >= lastHardwareBlurMs
                        && now - lastHardwareBlurMs < calmOrThrottledIntervalMs) {
                    return;
                }
            }
            blurDirty = true;
            // Joins the sky's next frame instead of adding one of its own.
            removeCallbacks(animatedRefresh);
            postOnAnimationDelayed(animatedRefresh, frameDelayMs);
        }

        void release() {
            tintFrameScheduler.cancel();
            removeCallbacks(animatedRefresh);
            if (source != null) source.removeOnLayoutChangeListener(sourceLayoutListener);
            if (Build.VERSION.SDK_INT >= 31 && oemBackdropBlurActive) Api31OplusHeaderBlur.clear(this);
            oemBackdropBlurActive = false;
            notifyOemBlurStateChanged();
            released = true;
            discardGpuBlur();
            releasePortableBlurBuffer();
            blurMaskShader = null;
            portableSoftMask = null;
            pinnedTintShader = null;
        }

        private boolean usesEffectBlur() {
            return BlurTier.effect() && !effectBlurDisabled && !released;
        }

        private boolean usesLayerBlur() {
            return BlurTier.layers() && !layerBlurDisabled && !released;
        }

        private void discardGpuBlur() {
            if (Build.VERSION.SDK_INT >= 29 && gpuBlurState != null) GpuHeaderBlur.discard(gpuBlurState);
            gpuBlurState = null;
        }

        /** Tries the platform effect first, then chained layers, before leaving the GPU. */
        private boolean drawGpuBlur(Canvas canvas) {
            if (Build.VERSION.SDK_INT < 29 || !canvas.isHardwareAccelerated()
                    || source == null || getWidth() <= 0 || getHeight() <= 0) return false;
            while (usesEffectBlur() || usesLayerBlur()) {
                boolean effects = usesEffectBlur();
                try {
                    boolean refreshed = blurDirty;
                    if (!GpuHeaderBlur.draw(this, canvas, blurDirty, effects)) return false;
                    if (refreshed) lastHardwareBlurMs = SystemClock.uptimeMillis();
                    blurDirty = false;
                    if (!genericBlurLogged) {
                        genericBlurLogged = true;
                        Log.d(LOG_TAG, (floating ? "dock" : "header")
                                + (effects ? " blur=render-effect" : " blur=layers"));
                    }
                    return true;
                } catch (Throwable unavailable) {
                    if (effects) effectBlurDisabled = true;
                    else layerBlurDisabled = true;
                    discardGpuBlur();
                    blurDirty = true;
                }
            }
            return false;
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            // Use portable blur for the dock; Oplus cannot reliably clip its rounded outline.
            if (!floating && !BuildConfig.FORCE_GENERIC_HEADER_BLUR && BlurTier.oem()
                    && Build.VERSION.SDK_INT >= 31 && !oemBackdropBlurActive) {
                oemBackdropBlurActive = Api31OplusHeaderBlur.apply(this);
                if (oemBackdropBlurActive) Log.d(LOG_TAG, "header blur=oem-gradient");
            }
            notifyOemBlurStateChanged();
        }

        @Override
        protected void onDetachedFromWindow() {
            tintFrameScheduler.cancel();
            if (Build.VERSION.SDK_INT >= 31 && oemBackdropBlurActive) Api31OplusHeaderBlur.clear(this);
            oemBackdropBlurActive = false;
            notifyOemBlurStateChanged();
            super.onDetachedFromWindow();
        }

        private int sceneTint(String scene) {
            return switch (scene) {
                case "night" -> floating ? Color.rgb(3, 8, 20) : Color.rgb(5, 16, 40);
                case "rain" -> Color.rgb(31, 72, 101);
                case "snow" -> Color.rgb(86, 126, 162);
                case "fog" -> Color.rgb(91, 121, 140);
                case "thunder" -> Color.rgb(28, 39, 78);
                default -> floating ? Color.rgb(24, 58, 97) : Color.rgb(18, 94, 183);
            };
        }

        private int currentTint(long now) {
            if (!tintAnimating) return toTint;
            if (!animationsAllowed()) {
                tintAnimating = false;
                fromTint = toTint;
                return toTint;
            }
            float linear = Math.max(0f, Math.min(1f,
                    (now - tintStarted) / (float) SCENE_TRANSITION_MILLIS));
            float t = linear * linear * (3f - 2f * linear);
            if (linear >= 1f) {
                tintAnimating = false;
                fromTint = toTint;
                return toTint;
            }
            return blendColor(fromTint, toTint, t);
        }

        private int blendColor(int a, int b, float t) {
            float clamped = Math.max(0f, Math.min(1f, t));
            return Color.rgb(
                    Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * clamped),
                    Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * clamped),
                    Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * clamped));
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            blurDirty = true;
            pinnedTintShader = null;
            glassClip.reset();
            if (floating) glassClip.addRoundRect(0, 0, w, h, dp(28), dp(28), Path.Direction.CW);
            if (w != oldw || h != oldh) releasePortableBlurBuffer();
            if (w <= 0 || h <= 0) {
                blurMaskShader = null;
                return;
            }
            blurMaskShader = verticalFade(h, 0.56f, floating ? 1f : 0.84f);
            portableSoftMask = verticalFade(h, 0.89f, 1f);
        }

        private Shader verticalFade(float h, float opaqueUntil, float clearFrom) {
            float span = clearFrom - opaqueUntil;
            return new LinearGradient(0, 0, 0, h,
                    new int[]{Color.WHITE, Color.WHITE, Color.argb(215, 255, 255, 255),
                            Color.argb(128, 255, 255, 255), Color.argb(40, 255, 255, 255),
                            Color.TRANSPARENT},
                    new float[]{0f, opaqueUntil, opaqueUntil + span * 0.25f, opaqueUntil + span * 0.5f,
                            opaqueUntil + span * 0.75f, clearFrom},
                    Shader.TileMode.CLAMP);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            // Extra tint layers hide ColorOS's native progressive blur.
            if (oemBackdropBlurActive) return;
            // Layer bounds do not clip; constrain the padded dock blur explicitly.
            int clipSave = canvas.save();
            if (floating) canvas.clipPath(glassClip);
            else {
                canvas.clipRect(0, 0, getWidth(), getHeight());
            }
            long perfIntervalMs = AnimationPace.frameIntervalMs(getContext());
            int tint = currentTint(AnimationPace.quantizedUptimeMs(SystemClock.uptimeMillis(), perfIntervalMs));
            if (!drawGpuBlur(canvas) && (floating || source != null)
                    && drawPortableHeaderBlur(canvas) && !genericBlurLogged) {
                genericBlurLogged = true;
                Log.d(LOG_TAG, (floating ? "dock" : "header") + " blur=software");
            }

            if (!floating) {
                if (pinnedTintShader == null || pinnedTintColour != tint) {
                    pinnedTintColour = tint;
                    pinnedTintShader = new LinearGradient(0, 0, 0, getHeight(),
                            new int[]{Color.argb(12, Color.red(tint), Color.green(tint), Color.blue(tint)),
                                    Color.argb(4, Color.red(tint), Color.green(tint), Color.blue(tint)),
                                    Color.TRANSPARENT, Color.TRANSPARENT},
                            new float[]{0f, 0.48f, 0.86f, 1f}, Shader.TileMode.CLAMP);
                }
                paint.setShader(pinnedTintShader);
                canvas.drawRect(0, 0, getWidth(), getHeight(), paint);
                paint.setShader(null);
                canvas.restoreToCount(clipSave);
                if (tintAnimating) tintFrameScheduler.schedule(perfIntervalMs);
                else tintFrameScheduler.cancel();
                return;
            }

            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.argb(
                    76,
                    Color.red(tint), Color.green(tint), Color.blue(tint)));
            canvas.drawRect(0, 0, getWidth(), getHeight(), paint);

            paint.setColor(Color.argb(16, 255, 255, 255));
            canvas.drawRect(0, 0, getWidth(), getHeight(), paint);

            float density = getResources().getDisplayMetrics().density;
            edgePaint.setStyle(Paint.Style.STROKE);
            edgePaint.setStrokeWidth(Math.max(1f, density * 0.55f));
            float inset = Math.max(1f, density * 0.5f);
            glassBounds.set(inset, inset, getWidth() - inset, getHeight() - inset);
            edgePaint.setColor(Color.argb(64, 248, 252, 255));
            canvas.drawRoundRect(glassBounds, dp(28), dp(28), edgePaint);

            canvas.restoreToCount(clipSave);
            if (tintAnimating) tintFrameScheduler.schedule(perfIntervalMs);
            else tintFrameScheduler.cancel();
        }

        private void drawBackdropSource(Canvas target) {
            // Capture in this strip's coordinates to sample the content behind the dock.
            getLocationInWindow(glassLocation);
            // Include the live (possibly scroll-blurred) sky so the header fade joins seamlessly.
            drawSkyBackdrop(target, false);
            if (source != null) {
                source.getLocationInWindow(sourceLocation);
                int saved = target.save();
                target.translate(sourceLocation[0] - glassLocation[0], sourceLocation[1] - glassLocation[1]);
                if (source instanceof GlassSourceScrollView) {
                    // Use sky/tint for unpublished content; redrawing the live scroller breaks native stretch.
                    ((GlassSourceScrollView) source).drawGlassContent(target);
                } else {
                    target.translate(-source.getScrollX(), -source.getScrollY());
                    source.draw(target);
                }
                target.restoreToCount(saved);
            }
        }

        private void drawSkyBackdrop(Canvas target, boolean unblurred) {
            if (skyLayout != null) {
                getLocationInWindow(glassLocation);
                skyLayout.getLocationInWindow(sourceLocation);
                int saved = target.save();
                target.translate(sourceLocation[0] - glassLocation[0], sourceLocation[1] - glassLocation[1]);
                skyLayout.drawBackdropForHeader(target, unblurred);
                target.restoreToCount(saved);
            }
        }

        private boolean drawPortableHeaderBlur(Canvas canvas) {
            if (blurMaskShader == null || getWidth() <= 0 || getHeight() <= 0) return false;
            if (!ensurePortableBlurBuffer()) return false;

            try {
                if (blurDirty) {
                    portableBlurBitmap.eraseColor(Color.TRANSPARENT);
                    int offscreenSave = portableBlurCanvas.save();
                    try {
                        portableBlurCanvas.scale(
                                portableBlurBitmap.getWidth() / portableBlurDestination.width(),
                                portableBlurBitmap.getHeight() / portableBlurDestination.height());
                        portableBlurCanvas.translate(-portableBlurDestination.left, -portableBlurDestination.top);
                        drawBackdropSource(portableBlurCanvas);
                    } finally {
                        portableBlurCanvas.restoreToCount(offscreenSave);
                    }
                    blurPortableCapture();
                    blurDirty = false;
                    lastPortableBlurMs = SystemClock.uptimeMillis();
                }
            } catch (RuntimeException | OutOfMemoryError unavailable) {
                releasePortableBlurBuffer();
                return false;
            }

            if (floating) {
                portableBlurPaint.setAlpha(244);
                canvas.drawBitmap(
                        portableBlurBitmap, null, portableBlurDestination, portableBlurPaint);
                portableBlurPaint.setAlpha(255);
                return true;
            }

            // Two blur strengths under separate fades, so the strip sharpens gradually downwards.
            drawPortableLevel(canvas, portableSoftBitmap, portableSoftMask);
            drawPortableLevel(canvas, portableBlurBitmap, blurMaskShader);
            return true;
        }

        private void blurPortableCapture() {
            float scaleX = portableBlurBitmap.getWidth() / portableBlurDestination.width();
            float scaleY = portableBlurBitmap.getHeight() / portableBlurDestination.height();
            float sigma = BlurTier.sigmaForRadius(backdropBlurRadius());
            float remaining = sigma;
            if (portableSoftBitmap != null) {
                float soft = sigma * 0.26f;
                portableBlur.apply(portableBlurBitmap, soft * scaleX, soft * scaleY);
                portableBlur.copyLastResultTo(portableSoftBitmap);
                remaining = (float) Math.sqrt(sigma * sigma - soft * soft);
            }
            portableBlur.apply(portableBlurBitmap, remaining * scaleX, remaining * scaleY);
        }

        private void drawPortableLevel(Canvas canvas, Bitmap level, Shader mask) {
            if (level == null || mask == null) return;
            int layer = canvas.saveLayer(0, 0, getWidth(), getHeight(), null);
            portableBlurPaint.setAlpha(255);
            canvas.drawBitmap(level, null, portableBlurDestination, portableBlurPaint);
            blurMaskPaint.setShader(mask);
            blurMaskPaint.setAlpha(255);
            blurMaskPaint.setXfermode(portableBlurMaskMode);
            canvas.drawRect(0, 0, getWidth(), getHeight(), blurMaskPaint);
            blurMaskPaint.setXfermode(null);
            blurMaskPaint.setShader(null);
            canvas.restoreToCount(layer);
        }

        private boolean ensurePortableBlurBuffer() {
            float radius = backdropBlurRadius();
            int gutter = (int) Math.ceil(radius * 2f);
            if (floating) portableBlurDestination.set(-gutter, -gutter,
                    getWidth() + gutter, getHeight() + gutter);
            else portableBlurDestination.set(0, 0, getWidth(), getHeight() + gutter);
            int width = Math.max(1, (int) Math.ceil(portableBlurDestination.width() / PORTABLE_DOWNSAMPLE));
            int height = Math.max(1, (int) Math.ceil(portableBlurDestination.height() / PORTABLE_DOWNSAMPLE));
            if (portableBlurBitmap != null
                    && !portableBlurBitmap.isRecycled()
                    && portableBlurBitmap.getWidth() == width
                    && portableBlurBitmap.getHeight() == height
                    && portableBlurCanvas != null) {
                return true;
            }
            releasePortableBlurBuffer();
            try {
                portableBlurBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                portableBlurCanvas = new Canvas(portableBlurBitmap);
                portableSoftBitmap = floating ? null
                        : Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                blurDirty = true;
                return true;
            } catch (Throwable ignored) {
                releasePortableBlurBuffer();
                return false;
            }
        }

        private void releasePortableBlurBuffer() {
            portableBlur.release();
            portableBlurCanvas = null;
            // A recorded hardware canvas may still reference the previous bitmap.
            portableBlurBitmap = null;
            portableSoftBitmap = null;
            blurDirty = true;
        }

        private float backdropBlurRadius() {
            return Math.min(80f, getResources().getDisplayMetrics().density * (floating ? 20f : 18f));
        }
    }

    @androidx.annotation.RequiresApi(31)
    static final class Api31OplusHeaderBlur {
        private static java.lang.reflect.Method setBackgroundEffect;

        private Api31OplusHeaderBlur() { }

        static boolean apply(View target) {
            if (target == null) return false;
            try {
                Class<?> effectFactory = Class.forName("com.oplus.graphics.OplusRenderEffect");
                java.lang.reflect.Method create = effectFactory.getMethod(
                        "createGradientBlurEffect",
                        float.class, float.class, boolean.class, float.class,
                        int.class, int.class, int.class);
                Object effect = create.invoke(null, 60f, 0f, true, 3f, 1, 0, 0);
                if (effect == null) return false;

                Class<?> backgroundRenderer = Class.forName(
                        "com.oplus.view.OplusViewBackgroundRenderEffect");
                for (java.lang.reflect.Method method : backgroundRenderer.getMethods()) {
                    Class<?>[] parameters = method.getParameterTypes();
                    if ("setBackgroundRenderEffect".equals(method.getName())
                            && java.lang.reflect.Modifier.isStatic(method.getModifiers())
                            && parameters.length == 2 && parameters[0].isInstance(effect)
                            && parameters[1].isInstance(target)) {
                        setBackgroundEffect = method;
                        method.invoke(null, effect, target);
                        return true;
                    }
                }
                Log.d(LOG_TAG, "header blur=fallback (method unavailable)");
            } catch (Throwable ignored) {
                Log.d(LOG_TAG, "header blur=fallback ("
                        + ignored.getClass().getSimpleName() + ")");
                setBackgroundEffect = null;
            }
            return false;
        }

        static void clear(View target) {
            if (target == null || setBackgroundEffect == null) return;
            try {
                setBackgroundEffect.invoke(null, null, target);
            } catch (Throwable ignored) {
            }
        }
    }

    /** Progressive header and dock glass, built from render effects or, below Android 12, layers. */
    @androidx.annotation.RequiresApi(29)
    static final class GpuHeaderBlur {
        private static final int LEVELS = 4;
        private static final float CAPTURE_SCALE = 0.5f;
        private static final float[] LEVEL_RADII_DP = {2.5f, 6.5f, 13.0f, 22.0f};
        private static final float[] LEVEL_SCALES = {0.5f, 0.5f, 0.35f, 0.25f};
        private static final float[] FADE_START_FRAC = {0.90f, 0.80f, 0.68f, 0.56f};
        private static final float[] FADE_END_FRAC = {1.00f, 0.94f, 0.86f, 0.76f};
        private static final float[] BAND_TOP_FRAC = {0.78f, 0.66f, 0.54f, 0.00f};
        private static final float[] BAND_BOT_FRAC = {1.00f, 0.95f, 0.87f, 0.77f};
        private static final float HEADER_SATURATION = 1.08f;
        private static final float DOCK_SATURATION = 1.15f;
        private static final float DOCK_ALPHA = 244f / 255f;

        private static final class State {
            final boolean effects;
            final Paint capturePaint = new Paint(Paint.FILTER_BITMAP_FLAG);
            /** The sharp backdrop, rasterized once and shared by every blur level. */
            final android.graphics.RenderNode capture = new android.graphics.RenderNode("ZwerkGlassCapture");
            final android.graphics.RenderNode composite = new android.graphics.RenderNode("ZwerkGlassProgressive");
            final android.graphics.RenderNode[] levels = new android.graphics.RenderNode[LEVELS];
            final float[] levelRadii = new float[LEVELS];
            final LinearGradient[] masks = new LinearGradient[LEVELS];
            LayerBlur layerBlur;
            int maskHeight = -1;
            int width = -1;
            int height = -1;
            int scrollY = Integer.MIN_VALUE;

            State(boolean effects) {
                this.effects = effects;
                capture.setUseCompositingLayer(true, capturePaint);
                composite.setUseCompositingLayer(true, null);
            }

            boolean needsRecord(int width, int height, int scrollY) {
                boolean changed = this.width != width || this.height != height || this.scrollY != scrollY;
                this.width = width;
                this.height = height;
                this.scrollY = scrollY;
                return changed;
            }

            void discard() {
                capture.discardDisplayList();
                composite.discardDisplayList();
                for (android.graphics.RenderNode level : levels) {
                    if (level != null) level.discardDisplayList();
                }
                if (layerBlur != null) layerBlur.release();
            }
        }

        private GpuHeaderBlur() { }

        static void discard(Object state) {
            if (state instanceof State) ((State) state).discard();
        }

        static boolean draw(HeaderGlassView owner, Canvas canvas, boolean refresh, boolean effects) {
            State state = (State) owner.gpuBlurState;
            if (state == null || state.effects != effects) {
                if (state != null) state.discard();
                state = new State(effects);
                owner.gpuBlurState = state;
                refresh = true;
            }
            int scrollY = owner.source != null ? owner.source.getScrollY() : 0;
            refresh |= state.needsRecord(owner.getWidth(), owner.getHeight(), scrollY);
            if (owner.floating) drawDock(owner, state, canvas, refresh);
            else drawHeader(owner, state, canvas, refresh);
            return true;
        }

        private static void drawHeader(HeaderGlassView owner, State state, Canvas canvas, boolean refresh) {
            int width = owner.getWidth();
            int height = owner.getHeight();
            if (state.maskHeight != height) {
                for (int i = 0; i < LEVELS; i++) {
                    state.masks[i] = smoothVerticalFade(
                            FADE_START_FRAC[i] * height, FADE_END_FRAC[i] * height);
                }
                state.maskHeight = height;
                refresh = true;
            }
            if (refresh || !state.composite.hasDisplayList()) {
                float density = owner.getResources().getDisplayMetrics().density;
                float maxRadius = levelRadius(density, LEVELS - 1);
                int captureHeight = height + Math.max(4, (int) Math.ceil(maxRadius * 2f));
                if (state.effects) {
                    captureOnce(state, width, captureHeight, owner::drawBackdropSource);
                    for (int i = 0; i < LEVELS; i++) {
                        recordEffectLevel(state, i, width, captureHeight, LEVEL_SCALES[i],
                                levelRadius(density, i), HEADER_SATURATION, 1f);
                    }
                } else {
                    if (state.layerBlur == null) {
                        float[] strengths = new float[LEVELS];
                        for (int i = 0; i < LEVELS; i++) {
                            strengths[i] = BlurTier.sigmaForRadius(levelRadius(density, i))
                                    / BlurTier.sigmaForRadius(maxRadius);
                        }
                        state.layerBlur = new LayerBlur(
                                "ZwerkHeaderBlur", HEADER_SATURATION, 0.5f, strengths);
                    }
                    state.layerBlur.record(width, captureHeight,
                            BlurTier.sigmaForRadius(maxRadius), 0d, state.scrollY,
                            target -> owner.drawSkyBackdrop(target, false),
                            owner::drawBackdropSource);
                }
                recordComposite(owner, state, width, height, captureHeight, density);
            }
            canvas.drawRenderNode(state.composite);
        }

        private static void recordComposite(HeaderGlassView owner, State state,
                int width, int height, int captureHeight, float density) {
            state.composite.setPosition(0, 0, width, height);
            android.graphics.RecordingCanvas canvas = state.composite.beginRecording(width, height);
            Paint mask = owner.blurMaskPaint;
            mask.setAntiAlias(false);
            mask.setAlpha(255);
            mask.setBlendMode(android.graphics.BlendMode.DST_IN);
            try {
                for (int i = 0; i < LEVELS; i++) {
                    float top = (float) Math.floor(BAND_TOP_FRAC[i] * height);
                    float bottom = (float) Math.min(height, Math.ceil(BAND_BOT_FRAC[i] * height) + 2.0);
                    if (bottom <= top) continue;
                    int layer = canvas.saveLayer(0f, top, width, bottom, null);
                    if (state.effects) {
                        drawLevel(canvas, state.levels[i], width, captureHeight);
                    } else {
                        state.layerBlur.draw(canvas, i);
                    }
                    mask.setShader(state.masks[i]);
                    canvas.drawRect(0f, top - 1f, width, bottom + 1f, mask);
                    canvas.restoreToCount(layer);
                }
            } finally {
                mask.setBlendMode(null);
                mask.setShader(null);
                mask.setAntiAlias(true);
                state.composite.endRecording();
            }
        }

        private static void drawDock(HeaderGlassView owner, State state, Canvas canvas, boolean refresh) {
            float radius = owner.backdropBlurRadius();
            int gutter = Math.round(radius * 2f);
            int width = owner.getWidth() + gutter * 2;
            int height = owner.getHeight() + gutter * 2;
            LayerSource source = target -> {
                target.translate(gutter, gutter);
                owner.drawBackdropSource(target);
            };
            boolean recorded = state.effects
                    ? state.levels[0] != null && state.levels[0].hasDisplayList()
                    : state.layerBlur != null && state.layerBlur.isRecorded(width, height);
            if (refresh || !recorded) {
                if (state.effects) {
                    captureOnce(state, width, height, source);
                    recordEffectLevel(state, 0, width, height, CAPTURE_SCALE,
                            radius, DOCK_SATURATION, DOCK_ALPHA);
                } else {
                    if (state.layerBlur == null) {
                        state.layerBlur = new LayerBlur("ZwerkDockBlur", DOCK_SATURATION, 0.5f);
                        state.layerBlur.setAlpha(DOCK_ALPHA);
                    }
                    state.layerBlur.record(width, height, BlurTier.sigmaForRadius(radius),
                            0d, state.scrollY, null, source::draw);
                }
            }
            int save = canvas.save();
            canvas.translate(-gutter, -gutter);
            if (state.effects) drawLevel(canvas, state.levels[0], width, height);
            else state.layerBlur.draw(canvas);
            canvas.restoreToCount(save);
        }

        private interface LayerSource {
            void draw(Canvas canvas);
        }

        private static void captureOnce(State state, int width, int height, LayerSource source) {
            int captureWidth = Math.max(1, Math.round(width * CAPTURE_SCALE));
            int captureHeight = Math.max(1, Math.round(height * CAPTURE_SCALE));
            state.capture.setPosition(0, 0, captureWidth, captureHeight);
            android.graphics.RecordingCanvas canvas =
                    state.capture.beginRecording(captureWidth, captureHeight);
            try {
                canvas.scale(captureWidth / (float) width, captureHeight / (float) height);
                source.draw(canvas);
            } finally {
                state.capture.endRecording();
            }
        }

        private static void recordEffectLevel(State state, int index, int width, int height,
                float scale, float radius, float saturation, float alpha) {
            if (Build.VERSION.SDK_INT < 31) return;
            int levelWidth = Math.max(1, Math.round(width * scale));
            int levelHeight = Math.max(1, Math.round(height * scale));
            android.graphics.RenderNode level = state.levels[index];
            if (level == null) {
                level = new android.graphics.RenderNode("ZwerkGlassLevel" + index);
                level.setAlpha(alpha);
                state.levels[index] = level;
                state.levelRadii[index] = -1f;
            }
            if (state.levelRadii[index] != radius * scale) {
                state.levelRadii[index] = radius * scale;
                Api31Effects.setVibrantBlur(level, radius * scale, saturation);
            }
            level.setPosition(0, 0, levelWidth, levelHeight);
            android.graphics.RecordingCanvas canvas = level.beginRecording(levelWidth, levelHeight);
            try {
                canvas.scale(levelWidth / (float) state.capture.getWidth(),
                        levelHeight / (float) state.capture.getHeight());
                canvas.drawRenderNode(state.capture);
            } finally {
                level.endRecording();
            }
        }

        private static void drawLevel(Canvas canvas, android.graphics.RenderNode level,
                int width, int height) {
            int save = canvas.save();
            canvas.scale(width / (float) level.getWidth(), height / (float) level.getHeight());
            canvas.drawRenderNode(level);
            canvas.restoreToCount(save);
        }

        private static float levelRadius(float density, int level) {
            return Math.min(80f, density * LEVEL_RADII_DP[level]);
        }

        private static LinearGradient smoothVerticalFade(float fullEndY, float zeroEndY) {
            float spanEnd = Math.max(fullEndY + 1f, zeroEndY);
            return new LinearGradient(
                    0f, fullEndY, 0f, spanEnd,
                    new int[]{
                            Color.WHITE,
                            Color.argb(233, 255, 255, 255),
                            Color.argb(128, 255, 255, 255),
                            Color.argb(22, 255, 255, 255),
                            Color.TRANSPARENT
                    },
                    new float[]{0f, 0.20f, 0.50f, 0.80f, 1f},
                    Shader.TileMode.CLAMP);
        }
    }

    @androidx.annotation.RequiresApi(31)
    private static final class Api31Effects {
        private Api31Effects() { }

        static void setVibrantBlur(android.graphics.RenderNode node, float radius, float saturation) {
            android.graphics.RenderEffect blur = android.graphics.RenderEffect.createBlurEffect(
                    Math.max(0.1f, radius), Math.max(0.1f, radius), Shader.TileMode.CLAMP);
            android.graphics.ColorMatrix matrix = new android.graphics.ColorMatrix();
            matrix.setSaturation(saturation);
            node.setRenderEffect(android.graphics.RenderEffect.createChainEffect(
                    android.graphics.RenderEffect.createColorFilterEffect(
                            new android.graphics.ColorMatrixColorFilter(matrix)), blur));
        }
    }

    private static void discardRenderNode(Object node) {
        if (Build.VERSION.SDK_INT >= 29 && node != null) Api29RenderNodes.discard(node);
    }

    @androidx.annotation.RequiresApi(29)
    private static final class Api29RenderNodes {
        static void discard(Object node) {
            if (node instanceof android.graphics.RenderNode) {
                ((android.graphics.RenderNode) node).discardDisplayList();
            }
        }
    }

    static final int SKY_TIER_IDLE = 0;
    static final int SKY_TIER_NORMAL = 1;
    static final int SKY_TIER_HIGH = 2;

    final class SkyLayout extends FrameLayout {
        private final Paint paint = new Paint(
                Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final WeatherAtmosphereRenderer atmosphere = new WeatherAtmosphereRenderer(
                getResources().getDisplayMetrics().density);
        private final Paint portableBlurPaint = new Paint(
                Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Rect sourceRect = new Rect();
        private final RectF destinationRect = new RectF();

        private SceneSpec currentSpec = new SceneSpec("day", "none", true, "Clear");
        private SceneSpec outgoingSpec;
        private Bitmap outgoingSnapshot;
        private final SkyRenderLayer ambientLayer = new SkyRenderLayer("ZwerkWeatherSky");
        private float skyRenderScale;
        private boolean ambientDirty = true;
        private long ambientRecordedNow;
        private SceneSpec ambientRecordedSpec;
        private long transitionStarted;
        private long thunderStarted;
        private boolean animationRunning = true;
        private boolean scenePaused;
        private int appliedFrameRateTier = -1;
        private long pausedAt = -1L;
        private long accumulatedPause;
        private Shader fallbackShader;
        private Shader washShader;
        private Shader nightWeatherOverlay;
        private float backgroundBlurDepth;
        private float sceneParticleOpacity = 1f;
        private Bitmap portableBlurBitmap;
        private Canvas portableBlurCanvas;
        private Object backgroundBlurNode;
        private Object backgroundBlurEffect;
        private float backgroundBlurEffectRadius = -1f;
        private int backgroundBlurNodeWidth = -1;
        private int backgroundBlurNodeHeight = -1;
        private int backgroundBlurSourceWidth = -1;
        private int backgroundBlurSourceHeight = -1;
        private long backgroundBlurLastNow = Long.MIN_VALUE;
        private SceneSpec backgroundBlurLastSpec;
        private SceneSpec backgroundBlurLastOutgoingSpec;
        private Bitmap backgroundBlurLastOutgoingSnapshot;
        private float backgroundBlurLastDepth = -1f;
        private float backgroundBlurLastRenderScale = -1f;
        private long animationFrameIntervalMs;
        private final AnimationPace.FrameScheduler frameScheduler = new AnimationPace.FrameScheduler(this);
        private boolean platformBackgroundBlurDisabled;
        private boolean layerBackgroundBlurDisabled;
        private Object backgroundLayerBlur;
        private final SoftwareBlur portableBlur = new SoftwareBlur();
        private long portableBlurLastMs = -1L;
        private float portableBlurLastDepth = -1f;
        private long portableBlurCostNs;
        private String cachedSkyBitmapKey;
        private Bitmap cachedSkyBitmap;

        SkyLayout(Context context) {
            super(context);
            skyRenderScale = new WeatherPreferences(context).skyRenderScale();
            setWillNotDraw(false);
            setClickable(false);
            setFocusable(false);
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            setChildrenDrawingOrderEnabled(false);
            atmosphere.setOnTexturesReady(() -> {
                ambientDirty = true;
                if (isAttachedToWindow()) postInvalidate();
            });
        }

        private boolean isActivelyAnimating() {
            return animationRunning && !scenePaused && animationsAllowed();
        }

        boolean hasFastMotion() {
            if (!isActivelyAnimating()) return false;
            if (transitionActive(visualNow())) return true;
            String effect = currentSpec == null ? "none" : currentSpec.effect;
            return "rain".equals(effect) || "thunder".equals(effect) || "snow".equals(effect);
        }

        void setAnimationFrameIntervalMs(long intervalMs) {
            long clamped = Math.max(0L, intervalMs);
            if (animationFrameIntervalMs == clamped) return;
            animationFrameIntervalMs = clamped;
            frameScheduler.resetPendingForIntervalChange();
            if (isActivelyAnimating() && isAttachedToWindow()) {
                scheduleNextAnimationFrame();
            }
        }

        void setSkyRenderScale(float scale) {
            float clamped = Math.max(0.25f, Math.min(1f, scale));
            if (Math.abs(skyRenderScale - clamped) < 0.001f) return;
            skyRenderScale = clamped;
            ambientLayer.release();
            backgroundBlurLastRenderScale = -1f;
            invalidate();
            if (isAttachedToWindow()) {
                if (headerGlass != null) headerGlass.requestBlurRefresh();
                if (bottomGlass != null) bottomGlass.requestBlurRefresh();
            }
        }

        private void cancelScheduledFrame() {
            frameScheduler.cancel();
        }

        private void requestAnimatedGlassRefresh() {
            long frameDelayMs = frameScheduler.nextFrameDelayMs(animationFrameIntervalMs);
            if (headerGlass != null) headerGlass.requestAnimatedBackdropRefresh(frameDelayMs);
            if (bottomGlass != null) bottomGlass.requestAnimatedBackdropRefresh(frameDelayMs);
        }

        private void scheduleNextAnimationFrame() {
            frameScheduler.schedule(animationFrameIntervalMs);
        }

        private void applyFrameRateTier(int tier) {
            if (tier <= SKY_TIER_IDLE) {
                AnimationPace.applyRequestedFrameRate(this, false, 0L);
            } else {
                AnimationPace.applyRequestedFrameRate(this, true, animationFrameIntervalMs);
            }
        }

        void setBackgroundBlurDepth(float depth) {
            float next = Math.max(0f, Math.min(1f, depth));
            // Always settle exactly on zero, or a barely visible blur keeps its GPU passes running.
            if (next == backgroundBlurDepth
                    || (next > 0f && Math.abs(next - backgroundBlurDepth) < 0.004f)) return;
            backgroundBlurDepth = next;
            invalidate();
        }

        String setScene(SceneSpec target) {
            if (target == null) return currentSpec.paletteScene();
            if (target.hasSameVisuals(currentSpec)) {
                // Keep the particle clock and fade when only hour labels change.
                currentSpec = target;
                if (tileWeatherOverlay != null) {
                    tileWeatherOverlay.setScene(currentSpec, thunderStarted + accumulatedPause);
                }
                return target.paletteScene();
            }
            SkyAssetCache.preload(getContext(), target.base, 1);
            long now = visualNow();
            boolean animate = isActivelyAnimating();
            if (!animate) {
                clearOutgoingSnapshot();
                outgoingSpec = null;
                currentSpec = target;
                transitionStarted = 0L;
                if ("thunder".equals(target.effect)) thunderStarted = now;
                if (tileWeatherOverlay != null) {
                    tileWeatherOverlay.setScene(currentSpec, thunderStarted + accumulatedPause);
                }
                applyFrameRateTier(SKY_TIER_IDLE);
                invalidate();
                return target.paletteScene();
            }

            if (transitionActive(now)) {
                Bitmap snapshot = captureCurrentVisual(now);
                clearOutgoingSnapshot();
                outgoingSnapshot = snapshot;
                outgoingSpec = snapshot == null ? currentSpec : null;
            } else {
                clearOutgoingSnapshot();
                outgoingSpec = currentSpec;
            }
            boolean enteringThunder = !"thunder".equals(currentSpec.effect)
                    && "thunder".equals(target.effect);
            currentSpec = target;
            transitionStarted = now;
            if (enteringThunder) thunderStarted = now;
            if (tileWeatherOverlay != null) {
                tileWeatherOverlay.setScene(currentSpec, thunderStarted + accumulatedPause);
            }
            if (isAttachedToWindow()) {
                requestAnimatedGlassRefresh();
            }
            scheduleNextAnimationFrame();
            return target.paletteScene();
        }

        void setSceneParticleOpacity(float opacity) {
            if (sceneParticleOpacity == opacity) return;
            sceneParticleOpacity = opacity;
            invalidate();
        }

        void setScenePaused(boolean paused) {
            if (scenePaused == paused) return;
            scenePaused = paused;
            reconcileAnimationClock(false);
        }

        void setAnimationRunning(boolean running) {
            boolean allowed = running && animationsAllowed();
            if (tileWeatherOverlay != null) tileWeatherOverlay.setAnimationRunning(allowed);
            if (animationRunning == allowed) {
                if (isActivelyAnimating()) {
                    scheduleNextAnimationFrame();
                }
                return;
            }
            animationRunning = allowed;
            reconcileAnimationClock(!allowed);
        }

        private void reconcileAnimationClock(boolean clearTransition) {
            long now = SystemClock.uptimeMillis();
            if (isActivelyAnimating()) {
                if (pausedAt >= 0L) {
                    accumulatedPause += Math.max(0L, now - pausedAt);
                    pausedAt = -1L;
                    if (tileWeatherOverlay != null) {
                        tileWeatherOverlay.setThunderStarted(thunderStarted + accumulatedPause);
                    }
                }
                if (isAttachedToWindow()) {
                    requestAnimatedGlassRefresh();
                }
                scheduleNextAnimationFrame();
            } else {
                if (pausedAt < 0L) pausedAt = now;
                cancelScheduledFrame();
                applyFrameRateTier(SKY_TIER_IDLE);
                if (clearTransition) {
                    clearOutgoingSnapshot();
                    outgoingSpec = null;
                    transitionStarted = 0L;
                    invalidate();
                }
            }
        }

        private long visualNow() {
            long now = SystemClock.uptimeMillis();
            boolean active = isActivelyAnimating();
            if (!active && pausedAt >= 0L) now = pausedAt;
            long relative = now - accumulatedPause;
            return active ? AnimationPace.quantizedUptimeMs(relative, animationFrameIntervalMs) : relative;
        }

        private boolean transitionActive(long now) {
            return (outgoingSpec != null || outgoingSnapshot != null)
                    && transitionStarted > 0L
                    && now - transitionStarted < SCENE_TRANSITION_MILLIS;
        }

        private float transitionProgress(long now) {
            if (outgoingSpec == null && outgoingSnapshot == null) return 1f;
            float linear = Math.max(0f, Math.min(1f,
                    (now - transitionStarted) / (float) SCENE_TRANSITION_MILLIS));
            return linear * linear * (3f - 2f * linear);
        }

        private Bitmap captureCurrentVisual(long now) {
            if (getWidth() <= 0 || getHeight() <= 0) return null;
            try {
                // Snapshot only interrupted fades and cap the bitmap size.
                float scale = Math.min(1f, 512f / Math.max(getWidth(), getHeight()));
                int width = Math.max(1, Math.round(getWidth() * scale));
                int height = Math.max(1, Math.round(getHeight() * scale));
                Bitmap bitmap = Bitmap.createBitmap(
                        width, height, Bitmap.Config.ARGB_8888);
                Canvas canvas = new Canvas(bitmap);
                canvas.scale(width / (float) getWidth(), height / (float) getHeight());
                drawComposite(canvas, now, false);
                return bitmap;
            } catch (Throwable ignored) {
                return null;
            }
        }

        private void clearOutgoingSnapshot() {
            // RenderNode may hold the old bitmap; let it be collected after that reference is released.
            outgoingSnapshot = null;
        }

        void release() {
            animationRunning = false;
            scenePaused = true;
            cancelScheduledFrame();
            if (tileWeatherOverlay != null) tileWeatherOverlay.release();
            applyFrameRateTier(SKY_TIER_IDLE);
            ambientLayer.release();
            outgoingSpec = null;
            transitionStarted = 0L;
            clearOutgoingSnapshot();
            releasePortableBackgroundBlurBuffer();
            releaseBackgroundLayerBlur();
            discardRenderNode(backgroundBlurNode);
            backgroundBlurNode = null;
            backgroundBlurEffect = null;
            backgroundBlurEffectRadius = -1f;
            backgroundBlurNodeWidth = -1;
            backgroundBlurNodeHeight = -1;
            backgroundBlurSourceWidth = -1;
            backgroundBlurSourceHeight = -1;
            backgroundBlurLastRenderScale = -1f;
            cachedSkyBitmapKey = null;
            cachedSkyBitmap = null;
            fallbackShader = null;
            washShader = null;
            nightWeatherOverlay = null;
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            if (w != oldw || h != oldh) {
                ambientLayer.release();
                releasePortableBackgroundBlurBuffer();
                releaseBackgroundLayerBlur();
                backgroundBlurNode = null;
                backgroundBlurEffect = null;
                backgroundBlurEffectRadius = -1f;
                backgroundBlurNodeWidth = -1;
                backgroundBlurNodeHeight = -1;
                backgroundBlurSourceWidth = -1;
                backgroundBlurSourceHeight = -1;
                backgroundBlurLastRenderScale = -1f;
            }
            if (w <= 0 || h <= 0) return;
            atmosphere.onSizeChanged(w, h);
            fallbackShader = new LinearGradient(
                    0, 0, 0, h,
                    new int[]{Color.rgb(12, 89, 205), Color.rgb(80, 151, 235), Color.rgb(218, 231, 248)},
                    new float[]{0f, 0.52f, 1f},
                    Shader.TileMode.CLAMP);
            washShader = new LinearGradient(
                    0, 0, 0, h,
                    new int[]{Color.argb(58, 0, 35, 104), Color.argb(12, 18, 70, 150), Color.argb(28, 12, 60, 130)},
                    new float[]{0f, 0.56f, 1f},
                    Shader.TileMode.CLAMP);
            nightWeatherOverlay = new LinearGradient(
                    0, 0, 0, h,
                    new int[]{Color.argb(152, 1, 5, 16), Color.argb(128, 2, 9, 24), Color.argb(148, 1, 5, 14)},
                    new float[]{0f, 0.55f, 1f},
                    Shader.TileMode.CLAMP);
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent event) {
            return false;
        }

        @Override
        protected void onDetachedFromWindow() {
            cancelScheduledFrame();
            super.onDetachedFromWindow();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (getWidth() <= 0 || getHeight() <= 0) return;
            if (animationRunning && !animationsAllowed()) {
                setAnimationRunning(false);
            }
            long now = visualNow();
            boolean recorded = recordAmbientLayer(canvas, now);
            boolean backgroundDrawn = false;
            if (backgroundBlurDepth > 0.002f
                    && Build.VERSION.SDK_INT >= 31 && BlurTier.effect()
                    && !platformBackgroundBlurDisabled
                    && canvas.isHardwareAccelerated()) {
                try {
                    backgroundDrawn = Api31BackgroundBlur.draw(this, canvas, now);
                } catch (Throwable ignored) {
                    platformBackgroundBlurDisabled = true;
                    backgroundBlurNode = null;
                    backgroundBlurEffect = null;
                    backgroundBlurEffectRadius = -1f;
                    backgroundBlurNodeWidth = -1;
                    backgroundBlurNodeHeight = -1;
                    backgroundBlurSourceWidth = -1;
                    backgroundBlurSourceHeight = -1;
                    backgroundBlurLastRenderScale = -1f;
                }
            }
            if (!backgroundDrawn && backgroundBlurDepth > 0.002f) {
                backgroundDrawn = drawLayerBlurredBackground(canvas, now);
            }
            if (!backgroundDrawn) {
                if (backgroundBlurDepth > 0.002f) {
                    drawPortableBlurredComposite(canvas, now, true);
                } else {
                    if (!recorded || !ambientLayer.drawRecorded(canvas, getWidth(), getHeight())) {
                        drawAmbientComposite(canvas, now);
                    }
                    drawParticleComposite(canvas, now);
                }
            }
            if (transitionProgress(now) >= 1f
                    && (outgoingSpec != null || outgoingSnapshot != null)) {
                finishCompositeTransition();
            }
            if (isActivelyAnimating() && isAttachedToWindow()) {
                requestAnimatedGlassRefresh();
                scheduleNextAnimationFrame();
            } else {
                cancelScheduledFrame();
            }
        }

        /** Redraws between two animation frames, such as while scrolling, reuse the last recording. */
        private boolean recordAmbientLayer(Canvas canvas, long now) {
            boolean transitioning = outgoingSpec != null || outgoingSnapshot != null;
            if (!ambientDirty && !transitioning && canvas.isHardwareAccelerated()
                    && ambientRecordedNow == now && ambientRecordedSpec == currentSpec
                    && ambientLayer.hasRecording(getWidth(), getHeight())) {
                return true;
            }
            boolean recorded = ambientLayer.record(
                    getWidth(), getHeight(), skyRenderScale, canvas.isHardwareAccelerated(),
                    target -> drawAmbientComposite(target, now));
            ambientDirty = transitioning || !recorded;
            ambientRecordedNow = now;
            ambientRecordedSpec = currentSpec;
            return recorded;
        }

        void drawBackdropForHeader(Canvas canvas, boolean unblurred) {
            if (canvas == null || getWidth() <= 0 || getHeight() <= 0) return;
            // Capture raw leaves so the dock never feeds its blurred output back into itself.
            if (!unblurred && backgroundBlurDepth > 0.002f) {
                if (Build.VERSION.SDK_INT >= 31 && BlurTier.effect() && canvas.isHardwareAccelerated()
                        && !platformBackgroundBlurDisabled
                        && Api31BackgroundBlur.drawPublished(this, canvas)) return;
                if (Build.VERSION.SDK_INT >= 29 && canvas.isHardwareAccelerated()
                        && backgroundLayerBlur != null
                        && ((LayerBlur) backgroundLayerBlur).isRecorded(getWidth(), getHeight())) {
                    ((LayerBlur) backgroundLayerBlur).draw(canvas);
                    return;
                }
                drawPortableBlurredComposite(canvas, visualNow(), false);
                return;
            }
            long now = visualNow();
            if (ambientLayer.drawRecorded(canvas, getWidth(), getHeight())) {
                drawParticleComposite(canvas, now);
                return;
            }
            drawComposite(canvas, now, false);
        }

        /** Android 10 and 11, and any device whose render effects fail. */
        private boolean drawLayerBlurredBackground(Canvas canvas, long now) {
            if (Build.VERSION.SDK_INT < 29 || !BlurTier.layers() || layerBackgroundBlurDisabled
                    || !canvas.isHardwareAccelerated()) return false;
            try {
                LayerBlur blur = (LayerBlur) backgroundLayerBlur;
                if (blur == null) {
                    blur = new LayerBlur("ZwerkBackgroundBlur", 1f, 0.5f);
                    backgroundLayerBlur = blur;
                }
                float radius = backgroundBlurRadius(
                        getResources().getDisplayMetrics().density, backgroundBlurDepth);
                blur.record(getWidth(), getHeight(), BlurTier.sigmaForRadius(radius), target -> {
                    if (!ambientLayer.drawRecorded(target, getWidth(), getHeight())) {
                        drawAmbientComposite(target, now);
                    }
                    drawParticleComposite(target, now);
                });
                blur.draw(canvas);
                return true;
            } catch (Throwable unavailable) {
                layerBackgroundBlurDisabled = true;
                releaseBackgroundLayerBlur();
                return false;
            }
        }

        private void releaseBackgroundLayerBlur() {
            if (Build.VERSION.SDK_INT >= 29 && backgroundLayerBlur != null) {
                ((LayerBlur) backgroundLayerBlur).release();
            }
            backgroundLayerBlur = null;
        }

        /** The header and dock only sample the blur the sky already made for this frame. */
        private void drawPortableBlurredComposite(Canvas canvas, long now, boolean ownFrame) {
            if (!ensurePortableBackgroundBlurBuffer()) {
                drawComposite(canvas, now, true);
                return;
            }
            // The small capture is already soft, so a light blur fades in over the sharp sky.
            float strength = Math.min(1f, easeBackgroundBlurDepth(backgroundBlurDepth) * 4f);
            boolean drawSharpLayer = strength < 0.995f;
            boolean depthChanged = Math.abs(portableBlurLastDepth - backgroundBlurDepth) > 0.02f;
            boolean animating = isActivelyAnimating();
            boolean frameChanged = now != portableBlurLastMs || !animating;
            // Follows the animation setting, but a slow processor may skip updates: this blur never
            // takes more than about a quarter of the time, so scrolling stays smooth.
            long sinceLastMs = now - portableBlurLastMs;
            boolean tooSoon = animating && sinceLastMs >= 0L
                    && sinceLastMs * 1_000_000L < portableBlurCostNs * 4L;
            if (portableBlurLastMs < 0L || (ownFrame && !tooSoon && (depthChanged || frameChanged))) {
                long startedNs = System.nanoTime();
                portableBlurLastMs = now;
                portableBlurLastDepth = backgroundBlurDepth;
                float scaleX = portableBlurBitmap.getWidth() / (float) getWidth();
                float scaleY = portableBlurBitmap.getHeight() / (float) getHeight();
                portableBlurBitmap.eraseColor(Color.TRANSPARENT);
                int offscreenSave = portableBlurCanvas.save();
                portableBlurCanvas.scale(scaleX, scaleY);
                drawComposite(portableBlurCanvas, now, false);
                portableBlurCanvas.restoreToCount(offscreenSave);
                float sigma = BlurTier.sigmaForRadius(backgroundBlurRadius(
                        getResources().getDisplayMetrics().density, backgroundBlurDepth));
                portableBlur.apply(portableBlurBitmap, sigma * scaleX, sigma * scaleY);
                long costNs = System.nanoTime() - startedNs;
                portableBlurCostNs = portableBlurCostNs == 0L
                        ? costNs : (portableBlurCostNs * 3L + costNs) / 4L;
            }

            if (drawSharpLayer) drawComposite(canvas, now, true);
            destinationRect.set(0, 0, getWidth(), getHeight());
            portableBlurPaint.setAlpha(Math.round(255f * strength));
            canvas.drawBitmap(portableBlurBitmap, null, destinationRect, portableBlurPaint);
            portableBlurPaint.setAlpha(255);
        }

        private boolean ensurePortableBackgroundBlurBuffer() {
            int width = Math.max(1, (getWidth() + 7) / 8);
            int height = Math.max(1, (getHeight() + 7) / 8);
            if (portableBlurBitmap != null
                    && !portableBlurBitmap.isRecycled()
                    && portableBlurBitmap.getWidth() == width
                    && portableBlurBitmap.getHeight() == height
                    && portableBlurCanvas != null) {
                return true;
            }
            releasePortableBackgroundBlurBuffer();
            try {
                portableBlurBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                portableBlurCanvas = new Canvas(portableBlurBitmap);
                return true;
            } catch (Throwable ignored) {
                releasePortableBackgroundBlurBuffer();
                return false;
            }
        }

        private void releasePortableBackgroundBlurBuffer() {
            portableBlur.release();
            portableBlurLastMs = -1L;
            portableBlurCanvas = null;
            // An already recorded hardware frame can still hold this bitmap.
            portableBlurBitmap = null;
        }

        @Override
        protected void dispatchDraw(Canvas canvas) {
            // Keep effects in onDraw so child controls stay above them.
            super.dispatchDraw(canvas);
        }

        private void drawComposite(Canvas canvas, long now, boolean cleanupFinished) {
            float progress = transitionProgress(now);
            drawAmbientComposite(canvas, now);
            drawParticleComposite(canvas, now);
            if (cleanupFinished && progress >= 1f) finishCompositeTransition();
        }

        private void drawAmbientComposite(Canvas canvas, long now) {
            float w = getWidth();
            float h = getHeight();
            float progress = transitionProgress(now);
            boolean transitioning = outgoingSpec != null || outgoingSnapshot != null;

            if (outgoingSnapshot != null) {
                paint.setShader(null);
                paint.setAlpha(255);
                destinationRect.set(0, 0, w, h);
                canvas.drawBitmap(outgoingSnapshot, null, destinationRect, paint);
            } else if (outgoingSpec != null) {
                drawAmbientSceneLayer(canvas, outgoingSpec, 255, now);
            }

            if (!transitioning) {
                drawAmbientSceneLayer(canvas, currentSpec, 255, now);
            } else {
                drawAmbientSceneLayer(canvas, currentSpec, Math.round(progress * 255f), now);
            }
        }

        private void drawParticleComposite(Canvas canvas, long now) {
            float progress = transitionProgress(now);
            boolean transitioning = outgoingSpec != null || outgoingSnapshot != null;
            if (outgoingSnapshot == null && outgoingSpec != null) {
                drawParticleSceneLayer(canvas, outgoingSpec, 1f - progress, now,
                        "thunder".equals(outgoingSpec.effect));
            }
            if (!transitioning) {
                drawParticleSceneLayer(canvas, currentSpec, 1f, now, true);
            } else {
                drawParticleSceneLayer(canvas, currentSpec, progress, now, progress >= 0.88f);
            }
        }

        private void finishCompositeTransition() {
            outgoingSpec = null;
            clearOutgoingSnapshot();
            transitionStarted = 0L;
        }

        private void drawAmbientSceneLayer(
                Canvas canvas, SceneSpec spec, int layerAlpha, long now) {
            if (spec == null || layerAlpha <= 0) return;
            int save = layerAlpha >= 255 ? canvas.save() : canvas.saveLayerAlpha(
                    0, 0, getWidth(), getHeight(),
                    Math.max(0, Math.min(255, layerAlpha)));
            Bitmap base = bitmapFor(spec.base);
            if (base != null) drawCover(canvas, base, getWidth(), getHeight(), 255, now);
            else {
                paint.setShader(fallbackShader);
                canvas.drawRect(0, 0, getWidth(), getHeight(), paint);
            }

            if (spec.daytime) {
                paint.setStyle(Paint.Style.FILL);
                paint.setShader(washShader);
                canvas.drawRect(0, 0, getWidth(), getHeight(), paint);
                paint.setShader(null);
            }

            if (!spec.daytime
                    && ("rain".equals(spec.effect)
                    || "snow".equals(spec.effect)
                    || "thunder".equals(spec.effect))) {
                paint.setShader(nightWeatherOverlay);
                canvas.drawRect(0, 0, getWidth(), getHeight(), paint);
                paint.setShader(null);
            }

            // The paused sky keeps its full shading. Only precipitation fades with the sheet.
            atmosphere.drawAmbientPass(canvas, getWidth(), getHeight(), now, spec, animationRunning);
            canvas.restoreToCount(save);
        }

        private void drawParticleSceneLayer(
                Canvas canvas, SceneSpec spec, float alphaFactor, long now, boolean allowLightning) {
            if (spec == null) return;
            float sceneAlpha = Math.max(0f, Math.min(1f, alphaFactor));
            if (sceneAlpha <= 0f) return;
            atmosphere.drawForegroundPass(canvas, getWidth(), getHeight(), now, spec,
                    sceneAlpha, sceneParticleOpacity * sceneAlpha, thunderStarted,
                    isActivelyAnimating() && allowLightning);
        }

        private Bitmap bitmapFor(String base) {
            if (base == null) return null;
            if (base.equals(cachedSkyBitmapKey) && cachedSkyBitmap != null && !cachedSkyBitmap.isRecycled()) {
                return cachedSkyBitmap;
            }
            Bitmap resolved = SkyAssetCache.get(getContext(), base, 1);
            cachedSkyBitmapKey = base;
            cachedSkyBitmap = resolved;
            return resolved;
        }

        private void drawCover(Canvas canvas, Bitmap bitmap, float w, float h, int alpha,
                long now) {
            SkyAssetCache.drawCover(canvas, bitmap, w, h, alpha, now, true,
                    sourceRect, destinationRect, paint);
        }

    }

    static final float FORECAST_BACKGROUND_BLUR_DEPTH = 0.25f;

    static float easeBackgroundBlurDepth(float depth) {
        float t = Math.max(0f, Math.min(1f, depth));
        return t * t * (3f - 2f * t);
    }

    static float backgroundBlurRadius(float density, float depth) {
        return Math.max(0.1f, Math.round(easeBackgroundBlurDepth(depth) * density * 48f) / 2f);
    }

    @androidx.annotation.RequiresApi(31)
    static final class Api31BackgroundBlur {
        private Api31BackgroundBlur() { }

        static boolean drawPublished(SkyLayout owner, Canvas canvas) {
            android.graphics.RenderNode node = (android.graphics.RenderNode) owner.backgroundBlurNode;
            int width = owner.getWidth();
            int height = owner.getHeight();
            if (node == null || !node.hasDisplayList()
                    || width <= 0 || height <= 0
                    || owner.backgroundBlurSourceWidth != width
                    || owner.backgroundBlurSourceHeight != height
                    || owner.backgroundBlurNodeWidth <= 0 || owner.backgroundBlurNodeHeight <= 0
                    || node.getWidth() != owner.backgroundBlurNodeWidth
                    || node.getHeight() != owner.backgroundBlurNodeHeight) {
                return false;
            }
            int save = canvas.save();
            if (owner.backgroundBlurNodeWidth != width || owner.backgroundBlurNodeHeight != height) {
                canvas.scale(width / (float) owner.backgroundBlurNodeWidth,
                        height / (float) owner.backgroundBlurNodeHeight);
            }
            canvas.drawRenderNode(node);
            canvas.restoreToCount(save);
            return true;
        }

        static boolean draw(SkyLayout owner, Canvas canvas, long now) {
            if (owner == null || !canvas.isHardwareAccelerated()) {
                return false;
            }
            int width = owner.getWidth();
            int height = owner.getHeight();
            if (width <= 0 || height <= 0) return false;

            float density = owner.getResources().getDisplayMetrics().density;
            float fullRadius = backgroundBlurRadius(density, owner.backgroundBlurDepth);
            float blurScale = fullRadius >= Math.max(12f, density * 5f) ? 0.5f : 1f;
            float scale = Math.min(blurScale, owner.skyRenderScale);
            int blurW = WeatherPreferences.scaledDimension(width, scale);
            int blurH = WeatherPreferences.scaledDimension(height, scale);
            float effectRadius = Math.max(0.1f,
                    Math.round(fullRadius * (blurW / (float) width) * 2f) / 2f);

            android.graphics.RenderNode node =
                    owner.backgroundBlurNode instanceof android.graphics.RenderNode
                            ? (android.graphics.RenderNode) owner.backgroundBlurNode
                            : null;
            if (node == null) {
                node = new android.graphics.RenderNode("ZwerkWeatherBackground");
                owner.backgroundBlurNode = node;
            }
            boolean needsRecord = !node.hasDisplayList()
                    || owner.backgroundBlurNodeWidth != blurW
                    || owner.backgroundBlurNodeHeight != blurH
                    || owner.backgroundBlurSourceWidth != width
                    || owner.backgroundBlurSourceHeight != height
                    || owner.backgroundBlurLastNow != now
                    || owner.backgroundBlurLastSpec != owner.currentSpec
                    || owner.backgroundBlurLastOutgoingSpec != owner.outgoingSpec
                    || owner.backgroundBlurLastOutgoingSnapshot != owner.outgoingSnapshot
                    || Math.abs(owner.backgroundBlurLastDepth - owner.backgroundBlurDepth) >= 0.002f
                    || Math.abs(owner.backgroundBlurLastRenderScale - owner.skyRenderScale) >= 0.001f;
            if (needsRecord) {
                node.setPosition(0, 0, blurW, blurH);
                android.graphics.RecordingCanvas recording = node.beginRecording(blurW, blurH);
                // Keep outgoing bitmaps alive until drawRenderNode submits the deferred recording.
                try {
                    if (blurW != width || blurH != height) {
                        recording.scale(blurW / (float) width, blurH / (float) height);
                    }
                    if (!owner.ambientLayer.drawRecorded(recording, width, height)) {
                        owner.drawAmbientComposite(recording, now);
                    }
                    owner.drawParticleComposite(recording, now);
                } finally {
                    node.endRecording();
                }

                owner.backgroundBlurNodeWidth = blurW;
                owner.backgroundBlurNodeHeight = blurH;
                owner.backgroundBlurSourceWidth = width;
                owner.backgroundBlurSourceHeight = height;
                owner.backgroundBlurLastNow = now;
                owner.backgroundBlurLastSpec = owner.currentSpec;
                owner.backgroundBlurLastOutgoingSpec = owner.outgoingSpec;
                owner.backgroundBlurLastOutgoingSnapshot = owner.outgoingSnapshot;
                owner.backgroundBlurLastDepth = owner.backgroundBlurDepth;
                owner.backgroundBlurLastRenderScale = owner.skyRenderScale;
            }

            android.graphics.RenderEffect effect =
                    owner.backgroundBlurEffect instanceof android.graphics.RenderEffect
                            ? (android.graphics.RenderEffect) owner.backgroundBlurEffect
                            : null;
            if (effect == null || Math.abs(effectRadius - owner.backgroundBlurEffectRadius) >= 0.5f) {
                effect = android.graphics.RenderEffect.createBlurEffect(
                        effectRadius, effectRadius, Shader.TileMode.CLAMP);
                owner.backgroundBlurEffect = effect;
                owner.backgroundBlurEffectRadius = effectRadius;
            }
            node.setRenderEffect(effect);
            int save = canvas.save();
            canvas.clipRect(0, 0, width, height);
            if (blurW != width || blurH != height) {
                canvas.scale(width / (float) blurW, height / (float) blurH);
            }
            canvas.drawRenderNode(node);
            canvas.restoreToCount(save);
            if (owner.transitionProgress(now) >= 1f
                    && (owner.outgoingSpec != null || owner.outgoingSnapshot != null)) {
                owner.finishCompositeTransition();
            }
            return true;
        }
    }

    final class WeatherGlyphView extends View {
        private final String condition;
        private final boolean daytime;

        WeatherGlyphView(Context context, String condition, boolean daytime) {
            super(context);
            this.condition = condition;
            this.daytime = daytime;
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            drawWeatherGlyph(canvas, condition, daytime, getWidth() / 2f, getHeight() / 2f,
                    Math.min(getWidth(), getHeight()) * 0.82f);
        }
    }

    void drawWeatherGlyph(Canvas canvas, String condition, boolean daytime, float cx, float cy, float size) {
        WeatherGlyphDrawer.draw(canvas, condition, daytime, cx, cy, size);
    }

    static void drawSun(Canvas canvas, Paint p, float cx, float cy, float r) {
        WeatherGlyphDrawer.drawSun(canvas, p, cx, cy, r);
    }

    static void drawMoonCrescent(Canvas canvas, Paint p, float cx, float cy, float r) {
        WeatherGlyphDrawer.drawMoonCrescent(canvas, p, cx, cy, r);
    }

    static void drawCloud(Canvas canvas, Paint p, float cx, float cy, float size) {
        WeatherGlyphDrawer.drawCloud(canvas, p, cx, cy, size);
    }

}
