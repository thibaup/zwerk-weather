package com.zwerk.weather;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;

import androidx.annotation.RequiresApi;

/** Central frame-pacing, clock-quantization, and platform frame-rate hint helper. */
final class AnimationPace {
    private AnimationPace() { }

    static long frameIntervalMs(Context context) {
        if (context == null) return 0L;
        return new WeatherPreferences(context).animationFrameIntervalMs();
    }

    static float targetFps(long intervalMs) {
        if (intervalMs <= 0L) return 0f;
        return intervalMs >= 50L ? 20f : 30f;
    }

    static long quantizedUptimeMs(long rawUptimeMs, long intervalMs) {
        if (intervalMs <= 0L) return rawUptimeMs;
        return (rawUptimeMs / intervalMs) * intervalMs;
    }

    /**
     * True while both times fall in the same paced frame. Comparing the elapsed time instead would
     * drop frames, because a display refresh never lands exactly on the interval.
     */
    static boolean samePacedFrame(long firstMs, long secondMs, long intervalMs) {
        return intervalMs > 0L && firstMs / intervalMs == secondMs / intervalMs;
    }

    static long nextAlignedDelayMs(long rawUptimeMs, long intervalMs) {
        if (intervalMs <= 0L) return 0L;
        long remainder = rawUptimeMs % intervalMs;
        return Math.max(1L, remainder == 0L ? intervalMs : (intervalMs - remainder));
    }

    /**
     * When the next paced frame is due. It follows the previous due time rather than the moment
     * drawing ended, so a slow frame neither drops the next one nor makes it run twice.
     */
    static long nextDueMs(long nowMs, long lastDueMs, long intervalMs) {
        boolean recent = lastDueMs > 0L && lastDueMs <= nowMs && nowMs - lastDueMs < intervalMs * 2L;
        return ((recent ? lastDueMs : nowMs) / intervalMs + 1L) * intervalMs;
    }

    static float desiredRequestedRate(boolean animating, long intervalMs) {
        if (!animating) return Float.NaN;
        return intervalMs > 0L ? targetFps(intervalMs) : -1f;
    }

    static void applyRequestedFrameRate(View view, boolean animating, long intervalMs) {
        if (view == null || Build.VERSION.SDK_INT < 35) return;
        float rate;
        if (!animating) {
            rate = View.REQUESTED_FRAME_RATE_CATEGORY_NO_PREFERENCE;
        } else if (intervalMs > 0L) {
            rate = targetFps(intervalMs);
        } else {
            rate = View.REQUESTED_FRAME_RATE_CATEGORY_HIGH;
        }
        Api35FrameRate.set(view, rate);
    }

    /** Runs an animator at the frame rate of the Animation performance setting. */
    static void paceAnimator(
            Context context,
            ValueAnimator animator,
            View targetView,
            ValueAnimator.AnimatorUpdateListener listener) {
        if (animator == null || listener == null) return;
        long intervalMs = frameIntervalMs(context);
        if (intervalMs <= 0L) {
            animator.addUpdateListener(listener);
            return;
        }
        if (targetView != null && Build.VERSION.SDK_INT >= 35) {
            animator.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationStart(Animator animation) {
                    applyRequestedFrameRate(targetView, true, intervalMs);
                }

                @Override
                public void onAnimationEnd(Animator animation) {
                    applyRequestedFrameRate(targetView, false, 0L);
                }

                @Override
                public void onAnimationCancel(Animator animation) {
                    applyRequestedFrameRate(targetView, false, 0L);
                }
            });
        }
        animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            private long lastDispatchMs = -1L;

            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                float fraction = animation.getAnimatedFraction();
                long now = SystemClock.uptimeMillis();
                if (fraction <= 0f
                        || fraction >= 1f
                        || lastDispatchMs < 0L
                        || !samePacedFrame(now, lastDispatchMs, intervalMs)) {
                    lastDispatchMs = now;
                    listener.onAnimationUpdate(animation);
                }
            }
        });
    }

    static final class FrameScheduler {
        private final View view;
        private boolean scheduled;
        private long dueMs;
        private float lastAppliedRate = Float.NaN;
        private final Runnable task = new Runnable() {
            @Override
            public void run() {
                scheduled = false;
                if (view.isAttachedToWindow()) {
                    view.invalidate();
                }
            }
        };

        FrameScheduler(View view) {
            this.view = view;
        }

        void schedule(long intervalMs) {
            updateRequestedRate(true, intervalMs);
            if (intervalMs <= 0L) {
                cancelPendingCallback();
                view.postInvalidateOnAnimation();
            } else if (!scheduled) {
                // Aligned to vsync, so every paced view shares the same wake-up and frame.
                long nowMs = SystemClock.uptimeMillis();
                dueMs = nextDueMs(nowMs, dueMs, intervalMs);
                scheduled = true;
                view.postOnAnimationDelayed(task, Math.max(0L, dueMs - nowMs));
            }
        }

        /** Lets another view join this view's next frame. */
        long nextFrameDelayMs(long intervalMs) {
            if (intervalMs <= 0L) return 0L;
            long nowMs = SystemClock.uptimeMillis();
            return Math.max(0L, (scheduled ? dueMs : nextDueMs(nowMs, dueMs, intervalMs)) - nowMs);
        }

        void resetPendingForIntervalChange() {
            cancelPendingCallback();
        }

        void cancel() {
            cancelPendingCallback();
            updateRequestedRate(false, 0L);
        }

        private void cancelPendingCallback() {
            if (scheduled) {
                scheduled = false;
                dueMs = 0L;
                view.removeCallbacks(task);
            }
        }

        private void updateRequestedRate(boolean animating, long intervalMs) {
            if (Build.VERSION.SDK_INT < 35) return;
            float target;
            if (!animating) {
                target = View.REQUESTED_FRAME_RATE_CATEGORY_NO_PREFERENCE;
            } else if (intervalMs > 0L) {
                target = targetFps(intervalMs);
            } else {
                target = View.REQUESTED_FRAME_RATE_CATEGORY_HIGH;
            }
            if (Float.compare(lastAppliedRate, target) != 0) {
                lastAppliedRate = target;
                Api35FrameRate.set(view, target);
            }
        }
    }

    @RequiresApi(35)
    private static final class Api35FrameRate {
        private Api35FrameRate() { }

        static void set(View view, float rate) {
            view.setRequestedFrameRate(rate);
        }
    }
}
