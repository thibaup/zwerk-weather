package com.zwerk.weather;

import java.util.Locale;

/** Pure-Java per-tile precipitation physics for snow accumulation, side slides, and rain wetness. */
final class TileWeatherPhysics {
    static final int MODE_NONE = 0;
    static final int MODE_SNOW = 1;
    static final int MODE_RAIN = 2;
    static final int MODE_THUNDER = 3;

    static final int SNOW_BINS = 18;
    static final int MAX_SNOW_SLIDES = 4;
    static final int MAX_EDGE_DROPS = 4;
    static final int MAX_SURFACE_DROPS = 8;
    static final int MAX_SPLASHES = 5;
    static final float MAX_DT_SECONDS = 0.05f;

    private static final float TALL_TILE_HEIGHT_DP = 220f;
    private static final float TALL_TILE_EDGE_FADE_DP = 38f;

    private TileWeatherPhysics() { }

    static final class TileState {
        final float[] snowBins = new float[SNOW_BINS];
        float snowPresence;
        float slideCooldownLeft;
        float slideCooldownRight;
        float shimmerPhase;
        int eventSeq;

        final boolean[] slideActive = new boolean[MAX_SNOW_SLIDES];
        final boolean[] slideDelivered = new boolean[MAX_SNOW_SLIDES];
        final int[] slideSide = new int[MAX_SNOW_SLIDES];
        final float[] slideDistDp = new float[MAX_SNOW_SLIDES];
        final float[] slideTallLimitDp = new float[MAX_SNOW_SLIDES];
        final float[] slideSpeedDp = new float[MAX_SNOW_SLIDES];
        final float[] slideMass = new float[MAX_SNOW_SLIDES];
        final float[] slideAlpha = new float[MAX_SNOW_SLIDES];

        float wetness;
        float rimRipple;
        float edgeDropTimer;
        float surfDropTimer;

        final boolean[] edgeDropActive = new boolean[MAX_EDGE_DROPS];
        final int[] edgeDropSide = new int[MAX_EDGE_DROPS];
        final float[] edgeDropDistDp = new float[MAX_EDGE_DROPS];
        final float[] edgeDropSpeedDp = new float[MAX_EDGE_DROPS];
        final float[] edgeDropSizeDp = new float[MAX_EDGE_DROPS];
        final float[] edgeDropHold = new float[MAX_EDGE_DROPS];
        final float[] edgeDropTrailDp = new float[MAX_EDGE_DROPS];
        final float[] edgeDropMaxDistDp = new float[MAX_EDGE_DROPS];
        final float[] edgeDropAlpha = new float[MAX_EDGE_DROPS];

        final boolean[] surfDropActive = new boolean[MAX_SURFACE_DROPS];
        final float[] surfDropU = new float[MAX_SURFACE_DROPS];
        final float[] surfDropV = new float[MAX_SURFACE_DROPS];
        final float[] surfDropSpeedDp = new float[MAX_SURFACE_DROPS];
        final float[] surfDropSizeDp = new float[MAX_SURFACE_DROPS];
        final float[] surfDropHold = new float[MAX_SURFACE_DROPS];
        final float[] surfDropTrailDp = new float[MAX_SURFACE_DROPS];
        final float[] surfDropTravelDp = new float[MAX_SURFACE_DROPS];
        final float[] surfDropMaxTravelDp = new float[MAX_SURFACE_DROPS];
        final float[] surfDropWobble = new float[MAX_SURFACE_DROPS];
        final float[] surfDropAlpha = new float[MAX_SURFACE_DROPS];

        final boolean[] splashActive = new boolean[MAX_SPLASHES];
        final boolean[] splashIsSnow = new boolean[MAX_SPLASHES];
        final float[] splashU = new float[MAX_SPLASHES];
        final float[] splashAge = new float[MAX_SPLASHES];
        final float[] splashDuration = new float[MAX_SPLASHES];
        final float[] splashSizeDp = new float[MAX_SPLASHES];
    }

    static int modeForEffect(String effect) {
        if ("snow".equals(effect)) return MODE_SNOW;
        if ("rain".equals(effect)) return MODE_RAIN;
        if ("thunder".equals(effect)) return MODE_THUNDER;
        return MODE_NONE;
    }

    static float intensityForSpec(SceneSpec spec) {
        if (spec == null) return 0f;
        int mode = modeForEffect(spec.effect);
        if (mode == MODE_NONE) return 0f;
        if (mode == MODE_RAIN || mode == MODE_THUNDER) {
            return Math.max(0.35f, Math.min(1.5f, spec.rainIntensity));
        }
        String condition = spec.condition == null ? "" : spec.condition.toLowerCase(Locale.ROOT);
        if (condition.contains("heavy") || condition.contains("blizzard")) return 1.30f;
        if (condition.contains("light") || condition.contains("flurr")) return 0.72f;
        return 1.0f;
    }

    static float hash01(int a, int b, int c) {
        int value = a * 0x1f123bb5 ^ b * 0x5f356495 ^ c * 0x6c8e9cf5;
        value ^= value >>> 16;
        value *= 0x7feb352d;
        value ^= value >>> 15;
        value *= 0x846ca68b;
        value ^= value >>> 16;
        return (value & 0x00ffffff) / 16777216f;
    }

