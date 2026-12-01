package com.zwerk.weather;

import android.content.Context;
import android.content.SharedPreferences;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Locale;

/** Keeps conservative, device-local request budgets for Google weather services. */
public final class ApiRequestBudgetManager {
    public static final String PROFILE_OFF = "off";
    public static final String PROFILE_CONSERVATIVE = "conservative";
    public static final String PROFILE_GOOGLE_FREE = "google_free";
    public static final String PROFILE_CUSTOM = "custom";

    private static final String PREFS = "api_request_budgets_v1";
    private static final String KEY_PROFILE = "profile";
    private static final String KEY_DAY = "counter_day";
    private static final String KEY_MONTH = "counter_month_pacific";
    private static final String TRACKED_KEY_IDS = "tracked_key_ids";
    private static final ZoneId GOOGLE_BILLING_ZONE = ZoneId.of("America/Los_Angeles");
    private static final Object LOCK = new Object();

    public enum Category {
        WEATHER("weather", "Weather", "Forecasts, minute data and official public alerts", 10_000),
        AIR_QUALITY("air_quality", "Air Quality", "Current AQI and 24-hour forecast", 10_000),
        POLLEN("pollen", "Pollen", "Five-day pollen forecast", 5_000);

        public final String key;
        public final String label;
        public final String description;
        public final int googleFreeMonthly;

        Category(String key, String label, String description, int googleFreeMonthly) {
            this.key = key;
            this.label = label;
            this.description = description;
            this.googleFreeMonthly = googleFreeMonthly;
        }
    }

    public static final class Limits {
        public final int daily;
        public final int monthly;

        Limits(int daily, int monthly) {
            this.daily = daily;
            this.monthly = monthly;
        }
    }

    public static final class Usage {
        public final int today;
        public final int month;
        public final Limits limits;

        Usage(int today, int month, Limits limits) {
            this.today = today;
            this.month = month;
            this.limits = limits;
        }
    }

    public static final class Decision {
        public final boolean allowed;
        public final String message;

        Decision(boolean allowed, String message) {
            this.allowed = allowed;
            this.message = message;
        }
    }

    private ApiRequestBudgetManager() { }

    public static String profile(Context context) {
        return prefs(context).getString(KEY_PROFILE, PROFILE_GOOGLE_FREE);
    }

    public static String profileLabel(Context context) {
        return profileLabel(profile(context));
    }

    public static String profileLabel(String profile) {
        if (PROFILE_CONSERVATIVE.equals(profile)) return "Conservative";
        if (PROFILE_GOOGLE_FREE.equals(profile)) return "Google free tier";
        if (PROFILE_CUSTOM.equals(profile)) return "Custom";
        return "Off";
    }

    public static void applyProfile(Context context, String profile) {
        synchronized (LOCK) {
            SharedPreferences.Editor editor = prefs(context).edit().putString(KEY_PROFILE, profile);
            ZonedDateTime googleNow = ZonedDateTime.now(GOOGLE_BILLING_ZONE);
            for (Category category : Category.values()) {
                Limits limits = presetLimits(profile, category, googleNow);
                editor.putInt(dailyLimitKey(category), limits.daily);
                editor.putInt(monthlyLimitKey(category), limits.monthly);
            }
            editor.apply();
        }
    }

    public static void saveCustomLimits(Context context, Category category, int daily, int monthly) {
        if (daily < 1 || monthly < 1) throw new IllegalArgumentException("Limits must be positive");
        synchronized (LOCK) {
            SharedPreferences shared = prefs(context);
            String currentProfile = shared.getString(KEY_PROFILE, PROFILE_GOOGLE_FREE);
            ZonedDateTime googleNow = ZonedDateTime.now(GOOGLE_BILLING_ZONE);
            SharedPreferences.Editor editor = shared.edit();
            // Materialize every currently effective category before switching to Custom. This
            // prevents an edited category from silently turning untouched categories Unlimited.
            for (Category existing : Category.values()) {
                Limits effective = limits(shared, existing, currentProfile, googleNow);
                editor.putInt(dailyLimitKey(existing), effective.daily);
                editor.putInt(monthlyLimitKey(existing), effective.monthly);
            }
            editor.putString(KEY_PROFILE, PROFILE_CUSTOM)
                    .putInt(dailyLimitKey(category), daily)
                    .putInt(monthlyLimitKey(category), monthly)
                    .apply();
        }
    }

