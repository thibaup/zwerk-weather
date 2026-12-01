package com.zwerk.weather;

import static com.zwerk.weather.SkyMotionMath.random01;

/** Builds the seamless density and lighting maps once, off the drawing thread. */
final class SkyCloudTexture {
    static final int WIDTH = 576;
    static final int HEIGHT = 224;

    enum Profile {
        WISPS(31, 0.18f, 0.40f,
                new Puff(0.03f, 0.49f, 0.16f, 0.17f),
                new Puff(0.17f, 0.42f, 0.14f, 0.13f),
                new Puff(0.33f, 0.38f, 0.15f, 0.095f),
                new Puff(0.52f, 0.67f, 0.13f, 0.13f),
                new Puff(0.61f, 0.62f, 0.12f, 0.16f),
                new Puff(0.75f, 0.53f, 0.15f, 0.11f),
                new Puff(0.93f, 0.45f, 0.12f, 0.15f)),
        BANKS(67, 0.26f, 0.29f,
                new Puff(0.03f, 0.59f, 0.14f, 0.29f),
                new Puff(0.14f, 0.51f, 0.115f, 0.38f),
                new Puff(0.27f, 0.59f, 0.13f, 0.28f),
                new Puff(0.43f, 0.65f, 0.11f, 0.20f),
                new Puff(0.57f, 0.60f, 0.11f, 0.28f),
                new Puff(0.66f, 0.45f, 0.095f, 0.39f),
                new Puff(0.77f, 0.56f, 0.124f, 0.31f),
                new Puff(0.89f, 0.65f, 0.115f, 0.21f)),
        LOW(103, 0.22f, 0.34f,
                new Puff(0.07f, 0.67f, 0.16f, 0.26f),
                new Puff(0.18f, 0.50f, 0.12f, 0.36f),
                new Puff(0.30f, 0.63f, 0.13f, 0.27f),
                new Puff(0.43f, 0.73f, 0.15f, 0.19f),
                new Puff(0.64f, 0.63f, 0.12f, 0.27f),
                new Puff(0.75f, 0.56f, 0.13f, 0.33f),
                new Puff(0.89f, 0.66f, 0.15f, 0.25f));

        final int seed;
        final float distortion;
        final float erosion;
        final Puff[] puffs;

        Profile(int seed, float distortion, float erosion, Puff... puffs) {
            this.seed = seed;
            this.distortion = distortion;
            this.erosion = erosion;
            this.puffs = puffs;
        }
    }

    private record Puff(float x, float y, float width, float height) {
        float density(float u, float v) {
            float dx = u - x;
            dx = (dx - Math.round(dx)) / width;
            float dy = (v - y) / height;
            return Math.max(0f, 1f - dx * dx - dy * dy);
        }
    }

    private SkyCloudTexture() { }

    static int[] pixels(Profile profile) {
        float[] density = new float[WIDTH * HEIGHT];
        for (int y = 0; y < HEIGHT; y++) {
            float v = y / (float) (HEIGHT - 1);
            float edgeFade = smoothstep(0f, 0.13f, v) * (1f - smoothstep(0.81f, 1f, v));
            int row = y * WIDTH;
            for (int x = 0; x < WIDTH; x++) {
                float u = x / (float) WIDTH;
                float drift = noise(u, v, 7, 3f, profile.seed);
                float curl = noise(u, v, 11, 5f, profile.seed + 13);
                float warpedU = u + (drift - 0.5f) * 0.055f;
                float warpedV = v + (curl - 0.5f) * profile.distortion;
                float mass = 0f;
                for (Puff puff : profile.puffs) {
                    float lobe = puff.density(warpedU, warpedV);
                    // Overlapping billows merge into one bank.
                    mass += (1f - mass) * lobe;
                }
                float billow = noise(u, v, 21, 12f, profile.seed + 29);
                float detail = noise(u, v, 47, 29f, profile.seed + 53);
                float grain = noise(u, v, 91, 56f, profile.seed + 71);
                float edge = drift * 0.22f + billow * 0.34f + detail * 0.27f + grain * 0.17f;
                float field = mass * 0.81f + (edge - 0.5f) * 1.92f;
                density[row + x] = edgeFade * smoothstep(profile.erosion, 1.03f, field);
            }
        }

        int[] pixels = new int[density.length];
        for (int y = 0; y < HEIGHT; y++) {
            float v = y / (float) (HEIGHT - 1);
            for (int x = 0; x < WIDTH; x++) {
                int index = y * WIDTH + x;
                float mass = density[index];
                if (mass <= 0f) continue;
                // Light enters from the upper right, so dense interiors cast shadows below.
                float occlusion = sample(density, x + 8, y - 6) * 0.45f
                        + sample(density, x + 18, y - 13) * 0.35f
                        + sample(density, x + 30, y - 23) * 0.20f;
                float surface = mass - sample(density, x + 3, y - 3);
                float light = smoothstep(-0.34f, 0.30f, mass - occlusion + surface * 0.75f);
                float rim = smoothstep(0.02f, 0.28f, surface);
                int shade = Math.round(127f + (1f - v) * 19f + light * 71f + rim * 37f);
                int alpha = Math.round(255f * smoothstep(0.025f, 0.86f, mass));
                pixels[index] = alpha << 24 | shade << 16 | shade << 8 | shade;
            }
        }
        return pixels;
    }

    static int[] fogPixels() {
        int[] pixels = new int[WIDTH * HEIGHT];
        for (int y = 0; y < HEIGHT; y++) {
            float v = y / (float) (HEIGHT - 1);
            float envelope = smoothstep(0f, 0.26f, v) * (1f - smoothstep(0.68f, 1f, v));
            for (int x = 0; x < WIDTH; x++) {
                float u = x / (float) WIDTH;
                // Warp the vertical coordinate so broad banks curl into finer, trailing wisps.
                float warped = v + (noise(u, v, 4, 3.4f, 137) - 0.5f) * 0.23f;
                float broad = noise(u, warped, 5, 7.6f, 179);
                float strands = noise(u, warped, 11, 19f, 199);
                float detail = noise(u, warped, 23, 34f, 223);
                float field = 0.60f * broad + 0.27f * strands + 0.13f * detail;
                float thickness = smoothstep(0.23f, 0.79f, field);
                int alpha = Math.round(envelope * (0.09f + 0.91f * thickness) * 255f);
                if (alpha > 0) pixels[y * WIDTH + x] = (alpha << 24) | 0x00FFFFFF;
            }
        }
        return pixels;
    }

    private static float sample(float[] density, int x, int y) {
        if (y < 0 || y >= HEIGHT) return 0f;
        return density[y * WIDTH + x % WIDTH];
    }

    private static float noise(float u, float v, int repeat, float verticalScale, int seed) {
        float x = u * repeat;
        float y = v * verticalScale;
        int x0 = (int) Math.floor(x);
        int y0 = (int) Math.floor(y);
        float fx = smoothstep(0f, 1f, x - x0);
        float fy = smoothstep(0f, 1f, y - y0);
        int left = Math.floorMod(x0, repeat);
        int right = (left + 1) % repeat;
        float a = mix(random01(left, y0, seed), random01(right, y0, seed), fx);
        float b = mix(random01(left, y0 + 1, seed), random01(right, y0 + 1, seed), fx);
        return mix(a, b, fy);
    }

    private static float mix(float a, float b, float t) {
        return a + (b - a) * t;
    }

    private static float smoothstep(float low, float high, float value) {
        float t = Math.max(0f, Math.min(1f, (value - low) / (high - low)));
        return t * t * (3f - 2f * t);
    }
}
