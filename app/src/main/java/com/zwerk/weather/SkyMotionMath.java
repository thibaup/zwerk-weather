package com.zwerk.weather;

/**
 * Double-precision animation math so long device uptimes never quantize particle motion
 * through 32-bit float timestamps.
 */
final class SkyMotionMath {
    private SkyMotionMath() { }

    static float random01(int x, int y, int seed) {
        int value = x * 0x1f123bb5 ^ y * 0x5f356495 ^ seed * 0x6c8e9cf5;
        value ^= value >>> 16;
        value *= 0x7feb352d;
        value ^= value >>> 15;
        value *= 0x846ca68b;
        value ^= value >>> 16;
        return (value & 0x00ffffff) / 16777216f;
    }

    static double positiveModulo(double value, double modulus) {
        double result = value % modulus;
        return result < 0.0 ? result + modulus : result;
    }

    static float snowX(float baseX, int index, long now, float swayAmp) {
        double seconds = now / 1000.0;
        double phase = positiveModulo(seconds * 0.7 + index, Math.PI * 2.0);
        return baseX + (float) Math.sin(phase) * swayAmp;
    }

    static float snowY(float seedY, float speed, long now, float h) {
        double seconds = now / 1000.0;
        double cycle = positiveModulo(seedY + seconds * speed * 0.17, 1.08);
        return (float) (cycle * h - h * 0.04);
    }

    static float bandOffset(long now, float width, float tileWidth, float phase, float speed) {
        double seconds = now / 1000.0;
        double swell = seconds * 0.13 + phase * Math.PI * 2.0;
        double drift = width * (seconds * speed + Math.sin(swell * 0.59) * 0.037);
        return (float) positiveModulo(phase * tileWidth + drift, tileWidth);
    }

    static float starPulse(long now, int index, float randomRate) {
        double starPhase = positiveModulo(
                now * (0.0006 + randomRate * 0.0007) + index * 2.39, Math.PI * 2.0);
        return 0.54f + 0.46f * (float) Math.sin(starPhase);
    }

    static float starHorizonFade(float normalizedY) {
        if (normalizedY <= 0.54f) return 1.0f;
        if (normalizedY >= 0.93f) return 0f;
        if (normalizedY <= 0.88f) {
            float t = (normalizedY - 0.54f) / (0.88f - 0.54f);
            float easeOut = 1f - t * t * (3f - 2f * t);
            return 0.22f + 0.78f * easeOut;
        }
        float t = (normalizedY - 0.88f) / (0.93f - 0.88f);
        return 0.22f * (1f - t * t * (3f - 2f * t));
    }

    static float starMoonFade(float x, float y, float width, float height) {
        float scale = Math.max(1f, width);
        float dx = x - width * 0.955f;
        float dy = y - height * 0.090f;
        float dist = (float) Math.hypot(dx, dy) / scale;
        if (dist <= 0.095f) return 0f;
        if (dist >= 0.21f) return 1f;
        float t = (dist - 0.095f) / (0.21f - 0.095f);
        return t * t * (3f - 2f * t);
    }
}
