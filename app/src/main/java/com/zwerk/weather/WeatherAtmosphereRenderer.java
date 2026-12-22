package com.zwerk.weather;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LightingColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.ArrayList;

import static com.zwerk.weather.SkyMotionMath.positiveModulo;
import static com.zwerk.weather.SkyMotionMath.random01;

/** Procedural, time-based atmosphere shared by the forecast and settings previews. */
final class WeatherAtmosphereRenderer {
    private static final long CLOUD_FADE_MILLIS = 450L;
    private static final float CLOUD_OPACITY = 0.70f;
    private static final CloudBand HIGH_WISPS = new CloudBand(0.00f, 0.27f, 3.8f, 0.26f, 0.012f);
    private static final CloudBand MID_BANK = new CloudBand(0.11f, 0.49f, 2.55f, 0.63f, 0.026f);
    private static final CloudBand LOW_BANK = new CloudBand(0.45f, 0.52f, 2.37f, 0.73f, 0.038f);
    private static final CloudBand DISTANT_MIST = new CloudBand(0.02f, 0.53f, 3.40f, 0.58f, 0.014f);
    private static final CloudBand MIDDLE_MIST = new CloudBand(0.24f, 0.61f, 4.40f, 0.17f, 0.028f);
    private static final CloudBand NEAR_MIST = new CloudBand(0.54f, 0.56f, 5.10f, 0.81f, 0.048f);
    private static final long[] LIGHTNING_INTERVALS = {6700L, 9100L, 4800L, 10700L, 7300L};
    private static final long LIGHTNING_CYCLE = 38600L;
    private static final int[] RAIN_COUNTS = {56, 74, 46};
    private static final float[] RAIN_WIDTHS = {0.55f, 0.90f, 1.45f};
    private static final int[] RAIN_ALPHAS = {46, 86, 120};
    private static final int MAX_RAIN_DROPS_PER_LAYER = 160;
    private static final float[][] RAIN_SEED_X = new float[3][MAX_RAIN_DROPS_PER_LAYER];
    private static final float[][] RAIN_SEED_Y = new float[3][MAX_RAIN_DROPS_PER_LAYER];
    private static final float[][] RAIN_SPEED_RAND = new float[3][MAX_RAIN_DROPS_PER_LAYER];
    private static final float[][] RAIN_LEN_RAND = new float[3][MAX_RAIN_DROPS_PER_LAYER];
    private static final int SNOW_COUNT = 92;
    private static final float[] SNOW_X = new float[SNOW_COUNT];
    private static final float[] SNOW_Y = new float[SNOW_COUNT];
    private static final float[] SNOW_SPEED = new float[SNOW_COUNT];
    private static final float[] SNOW_SIZE = new float[SNOW_COUNT];
    private static final int BRIGHT_STAR_COUNT = 22;
    private static final int TWINKLE_STAR_COUNT = 70;
    private static final int STAR_COUNT = 210;
    private static final float[] STAR_X = new float[STAR_COUNT];
    private static final float[] STAR_Y = new float[STAR_COUNT];
    private static final float[] STAR_PHASE = new float[STAR_COUNT];
    private static final float[] STAR_RADIUS_DP = new float[STAR_COUNT];
    private static final float[] STAR_BASE_ALPHA = new float[STAR_COUNT];
    private static final int[] STAR_RGB = new int[STAR_COUNT];

    static {
        for (int layer = 0; layer < 3; layer++) {
            for (int i = 0; i < MAX_RAIN_DROPS_PER_LAYER; i++) {
                RAIN_SEED_X[layer][i] = random01(i, layer, 17);
                RAIN_SEED_Y[layer][i] = random01(i, layer, 43);
                RAIN_SPEED_RAND[layer][i] = random01(i, layer, 71);
                RAIN_LEN_RAND[layer][i] = random01(i, layer, 99);
            }
        }
        for (int i = 0; i < SNOW_COUNT; i++) {
            SNOW_X[i] = ((i * 37) % 97) / 97f;
            SNOW_Y[i] = ((i * 53) % 101) / 101f;
            SNOW_SPEED[i] = 0.24f + (((i * 29) % 41) / 80f);
            SNOW_SIZE[i] = 0.65f + (((i * 17) % 23) / 18f);
        }
        initStarCatalog();
    }

