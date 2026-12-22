package com.zwerk.weather;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

public final class GoogleWeatherQuotaTest {
    private static int checks;

    public static void main(String[] args) throws Exception {
        check(GoogleWeatherQuota.isServerQuotaError(429, ""), "429 is quota-related");
        check(GoogleWeatherQuota.isServerQuotaError(403, "rateLimitExceeded"), "legacy quota reason");
        check(GoogleWeatherQuota.isServerQuotaError(403, "RESOURCE_EXHAUSTED"), "RPC quota reason");
        check(!GoogleWeatherQuota.isServerQuotaError(403, "API_KEY_INVALID"), "authentication stays distinct");
        check(!GoogleWeatherQuota.isServerQuotaError(503, "UNAVAILABLE"), "service errors stay distinct");

        Context context = new TestContext();
        String key = "fixture-primary";
        check(!GoogleWeatherQuota.shouldUseFallback(context, key), "Google is preferred by default");
        GoogleWeatherQuota.recordServerLimit(context, key, "60");
        check(GoogleWeatherQuota.shouldUseFallback(context, key), "server retry delay activates fallback");
        check(!GoogleWeatherQuota.shouldUseFallback(context, "fixture-other"), "server delay is key-specific");
        GoogleWeatherQuota.recordServerLimit(context, key, "0");
        check(GoogleWeatherQuota.shouldUseFallback(context, key), "a shorter retry delay cannot replace an active delay");
        String recovered = "fixture-recovered";
        GoogleWeatherQuota.recordServerLimit(context, recovered, "0");
        check(!GoogleWeatherQuota.shouldUseFallback(context, recovered), "expired retry delay restores Google");
        GoogleWeatherQuota.recordServerLimit(context, "fixture-implicit", null);
        check(GoogleWeatherQuota.shouldUseFallback(context, "fixture-implicit"), "missing retry header uses a cooldown");

        ApiRequestBudgetManager.Category weather = ApiRequestBudgetManager.Category.WEATHER_ESSENTIALS;
        ApiRequestBudgetManager.saveCustomLimits(context, weather, 1, 1);
        check(ApiRequestBudgetManager.tryAcquire(context, weather).allowed, "first Google request is allowed");
        check(GoogleWeatherQuota.shouldUseFallback(context, recovered), "local quota activates fallback");
        ApiRequestBudgetManager.resetUsage(context);
        check(!GoogleWeatherQuota.shouldUseFallback(context, recovered), "local budget reset restores Google");

        Instant now = Instant.parse("2026-11-30T12:00:00Z");
        JSONObject interval = new JSONObject().put("startTime", now.toString())
                .put("endTime", now.plusSeconds(60).toString());
        JSONObject first = new JSONObject().put("nextPageToken", "next")
                .put("segments", new JSONArray().put(new JSONObject().put("timeFrame", interval)));
        try {
            PrecipitationForecast.loadGoogle("", 50, 4, now, Duration.ofHours(1), url -> {
                if (!url.contains("pageToken=")) return first;
                throw new GoogleWeatherQuota.LimitException("fixture quota");
            });
            throw new AssertionError("A second page quota error should switch the whole forecast");
        } catch (GoogleWeatherQuota.LimitException expected) {
            checks++;
        }
        System.out.println("Passed " + checks + " Google Weather quota checks.");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }

    private static final class TestContext extends Context {
        private final Map<String, TestPreferences> preferences = new HashMap<>();

        TestContext() { super(null); }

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
        @Override public Editor putInt(String key, int value) {
            values.put(key, value);
            return this;
        }

        @Override public Editor putLong(String key, long value) {
            values.put(key, value);
            return this;
        }

        @Override public Editor putString(String key, String value) {
            values.put(key, value);
            return this;
        }

        @Override public Editor remove(String key) {
            values.remove(key);
            return this;
        }

        @Override public Editor edit() { return this; }
        @Override public boolean commit() { return true; }
        @Override public void apply() { }
    }
}
