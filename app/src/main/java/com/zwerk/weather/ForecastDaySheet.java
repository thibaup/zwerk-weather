package com.zwerk.weather;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ArgbEvaluator;
import android.animation.TimeInterpolator;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.function.Consumer;

/** Native bottom-sheet shell for the expanded daily forecast. */
final class ForecastDaySheet {
    private static final PathInterpolator SHEET_ENTER_INTERPOLATOR =
            new PathInterpolator(0.18f, 0.96f, 0.28f, 1.0f);
    private static final PathInterpolator SHEET_EXIT_INTERPOLATOR =
            new PathInterpolator(0.18f, 0.46f, 0.54f, 1f);
    private static final DecelerateInterpolator EASE_OUT = new DecelerateInterpolator(1.6f);
    private static final ArgbEvaluator COLOR_EVALUATOR = new ArgbEvaluator();
    static final float BACKDROP_BLUR_DEPTH = 0.14f;

    private final WeatherOverviewRenderingActivity host;
    private final String titleText;
    private final String subtitleText;
    private final View glyph;
    private final Consumer<ForecastDaySheet> onDismiss;

    private SceneSpec scene;
    private GradientDrawable surfaceFill;
    private final int[] fillColors = new int[2];
    private ValueAnimator tintAnimator;
    private ValueAnimator motionAnimator;
    private VelocityTracker dragVelocity;
    private float dragStartRawY;
    private float dragStartTranslation;
    private boolean draggingSheet;
    private int targetTop;
    private int targetBottom;
    private Dialog dialog;
    private View scrim;
    private FrameLayout floatingSurface;
    private SkySceneView weatherBackdrop;
    private TileWeatherOverlayView surfaceWeather;
    private LinearLayout content;
    private ScrollView scroller;
    private TileWeatherOverlayView overlay;
    private boolean animationsAllowed;
    private boolean modalRegistered;
    private boolean dismissing;
    private boolean cleanupDone;

    ForecastDaySheet(WeatherOverviewRenderingActivity host, String title, String subtitle,
            View glyph, SceneSpec scene, Consumer<ForecastDaySheet> onDismiss) {
        this.host = host;
        this.titleText = title == null ? "" : title;
        this.subtitleText = subtitle == null ? "" : subtitle;
        this.glyph = glyph;
        this.scene = scene;
        this.onDismiss = onDismiss;
    }