    public static Usage usage(Context context, Category category) {
        synchronized (LOCK) {
            SharedPreferences shared = prefs(context);
            String profile = shared.getString(KEY_PROFILE, PROFILE_GOOGLE_FREE);
            ZonedDateTime googleNow = ZonedDateTime.now(GOOGLE_BILLING_ZONE);
            rollCountersIfNeeded(shared, profile, googleNow);
            return new Usage(
                    shared.getInt(dayCountKey(category), 0),
                    shared.getInt(monthCountKey(category), 0),
                    limits(shared, category, profile, googleNow));
        }
    }

    public static Usage usageForKey(Context context, Category category, String apiKey) {
        String keyId = ApiKeyPool.keyId(apiKey);
        if (keyId.isEmpty()) return usage(context, category);
        synchronized (LOCK) {
            SharedPreferences shared = prefs(context);
            String profile = shared.getString(KEY_PROFILE, PROFILE_GOOGLE_FREE);
            ZonedDateTime googleNow = ZonedDateTime.now(GOOGLE_BILLING_ZONE);
            rollCountersIfNeeded(shared, profile, googleNow);
            int keyToday = readKeyDayCount(shared, category, keyId);
            int keyMonth = readKeyMonthCount(shared, category, keyId);
            return new Usage(keyToday, keyMonth, limits(shared, category, profile, googleNow));
        }
    }

    public static boolean hasCapacityForKey(Context context, Category category, String apiKey) {
        String keyId = ApiKeyPool.keyId(apiKey);
        if (keyId.isEmpty()) return false;
        synchronized (LOCK) {
            SharedPreferences shared = prefs(context);
            String profile = shared.getString(KEY_PROFILE, PROFILE_GOOGLE_FREE);
            ZonedDateTime googleNow = ZonedDateTime.now(GOOGLE_BILLING_ZONE);
            rollCountersIfNeeded(shared, profile, googleNow);
            Limits limits = limits(shared, category, profile, googleNow);
            int keyToday = readKeyDayCount(shared, category, keyId);
            int keyMonth = readKeyMonthCount(shared, category, keyId);
            if (limits.daily > 0 && keyToday >= limits.daily) return false;
            return limits.monthly <= 0 || keyMonth < limits.monthly;
        }
    }

    public static Decision tryAcquire(Context context, Category category) {
        synchronized (LOCK) {
            SharedPreferences shared = prefs(context);
            String profile = shared.getString(KEY_PROFILE, PROFILE_GOOGLE_FREE);
            ZonedDateTime googleNow = ZonedDateTime.now(GOOGLE_BILLING_ZONE);
            rollCountersIfNeeded(shared, profile, googleNow);
            Limits limits = limits(shared, category, profile, googleNow);
            int today = shared.getInt(dayCountKey(category), 0);
            int month = shared.getInt(monthCountKey(category), 0);
            Decision limitFailure = limitRejection(category, profile, limits, today, month);
            if (limitFailure != null) return limitFailure;
            boolean stored = shared.edit()
                    .putInt(dayCountKey(category), today + 1)
                    .putInt(monthCountKey(category), month + 1)
                    .commit();
            if (!stored) {
                return new Decision(false, "The request could not be safely counted, so it was not sent.");
            }
            return new Decision(true, "");
        }
    }

