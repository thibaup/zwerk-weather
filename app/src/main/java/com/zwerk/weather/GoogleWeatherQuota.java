package com.zwerk.weather;

import android.content.Context;
import android.content.SharedPreferences;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Shared fallback and per-key cooldown decisions for provider quota exhaustion. */
final class GoogleWeatherQuota {
    private static final String PREFS = "google_weather_server_limits_v1";
    private static final String KEY_PREFIX = "retry_at_";
    private static final String TRACKED_KEYS_PREF = "tracked_limit_keys";
    private static final long DEFAULT_COOLDOWN_MS = 5 * 60 * 1000L;
    private static final Object LOCK = new Object();

    private GoogleWeatherQuota() { }

    static boolean shouldUseFallback(Context context, String googleKey) {
        if (context == null) return false;

        ApiRequestBudgetManager.Usage usage = ApiRequestBudgetManager.usage(
                context, ApiRequestBudgetManager.Category.WEATHER);
        if ((usage.limits.daily > 0 && usage.today >= usage.limits.daily)
                || (usage.limits.monthly > 0 && usage.month >= usage.limits.monthly)) {
            return true;
        }

        return isServerCoolingDown(context, googleKey);
    }

    static boolean hasAnyAvailableGoogleKey(
            Context context, ApiRequestBudgetManager.Category category) {
        if (context == null) return false;
        java.util.List<ApiKeyPool.KeyEntry> candidates =
                ApiKeyPool.orderedCandidates(context, ApiKeyPool.Provider.GOOGLE);
        for (ApiKeyPool.KeyEntry entry : candidates) {
            if (!isServerCoolingDown(context, entry.value)
                    && ApiRequestBudgetManager.hasCapacityForKey(context, category, entry.value)) {
                return true;
            }
        }
        return false;
    }

    static boolean isServerCoolingDown(Context context, String googleKey) {
        return isServerCoolingDownAnyProvider(context, "", googleKey);
    }

    static boolean isServerCoolingDownAnyProvider(
            Context context, String providerPrefix, String apiKey) {
        String prefKey = preferenceKey(providerPrefix, apiKey);
        if (context == null || prefKey == null) return false;
        long now = System.currentTimeMillis();
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        synchronized (LOCK) {
            long retryAt = prefs.getLong(prefKey, 0L);
            if (retryAt > now) return true;
            if (retryAt != 0L) prefs.edit().remove(prefKey).apply();
        }
        return false;
    }

    static boolean isServerQuotaError(int statusCode, String reason) {
        if (statusCode == 429) return true;
        if (reason == null) return false;
        String normalized = normalizeReason(reason);
        switch (normalized) {
            case "RESOURCEEXHAUSTED":
            case "RATELIMITEXCEEDED":
            case "QUOTAEXCEEDED":
            case "DAILYLIMITEXCEEDED":
            case "USERRATELIMITEXCEEDED":
                return true;
            default:
                return false;
        }
    }

    static boolean isOpenWeatherQuotaError(int statusCode, String body) {
        if (statusCode == 429) return true;
        if (body == null || body.trim().isEmpty()) return false;
        String lower = body.toLowerCase(Locale.ROOT);
        return lower.contains("too many requests")
                || lower.contains("limit")
                || lower.contains("quota")
                || lower.contains("exceeded");
    }

    static void recordServerLimit(Context context, String googleKey, String retryAfter) {
        recordServerLimitForProvider(context, "", googleKey, retryAfter);
    }

    static void recordServerLimitForProvider(
            Context context, String providerPrefix, String apiKey, String retryAfter) {
        String prefKey = preferenceKey(providerPrefix, apiKey);
        if (context == null || prefKey == null) return;

        long now = System.currentTimeMillis();
        long retryAt = parseRetryAfter(retryAfter, now);
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        synchronized (LOCK) {
            long existing = prefs.getLong(prefKey, 0L);
            if (retryAt > existing) {
                SharedPreferences.Editor editor = prefs.edit().putLong(prefKey, retryAt);
                appendTrackedPrefKey(prefs, editor, prefKey);
                editor.commit();
            }
        }
    }

    static void clearServerLimits(Context context) {
        if (context == null) return;
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        synchronized (LOCK) {
            String tracked = prefs.getString(TRACKED_KEYS_PREF, "");
            if (tracked == null || tracked.isEmpty()) return;
            SharedPreferences.Editor editor = prefs.edit();
            for (String prefKey : tracked.split(",")) {
                if (!prefKey.isEmpty()) editor.remove(prefKey);
            }
            editor.remove(TRACKED_KEYS_PREF).apply();
        }
    }

    private static void appendTrackedPrefKey(
            SharedPreferences prefs, SharedPreferences.Editor editor, String prefKey) {
        String existing = prefs.getString(TRACKED_KEYS_PREF, "");
        if (existing == null || existing.isEmpty()) {
            editor.putString(TRACKED_KEYS_PREF, prefKey);
            return;
        }
        for (String item : existing.split(",")) {
            if (prefKey.equals(item)) return;
        }
        if (existing.length() < 4096) {
            editor.putString(TRACKED_KEYS_PREF, existing + "," + prefKey);
        }
    }

    private static long parseRetryAfter(String value, long now) {
        if (value != null) {
            String trimmed = value.trim();
            if (!trimmed.isEmpty()) {
                try {
                    long seconds = Long.parseLong(trimmed);
                    if (seconds >= 0) return addDuration(now, seconds);
                } catch (NumberFormatException ignored) {
                    // Retry-After may instead contain an HTTP date.
                }
                try {
                    long date = ZonedDateTime.parse(trimmed, DateTimeFormatter.RFC_1123_DATE_TIME)
                            .toInstant().toEpochMilli();
                    return Math.max(now, date);
                } catch (RuntimeException ignored) {
                    // Use the conservative fallback for absent or malformed headers.
                }
            }
        }
        return now + DEFAULT_COOLDOWN_MS;
    }

    private static long addDuration(long now, long seconds) {
        if (seconds > (Long.MAX_VALUE - now) / 1000L) return Long.MAX_VALUE;
        return now + seconds * 1000L;
    }

    private static String normalizeReason(String reason) {
        StringBuilder normalized = new StringBuilder(reason.length());
        for (int i = 0; i < reason.length(); i++) {
            char c = reason.charAt(i);
            if (Character.isLetterOrDigit(c)) normalized.append(Character.toUpperCase(c));
        }
        return normalized.toString();
    }

    private static String preferenceKey(String providerPrefix, String apiKey) {
        if (apiKey == null || apiKey.trim().isEmpty()) return null;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(apiKey.trim().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) hex.append(String.format(Locale.ROOT, "%02x", b & 0xff));
            String prefix = providerPrefix == null || providerPrefix.trim().isEmpty()
                    ? KEY_PREFIX
                    : KEY_PREFIX + providerPrefix.trim() + "_";
            return prefix + hex;
        } catch (Exception impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    static final class LimitException extends Exception {
        LimitException(String message) {
            super(message);
        }
    }
}