    void show() {
        if (isShowing() || host == null || host.isFinishing() || host.isDestroyed()) return;
        animationsAllowed = host.animationsAllowed();
        cleanupDone = false;
        dismissing = false;

        try {
            dialog = new Dialog(host, android.R.style.Theme_Translucent_NoTitleBar);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            dialog.setCancelable(true);
            dialog.setCanceledOnTouchOutside(false);

            FrameLayout root = new FrameLayout(host);
            root.setClipChildren(false);
            root.setClipToPadding(false);

            scrim = new View(host);
            scrim.setBackgroundColor(Color.argb(92, 5, 13, 26));
            scrim.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            root.addView(scrim, new FrameLayout.LayoutParams(-1, -1));

            int topGap = dp(18);
            int radius = dp(28);
            floatingSurface = new SheetSurface(host, dp(760) + topGap);
            FrameLayout.LayoutParams surfaceLp = new FrameLayout.LayoutParams(-1, -2,
                    Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            root.addView(floatingSurface, surfaceLp);

            FrameLayout sheet = new FrameLayout(host);
            sheet.setBackground(createSurfaceFill(radius));
            sheet.setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View view, Outline outline) {
                    // Position the round rect's lower corners beyond the visible card.
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight() + radius, radius);
                }
            });
            sheet.setClipToOutline(true);
            sheet.setClickable(true);
            sheet.setFocusable(false);
            FrameLayout.LayoutParams sheetLp = new FrameLayout.LayoutParams(-1, -1);
            sheetLp.topMargin = topGap;
            floatingSurface.addView(sheet, sheetLp);

            weatherBackdrop = new SkySceneView(host, SkySceneView.Style.DAY_SHEET,
                    scene, animationsAllowed, 0);
            sheet.addView(weatherBackdrop, new FrameLayout.LayoutParams(-1, -1));
            LinearLayout sheetContent = new LinearLayout(host);
            sheetContent.setOrientation(LinearLayout.VERTICAL);
            sheet.addView(sheetContent, new FrameLayout.LayoutParams(-1, -1));

            // The card and its effects move and scale together during the sheet transition.
            surfaceWeather = new TileWeatherOverlayView(host, floatingSurface, null, false);
            surfaceWeather.setAnimationRunning(animationsAllowed);
            surfaceWeather.setGradualSnow(true);
            surfaceWeather.registerTile(sheet, radius);
            surfaceWeather.setScene(scene, SystemClock.uptimeMillis());
            floatingSurface.addView(surfaceWeather, new FrameLayout.LayoutParams(-1, -1));

            int horizontalPadding = host.getResources().getConfiguration().screenWidthDp < 360
                    ? dp(14) : dp(18);
            LinearLayout topChrome = new LinearLayout(host);
            topChrome.setOrientation(LinearLayout.VERTICAL);
            topChrome.setPadding(horizontalPadding, dp(10), horizontalPadding, 0);

            View handle = new View(host);
            handle.setBackground(host.roundedBg(Color.argb(92, 255, 255, 255), dp(3)));
            handle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams handleLp = new LinearLayout.LayoutParams(dp(40), dp(4));
            handleLp.gravity = Gravity.CENTER_HORIZONTAL;
            handleLp.bottomMargin = dp(10);
            topChrome.addView(handle, handleLp);

            LinearLayout titleRow = new LinearLayout(host);
            titleRow.setGravity(Gravity.CENTER_VERTICAL);
            titleRow.setPadding(0, 0, 0, dp(12));

            if (glyph != null) {
                FrameLayout glyphBadge = new FrameLayout(host);
                GradientDrawable glyphBg = host.roundedBg(Color.argb(46, 147, 203, 255), dp(13));
                glyphBg.setStroke(dp(1), Color.argb(96, 147, 203, 255));
                glyphBadge.setBackground(glyphBg);
                glyphBadge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                ViewGroup parent = glyph.getParent() instanceof ViewGroup
                        ? (ViewGroup) glyph.getParent() : null;
                if (parent != null) parent.removeView(glyph);
                glyphBadge.addView(glyph, new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER));
                titleRow.addView(glyphBadge, new LinearLayout.LayoutParams(dp(40), dp(40)));
            }

            LinearLayout titleCopy = new LinearLayout(host);
            titleCopy.setOrientation(LinearLayout.VERTICAL);
            TextView title = host.text(titleText, 20, true, WeatherActivityFoundation.WHITE);
            title.setAccessibilityHeading(true);
            titleCopy.addView(title);
            TextView subtitle = host.text(subtitleText, 11, false,
                    WeatherActivityFoundation.SOFT_WHITE);
            if (!subtitleText.isEmpty()) {
                subtitle.setPadding(0, dp(1), 0, 0);
                titleCopy.addView(subtitle);
            }
            LinearLayout.LayoutParams titleCopyLp = new LinearLayout.LayoutParams(0, -2, 1f);
            if (glyph != null) titleCopyLp.setMarginStart(dp(11));
            titleCopyLp.setMarginEnd(dp(8));
            titleRow.addView(titleCopy, titleCopyLp);

            FrameLayout closeTarget = new FrameLayout(host);
            closeTarget.setClickable(true);
            closeTarget.setFocusable(true);
            closeTarget.setContentDescription(UiTranslations.text(host, "Close") + " "
                    + UiTranslations.text(host, titleText));
            FrameLayout closeCircle = new FrameLayout(host);
            GradientDrawable closeBg = host.roundedBg(Color.argb(38, 255, 255, 255), dp(18));
            closeBg.setStroke(dp(1), Color.argb(64, 255, 255, 255));
            closeCircle.setBackground(closeBg);
            EnvironmentVisualViews.CategoryIconView closeIcon =
                    new EnvironmentVisualViews.CategoryIconView(host,
                            EnvironmentVisualViews.CategoryIconView.ICON_CLOSE_X,
                            WeatherActivityFoundation.WHITE);
            closeCircle.addView(closeIcon, new FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER));
            closeTarget.addView(closeCircle, new FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER));
            titleRow.addView(closeTarget, new LinearLayout.LayoutParams(dp(48), dp(48)));
            topChrome.addView(titleRow);

            View divider = new View(host);
            divider.setBackgroundColor(Color.argb(32, 255, 255, 255));
            divider.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            topChrome.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));
            sheetContent.addView(topChrome, new LinearLayout.LayoutParams(-1, -2));

            scroller = new ScrollView(host);
            scroller.setFillViewport(true);
            scroller.setVerticalScrollBarEnabled(false);
            scroller.setOverScrollMode(View.OVER_SCROLL_ALWAYS);
            scroller.setClipToPadding(false);
            scroller.setAccessibilityPaneTitle(UiTranslations.text(host, titleText));
            FrameLayout scrollContent = new FrameLayout(host);
            scroller.addView(scrollContent, new ScrollView.LayoutParams(-1, -2));

            content = new LinearLayout(host);
            content.setOrientation(LinearLayout.VERTICAL);
            content.setPadding(horizontalPadding, dp(12), horizontalPadding, dp(16));
            scrollContent.addView(content, new FrameLayout.LayoutParams(-1, -2));

            // Native overscroll stretches the entire ScrollView subtree.
            overlay = new TileWeatherOverlayView(host, scrollContent, scroller);
            overlay.setForecastPageActive(true);
            overlay.setAnimationRunning(animationsAllowed);
            scrollContent.addView(overlay, new FrameLayout.LayoutParams(-1, -1));
            scroller.setOnScrollChangeListener((v, x, y, oldX, oldY) -> {
                if (overlay.needsPageScrollSync()) overlay.invalidate();
            });
            sheetContent.addView(scroller, new LinearLayout.LayoutParams(-1, 0, 1f));

            root.setOnApplyWindowInsetsListener((v, insets) -> {
                Rect safe = WeatherSystemBars.safeInsets(insets);
                FrameLayout.LayoutParams currentLp =
                        (FrameLayout.LayoutParams) floatingSurface.getLayoutParams();
                sheetContent.setPadding(safe.left, 0, safe.right, safe.bottom);
                currentLp.topMargin = safe.top;
                floatingSurface.setLayoutParams(currentLp);
                return insets;
            });

            scrim.setOnClickListener(v -> dismissAnimated());
            closeTarget.setOnClickListener(v -> dismissAnimated());
            dialog.setOnKeyListener((d, keyCode, event) -> {
                if (keyCode == KeyEvent.KEYCODE_BACK && event.getAction() == KeyEvent.ACTION_UP) {
                    dismissAnimated();
                    return true;
                }
                return false;
            });
            attachHandleDrag(topChrome);

            dialog.setOnDismissListener(ignored -> cleanup());
            dialog.setContentView(root, new ViewGroup.LayoutParams(-1, -1));
            ActivityChrome.trackDialog(host, dialog);
            dialog.show();
            modalRegistered = true;
            host.setModalSheetVisible(true);
            ActivityChrome.configureFullscreenModalWindow(dialog);
            ActivityChrome.registerDialogBackCallback(dialog, this::dismissAnimated,
                    new ActivityChrome.BackPreview() {
                        @Override public void onProgress(float progress) { previewBack(progress); }
                        @Override public void onCancelled() { returnToRest(); }
                    });
            if (animationsAllowed) runEntrance();
        } catch (RuntimeException | Error failure) {
            dismiss();
            throw failure;
        }
    }

    boolean isShowing() {
        return dialog != null && dialog.isShowing() && !cleanupDone;
    }

    /** Dismisses immediately, without the user-facing exit animation. */
    void dismiss() {
        if (dialog != null && dialog.isShowing()) dialog.dismiss();
        cleanup();
    }

    void setActivityPaused(boolean paused) {
        if (cleanupDone) return;
        boolean run = !paused && animationsAllowed;
        if (weatherBackdrop != null) weatherBackdrop.setAnimationRunning(run);
        if (surfaceWeather != null) surfaceWeather.setAnimationRunning(run);
        if (overlay != null) overlay.setAnimationRunning(run);
    }

    void setAnimationFrameIntervalMs(long intervalMs) {
        if (cleanupDone) return;
        if (weatherBackdrop != null) weatherBackdrop.setAnimationFrameIntervalMs(intervalMs);
        if (surfaceWeather != null) surfaceWeather.setAnimationFrameIntervalMs(intervalMs);
        if (overlay != null) overlay.setAnimationFrameIntervalMs(intervalMs);
    }

    void setSkyRenderScale(float scale) {
        if (cleanupDone) return;
        if (weatherBackdrop != null) weatherBackdrop.setSkyRenderScale(scale);
    }

    LinearLayout content() { return content; }
    ScrollView scroller() { return scroller; }
    TileWeatherOverlayView overlay() { return overlay; }

    private void runEntrance() {
        scrim.setAlpha(0f);
        floatingSurface.setTranslationY(dp(120));
        floatingSurface.post(() -> {
            if (!isShowing() || dismissing || dragVelocity != null) return;
            animateSheetTo(0f, 1f, 340L, SHEET_ENTER_INTERPOLATOR, false, null);
        });
    }

    /** Lowers the sheet a little while the user is still swiping back. */
    private void previewBack(float progress) {
        if (dismissing || !animationsAllowed || !isShowing()) return;
        cancelMotion();
        float eased = EASE_OUT.getInterpolation(progress);
        float offset = dp(72) * eased;
        floatingSurface.setTranslationY(offset);
        scrim.setAlpha(1f - 0.3f * eased);
        updateBackdropReveal(offset);
    }

    private void returnToRest() {
        if (dismissing || !isShowing()) return;
        if (animationsAllowed) {
            animateSheetTo(0f, 1f, 220L, EASE_OUT, true, null);
        } else {
            floatingSurface.setTranslationY(0f);
            scrim.setAlpha(1f);
        }
    }

    private void dismissAnimated() {
        dismissAnimated(0f);
    }

    private void dismissAnimated(float velocityY) {
        if (dismissing || !isShowing()) return;
        dismissing = true;
        if (!animationsAllowed) {
            dismiss();
            return;
        }
        float end = floatingSurface.getHeight();
        float remaining = Math.max(0f, end - floatingSurface.getTranslationY());
        if (remaining < 1f) {
            dismiss();
            return;
        }
        float speed = Math.max(end * 3.5f, velocityY);
        long duration = Math.max(100L, Math.min(290L, Math.round(1000f * remaining / speed)));
        animateSheetTo(end, 0f, duration, SHEET_EXIT_INTERPOLATOR, true, this::dismiss);
    }

    private void animateSheetTo(float end, float endScrim, long duration,
            TimeInterpolator interpolator, boolean revealBackdrop, Runnable finished) {
        cancelMotion();
        float start = floatingSurface.getTranslationY();
        float startScrim = scrim.getAlpha();
        motionAnimator = ValueAnimator.ofFloat(0f, 1f);
        motionAnimator.setDuration(duration);
        motionAnimator.setInterpolator(interpolator);
        AnimationPace.paceAnimator(host, motionAnimator, floatingSurface, animation -> {
            float progress = animation.getAnimatedFraction();
            float offset = start + progress * (end - start);
            floatingSurface.setTranslationY(offset);
            scrim.setAlpha(startScrim + progress * (endScrim - startScrim));
            if (revealBackdrop) updateBackdropReveal(offset);
        });
        motionAnimator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (animation != motionAnimator) return;
                motionAnimator = null;
                if (finished != null) finished.run();
            }
        });
        motionAnimator.start();
    }

    private void updateBackdropReveal(float offset) {
        if (!animationsAllowed) return;
        float progress = Math.max(0f, Math.min(1f, offset / dp(128)));
        host.setForecastSheetBackdropReveal(progress * progress * (3f - 2f * progress));
    }

    private void cancelMotion() {
        if (motionAnimator == null) return;
        ValueAnimator previous = motionAnimator;
        motionAnimator = null;
        previous.cancel();
    }

    private void cleanup() {
        if (cleanupDone) return;
        cleanupDone = true;
        cancelMotion();
        recycleDragVelocity();
        if (tintAnimator != null) tintAnimator.cancel();
        try {
            if (overlay != null) overlay.release();
            if (surfaceWeather != null) surfaceWeather.release();
            onDismiss.accept(this);
        } finally {
            host.setForecastSheetBackdropReveal(0f);
            if (modalRegistered) {
                modalRegistered = false;
                host.setModalSheetVisible(false);
            }
        }
    }

    private void trackDragVelocity(MotionEvent event) {
        if (dragVelocity == null) return;
        // The header moves under the finger. Measure speed in screen coordinates.
        MotionEvent screenEvent = MotionEvent.obtain(event);
        screenEvent.offsetLocation(event.getRawX() - event.getX(), event.getRawY() - event.getY());
        dragVelocity.addMovement(screenEvent);
        screenEvent.recycle();
    }

    private void recycleDragVelocity() {
        if (dragVelocity == null) return;
        dragVelocity.recycle();
        dragVelocity = null;
    }

    @SuppressLint("ClickableViewAccessibility")
    private void attachHandleDrag(View dragTarget) {
        dragTarget.setOnTouchListener((v, event) -> {
            handleSheetDrag(event);
            return true;
        });
    }

    private void beginSheetDrag(MotionEvent event) {
        recycleDragVelocity();
        dragVelocity = VelocityTracker.obtain();
        dragStartRawY = event.getRawY();
        draggingSheet = false;
        trackDragVelocity(event);
    }

    private void handleSheetDrag(MotionEvent event) {
        if (dismissing) return;
        int touchSlop = ViewConfiguration.get(host).getScaledTouchSlop();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                beginSheetDrag(event);
                break;
            case MotionEvent.ACTION_MOVE:
                if (dragVelocity == null) break;
                trackDragVelocity(event);
                float drag = event.getRawY() - dragStartRawY;
                if (!draggingSheet && drag > touchSlop) {
                    cancelMotion();
                    draggingSheet = true;
                    dragStartTranslation = floatingSurface.getTranslationY();
                }
                if (draggingSheet) {
                    float height = Math.max(1f, floatingSurface.getHeight());
                    float offset = Math.min(height, Math.max(0f,
                            dragStartTranslation + drag - touchSlop));
                    floatingSurface.setTranslationY(offset);
                    scrim.setAlpha(1f - offset / height);
                    updateBackdropReveal(offset);
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_POINTER_DOWN:
                trackDragVelocity(event);
                float velocityY = 0f;
                if (dragVelocity != null) {
                    dragVelocity.computeCurrentVelocity(1000);
                    velocityY = dragVelocity.getYVelocity();
                }
                recycleDragVelocity();
                if (draggingSheet || (floatingSurface.getTranslationY() > 0f && motionAnimator == null)) {
                    draggingSheet = false;
                    float moved = floatingSurface.getTranslationY();
                    if (event.getActionMasked() == MotionEvent.ACTION_UP
                            && (moved >= dp(90) || (moved > touchSlop && velocityY > dp(650)))) {
                        dismissAnimated(velocityY);
                    } else {
                        returnToRest();
                    }
                }
                break;
            default:
                break;
        }
    }

    void setScene(SceneSpec next) {
        if (cleanupDone) return;
        WeatherOverviewRenderingActivity.ForecastTileColors colors = WeatherOverviewRenderingActivity.ForecastTileColors.from(next);
        int top = readableTint(colors.top());
        int bottom = readableTint(colors.bottom());
        boolean sceneChanged = !next.hasSameVisuals(scene);
        boolean intensityChanged = TileWeatherPhysics.intensityForSpec(next)
                != TileWeatherPhysics.intensityForSpec(scene);
        scene = next;
        if (sceneChanged || intensityChanged) {
            long now = SystemClock.uptimeMillis();
            weatherBackdrop.setScene(next, now);
            surfaceWeather.setScene(next, now);
        }
        if (top == targetTop && bottom == targetBottom) return;
        targetTop = top;
        targetBottom = bottom;
        if (tintAnimator != null) tintAnimator.cancel();
        if (!animationsAllowed) {
            setFillColors(top, bottom);
            return;
        }
        int startTop = fillColors[0];
        int startBottom = fillColors[1];
        tintAnimator = ValueAnimator.ofFloat(0f, 1f);
        tintAnimator.setDuration(240L);
        tintAnimator.setInterpolator(EASE_OUT);
        AnimationPace.paceAnimator(host, tintAnimator, floatingSurface, animation -> {
            float blend = animation.getAnimatedFraction();
            setFillColors((int) COLOR_EVALUATOR.evaluate(blend, startTop, top),
                    (int) COLOR_EVALUATOR.evaluate(blend, startBottom, bottom));
        });
        tintAnimator.start();
    }

    private GradientDrawable createSurfaceFill(int radius) {
        WeatherOverviewRenderingActivity.ForecastTileColors colors = WeatherOverviewRenderingActivity.ForecastTileColors.from(scene);
        targetTop = fillColors[0] = readableTint(colors.top());
        targetBottom = fillColors[1] = readableTint(colors.bottom());
        surfaceFill = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, fillColors);
        surfaceFill.setCornerRadii(new float[]{radius, radius, radius, radius, 0f, 0f, 0f, 0f});
        surfaceFill.setStroke(dp(1), Color.argb(90, 237, 247, 255));
        return surfaceFill;
    }

    private void setFillColors(int top, int bottom) {
        fillColors[0] = top;
        fillColors[1] = bottom;
        surfaceFill.setColors(fillColors);
    }

    private static int readableTint(int color) {
        return Color.rgb(Color.red(color) * 7 / 10,
                Color.green(color) * 7 / 10, Color.blue(color) * 7 / 10);
    }

    private int dp(int value) { return host.dp(value); }
    private int dp(float value) { return host.dp(value); }

    /**
     * Sizes the card from the window so expanding details only changes the scroll range, and
     * pulls the whole sheet down when the content is already scrolled to its top.
     */
    private final class SheetSurface extends FrameLayout {
        private final int maximumHeight;
        private final int touchSlop;
        private boolean contentDragPossible;
        private float downX;
        private float downY;

        SheetSurface(Context context, int maximumHeight) {
            super(context);
            this.maximumHeight = maximumHeight;
            touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        }

        private boolean startsOnContent(MotionEvent event) {
            int[] location = new int[2];
            scroller.getLocationOnScreen(location);
            return event.getRawY() >= location[1];
        }

        @Override public boolean onInterceptTouchEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = event.getRawX();
                    downY = event.getRawY();
                    contentDragPossible = !dismissing && scroller.getScrollY() <= 0
                            && startsOnContent(event);
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (!contentDragPossible) break;
                    float dx = event.getRawX() - downX;
                    float dy = event.getRawY() - downY;
                    if (Math.max(Math.abs(dx), Math.abs(dy)) <= touchSlop) break;
                    contentDragPossible = false;
                    if (dy <= Math.abs(dx) * 1.5f || scroller.getScrollY() > 0) break;
                    beginSheetDrag(event);
                    // The finger already passed the slop, so the sheet follows from here.
                    dragStartRawY -= touchSlop + 1f;
                    return true;
                default:
                    contentDragPossible = false;
                    break;
            }
            return false;
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(MotionEvent event) {
            if (dragVelocity == null) return super.onTouchEvent(event);
            handleSheetDrag(event);
            return true;
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            if (MeasureSpec.getMode(heightSpec) != MeasureSpec.EXACTLY) {
                int height = maximumHeight;
                if (MeasureSpec.getMode(heightSpec) == MeasureSpec.AT_MOST) {
                    height = Math.min(height, Math.round(MeasureSpec.getSize(heightSpec) * 0.97f));
                }
                heightSpec = MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY);
            }
            super.onMeasure(widthSpec, heightSpec);
        }
    }
}