    private static void initStarCatalog() {
        for (int i = 0; i < STAR_COUNT; i++) {
            float sx;
            float sy;
            if (i < BRIGHT_STAR_COUNT) {
                float bestX = 0.5f;
                float bestY = 0.3f;
                float bestMinDist = -1f;
                for (int attempt = 0; attempt < 80; attempt++) {
                    float cx = 0.03f + random01(i, attempt, 101) * 0.94f;
                    float cy = 0.02f + random01(i, attempt, 127) * 0.70f;
                    float moonDist = (float) Math.hypot(cx - 0.955f, cy - 0.090f);
                    if (moonDist < 0.135f) continue;
                    float minDist = Float.MAX_VALUE;
                    for (int j = 0; j < i; j++) {
                        float d = (float) Math.hypot(cx - STAR_X[j], cy - STAR_Y[j]);
                        if (d < minDist) minDist = d;
                    }
                    if (minDist >= 0.105f) {
                        bestX = cx;
                        bestY = cy;
                        break;
                    }
                    if (minDist > bestMinDist) {
                        bestMinDist = minDist;
                        bestX = cx;
                        bestY = cy;
                    }
                }
                sx = bestX;
                sy = bestY;
                STAR_RADIUS_DP[i] = 1.05f + random01(i, 2, 173) * 0.43f;
                STAR_BASE_ALPHA[i] = 215f + random01(i, 3, 179) * 40f;
            } else if (i < TWINKLE_STAR_COUNT) {
                float bestX = 0.5f;
                float bestY = 0.35f;
                float bestMinDist = -1f;
                for (int attempt = 0; attempt < 60; attempt++) {
                    float cx = 0.02f + random01(i, attempt, 103) * 0.96f;
                    float u = random01(i, attempt, 131);
                    float cy = (float) Math.pow(u, 1.20) * 0.80f + 0.01f;
                    float minDist = Float.MAX_VALUE;
                    for (int j = 0; j < i; j++) {
                        float d = (float) Math.hypot(cx - STAR_X[j], cy - STAR_Y[j]);
                        if (d < minDist) minDist = d;
                    }
                    if (minDist >= 0.042f) {
                        bestX = cx;
                        bestY = cy;
                        break;
                    }
                    if (minDist > bestMinDist) {
                        bestMinDist = minDist;
                        bestX = cx;
                        bestY = cy;
                    }
                }
                sx = bestX;
                sy = bestY;
                STAR_RADIUS_DP[i] = 0.74f + random01(i, 2, 173) * 0.32f;
                STAR_BASE_ALPHA[i] = 152f + random01(i, 3, 179) * 66f;
            } else {
                float bandSelect = random01(i, 5, 193);
                if (bandSelect < 0.45f) {
                    float t = random01(i, 6, 197);
                    float spreadX = (random01(i, 7, 199) + random01(i, 8, 211) - 1.0f) * 0.19f;
                    float spreadY = (random01(i, 9, 223) + random01(i, 10, 227) - 1.0f) * 0.16f;
                    sx = Math.max(0.015f, Math.min(0.985f, 0.08f + t * 0.82f + spreadX));
                    sy = Math.max(0.01f, Math.min(0.87f, 0.05f + t * 0.61f + spreadY));
                } else {
                    sx = 0.015f + random01(i, 4, 107) * 0.97f;
                    float u = random01(i, 7, 137);
                    sy = (float) Math.pow(u, 1.24) * 0.86f + 0.01f;
                }
                STAR_RADIUS_DP[i] = 0.48f + random01(i, 2, 173) * 0.30f;
                STAR_BASE_ALPHA[i] = 82f + random01(i, 3, 179) * 72f;
            }
            STAR_X[i] = sx;
            STAR_Y[i] = sy;
            STAR_PHASE[i] = random01(i, 1, 149);
            float spectral = random01(i, 11, 229);
            if (spectral < 0.45f) {
                STAR_RGB[i] = 0xEEF4FF;
            } else if (spectral < 0.73f) {
                STAR_RGB[i] = 0xC6DEFF;
            } else if (spectral < 0.91f) {
                STAR_RGB[i] = 0xFFF5E0;
            } else {
                STAR_RGB[i] = 0xFFDEBA;
            }
        }
    }

    private static final Object CLOUD_LOCK = new Object();
    private static final ArrayList<Runnable> READY_LISTENERS = new ArrayList<>();
    private static volatile CloudTextures cloudTextures;
    private static boolean cloudBuildStarted;

