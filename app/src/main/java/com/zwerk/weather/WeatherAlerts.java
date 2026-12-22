package com.zwerk.weather;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Locale;

/** Helpers for adapting and filtering normalized weather alerts. */
final class WeatherAlerts {
    private WeatherAlerts() {}

    static JSONObject adaptOpenWeather(JSONArray rawAlerts, String language) throws Exception {
        JSONObject out = new JSONObject();
        JSONArray adapted = new JSONArray();
        if (rawAlerts != null) {
            for (int i = 0; i < rawAlerts.length(); i++) {
                JSONObject raw = rawAlerts.optJSONObject(i);
                if (raw == null) continue;
                JSONObject msg = raw.optJSONObject("msg");
                if (msg == null) msg = raw;

                String event = firstNonEmpty(string(msg.opt("event")), string(raw.opt("event")));
                String description = localizedDescription(msg.opt("description"), language);
                if (description.isEmpty()) description = localizedDescription(raw.opt("description"), language);
                String tag = firstTag(msg.opt("tags"));
                if (tag.isEmpty()) tag = firstTag(raw.opt("tags"));
                if (event.isEmpty()) event = tag;
                if (event.isEmpty() && description.isEmpty()) continue;

                JSONObject alert = new JSONObject();
                long startSec = firstPositiveLong(msg.opt("start"), raw.opt("start"));
                String id = firstNonEmpty(raw.isNull("id") ? "" : raw.optString("id", ""), event + ":" + startSec);
                alert.put("alertId", id);
                alert.put("eventType", event.isEmpty()
                        ? "WEATHER_ALERT" : event.toUpperCase(Locale.ROOT).replace(' ', '_'));
                String severity = supportedSeverity(firstNonEmpty(
                        string(msg.opt("severity")), string(raw.opt("severity"))));
                if (!severity.isEmpty()) alert.put("severity", severity);
                JSONObject title = new JSONObject();
                title.put("text", event.isEmpty() ? "Weather alert" : event);
                alert.put("alertTitle", title);
                if (!description.isEmpty()) alert.put("description", description);
                if (startSec > 0L) alert.put("effectiveTime", Instant.ofEpochSecond(startSec).toString());
                long endSec = firstPositiveLong(msg.opt("end"), raw.opt("end"));
                if (endSec > 0L) alert.put("expirationTime", Instant.ofEpochSecond(endSec).toString());

                String sender = firstNonEmpty(string(msg.opt("sender_name")), string(raw.opt("sender_name")));
                if (!sender.isEmpty()) {
                    JSONObject source = new JSONObject();
                    source.put("name", sender);
                    alert.put("dataSource", source);
                }
                adapted.put(alert);
            }
        }
        out.put("weatherAlerts", adapted);
        return out;
    }

    /** Returns active alerts, retaining entries whose expiration cannot be read. */
    static JSONArray active(JSONArray alerts, long nowMillis) {
        JSONArray result = new JSONArray();
        if (alerts == null) return result;
        for (int i = 0; i < alerts.length(); i++) {
            JSONObject alert = alerts.optJSONObject(i);
            if (alert == null) continue;
            Long expiry = expirationMillis(alert);
            if (expiry == null || expiry > nowMillis) result.put(alert);
        }
        return result;
    }

    /** Returns the next future, parseable expiration, or Long.MAX_VALUE when none exists. */
    static long nextExpiryMillis(JSONArray alerts, long nowMillis) {
        long next = Long.MAX_VALUE;
        if (alerts == null) return next;
        for (int i = 0; i < alerts.length(); i++) {
            JSONObject alert = alerts.optJSONObject(i);
            if (alert == null) continue;
            Long expiry = expirationMillis(alert);
            if (expiry != null && expiry > nowMillis && expiry < next) next = expiry;
        }
        return next;
    }

    static Long expirationMillis(JSONObject alert) {
        String value = string(alert.opt("expirationTime")).trim();
        if (value.isEmpty()) return null;
        try { return Instant.parse(value).toEpochMilli(); }
        catch (RuntimeException ignored) {
            try { return OffsetDateTime.parse(value).toInstant().toEpochMilli(); }
            catch (RuntimeException ignoredAgain) { return null; }
        }
    }

    private static String localizedDescription(Object value, String language) {
        if (value instanceof String) return ((String) value).trim();
        if (!(value instanceof JSONArray)) return "";
        JSONArray descriptions = (JSONArray) value;
        String wanted = language == null ? "" : language.trim().replace('_', '-').toLowerCase(Locale.ROOT);
        String base = wanted;
        int separator = base.indexOf('-');
        if (separator >= 0) base = base.substring(0, separator);
        String firstReadable = "";
        String baseMatch = "";
        String regionalMatch = "";
        for (int i = 0; i < descriptions.length(); i++) {
            JSONObject item = descriptions.optJSONObject(i);
            if (item == null) continue;
            String text = firstNonEmpty(string(item.opt("description")), string(item.opt("text")), string(item.opt("value")));
            if (text.isEmpty()) continue;
            if (firstReadable.isEmpty()) firstReadable = text;
            String tag = firstNonEmpty(string(item.opt("lang")), string(item.opt("language")), string(item.opt("locale")))
                    .trim().replace('_', '-').toLowerCase(Locale.ROOT);
            if (!wanted.isEmpty() && tag.equals(wanted)) return text;
            int tagSeparator = tag.indexOf('-');
            String itemBase = tagSeparator >= 0 ? tag.substring(0, tagSeparator) : tag;
            if (!base.isEmpty() && base.equals(tag) && baseMatch.isEmpty()) baseMatch = text;
            if (!base.isEmpty() && base.equals(itemBase) && regionalMatch.isEmpty()) regionalMatch = text;
        }
        return firstNonEmpty(baseMatch, regionalMatch, firstReadable);
    }

    private static String firstTag(Object value) {
        if (!(value instanceof JSONArray)) return "";
        JSONArray tags = (JSONArray) value;
        for (int i = 0; i < tags.length(); i++) {
            Object item = tags.opt(i);
            String tag = item instanceof JSONObject
                    ? firstNonEmpty(string(((JSONObject) item).opt("value")), string(((JSONObject) item).opt("name")))
                    : string(item);
            if (!tag.isEmpty()) return tag;
        }
        return "";
    }

    private static String supportedSeverity(String raw) {
        String value = raw.trim().toUpperCase(Locale.ROOT);
        return ("EXTREME".equals(value) || "SEVERE".equals(value)
                || "MODERATE".equals(value) || "MINOR".equals(value)) ? value : "";
    }

    private static long firstPositiveLong(Object first, Object second) {
        long value = positiveLong(first);
        return value > 0L ? value : positiveLong(second);
    }

    private static long positiveLong(Object value) {
        if (value instanceof Number) return ((Number) value).longValue();
        if (value instanceof String) {
            try { return Long.parseLong(((String) value).trim()); }
            catch (NumberFormatException ignored) { return 0L; }
        }
        return 0L;
    }

    private static String string(Object value) {
        return value instanceof String ? ((String) value).trim() : "";
    }

    private static String firstNonEmpty(String... values) {
        for (String value : values) if (value != null && !value.trim().isEmpty()) return value.trim();
        return "";
    }
}
