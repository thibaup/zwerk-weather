package com.zwerk.weather;

import android.content.Context;
import android.content.SharedPreferences;

final class OpenMeteoConfig {
    static final String GOOGLE = "google";
    static final String OPEN_METEO = "open_meteo";
    static final String OPEN_WEATHER = "open_weather";
    // Invalidate pre-conversion amounts in the minute cache and compact widget snapshots.
    static final String OPEN_WEATHER_RAIN_SCOPE = OPEN_WEATHER + ":rain-v2";
    static final String PREF_PROVIDER = "weather_provider";
    static final String PREF_PRECIPITATION_PROVIDER = "precipitation_provider";
    static final String PREF_MODEL = "open_meteo_model";
    private static final String PREF_PROVIDER_DEFAULT_MIGRATED =
            "weather_provider_default_migrated_v1";
    private static final String PREF_GLOBAL_DEFAULT_RESTORED =
            "weather_provider_global_default_restored_v2";
    private static final String PREFS = "WEATHER_UI";

    static final String[] MODEL_IDS = {
            "auto", "ecmwf_ifs", "dwd_icon_seamless", "ncep_gfs_seamless",
            "meteofrance_seamless", "ukmo_seamless", "knmi_seamless",
            "dmi_seamless", "jma_seamless", "gem_seamless"
    };
    static final String[] MODEL_LABELS = {
            "Best Match", "ECMWF IFS", "DWD ICON", "NOAA GFS / HRRR",
            "Météo-France", "UK Met Office", "KNMI", "DMI", "JMA", "GEM Canada"
    };

    private OpenMeteoConfig() { }

    static String normalizeProvider(String raw, String fallback) {
        if (OPEN_METEO.equals(raw)) return OPEN_METEO;
        if (OPEN_WEATHER.equals(raw)) return OPEN_WEATHER;
        if (GOOGLE.equals(raw)) return GOOGLE;
        return fallback;
    }

    static String provider(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        // Retire the temporary Open-Meteo migration; Rain has its own provider preference.
        if (prefs.getBoolean(PREF_PROVIDER_DEFAULT_MIGRATED, false)
                && !prefs.getBoolean(PREF_GLOBAL_DEFAULT_RESTORED, false)) {
            prefs.edit()
                    .putString(PREF_PROVIDER, GOOGLE)
                    .putBoolean(PREF_GLOBAL_DEFAULT_RESTORED, true)
                    .remove(PREF_PROVIDER_DEFAULT_MIGRATED)
                    .apply();
        }
        return normalizeProvider(prefs.getString(PREF_PROVIDER, GOOGLE), GOOGLE);
    }

    static boolean isGoogle(Context context) {
        return GOOGLE.equals(provider(context));
    }

    static boolean isOpenMeteo(Context context) {
        return OPEN_METEO.equals(provider(context));
    }

    static boolean isOpenWeather(Context context) {
        return OPEN_WEATHER.equals(provider(context));
    }

    static void setProvider(Context context, String provider) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(PREF_PROVIDER, normalizeProvider(provider, GOOGLE))
                .putBoolean(PREF_GLOBAL_DEFAULT_RESTORED, true)
                .remove(PREF_PROVIDER_DEFAULT_MIGRATED)
                .apply();
    }

    static String precipitationProvider(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return normalizeProvider(prefs.getString(PREF_PRECIPITATION_PROVIDER, OPEN_METEO), OPEN_METEO);
    }

    static boolean isPrecipitationGoogle(Context context) {
        return GOOGLE.equals(precipitationProvider(context));
    }

    static boolean isPrecipitationOpenMeteo(Context context) {
        return OPEN_METEO.equals(precipitationProvider(context));
    }

    static boolean isPrecipitationOpenWeather(Context context) {
        return OPEN_WEATHER.equals(precipitationProvider(context));
    }

    static void setPrecipitationProvider(Context context, String provider) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(PREF_PRECIPITATION_PROVIDER, normalizeProvider(provider, OPEN_METEO))
                .apply();
    }

    static void selectKeyFreeProvider(Context context, boolean rainOnly) {
        if (rainOnly) setPrecipitationProvider(context, OPEN_METEO);
        else setProvider(context, OPEN_METEO);
    }

    static String providerLabel(String provider) {
        if (OPEN_METEO.equals(provider)) return "Open-Meteo";
        if (OPEN_WEATHER.equals(provider)) return "OpenWeather 4.0";
        return "Google Weather";
    }

    static String model(Context context) {
        return normalizeModel(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(PREF_MODEL, "auto"));
    }

    static String normalizeModel(String model) {
        for (String supported : MODEL_IDS) {
            if (supported.equals(model)) return supported;
        }
        return "auto";
    }

    static String modelLabel(String model) {
        String normalized = normalizeModel(model);
        for (int i = 0; i < MODEL_IDS.length; i++) {
            if (MODEL_IDS[i].equals(normalized)) return MODEL_LABELS[i];
        }
        return MODEL_LABELS[0];
    }

    static void setModel(Context context, String model) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(PREF_MODEL, normalizeModel(model)).apply();
    }

    static String cacheScope(Context context) {
        if (isOpenWeather(context)) return OPEN_WEATHER;
        return isOpenMeteo(context) ? OPEN_METEO + ":" + model(context) : GOOGLE;
    }

    static String precipitationCacheScope(Context context) {
        if (isPrecipitationOpenWeather(context)) return OPEN_WEATHER_RAIN_SCOPE;
        if (!isPrecipitationOpenMeteo(context)) return GOOGLE;
        String chosen = model(context);
        // The Rain default can change independently of the general forecast.
        // Retire old automatic-model data in both the page and widget caches.
        return OPEN_METEO + ":" + chosen + ("auto".equals(chosen) ? ":rain-v3" : "");
    }

    static String readCustomerKey(Context context) {
        return ApiKeyPool.activeKeyValue(context, ApiKeyPool.Provider.OPEN_METEO);
    }

    static boolean hasCustomerKey(Context context) {
        return !readCustomerKey(context).isEmpty();
    }

    static void writeCustomerKey(Context context, String key) throws java.io.IOException {
        ApiKeyPool.replaceSingleKey(context, ApiKeyPool.Provider.OPEN_METEO, key);
    }
}
