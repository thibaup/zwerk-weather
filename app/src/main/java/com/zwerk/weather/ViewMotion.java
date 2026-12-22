package com.zwerk.weather;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.TimeInterpolator;
import android.animation.ValueAnimator;
import android.util.Property;
import android.view.View;

import java.util.ArrayList;

/** Like {@link View#animate()}, but at the frame rate of the Animation performance setting. */
final class ViewMotion {
    private record Track(Property<View, Float> property, float from, float to) { }

    private final View view;
    private final ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
    private final ArrayList<Track> tracks = new ArrayList<>();
    private ValueAnimator.AnimatorUpdateListener updateListener;
    private Animator.AnimatorListener listener;
    private Runnable endAction;

    private ViewMotion(View view) {
        this.view = view;
    }

    static ViewMotion of(View view) {
        return new ViewMotion(view);
    }

    ViewMotion alpha(float value) {
        return track(View.ALPHA, value);
    }

    ViewMotion translationX(float value) {
        return track(View.TRANSLATION_X, value);
    }

    ViewMotion translationY(float value) {
        return track(View.TRANSLATION_Y, value);
    }

    ViewMotion scaleX(float value) {
        return track(View.SCALE_X, value);
    }

    ViewMotion scaleY(float value) {
        return track(View.SCALE_Y, value);
    }

    private ViewMotion track(Property<View, Float> property, float to) {
        tracks.add(new Track(property, property.get(view), to));
        return this;
    }

    ViewMotion setDuration(long durationMs) {
        animator.setDuration(durationMs);
        return this;
    }

    ViewMotion setStartDelay(long delayMs) {
        animator.setStartDelay(delayMs);
        return this;
    }

    ViewMotion setInterpolator(TimeInterpolator interpolator) {
        animator.setInterpolator(interpolator);
        return this;
    }

    ViewMotion setUpdateListener(ValueAnimator.AnimatorUpdateListener updateListener) {
        this.updateListener = updateListener;
        return this;
    }

    ViewMotion setListener(Animator.AnimatorListener listener) {
        this.listener = listener;
        return this;
    }

    /** Runs only when the motion finishes, not when it is cancelled. */
    ViewMotion withEndAction(Runnable endAction) {
        this.endAction = endAction;
        return this;
    }

    /** Replaces the motion that is running on this view, if any. */
    void start() {
        cancel();
        view.setTag(R.id.view_motion, animator);
        AnimationPace.paceAnimator(view.getContext(), animator, view, animation -> {
            float progress = (float) animation.getAnimatedValue();
            for (Track track : tracks) {
                track.property().set(view, track.from() + (track.to() - track.from()) * progress);
            }
            if (updateListener != null) updateListener.onAnimationUpdate(animation);
        });
        animator.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;

            @Override
            public void onAnimationCancel(Animator animation) {
                cancelled = true;
                if (listener != null) listener.onAnimationCancel(animation);
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                if (view.getTag(R.id.view_motion) == animation) view.setTag(R.id.view_motion, null);
                if (listener != null) listener.onAnimationEnd(animation);
                if (!cancelled && endAction != null) endAction.run();
            }
        });
        animator.start();
    }

    /** Stops the motion that is running on this view and leaves the view where it is. */
    void cancel() {
        if (view.getTag(R.id.view_motion) instanceof ValueAnimator running) running.cancel();
    }
}
