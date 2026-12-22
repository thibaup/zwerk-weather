package com.zwerk.weather;

import android.content.Intent;
import android.os.Build;
import android.util.Log;

/**
 * Chooses the best backdrop blur a device supports.
 *
 * <ul>
 *   <li>OEM: compositor blur on supported ColorOS/OxygenOS builds.</li>
 *   <li>Effect: {@code RenderEffect} on Android 12 and newer.</li>
 *   <li>Layers: {@link LayerBlur} on Android 10 and 11, also entirely on the GPU.</li>
 *   <li>Software: {@link SoftwareBlur} on Android 9 or when the GPU paths fail.</li>
 * </ul>
 *
 * Debug builds can force a lower tier: {@code am start ... --es blurTier effect|layers|software}.
 */
final class BlurTier {
    private static final String EXTRA_TIER = "blurTier";
    private static final String EXTRA_SCENE = "demoScene";
    private static final int OEM = 3;
    private static final int EFFECT = 2;
    private static final int LAYERS = 1;
    private static final int SOFTWARE = 0;
    private static int ceiling = OEM;
    private static String demoScene;

    private BlurTier() { }

    static boolean oem() {
        return Build.VERSION.SDK_INT >= 31 && ceiling >= OEM;
    }

    static boolean effect() {
        return Build.VERSION.SDK_INT >= 31 && ceiling >= EFFECT;
    }

    static boolean layers() {
        return Build.VERSION.SDK_INT >= 29 && ceiling >= LAYERS;
    }

    /** Matches how Android converts a {@code RenderEffect} blur radius into a Gaussian sigma. */
    static float sigmaForRadius(float radius) {
        return radius > 0f ? 0.57735f * radius + 0.5f : 0f;
    }

    static void readDebugOverrides(Intent intent) {
        if (!BuildConfig.DEBUG || intent == null) return;
        String tier = intent.getStringExtra(EXTRA_TIER);
        ceiling = "software".equals(tier) ? SOFTWARE : "layers".equals(tier) ? LAYERS
                : "effect".equals(tier) ? EFFECT : OEM;
        demoScene = intent.getStringExtra(EXTRA_SCENE);
        if (ceiling != OEM || demoScene != null) {
            Log.d("ZwerkWeather", "debug overrides: blurTier=" + tier + " demoScene=" + demoScene);
        }
    }

    /** Replaces the live scene in debug builds, for example {@code snow} or {@code thunder-night}. */
    static SceneSpec demoScene(SceneSpec live) {
        if (!BuildConfig.DEBUG || demoScene == null) return live;
        boolean daytime = !demoScene.endsWith("-night");
        String effect = daytime ? demoScene : demoScene.substring(0, demoScene.length() - 6);
        return SkySceneView.sceneForKey("clear".equals(effect) ? (daytime ? "day" : "night") : effect,
                daytime);
    }
}
