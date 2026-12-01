package com.zwerk.weather;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;

/** Summarizes Google Pollen API responses, preserving valid out-of-season forecasts. */
final class GooglePollenParser {
    private GooglePollenParser() { }

    static OptionalDataState parseResponse(
            JSONObject response, int generation, double lat, double lon, String language) {
        JSONArray dailyInfo = response == null ? null : response.optJSONArray("dailyInfo");
        JSONObject today = dailyInfo == null || dailyInfo.length() == 0
                ? null : dailyInfo.optJSONObject(0);
        if (today == null || !hasAnyPollenMetadata(dailyInfo)) {
            JSONObject marker = new JSONObject();
            try { marker.put("_noData", true); } catch (Exception ignored) { }
            return new OptionalDataState(generation, lat, lon, language,
                    false, false, "Unavailable", "Pollen has no data", marker);
        }
        DaySummary summary = summarizeDay(today);
        if (summary == null) {
            return new OptionalDataState(generation, lat, lon, language,
                    false, true, "Out of season", "No in-season pollen index.", response);
        }
        return new OptionalDataState(generation, lat, lon, language,
                false, true, summary.value, summary.accessibility, response);
    }

    static String summarizeDayValue(JSONObject day) {
        DaySummary summary = summarizeDay(day);
        return summary == null ? null : summary.value;
    }

    private static boolean hasAnyPollenMetadata(JSONArray dailyInfo) {
        if (dailyInfo == null) return false;
        for (int i = 0; i < dailyInfo.length(); i++) {
            if (hasDayEntries(dailyInfo.optJSONObject(i))) return true;
        }
        return false;
    }

    private static boolean hasDayEntries(JSONObject day) {
        if (day == null) return false;
        JSONArray types = day.optJSONArray("pollenTypeInfo");
        if (types != null && types.length() > 0) return true;
        JSONArray plants = day.optJSONArray("plantInfo");
        return plants != null && plants.length() > 0;
    }

    private static DaySummary summarizeDay(JSONObject day) {
        if (!hasDayEntries(day)) return null;
        JSONArray types = day.optJSONArray("pollenTypeInfo");
        int maxValue = Integer.MIN_VALUE;
        String category = "";
        boolean anyInSeason = false;
        ArrayList<String> dominant = new ArrayList<>();
        if (types != null) {
            for (int i = 0; i < types.length(); i++) {
                JSONObject type = types.optJSONObject(i);
                if (type == null) continue;
                if (type.optBoolean("inSeason", false)) anyInSeason = true;
                JSONObject index = type.optJSONObject("indexInfo");
                if (index == null || !index.has("value") || index.isNull("value")) continue;
                int value = index.optInt("value", Integer.MIN_VALUE);
                if (value == Integer.MIN_VALUE) continue;
                String typeName = firstNonEmpty(
                        trimmedString(type, "displayName"),
                        trimmedString(type, "code"));
                if (value > maxValue) {
                    maxValue = value;
                    category = trimmedString(index, "category");
                    dominant.clear();
                    if (!typeName.isEmpty()) dominant.add(typeName);
                } else if (value == maxValue && !typeName.isEmpty()) {
                    dominant.add(typeName);
                    if (category.isEmpty()) category = trimmedString(index, "category");
                }
            }
        }
        if (maxValue == Integer.MIN_VALUE) {
            return new DaySummary(
                    anyInSeason ? "No index" : "Out of season",
                    anyInSeason ? "Pollen index unavailable today" : "No in-season pollen index.");
        }
        StringBuilder dominantText = new StringBuilder();
        if (maxValue > 0) {
            for (int i = 0; i < dominant.size() && i < 3; i++) {
                if (dominantText.length() > 0) dominantText.append(" · ");
                dominantText.append(dominant.get(i));
            }
        }
        String level = category.isEmpty() ? Integer.toString(maxValue) : category + " " + maxValue;
        String value = dominantText.length() == 0 ? level : level + "\n" + dominantText;
        String accessibility = "Today's highest Universal Pollen Index " + maxValue
                + (category.isEmpty() ? "" : ", " + category)
                + (dominantText.length() == 0 ? "" : ". Dominant pollen types " + dominantText);
        return new DaySummary(value, accessibility);
    }

    private static String trimmedString(JSONObject object, String key) {
        if (object == null || key == null || object.isNull(key)) return "";
        String raw = object.optString(key, "");
        return raw == null ? "" : raw.trim();
    }

    private static String firstNonEmpty(String first, String second) {
        if (first != null && !first.isEmpty()) return first;
        return second == null ? "" : second;
    }

    private static final class DaySummary {
        final String value;
        final String accessibility;

        DaySummary(String value, String accessibility) {
            this.value = value;
            this.accessibility = accessibility;
        }
    }
}
