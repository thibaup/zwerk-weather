package com.zwerk.weather;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.YearMonth;
import java.time.ZonedDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;
import org.json.JSONObject;

public final class GoogleWeatherSkuTest {
    private static int status = 200, calls;
    private static String body = "{}";
    private static int checks;
    private static final String KEY = "fixture-google-key";
    private static final String WEATHER = "https://weather.googleapis.com/v1/currentConditions:lookup";
    private static final String MINUTES = "https://weather.googleapis.com/v1/forecast/minutes:lookup";
    private static final String ALERTS = "https://weather.googleapis.com/v1/publicAlerts:lookup";
    private static final ApiRequestBudgetManager.Category ESS = ApiRequestBudgetManager.Category.WEATHER_ESSENTIALS;
    private static final ApiRequestBudgetManager.Category PRO = ApiRequestBudgetManager.Category.WEATHER_PRO;

    public static void main(String[] args) throws Exception {
        migration();
        profiles();
        responses();
        System.out.println("Passed " + checks + " Google weather SKU and fallback checks.");
    }

    private static void migration() {
        TestContext ctx = new TestContext();
        ZonedDateTime now = ZonedDateTime.now(ZoneId.of("America/Los_Angeles"));
        String id = ApiKeyPool.keyId(KEY);
        SharedPreferences.Editor old = ctx.getSharedPreferences("api_request_budgets_v1", 0).edit();
        old.putString("profile", "custom").putString("counter_day", java.time.LocalDate.now().toString())
                .putString("counter_month_pacific", YearMonth.from(now).toString())
                .putString("tracked_key_ids", id).putInt("count_day_weather", 72)
                .putInt("count_month_weather", 2287).putInt("count_day_weather_k_" + id, 60)
                .putInt("count_month_weather_k_" + id, 2000).putInt("limit_day_weather", 1000)
                .putInt("limit_month_weather", 10000).commit();
        ApiRequestBudgetManager.Usage ess = ApiRequestBudgetManager.usage(ctx, ESS);
        ApiRequestBudgetManager.Usage pro = ApiRequestBudgetManager.usage(ctx, PRO);
        int days = YearMonth.from(now).lengthOfMonth(), day = now.getDayOfMonth();
        int pacing = 5000 * day / days - 5000 * (day - 1) / days;
        check(ess.month == 0 && pro.month == 0 && ess.legacyMonth == 2287 && pro.legacyMonth == 2287,
                "old mixed counts remain unclassified");
        check(ess.limits.monthly == 10000 && ess.limits.daily == 1000, "Essentials keeps old custom limits");
        check(pro.limits.monthly == 5000 && pro.limits.daily == pacing, "migrated Pro is capped and paced");
        check(ApiRequestBudgetManager.usageForKey(ctx, PRO, KEY).legacyMonth == 2287, "key plus unassigned reserve");
        check(ApiRequestBudgetManager.usageForKey(ctx, PRO, "other").legacyMonth == 287, "unassigned reserve for other keys");
        check(ApiRequestBudgetManager.tryAcquireForKey(ctx, PRO, KEY).allowed, "Pro can use remaining capacity");
        check(ApiRequestBudgetManager.tryAcquireForKey(ctx, ESS, KEY).allowed, "Essentials independent of Pro");
        check(ApiRequestBudgetManager.usage(ctx, PRO).month == 1, "only new Pro requests count as Pro");
        check(ApiRequestBudgetManager.usage(ctx, ESS).month == 1, "only new Essentials requests count as Essentials");
        SharedPreferences.Editor rollover = ctx.getSharedPreferences("api_request_budgets_v1", 0).edit();
        rollover.putString("counter_day", "old-day").commit();
        check(ApiRequestBudgetManager.usage(ctx, PRO).legacyToday == 0
                && ApiRequestBudgetManager.usage(ctx, PRO).legacyMonth == 2287, "daily reserve rolls independently");
        rollover.putString("counter_month_pacific", "old-month").commit();
        check(ApiRequestBudgetManager.usage(ctx, PRO).legacyMonth == 0
                && ApiRequestBudgetManager.usageForKey(ctx, PRO, KEY).legacyMonth == 0, "monthly reserve rolls for keys");
        ApiRequestBudgetManager.saveCustomLimits(ctx, ApiRequestBudgetManager.Category.POLLEN, 20, 200);
        check(ApiRequestBudgetManager.usage(ctx, PRO).limits.daily == pacing, "unrelated edits retain migrated pacing");
        ApiRequestBudgetManager.saveCustomLimits(ctx, PRO, 999, 8000);
        check(ApiRequestBudgetManager.usage(ctx, PRO).limits.monthly == 8000, "explicit Pro edits are respected");
        ApiRequestBudgetManager.resetUsage(ctx);
        check(ApiRequestBudgetManager.usage(ctx, PRO).legacyMonth == 0
                && ApiRequestBudgetManager.usageForKey(ctx, PRO, KEY).legacyToday == 0, "reset clears reserves");
    }

