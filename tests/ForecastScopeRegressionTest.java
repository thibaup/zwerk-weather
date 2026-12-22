package com.zwerk.weather;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/** Uses synthetic hourly pages and the offline runner's temporary cache directory. */
public final class ForecastScopeRegressionTest {
    private static int checks;
    private static final ZoneId BRUSSELS = ZoneId.of("Europe/Brussels");

    public static void main(String[] args) throws Exception {
        dailyRollover();
        hourlyPages();
        widgetIdentity();
        providerCaches(new File(args[0]));
        System.out.println("Passed " + checks + " date, hourly continuation and alert cache checks.");
    }

    private static void dailyRollover() throws Exception {
        LocalDate date = LocalDate.of(2026, 3, 29);
        Instant midnight = date.atStartOfDay(BRUSSELS).toInstant();
        JSONObject old = day(date.minusDays(1));
        JSONObject today = day(date);
        JSONObject tomorrow = new JSONObject().put("interval", new JSONObject()
                .put("startTime", date.plusDays(1).atStartOfDay(BRUSSELS).toInstant().toString()));
        JSONArray days = new JSONArray().put(old).put(today).put(tomorrow);
        check(SavedForecast.dayForDate(days, BRUSSELS,
                midnight.minusSeconds(1).atZone(BRUSSELS).toLocalDate()) == old, "before midnight");
        check(SavedForecast.dayForDate(days, BRUSSELS, date) == today, "not necessarily first row");
        SavedForecast.prunePastDays(days, BRUSSELS, date);
        check(days.length() == 2 && days.getJSONObject(0) == today, "previous day removed");
        check(SavedForecast.dayForDate(days, BRUSSELS, date.plusDays(1)) == tomorrow,
                "interval fallback honors the 23-hour DST day");
        days.remove(0);
        check(SavedForecast.dayForDate(days, BRUSSELS, date) == null, "tomorrow is never labeled today");

        JSONObject raw = new JSONObject().put("timezone", BRUSSELS.getId()).put("data",
                new JSONArray().put(new JSONObject().put("dt", midnight.getEpochSecond()).put("temp", 8)));
        JSONObject daily = new JSONObject().put("data", new JSONArray()
                .put(new JSONObject().put("dt", midnight.minusSeconds(3600).getEpochSecond()))
                .put(new JSONObject().put("dt", midnight.plusSeconds(3600).getEpochSecond())));
        JSONArray adapted = OpenWeatherClient.adaptForecast(raw, null, daily).daily.getJSONArray("forecastDays");
        check(adapted.length() == 1 && date.equals(SavedForecast.displayDate(adapted.getJSONObject(0), BRUSSELS)),
                "OpenWeather strips the previous local day");
    }

    private static JSONObject day(LocalDate date) throws Exception {
        return new JSONObject().put("displayDate", new JSONObject()
                .put("year", date.getYear()).put("month", date.getMonthValue()).put("day", date.getDayOfMonth()));
    }

    private static JSONObject page(long start, int count) throws Exception {
        JSONArray data = new JSONArray();
        for (int i = 0; i < count; i++) {
            data.put(new JSONObject().put("dt", start + i * 3600L).put("temp", 12));
        }
        return new JSONObject().put("timezone", BRUSSELS.getId()).put("data", data)
                .put("next", "https://example.invalid/next");
    }

