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
    private static final String WEATHER_SPLIT = "weather_sku_split_v1";
    private static final String MIGRATED_PRO_LIMIT = "migrated_weather_pro_limit_v1";
    private static final String LEGACY_DAY = "legacy_weather_day";
    private static final String LEGACY_MONTH = "legacy_weather_month";
    private static final String LEGACY_UNASSIGNED_DAY = "legacy_weather_unassigned_day";
    private static final String LEGACY_UNASSIGNED_MONTH = "legacy_weather_unassigned_month";
    private static final ZoneId GOOGLE_BILLING_ZONE = ZoneId.of("America/Los_Angeles");
    private static final Object LOCK = new Object();

    public enum Category {
        WEATHER_ESSENTIALS("weather_essentials", "Weather Essentials", "Current conditions, hourly and daily forecasts, history and public alerts", 10_000),
        WEATHER_PRO("weather_pro", "Weather Pro", "Minute precipitation forecasts, including widgets and rain alerts", 5_000),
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
        // Old weather requests had no SKU attribution. Reserve capacity without reporting them
        // as requests for either new SKU.
        public final int legacyToday;
        public final int legacyMonth;
        public final Limits limits;

        Usage(int today, int month, Limits limits) {
            this(today, month, 0, 0, limits);
        }

        Usage(int today, int month, int legacyToday, int legacyMonth, Limits limits) {
            this.today = today;
            this.month = month;
            this.legacyToday = legacyToday;
            this.legacyMonth = legacyMonth;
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
            SharedPreferences shared = prefs(context);
            migrateWeatherSplit(shared);
            SharedPreferences.Editor editor = shared.edit().putString(KEY_PROFILE, profile)
                    .remove(MIGRATED_PRO_LIMIT);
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
            migrateWeatherSplit(shared);
            String currentProfile = shared.getString(KEY_PROFILE, PROFILE_GOOGLE_FREE);
            ZonedDateTime googleNow = ZonedDateTime.now(GOOGLE_BILLING_ZONE);
            SharedPreferences.Editor editor = shared.edit();
            // Materialize every currently effective category before switching to Custom. This
            // prevents an edited category from silently turning untouched categories Unlimited.
            for (Category existing : Category.values()) {
                if (existing == Category.WEATHER_PRO && category != Category.WEATHER_PRO
                        && shared.getBoolean(MIGRATED_PRO_LIMIT, false)) continue;
                Limits effective = limits(shared, existing, currentProfile, googleNow);
                editor.putInt(dailyLimitKey(existing), effective.daily);
                editor.putInt(monthlyLimitKey(existing), effective.monthly);
            }
            editor.putString(KEY_PROFILE, PROFILE_CUSTOM)
                    .putInt(dailyLimitKey(category), daily)
                    .putInt(monthlyLimitKey(category), monthly);
            if (category == Category.WEATHER_PRO) editor.remove(MIGRATED_PRO_LIMIT);
            editor.apply();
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
                    isWeather(category) ? shared.getInt(LEGACY_DAY, 0) : 0,
                    isWeather(category) ? shared.getInt(LEGACY_MONTH, 0) : 0,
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
            return new Usage(keyToday, keyMonth,
                    legacyForKey(shared, category, keyId, true),
                    legacyForKey(shared, category, keyId, false),
                    limits(shared, category, profile, googleNow));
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
            return limitRejection(category, profile, limits,
                    sum(keyToday, legacyForKey(shared, category, keyId, true)),
                    sum(keyMonth, legacyForKey(shared, category, keyId, false))) == null;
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
            Decision limitFailure = limitRejection(category, profile, limits,
                    sum(today, isWeather(category) ? shared.getInt(LEGACY_DAY, 0) : 0),
                    sum(month, isWeather(category) ? shared.getInt(LEGACY_MONTH, 0) : 0));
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
            Decision limitFailure = limitRejection(category, profile, limits,
                    sum(keyToday, legacyForKey(shared, category, keyId, true)),
                    sum(keyMonth, legacyForKey(shared, category, keyId, false)));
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
            migrateWeatherSplit(shared);
            String profile = shared.getString(KEY_PROFILE, PROFILE_GOOGLE_FREE);
            ZonedDateTime googleNow = ZonedDateTime.now(GOOGLE_BILLING_ZONE);
            SharedPreferences.Editor editor = shared.edit()
                    .putString(KEY_DAY, counterDay(profile, googleNow))
                    .putString(KEY_MONTH, googleBillingMonth(googleNow))
                    .putInt(LEGACY_DAY, 0).putInt(LEGACY_MONTH, 0)
                    .putInt(LEGACY_UNASSIGNED_DAY, 0).putInt(LEGACY_UNASSIGNED_MONTH, 0);
            String[] keyIds = trackedKeyIds(shared);
            for (String id : keyIds) {
                editor.remove(legacyKey(true, id)).remove(legacyKey(false, id));
            }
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
        int daily = shared.getInt(dailyLimitKey(category), defaults.daily);
        int monthly = shared.getInt(monthlyLimitKey(category), defaults.monthly);
        if (category == Category.WEATHER_PRO && shared.getBoolean(MIGRATED_PRO_LIMIT, false)) {
            int freePacing = presetLimits(PROFILE_GOOGLE_FREE, category, googleNow).daily;
            daily = daily > 0 ? Math.min(daily, freePacing) : freePacing;
            monthly = monthly > 0 ? Math.min(monthly, category.googleFreeMonthly) : category.googleFreeMonthly;
        }
        return new Limits(daily, monthly);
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
            if (category == Category.POLLEN) return new Limits(125, 4_000);
            if (category == Category.WEATHER_PRO) return new Limits(125, 4_000);
            return new Limits(250, 8_000);
        }
        return new Limits(-1, -1);
    }

    private static boolean isWeather(Category category) {
        return category == Category.WEATHER_ESSENTIALS || category == Category.WEATHER_PRO;
    }

    private static int sum(int a, int b) {
        return (int) Math.min(Integer.MAX_VALUE, (long) Math.max(0, a) + Math.max(0, b));
    }

    private static String legacyKey(boolean day, String id) {
        return "legacy_weather_" + (day ? "day" : "month") + "_k_" + id;
    }

    private static int legacyForKey(SharedPreferences shared, Category category, String id, boolean day) {
        if (!isWeather(category)) return 0;
        return sum(shared.getInt(legacyKey(day, id), 0),
                shared.getInt(day ? LEGACY_UNASSIGNED_DAY : LEGACY_UNASSIGNED_MONTH, 0));
    }

    /** The old weather counter mixed both SKUs. Keep it as an unknown reserve until rollover.
     * Per-key history is retained; unassigned history is reserved for every key. */
    private static void migrateWeatherSplit(SharedPreferences shared) {
        if (shared.getBoolean(WEATHER_SPLIT, false)) return;
        SharedPreferences.Editor editor = shared.edit();
        String[] ids = trackedKeyIds(shared);
        for (boolean day : new boolean[] {true, false}) {
            String prefix = day ? "count_day_weather" : "count_month_weather";
            int total = Math.max(0, shared.getInt(prefix, 0));
            int assigned = 0;
            for (String id : ids) {
                int count = Math.max(0, shared.getInt(prefix + "_k_" + id, 0));
                assigned = sum(assigned, count);
                editor.putInt(legacyKey(day, id), count);
            }
            editor.putInt(day ? LEGACY_DAY : LEGACY_MONTH, total);
            editor.putInt(day ? LEGACY_UNASSIGNED_DAY : LEGACY_UNASSIGNED_MONTH,
                    Math.max(0, total - assigned));
        }
        if (PROFILE_CUSTOM.equals(shared.getString(KEY_PROFILE, PROFILE_GOOGLE_FREE))) {
            int daily = shared.getInt("limit_day_weather", -1);
            int monthly = shared.getInt("limit_month_weather", -1);
            for (Category category : new Category[] {Category.WEATHER_ESSENTIALS, Category.WEATHER_PRO}) {
                editor.putInt(dailyLimitKey(category), daily).putInt(monthlyLimitKey(category), monthly);
            }
            // A mixed custom cap cannot safely be assumed to be a Pro allowance. Keep its
            // tighter values, and apply the free Pro cap and daily pacing until explicitly edited.
            editor.putBoolean(MIGRATED_PRO_LIMIT, true);
        }
        if (!editor.putBoolean(WEATHER_SPLIT, true).commit()) {
            throw new IllegalStateException("Weather usage migration could not be saved");
        }
    }

    private static void rollCountersIfNeeded(SharedPreferences shared, String profile,
                                             ZonedDateTime googleNow) {
        migrateWeatherSplit(shared);
        String today = counterDay(profile, googleNow);
        String month = googleBillingMonth(googleNow);
        String savedDay = shared.getString(KEY_DAY, "");
        String savedMonth = shared.getString(KEY_MONTH, "");
        if (today.equals(savedDay) && month.equals(savedMonth)) return;
        SharedPreferences.Editor editor = shared.edit();
        String[] keyIds = trackedKeyIds(shared);
        if (!today.equals(savedDay)) {
            editor.putString(KEY_DAY, today);
            editor.putInt(LEGACY_DAY, 0).putInt(LEGACY_UNASSIGNED_DAY, 0);
            for (String id : keyIds) editor.remove(legacyKey(true, id));
            for (Category category : Category.values()) {
                editor.putInt(dayCountKey(category), 0);
                for (String keyId : keyIds) editor.remove(keyDayCountKey(category, keyId));
            }
        }
        if (!month.equals(savedMonth)) {
            editor.putString(KEY_MONTH, month);
            editor.putInt(LEGACY_MONTH, 0).putInt(LEGACY_UNASSIGNED_MONTH, 0);
            for (String id : keyIds) editor.remove(legacyKey(false, id));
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