    static void reset(TileState s) {
        if (s == null) return;
        for (int i = 0; i < SNOW_BINS; i++) s.snowBins[i] = 0f;
        s.snowPresence = 0f;
        s.slideCooldownLeft = 0f;
        s.slideCooldownRight = 0f;
        s.shimmerPhase = 0f;
        s.eventSeq = 0;
        for (int i = 0; i < MAX_SNOW_SLIDES; i++) {
            s.slideActive[i] = false;
            s.slideDelivered[i] = false;
            s.slideSide[i] = 0;
            s.slideDistDp[i] = 0f;
            s.slideTallLimitDp[i] = 0f;
            s.slideSpeedDp[i] = 0f;
            s.slideMass[i] = 0f;
            s.slideAlpha[i] = 0f;
        }
        s.wetness = 0f;
        s.rimRipple = 0f;
        s.edgeDropTimer = 0f;
        s.surfDropTimer = 0f;
        for (int i = 0; i < MAX_EDGE_DROPS; i++) {
            s.edgeDropActive[i] = false;
            s.edgeDropSide[i] = 0;
            s.edgeDropDistDp[i] = 0f;
            s.edgeDropSpeedDp[i] = 0f;
            s.edgeDropSizeDp[i] = 0f;
            s.edgeDropHold[i] = 0f;
            s.edgeDropTrailDp[i] = 0f;
            s.edgeDropMaxDistDp[i] = 0f;
            s.edgeDropAlpha[i] = 0f;
        }
        for (int i = 0; i < MAX_SURFACE_DROPS; i++) {
            s.surfDropActive[i] = false;
            s.surfDropU[i] = 0f;
            s.surfDropV[i] = 0f;
            s.surfDropSpeedDp[i] = 0f;
            s.surfDropSizeDp[i] = 0f;
            s.surfDropHold[i] = 0f;
            s.surfDropTrailDp[i] = 0f;
            s.surfDropTravelDp[i] = 0f;
            s.surfDropMaxTravelDp[i] = 0f;
            s.surfDropWobble[i] = 0f;
            s.surfDropAlpha[i] = 0f;
        }
        for (int i = 0; i < MAX_SPLASHES; i++) {
            s.splashActive[i] = false;
            s.splashIsSnow[i] = false;
            s.splashU[i] = 0f;
            s.splashAge[i] = 0f;
            s.splashDuration[i] = 0f;
            s.splashSizeDp[i] = 0f;
        }
    }

    static boolean hasVisibleEffect(TileState s) {
        if (s == null) return false;
        if (s.snowPresence > 0.005f || s.wetness > 0.005f || s.rimRipple > 0.005f) return true;
        for (int i = 0; i < MAX_SNOW_SLIDES; i++) {
            if (s.slideActive[i]) return true;
        }
        for (int i = 0; i < MAX_EDGE_DROPS; i++) {
            if (s.edgeDropActive[i]) return true;
        }
        for (int i = 0; i < MAX_SURFACE_DROPS; i++) {
            if (s.surfDropActive[i]) return true;
        }
        for (int i = 0; i < MAX_SPLASHES; i++) {
            if (s.splashActive[i]) return true;
        }
        return false;
    }

    static int maxSurfaceDropsForTile(float widthDp, float heightDp, float intensity) {
        if (heightDp > TALL_TILE_HEIGHT_DP) return 3;
        if (widthDp < 115f) return intensity >= 1.15f ? 2 : 1;
        if (widthDp < 220f) return intensity >= 1.15f ? 4 : 3;
        return intensity >= 1.15f ? 6 : 5;
    }

    static void seedStatic(TileState s, int mode, float intensity, int seed, float snowExposure) {
        seedStatic(s, mode, intensity, 180f, 110f, 20f, seed, snowExposure);
    }

