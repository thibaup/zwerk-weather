package com.zwerk.weather;

import java.util.Locale;

/** Pure-Java scaling and normalization math for Air Quality and Pollen detail visualizations. */
final class EnvironmentMetrics {
    enum AqiScale {
        UNIVERSAL_AQI,
        EUROPEAN_AQI,
        US_AQI
    }

    private EnvironmentMetrics() { }

    static float aqiGaugeFraction(double value, AqiScale scale) {
        if (!Double.isFinite(value) || value < 0d || scale == null) return 0f;
        switch (scale) {
            case UNIVERSAL_AQI:
            case EUROPEAN_AQI:
                return clamp((float) (value / 100.0), 0.06f, 1.0f);
            case US_AQI:
                if (value <= 50.0) {
                    return lerp(0.06f, 0.22f, (float) (value / 50.0));
                }
                if (value <= 100.0) {
                    return lerp(0.22f, 0.44f, (float) ((value - 50.0) / 50.0));
                }
                if (value <= 150.0) {
                    return lerp(0.44f, 0.64f, (float) ((value - 100.0) / 50.0));
                }
                if (value <= 200.0) {
                    return lerp(0.64f, 0.80f, (float) ((value - 150.0) / 50.0));
                }
                return lerp(0.80f, 1.0f, clamp01((float) ((value - 200.0) / 100.0)));
            default:
                return 0f;
        }
    }

    /** Normalized severity on [0, 1] where 0 = cleanest (green) and 1 = worst (purple/red). */
    static float aqiSeverityPosition(double value, AqiScale scale) {
        if (!Double.isFinite(value) || scale == null) return 0f;
        switch (scale) {
            case UNIVERSAL_AQI:
                return clamp01((float) ((100.0 - value) / 100.0));
            case EUROPEAN_AQI:
                return clamp01((float) (value / 100.0));
            case US_AQI:
                if (value <= 0.0) return 0f;
                if (value <= 50.0) {
                    return lerp(0.0f, 0.20f, (float) (value / 50.0));
                }
                if (value <= 100.0) {
                    return lerp(0.20f, 0.40f, (float) ((value - 50.0) / 50.0));
                }
                if (value <= 150.0) {
                    return lerp(0.40f, 0.60f, (float) ((value - 100.0) / 50.0));
                }
                if (value <= 200.0) {
                    return lerp(0.60f, 0.80f, (float) ((value - 150.0) / 50.0));
                }
                return lerp(0.80f, 1.0f, clamp01((float) ((value - 200.0) / 100.0)));
            default:
                return 0f;
        }
    }

    /** Normalized pollutant level in [0, 1], or -1f when the pollutant/unit pair is unknown. */
    static float pollutantNormalizedLevel(String codeOrLabel, double value, String unit) {
        if (!Double.isFinite(value) || value < 0d || codeOrLabel == null) return -1f;
        String key = codeOrLabel.trim().toLowerCase(Locale.ROOT)
                .replace('-', '_')
                .replace(' ', '_');
        String normalizedUnit = unit == null ? "" : unit.trim().toLowerCase(Locale.ROOT);
        boolean isPpb = normalizedUnit.contains("ppb")
                || normalizedUnit.contains("parts_per_billion")
                || normalizedUnit.contains("parts per billion");
        boolean isPpm = normalizedUnit.contains("ppm")
                || normalizedUnit.contains("parts_per_million")
                || normalizedUnit.contains("parts per million");
        boolean isMgM3 = normalizedUnit.contains("mg/m")
                || normalizedUnit.contains("milligrams_per_cubic_meter")
                || normalizedUnit.contains("milligrams per cubic meter");

        double ceiling;
        if (key.equals("pm2_5") || key.equals("pm2.5") || key.equals("pm25")) {
            ceiling = 75.0;
        } else if (key.equals("pm10")) {
            ceiling = 150.0;
        } else if (key.equals("o3") || key.equals("ozone")) {
            ceiling = isPpb ? 120.0 : 240.0;
        } else if (key.equals("no2") || key.equals("nitrogen_dioxide")) {
            ceiling = isPpb ? 100.0 : 200.0;
        } else if (key.equals("so2") || key.equals("sulphur_dioxide") || key.equals("sulfur_dioxide")) {
            ceiling = isPpb ? 100.0 : 250.0;
        } else if (key.equals("co") || key.equals("carbon_monoxide")) {
            if (isPpm) ceiling = 9.0;
            else if (isMgM3) ceiling = 10.0;
            else if (isPpb) ceiling = 9000.0;
            else ceiling = 10000.0;
        } else {
            return -1f;
        }
        return clamp01((float) (value / ceiling));
    }

    static int pollutantSeverityTier(float normalizedLevel) {
        if (!Float.isFinite(normalizedLevel) || normalizedLevel < 0f) return -1;
        if (normalizedLevel <= 0.25f) return 0;
        if (normalizedLevel <= 0.48f) return 1;
        if (normalizedLevel <= 0.70f) return 2;
        if (normalizedLevel <= 0.90f) return 3;
        return 4;
    }

    static int openMeteoPollenTier(double grainsPerCubicMeter) {
        if (!Double.isFinite(grainsPerCubicMeter) || grainsPerCubicMeter < 0d) return -1;
        if (grainsPerCubicMeter == 0d) return 0;
        if (grainsPerCubicMeter <= 10d) return 1;
        if (grainsPerCubicMeter <= 50d) return 2;
        if (grainsPerCubicMeter <= 150d) return 3;
        return 4;
    }

    static String openMeteoPollenCategoryKey(double grainsPerCubicMeter) {
        switch (openMeteoPollenTier(grainsPerCubicMeter)) {
            case 0: return "Pollen: None";
            case 1: return "Pollen: Low";
            case 2: return "Pollen: Moderate";
            case 3: return "Pollen: High";
            case 4: return "Pollen: Very high";
            default: return "No data";
        }
    }

    static float openMeteoPollenFraction(double grainsPerCubicMeter) {
        if (!Double.isFinite(grainsPerCubicMeter) || grainsPerCubicMeter < 0d) return 0f;
        if (grainsPerCubicMeter == 0d) return 0.05f;
        return clamp01((float) (Math.log1p(grainsPerCubicMeter) / Math.log1p(200.0)));
    }

    static float pollenUpiFraction(int upi) {
        if (upi < 0) return 0f;
        if (upi == 0) return 0.06f;
        return clamp01(upi / 5.0f);
    }

    private static float clamp01(float value) {
        return clamp(value, 0f, 1f);
    }

    private static float clamp(float value, float min, float max) {
        if (!Float.isFinite(value)) return min;
        return Math.max(min, Math.min(max, value));
    }

    private static float lerp(float start, float end, float t) {
        float clamped = clamp01(t);
        return start + (end - start) * clamped;
    }
}
