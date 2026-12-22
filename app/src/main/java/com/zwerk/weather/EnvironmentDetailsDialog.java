package com.zwerk.weather;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.Dialog;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Air-quality and pollen detail bottom sheets and provider-aware help dialog. */
final class EnvironmentDetailsDialog {
    private static final PathInterpolator SHEET_ENTER_INTERPOLATOR =
            new PathInterpolator(0.18f, 0.96f, 0.28f, 1.0f);
    private static final AccelerateInterpolator SHEET_EXIT_INTERPOLATOR =
            new AccelerateInterpolator(1.3f);
    private static final DecelerateInterpolator EASE_OUT = new DecelerateInterpolator(1.6f);

    private final WeatherOverviewRenderingActivity host;

    private EnvironmentDetailsDialog(WeatherOverviewRenderingActivity host) {
        this.host = host;
    }

    static void show(WeatherOverviewRenderingActivity host, String label,
            boolean airQuality, OptionalDataState state) {
        new EnvironmentDetailsDialog(host).showDetails(label, airQuality, state);
    }

    static void showHelp(WeatherOverviewRenderingActivity host, String label,
            boolean airQuality, OptionalDataState state) {
        new EnvironmentDetailsDialog(host).showHelpDialog(label, airQuality, state);
    }

    static String aqiDisplayValue(JSONObject index) {
        if (index == null) return "";
        String display = WeatherActivityFoundation.stringValue(index, "aqiDisplay");
        if (!display.isEmpty()) return display;
        Double value = WeatherActivityFoundation.numberValue(index, "aqi");
        return value == null ? "" : Integer.toString((int) Math.round(value));
    }

    static JSONObject universalAqiIndex(JSONArray indexes) {
        if (indexes == null) return null;
        for (int i = 0; i < indexes.length(); i++) {
            JSONObject candidate = indexes.optJSONObject(i);
            if (candidate == null) continue;
            if ("uaqi".equalsIgnoreCase(WeatherActivityFoundation.stringValue(candidate, "code"))) {
                return candidate;
            }
        }
        return null;
    }

    @SuppressLint("ClickableViewAccessibility")
    private void showDetails(String label, boolean airQuality, OptionalDataState state) {
        if (host == null || host.isFinishing() || host.isDestroyed()) return;

        final Dialog dialog = new Dialog(host, android.R.style.Theme_Translucent_NoTitleBar);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(true);
        dialog.setCanceledOnTouchOutside(true);

        final int screenHeight = host.getResources().getDisplayMetrics().heightPixels;
        final int usableWidth = ActivityChrome.usableWindowWidthPx(host);
        final int sceneAccent = environmentAccentColor();
        final boolean animationsAllowed = host.animationsAllowed();

        final FrameLayout root = new FrameLayout(host);
        root.setClipChildren(false);
        root.setClipToPadding(false);

        final View scrim = new View(host);
        scrim.setBackgroundColor(Color.argb(184, 5, 13, 26));
        scrim.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        root.addView(scrim, new FrameLayout.LayoutParams(-1, -1));

        final MaxHeightLinearLayout sheet = new MaxHeightLinearLayout(host);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setBackground(environmentSheetBackground());
        sheet.setClickable(true);
        sheet.setFocusable(false);
        sheet.setMaxHeightPx(Math.max(dp(360), Math.round(screenHeight * 0.88f)));
        applyTopRoundedClip(sheet, dp(28));

        final int sheetWidth = Math.max(1, Math.min(usableWidth, dp(520)));
        final FrameLayout.LayoutParams sheetLp = new FrameLayout.LayoutParams(sheetWidth, -2);
        sheetLp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        root.addView(sheet, sheetLp);

        // Fixed top chrome (grab handle, title, and close button)
        LinearLayout topChrome = new LinearLayout(host);
        topChrome.setOrientation(LinearLayout.VERTICAL);
        int horizontalPadding = host.getResources().getConfiguration().screenWidthDp < 360
                ? dp(14) : dp(18);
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

        FrameLayout glyphBadge = new FrameLayout(host);
        GradientDrawable glyphBg = host.roundedBg(EnvironmentVisualViews.withAlpha(sceneAccent, 46), dp(13));
        glyphBg.setStroke(dp(1), EnvironmentVisualViews.withAlpha(sceneAccent, 96));
        glyphBadge.setBackground(glyphBg);
        glyphBadge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        DetailGlyphView glyphView = new DetailGlyphView(host, airQuality ? "air" : "pollen");
        FrameLayout.LayoutParams glyphLp = new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER);
        glyphBadge.addView(glyphView, glyphLp);
        titleRow.addView(glyphBadge, new LinearLayout.LayoutParams(dp(40), dp(40)));

        LinearLayout titleCopy = new LinearLayout(host);
        titleCopy.setOrientation(LinearLayout.VERTICAL);
        TextView title = text(label, 20, true, WeatherActivityFoundation.WHITE);
        title.setAccessibilityHeading(true);
        titleCopy.addView(title);
        if (!airQuality) {
            TextView subtitle = text("Daily levels and pollen types", 11, false,
                    WeatherActivityFoundation.SOFT_WHITE);
            subtitle.setPadding(0, dp(1), 0, 0);
            titleCopy.addView(subtitle);
        }
        LinearLayout.LayoutParams titleCopyLp = new LinearLayout.LayoutParams(0, -2, 1f);
        titleCopyLp.leftMargin = dp(11);
        titleCopyLp.rightMargin = dp(8);
        titleRow.addView(titleCopy, titleCopyLp);

