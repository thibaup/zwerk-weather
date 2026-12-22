package com.zwerk.weather;

/** The layered blur must hit the requested strength, stay cheap and keep still while scrolling. */
public final class LayerBlurPlanTest {
    private static int checks;

    public static void main(String[] args) {
        for (float maxScale : new float[]{1f, 0.5f, 0.25f}) {
            for (float sigma = 0f; sigma <= 90f; sigma += 0.5f) check(sigma, maxScale);
        }
        check(new LayerBlurPlan(Float.NaN, 0.5f).texel == 2f, "invalid strength falls back to the capture");
        check(new LayerBlurPlan(-3f, 0.5f).halvings == 0, "negative strength needs no halving");
        headerStrengths();
        System.out.println("Layer blur plan: " + checks + " checks passed");
    }

    private static void check(float sigma, float maxScale) {
        LayerBlurPlan plan = new LayerBlurPlan(sigma, maxScale);
        String at = " at sigma " + sigma + ", scale " + maxScale;
        float finest = 1f / maxScale;
        check(plan.texelAt(0) >= finest - 0.001f, "capture never exceeds the useful resolution" + at);
        check(plan.halvings == 0 || plan.texelAt(0) < finest * 2f, "capture keeps enough detail" + at);
        check(plan.halvings <= 8 && plan.growSteps(plan.halvings) <= 2, "chain stays short" + at);
        check(plan.stepForSigma(sigma) == plan.halvings, "full strength uses the whole chain" + at);
        if (sigma >= finest) {
            check(Math.abs(plan.sigmaAt(plan.halvings) - sigma) < 0.02f, "strength is exact" + at);
        }
        for (int scroll = -700; scroll <= 30_000; scroll += 977) {
            float phase = plan.phase(scroll);
            check(phase >= 0f && phase < plan.texel, "phase stays within one pixel" + at);
            // The same content row must land on the same spot of the grid at every scroll position.
            double cells = (scroll - phase) / (double) plan.texel;
            check(Math.abs(cells - Math.rint(cells)) < 0.01, "grid follows the content" + at);
            int count = plan.coarseCount(1272, phase);
            check((count - 1) * plan.texel >= 1272 + phase - 0.01f, "a spare pixel covers the edge" + at);
            check((count - 3) * plan.texel < 1272 + phase, "no oversized layers" + at);
        }
    }

    private static void headerStrengths() {
        LayerBlurPlan plan = new LayerBlurPlan(45f, 0.5f);
        int previous = -1;
        for (float sigma : new float[]{5.5f, 13.6f, 26.8f, 45f}) {
            int step = plan.stepForSigma(sigma);
            check(step > previous, "each header level is softer than the one before");
            check(plan.sigmaAt(step) >= sigma * 0.75f && plan.sigmaAt(step) <= sigma * 1.5f,
                    "header level is close to its strength");
            previous = step;
        }
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }
}
