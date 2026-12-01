package com.zwerk.weather;

import org.json.JSONArray;
import org.json.JSONObject;

public final class SceneAnimationTest {
    private static int checks;

    public static void main(String[] args) {
        SceneSpec clear = new SceneSpec("day", "none", true, "Clear");
        SceneSpec sunny = new SceneSpec("day", "none", true, "Sunny");
        check(clear.hasSameVisuals(sunny), "condition wording does not restart an identical sky");
        check(!clear.equals(sunny), "forecast descriptions retain their own identity");
        check(!clear.hasSameVisuals(null), "missing target is not a matching scene");
        check(!clear.hasSameVisuals(new SceneSpec("night", "none", false, "Clear")),
                "nightfall changes the sky");
        check(!clear.hasSameVisuals(new SceneSpec("day", "cloud", true, "Cloudy")),
                "cloud changes still transition");
        check(!new SceneSpec("day", "partly", true, "Partly cloudy").hasSameVisuals(
                new SceneSpec("day", "cloud", true, "Overcast")),
                "cloud density changes still transition");
        SceneSpec rain = new SceneSpec("rain", "rain", true, "Rain");
        check(rain.hasSameVisuals(new SceneSpec("rain", "rain", true, "Rain showers")),
                "identical rain continues without resetting the fade");
        check(!rain.hasSameVisuals(new SceneSpec("rain", "rain", true, "Heavy rain")),
                "a real rain intensity change still transitions");
        SceneSpec light = new SceneSpec("rain", "rain", true, "Light rain");
        check(light.hasSameVisuals(new SceneSpec("rain", "rain", true, "Drizzle")),
                "equivalent light rain conditions keep their animation");
        check(light.rainIntensity == .60f && rain.rainIntensity == 1f,
                "light and normal rain preserve existing intensity");
        check(new SceneSpec("rain", "rain", true, "Heavy rain").rainIntensity == 1.28f,
                "heavy rain preserves existing intensity");
        SceneSpec thunder = new SceneSpec("rain", "thunder", true, "Thunderstorm");
        check(thunder.rainIntensity == 1.28f && thunder.hasSameVisuals(
                new SceneSpec("rain", "thunder", true, "Light thunderstorm rain")),
                "thunder always uses storm intensity without restarting for wording");
        check(!rain.hasSameVisuals(thunder), "entering thunder still transitions");
        check(!rain.hasSameVisuals(new SceneSpec("snow", "snow", true, "Snow")),
                "precipitation type changes still transition");
        JSONObject providerHour = new JSONObject().put("isDaytime", true)
                .put("weatherCondition", new JSONObject().put("type", "LIGHT_RAIN")
                        .put("description", new JSONObject().put("text", "Light rain")));
        check(SceneSpec.fromWeather(providerHour, false).hasSameVisuals(light),
                "provider hourly data selects the matching rendered scene");
        JSONObject nightLightRainHour = new JSONObject().put("isDaytime", false)
                .put("weatherCondition", new JSONObject().put("type", "LIGHT_RAIN")
                        .put("description", new JSONObject().put("text", "Light rain")));
        SceneSpec nightLightRain = SceneSpec.fromWeather(nightLightRainHour, true);
        check("night".equals(nightLightRain.base)
                        && "rain".equals(nightLightRain.effect)
                        && !nightLightRain.daytime
                        && "night".equals(nightLightRain.paletteScene())
                        && "night".equals(nightLightRain.headerScene())
                        && nightLightRain.rainIntensity == 0.60f,
                "nighttime light rain uses dark night base, palette, header, and 0.60 intensity");

        checkHighUptimeMotionPrecision(1_071_358_759L);
        checkHighUptimeMotionPrecision(2_500_000_000L);
        checkStarAttenuation();
        checkFogTexture();
        checkGooglePollenParsing();
        checkTileWeatherPhysics();
        checkEnvironmentMetrics();

        System.out.println(checks + " scene animation checks passed");
    }