    public static Decision tryAcquireForKey(Context context, Category category, String apiKey) {
        String keyId = ApiKeyPool.keyId(apiKey);
        if (keyId.isEmpty()) return tryAcquire(context, category);
        synchronized (LOCK) {
            SharedPreferences shared = prefs(context);
            String profile = shared.getString(KEY_PROFILE, PROFILE_GOOGLE_FREE);
            ZonedDateTime googleNow = ZonedDateTime.now(GOOGLE_BILLING_ZONE);
            rollCountersIfNeeded(shared, profile, googleNow);
            Limits limits = limits(shared, category, profile, googleNow);
            int keyToday = readKeyDayCount(shared, category, keyId);
            int keyMonth = readKeyMonthCount(shared, category, keyId);
            Decision limitFailure = limitRejection(category, profile, limits, keyToday, keyMonth);
            if (limitFailure != null) return limitFailure;
            int today = shared.getInt(dayCountKey(category), 0);
            int month = shared.getInt(monthCountKey(category), 0);
            SharedPreferences.Editor editor = shared.edit()
                    .putInt(dayCountKey(category), today + 1)
                    .putInt(monthCountKey(category), month + 1)
                    .putInt(keyDayCountKey(category, keyId), keyToday + 1)
                    .putInt(keyMonthCountKey(category, keyId), keyMonth + 1);
            trackKeyId(shared, editor, keyId);
            if (!editor.commit()) {
                return new Decision(false, "The request could not be safely counted, so it was not sent.");
            }
            return new Decision(true, "");
        }
    }

    private static Decision limitRejection(
            Category category, String profile, Limits limits, int today, int month) {
        if (limits.daily > 0 && today >= limits.daily) {
            if (PROFILE_GOOGLE_FREE.equals(profile)) {
                return new Decision(false, category.label
                        + " app-side daily pacing limit reached. It resets at midnight Pacific time; "
                        + "Google's monthly free cap still applies.");
            }
            return new Decision(false, category.label + " daily request limit reached. It resets tomorrow.");
        }
        if (limits.monthly > 0 && month >= limits.monthly) {
            return new Decision(false, category.label
                    + " monthly request limit reached. It resets with Google's billing month (Pacific time).");
        }
        return null;
    }

    public static void resetUsage(Context context) {
        synchronized (LOCK) {
            SharedPreferences shared = prefs(context);
            String profile = shared.getString(KEY_PROFILE, PROFILE_GOOGLE_FREE);
            ZonedDateTime googleNow = ZonedDateTime.now(GOOGLE_BILLING_ZONE);
            SharedPreferences.Editor editor = shared.edit()
                    .putString(KEY_DAY, counterDay(profile, googleNow))
                    .putString(KEY_MONTH, googleBillingMonth(googleNow));
            String[] keyIds = trackedKeyIds(shared);
            for (Category category : Category.values()) {
                editor.putInt(dayCountKey(category), 0);
                editor.putInt(monthCountKey(category), 0);
                for (String keyId : keyIds) {
                    editor.remove(keyDayCountKey(category, keyId));
                    editor.remove(keyMonthCountKey(category, keyId));
                }
            }
            editor.remove(TRACKED_KEY_IDS);
            editor.apply();
        }
    }

    private static Limits limits(SharedPreferences shared, Category category, String profile,
                                 ZonedDateTime googleNow) {
        Limits defaults = presetLimits(profile, category, googleNow);
        // The Google profile derives today's app-side pacing cap from the published monthly cap.
        // Recalculate it on every read and ignore any legacy -1 or /31 value persisted by older versions.
        if (PROFILE_GOOGLE_FREE.equals(profile)) return defaults;
        return new Limits(
                shared.getInt(dailyLimitKey(category), defaults.daily),
                shared.getInt(monthlyLimitKey(category), defaults.monthly));
    }

    private static Limits presetLimits(String profile, Category category, ZonedDateTime googleNow) {
        if (PROFILE_GOOGLE_FREE.equals(profile)) {
            int day = googleNow.getDayOfMonth();
            int daysInMonth = YearMonth.from(googleNow).lengthOfMonth();
            int monthly = category.googleFreeMonthly;
            int daily = (monthly * day / daysInMonth)
                    - (monthly * (day - 1) / daysInMonth);
            return new Limits(daily, monthly);
        }
        if (PROFILE_CONSERVATIVE.equals(profile)) {
            return category == Category.POLLEN
                    ? new Limits(125, 4_000)
                    : new Limits(250, 8_000);
        }
        return new Limits(-1, -1);
    }