    private static void profiles() {
        TestContext ctx = new TestContext();
        ApiRequestBudgetManager.applyProfile(ctx, ApiRequestBudgetManager.PROFILE_GOOGLE_FREE);
        check(ApiRequestBudgetManager.usage(ctx, ESS).limits.monthly == 10000, "free Essentials");
        check(ApiRequestBudgetManager.usage(ctx, PRO).limits.monthly == 5000, "free Pro");
        ApiRequestBudgetManager.applyProfile(ctx, ApiRequestBudgetManager.PROFILE_CONSERVATIVE);
        check(ApiRequestBudgetManager.usage(ctx, ESS).limits.monthly == 8000, "conservative Essentials");
        check(ApiRequestBudgetManager.usage(ctx, PRO).limits.monthly == 4000, "conservative Pro");
        check(BackgroundWeatherRequest.category(MINUTES + "?pageToken=x") == PRO, "minutes SKU");
        check(BackgroundWeatherRequest.category(ALERTS) == ESS
                && BackgroundWeatherRequest.category(WEATHER) == ESS
                && BackgroundWeatherRequest.category("https://weather.googleapis.com/v1/forecast/hours:lookup") == ESS,
                "other weather endpoints are Essentials");
    }

    private static void responses() throws Exception {
        URL.setURLStreamHandlerFactory(protocol -> !protocol.equals("https") ? null : new URLStreamHandler() {
            @Override protected URLConnection openConnection(URL url) {
                return new HttpURLConnection(url) {
                    @Override public int getResponseCode() { calls++; return status; }
                    @Override public InputStream getInputStream() { return stream(body); }
                    @Override public InputStream getErrorStream() { return stream(body); }
                    @Override public void disconnect() { }
                    @Override public boolean usingProxy() { return false; }
                    @Override public void connect() { }
                };
            }
        });
        TestContext ctx = new TestContext();
        status = 403; body = "RATE_LIMIT_EXCEEDED";
        try { request(ctx, ALERTS); throw new AssertionError("Expected access fallback"); }
        catch (GoogleWeatherQuota.AccessException expected) { checks++; }
        check(!GoogleWeatherQuota.isServerCoolingDown(ctx, KEY, ESS), "alert 403 does not block Essentials quota");
        status = 200; body = "{}";
        check(request(ctx, WEATHER) != null, "weather still works after alert 403");
        status = 401; body = "UNAUTHENTICATED";
        try { request(ctx, MINUTES); throw new AssertionError("Expected minute fallback"); }
        catch (GoogleWeatherQuota.AccessException expected) { checks++; }
        int before = calls;
        try { request(ctx, MINUTES); throw new AssertionError("Expected cached denial"); }
        catch (GoogleWeatherQuota.AccessException expected) { checks++; }
        check(calls == before, "denied endpoint is not retried during cooldown");
        status = 200; body = "{}";
        check(request(ctx, WEATHER) != null, "minutes denial leaves weather working");
        GoogleWeatherQuota.recordAccessDenied(ctx, KEY, "air_quality");
        GoogleWeatherQuota.recordAccessDenied(ctx, KEY, "pollen");
        check(!GoogleWeatherQuota.isAccessCoolingDown(ctx, KEY, "weather_forecast"), "optional denials isolated");
        status = 429; body = "RESOURCE_EXHAUSTED";
        String daily = "https://weather.googleapis.com/v1/forecast/days:lookup";
        try { request(ctx, daily); throw new AssertionError("Expected quota exception"); }
        catch (GoogleWeatherQuota.LimitException expected) { checks++; }
        check(!GoogleWeatherQuota.isServerCoolingDown(ctx, KEY, PRO), "Essentials quota does not block Pro");
        for (String endpoint : new String[] {
                "https://airquality.googleapis.com/v1/currentConditions:lookup",
                "https://pollen.googleapis.com/v1/forecast:lookup"}) {
            TestContext optional = new TestContext();
            status = 403; body = "RESOURCE_EXHAUSTED";
            String result = GoogleWeatherQuota.withAccessFallback(
                    () -> request(optional, endpoint).toString(), () -> "open-meteo");
            check(result.equals("open-meteo"), "optional quota-shaped 403 uses Open-Meteo");
            check(!GoogleWeatherQuota.isServerCoolingDown(optional, KEY, ESS), "optional 403 leaves weather available");
        }
        TestContext limited = new TestContext();
        status = 429; body = "RESOURCE_EXHAUSTED";
        try {
            GoogleWeatherQuota.withAccessFallback(() -> request(limited, WEATHER),
                    () -> { throw new AssertionError("429 must retain quota handling"); });
            throw new AssertionError("Expected quota exception");
        } catch (GoogleWeatherQuota.LimitException expected) { checks++; }
        TestContext pages = new TestContext();
        int[] page = {0};
        try {
            PrecipitationForecast.loadGoogle("", 50, 4, java.time.Instant.now(), Duration.ofHours(1), url -> {
                if (page[0]++ == 0) return new JSONObject().put("nextPageToken", "next");
                throw new GoogleWeatherQuota.AccessException();
            });
            throw new AssertionError("A later page denial must trigger whole forecast fallback");
        } catch (GoogleWeatherQuota.AccessException expected) { checks++; }
    }