    private static void checkHighUptimeMotionPrecision(long baseNow) {
        float h = 2772f;
        float w = 1272f;
        float sway = 9f * 3f;
        float seedY = 0.37f;
        float speed = 0.55f;
        for (int step = 0; step < 30; step++) {
            long t0 = baseNow + step * 8L;
            long t1 = t0 + 8L;
            float y0 = SkyMotionMath.snowY(seedY, speed, t0, h);
            float y1 = SkyMotionMath.snowY(seedY, speed, t1, h);
            float dy = y1 - y0;
            if (dy < 0f) dy += 1.08f * h;
            check(dy > 0.5f && dy < 4.5f,
                    "snow Y advances smoothly on every 8 ms frame at uptime " + t0 + " (dy=" + dy + ")");

            float x0 = SkyMotionMath.snowX(w * 0.4f, 5, t0, sway);
            float x1 = SkyMotionMath.snowX(w * 0.4f, 5, t1, sway);
            check(Math.abs(x1 - x0) < 0.5f,
                    "snow X sway has no quantization jumps at uptime " + t0);

            float tileWidth = w * 2.1f;
            float fog0 = SkyMotionMath.bandOffset(t0, w, tileWidth, 0.81f, 0.048f);
            float fog1 = SkyMotionMath.bandOffset(t1, w, tileWidth, 0.81f, 0.048f);
            float fogTravel = Math.abs(fog1 - fog0);
            check(Math.min(fogTravel, tileWidth - fogTravel) < 1.0f,
                    "fog moves smoothly across repeat boundaries at uptime " + t0);

            float star0 = SkyMotionMath.starPulse(t0, 4, 0.5f);
            float star1 = SkyMotionMath.starPulse(t1, 4, 0.5f);
            check(Math.abs(star1 - star0) < 0.02f,
                    "star twinkle stays smooth at uptime " + t0);
        }
        // Verify 16 ms frames also advance monotonically without zero-delta plateaus.
        float prev = SkyMotionMath.snowY(seedY, speed, baseNow, h);
        for (int step = 1; step <= 20; step++) {
            float curr = SkyMotionMath.snowY(seedY, speed, baseNow + step * 16L, h);
            float dy = curr - prev;
            if (dy < 0f) dy += 1.08f * h;
            check(dy > 1.5f && dy < 7.5f,
                    "snow Y advances smoothly on 16 ms frames at uptime " + baseNow);
            prev = curr;
        }
    }

    private static void checkFogTexture() {
        int width = SkyCloudTexture.WIDTH;
        int height = SkyCloudTexture.HEIGHT;
        int[] pixels = SkyCloudTexture.fogPixels();
        boolean fadedEdges = true;
        int largestSeamStep = 0;
        int peakAlpha = 0;
        for (int x = 0; x < width; x++) {
            fadedEdges &= pixels[x] == 0 && pixels[(height - 1) * width + x] == 0;
        }
        for (int y = 0; y < height; y++) {
            int row = y * width;
            largestSeamStep = Math.max(largestSeamStep,
                    Math.abs((pixels[row] >>> 24) - (pixels[row + width - 1] >>> 24)));
        }
        for (int pixel : pixels) peakAlpha = Math.max(peakAlpha, pixel >>> 24);
        check(fadedEdges, "fog fades out at the top and bottom of a layer");
        check(largestSeamStep <= 12, "fog layers wrap horizontally without a hard seam");
        check(peakAlpha >= 170, "fog contains visible pockets of denser mist");
    }

    private static void checkGooglePollenParsing() {
        JSONObject inSeasonDay = new JSONObject().put("pollenTypeInfo", new JSONArray()
                .put(new JSONObject().put("code", "GRASS").put("displayName", "Grass")
                        .put("inSeason", true)
                        .put("indexInfo", new JSONObject().put("value", 2).put("category", "Low")))
                .put(new JSONObject().put("code", "TREE").put("displayName", "Tree")
                        .put("inSeason", false)));
        OptionalDataState active = GooglePollenParser.parseResponse(
                new JSONObject().put("dailyInfo", new JSONArray().put(inSeasonDay)),
                1, 51.09, 4.30, "en-BE");
        check(active.available && "Low 2\nGrass".equals(active.value) && active.details != null,
                "in-season Google pollen parses active UPI and preserves details");

        JSONObject offSeasonDay = new JSONObject().put("pollenTypeInfo", new JSONArray()
                .put(new JSONObject().put("code", "GRASS").put("displayName", "Grass"))
                .put(new JSONObject().put("code", "TREE").put("displayName", "Tree"))
                .put(new JSONObject().put("code", "WEED").put("displayName", "Weed")));
        OptionalDataState offSeason = GooglePollenParser.parseResponse(
                new JSONObject().put("dailyInfo", new JSONArray().put(offSeasonDay)),
                1, 51.09, 4.30, "en-BE");
        check(offSeason.available && "Out of season".equals(offSeason.value)
                        && offSeason.details != null && !offSeason.details.optBoolean("_noData", false),
                "out-of-season Google pollen response stays available with details");
        check("Out of season".equals(GooglePollenParser.summarizeDayValue(offSeasonDay)),
                "out-of-season day summary returns Out of season");

        OptionalDataState empty = GooglePollenParser.parseResponse(
                new JSONObject().put("dailyInfo", new JSONArray()),
                1, 51.09, 4.30, "en-BE");
        check(!empty.available && empty.details != null && empty.details.optBoolean("_noData", false),
                "empty dailyInfo still maps to noData");
    }

