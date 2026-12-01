package com.zwerk.weather;

import android.content.Context;
import android.content.SharedPreferences;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;

/** Local request counter and per-key safety caps for OpenWeather One Call 4.0. */
final class OpenWeatherRequestBudgetManager {
    private static final String PREFS = "openweather_request_budgets_v1";
    private static final String KEY_DAY = "day_utc";
    private static final String KEY_MONTH = "month_utc";
    private static final String KEY_DAILY_LIMIT = "daily_limit";
    private static final String KEY_MONTHLY_LIMIT = "monthly_limit";
    private static final String KEY_TODAY = "today_total";
    private static final String KEY_THIS_MONTH = "month_total";
    private static final String TRACKED_KEY_IDS = "tracked_key_ids";
    static final int DEFAULT_DAILY_LIMIT = 950;
    static final int DEFAULT_MONTHLY_LIMIT = 28_500;
    private static final Object LOCK = new Object();

    static final class Usage {
        final int today;
        final int month;
        final int dailyLimit;
        final int monthlyLimit;

        Usage(int today, int month, int dailyLimit, int monthlyLimit) {
            this.today = today;
            this.month = month;
            this.dailyLimit = dailyLimit;
            this.monthlyLimit = monthlyLimit;
        }
    }

    static final class Decision {
        final boolean allowed;
        final String message;

        Decision(boolean allowed, String message) {
            this.allowed = allowed;
            this.message = message;
        }
    }

    private OpenWeatherRequestBudgetManager() { }

    static Usage usage(Context context) {
        synchronized (LOCK) {
            SharedPreferences prefs = prefs(context);
            rollIfNeeded(prefs);
            return new Usage(
                    prefs.getInt(KEY_TODAY, 0),
                    prefs.getInt(KEY_THIS_MONTH, 0),
                    dailyLimit(prefs),
                    monthlyLimit(prefs));
        }
    }

    static Usage usageForKey(Context context, String apiKey) {
        String id = ApiKeyPool.keyId(apiKey);
        if (id.isEmpty()) return usage(context);
        synchronized (LOCK) {
            SharedPreferences prefs = prefs(context);
            rollIfNeeded(prefs);
            return new Usage(
                    prefs.getInt(keyDayPref(id), 0),
                    prefs.getInt(keyMonthPref(id), 0),
                    dailyLimit(prefs),
                    monthlyLimit(prefs));
        }
    }

    static boolean hasCapacityForKey(Context context, String apiKey) {
        String id = ApiKeyPool.keyId(apiKey);
        if (id.isEmpty()) return false;
        synchronized (LOCK) {
            SharedPreferences prefs = prefs(context);
            if (!rollIfNeeded(prefs)) return false;
            int dailyLimit = dailyLimit(prefs);
            int monthlyLimit = monthlyLimit(prefs);
            int keyToday = prefs.getInt(keyDayPref(id), 0);
            int keyMonth = prefs.getInt(keyMonthPref(id), 0);
            if (dailyLimit > 0 && keyToday >= dailyLimit) return false;
            return monthlyLimit <= 0 || keyMonth < monthlyLimit;
        }
    }

    static Decision tryAcquireForKey(Context context, String apiKey) {
        String id = ApiKeyPool.keyId(apiKey);
        if (id.isEmpty()) {
            return new Decision(false, "OpenWeather API key is not configured.");
        }
        synchronized (LOCK) {
            SharedPreferences prefs = prefs(context);
            if (!rollIfNeeded(prefs)) {
                return new Decision(false, "Could not count the OpenWeather request.");
            }
            int dailyLimit = dailyLimit(prefs);
            int monthlyLimit = monthlyLimit(prefs);
            int keyToday = prefs.getInt(keyDayPref(id), 0);
            int keyMonth = prefs.getInt(keyMonthPref(id), 0);
            if (dailyLimit > 0 && keyToday >= dailyLimit) {
                return new Decision(false, "OpenWeather daily key limit reached. It resets at midnight UTC.");
            }
            if (monthlyLimit > 0 && keyMonth >= monthlyLimit) {
                return new Decision(false, "OpenWeather monthly key limit reached.");
            }
            int today = prefs.getInt(KEY_TODAY, 0);
            int month = prefs.getInt(KEY_THIS_MONTH, 0);
            SharedPreferences.Editor editor = prefs.edit()
                    .putInt(KEY_TODAY, today == Integer.MAX_VALUE ? today : today + 1)
                    .putInt(KEY_THIS_MONTH, month == Integer.MAX_VALUE ? month : month + 1)
                    .putInt(keyDayPref(id), keyToday == Integer.MAX_VALUE ? keyToday : keyToday + 1)
                    .putInt(keyMonthPref(id), keyMonth == Integer.MAX_VALUE ? keyMonth : keyMonth + 1);
            trackKeyId(prefs, editor, id);
            boolean saved = editor.commit();
            return saved
                    ? new Decision(true, "")
                    : new Decision(false, "Could not count the OpenWeather request.");
        }
    }

