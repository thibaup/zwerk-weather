package com.zwerk.weather;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.Instant;

/** Offline regressions for OpenWeather precipitation rates, document shapes and coverage. */
public final class OpenWeatherPrecipitationTest {
    private static int checks;
    private static void check(boolean ok, String message) {
        checks++;
        if (!ok) throw new AssertionError(message);
    }
    private static void near(double actual, double expected, String message) {
        check(Math.abs(actual - expected) < 1e-4, message + ": " + actual + " vs " + expected);
    }

    public static void main(String[] args) throws Exception {
        trimsAtEveryMinuteOffset();
        joinsFullHourWithoutGaps();
        convertsRainAndSnowRatesButKeepsAccumulations();
        fillsInternalMinuteHolesAndReportsUnfilledGaps();
        ordersAndDeduplicatesMinuteSamples();
        System.out.println("Passed " + checks + " OpenWeather precipitation checks.");
    }

    private static void trimsAtEveryMinuteOffset() throws Exception {
        long base = 1_777_460_400L;
        for (int offset = 0; offset < 15; offset++) {
            long minuteDt = base + offset * 60L;
            JSONObject one = root(new JSONArray().put(new JSONObject().put("dt", minuteDt).put("precipitation", 6d)));
            JSONObject fifteen = root(new JSONArray().put(new JSONObject().put("dt", base)
                    .put("rain", new JSONObject().put("1h", 4d))));
            JSONArray segments = OpenWeatherClient.adaptMinute(one, fifteen).getJSONArray("segments");
            double coarseTotal = 0d;
            for (int i = 0; i < segments.length(); i++) {
                JSONObject segment = segments.getJSONObject(i);
                Instant start = Instant.parse(segment.getJSONObject("timeFrame").getString("startTime"));
                Instant end = Instant.parse(segment.getJSONObject("timeFrame").getString("endTime"));
                if (!start.equals(Instant.ofEpochSecond(minuteDt)) || end.getEpochSecond() - start.getEpochSecond() != 60L) {
                    coarseTotal += segment.getJSONObject("qpf").getDouble("quantity");
                }
            }
            near(coarseTotal, 1d - 1d / 15d, "15-minute hourly rate prorated around minute offset " + offset);
            check(segments.length() == (offset == 0 || offset == 14 ? 2 : 3), "trimmed intervals retained at offset " + offset);
            check(OpenWeatherClient.adaptMinute(one, fifteen).getBoolean("complete"), "all clipped pieces cover offset " + offset);
        }
    }

    private static void joinsFullHourWithoutGaps() throws Exception {
        long start = Instant.parse("2026-12-11T12:00:00Z").getEpochSecond();
        JSONArray minutes = new JSONArray();
        for (int i = 7; i < 67; i++) {
            minutes.put(new JSONObject().put("dt", start + i * 60L).put("precipitation", 0d));
        }
        JSONArray quarters = new JSONArray();
        for (int i = 0; i < 8; i++) {
            quarters.put(new JSONObject().put("dt", start + i * 900L)
                    .put("rain", new JSONObject().put("1h", 2d)));
        }
        JSONObject forecast = OpenWeatherClient.adaptMinute(root(minutes), root(quarters));
        JSONArray segments = forecast.getJSONArray("segments");
        long cursor = start;
        double total = 0d;
        for (int i = 0; i < segments.length(); i++) {
            JSONObject segment = segments.getJSONObject(i);
            JSONObject frame = segment.getJSONObject("timeFrame");
            long from = Instant.parse(frame.getString("startTime")).getEpochSecond();
            if (from != cursor) throw new AssertionError("gap or overlap at " + cursor);
            cursor = Instant.parse(frame.getString("endTime")).getEpochSecond();
            if (from == start + 67 * 60L) {
                check(cursor == start + 75 * 60L, "13:07 to 13:15 retained");
                near(qpf(segment), 2d * 8 / 60, "eight minutes of 2 mm/h");
                check("LIGHT".equals(segment.getString("intensity")), "2 mm/h stays light after clipping");
            }
            total += qpf(segment);
        }
        check(forecast.getBoolean("complete") && cursor == start + 7200L, "two hours covered continuously");
        near(total, 2d, "one hour of dry minutes and one hour at 2 mm/h");
    }

