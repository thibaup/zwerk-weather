package com.zwerk.weather;

import android.content.Context;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/** Translates static forecast UI labels while keeping English as a safe fallback. */
final class UiTranslations {
    static final String MAP_THEME_LIGHT_KEY = "Map theme: Light";
    private static final ConcurrentHashMap<String, JSONObject> CACHE = new ConcurrentHashMap<>();

    private UiTranslations() { }

    static String text(Context context, String english) {
        if (english == null || english.isEmpty()) return english;
        String fallback = englishLabel(english);
        if (context == null) return fallback;
        String tag = catalogTag(AppLocaleManager.activeLocale(context));
        if ("en".equals(tag)) return fallback;
        JSONObject catalog = CACHE.get(tag);
        if (catalog == null) {
            JSONObject loaded = load(context, tag);
            JSONObject existing = CACHE.putIfAbsent(tag, loaded);
            catalog = existing != null ? existing : loaded;
        }
        String translated = catalog.optString(english, "");
        if (!translated.isEmpty()) return translated;
        if (!fallback.equals(english)) return fallback;
        return UiResourceFallback.text(context, english);
    }

    private static String englishLabel(String key) {
        if (MAP_THEME_LIGHT_KEY.equals(key)) return "Light";
        String pollenPrefix = "Pollen: ";
        return key.startsWith(pollenPrefix) ? key.substring(pollenPrefix.length()) : key;
    }

    private static String catalogTag(Locale locale) {
        if (locale == null) return "en";
        String language = locale.getLanguage();
        if ("pt".equals(language)) {
            return "BR".equalsIgnoreCase(locale.getCountry()) ? "pt-BR" : "pt-PT";
        }
        if ("no".equals(language)) return "nb";
        return language;
    }

    private static JSONObject load(Context context, String tag) {
        try (InputStream stream = context.getAssets().open("ui_" + tag + ".json");
             ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = stream.read(buffer)) != -1) bytes.write(buffer, 0, count);
            return new JSONObject(bytes.toString(StandardCharsets.UTF_8.name()));
        } catch (Exception ignored) {
            // The English label remains usable if a catalog is absent or malformed.
            return new JSONObject();
        }
    }
}
