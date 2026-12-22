package com.zwerk.weather;

import org.json.JSONArray;
import org.json.JSONObject;

/** Plain JVM regression tests for alert adaptation and expiry filtering. */
public final class WeatherAlertsTest {
    private static int checks;

    public static void main(String[] args) throws Exception {
        localizedDescriptionsAndTagFallback();
        severityIsExplicitOnly();
        expiredAlertsAreFilteredAndExpiryIsScheduled();
        System.out.println("Weather alerts: " + checks + " checks passed");
    }

    private static void localizedDescriptionsAndTagFallback() throws Exception {
        JSONArray raw = new JSONArray().put(new JSONObject()
                .put("id", "multilingual")
                .put("event", "")
                .put("tags", new JSONArray().put("Wind"))
                .put("description", new JSONArray()
                        .put(new JSONObject().put("lang", "en").put("description", "Strong winds"))
                        .put(new JSONObject().put("lang", "fr").put("description", "Vents violents"))));

        JSONObject fr = onlyAdapted(raw, "fr-FR");
        equal("Vents violents", fr.getString("description"), "base locale description");
        equal("Wind", fr.getJSONObject("alertTitle").getString("text"), "tag fills missing event title");

        JSONObject en = onlyAdapted(raw, "en-US");
        equal("Strong winds", en.getString("description"), "English base locale description");
        JSONObject fallback = onlyAdapted(raw, "de-DE");
        equal("Strong winds", fallback.getString("description"), "unavailable locale uses readable fallback");

        JSONArray variants = new JSONArray().put(new JSONObject().put("event", "Wind").put("id", 42)
                .put("description", new JSONArray()
                        .put(new JSONObject().put("language", "fr").put("description", "Vent"))
                        .put(new JSONObject().put("language", "fr-FR").put("description", "France"))
                        .put(new JSONObject().put("language", "fr-BE").put("description", "Belgique"))));
        equal("Vent", onlyAdapted(variants, "fr-CA").getString("description"), "prefer plain base locale");
        equal("Belgique", onlyAdapted(variants, "fr-BE").getString("description"), "prefer exact region");
        equal("42", onlyAdapted(variants, "fr").getString("alertId"), "numeric provider ID retained");

        JSONArray plain = new JSONArray().put(new JSONObject()
                .put("event", "Fog")
                .put("description", "Reduced visibility"));
        equal("Reduced visibility", onlyAdapted(plain, "en").getString("description"), "plain string description preserved");
    }

    private static void severityIsExplicitOnly() throws Exception {
        JSONArray raw = new JSONArray()
                .put(new JSONObject().put("event", "Fog").put("description", "Reduced visibility"))
                .put(new JSONObject().put("event", "Flood warning").put("severity", "severe"))
                .put(new JSONObject().put("event", "Storm").put("severity", "catastrophic"));
        JSONArray alerts = WeatherAlerts.adaptOpenWeather(raw, "en").getJSONArray("weatherAlerts");
        check(!alerts.getJSONObject(0).has("severity"), "no inferred severity for red fragment");
        equal("SEVERE", alerts.getJSONObject(1).getString("severity"), "supported explicit severity retained");
        check(!alerts.getJSONObject(2).has("severity"), "unsupported severity omitted");
    }

    private static void expiredAlertsAreFilteredAndExpiryIsScheduled() throws Exception {
        long now = 1_800_000_000_000L;
        JSONArray alerts = new JSONArray()
                .put(expiring("soon", now + 60_000L))
                .put(expiring("later", now + 300_000L))
                .put(new JSONObject().put("alertId", "no-expiry"))
                .put(new JSONObject().put("alertId", "unreadable").put("expirationTime", "tomorrow-ish"))
                .put(expiring("already-expired", now));

        JSONArray active = WeatherAlerts.active(alerts, now);
        equal(4, active.length(), "expired item excluded while missing or unreadable expiration stays active");
        equal("soon", active.getJSONObject(0).getString("alertId"), "first active alert retained");
        equal("later", active.getJSONObject(1).getString("alertId"), "later active alert retained");
        equal(now + 60_000L, WeatherAlerts.nextExpiryMillis(alerts, now), "nearest future expiration returned");

        JSONArray noFutureExpiry = new JSONArray()
                .put(expiring("past", now - 1L))
                .put(new JSONObject().put("alertId", "missing"));
        equal(Long.MAX_VALUE, WeatherAlerts.nextExpiryMillis(noFutureExpiry, now), "no future readable expiration sentinel");
        equal(0, WeatherAlerts.active(null, now).length(), "null alerts produce empty array");
    }

    private static JSONObject onlyAdapted(JSONArray raw, String language) throws Exception {
        return WeatherAlerts.adaptOpenWeather(raw, language).getJSONArray("weatherAlerts").getJSONObject(0);
    }

    private static JSONObject expiring(String id, long millis) throws Exception {
        return new JSONObject().put("alertId", id).put("expirationTime", java.time.Instant.ofEpochMilli(millis).toString());
    }

    private static void check(boolean value, String message) {
        checks++;
        if (!value) throw new AssertionError(message);
    }

    private static void equal(Object expected, Object actual, String message) {
        checks++;
        if (!expected.equals(actual)) throw new AssertionError(message + ": expected " + expected + ", got " + actual);
    }
}