    private final float density;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint cloudPaint = new Paint(
            Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final ParticleBatch particles = new ParticleBatch();
    private final Path boltPath = new Path();
    private final Path branchPath = new Path();
    private final Matrix cloudMatrix = new Matrix();
    private BitmapShader wispsShader;
    private BitmapShader midBankShader;
    private BitmapShader lowBankShader;
    private BitmapShader distantMistShader;
    private BitmapShader middleMistShader;
    private BitmapShader nearMistShader;
    private final LightingColorFilter daylightMist = new LightingColorFilter(Color.rgb(230, 239, 245), 0);
    private final LightingColorFilter nightMist = new LightingColorFilter(Color.rgb(84, 102, 128), 0);
    private final LightingColorFilter daylightClouds = new LightingColorFilter(
            Color.rgb(255, 251, 245), 0);
    private final LightingColorFilter moonlitClouds = new LightingColorFilter(
            Color.rgb(74, 96, 132), 0);
    private final LightingColorFilter rainClouds = new LightingColorFilter(
            Color.rgb(166, 189, 207), 0);
    private final LightingColorFilter nightRainClouds = new LightingColorFilter(
            Color.rgb(42, 54, 70), 0);
    private final LightingColorFilter stormClouds = new LightingColorFilter(
            Color.rgb(103, 128, 163), 0);
    private final LightingColorFilter nightStormClouds = new LightingColorFilter(
            Color.rgb(34, 44, 62), 0);
    private final LightingColorFilter snowClouds = new LightingColorFilter(
            Color.rgb(205, 226, 240), 0);
    private final LightingColorFilter nightSnowClouds = new LightingColorFilter(
            Color.rgb(106, 124, 144), 0);

    private final float[] starDrawX = new float[STAR_COUNT];
    private final float[] starDrawY = new float[STAR_COUNT];
    private final float[] starDrawRadius = new float[STAR_COUNT];
    private final float[] starHaloRadius = new float[BRIGHT_STAR_COUNT];
    private final float[] starEffectiveAlpha = new float[STAR_COUNT];
    private final int[] starSteadyArgb = new int[STAR_COUNT];
    private float cachedStarDimming = Float.NaN;

    private int width;
    private int height;
    private Shader dayGlow;
    private Shader moonGlow;
    private Shader daySkyShade;
    private Shader nightSkyShade;
    private Shader nightRainSkyShade;
    private Shader stormVeil;
    private Shader rainHaze;
    private Shader nightRainHaze;
    private Shader dayFogDepth;
    private Shader nightFogDepth;
    private Shader lightningGlow;
    private long cachedLightningEvent = Long.MIN_VALUE;
    private float lightningX;
    private float lightningY;

    WeatherAtmosphereRenderer(float density) {
        this.density = Math.max(1f, density);
        ensureCloudTexturesAsync(null);
    }

    void setOnTexturesReady(Runnable onReady) {
        if (onReady == null) return;
        ensureCloudTexturesAsync(onReady);
    }

    void onSizeChanged(int w, int h) {
        if (w <= 0 || h <= 0 || (width == w && height == h)) return;
        width = w;
        height = h;
        dayGlow = new RadialGradient(w * 0.91f, h * 0.11f, h * 0.43f,
                new int[]{Color.argb(80, 255, 241, 202), Color.argb(30, 255, 236, 196),
                        Color.TRANSPARENT},
                new float[]{0f, 0.36f, 1f}, Shader.TileMode.CLAMP);
        moonGlow = new RadialGradient(w * 0.965f, h * 0.090f, h * 0.28f,
                new int[]{Color.argb(115, 228, 238, 255), Color.argb(62, 195, 218, 252),
                        Color.argb(18, 138, 175, 230), Color.TRANSPARENT},
                new float[]{0f, 0.16f, 0.42f, 1f}, Shader.TileMode.CLAMP);
        stormVeil = new LinearGradient(0, 0, 0, h,
                new int[]{Color.argb(72, 5, 11, 28), Color.argb(29, 10, 25, 52),
                        Color.argb(78, 2, 8, 25)},
                new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP);
        rainHaze = new LinearGradient(0, h * 0.18f, 0, h,
                new int[]{Color.TRANSPARENT, Color.argb(12, 202, 225, 245),
                        Color.argb(31, 165, 194, 222)},
                new float[]{0f, 0.58f, 1f}, Shader.TileMode.CLAMP);
        nightRainHaze = new LinearGradient(0, h * 0.18f, 0, h,
                new int[]{Color.TRANSPARENT, Color.argb(18, 4, 10, 24),
                        Color.argb(46, 2, 6, 16)},
                new float[]{0f, 0.58f, 1f}, Shader.TileMode.CLAMP);
        daySkyShade = verticalGradient(h, 0x35071631, 0x280B2140, 0x360A1B36);
        nightSkyShade = verticalGradient(h, 0xB201030A, 0xA801040D, 0xBA010309);
        nightRainSkyShade = verticalGradient(h, 0xD2010308, 0xCC01030A, 0xD8010207);
        dayFogDepth = verticalGradient(h, 0x0AE6F2F7, 0x25CADBE5, 0x3AC4D7E5);
        nightFogDepth = verticalGradient(h, 0x065A7090, 0x18486080, 0x285B7496);
        for (int i = 0; i < STAR_COUNT; i++) {
            float sx = STAR_X[i] * w;
            float sy = STAR_Y[i] * h;
            starDrawX[i] = sx;
            starDrawY[i] = sy;
            float r = density * STAR_RADIUS_DP[i];
            starDrawRadius[i] = r;
            if (i < BRIGHT_STAR_COUNT) {
                starHaloRadius[i] = r * 2.55f;
            }
            float fade = SkyMotionMath.starHorizonFade(STAR_Y[i])
                    * SkyMotionMath.starMoonFade(sx, sy, w, h);
            starEffectiveAlpha[i] = STAR_BASE_ALPHA[i] * fade;
        }
        cachedStarDimming = Float.NaN;
        cachedLightningEvent = Long.MIN_VALUE;
    }

    void drawAmbientPass(Canvas canvas, float w, float h, long now, SceneSpec spec, boolean animating) {
        if (spec == null || w <= 0f || h <= 0f) return;
        drawAmbient(canvas, w, h, now, spec, animating);
        if ("rain".equals(spec.effect) || "thunder".equals(spec.effect)) {
            drawRainHaze(canvas, w, h, spec);
        }
    }

    void drawForegroundPass(Canvas canvas, float w, float h, long now, SceneSpec spec,
            float starOpacity, float particleOpacity, long thunderStarted, boolean allowLightning) {
        if (spec == null || w <= 0f || h <= 0f) return;
        if (!spec.daytime && starOpacity > 0f) {
            drawStars(canvas, w, h, now, spec, starOpacity);
        }
        if (particleOpacity <= 0f) return;
        switch (spec.effect) {
            case "rain" -> drawRainParticles(canvas, w, h, now, spec, particleOpacity);
            case "thunder" -> {
                drawRainParticles(canvas, w, h, now, spec, particleOpacity);
                if (allowLightning) {
                    drawLightning(canvas, w, h, now, thunderStarted, particleOpacity);
                }
            }
            case "snow" -> drawSnow(canvas, w, h, now, particleOpacity);
            default -> { }
        }
    }

    void drawSnow(Canvas canvas, float w, float h, long now, float opacity) {
        if (w <= 0f || h <= 0f || opacity <= 0f) return;
        float swayAmp = 9f * density;
        particles.begin(SNOW_COUNT);
        for (int i = 0; i < SNOW_COUNT; i++) {
            float x = SkyMotionMath.snowX(SNOW_X[i] * w, i, now, swayAmp);
            float y = SkyMotionMath.snowY(SNOW_Y[i], SNOW_SPEED[i], now, h);
            // Larger flakes read as closer, so small distant ones are a little fainter.
            float depth = 0.74f + 0.30f * Math.min(1f, (SNOW_SIZE[i] - 0.65f) / 1.22f);
            particles.addDisc(x, y, SNOW_SIZE[i] * 1.35f * density,
                    Color.argb(Math.min(255, Math.round(190f * depth * opacity)), 255, 255, 255));
        }
        particles.draw(canvas);
    }

    void drawAmbient(Canvas canvas, float w, float h, long now, SceneSpec spec, boolean animating) {
        if (spec == null || w <= 0f || h <= 0f) return;
        onSizeChanged(Math.round(w), Math.round(h));
        if (!spec.daytime) {
            Shader shade = ("rain".equals(spec.effect) || "thunder".equals(spec.effect))
                    ? nightRainSkyShade : nightSkyShade;
            if (shade != null) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(Color.WHITE);
                paint.setShader(shade);
                canvas.drawRect(0, 0, w, h, paint);
                paint.setShader(null);
            }
        }
        drawAmbientLayers(canvas, w, h, now, spec, animating);

        // Shade daytime sky and clouds together before drawing precipitation or UI.
        if (spec.daytime) {
            Shader shade = switch (spec.effect) {
                case "none", "partly", "cloud" -> daySkyShade;
                default -> null;
            };
            if (shade != null) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(Color.WHITE);
                paint.setShader(shade);
                canvas.drawRect(0, 0, w, h, paint);
                paint.setShader(null);
            }
        }
    }

    private void drawAmbientLayers(Canvas canvas, float w, float h, long now,
            SceneSpec spec, boolean animating) {
        String effect = spec.effect;
        boolean storm = "thunder".equals(effect);
        boolean rain = "rain".equals(effect);
        boolean snow = "snow".equals(effect);
        if ("fog".equals(effect)) {
            drawFog(canvas, w, h, now, spec.daytime, animating);
            return;
        }
        boolean cloud = "cloud".equals(effect);
        boolean partly = "partly".equals(effect);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.WHITE);
        if (storm) {
            paint.setShader(stormVeil);
            canvas.drawRect(0, 0, w, h, paint);
        } else if (!rain && !snow) {
            paint.setShader(spec.daytime ? dayGlow : moonGlow);
            float pulse = 0.94f + 0.06f * (float) Math.sin(now * 0.00035);
            paint.setAlpha(Math.round(255f * pulse));
            canvas.drawRect(0, 0, w, h, paint);
            paint.setAlpha(255);
        }
        paint.setShader(null);

        LightingColorFilter filter;
        if (spec.daytime) {
            filter = storm ? stormClouds
                    : rain ? rainClouds
                    : snow ? snowClouds
                    : daylightClouds;
        } else {
            filter = storm ? nightStormClouds
                    : rain ? nightRainClouds
                    : snow ? nightSnowClouds
                    : moonlitClouds;
        }
        CloudTextures textures = cloudTextures;
        if (textures == null) return;
        if (wispsShader == null) {
            wispsShader = cloudShader(textures.wisps());
            midBankShader = cloudShader(textures.banks());
            lowBankShader = cloudShader(textures.low());
        }

        float opacity = CLOUD_OPACITY * (animating ? cloudFadeFactor(textures.readyAt()) : 1f);
        int wispsAlpha = storm ? 115 : rain ? 133 : snow ? 127
                : cloud ? 155 : partly ? 131 : 46;
        int midAlpha = storm ? 212 : rain ? 176 : snow ? 155
                : cloud ? 189 : partly ? 150 : 27;
        int lowAlpha = storm ? 175 : rain ? 136 : snow ? 117
                : cloud ? 115 : partly ? 66 : 0;
        cloudPaint.setColorFilter(filter);
        drawCloudBand(canvas, wispsShader, HIGH_WISPS, wispsAlpha * opacity, w, h, now);
        drawCloudBand(canvas, midBankShader, MID_BANK, midAlpha * opacity, w, h, now);
        drawCloudBand(canvas, lowBankShader, LOW_BANK, lowAlpha * opacity, w, h, now);
        cloudPaint.setShader(null);
        cloudPaint.setColorFilter(null);
    }

    private static Shader verticalGradient(float height, int top, int middle, int bottom) {
        return new LinearGradient(0f, 0f, 0f, height,
                new int[]{top, middle, bottom}, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
    }

    private void drawFog(Canvas canvas, float w, float h, long now, boolean daytime, boolean animating) {
        paint.setStyle(Paint.Style.FILL);
        paint.setAlpha(255);
        paint.setShader(daytime ? dayFogDepth : nightFogDepth);
        canvas.drawRect(0f, 0f, w, h, paint);
        paint.setShader(null);

        CloudTextures textures = cloudTextures;
        if (textures == null) return;
        if (distantMistShader == null) {
            distantMistShader = cloudShader(textures.mist());
            middleMistShader = cloudShader(textures.mist());
            nearMistShader = cloudShader(textures.mist());
        }
        float fade = animating ? cloudFadeFactor(textures.readyAt()) : 1f;
        cloudPaint.setColorFilter(daytime ? daylightMist : nightMist);
        drawCloudBand(canvas, distantMistShader, DISTANT_MIST, 78f * fade, w, h, now);
        drawCloudBand(canvas, middleMistShader, MIDDLE_MIST, 119f * fade, w, h, now);
        drawCloudBand(canvas, nearMistShader, NEAR_MIST, 170f * fade, w, h, now);
        cloudPaint.setShader(null);
        cloudPaint.setColorFilter(null);
    }

    void drawRain(Canvas canvas, float w, float h, long now, SceneSpec spec) {
        drawRain(canvas, w, h, now, spec, 1f);
    }

    void drawRain(Canvas canvas, float w, float h, long now, SceneSpec spec, float particleOpacity) {
        drawRainHaze(canvas, w, h, spec);
        drawRainParticles(canvas, w, h, now, spec, particleOpacity);
    }

    void drawRainHaze(Canvas canvas, float w, float h, SceneSpec spec) {
        if (w <= 0f || h <= 0f) return;
        onSizeChanged(Math.round(w), Math.round(h));
        boolean storm = spec != null && "thunder".equals(spec.effect);

        paint.setStyle(Paint.Style.FILL);
        paint.setShader(spec != null && !spec.daytime ? nightRainHaze : rainHaze);
        paint.setAlpha(storm ? 230 : 170);
        canvas.drawRect(0, 0, w, h, paint);
        paint.setShader(null);
        paint.setAlpha(255);
    }

    void drawRainParticles(Canvas canvas, float w, float h, long now, SceneSpec spec, float particleOpacity) {
        if (w <= 0f || h <= 0f || particleOpacity <= 0f) return;
        onSizeChanged(Math.round(w), Math.round(h));
        boolean storm = spec != null && "thunder".equals(spec.effect);
        float intensity = spec == null ? 1f : spec.rainIntensity;

        double seconds = now / 1000.0;
        int highlight = Color.argb(
                Math.round((storm ? 150f : 118f) * Math.min(1f, particleOpacity)), 236, 246, 255);
        particles.begin(Math.round((RAIN_COUNTS[0] + RAIN_COUNTS[1] + RAIN_COUNTS[2] * 2)
                * Math.max(1f, intensity)) + 4);
        for (int layer = 0; layer < RAIN_COUNTS.length; layer++) {
            float opacity = Math.min(255f, RAIN_ALPHAS[layer] * 1.22f * intensity);
            int color = Color.argb(Math.min(255, Math.round(opacity * particleOpacity)), 214, 235, 255);
            float strokeWidth = density * RAIN_WIDTHS[layer];
            int count = Math.round(RAIN_COUNTS[layer] * intensity);
            float margin = h * 0.10f;
            float travel = h + margin * 2f;
            float[] seedXs = RAIN_SEED_X[layer];
            float[] seedYs = RAIN_SEED_Y[layer];
            float[] speedRands = RAIN_SPEED_RAND[layer];
            float[] lenRands = RAIN_LEN_RAND[layer];
            for (int i = 0; i < count; i++) {
                float seedX = i < MAX_RAIN_DROPS_PER_LAYER ? seedXs[i] : random01(i, layer, 17);
                float seedY = i < MAX_RAIN_DROPS_PER_LAYER ? seedYs[i] : random01(i, layer, 43);
                float speedRand = i < MAX_RAIN_DROPS_PER_LAYER ? speedRands[i] : random01(i, layer, 71);
                float lenRand = i < MAX_RAIN_DROPS_PER_LAYER ? lenRands[i] : random01(i, layer, 99);
                float speed = h * (0.66f + layer * 0.32f + speedRand * 0.24f);
                float y = (float) positiveModulo(seedY * travel + seconds * speed, travel)
                        - margin;
                float x = (float) positiveModulo(seedX * (w + margin)
                        + seconds * (w * (0.020f + layer * 0.009f))
                        - y * (0.085f + layer * 0.028f), w + margin) - margin * 0.5f;
                float length = density * (7f + layer * 7f + lenRand * (5f + layer * 3f));
                float headX = x - length * (0.23f + layer * 0.035f);
                // The fading tail starts a little higher so streaks keep their visual length.
                float tailX = x + (x - headX) * 0.18f;
                float tailY = y - length * 0.18f;
                particles.addStreak(tailX, tailY, headX, y + length, strokeWidth, color);
                if (layer == 2) {
                    particles.addStreak(tailX, tailY, headX, y + length, density * 0.65f, highlight);
                }
            }
        }
        particles.draw(canvas);
    }

    void drawLightning(Canvas canvas, float w, float h, long now, long thunderStarted) {
        drawLightning(canvas, w, h, now, thunderStarted, 1f);
    }

    void drawLightning(Canvas canvas, float w, float h, long now, long thunderStarted, float opacity) {
        if (w <= 0f || h <= 0f) return;
        onSizeChanged(Math.round(w), Math.round(h));
        long elapsed = Math.max(0L, now - thunderStarted);
        long cycle = elapsed / LIGHTNING_CYCLE;
        long phase = elapsed % LIGHTNING_CYCLE;
        long event = cycle * LIGHTNING_INTERVALS.length;
        for (long interval : LIGHTNING_INTERVALS) {
            if (phase < interval) break;
            phase -= interval;
            event++;
        }
        float strength = lightningStrength(phase) * opacity;
        if (strength <= 0f) return;
        if (event != cachedLightningEvent) buildLightning(event, w, h);

        paint.setStyle(Paint.Style.FILL);
        paint.setShader(lightningGlow);
        paint.setAlpha(Math.round(255f * strength));
        canvas.drawRect(0, 0, w, h, paint);
        paint.setShader(null);
        paint.setAlpha(255);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeWidth(density * 11f);
        paint.setColor(Color.argb(Math.round(52f * strength), 169, 211, 255));
        canvas.drawPath(boltPath, paint);
        paint.setStrokeWidth(density * 5f);
        paint.setColor(Color.argb(Math.round(113f * strength), 199, 226, 255));
        canvas.drawPath(boltPath, paint);
        paint.setStrokeWidth(density * 1.65f);
        paint.setColor(Color.argb(Math.round(247f * strength), 247, 250, 255));
        canvas.drawPath(boltPath, paint);
        paint.setStrokeWidth(density * 1.0f);
        paint.setColor(Color.argb(Math.round(173f * strength), 223, 240, 255));
        canvas.drawPath(branchPath, paint);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.argb(Math.round(51f * strength), 232, 241, 255));
        canvas.drawRect(0, 0, w, h, paint);
    }

    private record CloudBand(float top, float height, float aspect, float phase, float speed) { }

    private record CloudTextures(Bitmap wisps, Bitmap banks, Bitmap low, Bitmap mist, long readyAt) { }

    private static BitmapShader cloudShader(Bitmap texture) {
        return new BitmapShader(texture, Shader.TileMode.REPEAT, Shader.TileMode.CLAMP);
    }

    private void drawCloudBand(Canvas canvas, BitmapShader shader, CloudBand band,
            float opacity, float w, float h, long now) {
        int alpha = Math.round(opacity);
        if (alpha == 0) return;
        double seconds = now / 1000.0;
        double swell = seconds * 0.13 + band.phase() * Math.PI * 2.0;
        float bandHeight = h * band.height() * (1f + (float) Math.sin(swell) * 0.047f);
        float top = h * (band.top() + (float) Math.sin(swell * 0.73) * 0.015f);
        float tileWidth = Math.max(w * 1.24f, Math.min(w * 2.28f, h * band.height() * band.aspect()));
        float offset = SkyMotionMath.bandOffset(now, w, tileWidth, band.phase(), band.speed());

        cloudMatrix.setScale(tileWidth / SkyCloudTexture.WIDTH, bandHeight / SkyCloudTexture.HEIGHT);
        cloudMatrix.postTranslate(offset, top);
        shader.setLocalMatrix(cloudMatrix);
        cloudPaint.setShader(shader);
        cloudPaint.setAlpha(alpha);
        canvas.drawRect(0, top, w, top + bandHeight, cloudPaint);
    }

    void drawStars(Canvas canvas, float w, float h, long now, SceneSpec spec, float opacity) {
        if (spec == null || spec.daytime || w <= 0f || h <= 0f || opacity <= 0f) return;
        float cloudDim = switch (spec.effect) {
            case "none" -> 1.00f;
            case "partly" -> 0.85f;
            case "cloud" -> 0.55f;
            case "rain" -> spec.rainIntensity < 0.8f ? 0.68f : 0.52f;
            case "snow" -> 0.62f;
            case "thunder" -> 0.45f;
            case "fog" -> 0.42f;
            default -> 0.75f;
        };
        float dimming = cloudDim * Math.max(0f, Math.min(1f, opacity));
        onSizeChanged(Math.round(w), Math.round(h));
        drawStars(canvas, now, dimming);
    }

    private void drawStars(Canvas canvas, long now, float dimming) {
        if (dimming <= 0f) return;
        particles.begin(STAR_COUNT + BRIGHT_STAR_COUNT);
        if (Float.compare(cachedStarDimming, dimming) != 0) {
            cachedStarDimming = dimming;
            for (int i = TWINKLE_STAR_COUNT; i < STAR_COUNT; i++) {
                int alpha = Math.min(255, Math.max(0, Math.round(starEffectiveAlpha[i] * dimming)));
                starSteadyArgb[i] = alpha == 0 ? 0 : (alpha << 24) | STAR_RGB[i];
            }
        }
        for (int i = TWINKLE_STAR_COUNT; i < STAR_COUNT; i++) {
            int argb = starSteadyArgb[i];
            if (argb == 0) continue;
            particles.addDisc(starDrawX[i], starDrawY[i], starDrawRadius[i], argb);
        }
        for (int i = BRIGHT_STAR_COUNT; i < TWINKLE_STAR_COUNT; i++) {
            float baseAlpha = starEffectiveAlpha[i] * dimming;
            if (baseAlpha < 1f) continue;
            float pulse = SkyMotionMath.starPulse(now, i, STAR_PHASE[i]);
            int alpha = Math.min(255, Math.round(baseAlpha * (0.68f + 0.32f * pulse)));
            if (alpha <= 0) continue;
            particles.addDisc(starDrawX[i], starDrawY[i], starDrawRadius[i], (alpha << 24) | STAR_RGB[i]);
        }
        for (int i = 0; i < BRIGHT_STAR_COUNT; i++) {
            float baseAlpha = starEffectiveAlpha[i] * dimming;
            if (baseAlpha < 1f) continue;
            float pulse = SkyMotionMath.starPulse(now, i, STAR_PHASE[i]);
            int alpha = Math.min(255, Math.round(baseAlpha * (0.76f + 0.24f * pulse)));
            if (alpha <= 0) continue;
            int rgb = STAR_RGB[i];
            float x = starDrawX[i];
            float y = starDrawY[i];
            int haloAlpha = Math.max(1, Math.round(alpha * 0.46f));
            particles.addGlow(x, y, starHaloRadius[i] * 1.35f, (haloAlpha << 24) | rgb);
            particles.addDisc(x, y, starDrawRadius[i], (alpha << 24) | rgb);
        }
        particles.draw(canvas);
    }

    private void buildLightning(long event, float w, float h) {
        cachedLightningEvent = event;
        boltPath.reset();
        branchPath.reset();
        lightningX = w * (0.23f + random01((int) event, 3, 191) * 0.54f);
        lightningY = h * (0.08f + random01((int) event, 5, 193) * 0.13f);
        float x = lightningX;
        float y = lightningY;
        float end = h * (0.57f + random01((int) event, 9, 197) * 0.28f);
        boltPath.moveTo(x, y);
        for (int i = 0; i < 9; i++) {
            float nextY = lightningY + (end - lightningY) * (i + 1) / 9f;
            float nextX = x + w * (random01((int) event, i, 211) - 0.5f) * 0.17f;
            nextX = Math.max(w * 0.08f, Math.min(w * 0.92f, nextX));
            if (i == 3 || i == 6) {
                float side = random01((int) event, i, 223) < 0.5f ? -1f : 1f;
                branchPath.moveTo(x, y);
                branchPath.lineTo(x + side * w * 0.08f, y + h * 0.045f);
                branchPath.lineTo(x + side * w * 0.15f, y + h * 0.10f);
            }
            boltPath.lineTo(nextX, nextY);
            x = nextX;
            y = nextY;
        }
        lightningGlow = new RadialGradient(lightningX, lightningY + h * 0.17f,
                Math.max(w * 0.75f, h * 0.43f),
                new int[]{Color.argb(119, 197, 221, 255),
                        Color.argb(43, 146, 180, 235), Color.TRANSPARENT},
                new float[]{0f, 0.35f, 1f}, Shader.TileMode.CLAMP);
    }

    static float lightningStrengthAt(long now, long thunderStarted) {
        long elapsed = Math.max(0L, now - thunderStarted);
        long phase = elapsed % LIGHTNING_CYCLE;
        for (long interval : LIGHTNING_INTERVALS) {
            if (phase < interval) break;
            phase -= interval;
        }
        return lightningStrength(phase);
    }

    private static float lightningStrength(long phase) {
        if (phase < 82L) return 1f - phase / 96f;
        if (phase >= 133L && phase < 222L) {
            return 0.74f * (1f - (phase - 133L) / 89f);
        }
        if (phase >= 270L && phase < 328L) {
            return 0.29f * (1f - (phase - 270L) / 58f);
        }
        return 0f;
    }

    private static float cloudFadeFactor(long readyAt) {
        long elapsed = SystemClock.uptimeMillis() - readyAt;
        if (elapsed >= CLOUD_FADE_MILLIS) return 1f;
        float t = Math.max(0f, elapsed / (float) CLOUD_FADE_MILLIS);
        return t * t * (3f - 2f * t);
    }

    private static void ensureCloudTexturesAsync(Runnable onReady) {
        boolean startWorker = false;
        boolean alreadyReady = false;
        synchronized (CLOUD_LOCK) {
            if (cloudTextures != null) {
                alreadyReady = true;
            } else {
                if (onReady != null) READY_LISTENERS.add(onReady);
                if (!cloudBuildStarted) {
                    cloudBuildStarted = true;
                    startWorker = true;
                }
            }
        }
        if (alreadyReady) {
            if (onReady != null) onReady.run();
            return;
        }
        if (!startWorker) return;
        Thread worker = new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            CloudTextures textures;
            try {
                Bitmap wisps = buildCloudTexture(SkyCloudTexture.Profile.WISPS);
                Bitmap banks = buildCloudTexture(SkyCloudTexture.Profile.BANKS);
                Bitmap low = buildCloudTexture(SkyCloudTexture.Profile.LOW);
                Bitmap mist = textureBitmap(SkyCloudTexture.fogPixels());
                textures = new CloudTextures(wisps, banks, low, mist, SystemClock.uptimeMillis());
            } catch (RuntimeException | OutOfMemoryError unavailable) {
                // The sky still works without clouds; let a later renderer try again.
                synchronized (CLOUD_LOCK) {
                    cloudBuildStarted = false;
                }
                return;
            }
            ArrayList<Runnable> callbacks;
            synchronized (CLOUD_LOCK) {
                cloudTextures = textures;
                callbacks = new ArrayList<>(READY_LISTENERS);
                READY_LISTENERS.clear();
            }
            if (!callbacks.isEmpty()) {
                Handler main = new Handler(Looper.getMainLooper());
                for (Runnable callback : callbacks) main.post(callback);
            }
        }, "zwerk-cloud-textures");
        worker.setDaemon(true);
        worker.start();
    }

    private static Bitmap buildCloudTexture(SkyCloudTexture.Profile profile) {
        return textureBitmap(SkyCloudTexture.pixels(profile));
    }

    private static Bitmap textureBitmap(int[] pixels) {
        return Bitmap.createBitmap(pixels, SkyCloudTexture.WIDTH, SkyCloudTexture.HEIGHT, Bitmap.Config.ARGB_8888);
    }
}