    private static void rollCountersIfNeeded(SharedPreferences shared, String profile,
                                             ZonedDateTime googleNow) {
        String today = counterDay(profile, googleNow);
        String month = googleBillingMonth(googleNow);
        String savedDay = shared.getString(KEY_DAY, "");
        String savedMonth = shared.getString(KEY_MONTH, "");
        if (today.equals(savedDay) && month.equals(savedMonth)) return;
        SharedPreferences.Editor editor = shared.edit();
        String[] keyIds = trackedKeyIds(shared);
        if (!today.equals(savedDay)) {
            editor.putString(KEY_DAY, today);
            for (Category category : Category.values()) {
                editor.putInt(dayCountKey(category), 0);
                for (String keyId : keyIds) editor.remove(keyDayCountKey(category, keyId));
            }
        }
        if (!month.equals(savedMonth)) {
            editor.putString(KEY_MONTH, month);
            for (Category category : Category.values()) {
                editor.putInt(monthCountKey(category), 0);
                for (String keyId : keyIds) editor.remove(keyMonthCountKey(category, keyId));
            }
        }
        // The request reservation commits both counters before any network call.
        editor.apply();
    }

    private static int readKeyDayCount(SharedPreferences shared, Category category, String keyId) {
        int value = shared.getInt(keyDayCountKey(category, keyId), -1);
        if (value >= 0) return value;
        return trackedKeyIds(shared).length == 0 ? shared.getInt(dayCountKey(category), 0) : 0;
    }

    private static int readKeyMonthCount(SharedPreferences shared, Category category, String keyId) {
        int value = shared.getInt(keyMonthCountKey(category, keyId), -1);
        if (value >= 0) return value;
        return trackedKeyIds(shared).length == 0 ? shared.getInt(monthCountKey(category), 0) : 0;
    }

    private static String[] trackedKeyIds(SharedPreferences shared) {
        String raw = shared.getString(TRACKED_KEY_IDS, "");
        if (raw == null || raw.isEmpty()) return new String[0];
        java.util.ArrayList<String> list = new java.util.ArrayList<>();
        for (String item : raw.split(",")) {
            if (!item.isEmpty()) list.add(item);
        }
        return list.toArray(new String[0]);
    }

    private static void trackKeyId(
            SharedPreferences shared, SharedPreferences.Editor editor, String keyId) {
        String existing = shared.getString(TRACKED_KEY_IDS, "");
        if (existing == null || existing.isEmpty()) {
            editor.putString(TRACKED_KEY_IDS, keyId);
            return;
        }
        for (String item : existing.split(",")) {
            if (keyId.equals(item)) return;
        }
        if (existing.length() < 2048) editor.putString(TRACKED_KEY_IDS, existing + "," + keyId);
    }

    private static String counterDay(String profile, ZonedDateTime googleNow) {
        if (PROFILE_GOOGLE_FREE.equals(profile)) {
            return googleNow.toLocalDate().toString();
        }
        return LocalDate.now().toString();
    }

    private static String googleBillingMonth(ZonedDateTime googleNow) {
        return YearMonth.from(googleNow).toString();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String dailyLimitKey(Category c) { return "limit_day_" + c.key; }
    private static String monthlyLimitKey(Category c) { return "limit_month_" + c.key; }
    private static String dayCountKey(Category c) { return "count_day_" + c.key; }
    private static String monthCountKey(Category c) { return "count_month_" + c.key; }
    private static String keyDayCountKey(Category c, String id) { return "count_day_" + c.key + "_k_" + id; }
    private static String keyMonthCountKey(Category c, String id) { return "count_month_" + c.key + "_k_" + id; }

    public static String formatLimit(int value) {
        return value < 0 ? "Unlimited" : String.format(Locale.getDefault(), "%,d", value);
    }
}