    static void seedStatic(TileState s, int mode, float intensity,
            float widthDp, float heightDp, float cornerRadiusDp, int seed, float snowExposure) {
        if (s == null) return;
        float safeWidth = Math.max(40f, widthDp);
        float safeHeight = Math.max(36f, heightDp);
        float safeRadius = Math.max(4f, Math.min(cornerRadiusDp, Math.min(safeWidth, safeHeight) * 0.45f));
        float clampedIntensity = Math.max(0.35f, Math.min(1.5f, intensity));
        float exp = clamp01(snowExposure);
        if (mode == MODE_SNOW) {
            if (exp <= 0.02f) {
                s.snowPresence = 0f;
                for (int i = 0; i < SNOW_BINS; i++) s.snowBins[i] = 0f;
            } else {
                s.snowPresence = clamp01((0.32f + 0.44f * exp)
                        * (0.86f + 0.28f * hash01(seed, 5, 37)));
                for (int i = 0; i < SNOW_BINS; i++) {
                    float driftCap = binEquilibriumCap(seed, i, exp);
                    if (driftCap <= 0.02f) {
                        s.snowBins[i] = 0f;
                    } else {
                        float base = 0.56f + 0.28f * hash01(seed, i, 31);
                        s.snowBins[i] = clamp01(base * driftCap * (0.84f + 0.16f * clampedIntensity));
                    }
                }
                s.slideCooldownLeft = 0.8f + 3.4f * hash01(seed, 1, 23);
                s.slideCooldownRight = 1.1f + 3.8f * hash01(seed, 2, 29);
            }
            s.wetness = 0f;
        } else if (mode == MODE_RAIN || mode == MODE_THUNDER) {
            for (int i = 0; i < MAX_SURFACE_DROPS; i++) s.surfDropActive[i] = false;
            for (int i = 0; i < MAX_EDGE_DROPS; i++) s.edgeDropActive[i] = false;
            s.wetness = clamp01(0.58f + 0.28f * clampedIntensity
                    + (hash01(seed, 0, 61) - 0.5f) * 0.12f);
            s.edgeDropTimer = (0.35f + 1.45f * hash01(seed, 1, 61))
                    / Math.max(0.6f, clampedIntensity);
            s.surfDropTimer = (0.30f + 1.35f * hash01(seed, 2, 67))
                    / Math.max(0.6f, clampedIntensity);

            int maxDesired = Math.min(MAX_SURFACE_DROPS,
                    maxSurfaceDropsForTile(safeWidth, safeHeight, clampedIntensity));
            int initialCount;
            if (maxDesired <= 2) {
                float r = hash01(seed, 3, 71);
                initialCount = r < 0.30f ? 0 : (maxDesired >= 2 && r > 0.78f ? 2 : 1);
            } else {
                initialCount = 1 + Math.round(hash01(seed, 3, 71) * Math.min(3, maxDesired - 1));
            }
            initialCount = Math.min(maxDesired, initialCount);

            for (int i = 0; i < initialCount; i++) {
                float h1 = hash01(seed, i, 71);
                float h2 = hash01(seed, i, 73);
                float h3 = hash01(seed, i, 75);
                float h4 = hash01(seed, i, 79);
                float h5 = hash01(seed, i, 83);
                float startU;
                float startV;
                float maxTravel;
                if (safeHeight > TALL_TILE_HEIGHT_DP) {
                    if (h5 < 0.72f) {
                        startU = (i & 1) == 0 ? (0.04f + h1 * 0.11f) : (0.85f + h1 * 0.11f);
                        startV = 0.04f + h2 * Math.min(0.41f, 160f / Math.max(220f, safeHeight));
                    } else {
                        startU = 0.15f + h1 * 0.70f;
                        startV = 0.03f + h2 * Math.min(0.15f, 55f / Math.max(220f, safeHeight));
                    }
                    maxTravel = 68f + h3 * 48f;
                } else {
                    startU = 0.08f + h1 * 0.84f;
                    startV = 0.06f + h2 * 0.46f;
                    maxTravel = 95f + h3 * 55f;
                }

                s.surfDropActive[i] = true;
                s.surfDropMaxTravelDp[i] = maxTravel;
                s.surfDropSizeDp[i] = 1.25f + h4 * 1.15f;
                s.surfDropWobble[i] = hash01(seed, i, 89) * 6.28318f;
                s.surfDropAlpha[i] = 0.85f + 0.15f * hash01(seed, i, 97);

                float phase = hash01(seed, i, 91);
                float motionRand = hash01(seed, i, 93);
                float speedRand = hash01(seed, i, 95);
                if (phase < 0.45f) {
                    s.surfDropU[i] = startU;
                    s.surfDropV[i] = startV;
                    s.surfDropTravelDp[i] = 0f;
                    s.surfDropTrailDp[i] = 0f;
                    s.surfDropHold[i] = (0.20f + 1.85f * motionRand)
                            / Math.max(0.75f, clampedIntensity);
                    s.surfDropSpeedDp[i] = 16f + 14f * speedRand;
                } else {
                    float progress = 0.12f + 0.62f * motionRand;
                    float travel = maxTravel * progress;
                    s.surfDropU[i] = startU;
                    s.surfDropV[i] = Math.min(0.86f, startV + travel / Math.max(40f, safeHeight));
                    s.surfDropTravelDp[i] = travel;
                    s.surfDropTrailDp[i] = Math.min(22f, 4f + 16f * progress);
                    s.surfDropHold[i] = 0f;
                    s.surfDropSpeedDp[i] = 28f + 78f * progress + 18f * speedRand;
                }
            }

            if (hash01(seed, 4, 179) < 0.35f) {
                float fullSide = sidePathDp(safeHeight, safeRadius);
                float maxDist = safeHeight > TALL_TILE_HEIGHT_DP
                        ? Math.min(fullSide, tallTileEdgeLimitDp(hash01(seed, 5, 181)))
                        : fullSide;
                float edgeProgressRand = hash01(seed, 6, 191);
                s.edgeDropActive[0] = true;
                s.edgeDropSide[0] = hash01(seed, 7, 193) < 0.5f ? -1 : 1;
                s.edgeDropSizeDp[0] = 1.6f + 1.2f * hash01(seed, 8, 197);
                s.edgeDropMaxDistDp[0] = maxDist;
                s.edgeDropAlpha[0] = 0.92f;
                if (hash01(seed, 9, 199) < 0.5f) {
                    s.edgeDropHold[0] = (0.25f + 0.85f * edgeProgressRand)
                            / Math.max(0.75f, clampedIntensity);
                    s.edgeDropDistDp[0] = 0f;
                    s.edgeDropTrailDp[0] = 0f;
                    s.edgeDropSpeedDp[0] = 24f + 12f * edgeProgressRand;
                } else {
                    float dist = maxDist * (0.14f + 0.50f * edgeProgressRand);
                    s.edgeDropHold[0] = 0f;
                    s.edgeDropDistDp[0] = dist;
                    s.edgeDropTrailDp[0] = Math.min(28f, 6f + dist * 0.25f);
                    s.edgeDropSpeedDp[0] = 48f + 95f * edgeProgressRand;
                }
            }
        }
    }