    private static void checkTileWeatherPhysics() {
        check(TileWeatherPhysics.modeForEffect("snow") == TileWeatherPhysics.MODE_SNOW,
                "snow effect maps to MODE_SNOW");
        check(TileWeatherPhysics.modeForEffect("rain") == TileWeatherPhysics.MODE_RAIN,
                "rain effect maps to MODE_RAIN");
        check(TileWeatherPhysics.modeForEffect("thunder") == TileWeatherPhysics.MODE_THUNDER,
                "thunder effect maps to MODE_THUNDER");
        check(TileWeatherPhysics.modeForEffect("fog") == TileWeatherPhysics.MODE_NONE,
                "fog effect does not trigger tile precipitation");

        SceneSpec lightSnow = new SceneSpec("snow", "snow", true, "Light snow showers");
        SceneSpec heavySnow = new SceneSpec("snow", "snow", true, "Heavy snow");
        SceneSpec drizzle = new SceneSpec("rain", "rain", true, "Light drizzle");
        SceneSpec thunder = new SceneSpec("rain", "thunder", false, "Thunderstorm");
        check(TileWeatherPhysics.intensityForSpec(lightSnow) == 0.72f,
                "light snow uses lighter intensity");
        check(TileWeatherPhysics.intensityForSpec(heavySnow) == 1.30f,
                "heavy snow uses heavier intensity");
        check(TileWeatherPhysics.intensityForSpec(drizzle) == 0.60f,
                "drizzle preserves light rain intensity");
        check(TileWeatherPhysics.intensityForSpec(thunder) == 1.28f,
                "thunder uses storm intensity");

        TileWeatherPhysics.TileState state = new TileWeatherPhysics.TileState();
        check(!TileWeatherPhysics.hasVisibleEffect(state), "fresh tile starts clean");

        // Large dt clamping check: single huge step remains bounded and finite.
        TileWeatherPhysics.stepTile(state, 5.0f, TileWeatherPhysics.MODE_SNOW, 1.0f, 180f, 120f, 20f, 42);
        check(!Float.isNaN(state.snowPresence) && state.snowPresence > 0f && state.snowPresence <= 1f,
                "snow presence stays clamped and valid on large dt");
        for (int b = 0; b < TileWeatherPhysics.SNOW_BINS; b++) {
            check(state.snowBins[b] >= 0f && state.snowBins[b] <= 1f,
                    "snow bin height stays within [0, 1]");
        }

        // Simulate steady snow until side-gliding clump releases and slides off.
        boolean sawSlideLaunch = false;
        boolean sawSlideMove = false;
        for (int step = 0; step < 900; step++) { // ~15 seconds at 60Hz
            if ((step % 12) == 0) {
                TileWeatherPhysics.registerSnowImpact(state, (step % 24) == 0 ? 0.05f : 0.95f, 1.2f);
            }
            TileWeatherPhysics.stepTile(state, 1f / 60f, TileWeatherPhysics.MODE_SNOW, 1.15f, 180f, 110f, 20f, 42);
            for (int i = 0; i < TileWeatherPhysics.MAX_SNOW_SLIDES; i++) {
                if (state.slideActive[i]) {
                    sawSlideLaunch = true;
                    if (state.slideDistDp[i] > 20f) sawSlideMove = true;
                }
            }
        }
        check(sawSlideLaunch && sawSlideMove,
                "snow accumulation on tile edges launches side-gliding snow clumps");
        check(state.snowPresence > 0.85f, "snow presence builds smoothly under continuous snow");

        // Simulate clearing: snow melts away completely.
        for (int step = 0; step < 600; step++) {
            TileWeatherPhysics.stepTile(state, 1f / 60f, TileWeatherPhysics.MODE_NONE, 0f, 180f, 110f, 20f, 42);
        }
        check(!TileWeatherPhysics.hasVisibleEffect(state),
                "snow and slides melt away cleanly after returning to clear sky");

        // Graded exposure: lower tiles still get lighter/patchy snow while top tile has the richest drift.
        TileWeatherPhysics.TileState row1 = new TileWeatherPhysics.TileState();
        TileWeatherPhysics.TileState row3 = new TileWeatherPhysics.TileState();
        for (int step = 0; step < 300; step++) {
            TileWeatherPhysics.stepTile(row1, 1f / 60f, TileWeatherPhysics.MODE_SNOW, 1.0f,
                    180f, 110f, 20f, 77, 0.54f);
            TileWeatherPhysics.stepTile(row3, 1f / 60f, TileWeatherPhysics.MODE_SNOW, 1.0f,
                    180f, 110f, 20f, 77, 0.34f);
        }
        check(TileWeatherPhysics.hasVisibleEffect(row1) && TileWeatherPhysics.hasVisibleEffect(row3),
                "lower rows still receive visible wind-blown snow");
        float sumRow1 = 0f;
        float sumRow3 = 0f;
        for (int b = 0; b < TileWeatherPhysics.SNOW_BINS; b++) {
            sumRow1 += row1.snowBins[b];
            sumRow3 += row3.snowBins[b];
        }
        check(sumRow1 > sumRow3 && sumRow1 / TileWeatherPhysics.SNOW_BINS < 0.70f,
                "row1 snow is richer than row3 while remaining lighter than top-row full drift");

        // Both shoulders can shed snow even when the lower tile collects thin drifts.
        boolean sawLeftSnowFall = false;
        boolean sawRightSnowFall = false;
        float lowerSidePath = TileWeatherPhysics.sidePathDp(110f, 20f);
        for (int step = 0; step < 1200; step++) {
            TileWeatherPhysics.stepTile(row3, 1f / 60f, TileWeatherPhysics.MODE_SNOW, 1.0f,
                    180f, 110f, 20f, 77, 0.34f);
            for (int i = 0; i < TileWeatherPhysics.MAX_SNOW_SLIDES; i++) {
                if (!row3.slideActive[i] || row3.slideDistDp[i] <= lowerSidePath) continue;
                if (row3.slideSide[i] < 0) sawLeftSnowFall = true;
                if (row3.slideSide[i] > 0) sawRightSnowFall = true;
            }
        }
        check(sawLeftSnowFall && sawRightSnowFall,
                "snow falls from both edges of a lower tile");

        // Zero-exposure tiles stay bare until a clump drops onto them from above.
        TileWeatherPhysics.TileState sheltered = new TileWeatherPhysics.TileState();
        for (int step = 0; step < 300; step++) {
            TileWeatherPhysics.stepTile(sheltered, 1f / 60f, TileWeatherPhysics.MODE_SNOW, 1.0f,
                    180f, 110f, 20f, 77, 0f);
        }
        check(!TileWeatherPhysics.hasVisibleEffect(sheltered),
                "zero-exposure tile stays clean until snow drops onto it from above");

        // Dropped snow clump deposits only a localized smaller mound where it landed.
        TileWeatherPhysics.registerDroppedSnowClump(sheltered, 0.06f, 0.9f);
        TileWeatherPhysics.stepTile(sheltered, 1f / 60f, TileWeatherPhysics.MODE_SNOW, 1.0f,
                180f, 110f, 20f, 77, 0f);
        check(sheltered.snowBins[0] > 0f && sheltered.snowBins[1] > 0f && sheltered.snowBins[1] <= 0.68f,
                "dropped snow clump creates a localized mound at landing corner");
        check(sheltered.snowBins[TileWeatherPhysics.SNOW_BINS / 2] == 0f
                        && sheltered.snowBins[TileWeatherPhysics.SNOW_BINS - 1] == 0f,
                "dropped snow clump leaves opposite and center bins bare");

        // Clumps on tall tiles fade partway down the side, as droplets do.
        TileWeatherPhysics.TileState tallSnow = new TileWeatherPhysics.TileState();
        TileWeatherPhysics.seedStatic(tallSnow, TileWeatherPhysics.MODE_SNOW, 1.3f, 123, 1f);
        float maxSnowSlideDist = 0f;
        boolean sawSnowSlideFade = false;
        for (int step = 0; step < 900; step++) {
            TileWeatherPhysics.stepTile(tallSnow, 1f / 60f, TileWeatherPhysics.MODE_SNOW, 1.3f,
                    360f, 620f, 25f, 123);
            for (int i = 0; i < TileWeatherPhysics.MAX_SNOW_SLIDES; i++) {
                if (!tallSnow.slideActive[i]) continue;
                maxSnowSlideDist = Math.max(maxSnowSlideDist, tallSnow.slideDistDp[i]);
                sawSnowSlideFade |= tallSnow.slideAlpha[i] > 0.1f && tallSnow.slideAlpha[i] < 0.9f;
            }
        }
        check(maxSnowSlideDist > 100f && maxSnowSlideDist <= 230f && sawSnowSlideFade,
                "tall tile snow clumps slide and fade within the same distance range as rain");

        // Simulate rain + impacts: wetness, splashes, edge drops, and surface beads appear.
        TileWeatherPhysics.reset(state);
        boolean sawLeftRainFall = false;
        boolean sawRightRainFall = false;
        boolean sawSurfDrop = false;
        boolean repeatedRainEdge = false;
        int previousRainEdge = 0;
        boolean[] edgeWasActive = new boolean[TileWeatherPhysics.MAX_EDGE_DROPS];
        float rainSidePath = TileWeatherPhysics.sidePathDp(140f, 22f);
        for (int step = 0; step < 900; step++) {
            if (step == 5) TileWeatherPhysics.registerRainImpact(state, 0.5f, 1.0f);
            TileWeatherPhysics.stepTile(state, 1f / 60f, TileWeatherPhysics.MODE_RAIN, 1.0f, 340f, 140f, 22f, 99);
            for (int i = 0; i < TileWeatherPhysics.MAX_EDGE_DROPS; i++) {
                boolean active = state.edgeDropActive[i];
                int edge = state.edgeDropSide[i];
                if (active && !edgeWasActive[i]) {
                    repeatedRainEdge |= edge == previousRainEdge;
                    previousRainEdge = edge;
                }
                edgeWasActive[i] = active;
                if (!active || state.edgeDropDistDp[i] <= rainSidePath) continue;
                if (edge < 0) sawLeftRainFall = true;
                if (edge > 0) sawRightRainFall = true;
            }
            for (int i = 0; i < TileWeatherPhysics.MAX_SURFACE_DROPS; i++) {
                if (state.surfDropActive[i]) sawSurfDrop = true;
            }
        }
        check(state.wetness > 0.5f && sawSurfDrop,
                "rain builds tile wetness and glass surface beads");
        check(sawLeftRainFall && sawRightRainFall, "rain falls from both edges of a tile");
        check(repeatedRainEdge, "consecutive drops can take the same edge");

        // Simulate drying: rain clears completely.
        for (int step = 0; step < 600; step++) {
            TileWeatherPhysics.stepTile(state, 1f / 60f, TileWeatherPhysics.MODE_NONE, 0f, 340f, 140f, 22f, 99);
        }
        check(!TileWeatherPhysics.hasVisibleEffect(state),
                "rain wetness and droplets dry cleanly after returning to clear sky");

        // Tall-card check: droplets cap their run distance and stay sparse for readability.
        TileWeatherPhysics.TileState tall = new TileWeatherPhysics.TileState();
        float maxEdgeDist = 0f;
        float maxSurfTravel = 0f;
        float maxSurfV = 0f;
        int maxSurfActive = 0;
        for (int step = 0; step < 480; step++) {
            TileWeatherPhysics.stepTile(tall, 1f / 60f, TileWeatherPhysics.MODE_RAIN, 1.0f, 360f, 620f, 25f, 123);
            int surfActive = 0;
            for (int i = 0; i < TileWeatherPhysics.MAX_EDGE_DROPS; i++) {
                if (tall.edgeDropActive[i] && tall.edgeDropDistDp[i] > maxEdgeDist) {
                    maxEdgeDist = tall.edgeDropDistDp[i];
                }
            }
            for (int i = 0; i < TileWeatherPhysics.MAX_SURFACE_DROPS; i++) {
                if (tall.surfDropActive[i]) {
                    surfActive++;
                    if (tall.surfDropTravelDp[i] > maxSurfTravel) maxSurfTravel = tall.surfDropTravelDp[i];
                    if (tall.surfDropV[i] > maxSurfV) maxSurfV = tall.surfDropV[i];
                }
            }
            if (surfActive > maxSurfActive) maxSurfActive = surfActive;
        }
        check(maxEdgeDist > 40f && maxEdgeDist <= 240f,
                "tall card edge droplets glide gracefully and fade without running full 620dp");
        check(maxSurfActive <= 3 && maxSurfTravel > 20f && maxSurfTravel <= 120f && maxSurfV < 0.72f,
                "tall card surface droplets stay sparse and short-traveling near upper/outer areas");

        // Narrow forecast hour cells (84dp x 115dp) must stagger drops and avoid synchronized 4-drop bursts.
        int rainZeroDrops = 0;
        int rainWithDrops = 0;
        int rainMaxInitial = 0;
        boolean sawStaggeredPhase = false;
        boolean sawEdgeVariation = false;
        float firstHold = Float.NaN;
        float firstEdgeTimer = Float.NaN;
        float firstSurfTimer = Float.NaN;
        for (int idx = 0; idx < 16; idx++) {
            int hourSeed = (idx + 1) * 0x9e3779b9;
            TileWeatherPhysics.TileState hour = new TileWeatherPhysics.TileState();
            TileWeatherPhysics.seedStatic(hour, TileWeatherPhysics.MODE_RAIN, 1.0f,
                    84f, 115f, 11f, hourSeed, 1f);
            int active = 0;
            for (int i = 0; i < TileWeatherPhysics.MAX_SURFACE_DROPS; i++) {
                if (!hour.surfDropActive[i]) continue;
                active++;
                if (Float.isNaN(firstHold)) firstHold = hour.surfDropHold[i];
                if (hour.surfDropHold[i] == 0f || Math.abs(hour.surfDropHold[i] - firstHold) > 0.05f
                        || hour.surfDropTravelDp[i] > 0f) {
                    sawStaggeredPhase = true;
                }
            }
            if (active == 0) rainZeroDrops++;
            else rainWithDrops++;
            rainMaxInitial = Math.max(rainMaxInitial, active);
            if (Float.isNaN(firstEdgeTimer)) firstEdgeTimer = hour.edgeDropTimer;
            if (Float.isNaN(firstSurfTimer)) firstSurfTimer = hour.surfDropTimer;
            if (Math.abs(hour.edgeDropTimer - firstEdgeTimer) > 0.05f
                    || Math.abs(hour.surfDropTimer - firstSurfTimer) > 0.05f) {
                sawEdgeVariation = true;
            }
            check(hour.edgeDropTimer > 0f && hour.surfDropTimer > 0f,
                    "rain seed initializes positive staggered timers so frame 1 does not burst");

            TileWeatherPhysics.TileState heavyHour = new TileWeatherPhysics.TileState();
            TileWeatherPhysics.seedStatic(heavyHour, TileWeatherPhysics.MODE_THUNDER, 1.28f,
                    84f, 115f, 11f, hourSeed ^ 0x12345, 1f);
            int heavyActive = 0;
            for (int i = 0; i < TileWeatherPhysics.MAX_SURFACE_DROPS; i++) {
                if (heavyHour.surfDropActive[i]) heavyActive++;
            }
            check(heavyActive <= 2,
                    "narrow heavy/thunder forecast hour cell seeds at most 2 drops (saw " + heavyActive + ")");
        }
        check(rainMaxInitial <= 1 && rainZeroDrops > 0 && rainWithDrops > 0,
                "narrow moderate-rain hour cells vary naturally between 0 and 1 initial drops");
        check(sawStaggeredPhase && sawEdgeVariation,
                "rain hour cells vary drop hold/travel phase and spawn timers");

        // Snowy forecast hour cells vary initial dusting and slide cooldowns across adjacent hours.
        boolean sawSnowPresenceVariation = false;
        boolean sawSnowCooldownVariation = false;
        float firstPresence = Float.NaN;
        float firstLeftCd = Float.NaN;
        for (int idx = 0; idx < 12; idx++) {
            int hourSeed = (idx + 7) * 0x51ed270b;
            TileWeatherPhysics.TileState snowHour = new TileWeatherPhysics.TileState();
            TileWeatherPhysics.stepTile(snowHour, 1f / 60f, TileWeatherPhysics.MODE_SNOW, 1.0f,
                    84f, 115f, 11f, hourSeed);
            if (Float.isNaN(firstPresence)) firstPresence = snowHour.snowPresence;
            if (Math.abs(snowHour.snowPresence - firstPresence) > 0.02f) {
                sawSnowPresenceVariation = true;
            }
            if (Float.isNaN(firstLeftCd)) firstLeftCd = snowHour.slideCooldownLeft;
            if (Math.abs(snowHour.slideCooldownLeft - firstLeftCd) > 0.25f) {
                sawSnowCooldownVariation = true;
            }
        }
        check(sawSnowPresenceVariation && sawSnowCooldownVariation,
                "snow hour cells stagger initial dusting and edge-slide cooldowns");

        // Tall tile static seed respects sparse cap and outer/upper legibility margins.
        TileWeatherPhysics.TileState tallSeeded = new TileWeatherPhysics.TileState();
        TileWeatherPhysics.seedStatic(tallSeeded, TileWeatherPhysics.MODE_RAIN, 1.28f,
                360f, 620f, 25f, 98765, 1f);
        int tallActive = 0;
        for (int i = 0; i < TileWeatherPhysics.MAX_SURFACE_DROPS; i++) {
            if (!tallSeeded.surfDropActive[i]) continue;
            tallActive++;
            boolean inOuterStrip = tallSeeded.surfDropU[i] <= 0.16f || tallSeeded.surfDropU[i] >= 0.84f;
            boolean inTopStrip = tallSeeded.surfDropV[i] <= 0.18f;
            check(inOuterStrip || inTopStrip,
                    "tall tile seeded rain drop respects outer/upper legibility margins");
        }
        check(tallActive >= 1 && tallActive <= 3,
                "tall tile static seed spawns 1..3 drops within sparse cap");
    }

