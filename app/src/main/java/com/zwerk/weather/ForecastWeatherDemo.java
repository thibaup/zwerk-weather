package com.zwerk.weather;

import org.json.JSONException;
import org.json.JSONObject;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** In-memory hourly weather fixtures for the forecast rendering demo. */
public final class ForecastWeatherDemo {
    private static final String[][] STAGES = {
            {"RAIN", "Drizzle", "0.2", "25"},
            {"RAIN", "Light rain", "0.8", "45"},
            {"RAIN", "Moderate rain", "2.4", "70"},
            {"RAIN", "Heavy rain", "6.5", "95"},
            {"SNOW", "Light snow", "0.4", "35"},
            {"SNOW", "Moderate snow", "1.2", "65"},
            {"SNOW", "Heavy snow", "3.0", "90"},
            {"CLEAR", "Clear sky", "0", "0"},
            {"PARTLY_CLOUDY", "Partly cloudy", "0", "5"},
            {"CLOUDY", "Cloudy", "0", "10"},
            {"FOG", "Fog", "0", "5"},
            {"THUNDERSTORM", "Thunderstorm", "4.0", "85"},
            {"SLEET", "Mixed rain and snow", "1.5", "60"},
            {"RAIN", "Light rain", "0.5", "40"},
            {"RAIN", "Moderate rain", "1.8", "65"},
            {"RAIN", "Heavy rain", "5.0", "90"},
            {"SNOW", "Light snow", "0.3", "40"},
            {"SNOW", "Moderate snow", "1.0", "70"},
            {"SNOW", "Heavy snow", "2.6", "95"},
            {"PARTLY_CLOUDY", "Partly cloudy", "0", "10"},
            {"CLOUDY", "Cloudy", "0", "15"},
            {"CLEAR", "Clear sky", "0", "0"},
            {"FOG", "Fog", "0", "10"},
            {"SLEET", "Mixed rain and snow", "1.0", "55"}
    };

    private ForecastWeatherDemo() { }

    /** Returns each elapsed one-hour interval contained in the requested local date. */
    public static List<JSONObject> todayHours(LocalDate date, ZoneId zone) {
        Objects.requireNonNull(date, "date");
        Objects.requireNonNull(zone, "zone");

        Instant start = date.atStartOfDay(zone).toInstant();
        Instant end = date.plusDays(1).atStartOfDay(zone).toInstant();
        List<JSONObject> hours = new ArrayList<>();
        int index = 0;
        for (Instant hourStart = start; hourStart.isBefore(end);
             hourStart = hourStart.plusSeconds(3600)) {
            Instant hourEnd = hourStart.plusSeconds(3600);
            if (hourEnd.isAfter(end)) hourEnd = end;
            String[] stage = STAGES[index % STAGES.length];
            int localHour = hourStart.atZone(zone).getHour();
            boolean daytime = localHour >= 6 && localHour < 18;
            hours.add(hour(hourStart, hourEnd, stage, daytime, index));
            index++;
        }
        return hours;
    }

    private static JSONObject hour(Instant start, Instant end, String[] stage,
                                   boolean daytime, int index) {
        try {
            JSONObject hour = new JSONObject();
            JSONObject interval = new JSONObject();
            interval.put("startTime", start.toString());
            interval.put("endTime", end.toString());
            hour.put("interval", interval);

            JSONObject temperature = new JSONObject();
            int degrees = 7 + (index % 10) - (daytime ? 0 : 3);
            temperature.put("degrees", degrees);
            temperature.put("value", degrees);
            temperature.put("unit", "CELSIUS");
            hour.put("temperature", temperature);

            JSONObject condition = new JSONObject();
            condition.put("type", stage[0]);
            JSONObject description = new JSONObject();
            description.put("text", stage[1]);
            condition.put("description", description);
            hour.put("weatherCondition", condition);
            hour.put("isDaytime", daytime);

            JSONObject precipitation = new JSONObject();
            JSONObject probability = new JSONObject();
            probability.put("percent", Integer.parseInt(stage[3]));
            precipitation.put("probability", probability);
            JSONObject qpf = new JSONObject();
            qpf.put("quantity", Double.parseDouble(stage[2]));
            qpf.put("unit", "MILLIMETERS");
            precipitation.put("qpf", qpf);
            hour.put("precipitation", precipitation);
            return hour;
        } catch (JSONException exception) {
            throw new IllegalStateException("Could not create weather demo fixture", exception);
        }
    }
}