    static void stepTile(TileState s, float dtRaw, int mode, float intensity,
            float widthDp, float heightDp, float cornerRadiusDp, int seed) {
        stepTile(s, dtRaw, mode, intensity, widthDp, heightDp, cornerRadiusDp, seed, 1.0f);
    }

    static void stepTile(TileState s, float dtRaw, int mode, float intensity,
            float widthDp, float heightDp, float cornerRadiusDp, int seed, float snowExposure) {
        if (s == null) return;
        float dt = Math.max(0f, Math.min(MAX_DT_SECONDS, dtRaw));
        if (dt <= 0f) return;

        float safeWidth = Math.max(40f, widthDp);
        float safeHeight = Math.max(36f, heightDp);
        float safeRadius = Math.max(4f, Math.min(cornerRadiusDp, Math.min(safeWidth, safeHeight) * 0.45f));
        float clampedIntensity = Math.max(0f, Math.min(1.5f, intensity));

        s.shimmerPhase = (s.shimmerPhase + dt) % 1000f;

        if (mode == MODE_SNOW) {
            stepSnowMode(s, dt, clampedIntensity, seed, clamp01(snowExposure));
            s.wetness = Math.max(0f, s.wetness - dt * 0.45f);
            s.rimRipple = Math.max(0f, s.rimRipple - dt * 2.2f);
        } else if (mode == MODE_RAIN || mode == MODE_THUNDER) {
            stepRainMode(s, dt, clampedIntensity, safeWidth, safeHeight, safeRadius, seed);
            s.snowPresence = Math.max(0f, s.snowPresence - dt * 0.55f);
            for (int i = 0; i < SNOW_BINS; i++) {
                s.snowBins[i] = Math.max(0f, s.snowBins[i] - dt * 0.55f);
            }
        } else {
            s.snowPresence = Math.max(0f, s.snowPresence - dt * 0.40f);
            for (int i = 0; i < SNOW_BINS; i++) {
                s.snowBins[i] = Math.max(0f, s.snowBins[i] - dt * 0.40f);
            }
            s.wetness = Math.max(0f, s.wetness - dt * 0.34f);
            s.rimRipple = Math.max(0f, s.rimRipple - dt * 2.5f);
        }

        stepDynamics(s, dt, mode, safeHeight, safeRadius);
    }

    static float binEquilibriumCap(int seed, int bin) {
        return binEquilibriumCap(seed, bin, 1.0f);
    }

    static float binEquilibriumCap(int seed, int bin, float snowExposure) {
        float exp = clamp01(snowExposure);
        if (exp <= 0.02f) return 0f;
        float u = (bin + 0.5f) / SNOW_BINS;
        float p1 = hash01(seed, 1, 43) * 6.28318f;
        float p2 = hash01(seed, 2, 49) * 6.28318f;
        float broad = 0.5f + 0.5f * (float) Math.sin(u * Math.PI * 2.0 + p1);
        float medium = 0.5f + 0.5f * (float) Math.sin(u * Math.PI * 5.0 + p2);
        float fine = hash01(seed, bin, 47);
        float baseCap = 0.52f + 0.22f * broad + 0.15f * medium + 0.11f * fine;
        if (exp >= 0.85f) {
            if (bin <= 1 || bin >= SNOW_BINS - 2) {
                baseCap = Math.max(0.74f, baseCap);
            }
            return clamp01(baseCap);
        }

        // Lower tiles collect thinner, wind-blown broken patches rather than a full heavy ridge.
        float patchPhase = hash01(seed, 3, 51) * 6.28318f;
        float patch = 0.50f + 0.50f * (float) Math.sin(u * Math.PI * 3.0 + patchPhase);
        if (patch < 0.24f && exp < 0.60f && bin > 1 && bin < SNOW_BINS - 2) {
            return 0f;
        }
        float edgeBoost = (bin <= 2 || bin >= SNOW_BINS - 3) ? 0.14f : 0f;
        float scaled = baseCap * exp * (0.48f + 0.70f * patch) + edgeBoost * exp;
        return clamp01(Math.max(0.14f * exp, scaled));
    }