    static void setLimits(Context context, int daily, int monthly) {
        if (!((daily == -1 && monthly == -1) || (daily > 0 && monthly > 0))) {
            throw new IllegalArgumentException("Invalid OpenWeather limits");
        }
        synchronized (LOCK) {
            prefs(context).edit()
                    .putInt(KEY_DAILY_LIMIT, daily)
                    .putInt(KEY_MONTHLY_LIMIT, monthly)
                    .apply();
        }
    }

    static void restoreDefaultLimits(Context context) {
        synchronized (LOCK) {
            prefs(context).edit()
                    .remove(KEY_DAILY_LIMIT)
                    .remove(KEY_MONTHLY_LIMIT)
                    .apply();
        }
    }

    static void resetUsage(Context context) {
        synchronized (LOCK) {
            SharedPreferences prefs = prefs(context);
            SharedPreferences.Editor editor = prefs.edit();
            for (String id : trackedKeyIds(prefs)) {
                editor.remove(keyDayPref(id)).remove(keyMonthPref(id));
            }
            ZonedDateTime utcNow = ZonedDateTime.now(ZoneOffset.UTC);
            editor.remove(TRACKED_KEY_IDS)
                    .putString(KEY_DAY, LocalDate.from(utcNow).toString())
                    .putString(KEY_MONTH, YearMonth.from(utcNow).toString())
                    .putInt(KEY_TODAY, 0)
                    .putInt(KEY_THIS_MONTH, 0)
                    .apply();
        }
    }

    private static int dailyLimit(SharedPreferences prefs) {
        return prefs.getInt(KEY_DAILY_LIMIT, DEFAULT_DAILY_LIMIT);
    }

    private static int monthlyLimit(SharedPreferences prefs) {
        return prefs.getInt(KEY_MONTHLY_LIMIT, DEFAULT_MONTHLY_LIMIT);
    }

    private static boolean rollIfNeeded(SharedPreferences prefs) {
        ZonedDateTime utcNow = ZonedDateTime.now(ZoneOffset.UTC);
        String today = LocalDate.from(utcNow).toString();
        String month = YearMonth.from(utcNow).toString();
        String savedDay = prefs.getString(KEY_DAY, "");
        String savedMonth = prefs.getString(KEY_MONTH, "");
        boolean newDay = !today.equals(savedDay);
        boolean newMonth = !month.equals(savedMonth);
        if (!newDay && !newMonth) return true;
        SharedPreferences.Editor editor = prefs.edit()
                .putString(KEY_DAY, today)
                .putString(KEY_MONTH, month);
        String[] ids = trackedKeyIds(prefs);
        if (newDay) {
            editor.putInt(KEY_TODAY, 0);
            for (String id : ids) editor.remove(keyDayPref(id));
        }
        if (newMonth) {
            editor.putInt(KEY_THIS_MONTH, 0);
            for (String id : ids) editor.remove(keyMonthPref(id));
        }
        return editor.commit();
    }

    private static String[] trackedKeyIds(SharedPreferences prefs) {
        String raw = prefs.getString(TRACKED_KEY_IDS, "");
        if (raw == null || raw.isEmpty()) return new String[0];
        java.util.ArrayList<String> list = new java.util.ArrayList<>();
        for (String item : raw.split(",")) {
            if (!item.isEmpty()) list.add(item);
        }
        return list.toArray(new String[0]);
    }

    private static void trackKeyId(
            SharedPreferences prefs, SharedPreferences.Editor editor, String keyId) {
        String existing = prefs.getString(TRACKED_KEY_IDS, "");
        if (existing == null || existing.isEmpty()) {
            editor.putString(TRACKED_KEY_IDS, keyId);
            return;
        }
        for (String item : existing.split(",")) {
            if (keyId.equals(item)) return;
        }
        if (existing.length() < 2048) editor.putString(TRACKED_KEY_IDS, existing + "," + keyId);
    }

    private static String keyDayPref(String keyId) {
        return "day_k_" + keyId;
    }

    private static String keyMonthPref(String keyId) {
        return "month_k_" + keyId;
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
