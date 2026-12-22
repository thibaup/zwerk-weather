package com.zwerk.weather;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;

import androidx.annotation.RequiresApi;

import java.util.ArrayList;
import java.util.WeakHashMap;

/** Shared edge-to-edge window chrome, dialog tracking, and API 33+ back-navigation helpers. */
final class ActivityChrome {
    private static final WeakHashMap<Activity, ArrayList<Dialog>> TRACKED_DIALOGS = new WeakHashMap<>();

    private ActivityChrome() { }

    static void configureEdgeToEdge(Window window, int navigationBarColor, boolean navContrastEnforced) {
        if (window == null) return;
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(navigationBarColor);
        window.setNavigationBarDividerColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) {
            window.setStatusBarContrastEnforced(false);
            window.setNavigationBarContrastEnforced(navContrastEnforced);
        }
        View decor = window.getDecorView();
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
        } else {
            decor.setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
        WeatherSystemBars.applyAppearance(window);
    }

    static void configureFullscreenModalWindow(Dialog dialog) {
        if (dialog == null) return;
        Window window = dialog.getWindow();
        if (window == null) return;
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setWindowAnimations(0);
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        View decor = window.getDecorView();
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
        } else {
            decor.setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
        WeatherSystemBars.applyAppearance(window);
        decor.setPadding(0, 0, 0, 0);
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    static int usableWindowWidthPx(Activity activity) {
        if (activity == null) return 1;
        if (Build.VERSION.SDK_INT >= 30) {
            return Api30WindowMetrics.usableWidthPx(activity);
        }
        return Math.max(1, activity.getResources().getDisplayMetrics().widthPixels);
    }

    static void registerDialogBackCallback(Dialog dialog, Runnable onBack) {
        if (dialog == null || onBack == null) return;
        if (Build.VERSION.SDK_INT >= 33) {
            Api33DialogBack.register(dialog, onBack);
        }
    }

    /** Follows the predictive back gesture before the user commits to it (Android 14+). */
    interface BackPreview {
        void onProgress(float progress);
        void onCancelled();
    }

    static void registerDialogBackCallback(Dialog dialog, Runnable onBack, BackPreview preview) {
        if (dialog != null && onBack != null && preview != null && Build.VERSION.SDK_INT >= 34) {
            Api34DialogBack.register(dialog, onBack, preview);
        } else {
            registerDialogBackCallback(dialog, onBack);
        }
    }

    static Dialog trackDialog(Activity activity, Dialog dialog) {
        if (activity == null || dialog == null) return dialog;
        Window window = dialog.getWindow();
        if (window != null) window.setWindowAnimations(R.style.GlassDialogAnimation);
        synchronized (TRACKED_DIALOGS) {
            ArrayList<Dialog> list = TRACKED_DIALOGS.get(activity);
            if (list == null) {
                list = new ArrayList<>();
                TRACKED_DIALOGS.put(activity, list);
            } else {
                list.removeIf(d -> d == null || !d.isShowing());
            }
            if (!list.contains(dialog)) list.add(dialog);
        }
        return dialog;
    }

    static void dismissTrackedDialogs(Activity activity) {
        if (activity == null) return;
        ArrayList<Dialog> snapshot;
        synchronized (TRACKED_DIALOGS) {
            ArrayList<Dialog> list = TRACKED_DIALOGS.remove(activity);
            snapshot = list == null ? null : new ArrayList<>(list);
        }
        if (snapshot == null) return;
        for (Dialog dialog : snapshot) {
            if (dialog != null && dialog.isShowing()) {
                try {
                    dialog.dismiss();
                } catch (Exception ignored) { }
            }
        }
    }

    @RequiresApi(30)
    private static final class Api30WindowMetrics {
        static int usableWidthPx(Activity activity) {
            WindowManager wm = activity.getWindowManager();
            if (wm == null) return Math.max(1, activity.getResources().getDisplayMetrics().widthPixels);
            android.view.WindowMetrics metrics = wm.getCurrentWindowMetrics();
            Rect bounds = metrics.getBounds();
            android.graphics.Insets insets = metrics.getWindowInsets().getInsetsIgnoringVisibility(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            return Math.max(1, bounds.width() - insets.left - insets.right);
        }
    }

    @RequiresApi(33)
    private static final class Api33DialogBack {
        static void register(Dialog dialog, Runnable onBack) {
            dialog.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                    onBack::run);
        }
    }

    @RequiresApi(34)
    private static final class Api34DialogBack {
        static void register(Dialog dialog, Runnable onBack, BackPreview preview) {
            dialog.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                    new android.window.OnBackAnimationCallback() {
                        @Override public void onBackProgressed(android.window.BackEvent event) {
                            preview.onProgress(event.getProgress());
                        }
                        @Override public void onBackCancelled() { preview.onCancelled(); }
                        @Override public void onBackInvoked() { onBack.run(); }
                    });
        }
    }
}