    private static void stepSnowMode(TileState s, float dt, float intensity, int seed, float snowExposure) {
        if (s.slideCooldownLeft > 0f) s.slideCooldownLeft = Math.max(0f, s.slideCooldownLeft - dt);
        if (s.slideCooldownRight > 0f) s.slideCooldownRight = Math.max(0f, s.slideCooldownRight - dt);

        if (snowExposure <= 0.02f) {
            // Pure-sheltered fallback: only clumps dropped from above appear cleanly on corners.
            float maxBin = 0f;
            float prev = s.snowBins[0];
            float localBlend = Math.min(0.18f, 0.06f * dt);
            for (int i = 0; i < SNOW_BINS; i++) {
                float cur = s.snowBins[i];
                float next = i + 1 < SNOW_BINS ? s.snowBins[i + 1] : cur;
                if (cur > 0.02f) {
                    float avg = (prev + cur + next) / 3f;
                    cur = clamp01(cur + (avg - cur) * localBlend);
                    s.snowBins[i] = cur;
                }
                if (cur > maxBin) maxBin = cur;
                prev = cur;
            }
            float targetPresence = maxBin > 0.02f ? Math.min(0.85f, maxBin * 1.45f) : 0f;
            if (targetPresence > s.snowPresence) {
                s.snowPresence = Math.min(targetPresence, s.snowPresence + dt * 1.6f);
            } else {
                s.snowPresence = Math.max(0f, s.snowPresence - dt * 0.25f);
            }
            return;
        }

        boolean topTier = snowExposure >= 0.85f;
        if (s.snowPresence <= 0.001f) {
            float tileJitter = 0.72f + 0.56f * hash01(seed, 4, 17);
            s.snowPresence = Math.max(0.10f, Math.min(0.45f,
                    (0.16f + 0.10f * snowExposure) * tileJitter));
            for (int i = 0; i < SNOW_BINS; i++) {
                float u = (i + 0.5f) / SNOW_BINS;
                float edgeTaper = 0.72f + 0.28f * (float) Math.sin(Math.PI * u);
                float driftCap = binEquilibriumCap(seed, i, snowExposure);
                if (driftCap > 0.02f) {
                    s.snowBins[i] = Math.max(s.snowBins[i], clamp01(
                            (0.22f + 0.14f * hash01(seed, i, 19)) * edgeTaper * driftCap * tileJitter));
                }
            }
            s.slideCooldownLeft = (topTier ? 0.9f : 2.6f)
                    + (topTier ? 3.2f : 2.6f) * hash01(seed, 1, 23);
            s.slideCooldownRight = (topTier ? 1.2f : 3.0f)
                    + (topTier ? 3.6f : 2.8f) * hash01(seed, 2, 29);
        }

        float maxPresence = Math.min(1f, 0.45f + 0.55f * snowExposure);
        if (s.snowPresence < maxPresence) {
            s.snowPresence = Math.min(maxPresence,
                    s.snowPresence + dt * (0.14f + 0.08f * intensity) * (0.45f + 0.55f * snowExposure));
        }

        float leftCapacity = 0f;
        float rightCapacity = 0f;
        for (int i = 0; i < SNOW_BINS; i++) {
            float u = (i + 0.5f) / SNOW_BINS;
            float envelope = 0.78f + 0.34f * (float) Math.sin(Math.PI * u);
            float drift = 0.85f + 0.30f * hash01(seed, i, 41);
            float cap = binEquilibriumCap(seed, i, snowExposure);
            if (i < 2) leftCapacity += cap * 0.5f;
            if (i >= SNOW_BINS - 2) rightCapacity += cap * 0.5f;
            float rate = 0.064f * intensity * envelope * drift * (0.35f + 0.65f * snowExposure);
            if (cap > 0.02f && s.snowBins[i] < cap) {
                s.snowBins[i] = Math.min(cap, s.snowBins[i] + rate * dt);
            }
        }

        // Preserve wind-swept gaps on lower tiles; smooth only adjacent snow-covered bins.
        float blend = Math.min(0.24f, (topTier ? 0.14f : 0.08f) * dt);
        float prev = s.snowBins[0];
        for (int i = 0; i < SNOW_BINS; i++) {
            float cur = s.snowBins[i];
            float next = i + 1 < SNOW_BINS ? s.snowBins[i + 1] : cur;
            if (cur > 0.02f || topTier) {
                float avg = (prev + cur + next) / 3f;
                s.snowBins[i] = clamp01(cur + (avg - cur) * blend);
            }
            prev = cur;
        }

        releaseSnowAtEdge(s, true, leftCapacity, topTier, intensity, seed);
        releaseSnowAtEdge(s, false, rightCapacity, topTier, intensity, seed);
    }

    private static void releaseSnowAtEdge(TileState s, boolean left, float capacity,
            boolean topTier, float intensity, int seed) {
        float cooldown = left ? s.slideCooldownLeft : s.slideCooldownRight;
        if (cooldown > 0f) return;

        int outer = left ? 0 : SNOW_BINS - 1;
        int inner = left ? 1 : SNOW_BINS - 2;
        float load = (s.snowBins[outer] + s.snowBins[inner]) * 0.5f;
        float normalThreshold = topTier ? 0.54f : 0.34f;
        // Sheltered shoulders hold less snow. Base release on what that edge can collect.
        float loadScale = topTier ? 1f : Math.min(1f, capacity * 0.75f / normalThreshold);
        if (load < normalThreshold * loadScale) return;

        float minRemain = (topTier ? 0.14f : 0.06f) * loadScale;
        float shedOuter = (topTier ? 0.22f : 0.16f) * loadScale;
        float shedInner = (topTier ? 0.14f : 0.10f) * loadScale;
        s.snowBins[outer] = Math.max(minRemain, s.snowBins[outer] - shedOuter);
        s.snowBins[inner] = Math.max(minRemain, s.snowBins[inner] - shedInner);
        float h = hash01(seed, ++s.eventSeq, left ? 53 : 59);
        float nextCooldown = ((topTier ? 2.2f : 4.5f) + h * (topTier ? 2.6f : 3.5f))
                / Math.max(0.75f, intensity);
        if (left) s.slideCooldownLeft = nextCooldown;
        else s.slideCooldownRight = nextCooldown;

        float mass = topTier
                ? 0.72f + hash01(seed, s.eventSeq, 127) * 0.45f
                : 0.45f + hash01(seed, s.eventSeq, 127) * 0.27f;
        spawnSnowSlide(s, left ? -1 : 1, seed, Math.max(0.35f, mass * loadScale));
    }