    private static void hourlyPages() throws Exception {
        long start = Instant.parse("2026-10-24T11:00:00Z").getEpochSecond();
        JSONObject first = OpenWeatherClient.adaptForecast(null, page(start, 20), null).hourly;
        long cursor = first.getLong(ForecastDiskCache.HOURLY_NEXT_TOKEN);
        long end = first.getLong(OpenWeatherClient.HOURLY_END);
        check(end == start + 48 * 3600L && cursor == start + 20 * 3600L, "fixed 48-hour horizon");
        check(!first.getBoolean("forecastHoursComplete") && !first.toString().contains("example.invalid"),
                "first page is partial, provider URL not stored");
        check(OpenWeatherClient.hourlyPageCount(cursor, end) == 20, "second page capped at 20");
        try {
            OpenWeatherClient.adaptHourlyPage(page(cursor - 3600, 1), cursor, end, BRUSSELS);
            throw new AssertionError("non-advancing page accepted");
        } catch (IOException expected) {
            check(first.getJSONArray("forecastHours").length() == 20
                    && first.getLong(ForecastDiskCache.HOURLY_NEXT_TOKEN) == cursor,
                    "failed continuation leaves the saved page and cursor available for retry");
        }
        JSONObject overlap = OpenWeatherClient.adaptHourlyPage(page(cursor - 3600, 20), cursor, end, BRUSSELS);
        check(overlap.getJSONArray("forecastHours").length() == 19, "skip a repeated page boundary");
        JSONObject second = OpenWeatherClient.adaptHourlyPage(page(cursor, 20), cursor, end, BRUSSELS);
        long next = second.getLong(ForecastDiskCache.HOURLY_NEXT_TOKEN);
        check(OpenWeatherClient.hourlyPageCount(next, end) == 8, "eight hours remain");
        JSONObject last = OpenWeatherClient.adaptHourlyPage(page(next, 8), next, end, BRUSSELS);
        check(last.getBoolean("forecastHoursComplete") && last.getBoolean(ForecastDiskCache.HOURLY_TERMINAL)
                && last.getString(ForecastDiskCache.HOURLY_NEXT_TOKEN).isEmpty(), "stop at horizon even with next");
        check(first.getJSONArray("forecastHours").length() + second.getJSONArray("forecastHours").length()
                + last.getJSONArray("forecastHours").length() == 48, "20 + 20 + 8 records across DST");
        check(OpenWeatherClient.adaptHourlyPage(page(next, 20), next, end, BRUSSELS)
                .getJSONArray("forecastHours").length() == 8, "trim a response beyond the horizon");
        JSONObject terminal = page(start, 5);
        terminal.remove("next");
        check(OpenWeatherClient.adaptForecast(null, terminal, null).hourly
                .getBoolean(ForecastDiskCache.HOURLY_TERMINAL), "short final page has no continuation");
    }

    private static void widgetIdentity() {
        for (String provider : new String[]{"google", "open_weather", "open_meteo:auto", "open_meteo:ecmwf_ifs"}) {
            ForecastScope loaded = new ForecastScope(50.85, 4.35, "fr", "brussels", provider);
            check(loaded.matches(50.85, 4.35, "fr", "brussels", provider), "same city and provider");
            check(!loaded.matches(51.05, 3.72, "fr", "ghent", provider), "failed city switch");
            check(!loaded.matches(50.85, 4.35, "fr", "other", provider), "different city ID");
            check(!loaded.matches(50.85, 4.35, "fr", "brussels", "other"), "provider switch");
            check(loaded.widgetLocationScope().equals(PrecipitationWidgetData.locationScope(50.85, 4.35, provider)),
                    "pin uses requested provider even when the response is a fallback");
        }
    }

    private static void providerCaches(File dir) throws Exception {
        SevereAlertCache cache = new SevereAlertCache(new Context(dir));
        String google = OpenMeteoConfig.GOOGLE;
        String ow = OpenMeteoConfig.OPEN_WEATHER;
        cache.write(50, 4, "fr", google, new JSONObject().put("weatherAlerts", new JSONArray()));
        check(cache.read(50, 4, "fr", ow) == null, "Google empty list does not suppress OpenWeather");
        cache.write(50, 4, "fr", ow, new JSONObject().put("weatherAlerts",
                new JSONArray().put(new JSONObject().put("alertId", "a"))));
        check(cache.read(50, 4, "fr", google).response.getJSONArray("weatherAlerts").length() == 0,
                "OpenWeather does not overwrite Google");
        check(cache.read(50, 4, "fr", ow).response.getJSONArray("weatherAlerts").length() == 1,
                "OpenWeather reads its own listing");
        check(cache.read(50, 4, "nl", ow) == null, "language remains part of cache identity");
    }

    private static void check(boolean ok, String message) {
        checks++;
        if (!ok) throw new AssertionError(message);
    }
}
