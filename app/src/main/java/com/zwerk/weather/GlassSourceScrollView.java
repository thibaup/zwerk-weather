package com.zwerk.weather;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.Build;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ScrollView;

/** Publishes child content for glass while ScrollView owns its native edge effects. */
class GlassSourceScrollView extends ScrollView {
    private Object contentNode;
    private boolean contentCacheDisabled;
    private Runnable contentDrawListener;
    private OverlayHost overlayHost;
    private boolean contentNodeDirty = true;
    private boolean contentUpdatedThisDraw;

    static final class OverlayHost extends FrameLayout {
        private View overlayChild;
        private boolean suppressOverlayInChildDraw;

        OverlayHost(Context context) {
            super(context);
        }

        void setOverlayChild(View overlay) {
            overlayChild = overlay;
        }

        View getOverlayChild() {
            return overlayChild;
        }

        void setSuppressOverlayInChildDraw(boolean suppress) {
            suppressOverlayInChildDraw = suppress;
        }

        @Override
        protected boolean drawChild(Canvas canvas, View child, long drawingTime) {
            if (suppressOverlayInChildDraw && child == overlayChild) {
                return false;
            }
            return super.drawChild(canvas, child, drawingTime);
        }

        void drawOverlayOnly(Canvas canvas, long drawingTime) {
            if (overlayChild == null || overlayChild.getParent() != this
                    || overlayChild.getVisibility() != View.VISIBLE) {
                return;
            }
            int save = canvas.save();
            canvas.translate(getLeft() + getTranslationX(), getTop() + getTranslationY());
            super.drawChild(canvas, overlayChild, drawingTime);
            canvas.restoreToCount(save);
        }
    }

    GlassSourceScrollView(Context context) {
        super(context);
    }

    void setOverlayHost(OverlayHost host) {
        overlayHost = host;
    }

    void markGlassContentDirty() {
        contentNodeDirty = true;
    }

    @Override
    public void onDescendantInvalidated(View child, View target) {
        if (overlayHost == null || target != overlayHost.getOverlayChild()) {
            contentNodeDirty = true;
        }
        super.onDescendantInvalidated(child, target);
    }

    @Override
    public void invalidate() {
        contentNodeDirty = true;
        super.invalidate();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void invalidate(Rect dirty) {
        contentNodeDirty = true;
        super.invalidate(dirty);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void invalidate(int l, int t, int r, int b) {
        contentNodeDirty = true;
        super.invalidate(l, t, r, b);
    }

    @Override
    public void requestLayout() {
        contentNodeDirty = true;
        super.requestLayout();
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        contentNodeDirty = true;
        super.onLayout(changed, l, t, r, b);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        contentNodeDirty = true;
        super.onSizeChanged(w, h, oldw, oldh);
    }

    @Override public void draw(Canvas canvas) {
        // EdgeEffect applies stretch to the RenderNode backing this canvas. Keep
        // ScrollView.draw on the framework canvas, whose stretch is reset by View.
        contentUpdatedThisDraw = false;
        super.draw(canvas);
        if (canvas.isHardwareAccelerated() && contentDrawListener != null && contentUpdatedThisDraw) {
            contentDrawListener.run();
        }
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        if (Build.VERSION.SDK_INT >= 29 && canvas.isHardwareAccelerated()
                && !contentCacheDisabled && getWidth() > 0 && getHeight() > 0) {
            try {
                Api29.drawContent(this, canvas);
                return;
            } catch (Throwable ignored) {
                contentCacheDisabled = true;
                Api29.discardContent(this);
                contentNode = null;
            }
        }
        if (contentNodeDirty) {
            contentUpdatedThisDraw = true;
            contentNodeDirty = false;
        }
        super.dispatchDraw(canvas);
    }

    boolean drawGlassContent(Canvas canvas) {
        if (Build.VERSION.SDK_INT >= 29 && canvas.isHardwareAccelerated()) {
            if (contentCacheDisabled) return false;
            int save = canvas.save();
            canvas.translate(-getScrollX(), -getScrollY());
            boolean drawn = Api29.drawPublishedContent(this, canvas);
            canvas.restoreToCount(save);
            return drawn;
        }
        // Older platforms use glow, so their portable capture remains supported.
        // On Android 12+, redrawing descendants into a bitmap can end the native
        // stretch of a nested scroller. Omit foreground glass if no safe node exists.
        if (Build.VERSION.SDK_INT < 31 || !BlurTier.layers()) {
            int save = canvas.save();
            canvas.translate(-getScrollX(), -getScrollY());
            drawContent(canvas);
            canvas.restoreToCount(save);
            return true;
        }
        return false;
    }

    void setContentDrawListener(Runnable listener) {
        contentDrawListener = listener;
    }

    private void drawContent(Canvas canvas) {
        // Exclude ScrollView.draw, and therefore its stateful EdgeEffect.draw.
        super.dispatchDraw(canvas);
    }

    @Override protected void onDetachedFromWindow() {
        contentNodeDirty = true;
        if (Build.VERSION.SDK_INT >= 29) Api29.discardContent(this);
        contentNode = null;
        super.onDetachedFromWindow();
    }

    @androidx.annotation.RequiresApi(29)
    private static final class Api29 {
        static void drawContent(GlassSourceScrollView owner, Canvas canvas) {
            android.graphics.RenderNode node = (android.graphics.RenderNode) owner.contentNode;
            if (node == null) {
                node = new android.graphics.RenderNode("ZwerkWeatherUnblurredContent");
                // The normal caller applies the viewport clip and scroll offset.
                // Keep the source in content coordinates for every consumer.
                node.setClipToBounds(false);
                owner.contentNode = node;
            }
            int width = owner.getWidth();
            int height = owner.getHeight();
            boolean needsRecord = owner.contentNodeDirty || !node.hasDisplayList()
                    || node.getWidth() != width || node.getHeight() != height;
            if (needsRecord) {
                node.setPosition(0, 0, width, height);
                if (owner.overlayHost != null) {
                    owner.overlayHost.setSuppressOverlayInChildDraw(true);
                }
                android.graphics.RecordingCanvas recording = node.beginRecording(width, height);
                try {
                    owner.drawContent(recording);
                } finally {
                    node.endRecording();
                    if (owner.overlayHost != null) {
                        owner.overlayHost.setSuppressOverlayInChildDraw(false);
                    }
                }
                owner.contentNodeDirty = false;
                owner.contentUpdatedThisDraw = true;
            }
            canvas.drawRenderNode(node);
            if (owner.overlayHost != null) {
                owner.overlayHost.drawOverlayOnly(canvas, owner.getDrawingTime());
            }
        }

        static boolean drawPublishedContent(GlassSourceScrollView owner, Canvas canvas) {
            android.graphics.RenderNode node = (android.graphics.RenderNode) owner.contentNode;
            if (node == null || !node.hasDisplayList()
                    || node.getWidth() != owner.getWidth() || node.getHeight() != owner.getHeight()) {
                return false;
            }
            canvas.drawRenderNode(node);
            return true;
        }

        static void discardContent(GlassSourceScrollView owner) {
            if (owner.contentNode instanceof android.graphics.RenderNode) {
                ((android.graphics.RenderNode) owner.contentNode).discardDisplayList();
            }
        }
    }
}