    private static void stepRainMode(TileState s, float dt, float intensity,
            float widthDp, float heightDp, float cornerRadiusDp, int seed) {
        float targetWet = clamp01(0.62f + 0.34f * intensity);
        if (s.wetness <= 0.001f) {
            s.wetness = 0.28f;
            s.edgeDropTimer = 0.25f + 1.15f * hash01(seed, 1, 61);
            s.surfDropTimer = 0.20f + 1.05f * hash01(seed, 2, 67);
        }
        s.wetness += (targetWet - s.wetness) * Math.min(1f, dt * 1.4f);
        s.rimRipple = Math.max(0f, s.rimRipple - dt * 2.2f);

        s.edgeDropTimer -= dt * (0.75f + 0.65f * intensity);
        if (s.edgeDropTimer <= 0f) {
            spawnEdgeDrop(s, intensity, heightDp, cornerRadiusDp, seed);
            float h = hash01(seed, ++s.eventSeq, 97);
            s.edgeDropTimer = (0.75f + h * 1.15f) / Math.max(0.6f, intensity);
        }

        s.surfDropTimer -= dt * (0.70f + 0.60f * intensity);
        if (s.surfDropTimer <= 0f) {
            int maxDesired = maxSurfaceDropsForTile(widthDp, heightDp, intensity);
            spawnSurfaceDrop(s, maxDesired, intensity, heightDp, seed);
            float h = hash01(seed, ++s.eventSeq, 101);
            s.surfDropTimer = (0.55f + h * 0.95f) / Math.max(0.6f, intensity);
        }
    }

    static float sidePathDp(float heightDp, float cornerRadiusDp) {
        float safeHeight = Math.max(36f, heightDp);
        float safeRadius = Math.max(4f, Math.min(cornerRadiusDp, safeHeight * 0.45f));
        return (float) (Math.PI * 0.42 * safeRadius)
                + Math.max(1f, safeHeight - 2f * safeRadius)
                + (float) (Math.PI * 0.35 * safeRadius);
    }

    private static void stepDynamics(TileState s, float dt, int mode, float heightDp, float cornerRadiusDp) {
        float sidePathDp = sidePathDp(heightDp, cornerRadiusDp);

        for (int i = 0; i < MAX_SNOW_SLIDES; i++) {
            if (!s.slideActive[i]) continue;
            float accel = s.slideDistDp[i] < cornerRadiusDp * 1.2f ? 22f : 56f;
            s.slideSpeedDp[i] = Math.min(125f, s.slideSpeedDp[i] + accel * dt);
            s.slideDistDp[i] += s.slideSpeedDp[i] * dt;
            // On tall tiles the clump and its trail fade before reaching the bottom corner.
            boolean fadeOnTile = heightDp > TALL_TILE_HEIGHT_DP
                    && s.slideTallLimitDp[i] < sidePathDp - 1f;
            float fadeDistance = fadeOnTile ? TALL_TILE_EDGE_FADE_DP : 44f;
            float fadeEnd = fadeOnTile ? s.slideTallLimitDp[i] : sidePathDp + fadeDistance;
            s.slideAlpha[i] = Math.min(s.slideAlpha[i],
                    clamp01((fadeEnd - s.slideDistDp[i]) / fadeDistance));
            if (s.slideAlpha[i] <= 0.01f) s.slideActive[i] = false;
        }

        for (int i = 0; i < MAX_EDGE_DROPS; i++) {
            if (!s.edgeDropActive[i]) continue;
            if (s.edgeDropHold[i] > 0f) {
                s.edgeDropHold[i] = Math.max(0f, s.edgeDropHold[i] - dt);
                s.edgeDropSizeDp[i] = Math.min(3.1f, s.edgeDropSizeDp[i] + dt * 0.35f);
            } else {
                s.edgeDropSpeedDp[i] = Math.min(260f, s.edgeDropSpeedDp[i] + 165f * dt);
                float dy = s.edgeDropSpeedDp[i] * dt;
                s.edgeDropDistDp[i] += dy;
                s.edgeDropTrailDp[i] = Math.min(28f, s.edgeDropTrailDp[i] + dy * 0.42f);
                float maxDist = s.edgeDropMaxDistDp[i] > 0f
                        ? Math.min(sidePathDp, s.edgeDropMaxDistDp[i]) : sidePathDp;
                if (maxDist < sidePathDp - 1f) {
                    if (s.edgeDropDistDp[i] > maxDist - TALL_TILE_EDGE_FADE_DP) {
                        s.edgeDropAlpha[i] = Math.max(0f,
                                (maxDist - s.edgeDropDistDp[i]) / TALL_TILE_EDGE_FADE_DP);
                        if (s.edgeDropAlpha[i] <= 0.01f) s.edgeDropActive[i] = false;
                    }
                } else if (s.edgeDropDistDp[i] > sidePathDp) {
                    float excess = s.edgeDropDistDp[i] - sidePathDp;
                    s.edgeDropAlpha[i] = Math.max(0f, 1f - excess / 20f);
                    if (s.edgeDropAlpha[i] <= 0.01f) s.edgeDropActive[i] = false;
                }
            }
        }

        for (int i = 0; i < MAX_SURFACE_DROPS; i++) {
            if (!s.surfDropActive[i]) continue;
            if (s.surfDropHold[i] > 0f) {
                s.surfDropHold[i] = Math.max(0f, s.surfDropHold[i] - dt);
                s.surfDropSizeDp[i] = Math.min(2.6f, s.surfDropSizeDp[i] + dt * 0.22f);
            } else {
                s.surfDropSpeedDp[i] = Math.min(150f, s.surfDropSpeedDp[i] + 85f * dt);
                float moveDp = s.surfDropSpeedDp[i] * dt;
                s.surfDropTravelDp[i] += moveDp;
                s.surfDropV[i] += moveDp / Math.max(40f, heightDp);
                s.surfDropU[i] = Math.max(0.03f, Math.min(0.97f,
                        s.surfDropU[i] + (float) Math.sin(s.surfDropV[i] * 14f + s.surfDropWobble[i])
                                * 0.0007f * (dt / 0.016f)));
                s.surfDropTrailDp[i] = Math.min(22f, s.surfDropTrailDp[i] + moveDp * 0.35f);
            }
            float bottomAlpha = s.surfDropV[i] > 0.88f
                    ? Math.max(0f, (1f - s.surfDropV[i]) / 0.12f) : 1f;
            float travelAlpha = 1f;
            if (s.surfDropMaxTravelDp[i] > 0f) {
                float rem = s.surfDropMaxTravelDp[i] - s.surfDropTravelDp[i];
                if (rem < 28f) travelAlpha = Math.max(0f, rem / 28f);
            }
            s.surfDropAlpha[i] = Math.min(s.surfDropAlpha[i], Math.min(bottomAlpha, travelAlpha));
            if (mode == MODE_NONE && s.wetness < 0.05f) {
                s.surfDropAlpha[i] = Math.max(0f, s.surfDropAlpha[i] - dt * 1.4f);
            }
            if ((s.surfDropMaxTravelDp[i] > 0f && s.surfDropTravelDp[i] >= s.surfDropMaxTravelDp[i])
                    || s.surfDropV[i] >= 1.0f || s.surfDropAlpha[i] <= 0.01f) {
                s.surfDropActive[i] = false;
            }
        }

        for (int i = 0; i < MAX_SPLASHES; i++) {
            if (!s.splashActive[i]) continue;
            s.splashAge[i] += dt;
            if (s.splashAge[i] >= s.splashDuration[i]) {
                s.splashActive[i] = false;
            }
        }
    }