        FrameLayout closeTouchTarget = new FrameLayout(host);
        closeTouchTarget.setClickable(true);
        closeTouchTarget.setFocusable(true);
        closeTouchTarget.setContentDescription(UiTranslations.text(host, "Close") + " "
                + UiTranslations.text(host, label) + " "
                + UiTranslations.text(host, "details"));
        FrameLayout closeCircle = new FrameLayout(host);
        GradientDrawable closeBg = host.roundedBg(Color.argb(38, 255, 255, 255), dp(18));
        closeBg.setStroke(dp(1), Color.argb(64, 255, 255, 255));
        closeCircle.setBackground(closeBg);
        EnvironmentVisualViews.CategoryIconView closeIcon =
                new EnvironmentVisualViews.CategoryIconView(
                        host, EnvironmentVisualViews.CategoryIconView.ICON_CLOSE_X,
                        WeatherActivityFoundation.WHITE);
        closeCircle.addView(closeIcon, new FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER));
        closeTouchTarget.addView(closeCircle, new FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER));
        LinearLayout.LayoutParams closeTargetLp = new LinearLayout.LayoutParams(dp(42), dp(42));
        closeTargetLp.leftMargin = dp(8);
        titleRow.addView(closeTouchTarget, closeTargetLp);

        topChrome.addView(titleRow);
        View topDivider = new View(host);
        topDivider.setBackgroundColor(Color.argb(32, 255, 255, 255));
        topDivider.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        topChrome.addView(topDivider, new LinearLayout.LayoutParams(-1, dp(1)));
        sheet.addView(topChrome, new LinearLayout.LayoutParams(-1, -2));

        final ScrollView scroller = new ScrollView(host);
        scroller.setVerticalScrollBarEnabled(false);
        scroller.setOverScrollMode(View.OVER_SCROLL_ALWAYS);
        scroller.setClipToPadding(false);
        scroller.setAccessibilityPaneTitle(UiTranslations.text(host, label) + " "
                + UiTranslations.text(host, "details"));

        final LinearLayout panel = new LinearLayout(host);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(horizontalPadding, dp(12), horizontalPadding, dp(10));
        scroller.addView(panel, new ScrollView.LayoutParams(-1, -2));

        ArrayList<View> staggerTargets = new ArrayList<>();
        JSONObject details = state == null ? null : state.details;
        boolean openMeteo = details != null && details.optBoolean("_openMeteo", false);
        if (openMeteo) {
            if (airQuality) {
                addOpenMeteoAirQualityDetails(panel, details, animationsAllowed, staggerTargets);
            } else {
                addOpenMeteoPollenDetails(panel, details, animationsAllowed, staggerTargets);
            }
        } else if (airQuality) {
            addAirQualityDialogContent(panel, details, animationsAllowed, staggerTargets);
        } else {
            addPollenDialogContent(panel, details, animationsAllowed, staggerTargets);
        }

        LinearLayout attributionHost = new LinearLayout(host);
        attributionHost.setOrientation(LinearLayout.VERTICAL);
        host.addDataAttribution(attributionHost, openMeteo, false, airQuality, !airQuality, null);
        if (attributionHost.getChildCount() > 0) {
            LinearLayout.LayoutParams attrLp = new LinearLayout.LayoutParams(-1, -2);
            attrLp.topMargin = dp(10);
            panel.addView(attributionHost, attrLp);
            staggerTargets.add(attributionHost);
        }

        LinearLayout.LayoutParams scrollerLp = new LinearLayout.LayoutParams(-1, -2, 1f);
        sheet.addView(scroller, scrollerLp);

        // Apply safe insets for edge-to-edge display
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            Rect safe = WeatherSystemBars.safeInsets(insets);
            int maxH = Math.max(dp(360), screenHeight - safe.top - dp(20));
            sheet.setMaxHeightPx(maxH);
            sheet.setPadding(0, 0, 0, 0);
            int containerWidth = v.getWidth() > 0 ? v.getWidth()
                    : host.getResources().getDisplayMetrics().widthPixels;
            sheetLp.width = Math.max(1, Math.min(Math.max(1, containerWidth - safe.left - safe.right), dp(520)));
            sheetLp.leftMargin = safe.left;
            sheetLp.rightMargin = safe.right;
            sheet.setLayoutParams(sheetLp);
            scroller.setPadding(0, 0, 0, dp(22) + safe.bottom);
            return insets;
        });

        final boolean[] modalPaused = {false};
        final Runnable releaseModalPause = () -> {
            if (modalPaused[0]) {
                modalPaused[0] = false;
                host.setModalSheetVisible(false);
            }
        };
        final boolean[] dismissing = {false};
        final Runnable dismissAnimated = () -> {
            if (dismissing[0] || !dialog.isShowing()) return;
            dismissing[0] = true;
            releaseModalPause.run();
            if (!animationsAllowed) {
                dialog.dismiss();
                return;
            }
            ViewMotion.of(scrim).cancel();
            ViewMotion.of(sheet).cancel();
            ViewMotion.of(scrim)
                    .alpha(0f)
                    .setDuration(200L)
                    .setInterpolator(SHEET_EXIT_INTERPOLATOR)
                    .start();
            ViewMotion.of(sheet)
                    // A sheet that was dragged further down must keep moving down.
                    .translationY(Math.max(dp(120), sheet.getTranslationY() + dp(60)))
                    .alpha(0f)
                    .scaleX(0.97f)
                    .scaleY(0.97f)
                    .setDuration(200L)
                    .setInterpolator(SHEET_EXIT_INTERPOLATOR)
                    .setListener(new AnimatorListenerAdapter() {
                        @Override
                        public void onAnimationEnd(Animator animation) {
                            if (dialog.isShowing()) dialog.dismiss();
                        }

                        @Override
                        public void onAnimationCancel(Animator animation) {
                            if (dialog.isShowing()) dialog.dismiss();
                        }
                    })
                    .start();
        };

        scrim.setOnClickListener(v -> dismissAnimated.run());
        closeTouchTarget.setOnClickListener(v -> dismissAnimated.run());
        dialog.setOnKeyListener((d, keyCode, event) -> {
            if (keyCode == KeyEvent.KEYCODE_BACK && event.getAction() == KeyEvent.ACTION_UP) {
                dismissAnimated.run();
                return true;
            }
            return false;
        });

        // Smooth pull-down-to-dismiss gesture on top chrome
        Runnable recycleDragTracker = attachSheetDragDismiss(
                topChrome, sheet, scrim, animationsAllowed, dismissAnimated);

        dialog.setOnDismissListener(ignored -> {
            recycleDragTracker.run();
            releaseModalPause.run();
            ViewMotion.of(scrim).cancel();
            ViewMotion.of(sheet).cancel();
            host.removePageGlassDrawables(root);
        });
        dialog.setContentView(root, new ViewGroup.LayoutParams(-1, -1));
        ActivityChrome.trackDialog(host, dialog);
        dialog.show();
        modalPaused[0] = true;
        host.setModalSheetVisible(true);
        ActivityChrome.configureFullscreenModalWindow(dialog);
        ActivityChrome.registerDialogBackCallback(dialog, dismissAnimated,
                new ActivityChrome.BackPreview() {
                    @Override public void onProgress(float progress) {
                        if (dismissing[0] || !animationsAllowed) return;
                        float eased = EASE_OUT.getInterpolation(progress);
                        ViewMotion.of(scrim).cancel();
                        ViewMotion.of(sheet).cancel();
                        sheet.setAlpha(1f);
                        sheet.setScaleX(1f - 0.03f * eased);
                        sheet.setScaleY(1f - 0.03f * eased);
                        sheet.setTranslationY(dp(56) * eased);
                        scrim.setAlpha(1f - 0.35f * eased);
                    }

                    @Override public void onCancelled() {
                        if (dismissing[0] || !animationsAllowed) return;
                        ViewMotion.of(sheet).translationY(0f).scaleX(1f).scaleY(1f)
                                .setDuration(220L).setInterpolator(EASE_OUT).start();
                        ViewMotion.of(scrim).alpha(1f).setDuration(220L).setInterpolator(EASE_OUT).start();
                    }
                });

        if (animationsAllowed) {
            prepareAndRunEntranceAnimation(scrim, sheet, staggerTargets, airQuality);
        }
    }

    private void prepareAndRunEntranceAnimation(
            View scrim, View sheet, ArrayList<View> staggerTargets, boolean airQuality) {
        scrim.setAlpha(0f);
        sheet.setAlpha(0f);
        sheet.setTranslationY(dp(120));
        sheet.setScaleX(0.96f);
        sheet.setScaleY(0.96f);
        int animatedTargetCount = airQuality ? staggerTargets.size() : Math.min(6, staggerTargets.size());
        for (int i = 0; i < animatedTargetCount; i++) {
            View target = staggerTargets.get(i);
            target.setAlpha(0f);
            target.setTranslationY(dp(18));
        }

        sheet.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                if (sheet.getViewTreeObserver().isAlive()) {
                    sheet.getViewTreeObserver().removeOnPreDrawListener(this);
                }
                ViewMotion.of(scrim)
                        .alpha(1f)
                        .setDuration(260L)
                        .setInterpolator(EASE_OUT)
                        .start();
                ViewMotion.of(sheet)
                        .translationY(0f)
                        .alpha(1f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(360L)
                        .setInterpolator(SHEET_ENTER_INTERPOLATOR)
                        .start();
                for (int i = 0; i < animatedTargetCount; i++) {
                    View target = staggerTargets.get(i);
                    ViewMotion.of(target)
                            .translationY(0f)
                            .alpha(1f)
                            .setStartDelay(Math.min(340L, 70L + i * 45L))
                            .setDuration(300L)
                            .setInterpolator(EASE_OUT)
                            .start();
                }
                return true;
            }
        });
    }

    private static void addScreenVelocityMovement(VelocityTracker tracker, MotionEvent event) {
        if (tracker == null || event == null) return;
        MotionEvent screenEvent = MotionEvent.obtain(event);
        screenEvent.offsetLocation(event.getRawX() - event.getX(), event.getRawY() - event.getY());
        tracker.addMovement(screenEvent);
        screenEvent.recycle();
    }

    @SuppressLint("ClickableViewAccessibility")
    private Runnable attachSheetDragDismiss(
            View dragHeader,
            View sheet,
            View scrim,
            boolean animationsAllowed,
            Runnable dismissAction) {
        final float[] startRawY = {0f};
        final boolean[] dragging = {false};
        final VelocityTracker[] tracker = {null};
        final int dismissDistancePx = dp(90);
        final float dismissVelocityPxPerSec = dp(650);
        final Runnable recycleTracker = () -> {
            if (tracker[0] != null) {
                tracker[0].recycle();
                tracker[0] = null;
            }
        };

        dragHeader.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    startRawY[0] = event.getRawY();
                    dragging[0] = false;
                    recycleTracker.run();
                    tracker[0] = VelocityTracker.obtain();
                    addScreenVelocityMovement(tracker[0], event);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    addScreenVelocityMovement(tracker[0], event);
                    float dy = Math.max(0f, event.getRawY() - startRawY[0]);
                    if (dy > dp(6)) dragging[0] = true;
                    if (dragging[0]) {
                        sheet.setTranslationY(dy);
                        float h = Math.max(1f, sheet.getHeight());
                        float fade = Math.max(0.28f, 1f - (dy / (h * 0.9f)) * 0.72f);
                        scrim.setAlpha(fade);
                    }
                    return dragging[0];
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    float velY = 0f;
                    if (tracker[0] != null) {
                        addScreenVelocityMovement(tracker[0], event);
                        tracker[0].computeCurrentVelocity(1000);
                        velY = tracker[0].getYVelocity();
                        recycleTracker.run();
                    }
                    float finalDy = sheet.getTranslationY();
                    if (dragging[0] && (finalDy > dismissDistancePx || velY > dismissVelocityPxPerSec)) {
                        dismissAction.run();
                    } else if (finalDy > 0f) {
                        if (animationsAllowed) {
                            ViewMotion.of(sheet).translationY(0f).setDuration(220L)
                                    .setInterpolator(EASE_OUT).start();
                            ViewMotion.of(scrim).alpha(1f).setDuration(220L)
                                    .setInterpolator(EASE_OUT).start();
                        } else {
                            sheet.setTranslationY(0f);
                            scrim.setAlpha(1f);
                        }
                    }
                    dragging[0] = false;
                    return true;
                default:
                    return false;
            }
        });
        return recycleTracker;
    }

    private void showHelpDialog(String label, boolean airQuality, OptionalDataState state) {
        if (host == null || host.isFinishing() || host.isDestroyed()) return;
        final Dialog dialog = new Dialog(host, android.R.style.Theme_Translucent_NoTitleBar);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(true);
        dialog.setCanceledOnTouchOutside(true);

        final boolean animationsAllowed = host.animationsAllowed();
        final FrameLayout root = new FrameLayout(host);
        final View scrim = new View(host);
        scrim.setBackgroundColor(Color.argb(190, 5, 13, 26));
        scrim.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        root.addView(scrim, new FrameLayout.LayoutParams(-1, -1));

        final ScrollView scroller = new ScrollView(host);
        scroller.setVerticalScrollBarEnabled(false);

        int width = host.getResources().getDisplayMetrics().widthPixels;
        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
                Math.max(1, Math.min(width - dp(30), dp(430))), -2);
        cardLp.gravity = Gravity.CENTER;
        root.addView(scroller, cardLp);

        LinearLayout panel = new LinearLayout(host);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(20), dp(20), dp(20), dp(18));
        GradientDrawable background = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.rgb(24, 46, 78), Color.rgb(12, 23, 39)});
        background.setCornerRadius(dp(24));
        background.setStroke(dp(1), Color.argb(66, 255, 255, 255));
        panel.setBackground(background);
        panel.setClickable(true);
        scroller.addView(panel, new ScrollView.LayoutParams(-1, -2));

        boolean openMeteo = OpenMeteoConfig.isOpenMeteo(host)
                || (state != null && state.details != null
                        && state.details.optBoolean("_openMeteo", false));
        boolean keyBlocked = !openMeteo && state != null && "Key blocked".equals(state.value);
        String helpTitle = airQuality
                ? (keyBlocked ? "Air quality needs key access" : "Air quality help")
                : (keyBlocked ? "Pollen needs key access" : "Pollen help");
        scroller.setAccessibilityPaneTitle(UiTranslations.text(host, helpTitle));

        LinearLayout titleRow = new LinearLayout(host);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        int accent = environmentAccentColor();
        FrameLayout iconBadge = new FrameLayout(host);
        GradientDrawable badgeBg = host.roundedBg(EnvironmentVisualViews.withAlpha(accent, 42), dp(12));
        badgeBg.setStroke(dp(1), EnvironmentVisualViews.withAlpha(accent, 90));
        iconBadge.setBackground(badgeBg);
        iconBadge.addView(new EnvironmentVisualViews.CategoryIconView(
                host, EnvironmentVisualViews.CategoryIconView.ICON_INFO, accent),
                new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
        titleRow.addView(iconBadge, new LinearLayout.LayoutParams(dp(34), dp(34)));

        TextView title = text(helpTitle, 20, false, WeatherActivityFoundation.WHITE);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, -2, 1f);
        titleLp.leftMargin = dp(10);
        titleRow.addView(title, titleLp);
        panel.addView(titleRow);

        String message;
        if (openMeteo) {
            message = airQuality
                    ? UiTranslations.text(host,
                            "Open-Meteo air quality data is unavailable for this location right now. Check your connection and pull down to refresh, or review your provider settings.")
                    : UiTranslations.text(host,
                            "Open-Meteo pollen forecasts cover Europe only.")
                            + "\n\n" + UiTranslations.text(host,
                                    "For locations outside Europe, or when no readings are returned, pull down to refresh later or switch weather provider in Settings.");
        } else {
            message = keyBlocked
                    ? UiTranslations.text(host,
                            "Google returned API_KEY_SERVICE_BLOCKED. The service is either not enabled for this key's project or this credential is not allowed to call it.")
                            + "\n\n" + UiTranslations.text(host, "Fix it in Google Cloud:")
                            + "\n" + UiTranslations.text(host,
                                    "1. Open APIs & Services → Credentials.")
                            + "\n" + UiTranslations.text(host, "2. Select this API key.")
                            + "\n" + UiTranslations.text(host,
                                    "3. Under API restrictions, choose Restrict key.")
                            + "\n" + UiTranslations.text(host,
                                    "4. Enable the needed APIs, then add Weather API, Air Quality API, and Pollen API under API restrictions.")
                            + "\n" + UiTranslations.text(host,
                                    "5. Save, wait a few minutes, then pull down to refresh.")
                    : UiTranslations.text(host,
                            "No usable data was returned. Check that the API is enabled, allowed in this key's API restrictions, and available for the selected location. Then refresh.");
        }
        TextView explanation = text(message, 13, false, WeatherActivityFoundation.SOFT_WHITE);
        explanation.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams explanationLp = new LinearLayout.LayoutParams(-1, -2);
        explanationLp.topMargin = dp(10);
        panel.addView(explanation, explanationLp);

        if (!openMeteo) {
            TextView identity = text(host.androidRestrictionIdentity(), 11, false,
                    WeatherActivityFoundation.FAINT_WHITE);
            identity.setTextIsSelectable(true);
            LinearLayout.LayoutParams identityLp = new LinearLayout.LayoutParams(-1, -2);
            identityLp.topMargin = dp(12);
            panel.addView(identity, identityLp);

            Button credentials = host.coordinateDialogButton("Open key settings ↗", false);
            credentials.setOnClickListener(v -> host.openExternalUrl(
                    WeatherActivityFoundation.GOOGLE_CLOUD_CREDENTIALS_URL));
            LinearLayout.LayoutParams credentialsLp = new LinearLayout.LayoutParams(-1, dp(46));
            credentialsLp.topMargin = dp(14);
            panel.addView(credentials, credentialsLp);

            Button docs = host.coordinateDialogButton("Setup guide ↗", false);
            docs.setOnClickListener(v -> host.openExternalUrl(
                    airQuality ? WeatherActivityFoundation.AIR_QUALITY_GUIDE_URL
                            : WeatherActivityFoundation.POLLEN_GUIDE_URL));
            LinearLayout.LayoutParams docsLp = new LinearLayout.LayoutParams(-1, dp(46));
            docsLp.topMargin = dp(8);
            panel.addView(docs, docsLp);
        }

        final boolean[] modalPaused = {false};
        final Runnable releaseModalPause = () -> {
            if (modalPaused[0]) {
                modalPaused[0] = false;
                host.setModalSheetVisible(false);
            }
        };
        final boolean[] dismissing = {false};
        final Runnable dismissAnimated = () -> {
            if (dismissing[0] || !dialog.isShowing()) return;
            dismissing[0] = true;
            releaseModalPause.run();
            if (!animationsAllowed) {
                dialog.dismiss();
                return;
            }
            ViewMotion.of(scrim).alpha(0f).setDuration(180L).setInterpolator(SHEET_EXIT_INTERPOLATOR).start();
            ViewMotion.of(scroller).alpha(0f).scaleX(0.95f).scaleY(0.95f)
                    .setDuration(180L).setInterpolator(SHEET_EXIT_INTERPOLATOR)
                    .setListener(new AnimatorListenerAdapter() {
                        @Override
                        public void onAnimationEnd(Animator animation) {
                            if (dialog.isShowing()) dialog.dismiss();
                        }
                    }).start();
        };

        Button close = host.coordinateDialogButton("Done", true);
        close.setContentDescription(UiTranslations.text(host, "Done") + " "
                + UiTranslations.text(host, label));
        close.setOnClickListener(v -> dismissAnimated.run());
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(-1, dp(46));
        closeLp.topMargin = dp(12);
        panel.addView(close, closeLp);

        scrim.setOnClickListener(v -> dismissAnimated.run());
        dialog.setOnKeyListener((d, keyCode, event) -> {
            if (keyCode == KeyEvent.KEYCODE_BACK && event.getAction() == KeyEvent.ACTION_UP) {
                dismissAnimated.run();
                return true;
            }
            return false;
        });
        dialog.setOnDismissListener(ignored -> {
            releaseModalPause.run();
            ViewMotion.of(scrim).cancel();
            ViewMotion.of(scroller).cancel();
        });

        dialog.setContentView(root, new ViewGroup.LayoutParams(-1, -1));
        ActivityChrome.trackDialog(host, dialog);
        dialog.show();
        modalPaused[0] = true;
        host.setModalSheetVisible(true);
        ActivityChrome.configureFullscreenModalWindow(dialog);
        ActivityChrome.registerDialogBackCallback(dialog, dismissAnimated);
        if (animationsAllowed) {
            scrim.setAlpha(0f);
            scroller.setAlpha(0f);
            scroller.setScaleX(0.94f);
            scroller.setScaleY(0.94f);
            scroller.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
                @Override
                public boolean onPreDraw() {
                    if (scroller.getViewTreeObserver().isAlive()) {
                        scroller.getViewTreeObserver().removeOnPreDrawListener(this);
                    }
                    ViewMotion.of(scrim).alpha(1f).setDuration(220L).setInterpolator(EASE_OUT).start();
                    ViewMotion.of(scroller).alpha(1f).scaleX(1f).scaleY(1f)
                            .setDuration(280L).setInterpolator(SHEET_ENTER_INTERPOLATOR).start();
                    return true;
                }
            });
        }
    }

    private GradientDrawable environmentSheetBackground() {
        String scene = host.displayedScene == null ? "" : host.displayedScene;
        int top = "night".equals(scene) ? Color.rgb(24, 47, 84)
                : "rain".equals(scene) || "thunder".equals(scene)
                ? Color.rgb(39, 63, 88) : Color.rgb(41, 86, 142);
        int bottom = "night".equals(scene) ? Color.rgb(10, 22, 46)
                : "rain".equals(scene) || "thunder".equals(scene)
                ? Color.rgb(20, 36, 58) : Color.rgb(20, 48, 90);
        GradientDrawable background = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top, bottom});
        float r = dp(28);
        background.setCornerRadii(new float[]{r, r, r, r, 0f, 0f, 0f, 0f});
        background.setStroke(dp(1), Color.argb(74, 255, 255, 255));
        return background;
    }

    // -------------------------------------------------------------------------
    // Air Quality (Open-Meteo & Google)
    // -------------------------------------------------------------------------

    private void addOpenMeteoAirQualityDetails(
            LinearLayout panel,
            JSONObject details,
            boolean animationsAllowed,
            ArrayList<View> staggerTargets) {
        JSONObject raw = details == null ? null : details.optJSONObject("raw");
        JSONObject current = raw == null ? null : raw.optJSONObject("current");
        JSONObject hourly = raw == null ? null : raw.optJSONObject("hourly");
        Double european = OpenMeteoEnvironmentClient.number(current, "european_aqi");
        Double us = OpenMeteoEnvironmentClient.number(current, "us_aqi");
        boolean useEuropean = european != null;
        Double score = useEuropean ? european : us;
        String scale = useEuropean ? "European AQI" : "US AQI";
        String category = score == null ? "Unavailable" : useEuropean
                ? OpenMeteoEnvironmentClient.europeanCategory((int) Math.round(score))
                : OpenMeteoEnvironmentClient.usCategory((int) Math.round(score));
        EnvironmentMetrics.AqiScale metricScale = useEuropean
                ? EnvironmentMetrics.AqiScale.EUROPEAN_AQI
                : EnvironmentMetrics.AqiScale.US_AQI;
        double numericScore = score == null ? Double.NaN : score;
        String displayScore = score == null ? "—" : Long.toString(Math.round(score));
        int accent = airQualityColor(numericScore, metricScale);

        View hero = airQualityHero(displayScore, numericScore, category, scale, "",
                accent, metricScale, animationsAllowed);
        panel.addView(hero);
        staggerTargets.add(hero);

        String[] keys = {"pm2_5", "pm10", "ozone", "nitrogen_dioxide",
                "sulphur_dioxide", "carbon_monoxide"};
        String[] labels = {"PM2.5", "PM10", "Ozone", "Nitrogen dioxide",
                "Sulphur dioxide", "Carbon monoxide"};
        ArrayList<View> pollutants = new ArrayList<>();
        for (int i = 0; i < keys.length; i++) {
            Double amount = OpenMeteoEnvironmentClient.number(current, keys[i]);
            if (amount != null) {
                String formattedValue = OpenMeteoEnvironmentClient.format(amount);
                String unit = "µg/m³";
                float norm = EnvironmentMetrics.pollutantNormalizedLevel(keys[i], amount, unit);
                pollutants.add(environmentMetricRow(
                        labels[i], formattedValue, unit, norm, null, null,
                        animationsAllowed, 200L + pollutants.size() * 45L));
            }
        }
        if (!pollutants.isEmpty()) {
            View heading = sectionHeading("POLLUTANTS", null);
            panel.addView(heading);
            staggerTargets.add(heading);
            addEnvironmentResponsiveCards(panel, pollutants, staggerTargets);
        }

        JSONArray times = hourly == null ? null : hourly.optJSONArray("time");
        String currentTime = current == null ? "" : current.optString("time", "");
        if (times == null) return;
        // A cached response can be hours old, so start at the hour it is now at the location.
        String currentHour = localHour(raw.optInt("utc_offset_seconds", Integer.MIN_VALUE));
        if (currentHour.compareTo(currentTime) > 0) currentTime = currentHour;
        ArrayList<HourlyAqiPoint> points = new ArrayList<>();
        String aqiKey = useEuropean ? "european_aqi" : "us_aqi";
        for (int i = 0; i < times.length() && points.size() < 24; i++) {
            String time = times.optString(i, "");
            if (!currentTime.isEmpty() && time.compareTo(currentTime) < 0) continue;
            Double value = OpenMeteoEnvironmentClient.numberAt(hourly, aqiKey, i);
            if (value == null) continue;
            int rounded = (int) Math.round(value);
            String cat = useEuropean
                    ? OpenMeteoEnvironmentClient.europeanCategory(rounded)
                    : OpenMeteoEnvironmentClient.usCategory(rounded);
            JSONObject index = new JSONObject();
            try {
                index.put("aqi", rounded);
                index.put("category", cat);
            } catch (Exception ignored) { }
            String label = time.length() >= 16
                    ? WeatherTimeFormat.clock(host, time.substring(11, 16)) : time;
            points.add(new HourlyAqiPoint(
                    label, rounded, cat, airQualityColor(rounded, metricScale), index));
        }
        addHourlyAqiSection(panel, points, animationsAllowed, staggerTargets);
    }

    private static String localHour(int utcOffsetSeconds) {
        if (Math.abs((long) utcOffsetSeconds) > 18L * 3600L) return "";
        return java.time.LocalDateTime.now(java.time.ZoneOffset.ofTotalSeconds(utcOffsetSeconds))
                .truncatedTo(java.time.temporal.ChronoUnit.HOURS)
                .format(java.time.format.DateTimeFormatter.ofPattern(
                        "yyyy-MM-dd'T'HH:mm", java.util.Locale.ROOT));
    }

    private static boolean hourHasPassed(String startTime) {
        try {
            return java.time.OffsetDateTime.parse(startTime).toInstant()
                    .plusSeconds(3600L).isBefore(java.time.Instant.now());
        } catch (Exception ignored) {
            return false;
        }
    }

    private void addAirQualityDialogContent(
            LinearLayout panel,
            JSONObject details,
            boolean animationsAllowed,
            ArrayList<View> staggerTargets) {
        JSONObject current = details == null ? null : details.optJSONObject("current");
        JSONObject index = universalAqiIndex(current == null ? null : current.optJSONArray("indexes"));
        Double numericAqi = WeatherActivityFoundation.numberValue(index, "aqi");
        String displayScore = aqiDisplayValue(index);
        String dominant = index == null ? ""
                : formatDominantPollutant(
                        WeatherActivityFoundation.stringValue(index, "dominantPollutant"));
        String category = index == null ? "Current air quality unavailable"
                : WeatherActivityFoundation.firstNonEmpty(
                        WeatherActivityFoundation.stringValue(index, "category"),
                        "Current air quality");
        View hero = airQualityHero(
                displayScore,
                numericAqi == null ? Double.NaN : numericAqi,
                category,
                "Universal AQI",
                dominant,
                airQualityColor(numericAqi == null ? Double.NaN : numericAqi,
                        EnvironmentMetrics.AqiScale.UNIVERSAL_AQI),
                EnvironmentMetrics.AqiScale.UNIVERSAL_AQI,
                animationsAllowed);
        panel.addView(hero);
        staggerTargets.add(hero);

        JSONObject recommendations = current == null
                ? null : current.optJSONObject("healthRecommendations");
        View guidance = airQualityGuidanceCard(recommendations, animationsAllowed);
        if (guidance != null) {
            View heading = sectionHeading("HEALTH GUIDANCE", null);
            panel.addView(heading);
            staggerTargets.add(heading);
            panel.addView(guidance);
            staggerTargets.add(guidance);
        }

        JSONArray pollutants = current == null ? null : current.optJSONArray("pollutants");
        if (pollutants != null) {
            ArrayList<View> pollutantCards = new ArrayList<>();
            for (int i = 0; i < pollutants.length(); i++) {
                JSONObject pollutant = pollutants.optJSONObject(i);
                JSONObject concentration = pollutant == null
                        ? null : pollutant.optJSONObject("concentration");
                Double concentrationValue = WeatherActivityFoundation.numberValue(concentration, "value");
                if (pollutant == null || concentrationValue == null) continue;
                String code = WeatherActivityFoundation.stringValue(pollutant, "code");
                String pollutantName = WeatherActivityFoundation.firstNonEmpty(
                        WeatherActivityFoundation.stringValue(pollutant, "displayName"),
                        code.toUpperCase(Locale.ROOT));
                String units = environmentConcentrationUnit(
                        WeatherActivityFoundation.stringValue(concentration, "units"));
                String formattedNumber = WeatherActivityFoundation.trimNumber(concentrationValue);
                float norm = EnvironmentMetrics.pollutantNormalizedLevel(
                        code.isEmpty() ? pollutantName : code, concentrationValue, units);
                JSONObject addInfo = pollutant.optJSONObject("additionalInfo");
                String sources = addInfo == null ? ""
                        : WeatherActivityFoundation.stringValue(addInfo, "sources");
                String effects = addInfo == null ? ""
                        : WeatherActivityFoundation.stringValue(addInfo, "effects");
                View metric = environmentMetricRow(
                        pollutantName, formattedNumber, units, norm, sources, effects,
                        animationsAllowed, 200L + pollutantCards.size() * 45L);
                String accessibleValue = formattedNumber + (units.isEmpty() ? "" : " " + units);
                metric.setContentDescription((pollutantName.isEmpty()
                        ? code.toUpperCase(Locale.ROOT) : pollutantName) + ", " + accessibleValue);
                pollutantCards.add(metric);
            }
            if (!pollutantCards.isEmpty()) {
                View heading = sectionHeading("POLLUTANTS", null);
                panel.addView(heading);
                staggerTargets.add(heading);
                addEnvironmentResponsiveCards(panel, pollutantCards, staggerTargets);
            }
        }

        JSONObject forecast = details == null ? null : details.optJSONObject("forecast");
        JSONArray hours = forecast == null ? null : forecast.optJSONArray("hourlyForecasts");
        if (hours == null || hours.length() == 0) {
            View heading = sectionHeading("NEXT 24 HOURS", null);
            panel.addView(heading);
            staggerTargets.add(heading);
            View empty = environmentDetailBlock(
                    "Hourly outlook", "No hourly forecast was returned.");
            panel.addView(empty);
            staggerTargets.add(empty);
            return;
        }

        ZoneId zone = WeatherActivityFoundation.responseZone(
                host.lastCurrentWeather, host.lastHourlyWeather, host.lastDailyWeather);
        ArrayList<HourlyAqiPoint> points = new ArrayList<>();
        for (int i = 0; i < hours.length(); i++) {
            JSONObject hour = hours.optJSONObject(i);
            if (hour == null || hourHasPassed(
                    WeatherActivityFoundation.stringValue(hour, "dateTime"))) continue;
            JSONObject hourIndex = universalAqiIndex(hour.optJSONArray("indexes"));
            Double val = WeatherActivityFoundation.numberValue(hourIndex, "aqi");
            String time = formatEnvironmentalHour(
                    WeatherActivityFoundation.stringValue(hour, "dateTime"), zone);
            String cat = hourIndex == null ? "Unavailable"
                    : WeatherActivityFoundation.stringValue(hourIndex, "category");
            points.add(new HourlyAqiPoint(
                    time, val == null ? Float.NaN : val.floatValue(), cat,
                    airQualityColor(val == null ? Double.NaN : val,
                            EnvironmentMetrics.AqiScale.UNIVERSAL_AQI), hourIndex));
        }
        addHourlyAqiSection(panel, points, animationsAllowed, staggerTargets);
    }

    private void addHourlyAqiSection(
            LinearLayout panel,
            ArrayList<HourlyAqiPoint> points,
            boolean animationsAllowed,
            ArrayList<View> staggerTargets) {
        if (points == null || points.isEmpty()) return;

        float minVal = Float.POSITIVE_INFINITY;
        float maxVal = Float.NEGATIVE_INFINITY;
        ArrayList<HourlyAqiPoint> validChartPts = new ArrayList<>();
        for (HourlyAqiPoint pt : points) {
            if (Float.isFinite(pt.value)) {
                validChartPts.add(pt);
                if (pt.value < minVal) minVal = pt.value;
                if (pt.value > maxVal) maxVal = pt.value;
            }
        }
        String rangeLabel = validChartPts.isEmpty()
                ? null
                : (Math.round(minVal) == Math.round(maxVal)
                        ? Integer.toString(Math.round(maxVal))
                        : Math.round(minVal) + " – " + Math.round(maxVal));

        View heading = sectionHeading("NEXT 24 HOURS", rangeLabel);
        panel.addView(heading);
        staggerTargets.add(heading);

        if (validChartPts.size() >= 2) {
            float[] vals = new float[validChartPts.size()];
            String[] times = new String[validChartPts.size()];
            String[] cats = new String[validChartPts.size()];
            int[] colors = new int[validChartPts.size()];
            for (int i = 0; i < validChartPts.size(); i++) {
                HourlyAqiPoint p = validChartPts.get(i);
                vals[i] = p.value;
                times[i] = p.time;
                cats[i] = UiTranslations.text(host, p.category);
                colors[i] = p.color;
            }

            LinearLayout chartCard = new LinearLayout(host);
            chartCard.setOrientation(LinearLayout.VERTICAL);
            chartCard.setPadding(dp(10), dp(10), dp(10), dp(8));
            chartCard.setBackground(host.newEnvironmentalGlassDrawable(dp(20), false));
            EnvironmentVisualViews.TrendChartView chartView =
                    new EnvironmentVisualViews.TrendChartView(host);
            chartView.setContentDescription(UiTranslations.text(host,
                    "24-hour air quality forecast. Swipe horizontally for later hours."));
            chartView.setData(vals, times, cats, colors, false, "", environmentAccentColor(),
                    rangeLabel == null ? "" : UiTranslations.text(host, "Range") + " · " + rangeLabel,
                    animationsAllowed);
            chartCard.addView(chartView, new LinearLayout.LayoutParams(-1, dp(148)));
            LinearLayout.LayoutParams chartLp = new LinearLayout.LayoutParams(-1, -2);
            chartLp.bottomMargin = dp(8);
            panel.addView(chartCard, chartLp);
            staggerTargets.add(chartCard);
        }

        HorizontalScrollView scroller = host.new GestureHorizontalScrollView(host);
        scroller.setHorizontalScrollBarEnabled(false);
        scroller.setOverScrollMode(View.OVER_SCROLL_ALWAYS);
        scroller.setContentDescription(UiTranslations.text(host,
                "24-hour air quality forecast. Swipe horizontally for later hours."));
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(1), dp(2), dp(2));
        for (HourlyAqiPoint pt : points) {
            row.addView(airQualityForecastCell(pt.time, pt.index, pt.color));
        }
        scroller.addView(row, new HorizontalScrollView.LayoutParams(-2, -2));
        panel.addView(scroller, new LinearLayout.LayoutParams(-1, dp(112)));
        staggerTargets.add(scroller);
    }

    private View airQualityHero(
            String scoreValue,
            double numericScore,
            String category,
            String scale,
            String dominant,
            int accent,
            EnvironmentMetrics.AqiScale metricScale,
            boolean animationsAllowed) {
        FrameLayout card = new FrameLayout(host);
        card.setBackground(host.newEnvironmentalGlassDrawable(dp(22), false));
        applyRoundedOutlineClip(card, dp(22));

        EnvironmentVisualViews.AmbientHeroBackdropView backdrop =
                new EnvironmentVisualViews.AmbientHeroBackdropView(host, false);
        backdrop.setAccent(accent, !Double.isFinite(numericScore));
        backdrop.setAnimationsAllowed(animationsAllowed);
        card.addView(backdrop, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout hero = new LinearLayout(host);
        hero.setOrientation(LinearLayout.HORIZONTAL);
        hero.setGravity(Gravity.CENTER_VERTICAL);
        hero.setPadding(dp(14), dp(14), dp(14), dp(14));
        card.addView(hero, new FrameLayout.LayoutParams(-1, -2));

        String displayScore = scoreValue == null || scoreValue.isEmpty() ? "—" : scoreValue;
        String shortScale = "European AQI".equals(scale) ? "EU AQI"
                : "US AQI".equals(scale) ? "US AQI" : "UAQI";
        float gaugeFraction = EnvironmentMetrics.aqiGaugeFraction(numericScore, metricScale);

        EnvironmentVisualViews.GaugeView gauge = new EnvironmentVisualViews.GaugeView(host);
        gauge.setState(gaugeFraction, accent, displayScore, numericScore, false,
                shortScale, animationsAllowed, 140L);
        hero.addView(gauge, new LinearLayout.LayoutParams(dp(106), dp(106)));

        LinearLayout copy = new LinearLayout(host);
        copy.setOrientation(LinearLayout.VERTICAL);

        TextView statusLabel = text("CURRENT STATUS", 9, true, environmentAccentColor());
        statusLabel.setLetterSpacing(0.08f);
        copy.addView(statusLabel);

        String safeCategory = WeatherActivityFoundation.firstNonEmpty(
                category, "Current air quality unavailable");
        View status = environmentStatusLine(safeCategory, accent, 17, true);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(-1, -2);
        statusLp.topMargin = dp(4);
        copy.addView(status, statusLp);

        TextView detail = text(dominant == null || dominant.isEmpty()
                ? scale
                : UiTranslations.text(host, "Main pollutant") + " · " + dominant,
                11, false, WeatherActivityFoundation.SOFT_WHITE);
        detail.setPadding(0, dp(4), 0, 0);
        detail.setMaxLines(2);
        copy.addView(detail);

        if (Double.isFinite(numericScore)) {
            EnvironmentVisualViews.SpectrumBarView spectrum =
                    new EnvironmentVisualViews.SpectrumBarView(host);
            float pos = EnvironmentMetrics.aqiSeverityPosition(numericScore, metricScale);
            spectrum.setPosition(pos, accent, animationsAllowed, 200L);
            LinearLayout.LayoutParams specLp = new LinearLayout.LayoutParams(-1, dp(16));
            specLp.topMargin = dp(9);
            copy.addView(spectrum, specLp);

            LinearLayout scaleEnds = new LinearLayout(host);
            scaleEnds.setOrientation(LinearLayout.HORIZONTAL);
            TextView goodLabel = text("Good", 9, false, WeatherActivityFoundation.FAINT_WHITE);
            scaleEnds.addView(goodLabel, new LinearLayout.LayoutParams(0, -2, 1f));
            TextView poorLabel = text("Poor", 9, false, WeatherActivityFoundation.FAINT_WHITE);
            poorLabel.setGravity(Gravity.END);
            scaleEnds.addView(poorLabel, new LinearLayout.LayoutParams(0, -2, 1f));
            copy.addView(scaleEnds);
        }

        LinearLayout.LayoutParams copyLp = new LinearLayout.LayoutParams(0, -2, 1f);
        copyLp.leftMargin = dp(14);
        hero.addView(copy, copyLp);

        card.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        card.setContentDescription(UiTranslations.text(host, scale) + " "
                + ("—".equals(displayScore)
                        ? UiTranslations.text(host, "unavailable") : displayScore)
                + ", " + UiTranslations.text(host, safeCategory)
                + (dominant == null || dominant.isEmpty() ? "" : ", "
                        + UiTranslations.text(host, "main pollutant") + " " + dominant));
        host.makeChildrenUnimportant(card);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(2);
        card.setLayoutParams(lp);
        return card;
    }

    private View airQualityGuidanceCard(JSONObject recommendations, boolean animationsAllowed) {
        if (recommendations == null) return null;
        String[][] specs = new String[][]{
                {"generalPopulation", "General"},
                {"athletes", "Athletes"},
                {"children", "Children"},
                {"elderly", "Elderly"},
                {"lungDiseasePopulation", "Lung"},
                {"heartDiseasePopulation", "Heart"},
                {"pregnantWomen", "Pregnancy"}
        };
        ArrayList<String> labels = new ArrayList<>();
        ArrayList<String> texts = new ArrayList<>();
        for (String[] spec : specs) {
            String value = WeatherActivityFoundation.stringValue(recommendations, spec[0]);
            if (!value.isEmpty()) {
                labels.add(UiTranslations.text(host, spec[1]));
                texts.add(value);
            }
        }
        if (texts.isEmpty()) return null;

        int accent = environmentAccentColor();
        LinearLayout card = new LinearLayout(host);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(12), dp(14), dp(13));
        card.setBackground(host.newEnvironmentalGlassDrawable(dp(18), false));

        final TextView body = text(texts.get(0), 12.5f, false, WeatherActivityFoundation.SOFT_WHITE);
        body.setLineSpacing(dp(2), 1.06f);
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(-1, -2);

        if (texts.size() > 1) {
            HorizontalScrollView chipScroller = host.new GestureHorizontalScrollView(host);
            chipScroller.setHorizontalScrollBarEnabled(false);
            LinearLayout chipRow = new LinearLayout(host);
            chipRow.setOrientation(LinearLayout.HORIZONTAL);

            ArrayList<TextView> chips = new ArrayList<>();
            int[] selectedIndex = {0};
            for (int i = 0; i < labels.size(); i++) {
                final int idx = i;
                TextView chip = new TextView(host);
                chip.setText(labels.get(i));
                chip.setTextSize(10.5f);
                chip.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                chip.setPadding(dp(11), dp(5), dp(11), dp(5));
                chip.setClickable(true);
                chip.setFocusable(true);
                styleChip(chip, i == 0, accent);
                chip.setOnClickListener(v -> {
                    if (selectedIndex[0] == idx) return;
                    selectedIndex[0] = idx;
                    for (int c = 0; c < chips.size(); c++) {
                        styleChip(chips.get(c), c == idx, accent);
                    }
                    String nextBody = texts.get(idx);
                    if (animationsAllowed) {
                        ViewMotion.of(body).cancel();
                        ViewMotion.of(body).alpha(0f).setDuration(90L).withEndAction(() -> {
                            body.setText(nextBody);
                            ViewMotion.of(body).alpha(1f).setDuration(140L).start();
                        }).start();
                    } else {
                        body.setText(nextBody);
                    }
                    card.setContentDescription(UiTranslations.text(host, "Health guidance")
                            + ", " + labels.get(idx) + ": " + nextBody);
                });
                chips.add(chip);
                LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(-2, -2);
                if (i > 0) chipLp.leftMargin = dp(6);
                chipRow.addView(chip, chipLp);
            }
            chipScroller.addView(chipRow, new HorizontalScrollView.LayoutParams(-2, -2));
            card.addView(chipScroller);
            bodyLp.topMargin = dp(9);
        }

        card.addView(body, bodyLp);
        card.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        card.setContentDescription(UiTranslations.text(host, "Health guidance")
                + ": " + texts.get(0));
        return card;
    }

    private void styleChip(TextView chip, boolean selected, int accent) {
        chip.setTextColor(selected ? WeatherActivityFoundation.WHITE : WeatherActivityFoundation.SOFT_WHITE);
        GradientDrawable bg = host.roundedBg(
                selected ? EnvironmentVisualViews.withAlpha(accent, 78) : Color.argb(28, 255, 255, 255),
                dp(14));
        bg.setStroke(dp(1),
                selected ? EnvironmentVisualViews.withAlpha(accent, 175) : Color.argb(46, 255, 255, 255));
        chip.setBackground(bg);
    }

    // -------------------------------------------------------------------------
    // Pollen (Google & Open-Meteo) — Hero + Day Selector + Breakdown
    // -------------------------------------------------------------------------

    private void addOpenMeteoPollenDetails(
            LinearLayout panel,
            JSONObject details,
            boolean animationsAllowed,
            ArrayList<View> staggerTargets) {
        JSONObject raw = details == null ? null : details.optJSONObject("raw");
        JSONObject hourly = raw == null ? null : raw.optJSONObject("hourly");
        JSONArray times = hourly == null ? null : hourly.optJSONArray("time");
        if (times == null || times.length() == 0) {
            View empty = environmentDetailBlock("Pollen", "No forecast available.");
            panel.addView(empty);
            staggerTargets.add(empty);
            return;
        }

        String[] keys = OpenMeteoEnvironmentClient.pollenKeys();
        String[] labels = OpenMeteoEnvironmentClient.pollenLabels();
        LinkedHashMap<String, double[]> dayMaxima = new LinkedHashMap<>();
        LinkedHashMap<String, ArrayList<Integer>> dayHourIndices = new LinkedHashMap<>();

        for (int i = 0; i < times.length(); i++) {
            String time = times.optString(i, "");
            if (time.length() < 10) continue;
            String date = time.substring(0, 10);
            double[] maxima = dayMaxima.get(date);
            if (maxima == null) {
                if (dayMaxima.size() >= 4) break;
                maxima = new double[keys.length];
                Arrays.fill(maxima, Double.NaN);
                dayMaxima.put(date, maxima);
                dayHourIndices.put(date, new ArrayList<>());
            }
            dayHourIndices.get(date).add(i);
            for (int j = 0; j < keys.length; j++) {
                Double value = OpenMeteoEnvironmentClient.numberAt(hourly, keys[j], i);
                if (value != null && (Double.isNaN(maxima[j]) || value > maxima[j])) {
                    maxima[j] = value;
                }
            }
        }

        if (dayMaxima.isEmpty()) {
            View empty = environmentDetailBlock("Pollen", "No forecast available.");
            panel.addView(empty);
            staggerTargets.add(empty);
            return;
        }

        Locale locale = AppLocaleManager.activeLocale(host);
        ArrayList<PollenDayData> days = new ArrayList<>();
        int dayIdx = 0;
        for (Map.Entry<String, double[]> entry : dayMaxima.entrySet()) {
            String isoDate = entry.getKey();
            double[] maxima = entry.getValue();
            String fullDateLabel = isoDate;
            String shortWeekday = dayIdx == 0 ? UiTranslations.text(host, "Today") : isoDate;
            String dayNumber = "";
            try {
                LocalDate local = LocalDate.parse(isoDate);
                fullDateLabel = AppLocaleManager.capitalize(
                        local.format(DateTimeFormatter.ofPattern("EEEE d MMM", locale)), locale);
                shortWeekday = dayIdx == 0 ? UiTranslations.text(host, "Today")
                        : AppLocaleManager.capitalize(
                                local.format(DateTimeFormatter.ofPattern("EEE", locale)), locale);
                dayNumber = Integer.toString(local.getDayOfMonth());
            } catch (Exception ignored) { }

            double peak = Double.NaN;
            int dominantIdx = -1;
            for (int j = 0; j < keys.length; j++) {
                if (!Double.isNaN(maxima[j]) && (Double.isNaN(peak) || maxima[j] > peak)) {
                    peak = maxima[j];
                    dominantIdx = j;
                }
            }

            boolean noReading = Double.isNaN(peak);
            String tierCat = EnvironmentMetrics.openMeteoPollenCategoryKey(peak);
            int color = openMeteoPollenColor(peak);
            String dominantName = dominantIdx >= 0 ? UiTranslations.text(host, labels[dominantIdx]) : "";

            PollenDayData day = new PollenDayData();
            day.eyebrow = fullDateLabel.toUpperCase(locale);
            day.shortWeekday = shortWeekday;
            day.dayNumber = dayNumber;
            day.chipPeakText = noReading ? "—"
                    : OpenMeteoEnvironmentClient.format(peak);
            day.heroValueText = noReading ? "—" : OpenMeteoEnvironmentClient.format(peak);
            day.heroNumeric = noReading ? Double.NaN : peak;
            day.heroDecimal = true;
            day.heroScale = UiTranslations.text(host, "grains/m³");
            day.heroFraction = EnvironmentMetrics.openMeteoPollenFraction(peak);
            day.color = color;
            day.statusTitle = UiTranslations.text(host, noReading ? "No data" : tierCat);
            day.summaryCopy = noReading
                    ? UiTranslations.text(host, "No pollen reading")
                    : (peak <= 0d
                            ? UiTranslations.text(host, "No pollen detected")
                            : UiTranslations.text(host, "Highest reading") + " · " + dominantName);
            day.outOfSeason = noReading || peak <= 0d;
            day.discreteHeroSegments = 0;
            day.filledHeroSegments = 0;

            for (int j = 0; j < keys.length; j++) {
                if (Double.isNaN(maxima[j])) continue;
                PollenSpecies species = new PollenSpecies();
                species.name = labels[j];
                species.category = UiTranslations.text(host,
                        EnvironmentMetrics.openMeteoPollenCategoryKey(maxima[j]));
                species.badgeText = OpenMeteoEnvironmentClient.format(maxima[j])
                        + " " + UiTranslations.text(host, "grains/m³");
                species.fraction = EnvironmentMetrics.openMeteoPollenFraction(maxima[j]);
                species.discreteSegments = 0;
                species.filledSegments = 0;
                species.color = openMeteoPollenColor(maxima[j]);
                species.iconKind = openMeteoIconKind(keys[j]);
                day.species.add(species);
            }

            // Build hourly peak curve for dominant species when non-zero
            if (dominantIdx >= 0 && peak > 0d) {
                ArrayList<Integer> hourIndices = dayHourIndices.get(isoDate);
                if (hourIndices != null && hourIndices.size() >= 2) {
                    ArrayList<Float> vals = new ArrayList<>();
                    ArrayList<String> tLabels = new ArrayList<>();
                    ArrayList<String> cLabels = new ArrayList<>();
                    ArrayList<Integer> cInts = new ArrayList<>();
                    String key = keys[dominantIdx];
                    for (int hIdx : hourIndices) {
                        Double hv = OpenMeteoEnvironmentClient.numberAt(hourly, key, hIdx);
                        if (hv == null) continue;
                        String rawTime = times.optString(hIdx, "");
                        String clock = rawTime.length() >= 16
                                ? WeatherTimeFormat.clock(host, rawTime.substring(11, 16))
                                : rawTime;
                        vals.add(hv.floatValue());
                        tLabels.add(clock);
                        cLabels.add(UiTranslations.text(host,
                                EnvironmentMetrics.openMeteoPollenCategoryKey(hv)));
                        cInts.add(openMeteoPollenColor(hv));
                    }
                    if (vals.size() >= 2) {
                        day.chartTitle = UiTranslations.text(host, "HOURLY PEAK")
                                + " · " + dominantName.toUpperCase(locale);
                        day.chartValues = new float[vals.size()];
                        day.chartTimes = tLabels.toArray(new String[0]);
                        day.chartCats = cLabels.toArray(new String[0]);
                        day.chartColors = new int[cInts.size()];
                        for (int k = 0; k < vals.size(); k++) {
                            day.chartValues[k] = vals.get(k);
                            day.chartColors[k] = cInts.get(k);
                        }
                    }
                }
            }

            days.add(day);
            dayIdx++;
        }

        renderPollenInteractiveLayout(panel, days, animationsAllowed, staggerTargets);
    }

    private void addPollenDialogContent(
            LinearLayout panel,
            JSONObject details,
            boolean animationsAllowed,
            ArrayList<View> staggerTargets) {
        JSONArray daysArray = details == null ? null : details.optJSONArray("dailyInfo");
        if (daysArray == null || daysArray.length() == 0) {
            View empty = environmentDetailBlock(
                    "Five-day outlook", "No pollen forecast was returned.");
            panel.addView(empty);
            staggerTargets.add(empty);
            return;
        }

        Locale locale = AppLocaleManager.activeLocale(host);
        ArrayList<PollenDayData> days = new ArrayList<>();
        for (int i = 0; i < daysArray.length(); i++) {
            JSONObject dayObj = daysArray.optJSONObject(i);
            if (dayObj == null) continue;
            JSONObject dateObj = dayObj.optJSONObject("date");
            String dateLabel = pollenDateLabel(dateObj, i);

            JSONArray types = dayObj.optJSONArray("pollenTypeInfo");
            int highestValue = -1;
            String highestCategory = "";
            String dominantTypeName = "";
            boolean anyTypeInSeason = false;
            if (types != null) {
                for (int j = 0; j < types.length(); j++) {
                    JSONObject type = types.optJSONObject(j);
                    if (type == null) continue;
                    if (type.optBoolean("inSeason", false)) anyTypeInSeason = true;
                    JSONObject typeIndex = type.optJSONObject("indexInfo");
                    int val = typeIndex == null ? -1 : typeIndex.optInt("value", -1);
                    if (val > highestValue) {
                        highestValue = val;
                        highestCategory = WeatherActivityFoundation.stringValue(typeIndex, "category");
                        dominantTypeName = WeatherActivityFoundation.firstNonEmpty(
                                WeatherActivityFoundation.stringValue(type, "displayName"),
                                WeatherActivityFoundation.prettyEnum(
                                        WeatherActivityFoundation.stringValue(type, "code")));
                    }
                }
            }

            boolean outOfSeason = highestValue < 0 && types != null && types.length() > 0 && !anyTypeInSeason;
            int color = pollenColor(highestValue);

            PollenDayData day = new PollenDayData();
            day.eyebrow = dateLabel.toUpperCase(locale);
            day.shortWeekday = pollenShortWeekday(dateObj, i);
            day.dayNumber = pollenDayNumber(dateObj, i);
            day.chipPeakText = highestValue < 0 ? "—" : "UPI " + highestValue;
            day.heroValueText = highestValue < 0 ? "—" : Integer.toString(highestValue);
            day.heroNumeric = highestValue < 0 ? Double.NaN : highestValue;
            day.heroDecimal = false;
            day.heroScale = "UPI / 5";
            day.heroFraction = EnvironmentMetrics.pollenUpiFraction(highestValue);
            day.color = color;
            day.statusTitle = highestValue < 0
                    ? UiTranslations.text(host, outOfSeason ? "Out of season" : "No index")
                    : WeatherActivityFoundation.firstNonEmpty(
                            highestCategory, UiTranslations.text(host, "Universal Pollen Index"));
            day.summaryCopy = highestValue < 0
                    ? UiTranslations.text(host, outOfSeason
                            ? "No in-season pollen index." : "Daily index unavailable")
                    : (dominantTypeName.isEmpty()
                            ? UiTranslations.text(host, "Universal Pollen Index")
                            : UiTranslations.text(host, "Highest reading") + " · " + dominantTypeName);
            day.outOfSeason = outOfSeason || highestValue <= 0;
            day.discreteHeroSegments = 5;
            day.filledHeroSegments = Math.max(0, highestValue);

            String recommendation = "";
            String recommendationType = "";
            int recommendationIdx = -1;
            if (types != null) {
                for (int j = 0; j < types.length(); j++) {
                    JSONObject type = types.optJSONObject(j);
                    if (type == null) continue;
                    String code = WeatherActivityFoundation.stringValue(type, "code");
                    String typeName = WeatherActivityFoundation.firstNonEmpty(
                            WeatherActivityFoundation.stringValue(type, "displayName"),
                            WeatherActivityFoundation.prettyEnum(code));
                    if (typeName.isEmpty()) continue;
                    JSONObject typeIndex = type.optJSONObject("indexInfo");
                    boolean inSeason = type.optBoolean("inSeason", false);
                    int val = typeIndex == null ? -1 : typeIndex.optInt("value", -1);
                    String cat = typeIndex == null
                            ? (inSeason ? "" : UiTranslations.text(host, "Out of season"))
                            : WeatherActivityFoundation.stringValue(typeIndex, "category");

                    PollenSpecies species = new PollenSpecies();
                    species.name = typeName;
                    species.category = cat;
                    species.badgeText = val < 0
                            ? UiTranslations.text(host, "No index")
                            : "UPI " + val;
                    species.fraction = EnvironmentMetrics.pollenUpiFraction(val);
                    species.discreteSegments = 5;
                    species.filledSegments = Math.max(0, val);
                    species.color = pollenColor(val);
                    species.iconKind = googlePollenIconKind(code, typeName);
                    day.species.add(species);

                    JSONArray recs = type.optJSONArray("healthRecommendations");
                    String candidateRec = recs == null || recs.isNull(0)
                            ? "" : recs.optString(0, "").trim();
                    if (!candidateRec.isEmpty() && val > recommendationIdx) {
                        recommendation = candidateRec;
                        recommendationType = typeName;
                        recommendationIdx = val;
                    }
                }
            }

            JSONArray plants = dayObj.optJSONArray("plantInfo");
            if (plants != null) {
                for (int j = 0; j < plants.length() && day.plants.size() < 6; j++) {
                    JSONObject plant = plants.optJSONObject(j);
                    JSONObject plantIndex = plant == null ? null : plant.optJSONObject("indexInfo");
                    if (plant == null || plantIndex == null) continue;
                    int plantVal = plantIndex.optInt("value", -1);
                    boolean inSeason = plant.optBoolean("inSeason", false);
                    if (plantVal <= 0 && !inSeason) continue;
                    String plantName = WeatherActivityFoundation.firstNonEmpty(
                            WeatherActivityFoundation.stringValue(plant, "displayName"),
                            WeatherActivityFoundation.prettyEnum(
                                    WeatherActivityFoundation.stringValue(plant, "code")));
                    if (plantName.isEmpty()) continue;
                    String plantCat = WeatherActivityFoundation.stringValue(plantIndex, "category");
                    day.plants.add(new PollenPlant(plantName, plantVal, plantCat, inSeason));
                }
            }

            if (!recommendation.isEmpty()) {
                day.guidanceTitle = recommendationType.isEmpty()
                        ? UiTranslations.text(host, "Health guidance")
                        : UiTranslations.text(host, "Health guidance") + " · " + recommendationType;
                day.guidanceBody = recommendation;
            }
            days.add(day);
        }

        if (days.isEmpty()) {
            View empty = environmentDetailBlock(
                    "Five-day outlook", "No pollen forecast was returned.");
            panel.addView(empty);
            staggerTargets.add(empty);
            return;
        }
        renderPollenInteractiveLayout(panel, days, animationsAllowed, staggerTargets);
    }

    private void renderPollenInteractiveLayout(
            LinearLayout panel,
            ArrayList<PollenDayData> days,
            boolean animationsAllowed,
            ArrayList<View> staggerTargets) {
        final PollenHeroHolder hero = buildPollenHeroHolder(days.get(0), animationsAllowed);
        panel.addView(hero.card);
        staggerTargets.add(hero.card);

        final int[] selectedIdx = {0};
        final FrameLayout breakdownHost = new FrameLayout(host);
        final LinearLayout.LayoutParams breakdownLp = new LinearLayout.LayoutParams(-1, -2);
        breakdownLp.topMargin = dp(10);

        if (days.size() > 1) {
            boolean fitInline = days.size() <= 5
                    && host.getResources().getConfiguration().screenWidthDp >= 340;
            LinearLayout strip = new LinearLayout(host);
            strip.setOrientation(LinearLayout.HORIZONTAL);
            strip.setBaselineAligned(false);
            strip.setPadding(0, dp(2), 0, dp(2));

            ArrayList<PollenDayPillHolder> pillHolders = new ArrayList<>();
            for (int i = 0; i < days.size(); i++) {
                final int idx = i;
                PollenDayData d = days.get(i);
                PollenDayPillHolder pill = buildPollenDayPill(d, i == 0);
                pill.root.setOnClickListener(v -> {
                    if (selectedIdx[0] == idx) return;
                    selectedIdx[0] = idx;
                    for (int p = 0; p < pillHolders.size(); p++) {
                        stylePollenDayPill(pillHolders.get(p), days.get(p), p == idx);
                    }
                    updatePollenHero(hero, days.get(idx), animationsAllowed, true);
                    swapPollenBreakdown(breakdownHost, days.get(idx), animationsAllowed);
                });
                pillHolders.add(pill);
                LinearLayout.LayoutParams lp = fitInline
                        ? new LinearLayout.LayoutParams(0, -2, 1f)
                        : new LinearLayout.LayoutParams(dp(84), -2);
                if (i > 0) lp.leftMargin = dp(fitInline ? 6 : 7);
                strip.addView(pill.root, lp);
            }
            LinearLayout.LayoutParams stripLp = new LinearLayout.LayoutParams(-1, -2);
            stripLp.topMargin = dp(10);
            if (fitInline) {
                panel.addView(strip, stripLp);
                staggerTargets.add(strip);
            } else {
                HorizontalScrollView dayScroller = host.new GestureHorizontalScrollView(host);
                dayScroller.setHorizontalScrollBarEnabled(false);
                dayScroller.setOverScrollMode(View.OVER_SCROLL_ALWAYS);
                dayScroller.addView(strip, new HorizontalScrollView.LayoutParams(-2, -2));
                panel.addView(dayScroller, stripLp);
                staggerTargets.add(dayScroller);
            }
        }

        breakdownHost.addView(buildPollenDayBreakdown(days.get(0), animationsAllowed),
                new FrameLayout.LayoutParams(-1, -2));
        panel.addView(breakdownHost, breakdownLp);
        staggerTargets.add(breakdownHost);
    }

    private PollenHeroHolder buildPollenHeroHolder(PollenDayData initial, boolean animationsAllowed) {
        FrameLayout card = new FrameLayout(host);
        card.setBackground(host.newEnvironmentalGlassDrawable(dp(22), false));
        applyRoundedOutlineClip(card, dp(22));

        EnvironmentVisualViews.AmbientHeroBackdropView backdrop =
                new EnvironmentVisualViews.AmbientHeroBackdropView(host, true);
        backdrop.setAnimationsAllowed(animationsAllowed);
        card.addView(backdrop, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout heroRow = new LinearLayout(host);
        heroRow.setOrientation(LinearLayout.HORIZONTAL);
        heroRow.setGravity(Gravity.CENTER_VERTICAL);
        heroRow.setPadding(dp(14), dp(14), dp(14), dp(14));
        card.addView(heroRow, new FrameLayout.LayoutParams(-1, -2));

        EnvironmentVisualViews.GaugeView gauge = new EnvironmentVisualViews.GaugeView(host);
        heroRow.addView(gauge, new LinearLayout.LayoutParams(dp(106), dp(106)));

        LinearLayout copy = new LinearLayout(host);
        copy.setOrientation(LinearLayout.VERTICAL);

        TextView eyebrow = text("", 9, true, environmentAccentColor());
        eyebrow.setLetterSpacing(0.08f);
        eyebrow.setMaxLines(1);
        eyebrow.setEllipsize(TextUtils.TruncateAt.END);
        copy.addView(eyebrow);

        LinearLayout statusLine = new LinearLayout(host);
        statusLine.setGravity(Gravity.CENTER_VERTICAL);
        View dot = new View(host);
        statusLine.addView(dot, new LinearLayout.LayoutParams(dp(8), dp(8)));
        TextView statusTitle = text("", 17, true, WeatherActivityFoundation.WHITE);
        statusTitle.setMaxLines(2);
        statusTitle.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(0, -2, 1f);
        stLp.leftMargin = dp(6);
        statusLine.addView(statusTitle, stLp);
        LinearLayout.LayoutParams statusLineLp = new LinearLayout.LayoutParams(-1, -2);
        statusLineLp.topMargin = dp(4);
        copy.addView(statusLine, statusLineLp);

        TextView summary = text("", 11, false, WeatherActivityFoundation.SOFT_WHITE);
        summary.setPadding(0, dp(4), 0, 0);
        summary.setMaxLines(2);
        copy.addView(summary);

        EnvironmentVisualViews.SegmentedTrackView track =
                new EnvironmentVisualViews.SegmentedTrackView(host, initial.discreteHeroSegments);
        LinearLayout.LayoutParams trackLp = new LinearLayout.LayoutParams(-1, dp(5));
        trackLp.topMargin = dp(10);
        copy.addView(track, trackLp);

        LinearLayout.LayoutParams copyLp = new LinearLayout.LayoutParams(0, -2, 1f);
        copyLp.leftMargin = dp(14);
        heroRow.addView(copy, copyLp);

        PollenHeroHolder holder = new PollenHeroHolder(
                card, backdrop, gauge, eyebrow, dot, statusTitle, summary, track);
        updatePollenHero(holder, initial, animationsAllowed, false);
        card.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        return holder;
    }

    private void updatePollenHero(
            PollenHeroHolder holder,
            PollenDayData day,
            boolean animationsAllowed,
            boolean fromSelectionChange) {
        holder.backdrop.setAccent(day.color, day.outOfSeason);
        holder.gauge.setState(
                day.heroFraction,
                day.color,
                day.heroValueText,
                day.heroNumeric,
                day.heroDecimal,
                day.heroScale,
                animationsAllowed,
                fromSelectionChange ? 0L : 140L);
        holder.eyebrow.setText(day.eyebrow);
        holder.dot.setBackground(host.roundedBg(day.color, dp(5)));
        holder.statusTitle.setText(day.statusTitle);
        holder.summary.setText(day.summaryCopy);
        holder.track.setFill(
                day.heroFraction,
                day.filledHeroSegments,
                day.color,
                animationsAllowed,
                fromSelectionChange ? 40L : 180L);
        holder.card.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        holder.card.setContentDescription(day.eyebrow + ", " + day.statusTitle + ", " + day.summaryCopy);
        host.makeChildrenUnimportant(holder.card);
    }

    private PollenDayPillHolder buildPollenDayPill(PollenDayData day, boolean selected) {
        LinearLayout pill = new LinearLayout(host);
        pill.setOrientation(LinearLayout.VERTICAL);
        pill.setGravity(Gravity.CENTER_HORIZONTAL);
        pill.setPadding(dp(8), dp(9), dp(8), dp(9));
        pill.setClickable(true);
        pill.setFocusable(true);

        TextView weekday = text(day.shortWeekday, 10, true, WeatherActivityFoundation.SOFT_WHITE);
        weekday.setMaxLines(1);
        weekday.setEllipsize(TextUtils.TruncateAt.END);
        pill.addView(weekday);

        if (!day.dayNumber.isEmpty()) {
            TextView dateNum = text(day.dayNumber, 15, true, WeatherActivityFoundation.WHITE);
            dateNum.setPadding(0, dp(2), 0, 0);
            pill.addView(dateNum);
        }

        LinearLayout peakLine = new LinearLayout(host);
        peakLine.setGravity(Gravity.CENTER_VERTICAL);
        View dot = new View(host);
        dot.setBackground(host.roundedBg(day.color, dp(4)));
        peakLine.addView(dot, new LinearLayout.LayoutParams(dp(6), dp(6)));
        TextView peakText = text(day.chipPeakText, 10, true, WeatherActivityFoundation.WHITE);
        peakText.setMaxLines(1);
        LinearLayout.LayoutParams pkLp = new LinearLayout.LayoutParams(-2, -2);
        pkLp.leftMargin = dp(4);
        peakLine.addView(peakText, pkLp);
        LinearLayout.LayoutParams lineLp = new LinearLayout.LayoutParams(-2, -2);
        lineLp.topMargin = dp(4);
        pill.addView(peakLine, lineLp);

        pill.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        pill.setContentDescription(day.eyebrow + ", " + day.chipPeakText + ", " + day.statusTitle);
        host.makeChildrenUnimportant(pill);

        PollenDayPillHolder holder = new PollenDayPillHolder(pill, weekday, peakText);
        stylePollenDayPill(holder, day, selected);
        return holder;
    }

    private void stylePollenDayPill(PollenDayPillHolder holder, PollenDayData day, boolean selected) {
        GradientDrawable bg = host.roundedBg(
                selected ? EnvironmentVisualViews.withAlpha(day.color, 64)
                        : Color.argb(30, 255, 255, 255),
                dp(16));
        bg.setStroke(dp(selected ? 1.5f : 1f),
                selected ? EnvironmentVisualViews.withAlpha(day.color, 210)
                        : Color.argb(46, 255, 255, 255));
        holder.root.setBackground(bg);
        holder.weekday.setTextColor(selected ? WeatherActivityFoundation.WHITE
                : WeatherActivityFoundation.SOFT_WHITE);
        holder.peakText.setTextColor(selected ? WeatherActivityFoundation.WHITE
                : WeatherActivityFoundation.SOFT_WHITE);
    }

    private void swapPollenBreakdown(
            FrameLayout breakdownHost, PollenDayData day, boolean animationsAllowed) {
        if (breakdownHost == null) return;
        Object rawGen = breakdownHost.getTag();
        int generation = (rawGen instanceof Integer ? (Integer) rawGen : 0) + 1;
        breakdownHost.setTag(generation);
        for (int i = 0; i < breakdownHost.getChildCount(); i++) {
            ViewMotion.of(breakdownHost.getChildAt(i)).cancel();
        }
        if (!animationsAllowed || breakdownHost.getChildCount() == 0) {
            View next = buildPollenDayBreakdown(day, animationsAllowed);
            host.removePageGlassDrawables(breakdownHost);
            breakdownHost.removeAllViews();
            breakdownHost.addView(next, new FrameLayout.LayoutParams(-1, -2));
            return;
        }
        View current = breakdownHost.getChildAt(0);
        ViewMotion.of(current).cancel();
        ViewMotion.of(current)
                .alpha(0f)
                .setDuration(110L)
                .withEndAction(() -> {
                    if (!Integer.valueOf(generation).equals(breakdownHost.getTag())
                            || !breakdownHost.isAttachedToWindow()) {
                        return;
                    }
                    host.removePageGlassDrawables(breakdownHost);
                    breakdownHost.removeAllViews();
                    View next = buildPollenDayBreakdown(day, animationsAllowed);
                    next.setAlpha(0f);
                    breakdownHost.addView(next, new FrameLayout.LayoutParams(-1, -2));
                    ViewMotion.of(next).alpha(1f).setDuration(170L).setInterpolator(EASE_OUT).start();
                })
                .start();
    }

    private View buildPollenDayBreakdown(PollenDayData day, boolean animationsAllowed) {
        LinearLayout container = new LinearLayout(host);
        container.setOrientation(LinearLayout.VERTICAL);

        // Pollen Types card
        container.addView(sectionHeading("POLLEN TYPES", null));
        LinearLayout typesCard = new LinearLayout(host);
        typesCard.setOrientation(LinearLayout.VERTICAL);
        typesCard.setPadding(dp(13), dp(6), dp(13), dp(8));
        typesCard.setBackground(host.newEnvironmentalGlassDrawable(dp(18), false));

        if (day.species.isEmpty()) {
            TextView empty = text(day.summaryCopy, 12, false, WeatherActivityFoundation.SOFT_WHITE);
            empty.setPadding(0, dp(8), 0, dp(8));
            typesCard.addView(empty);
        } else {
            for (int i = 0; i < day.species.size(); i++) {
                if (i > 0) typesCard.addView(environmentDivider());
                typesCard.addView(pollenSpeciesRow(
                        day.species.get(i), animationsAllowed, 120L + i * 50L));
            }
        }
        container.addView(typesCard);

        // Open-Meteo per-day hourly curve (when available and > 0)
        if (day.chartValues != null && day.chartValues.length >= 2) {
            LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(-1, -2);
            hLp.topMargin = dp(4);
            container.addView(sectionHeading(day.chartTitle, null), hLp);

            LinearLayout chartCard = new LinearLayout(host);
            chartCard.setOrientation(LinearLayout.VERTICAL);
            chartCard.setPadding(dp(10), dp(10), dp(10), dp(8));
            chartCard.setBackground(host.newEnvironmentalGlassDrawable(dp(18), false));
            EnvironmentVisualViews.TrendChartView chart =
                    new EnvironmentVisualViews.TrendChartView(host);
            chart.setData(day.chartValues, day.chartTimes, day.chartCats, day.chartColors,
                    true, UiTranslations.text(host, "grains/m³"), day.color,
                    day.heroValueText + " " + UiTranslations.text(host, "grains/m³"),
                    animationsAllowed);
            chartCard.addView(chart, new LinearLayout.LayoutParams(-1, dp(134)));
            container.addView(chartCard);
        }

        // Google Active Plants card
        if (!day.plants.isEmpty()) {
            LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(-1, -2);
            hLp.topMargin = dp(4);
            container.addView(sectionHeading("ACTIVE PLANTS", null), hLp);

            LinearLayout plantsCard = new LinearLayout(host);
            plantsCard.setOrientation(LinearLayout.VERTICAL);
            plantsCard.setPadding(dp(13), dp(5), dp(13), dp(5));
            plantsCard.setBackground(host.newEnvironmentalGlassDrawable(dp(18), false));
            for (int i = 0; i < day.plants.size(); i++) {
                if (i > 0) plantsCard.addView(environmentDivider());
                PollenPlant p = day.plants.get(i);
                plantsCard.addView(pollenPlantRow(p.name, p.value, p.category, p.inSeason));
            }
            container.addView(plantsCard);
        }

        // Google Health Guidance inset card
        if (!day.guidanceBody.isEmpty()) {
            LinearLayout guidanceCard = new LinearLayout(host);
            guidanceCard.setOrientation(LinearLayout.VERTICAL);
            guidanceCard.setPadding(dp(13), dp(4), dp(13), dp(11));
            guidanceCard.setBackground(host.newEnvironmentalGlassDrawable(dp(18), false));
            guidanceCard.addView(environmentInset(day.guidanceTitle, day.guidanceBody));
            LinearLayout.LayoutParams gLp = new LinearLayout.LayoutParams(-1, -2);
            gLp.topMargin = dp(10);
            container.addView(guidanceCard, gLp);
        }

        return container;
    }

    private View pollenSpeciesRow(
            PollenSpecies species, boolean animationsAllowed, long delayMs) {
        LinearLayout block = new LinearLayout(host);
        block.setOrientation(LinearLayout.VERTICAL);
        block.setPadding(0, dp(9), 0, dp(9));

        LinearLayout top = new LinearLayout(host);
        top.setGravity(Gravity.CENTER_VERTICAL);

        FrameLayout iconBadge = new FrameLayout(host);
        GradientDrawable iconBg = host.roundedBg(
                EnvironmentVisualViews.withAlpha(species.color, 36), dp(9));
        iconBadge.setBackground(iconBg);
        iconBadge.addView(new EnvironmentVisualViews.CategoryIconView(
                host, species.iconKind, species.color),
                new FrameLayout.LayoutParams(dp(17), dp(17), Gravity.CENTER));
        top.addView(iconBadge, new LinearLayout.LayoutParams(dp(30), dp(30)));

        LinearLayout labels = new LinearLayout(host);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.addView(text(species.name, 13, true, WeatherActivityFoundation.WHITE));
        if (species.category != null && !species.category.isEmpty()) {
            TextView cat = text(species.category, 10, false, WeatherActivityFoundation.SOFT_WHITE);
            cat.setPadding(0, dp(1), dp(6), 0);
            labels.addView(cat);
        }
        LinearLayout.LayoutParams labelsLp = new LinearLayout.LayoutParams(0, -2, 1f);
        labelsLp.leftMargin = dp(10);
        top.addView(labels, labelsLp);

        top.addView(environmentBadge(species.badgeText, species.color));
        block.addView(top);

        EnvironmentVisualViews.SegmentedTrackView track =
                new EnvironmentVisualViews.SegmentedTrackView(host, species.discreteSegments);
        track.setFill(species.fraction, species.filledSegments, species.color, animationsAllowed, delayMs);
        LinearLayout.LayoutParams trackLp = new LinearLayout.LayoutParams(-1, dp(5));
        trackLp.topMargin = dp(8);
        block.addView(track, trackLp);

        block.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        block.setContentDescription(UiTranslations.text(host, species.name) + ", " + species.badgeText
                + (species.category == null || species.category.isEmpty()
                        ? "" : ", " + species.category));
        host.makeChildrenUnimportant(block);
        return block;
    }

    // -------------------------------------------------------------------------
    // Shared Cards, Rows, Bars, Colors, Formatters
    // -------------------------------------------------------------------------

    private void addEnvironmentResponsiveCards(
            LinearLayout panel, ArrayList<View> cards, ArrayList<View> staggerTargets) {
        if (panel == null || cards == null || cards.isEmpty()) return;
        Configuration configuration = host.getResources().getConfiguration();
        boolean twoColumns = configuration.screenWidthDp >= 360
                && configuration.fontScale <= 1.2f;
        if (!twoColumns) {
            for (int i = 0; i < cards.size(); i++) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                if (i > 0) lp.topMargin = dp(6);
                panel.addView(cards.get(i), lp);
                staggerTargets.add(cards.get(i));
            }
            return;
        }

        for (int i = 0; i < cards.size();) {
            int remaining = cards.size() - i;
            if (remaining == 1) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                if (i > 0) lp.topMargin = dp(6);
                panel.addView(cards.get(i), lp);
                staggerTargets.add(cards.get(i));
                i++;
                continue;
            }
            LinearLayout row = new LinearLayout(host);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setBaselineAligned(false);
            LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(0, -2, 1f);
            leftLp.rightMargin = dp(3);
            LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(0, -2, 1f);
            rightLp.leftMargin = dp(3);
            row.addView(cards.get(i), leftLp);
            row.addView(cards.get(i + 1), rightLp);
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, -2);
            if (i > 0) rowLp.topMargin = dp(6);
            panel.addView(row, rowLp);
            staggerTargets.add(row);
            i += 2;
        }
    }

    private View airQualityForecastCell(String time, JSONObject index, int accent) {
        LinearLayout cell = new LinearLayout(host);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        cell.setPadding(dp(7), dp(8), dp(7), dp(7));
        cell.setBackground(host.newEnvironmentalGlassDrawable(dp(15), true));

        View accentDot = new View(host);
        accentDot.setBackground(host.roundedBg(accent, dp(3)));
        cell.addView(accentDot, new LinearLayout.LayoutParams(dp(18), dp(3)));

        String safeTime = time == null ? "" : time.trim();
        int split = safeTime.lastIndexOf(' ');
        String dayLabel = split > 0 ? safeTime.substring(0, split) : "";
        String clockLabel = split > 0 ? safeTime.substring(split + 1) : safeTime;
        if (!dayLabel.isEmpty()) {
            TextView day = text(dayLabel, 9, false, WeatherActivityFoundation.FAINT_WHITE);
            day.setGravity(Gravity.CENTER);
            day.setPadding(0, dp(4), 0, 0);
            cell.addView(day);
        }
        TextView timeView = text(clockLabel.isEmpty() ? "—" : clockLabel, 11, true,
                WeatherActivityFoundation.SOFT_WHITE);
        timeView.setGravity(Gravity.CENTER);
        if (dayLabel.isEmpty()) timeView.setPadding(0, dp(5), 0, 0);
        cell.addView(timeView);

        String aqiValue = aqiDisplayValue(index);
        TextView value = text(aqiValue.isEmpty() ? "—" : aqiValue,
                20, true, WeatherActivityFoundation.WHITE);
        value.setGravity(Gravity.CENTER);
        value.setPadding(0, dp(2), 0, 0);
        cell.addView(value);

        String category = index == null ? "Unavailable"
                : WeatherActivityFoundation.stringValue(index, "category");
        TextView categoryView = text(category, 9, false, WeatherActivityFoundation.SOFT_WHITE);
        categoryView.setGravity(Gravity.CENTER);
        categoryView.setMaxLines(2);
        categoryView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams categoryLp = new LinearLayout.LayoutParams(-1, dp(26));
        categoryLp.topMargin = dp(2);
        cell.addView(categoryView, categoryLp);

        LinearLayout.LayoutParams cellLp = new LinearLayout.LayoutParams(dp(84), dp(106));
        cellLp.rightMargin = dp(6);
        cell.setLayoutParams(cellLp);
        cell.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        cell.setContentDescription((safeTime.isEmpty()
                ? UiTranslations.text(host, "Forecast hour") : safeTime)
                + ", " + UiTranslations.text(host, "air quality index") + " "
                + (aqiValue.isEmpty()
                        ? UiTranslations.text(host, "unavailable") : aqiValue)
                + (category.isEmpty() ? "" : ", " + UiTranslations.text(host, category)));
        host.makeChildrenUnimportant(cell);
        return cell;
    }

    private View environmentMetricRow(
            String label,
            String formattedValue,
            String unit,
            float normalizedLevel,
            String sources,
            String effects,
            boolean animationsAllowed,
            long delayMs) {
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(12), dp(10), dp(12), dp(10));
        row.setBackground(host.newEnvironmentalGlassDrawable(dp(16), true));

        int tier = EnvironmentMetrics.pollutantSeverityTier(normalizedLevel);
        int barColor = tier < 0 ? environmentAccentColor() : pollutantTierColor(tier);

        LinearLayout topRow = new LinearLayout(host);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView metricLabel = text(label, 10.5f, true, WeatherActivityFoundation.SOFT_WHITE);
        metricLabel.setMaxLines(1);
        metricLabel.setEllipsize(TextUtils.TruncateAt.END);
        topRow.addView(metricLabel, new LinearLayout.LayoutParams(0, -2, 1f));

        View dot = new View(host);
        dot.setBackground(host.roundedBg(barColor, dp(4)));
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(6), dp(6));
        dotLp.leftMargin = dp(6);
        topRow.addView(dot, dotLp);
        row.addView(topRow);

        TextView amount = new TextView(host);
        SpannableStringBuilder ssb = new SpannableStringBuilder(formattedValue);
        if (unit != null && !unit.isEmpty()) {
            int start = ssb.length();
            ssb.append(" ").append(unit);
            ssb.setSpan(new RelativeSizeSpan(0.72f), start, ssb.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            ssb.setSpan(new ForegroundColorSpan(WeatherActivityFoundation.FAINT_WHITE),
                    start, ssb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        amount.setText(ssb);
        amount.setTextSize(16f);
        amount.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        amount.setTextColor(WeatherActivityFoundation.WHITE);
        amount.setPadding(0, dp(3), 0, 0);
        amount.setMaxLines(1);
        amount.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(amount);

        EnvironmentVisualViews.SegmentedTrackView bar =
                new EnvironmentVisualViews.SegmentedTrackView(host, 0);
        float fillFrac = normalizedLevel >= 0f ? Math.max(0.08f, normalizedLevel) : 0.25f;
        bar.setFill(fillFrac, 0, barColor, animationsAllowed, delayMs);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(-1, dp(4));
        barLp.topMargin = dp(7);
        row.addView(bar, barLp);

        String extra = buildPollutantExtraNote(sources, effects);
        if (!extra.isEmpty()) {
            TextView detail = text(extra, 9.5f, false, WeatherActivityFoundation.FAINT_WHITE);
            detail.setLineSpacing(0f, 1.08f);
            detail.setPadding(0, dp(7), 0, 0);
            detail.setVisibility(View.GONE);
            row.addView(detail);
            row.setClickable(true);
            row.setFocusable(true);
            row.setOnClickListener(v -> detail.setVisibility(
                    detail.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
        }

        row.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        host.makeChildrenUnimportant(row);
        return row;
    }

    private String buildPollutantExtraNote(String sources, String effects) {
        String s = sources == null ? "" : sources.trim();
        String e = effects == null ? "" : effects.trim();
        if (s.isEmpty() && e.isEmpty()) return "";
        if (!s.isEmpty() && !e.isEmpty()) return s + "\n" + e;
        return s.isEmpty() ? e : s;
    }

    private String formatDominantPollutant(String raw) {
        if (raw == null || raw.trim().isEmpty()) return "";
        String key = raw.trim().toLowerCase(Locale.ROOT);
        if ("pm25".equals(key) || "pm2_5".equals(key)) return "PM2.5";
        if ("pm10".equals(key)) return "PM10";
        if ("o3".equals(key)) return "Ozone";
        if ("no2".equals(key)) return "NO2";
        if ("so2".equals(key)) return "SO2";
        if ("co".equals(key)) return "CO";
        return WeatherActivityFoundation.prettyEnum(raw);
    }

    private View pollenPlantRow(String name, int value, String category, boolean inSeason) {
        LinearLayout row = new LinearLayout(host);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(8), 0, dp(8));
        LinearLayout copy = new LinearLayout(host);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.addView(text(name, 11.5f, true, WeatherActivityFoundation.WHITE));
        if (inSeason) {
            TextView season = text("In season", 9.5f, false, WeatherActivityFoundation.FAINT_WHITE);
            season.setPadding(0, dp(1), 0, 0);
            copy.addView(season);
        }
        row.addView(copy, new LinearLayout.LayoutParams(0, -2, 1f));

        String level = value < 0 ? UiTranslations.text(host, "Index unavailable") : "UPI " + value;
        if (category != null && !category.isEmpty()) level += " · " + category;
        LinearLayout levelLine = new LinearLayout(host);
        levelLine.setGravity(Gravity.CENTER_VERTICAL);
        View dot = new View(host);
        dot.setBackground(host.roundedBg(pollenColor(value), dp(4)));
        levelLine.addView(dot, new LinearLayout.LayoutParams(dp(7), dp(7)));
        TextView levelView = text(level, 10, false, WeatherActivityFoundation.SOFT_WHITE);
        levelView.setGravity(Gravity.END);
        levelView.setMaxLines(2);
        LinearLayout.LayoutParams levelLp = new LinearLayout.LayoutParams(-2, -2);
        levelLp.leftMargin = dp(5);
        levelLine.addView(levelView, levelLp);
        row.addView(levelLine);
        row.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        row.setContentDescription(UiTranslations.text(host, name)
                + (inSeason ? ", " + UiTranslations.text(host, "in season") : "")
                + ", " + level);
        host.makeChildrenUnimportant(row);
        return row;
    }

    private View environmentInset(String titleValue, String bodyValue) {
        LinearLayout inset = new LinearLayout(host);
        inset.setOrientation(LinearLayout.HORIZONTAL);
        inset.setGravity(Gravity.TOP);
        inset.setPadding(0, dp(8), 0, 0);
        int accent = environmentAccentColor();
        View rail = new View(host);
        rail.setBackground(host.roundedBg(accent, dp(2)));
        inset.addView(rail, new LinearLayout.LayoutParams(dp(3), -1));

        LinearLayout copy = new LinearLayout(host);
        copy.setOrientation(LinearLayout.VERTICAL);
        LinearLayout header = new LinearLayout(host);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(new EnvironmentVisualViews.CategoryIconView(
                host, EnvironmentVisualViews.CategoryIconView.ICON_HEART_SHIELD, accent),
                new LinearLayout.LayoutParams(dp(13), dp(13)));
        TextView title = text(titleValue, 10.5f, true, accent);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(-2, -2);
        tLp.leftMargin = dp(5);
        header.addView(title, tLp);
        copy.addView(header);

        TextView body = text(bodyValue, 11.5f, false, WeatherActivityFoundation.SOFT_WHITE);
        body.setLineSpacing(0f, 1.08f);
        body.setPadding(0, dp(4), 0, 0);
        copy.addView(body);
        LinearLayout.LayoutParams copyLp = new LinearLayout.LayoutParams(0, -2, 1f);
        copyLp.leftMargin = dp(9);
        inset.addView(copy, copyLp);
        inset.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        inset.setContentDescription(titleValue + ". " + bodyValue);
        host.makeChildrenUnimportant(inset);
        return inset;
    }

    private TextView environmentBadge(String value, int color) {
        TextView badge = text(value, 10, true, WeatherActivityFoundation.WHITE);
        badge.setGravity(Gravity.CENTER);
        badge.setPadding(dp(9), dp(4), dp(9), dp(4));
        GradientDrawable background = host.roundedBg(
                EnvironmentVisualViews.withAlpha(color, 76), dp(13));
        background.setStroke(dp(1), EnvironmentVisualViews.withAlpha(color, 130));
        badge.setBackground(background);
        badge.setContentDescription(badge.getText());
        return badge;
    }

    private View sectionHeading(String value, String rightMeta) {
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(1), dp(14), dp(1), dp(7));

        TextView heading = text(value, 10, true, environmentAccentColor());
        heading.setLetterSpacing(0.08f);
        heading.setAccessibilityHeading(true);
        row.addView(heading, new LinearLayout.LayoutParams(0, -2, 1f));

        if (rightMeta != null && !rightMeta.isEmpty()) {
            TextView meta = text(rightMeta, 10, true, WeatherActivityFoundation.SOFT_WHITE);
            meta.setPadding(dp(8), dp(2), dp(8), dp(2));
            meta.setBackground(host.roundedBg(Color.argb(34, 255, 255, 255), dp(10)));
            row.addView(meta);
        }
        return row;
    }

    private View environmentStatusLine(String value, int color, int textSizeSp, boolean bold) {
        LinearLayout line = new LinearLayout(host);
        line.setGravity(Gravity.CENTER_VERTICAL);
        View dot = new View(host);
        dot.setBackground(host.roundedBg(color, dp(5)));
        line.addView(dot, new LinearLayout.LayoutParams(dp(8), dp(8)));
        TextView label = text(value, textSizeSp, bold, WeatherActivityFoundation.WHITE);
        label.setMaxLines(2);
        label.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(0, -2, 1f);
        labelLp.leftMargin = dp(6);
        line.addView(label, labelLp);
        return line;
    }

    private View environmentDivider() {
        View divider = new View(host);
        divider.setBackground(host.roundedBg(Color.argb(28, 255, 255, 255), dp(1)));
        divider.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        divider.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(1)));
        return divider;
    }

    private int environmentAccentColor() {
        String scene = host.displayedScene == null ? "" : host.displayedScene;
        if (scene.trim().isEmpty()) {
            scene = WeatherOverviewRenderingActivity.settingsSceneKey(
                    host.lastCurrentWeather, host.displayedDaytime);
        }
        return WeatherOverviewRenderingActivity.settingsAccent(scene);
    }

    private int airQualityColor(double value, EnvironmentMetrics.AqiScale scale) {
        if (!Double.isFinite(value) || value < 0d) return Color.rgb(157, 177, 196);
        float severity = EnvironmentMetrics.aqiSeverityPosition(value, scale);
        int[] colors = {Color.rgb(74, 222, 128), Color.rgb(163, 230, 53),
                Color.rgb(250, 204, 21), Color.rgb(251, 146, 60),
                Color.rgb(248, 113, 113), Color.rgb(192, 132, 252)};
        float scaled = Math.max(0f, Math.min(1f, severity)) * (colors.length - 1);
        int lower = Math.min(colors.length - 2, (int) scaled);
        float fraction = scaled - lower;
        return Color.rgb(
                Math.round(Color.red(colors[lower])
                        + (Color.red(colors[lower + 1]) - Color.red(colors[lower])) * fraction),
                Math.round(Color.green(colors[lower])
                        + (Color.green(colors[lower + 1]) - Color.green(colors[lower])) * fraction),
                Math.round(Color.blue(colors[lower])
                        + (Color.blue(colors[lower + 1]) - Color.blue(colors[lower])) * fraction));
    }

    private int pollutantTierColor(int tier) {
        switch (tier) {
            case 0: return Color.rgb(74, 222, 128);
            case 1: return Color.rgb(163, 230, 53);
            case 2: return Color.rgb(250, 204, 21);
            case 3: return Color.rgb(251, 146, 60);
            case 4: return Color.rgb(248, 113, 113);
            default: return environmentAccentColor();
        }
    }

    private String environmentConcentrationUnit(String raw) {
        String unit = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        if (unit.equals("MICROGRAMS_PER_CUBIC_METER")) return "µg/m³";
        if (unit.equals("PARTS_PER_BILLION")) return "ppb";
        if (unit.equals("PARTS_PER_MILLION")) return "ppm";
        if (unit.equals("MILLIGRAMS_PER_CUBIC_METER")) return "mg/m³";
        return unit.isEmpty() ? "" : unit.replace('_', ' ').toLowerCase(AppLocaleManager.activeLocale(host));
    }

    private int pollenColor(int value) {
        if (value < 0) return Color.rgb(148, 163, 184);
        if (value <= 1) return Color.rgb(74, 222, 128);
        if (value == 2) return Color.rgb(163, 230, 53);
        if (value == 3) return Color.rgb(250, 204, 21);
        if (value == 4) return Color.rgb(251, 146, 60);
        return Color.rgb(248, 113, 113);
    }

    private int openMeteoPollenColor(double grains) {
        switch (EnvironmentMetrics.openMeteoPollenTier(grains)) {
            case 0:
            case 1: return Color.rgb(74, 222, 128);
            case 2: return Color.rgb(250, 204, 21);
            case 3: return Color.rgb(251, 146, 60);
            case 4: return Color.rgb(248, 113, 113);
            default: return Color.rgb(148, 163, 184);
        }
    }

    private int googlePollenIconKind(String code, String displayName) {
        String key = ((code == null ? "" : code) + " " + (displayName == null ? "" : displayName))
                .toLowerCase(Locale.ROOT);
        if (key.contains("grass")) return EnvironmentVisualViews.CategoryIconView.ICON_GRASS;
        if (key.contains("weed")) return EnvironmentVisualViews.CategoryIconView.ICON_WEED;
        return EnvironmentVisualViews.CategoryIconView.ICON_TREE;
    }

    private int openMeteoIconKind(String key) {
        if (key != null && key.contains("grass")) {
            return EnvironmentVisualViews.CategoryIconView.ICON_GRASS;
        }
        if (key != null && (key.contains("mugwort") || key.contains("ragweed"))) {
            return EnvironmentVisualViews.CategoryIconView.ICON_WEED;
        }
        return EnvironmentVisualViews.CategoryIconView.ICON_TREE;
    }

    private View environmentDetailBlock(String titleValue, String bodyValue) {
        LinearLayout block = new LinearLayout(host);
        block.setOrientation(LinearLayout.VERTICAL);
        block.setPadding(dp(12), dp(10), dp(12), dp(10));
        block.setBackground(host.newEnvironmentalGlassDrawable(dp(16), true));
        block.addView(text(titleValue, 12, true, WeatherActivityFoundation.WHITE));
        TextView body = text(bodyValue, 11, false, WeatherActivityFoundation.SOFT_WHITE);
        body.setLineSpacing(0f, 1.08f);
        body.setPadding(0, dp(3), 0, 0);
        block.addView(body);
        block.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        block.setContentDescription(titleValue + ". " + bodyValue);
        host.makeChildrenUnimportant(block);
        return block;
    }

    private String formatEnvironmentalHour(String value, ZoneId zone) {
        Instant instant = WeatherActivityFoundation.parseInstant(value);
        if (instant == null) return "";
        try {
            Locale locale = AppLocaleManager.activeLocale(host);
            return AppLocaleManager.capitalize(WeatherTimeFormat.dated(host, instant, zone, "EEE"), locale);
        } catch (Exception ignored) {
            return "";
        }
    }

    private String pollenDateLabel(JSONObject date, int index) {
        if (date != null) {
            try {
                LocalDate local = LocalDate.of(
                        date.optInt("year"), date.optInt("month"), date.optInt("day"));
                Locale locale = AppLocaleManager.activeLocale(host);
                return AppLocaleManager.capitalize(
                        DateTimeFormatter.ofPattern("EEEE d MMM", locale).format(local), locale);
            } catch (Exception ignored) { }
        }
        return index == 0 ? UiTranslations.text(host, "Today")
                : UiTranslations.text(host, "Day") + " " + (index + 1);
    }

    private String pollenShortWeekday(JSONObject date, int index) {
        if (index == 0) return UiTranslations.text(host, "Today");
        if (date != null) {
            try {
                LocalDate local = LocalDate.of(
                        date.optInt("year"), date.optInt("month"), date.optInt("day"));
                Locale locale = AppLocaleManager.activeLocale(host);
                return AppLocaleManager.capitalize(
                        DateTimeFormatter.ofPattern("EEE", locale).format(local), locale);
            } catch (Exception ignored) { }
        }
        return UiTranslations.text(host, "Day") + " " + (index + 1);
    }

    private String pollenDayNumber(JSONObject date, int index) {
        if (date != null) {
            int day = date.optInt("day", -1);
            if (day > 0) return Integer.toString(day);
        }
        return index == 0 ? "" : Integer.toString(index + 1);
    }

    private void applyTopRoundedClip(View view, int radiusPx) {
        view.setClipToOutline(true);
        view.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline outline) {
                outline.setRoundRect(0, 0, v.getWidth(), v.getHeight() + radiusPx, radiusPx);
            }
        });
    }

    private void applyRoundedOutlineClip(View view, int radiusPx) {
        view.setClipToOutline(true);
        view.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline outline) {
                outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radiusPx);
            }
        });
    }

    private int dp(int value) {
        return host.dp(value);
    }

    private int dp(float value) {
        return host.dp(value);
    }

    private TextView text(String value, int sp, boolean bold, int color) {
        return host.text(value, sp, bold, color);
    }

    private TextView text(String value, float sp, boolean bold, int color) {
        TextView view = host.text(value, Math.round(sp), bold, color);
        view.setTextSize(sp);
        return view;
    }

    // -------------------------------------------------------------------------
    // Internal View Models & Containers
    // -------------------------------------------------------------------------

    private static final class MaxHeightLinearLayout extends LinearLayout {
        private int maxHeightPx = Integer.MAX_VALUE;

        MaxHeightLinearLayout(Context context) {
            super(context);
        }

        void setMaxHeightPx(int maxHeightPx) {
            if (this.maxHeightPx != maxHeightPx) {
                this.maxHeightPx = maxHeightPx;
                requestLayout();
            }
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int boundedSpec = heightMeasureSpec;
            int mode = MeasureSpec.getMode(heightMeasureSpec);
            int size = MeasureSpec.getSize(heightMeasureSpec);
            if (mode == MeasureSpec.UNSPECIFIED || size > maxHeightPx) {
                boundedSpec = MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST);
            }
            super.onMeasure(widthMeasureSpec, boundedSpec);
        }
    }

    private static final class HourlyAqiPoint {
        final String time;
        final float value;
        final String category;
        final int color;
        final JSONObject index;

        HourlyAqiPoint(String time, float value, String category, int color, JSONObject index) {
            this.time = time;
            this.value = value;
            this.category = category;
            this.color = color;
            this.index = index;
        }
    }

    private static final class PollenSpecies {
        String name = "";
        String category = "";
        String badgeText = "";
        float fraction;
        int discreteSegments;
        int filledSegments;
        int color;
        int iconKind;
    }

    private static final class PollenPlant {
        final String name;
        final int value;
        final String category;
        final boolean inSeason;

        PollenPlant(String name, int value, String category, boolean inSeason) {
            this.name = name;
            this.value = value;
            this.category = category;
            this.inSeason = inSeason;
        }
    }

    private static final class PollenDayData {
        String eyebrow = "";
        String shortWeekday = "";
        String dayNumber = "";
        String chipPeakText = "—";
        String heroValueText = "—";
        double heroNumeric = Double.NaN;
        boolean heroDecimal;
        String heroScale = "";
        float heroFraction;
        int color;
        String statusTitle = "";
        String summaryCopy = "";
        boolean outOfSeason;
        int discreteHeroSegments;
        int filledHeroSegments;
        final ArrayList<PollenSpecies> species = new ArrayList<>();
        final ArrayList<PollenPlant> plants = new ArrayList<>();
        String guidanceTitle = "";
        String guidanceBody = "";
        String chartTitle = "";
        float[] chartValues;
        String[] chartTimes;
        String[] chartCats;
        int[] chartColors;
    }

    private static final class PollenHeroHolder {
        final ViewGroup card;
        final EnvironmentVisualViews.AmbientHeroBackdropView backdrop;
        final EnvironmentVisualViews.GaugeView gauge;
        final TextView eyebrow;
        final View dot;
        final TextView statusTitle;
        final TextView summary;
        final EnvironmentVisualViews.SegmentedTrackView track;

        PollenHeroHolder(
                ViewGroup card,
                EnvironmentVisualViews.AmbientHeroBackdropView backdrop,
                EnvironmentVisualViews.GaugeView gauge,
                TextView eyebrow,
                View dot,
                TextView statusTitle,
                TextView summary,
                EnvironmentVisualViews.SegmentedTrackView track) {
            this.card = card;
            this.backdrop = backdrop;
            this.gauge = gauge;
            this.eyebrow = eyebrow;
            this.dot = dot;
            this.statusTitle = statusTitle;
            this.summary = summary;
            this.track = track;
        }
    }

    private static final class PollenDayPillHolder {
        final View root;
        final TextView weekday;
        final TextView peakText;

        PollenDayPillHolder(View root, TextView weekday, TextView peakText) {
            this.root = root;
            this.weekday = weekday;
            this.peakText = peakText;
        }
    }
}
