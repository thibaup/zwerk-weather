package com.zwerk.weather;

import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.RecordingCanvas;
import android.graphics.RenderNode;

import androidx.annotation.RequiresApi;

/**
 * GPU backdrop blur for Android 10 and 11, which have hardware layers but no {@code RenderEffect}.
 *
 * <p>The source is rendered once into a small compositing layer, which is halved and then enlarged
 * again through a chain of ever smaller layers. Nothing is read back to the CPU, so the backdrop
 * can follow scrolling at the full display rate. The pixel grid moves along with the scrolled
 * content, which keeps small details from shimmering underneath the glass.
 *
 * <p>Each result may use a layer of the chain only once. See {@link LayerBlurPlan} for why.
 */
@RequiresApi(29)
final class LayerBlur {
    interface Source {
        void draw(Canvas canvas);
    }

    private final String name;
    private final float maxScale;
    /** Blur strengths, as a fraction of the strongest one, that can be drawn separately. */
    private final float[] strengths;
    private final Paint capturePaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint layerPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RenderNode content;
    private final RenderNode[][] grown;
    private final RenderNode[] outputs;
    private final float[] outputTexels;
    private RenderNode[] halved = new RenderNode[0];
    private LayerBlurPlan plan;
    private float plannedSigma = -1f;
    private float alpha = 1f;
    private int width;
    private int height;
    private float phaseX;
    private float phaseY;

    LayerBlur(String name, float saturation, float maxScale) {
        this(name, saturation, maxScale, new float[]{1f});
    }

    LayerBlur(String name, float saturation, float maxScale, float[] strengths) {
        this.name = name;
        this.maxScale = maxScale;
        this.strengths = strengths;
        content = new RenderNode(name + "Content");
        grown = new RenderNode[strengths.length][0];
        outputs = new RenderNode[strengths.length];
        outputTexels = new float[strengths.length];
        if (saturation != 1f) {
            ColorMatrix matrix = new ColorMatrix();
            matrix.setSaturation(saturation);
            capturePaint.setColorFilter(new ColorMatrixColorFilter(matrix));
        }
    }

    /** Blurs {@code source}, which fills a {@code width}×{@code height} area up to its edges. */
    void record(int width, int height, float sigma, Source source) {
        if (width <= 0 || height <= 0) throw new IllegalArgumentException("Empty blur source");
        content.setPosition(0, 0, width, height);
        RecordingCanvas canvas = content.beginRecording(width, height);
        try {
            source.draw(canvas);
        } finally {
            content.endRecording();
        }
        Source recorded = target -> ((RecordingCanvas) target).drawRenderNode(content);
        record(width, height, sigma, 0d, 0d, recorded, recorded);
    }

    /**
     * @param scrollX horizontal position of moving content, in pixels
     * @param scrollY vertical position of moving content, in pixels
     * @param surround fills the area around the source, stretched to fit; null when the source
     *         itself continues past its edges
     */
    void record(int width, int height, float sigma, double scrollX, double scrollY,
            Source surround, Source source) {
        if (width <= 0 || height <= 0) throw new IllegalArgumentException("Empty blur source");
        if (plan == null || Math.abs(plannedSigma - sigma) > 0.01f) {
            plan = new LayerBlurPlan(sigma, maxScale);
            plannedSigma = sigma;
        }
        this.width = width;
        this.height = height;
        phaseX = plan.phase(scrollX);
        phaseY = plan.phase(scrollY);
        int columns = plan.coarseCount(width, phaseX);
        int rows = plan.coarseCount(height, phaseY);

        halved = resize(halved, plan.halvings + 1, "Half");
        RecordingCanvas canvas = begin(halved[0], columns, rows, plan.halvings, capturePaint);
        try {
            float scale = 1f / plan.texelAt(0);
            canvas.scale(scale, scale);
            if (surround != null) {
                int save = canvas.save();
                canvas.clipOutRect(phaseX, phaseY, phaseX + width, phaseY + height);
                canvas.scale(columns * plan.texel / width, rows * plan.texel / height);
                surround.draw(canvas);
                canvas.restoreToCount(save);
            }
            canvas.translate(phaseX, phaseY);
            source.draw(canvas);
        } finally {
            halved[0].endRecording();
        }
        for (int step = 1; step <= plan.halvings; step++) {
            redraw(halved[step], halved[step - 1], 0.5f, columns, rows, plan.halvings - step);
        }
        for (int i = 0; i < strengths.length; i++) {
            int step = plan.stepForSigma(sigma * strengths[i]);
            int growSteps = plan.growSteps(step);
            grown[i] = resize(grown[i], growSteps, "Grow" + i);
            RenderNode result = halved[step];
            for (int grow = 0; grow < growSteps; grow++) {
                redraw(grown[i][grow], result, 2f, columns, rows,
                        plan.halvings - step + grow + 1);
                result = grown[i][grow];
            }
            outputs[i] = result;
            outputTexels[i] = plan.texelAt(step) / (1 << growSteps);
        }
        applyAlpha();
    }

    /** Opacity of the finished blur. */
    void setAlpha(float value) {
        alpha = Math.max(0f, Math.min(1f, value));
        applyAlpha();
    }

    boolean isRecorded(int width, int height) {
        return this.width == width && this.height == height
                && outputs[0] != null && outputs[0].hasDisplayList();
    }

    /** Draws the finished blur over {@code (0, 0, width, height)}. */
    void draw(Canvas canvas) {
        draw(canvas, 0);
    }

    /** Draws the blur of the given entry in the list of strengths. */
    void draw(Canvas canvas, int strength) {
        int save = canvas.save();
        canvas.clipRect(0, 0, width, height);
        canvas.translate(-phaseX, -phaseY);
        canvas.scale(outputTexels[strength], outputTexels[strength]);
        canvas.drawRenderNode(outputs[strength]);
        canvas.restoreToCount(save);
    }

    void release() {
        content.discardDisplayList();
        halved = resize(halved, 0, "");
        for (int i = 0; i < grown.length; i++) {
            grown[i] = resize(grown[i], 0, "");
            outputs[i] = null;
        }
        plan = null;
        plannedSigma = -1f;
    }

    private void applyAlpha() {
        // Only a chain with a single result can fade; its last layer is not shared.
        if (outputs.length == 1 && outputs[0] != null) outputs[0].setAlpha(alpha);
    }

    /** Draws one layer into the next, scaled so that every pixel averages its neighbours. */
    private void redraw(RenderNode target, RenderNode previous, float scale,
            int columns, int rows, int doublings) {
        RecordingCanvas canvas = begin(target, columns, rows, doublings, layerPaint);
        try {
            canvas.scale(scale, scale);
            canvas.drawRenderNode(previous);
        } finally {
            target.endRecording();
        }
    }

    private static RecordingCanvas begin(RenderNode node, int columns, int rows, int doublings,
            Paint paint) {
        int layerWidth = columns << doublings;
        int layerHeight = rows << doublings;
        node.setPosition(0, 0, layerWidth, layerHeight);
        node.setUseCompositingLayer(true, paint);
        node.setAlpha(1f);
        return node.beginRecording(layerWidth, layerHeight);
    }

    private RenderNode[] resize(RenderNode[] nodes, int count, String role) {
        if (nodes.length == count) return nodes;
        RenderNode[] next = new RenderNode[count];
        for (int i = 0; i < Math.max(count, nodes.length); i++) {
            if (i >= count) nodes[i].discardDisplayList();
            else next[i] = i < nodes.length ? nodes[i] : new RenderNode(name + role + i);
        }
        return next;
    }
}