    static void registerSnowImpact(TileState s, float u, float strength) {
        if (s == null) return;
        float clampedU = clamp01(u);
        float clampedStrength = Math.max(0.2f, Math.min(1.5f, strength));
        int bin = Math.min(SNOW_BINS - 1, Math.max(0, (int) (clampedU * SNOW_BINS)));
        s.snowBins[bin] = clamp01(s.snowBins[bin] + 0.07f * clampedStrength);
        if (bin > 0) s.snowBins[bin - 1] = clamp01(s.snowBins[bin - 1] + 0.035f * clampedStrength);
        if (bin + 1 < SNOW_BINS) {
            s.snowBins[bin + 1] = clamp01(s.snowBins[bin + 1] + 0.035f * clampedStrength);
        }
        s.snowPresence = Math.min(1f, Math.max(s.snowPresence, 0.24f) + 0.025f * clampedStrength);
        spawnSplash(s, true, clampedU, 0.26f, 2.5f + 1.2f * clampedStrength);
    }

    static void registerDroppedSnowClump(TileState s, float u, float mass) {
        if (s == null) return;
        float clampedU = clamp01(u);
        float clampedMass = Math.max(0.35f, Math.min(1.25f, mass));
        int bin = Math.min(SNOW_BINS - 1, Math.max(0, (int) (clampedU * SNOW_BINS)));
        float cap = 0.68f;
        s.snowBins[bin] = Math.min(cap, s.snowBins[bin] + 0.18f * clampedMass);
        if (bin > 0) s.snowBins[bin - 1] = Math.min(cap, s.snowBins[bin - 1] + 0.09f * clampedMass);
        if (bin + 1 < SNOW_BINS) {
            s.snowBins[bin + 1] = Math.min(cap, s.snowBins[bin + 1] + 0.09f * clampedMass);
        }
        if (bin > 1) s.snowBins[bin - 2] = Math.min(cap, s.snowBins[bin - 2] + 0.03f * clampedMass);
        if (bin + 2 < SNOW_BINS) {
            s.snowBins[bin + 2] = Math.min(cap, s.snowBins[bin + 2] + 0.03f * clampedMass);
        }
        float maxBin = 0f;
        for (int i = 0; i < SNOW_BINS; i++) {
            if (s.snowBins[i] > maxBin) maxBin = s.snowBins[i];
        }
        s.snowPresence = Math.max(s.snowPresence, Math.min(0.85f, maxBin * 1.5f));
        spawnSplash(s, true, clampedU, 0.28f, 2.6f);
    }

    static void registerRainImpact(TileState s, float u, float intensity) {
        if (s == null) return;
        float clampedU = clamp01(u);
        float clampedIntensity = Math.max(0.35f, Math.min(1.5f, intensity));
        s.rimRipple = Math.min(1f, s.rimRipple + 0.32f);
        s.wetness = Math.min(1f, Math.max(s.wetness, 0.30f) + 0.015f);
        s.edgeDropTimer = Math.max(0f, s.edgeDropTimer - 0.12f * clampedIntensity);
        spawnSplash(s, false, clampedU, 0.21f, 2.4f + 1.4f * clampedIntensity);
    }

    private static float tallTileEdgeLimitDp(float variation) {
        return 145f + variation * 85f;
    }

