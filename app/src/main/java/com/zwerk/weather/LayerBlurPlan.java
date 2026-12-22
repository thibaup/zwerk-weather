package com.zwerk.weather;

/**
 * Plans the layer chain for {@link LayerBlur}: halve the image until one pixel is about twice the
 * blur strength, then double it back up. Bilinear filtering does the actual smoothing.
 *
 * <p>Every layer is drawn exactly once by the next one. That is essential: the renderer walks a
 * nested layer again for every use, so reusing layers multiplies the cost with each step.
 */
final class LayerBlurPlan {
    /** Blur strength of the finished chain, relative to its coarsest pixel. */
    private static final float SIGMA_PER_TEXEL = 0.495f;
    private static final int MAX_GROW_STEPS = 2;
    /** Pixels this small need no smoothing on the way back up. */
    private static final float FINE_TEXEL = 4f;

    /** Edge length of the coarsest pixel, in full-resolution pixels. */
    final float texel;
    /** Number of halvings between the captured layer and the coarsest one. */
    final int halvings;

    /**
     * @param sigma blur strength in full-resolution pixels
     * @param maxScale highest useful capture scale, for sources that are already low resolution
     */
    LayerBlurPlan(float sigma, float maxScale) {
        float finest = 1f / Math.max(0.125f, Math.min(1f, maxScale));
        float wanted = Float.isFinite(sigma) ? sigma / SIGMA_PER_TEXEL : 0f;
        texel = Math.max(finest, wanted);
        int steps = 0;
        while (texel / (1 << (steps + 1)) >= finest) steps++;
        halvings = steps;
    }

    /** Pixel size after {@code step} halvings; step 0 is the captured layer. */
    float texelAt(int step) {
        return texel / (1 << (halvings - step));
    }

    /** Blur strength when the chain is cut off after {@code step} halvings. */
    float sigmaAt(int step) {
        return texelAt(step) * SIGMA_PER_TEXEL;
    }

    /** Doublings after {@code step} halvings, so the enlarged result shows no grid. */
    int growSteps(int step) {
        int steps = 0;
        float size = texelAt(step);
        while (steps < Math.min(step, MAX_GROW_STEPS) && size > FINE_TEXEL) {
            size *= 0.5f;
            steps++;
        }
        return steps;
    }

    /** The first halving that is at least {@code sigma} strong. */
    int stepForSigma(float sigma) {
        for (int step = 0; step < halvings; step++) {
            if (sigmaAt(step) >= sigma * 0.75f) return step;
        }
        return halvings;
    }

    /** Offset that keeps the pixel grid attached to content scrolled by {@code scroll} pixels. */
    float phase(double scroll) {
        double phase = scroll - Math.floor(scroll / texel) * texel;
        return phase >= 0d && phase < texel ? (float) phase : 0f;
    }

    /** Coarsest pixels needed for {@code length}, with a spare one so edges are never sampled. */
    int coarseCount(int length, float phase) {
        return (int) Math.ceil((length + phase) / texel) + 1;
    }
}
