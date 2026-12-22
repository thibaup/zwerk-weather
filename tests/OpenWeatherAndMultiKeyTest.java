package com.zwerk.weather;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.file.Files;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Pure-JVM verification of OpenWeather One Call 4.0 adapters and multi-key rotation. */
public final class OpenWeatherAndMultiKeyTest {
    private static int checks;

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }

    private static void near(double actual, double expected, String message) {
        check(Math.abs(actual - expected) < 1e-4, message + ": " + actual + " vs " + expected);
    }

    public static void main(String[] args) throws Exception {
        testOpenWeatherForecastAdapter();
        testOpenWeatherMinuteAdapter();
        testOpenWeatherAlertAdapter();
        testMultiKeyPoolAndPerKeyBudgets();
        System.out.println("Passed " + checks + " OpenWeather 4.0 & multi-key checks.");
    }

    private static void testOpenWeatherForecastAdapter() throws Exception {
        long nowSec = 1777460400L;
        long sunrise = nowSec - 7200L;
        long sunset = nowSec + 21600L;

        JSONObject currentRaw = new JSONObject()
                .put("lat", 50.85)
                .put("lon", 4.35)
                .put("timezone", "Europe/Brussels")
                .put("timezone_offset", 7200)
                .put("data", new JSONArray().put(new JSONObject()
                        .put("dt", nowSec)
                        .put("sunrise", sunrise)
                        .put("sunset", sunset)
                        .put("temp", 14.5)
                        .put("feels_like", 13.1)
                        .put("dew_point", 9.0)
                        .put("pressure", 1012)
                        .put("humidity", 76)
                        .put("uvi", 3.4)
                        .put("clouds", 65)
                        .put("visibility", 8500)
                        .put("wind_speed", 5.0)
                        .put("wind_gust", 9.0)
                        .put("wind_deg", 225)
                        .put("rain", new JSONObject().put("1h", 1.25))
                        .put("alerts", new JSONArray().put("alert-1"))
                        .put("weather", new JSONArray().put(new JSONObject()
                                .put("id", 500)
                                .put("main", "Rain")
                                .put("description", "light rain")
                                .put("icon", "10d")))));

        JSONArray hourlyArr = new JSONArray();
        for (int i = 0; i < 4; i++) {
            hourlyArr.put(new JSONObject()
                    .put("dt", nowSec + i * 3600L)
                    .put("temp", 14.0 + i)
                    .put("feels_like", 13.0 + i)
                    .put("dew_point", 8.0)
                    .put("pressure", 1013)
                    .put("humidity", 70)
                    .put("uvi", 2.0)
                    .put("clouds", 50)
                    .put("visibility", 10000)
                    .put("wind_speed", 4.0)
                    .put("wind_deg", 180)
                    .put("pop", 0.4)
                    .put("rain", new JSONObject().put("1h", 0.5))
                    .put("weather", new JSONArray().put(new JSONObject()
                            .put("id", i == 1 ? 601 : 501)
                            .put("description", i == 1 ? "snow" : "moderate rain")
                            .put("icon", i >= 3 ? "10n" : "10d"))));
        }
        JSONObject hourlyRaw = new JSONObject()
                .put("timezone", "Europe/Brussels")
                .put("timezone_offset", 7200)
                .put("data", hourlyArr);

        JSONObject dailyRaw = new JSONObject()
                .put("timezone", "Europe/Brussels")
                .put("timezone_offset", 7200)
                .put("data", new JSONArray().put(new JSONObject()
                        .put("dt", nowSec)
                        .put("sunrise", sunrise)
                        .put("sunset", sunset)
                        .put("moon_phase", 0.5)
                        .put("temp", new JSONObject()
                                .put("min", 8.0)
                                .put("max", 17.5)
                                .put("day", 16.0)
                                .put("night", 9.5))
                        .put("feels_like", new JSONObject()
                                .put("day", 15.2)
                                .put("night", 7.4))
                        .put("pressure", 1015)
                        .put("humidity", 68)
                        .put("wind_speed", 6.0)
                        .put("wind_gust", 10.0)
                        .put("wind_deg", 90)
                        .put("pop", 0.75)
                        .put("rain", 4.2)
                        .put("uvi", 4.6)
                        .put("weather", new JSONArray().put(new JSONObject()
                                .put("id", 501)
                                .put("description", "moderate rain")
                                .put("icon", "10d")))));

        OpenMeteoForecastClient.Forecast forecast = OpenWeatherClient.adaptForecast(currentRaw, hourlyRaw, dailyRaw);
        check(forecast.current.has(OpenWeatherClient.META_KEY), "current has OpenWeather marker");
        check("Europe/Brussels".equals(forecast.current.getJSONObject("timeZone").getString("id")), "timezone mapped");
        near(forecast.current.getJSONObject("temperature").getDouble("degrees"), 14.5, "current temp");
        near(forecast.current.getJSONObject("wind").getJSONObject("speed").getDouble("value"), 18.0, "m/s converted to km/h");
        near(forecast.current.getJSONObject("wind").getJSONObject("gust").getDouble("value"), 32.4, "gust m/s converted to km/h");
        check("SOUTHWEST".equals(forecast.current.getJSONObject("wind").getJSONObject("direction").getString("cardinal")), "wind cardinal mapped");
        near(forecast.current.getJSONObject("visibility").getDouble("distance"), 8.5, "meters converted to km");
        near(forecast.current.getJSONObject("precipitation").getJSONObject("qpf").getDouble("quantity"), 1.25, "rain 1h extracted");
        check("LIGHT_RAIN".equals(forecast.current.getJSONObject("weatherCondition").getString("type")), "OWM 500 -> LIGHT_RAIN");
        check(forecast.current.getBoolean("isDaytime"), "10d icon -> daytime");

        JSONArray hours = forecast.hourly.getJSONArray("forecastHours");
        check(hours.length() == 4, "4 hourly entries adapted");
        check(hours.getJSONObject(1).getJSONObject("weatherCondition").getString("type").equals("SNOW"), "OWM 601 -> SNOW");
        check(!hours.getJSONObject(3).getBoolean("isDaytime"), "10n icon -> nighttime");
        check(hours.getJSONObject(0).getJSONObject("precipitation").getJSONObject("probability").getInt("percent") == 40, "pop 0.4 -> 40%");

        JSONArray days = forecast.daily.getJSONArray("forecastDays");
        check(days.length() == 1, "1 daily entry adapted");
        JSONObject day0 = days.getJSONObject(0);
        near(day0.getJSONObject("maxTemperature").getDouble("degrees"), 17.5, "daily max");
        near(day0.getJSONObject("minTemperature").getDouble("degrees"), 8.0, "daily min");
        check(day0.getJSONObject("precipitation").getJSONObject("probability").getInt("percent") == 75, "daily pop 0.75 -> 75%");
        near(day0.getJSONObject("precipitation").getJSONObject("qpf").getDouble("quantity"), 4.2, "numeric daily rain extracted");
        check("FULL_MOON".equals(day0.getJSONObject("moonEvents").getString("moonPhase")), "0.5 -> FULL_MOON");
        check(day0.has("daytimeForecast") && day0.has("nighttimeForecast"), "daytime & nighttime forecast populated");
    }

    private static void testOpenWeatherMinuteAdapter() throws Exception {
        long base = 1777460400L;
        JSONObject oneMinRaw = new JSONObject()
                .put("timezone", "UTC")
                .put("timezone_offset", 0)
                .put("data", new JSONArray()
                        .put(new JSONObject().put("dt", base).put("precipitation", 6.0))
                        .put(new JSONObject().put("dt", base + 60L).put("precipitation", 0.0)));
        JSONObject fifteenRaw = new JSONObject()
                .put("timezone", "UTC")
                .put("timezone_offset", 0)
                .put("data", new JSONArray()
                        .put(new JSONObject().put("dt", base).put("pop", 0.5).put("rain", new JSONObject().put("15m", 0.8)))
                        .put(new JSONObject().put("dt", base + 900L).put("pop", 0.6).put("rain", new JSONObject().put("15m", 1.2))));

        JSONObject hybrid = OpenWeatherClient.adaptMinute(oneMinRaw, fifteenRaw);
        JSONArray segments = hybrid.getJSONArray("segments");
        check(segments.length() == 4, "minute segments, remaining partial quarter and next quarter");
        near(segments.getJSONObject(0).getJSONObject("qpf").getDouble("quantity"), 0.1, "6 mm/h -> 0.1 mm in 1 min");
        check("RAIN".equals(segments.getJSONObject(0).getString("type")), "positive rate -> RAIN");
        check("NONE".equals(segments.getJSONObject(1).getString("type")), "zero rate -> NONE");
        near(segments.getJSONObject(2).getJSONObject("qpf").getDouble("quantity"), 0.8 * 13 / 15, "13 minutes of first quarter");
        near(segments.getJSONObject(3).getJSONObject("qpf").getDouble("quantity"), 1.2, "15-min QPF preserved");
    }

    private static void testOpenWeatherAlertAdapter() throws Exception {
        JSONArray rawAlerts = new JSONArray().put(new JSONObject()
                .put("id", "owm-warn-1")
                .put("msg", new JSONObject()
                        .put("sender_name", "RMI Belgium")
                        .put("event", "Severe Wind Warning").put("severity", "SEVERE")
                        .put("start", 1777460400L)
                        .put("end", 1777474800L)
                        .put("description", "Gusts up to 100 km/h.")));
        JSONObject adapted = OpenWeatherClient.adaptAlerts(rawAlerts);
        JSONArray alerts = adapted.getJSONArray("weatherAlerts");
        check(alerts.length() == 1, "one alert adapted");
        check("SEVERE".equals(alerts.getJSONObject(0).getString("severity")), "explicit severity preserved");
        check("Severe Wind Warning".equals(alerts.getJSONObject(0).getJSONObject("alertTitle").getString("text")), "alert title adapted");
    }

    private static void testMultiKeyPoolAndPerKeyBudgets() throws Exception {
        File tmpDir = Files.createTempDirectory("owm-key-pool").toFile();
        try {
            TestContext ctx = new TestContext(tmpDir);
            ApiKeyStore.write(ctx, WeatherActivityFoundation.API_KEY_FILE, "legacy-google-key-12345");
            List<ApiKeyPool.KeyEntry> migrated = ApiKeyPool.list(ctx, ApiKeyPool.Provider.GOOGLE);
            check(migrated.size() == 1, "legacy Google key migrates cleanly");
            check("legacy-google-key-12345".equals(ApiKeyPool.activeKeyValue(ctx, ApiKeyPool.Provider.GOOGLE)),
                    "migrated key is active");

            ApiKeyPool.KeyEntry g2 = ApiKeyPool.addKey(ctx, ApiKeyPool.Provider.GOOGLE, "Backup", "backup-google-key-67890");
            check(ApiKeyPool.list(ctx, ApiKeyPool.Provider.GOOGLE).size() == 2, "two Google keys stored");

            ApiRequestBudgetManager.Category weather = ApiRequestBudgetManager.Category.WEATHER_ESSENTIALS;
            ApiRequestBudgetManager.saveCustomLimits(ctx, weather, 1, 10);
            check(ApiRequestBudgetManager.tryAcquireForKey(ctx, weather, "legacy-google-key-12345").allowed,
                    "first key allows 1 call");
            check(!ApiRequestBudgetManager.hasCapacityForKey(ctx, weather, "legacy-google-key-12345"),
                    "first key exhausts its per-key daily cap");
            check(ApiRequestBudgetManager.hasCapacityForKey(ctx, weather, g2.value),
                    "second key retains fresh capacity");
            check(GoogleWeatherQuota.hasAnyAvailableGoogleKey(ctx, weather),
                    "pool reports available Google key while backup has capacity");

            ApiKeyPool.KeyEntry next = ApiKeyPool.selectAvailableKey(ctx, ApiKeyPool.Provider.GOOGLE,
                    entry -> !GoogleWeatherQuota.isServerCoolingDown(ctx, entry.value)
                            && ApiRequestBudgetManager.hasCapacityForKey(ctx, weather, entry.value));
            check(next != null && next.id.equals(g2.id), "selectAvailableKey rotates to backup key");
            check(g2.id.equals(ApiKeyPool.activeKey(ctx, ApiKeyPool.Provider.GOOGLE).id),
                    "active key switched to backup");

            check(ApiRequestBudgetManager.tryAcquireForKey(ctx, weather, g2.value).allowed,
                    "second key allows its own 1 call");
            check(!GoogleWeatherQuota.hasAnyAvailableGoogleKey(ctx, weather),
                    "all keys exhausted triggers fallback");

            ApiKeyPool.addKey(ctx, ApiKeyPool.Provider.OPEN_WEATHER, "Primary OWM", "owm-primary-123456");
            ApiKeyPool.addKey(ctx, ApiKeyPool.Provider.OPEN_WEATHER, "Backup OWM", "owm-backup-789012");
            OpenWeatherRequestBudgetManager.setLimits(ctx, 1, 10);
            check(OpenWeatherRequestBudgetManager.tryAcquireForKey(ctx, "owm-primary-123456").allowed,
                    "OWM key 1 accepts call");
            check(!OpenWeatherRequestBudgetManager.hasCapacityForKey(ctx, "owm-primary-123456"),
                    "OWM key 1 hits limit");
            check(OpenWeatherRequestBudgetManager.hasCapacityForKey(ctx, "owm-backup-789012"),
                    "OWM key 2 still available");
        } finally {
            deleteRecursively(tmpDir);
        }
    }

    private static void deleteRecursively(File f) {
        if (f == null || !f.exists()) return;
        File[] children = f.listFiles();
        if (children != null) for (File c : children) deleteRecursively(c);
        f.delete();
    }

    private static final class TestContext extends Context {
        private final Map<String, TestPreferences> preferences = new HashMap<>();

        TestContext(File dir) { super(dir); }

        @Override public SharedPreferences getSharedPreferences(String name, int mode) {
            return preferences.computeIfAbsent(name, unused -> new TestPreferences());
        }
    }

    private static final class TestPreferences implements SharedPreferences, SharedPreferences.Editor {
        private final Map<String, Object> values = new HashMap<>();

        @Override public int getInt(String key, int fallback) {
            return (int) values.getOrDefault(key, fallback);
        }

        @Override public long getLong(String key, long fallback) {
            return (long) values.getOrDefault(key, fallback);
        }

        @Override public boolean getBoolean(String key, boolean fallback) {
            return (boolean) values.getOrDefault(key, fallback);
        }

        @Override public String getString(String key, String fallback) {
            return (String) values.getOrDefault(key, fallback);
        }

        @Override public Editor putBoolean(String key, boolean value) { values.put(key, value); return this; }
        @Override public Editor putInt(String key, int value) { values.put(key, value); return this; }
        @Override public Editor putLong(String key, long value) { values.put(key, value); return this; }
        @Override public Editor putString(String key, String value) { values.put(key, value); return this; }
        @Override public Editor remove(String key) { values.remove(key); return this; }
        @Override public Editor edit() { return this; }
        @Override public boolean commit() { return true; }
        @Override public void apply() { }
    }
}