    private static void spawnSnowSlide(TileState s, int side, int seed, float mass) {
        int slot = -1;
        for (int i = 0; i < MAX_SNOW_SLIDES; i++) {
            if (!s.slideActive[i]) {
                slot = i;
                break;
            }
        }
        if (slot < 0) return;
        float h1 = hash01(seed, s.eventSeq, 113);
        s.slideActive[slot] = true;
        s.slideDelivered[slot] = false;
        s.slideSide[slot] = side < 0 ? -1 : 1;
        s.slideDistDp[slot] = 0f;
        s.slideTallLimitDp[slot] = tallTileEdgeLimitDp(h1);
        s.slideSpeedDp[slot] = 14f + h1 * 8f;
        s.slideMass[slot] = mass;
        s.slideAlpha[slot] = 1f;
    }

    private static void spawnEdgeDrop(
            TileState s, float intensity, float heightDp, float cornerRadiusDp, int seed) {
        int slot = -1;
        for (int i = 0; i < MAX_EDGE_DROPS; i++) {
            if (!s.edgeDropActive[i]) {
                slot = i;
                break;
            }
        }
        if (slot < 0) return;
        int seq = ++s.eventSeq;
        float h1 = hash01(seed, seq, 131);
        float h2 = hash01(seed, seq, 137);
        float h3 = hash01(seed, seq, 139);
        float fullSide = sidePathDp(heightDp, cornerRadiusDp);
        s.edgeDropActive[slot] = true;
        s.edgeDropSide[slot] = hash01(seed, seq, 129) < 0.5f ? -1 : 1;
        s.edgeDropDistDp[slot] = 0f;
        s.edgeDropHold[slot] = (0.35f + h1 * 0.95f) / Math.max(0.75f, intensity);
        s.edgeDropSizeDp[slot] = 1.6f + h2 * 1.2f;
        s.edgeDropSpeedDp[slot] = 24f + h3 * 12f;
        s.edgeDropTrailDp[slot] = 0f;
        s.edgeDropMaxDistDp[slot] = heightDp > TALL_TILE_HEIGHT_DP
                ? Math.min(fullSide, tallTileEdgeLimitDp(h3))
                : fullSide;
        s.edgeDropAlpha[slot] = 1f;
    }

    private static void spawnSurfaceDrop(
            TileState s, int maxDesired, float intensity, float heightDp, int seed) {
        int activeCount = 0;
        int slot = -1;
        for (int i = 0; i < MAX_SURFACE_DROPS; i++) {
            if (s.surfDropActive[i]) activeCount++;
            else if (slot < 0) slot = i;
        }
        if (slot < 0 || activeCount >= maxDesired) return;
        int seq = ++s.eventSeq;
        float h1 = hash01(seed, seq, 149);
        float h2 = hash01(seed, seq, 151);
        float h3 = hash01(seed, seq, 157);
        float h4 = hash01(seed, seq, 163);
        float h5 = hash01(seed, seq, 167);
        s.surfDropActive[slot] = true;
        if (heightDp > TALL_TILE_HEIGHT_DP) {
            // On tall cards, keep surface beads sparse near edges/upper margin so text & charts stay legible.
            if (h5 < 0.72f) {
                s.surfDropU[slot] = (seq & 1) == 0 ? (0.04f + h1 * 0.11f) : (0.85f + h1 * 0.11f);
                s.surfDropV[slot] = 0.04f + h2 * Math.min(0.41f, 160f / Math.max(220f, heightDp));
            } else {
                s.surfDropU[slot] = 0.15f + h1 * 0.70f;
                s.surfDropV[slot] = 0.03f + h2 * Math.min(0.15f, 55f / Math.max(220f, heightDp));
            }
            s.surfDropMaxTravelDp[slot] = 68f + h3 * 48f;
        } else {
            s.surfDropU[slot] = 0.08f + h1 * 0.84f;
            s.surfDropV[slot] = 0.06f + h2 * 0.38f;
            s.surfDropMaxTravelDp[slot] = 95f + h3 * 55f;
        }
        s.surfDropHold[slot] = (0.8f + h3 * 1.8f) / Math.max(0.75f, intensity);
        s.surfDropSizeDp[slot] = 1.25f + h4 * 1.15f;
        s.surfDropSpeedDp[slot] = 16f + h2 * 14f;
        s.surfDropTrailDp[slot] = 0f;
        s.surfDropTravelDp[slot] = 0f;
        s.surfDropWobble[slot] = h1 * 6.28318f;
        s.surfDropAlpha[slot] = 1f;
    }

    private static void spawnSplash(TileState s, boolean isSnow, float u, float duration, float sizeDp) {
        int slot = -1;
        float oldestRatio = -1f;
        for (int i = 0; i < MAX_SPLASHES; i++) {
            if (!s.splashActive[i]) {
                slot = i;
                break;
            }
            float ratio = s.splashDuration[i] > 0f ? s.splashAge[i] / s.splashDuration[i] : 1f;
            if (ratio > oldestRatio) {
                oldestRatio = ratio;
                slot = i;
            }
        }
        if (slot < 0) return;
        s.splashActive[slot] = true;
        s.splashIsSnow[slot] = isSnow;
        s.splashU[slot] = clamp01(u);
        s.splashAge[slot] = 0f;
        s.splashDuration[slot] = duration;
        s.splashSizeDp[slot] = sizeDp;
    }

    private static float clamp01(float value) {
        return Math.max(0f, Math.min(1f, value));
    }
}