    private static void checkEnvironmentMetrics() {
        // Google UAQI: higher is cleaner (90 -> ~0.10 severity), EU AQI: higher is worse (90 -> 0.90 severity).
        check(EnvironmentMetrics.aqiGaugeFraction(90, EnvironmentMetrics.AqiScale.UNIVERSAL_AQI) > 0.85f,
                "UAQI 90 fills ~90% of gauge arc");
        check(EnvironmentMetrics.aqiSeverityPosition(90, EnvironmentMetrics.AqiScale.UNIVERSAL_AQI) < 0.15f,
                "UAQI 90 maps near the clean/green left end of spectrum");
        check(EnvironmentMetrics.aqiSeverityPosition(20, EnvironmentMetrics.AqiScale.UNIVERSAL_AQI) > 0.75f,
                "UAQI 20 maps toward the poor right end of spectrum");

        check(EnvironmentMetrics.aqiGaugeFraction(90, EnvironmentMetrics.AqiScale.EUROPEAN_AQI) > 0.85f,
                "EU AQI 90 fills ~90% of gauge arc");
        check(EnvironmentMetrics.aqiSeverityPosition(10, EnvironmentMetrics.AqiScale.EUROPEAN_AQI) < 0.15f,
                "EU AQI 10 maps near the clean/green left end of spectrum");
        check(EnvironmentMetrics.aqiSeverityPosition(90, EnvironmentMetrics.AqiScale.EUROPEAN_AQI) > 0.85f,
                "EU AQI 90 maps toward the poor right end of spectrum");

        check(EnvironmentMetrics.aqiGaugeFraction(25, EnvironmentMetrics.AqiScale.US_AQI) > 0.06f
                && EnvironmentMetrics.aqiGaugeFraction(25, EnvironmentMetrics.AqiScale.US_AQI) < 0.20f,
                "US AQI 25 stays in low gauge zone");
        check(EnvironmentMetrics.aqiSeverityPosition(150, EnvironmentMetrics.AqiScale.US_AQI) > 0.55f
                && EnvironmentMetrics.aqiSeverityPosition(300, EnvironmentMetrics.AqiScale.US_AQI) == 1.0f,
                "US AQI 150..300 progresses monotonically to 1.0");
        check(EnvironmentMetrics.aqiGaugeFraction(Double.NaN, EnvironmentMetrics.AqiScale.US_AQI) == 0f,
                "NaN AQI score safely returns 0 gauge fraction");

        // Pollutants normalization across units
        float pm25 = EnvironmentMetrics.pollutantNormalizedLevel("pm2_5", 15.0, "µg/m³");
        float pm10 = EnvironmentMetrics.pollutantNormalizedLevel("PM10", 75.0, "µg/m³");
        float o3Ug = EnvironmentMetrics.pollutantNormalizedLevel("o3", 120.0, "µg/m³");
        float o3Ppb = EnvironmentMetrics.pollutantNormalizedLevel("Ozone", 60.0, "ppb");
        float no2 = EnvironmentMetrics.pollutantNormalizedLevel("NO2", 40.0, "µg/m³");
        float so2 = EnvironmentMetrics.pollutantNormalizedLevel("so2", 25.0, "µg/m³");
        float coPpm = EnvironmentMetrics.pollutantNormalizedLevel("CO", 4.5, "ppm");
        float coUg = EnvironmentMetrics.pollutantNormalizedLevel("Carbon monoxide", 5000.0, "µg/m³");
        check(Math.abs(pm25 - 0.20f) < 0.01f && EnvironmentMetrics.pollutantSeverityTier(pm25) == 0,
                "PM2.5 15 µg/m³ normalizes to 0.20 (tier 0)");
        check(Math.abs(pm10 - 0.50f) < 0.01f && EnvironmentMetrics.pollutantSeverityTier(pm10) == 2,
                "PM10 75 µg/m³ normalizes to 0.50 (tier 2)");
        check(Math.abs(o3Ug - 0.50f) < 0.01f && Math.abs(o3Ppb - 0.50f) < 0.01f,
                "O3 respects both µg/m³ and ppb reference ceilings");
        check(Math.abs(no2 - 0.20f) < 0.01f && Math.abs(so2 - 0.10f) < 0.01f,
                "NO2 and SO2 normalize cleanly");
        check(Math.abs(coPpm - 0.50f) < 0.01f && Math.abs(coUg - 0.50f) < 0.01f,
                "CO respects ppm and µg/m³ reference ceilings");
        check(EnvironmentMetrics.pollutantNormalizedLevel("unknown_gas", 10.0, "ppb") == -1f,
                "unknown pollutant returns -1f sentinel");

        // Open-Meteo pollen tiers and log-smoothed fraction
        check("No data".equals(EnvironmentMetrics.openMeteoPollenCategoryKey(Double.NaN))
                && "Pollen: None".equals(EnvironmentMetrics.openMeteoPollenCategoryKey(0.0))
                && "Pollen: Low".equals(EnvironmentMetrics.openMeteoPollenCategoryKey(5.0))
                && "Pollen: Moderate".equals(EnvironmentMetrics.openMeteoPollenCategoryKey(30.0))
                && "Pollen: High".equals(EnvironmentMetrics.openMeteoPollenCategoryKey(100.0))
                && "Pollen: Very high".equals(EnvironmentMetrics.openMeteoPollenCategoryKey(220.0)),
                "Open-Meteo pollen categories map across all severity thresholds");
        check(EnvironmentMetrics.openMeteoPollenFraction(0.0) == 0.05f
                && EnvironmentMetrics.openMeteoPollenFraction(30.0)
                        > EnvironmentMetrics.openMeteoPollenFraction(5.0)
                && EnvironmentMetrics.openMeteoPollenFraction(220.0) == 1.0f,
                "Open-Meteo pollen log-fraction scales monotonically and clamps at 1.0");

        // Google UPI fraction
        check(EnvironmentMetrics.pollenUpiFraction(-1) == 0f
                && EnvironmentMetrics.pollenUpiFraction(0) == 0.06f
                && Math.abs(EnvironmentMetrics.pollenUpiFraction(3) - 0.6f) < 0.001f
                && EnvironmentMetrics.pollenUpiFraction(5) == 1.0f,
                "Google UPI fractions scale cleanly from 0 to 5");
    }

    private static void checkStarAttenuation() {
        check(SkyMotionMath.starHorizonFade(0.20f) == 1.0f,
                "upper-sky stars keep full brightness above the horizon haze");
        float lower = SkyMotionMath.starHorizonFade(0.72f);
        check(lower > 0.22f && lower < 0.90f,
                "lower-sky stars fade smoothly toward the horizon (" + lower + ")");
        check(SkyMotionMath.starHorizonFade(0.95f) == 0f,
                "stars disappear cleanly near the bottom horizon");

        float w = 1272f;
        float h = 2772f;
        check(SkyMotionMath.starMoonFade(w * 0.955f, h * 0.090f, w, h) == 0f,
                "stars are suppressed directly over the moon disc");
        float glare = SkyMotionMath.starMoonFade(w * 0.82f, h * 0.12f, w, h);
        check(glare > 0f && glare < 1f,
                "stars fade gradually across the moon glare halo (" + glare + ")");
        check(SkyMotionMath.starMoonFade(w * 0.30f, h * 0.25f, w, h) == 1.0f,
                "stars far from the moon keep full brightness");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }
}
