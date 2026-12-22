package com.zwerk.weather;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeMap;

/** Adapts OpenWeather one-minute and fifteen-minute precipitation into covered intervals. */
final class OpenWeatherPrecipitation {
    private static final long MINUTE_SECONDS = 60L;
    private static final long FIFTEEN_MINUTES_SECONDS = 15L * MINUTE_SECONDS;

    private OpenWeatherPrecipitation() {}

    static JSONObject adapt(JSONObject oneMinRaw, JSONObject fifteenMinRaw, JSONObject out) throws Exception {
        JSONArray segments = new JSONArray();
        out.put("segments", segments);

        // A TreeMap also gives deterministic ordering and drops duplicate one-minute timestamps.
        TreeMap<Long, JSONObject> byStart = new TreeMap<>();
        TreeMap<Long, Interval> coverage = new TreeMap<>();
        JSONArray minuteItems = oneMinRaw == null ? null : oneMinRaw.optJSONArray("data");
        if (minuteItems != null) {
            for (int i = 0; i < minuteItems.length(); i++) {
                JSONObject item = minuteItems.optJSONObject(i);
                if (item == null) continue;
                long dt = item.optLong("dt", 0L);
                Double rate = OpenWeatherClient.finiteNumber(item, "precipitation");
                if (dt <= 0L || rate == null || byStart.containsKey(dt)) continue;
                double amount = Math.max(0d, rate) / 60d;
                JSONObject segment = segment(dt, dt + MINUTE_SECONDS, amount, null,
                        amount > 0d ? "RAIN" : "NONE", intensity(Math.max(0d, rate)));
                byStart.put(dt, segment);
                coverage.put(dt, new Interval(dt, dt + MINUTE_SECONDS));
            }
        }

        JSONArray fifteenItems = fifteenMinRaw == null ? null : fifteenMinRaw.optJSONArray("data");
        List<Coarse> coarse = new ArrayList<>();
        if (fifteenItems != null) {
            for (int i = 0; i < fifteenItems.length(); i++) {
                JSONObject item = fifteenItems.optJSONObject(i);
                if (item == null) continue;
                long dt = item.optLong("dt", 0L);
                if (dt <= 0L) continue;
                Double pop = OpenWeatherClient.finiteNumber(item, "pop");
                Double rain = precipAmount(item, "rain");
                Double snow = precipAmount(item, "snow");
                Double generic = rain == null && snow == null ? OpenWeatherClient.finiteNumber(item, "precipitation") : null;
                JSONObject weather = OpenWeatherClient.firstWeatherItem(item);
                if (pop == null && rain == null && snow == null && generic == null && weather == null) continue;
                coarse.add(new Coarse(dt, pop, rain, snow, generic, weather));
            }
        }
        coarse.sort(Comparator.comparingLong(c -> c.start));
        for (Coarse c : coarse) {
            long end = c.start + FIFTEEN_MINUTES_SECONDS;
            List<Interval> uncovered = subtract(c.start, end, coverage);
            double fullAmount = c.generic != null ? nonNegative(c.generic) : nonNegative(c.rain) + nonNegative(c.snow);
            for (Interval piece : uncovered) {
                double fraction = (piece.end - piece.start) / (double) FIFTEEN_MINUTES_SECONDS;
                double amount = fullAmount * fraction;
                Double snowPart = c.snow != null ? c.snow * fraction : null;
                String type = segmentType(c.weather, c.rain, c.snow, amount);
                JSONObject segment = segment(piece.start, piece.end, amount, snowPart,
                        type, intensity(fullAmount * 4d));
                if (c.pop != null) segment.put("probability", Math.max(0, Math.min(100, Math.round(c.pop * 100d))));
                byStart.put(piece.start, segment);
                coverage.put(piece.start, piece);
            }
        }

        long first = coverage.isEmpty() ? 0L : coverage.firstKey();
        long last = first;
        boolean complete = !coverage.isEmpty();
        for (Interval interval : coverage.values()) {
            if (interval.start > last) complete = false;
            last = Math.max(last, interval.end);
        }
        for (JSONObject segment : byStart.values()) segments.put(segment);
        out.put("forecastKind", minuteItems != null && minuteItems.length() > 0
                ? "OPENWEATHER_HYBRID_1MIN_15MIN" : "MODEL_FORECAST_15_MINUTE");
        out.put("isRadar", false);
        out.put("isObservation", false);
        out.put("complete", complete);
        if (last > first) {
            JSONObject overall = new JSONObject();
            overall.put("startTime", Instant.ofEpochSecond(first).toString());
            overall.put("endTime", Instant.ofEpochSecond(last).toString());
            out.put("overallPredictionTimeframe", overall);
        }
        return out;
    }

    private static List<Interval> subtract(long start, long end, TreeMap<Long, Interval> covered) {
        List<Interval> result = new ArrayList<>();
        long cursor = start;
        Long prior = covered.floorKey(start);
        for (Interval interval : covered.tailMap(prior == null ? start : prior).values()) {
            if (interval.start >= end) break;
            if (interval.end <= cursor) continue;
            if (interval.start > cursor) result.add(new Interval(cursor, Math.min(end, interval.start)));
            cursor = Math.max(cursor, interval.end);
            if (cursor >= end) break;
        }
        if (cursor < end) result.add(new Interval(cursor, end));
        return result;
    }

    private static JSONObject segment(long start, long end, double qpf, Double snow,
            String type, String intensity) throws Exception {
        JSONObject segment = new JSONObject();
        JSONObject frame = new JSONObject();
        frame.put("startTime", Instant.ofEpochSecond(start).toString());
        frame.put("endTime", Instant.ofEpochSecond(end).toString());
        segment.put("timeFrame", frame);
        segment.put("qpf", OpenWeatherClient.precipitationQuantity(qpf));
        if (snow != null && snow > 0d) segment.put("snowfallAmount", OpenWeatherClient.precipitationQuantity(snow));
        segment.put("type", type);
        segment.put("intensity", intensity);
        return segment;
    }

    private static Double precipAmount(JSONObject item, String field) {
        JSONObject raw = item.optJSONObject(field);
        if (raw != null) {
            Double accumulation = OpenWeatherClient.finiteNumber(raw, "15m");
            if (accumulation != null) return nonNegative(accumulation);
            Double rate = OpenWeatherClient.finiteNumber(raw, "1h");
            if (rate != null) return nonNegative(rate) * 0.25d;
        }
        return OpenWeatherClient.extractPrecipMm(item, field);
    }

    private static String segmentType(JSONObject weather, Double rain, Double snow, double total) {
        if (snow != null && snow > 0d && (rain == null || snow >= rain)) return "SNOW";
        if (weather != null && weather.optInt("id", 0) >= 600 && weather.optInt("id", 0) < 700) return "SNOW";
        return total > 0d || (rain != null && rain > 0d) ? "RAIN" : "NONE";
    }

    private static String intensity(double rate) {
        if (rate <= 0d) return "NO_INTENSITY";
        if (rate <= 2.5d) return "LIGHT";
        if (rate <= 7.5d) return "MODERATE";
        return "HEAVY";
    }

    private static double nonNegative(Double value) { return value == null ? 0d : Math.max(0d, value); }

    private record Interval(long start, long end) { }

    private record Coarse(long start, Double pop, Double rain, Double snow, Double generic,
            JSONObject weather) { }
}