    private static void convertsRainAndSnowRatesButKeepsAccumulations() throws Exception {
        long base = 1_777_460_400L;
        JSONArray items = new JSONArray()
                .put(new JSONObject().put("dt", base).put("rain", new JSONObject().put("1h", 2d)))
                .put(new JSONObject().put("dt", base + 900L).put("snow", new JSONObject().put("1h", 4d)))
                .put(new JSONObject().put("dt", base + 1800L).put("rain", new JSONObject().put("15m", 0.75d)))
                .put(new JSONObject().put("dt", base + 2700L).put("snow", new JSONObject().put("15m", 1.25d)));
        JSONArray segments = OpenWeatherClient.adaptMinute(null, root(items)).getJSONArray("segments");
        near(qpf(segments.getJSONObject(0)), 0.5d, "rain 1h rate converted to 15-minute amount");
        near(qpf(segments.getJSONObject(1)), 1d, "snow 1h rate converted to 15-minute amount");
        near(segments.getJSONObject(1).getJSONObject("snowfallAmount").getDouble("quantity"), 1d,
                "snowfall amount follows converted rate");
        near(qpf(segments.getJSONObject(2)), 0.75d, "explicit rain 15m accumulation preserved");
        near(qpf(segments.getJSONObject(3)), 1.25d, "explicit snow 15m accumulation preserved");
        check("SNOW".equals(segments.getJSONObject(1).getString("type")), "snow rate identifies snow segment");
    }

    private static void fillsInternalMinuteHolesAndReportsUnfilledGaps() throws Exception {
        long base = 1_777_460_400L;
        JSONArray minuteItems = new JSONArray()
                .put(new JSONObject().put("dt", base).put("precipitation", 0d))
                .put(new JSONObject().put("dt", base + 120L).put("precipitation", 0d));
        JSONObject one = root(minuteItems);
        JSONObject noCoarse = OpenWeatherClient.adaptMinute(one, root(new JSONArray()));
        check(!noCoarse.getBoolean("complete"), "an internal minute gap is not complete");

        JSONObject withCoarse = OpenWeatherClient.adaptMinute(one, root(new JSONArray().put(
                new JSONObject().put("dt", base).put("rain", new JSONObject().put("15m", 1.5d)))));
        JSONArray segments = withCoarse.getJSONArray("segments");
        check(withCoarse.getBoolean("complete"), "coarse coverage fills minute holes");
        check(segments.length() == 4, "two minute samples, the hole, then the remaining twelve minutes");
        near(qpf(segments.getJSONObject(3)), 1.2d, "remaining twelve minutes receive the rest of the coarse amount");
        near(qpf(segments.getJSONObject(1)), 0.1d, "one-minute hole receives prorated coarse amount");
    }

    private static void ordersAndDeduplicatesMinuteSamples() throws Exception {
        long base = 1_777_460_400L;
        JSONArray items = new JSONArray()
                .put(new JSONObject().put("dt", base + 120L).put("precipitation", 3d))
                .put(new JSONObject().put("dt", base).put("precipitation", 3d))
                .put(new JSONObject().put("dt", base + 60L).put("precipitation", 3d))
                .put(new JSONObject().put("dt", base + 60L).put("precipitation", 9d));
        JSONArray segments = OpenWeatherClient.adaptMinute(root(items), root(new JSONArray())).getJSONArray("segments");
        check(segments.length() == 3, "duplicate minute samples removed");
        check(Instant.parse(segments.getJSONObject(0).getJSONObject("timeFrame").getString("startTime"))
                        .isBefore(Instant.parse(segments.getJSONObject(1).getJSONObject("timeFrame").getString("startTime")))
                        && Instant.parse(segments.getJSONObject(1).getJSONObject("timeFrame").getString("startTime"))
                        .isBefore(Instant.parse(segments.getJSONObject(2).getJSONObject("timeFrame").getString("startTime"))),
                "minute segments sorted by time");
    }

    private static JSONObject root(JSONArray data) throws Exception {
        return new JSONObject().put("timezone", "UTC").put("timezone_offset", 0).put("data", data);
    }
    private static double qpf(JSONObject segment) throws Exception {
        return segment.getJSONObject("qpf").getDouble("quantity");
    }
}