    private static JSONObject request(Context ctx, String address) throws Exception {
        return BackgroundWeatherRequest.request(ctx, address, DiagnosticLog.Area.WEATHER, KEY);
    }
    private static InputStream stream(String value) { return new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8)); }
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); checks++; }

    private static final class TestContext extends Context {
        private final Map<String, Prefs> prefs = new HashMap<>();
        TestContext() { super(null); }
        @Override public SharedPreferences getSharedPreferences(String name, int mode) {
            return prefs.computeIfAbsent(name, unused -> new Prefs());
        }
    }
    private static final class Prefs implements SharedPreferences, SharedPreferences.Editor {
        private final Map<String, Object> values = new HashMap<>();
        public String getString(String k, String d) { return (String) values.getOrDefault(k, d); }
        public int getInt(String k, int d) { return (int) values.getOrDefault(k, d); }
        public long getLong(String k, long d) { return (long) values.getOrDefault(k, d); }
        public boolean getBoolean(String k, boolean d) { return (boolean) values.getOrDefault(k, d); }
        public Editor edit() { return this; }
        public Editor putString(String k, String v) { values.put(k, v); return this; }
        public Editor putInt(String k, int v) { values.put(k, v); return this; }
        public Editor putLong(String k, long v) { values.put(k, v); return this; }
        public Editor putBoolean(String k, boolean v) { values.put(k, v); return this; }
        public Editor remove(String k) { values.remove(k); return this; }
        public boolean commit() { return true; }
        public void apply() { }
    }
}
