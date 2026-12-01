package com.zwerk.weather;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

/** Client and canonical JSON adapter for OpenWeather One Call API 4.0. */
final class OpenWeatherClient {
    static final String BASE_URL = "https://api.openweathermap.org/data/4.0/onecall/";
    static final String META_KEY = "_openWeather";

    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int READ_TIMEOUT_MS = 20_000;
    private static final int MAX_SUCCESS_BODY_BYTES = 4 * 1024 * 1024;
    private static final int MAX_ERROR_BODY_BYTES = 32 * 1024;
    private static final int HOURLY_STEPS = 48;
    private static final int DAILY_STEPS = 10;
    private static final int MINUTE_15_STEPS = 32;
    private static final int MAX_ALERT_FETCHES = 8;

    private OpenWeatherClient() { }

    static OpenMeteoForecastClient.Forecast loadForecast(
            Context context, double lat, double lon, String language) throws Exception {
        validateCoordinates(lat, lon);
        String lang = owmLanguage(language);
        long nowSec = Instant.now().getEpochSecond();
        long hourStartSec = (nowSec / 3600L) * 3600L;
        long dayStartSec = (nowSec / 86_400L) * 86_400L - 86_400L;

        String common = "?lat=" + lat + "&lon=" + lon + "&units=metric"
                + (lang.isEmpty() ? "" : "&lang=" + URLEncoder.encode(lang, StandardCharsets.UTF_8.name()));
        JSONObject currentRaw = requestJson(context, BASE_URL + "current" + common,
                "current conditions", DiagnosticLog.Area.OPEN_WEATHER);
        JSONObject hourlyRaw = requestJson(context,
                BASE_URL + "timeline/1h" + common + "&start=" + hourStartSec + "&cnt=" + HOURLY_STEPS,
                "hourly forecast", DiagnosticLog.Area.OPEN_WEATHER);
        JSONObject dailyRaw = requestJson(context,
                BASE_URL + "timeline/1day" + common + "&start=" + dayStartSec + "&cnt=" + DAILY_STEPS,
                "daily forecast", DiagnosticLog.Area.OPEN_WEATHER);

        OpenMeteoForecastClient.Forecast forecast = adaptForecast(currentRaw, hourlyRaw, dailyRaw);
        OpenMeteoForecastClient.pruneElapsedHourly(forecast.hourly, Instant.now());
        if (!forecast.current.has("temperature") && !forecast.current.has("weatherCondition")) {
            throw new IOException("OpenWeather returned no forecast for this location");
        }
        return forecast;
    }

    static JSONObject loadMinute(
            Context context, double lat, double lon, String language) throws Exception {
        validateCoordinates(lat, lon);
        String lang = owmLanguage(language);
        long nowSec = Instant.now().getEpochSecond();
        long step15StartSec = (nowSec / 900L) * 900L;
        String common = "?lat=" + lat + "&lon=" + lon + "&units=metric"
                + (lang.isEmpty() ? "" : "&lang=" + URLEncoder.encode(lang, StandardCharsets.UTF_8.name()));

        JSONObject oneMinRaw = null;
        try {
            oneMinRaw = requestJson(context, BASE_URL + "timeline/1min" + common,
                    "1-minute forecast", DiagnosticLog.Area.PRECIPITATION);
        } catch (GoogleWeatherQuota.LimitException | InterruptedException critical) {
            throw critical;
        } catch (Exception ignored) {
            // Fall back cleanly to 15-minute intervals when 1-minute data is absent.
        }
        JSONObject fifteenMinRaw = requestJson(context,
                BASE_URL + "timeline/15min" + common + "&start=" + step15StartSec + "&cnt=" + MINUTE_15_STEPS,
                "15-minute forecast", DiagnosticLog.Area.PRECIPITATION);
        return adaptMinute(oneMinRaw, fifteenMinRaw);
    }

    static JSONObject loadAlerts(
            Context context, double lat, double lon, String language, JSONArray alertIds) throws Exception {
        JSONArray rawAlerts = new JSONArray();
        JSONArray effectiveIds = alertIds;
        if (effectiveIds == null || effectiveIds.length() == 0) {
            String lang = owmLanguage(language);
            String common = "?lat=" + lat + "&lon=" + lon + "&units=metric"
                    + (lang.isEmpty() ? "" : "&lang=" + URLEncoder.encode(lang, StandardCharsets.UTF_8.name()));
            JSONObject currentRaw = requestJson(context, BASE_URL + "current" + common,
                    "current alerts", DiagnosticLog.Area.OPTIONAL);
            JSONObject curItem = firstDataItem(currentRaw);
            effectiveIds = curItem == null ? null : curItem.optJSONArray("alerts");
        }
        if (effectiveIds != null) {
            HashSet<String> seen = new HashSet<>();
            for (int i = 0; i < effectiveIds.length() && rawAlerts.length() < MAX_ALERT_FETCHES; i++) {
                String id = effectiveIds.optString(i, "").trim();
                if (id.isEmpty() || !seen.add(id)) continue;
                try {
                    String path = BASE_URL + "alert/" + URLEncoder.encode(id, StandardCharsets.UTF_8.name());
                    JSONObject alertObj = requestJson(context, path, "weather alert", DiagnosticLog.Area.OPTIONAL);
                    if (alertObj != null) rawAlerts.put(alertObj);
                } catch (GoogleWeatherQuota.LimitException | InterruptedException critical) {
                    throw critical;
                } catch (Exception ignored) { }
            }
        }
        return adaptAlerts(rawAlerts);
    }

    static OpenMeteoForecastClient.Forecast adaptForecast(
            JSONObject currentRaw, JSONObject hourlyRaw, JSONObject dailyRaw) throws Exception {
        JSONObject zoneSource = currentRaw != null ? currentRaw : (hourlyRaw != null ? hourlyRaw : dailyRaw);
        ZoneClock clock = responseClock(zoneSource);
        JSONObject metadata = metadata(clock, zoneSource);
        JSONObject current = adaptCurrent(currentRaw, dailyRaw, clock, metadata);
        JSONObject hourly = adaptHourly(hourlyRaw, dailyRaw, clock, metadata);
        JSONObject daily = adaptDaily(dailyRaw, hourlyRaw, clock, metadata);
        return new OpenMeteoForecastClient.Forecast(current, hourly, daily);
    }

    static JSONObject adaptCurrent(
            JSONObject currentRaw, JSONObject dailyRaw, ZoneClock clock, JSONObject metadata) throws Exception {
        JSONObject out = new JSONObject();
        out.put("timeZone", timeZoneJson(clock));
        out.put(META_KEY, copy(metadata));
        JSONObject source = firstDataItem(currentRaw);
        if (source == null) return out;

        long dt = source.optLong("dt", 0L);
        if (dt > 0L) out.put("currentTime", Instant.ofEpochSecond(dt).toString());

        putTemperature(out, "temperature", finiteNumber(source, "temp"));
        putTemperature(out, "dewPoint", finiteNumber(source, "dew_point"));
        putTemperature(out, "feelsLikeTemperature", finiteNumber(source, "feels_like"));

        Double humidity = finiteNumber(source, "humidity");
        if (humidity != null) out.put("relativeHumidity", boundedPercent(humidity));
        Double uv = finiteNumber(source, "uvi");
        if (uv != null) out.put("uvIndex", roundedNonNegativeInt(uv));
        Double clouds = finiteNumber(source, "clouds");
        if (clouds != null) out.put("cloudCover", boundedPercent(clouds));

        JSONObject weatherObj = firstWeatherItem(source);
        if (weatherObj != null) {
            out.put("weatherCondition", weatherCondition(
                    weatherObj.optInt("id", 0), weatherObj.optString("description", "")));
        }

        Boolean daytime = resolveDaytime(source, dt, dailyRaw, clock);
        if (daytime != null) out.put("isDaytime", daytime);

        JSONObject precip = precipitation(
                finiteNumber(source, "pop"),
                extractPrecipMm(source, "rain"),
                extractPrecipMm(source, "snow"));
        if (precip.length() > 0) out.put("precipitation", precip);

        JSONObject wind = wind(
                finiteNumber(source, "wind_speed"),
                finiteNumber(source, "wind_gust"),
                finiteNumber(source, "wind_deg"));
        if (wind.length() > 0) out.put("wind", wind);

        JSONObject pressure = pressure(finiteNumber(source, "pressure"));
        if (pressure.length() > 0) out.put("airPressure", pressure);

        JSONObject visibility = visibility(finiteNumber(source, "visibility"));
        if (visibility != null) out.put("visibility", visibility);

        JSONArray alertIds = source.optJSONArray("alerts");
        if (alertIds != null && alertIds.length() > 0) {
            out.put("_openWeatherAlertIds", alertIds);
        }
        return out;
    }

    static JSONObject adaptHourly(
            JSONObject hourlyRaw, JSONObject dailyRaw, ZoneClock clock, JSONObject metadata) throws Exception {
        JSONObject out = new JSONObject();
        out.put("timeZone", timeZoneJson(clock));
        out.put(META_KEY, copy(metadata));
        JSONArray forecastHours = new JSONArray();
        out.put("forecastHours", forecastHours);

        JSONArray items = hourlyRaw == null ? null : hourlyRaw.optJSONArray("data");
        if (items != null) {
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null) continue;
                long dt = item.optLong("dt", 0L);
                if (dt <= 0L) continue;
                Instant start = Instant.ofEpochSecond(dt);
                Instant end = start.plusSeconds(3600L);
                if (i + 1 < items.length()) {
                    long nextDt = items.optJSONObject(i + 1) == null ? 0L : items.optJSONObject(i + 1).optLong("dt", 0L);
                    if (nextDt > dt) end = Instant.ofEpochSecond(nextDt);
                }
                LocalDateTime local = LocalDateTime.ofInstant(start, clock.zone);

                JSONObject hour = new JSONObject();
                JSONObject interval = new JSONObject();
                interval.put("startTime", start.toString());
                interval.put("endTime", end.toString());
                hour.put("interval", interval);
                hour.put("displayDateTime", displayDateTime(local));

                putTemperature(hour, "temperature", finiteNumber(item, "temp"));
                putTemperature(hour, "dewPoint", finiteNumber(item, "dew_point"));
                putTemperature(hour, "feelsLikeTemperature", finiteNumber(item, "feels_like"));

                Double humidity = finiteNumber(item, "humidity");
                if (humidity != null) hour.put("relativeHumidity", boundedPercent(humidity));
                Double uv = finiteNumber(item, "uvi");
                if (uv != null) hour.put("uvIndex", roundedNonNegativeInt(uv));
                Double clouds = finiteNumber(item, "clouds");
                if (clouds != null) hour.put("cloudCover", boundedPercent(clouds));

                JSONObject weatherObj = firstWeatherItem(item);
                if (weatherObj != null) {
                    hour.put("weatherCondition", weatherCondition(
                            weatherObj.optInt("id", 0), weatherObj.optString("description", "")));
                }
                Boolean daytime = resolveDaytime(item, dt, dailyRaw, clock);
                if (daytime != null) hour.put("isDaytime", daytime);

                JSONObject precip = precipitation(
                        finiteNumber(item, "pop"),
                        extractPrecipMm(item, "rain"),
                        extractPrecipMm(item, "snow"));
                if (precip.length() > 0) hour.put("precipitation", precip);

                JSONObject wind = wind(
                        finiteNumber(item, "wind_speed"),
                        finiteNumber(item, "wind_gust"),
                        finiteNumber(item, "wind_deg"));
                if (wind.length() > 0) hour.put("wind", wind);

                JSONObject pressure = pressure(finiteNumber(item, "pressure"));
                if (pressure.length() > 0) hour.put("airPressure", pressure);

                JSONObject visibility = visibility(finiteNumber(item, "visibility"));
                if (visibility != null) hour.put("visibility", visibility);

                forecastHours.put(hour);
            }
        }

        out.put("complete", true);
        out.put("forecastHoursComplete", true);
        out.put("_weatherNextHourlyPartial", false);
        out.put("_weatherNextHourlyLoadError", false);
        out.put("_weatherNextHourlyNextTokenPresent", false);
        out.put("_weatherNextHourlyFirstPageCount", forecastHours.length());
        out.put("_weatherNextHourlyTopKeys", "forecastHours, timeZone");
        return out;
    }

    static JSONObject adaptDaily(
            JSONObject dailyRaw, JSONObject hourlyRaw, ZoneClock clock, JSONObject metadata) throws Exception {
        JSONObject out = new JSONObject();
        out.put("timeZone", timeZoneJson(clock));
        out.put(META_KEY, copy(metadata));
        JSONArray forecastDays = new JSONArray();
        out.put("forecastDays", forecastDays);
        out.put("complete", true);

        JSONArray items = dailyRaw == null ? null : dailyRaw.optJSONArray("data");
        if (items == null) return out;
        JSONArray hourlyItems = hourlyRaw == null ? null : hourlyRaw.optJSONArray("data");

        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) continue;
            long dt = item.optLong("dt", 0L);
            if (dt <= 0L) continue;
            LocalDate date = Instant.ofEpochSecond(dt).atZone(clock.zone).toLocalDate();

            JSONObject day = new JSONObject();
            day.put("displayDate", displayDate(date));
            Instant dayStart = localMidnightToInstant(date, clock);
            Instant dayEnd = localMidnightToInstant(date.plusDays(1), clock);
            if (dayStart != null && dayEnd != null && dayEnd.isAfter(dayStart)) {
                JSONObject interval = new JSONObject();
                interval.put("startTime", dayStart.toString());
                interval.put("endTime", dayEnd.toString());
                day.put("interval", interval);
            }

            JSONObject tempObj = item.optJSONObject("temp");
            putTemperature(day, "maxTemperature",
                    tempObj != null ? finiteNumber(tempObj, "max") : finiteNumber(item, "temp"));
            putTemperature(day, "minTemperature",
                    tempObj != null ? finiteNumber(tempObj, "min") : finiteNumber(item, "temp"));

            JSONObject feelsObj = item.optJSONObject("feels_like");
            if (feelsObj != null) {
                Double dayFeels = finiteNumber(feelsObj, "day");
                Double nightFeels = finiteNumber(feelsObj, "night");
                Double maxFeels = maxNonNull(dayFeels, nightFeels, finiteNumber(feelsObj, "eve"), finiteNumber(feelsObj, "morn"));
                Double minFeels = minNonNull(dayFeels, nightFeels, finiteNumber(feelsObj, "eve"), finiteNumber(feelsObj, "morn"));
                putTemperature(day, "maxFeelsLikeTemperature", maxFeels);
                putTemperature(day, "minFeelsLikeTemperature", minFeels);
            }

            Double uv = finiteNumber(item, "uvi");
            if (uv != null) day.put("uvIndex", roundedNonNegativeInt(uv));

            JSONObject weatherObj = firstWeatherItem(item);
            if (weatherObj != null) {
                day.put("weatherCondition", weatherCondition(
                        weatherObj.optInt("id", 0), weatherObj.optString("description", "")));
            }

            Double rainMm = extractPrecipMm(item, "rain");
            Double snowMm = extractPrecipMm(item, "snow");
            Double pop = finiteNumber(item, "pop");
            JSONObject dailyPrecip = precipitation(pop, rainMm, snowMm);
            if (dailyPrecip.length() > 0) day.put("precipitation", dailyPrecip);

            JSONObject dailyWind = wind(
                    finiteNumber(item, "wind_speed"),
                    finiteNumber(item, "wind_gust"),
                    finiteNumber(item, "wind_deg"));
            if (dailyWind.length() > 0) day.put("wind", dailyWind);

            long sunriseSec = item.optLong("sunrise", 0L);
            long sunsetSec = item.optLong("sunset", 0L);
            if (sunriseSec > 0L || sunsetSec > 0L) {
                JSONObject sunEvents = new JSONObject();
                if (sunriseSec > 0L) sunEvents.put("sunriseTime", Instant.ofEpochSecond(sunriseSec).toString());
                if (sunsetSec > 0L) sunEvents.put("sunsetTime", Instant.ofEpochSecond(sunsetSec).toString());
                day.put("sunEvents", sunEvents);
            }

            long moonriseSec = item.optLong("moonrise", 0L);
            long moonsetSec = item.optLong("moonset", 0L);
            Double moonPhase = finiteNumber(item, "moon_phase");
            if (moonriseSec > 0L || moonsetSec > 0L || moonPhase != null) {
                JSONObject moonEvents = new JSONObject();
                if (moonriseSec > 0L) {
                    moonEvents.put("moonriseTimes", new JSONArray().put(Instant.ofEpochSecond(moonriseSec).toString()));
                }
                if (moonsetSec > 0L) {
                    moonEvents.put("moonsetTimes", new JSONArray().put(Instant.ofEpochSecond(moonsetSec).toString()));
                }
                if (moonPhase != null) {
                    moonEvents.put("moonPhase", moonPhaseName(moonPhase));
                    moonEvents.put("moonPhaseFraction", normalizedFraction(moonPhase));
                }
                day.put("moonEvents", moonEvents);
            }

            // Populate daytimeForecast & nighttimeForecast so day lists, charts, and widgets stay rich.
            PeriodCondition dayAgg = aggregateHourlyCondition(hourlyItems, date, true, sunriseSec, sunsetSec, clock);
            PeriodCondition nightAgg = aggregateHourlyCondition(hourlyItems, date, false, sunriseSec, sunsetSec, clock);
            day.put("daytimeForecast", buildDayPeriodForecast(true, dayAgg, weatherObj, dailyPrecip, dailyWind, uv));
            day.put("nighttimeForecast", buildDayPeriodForecast(false, nightAgg, weatherObj, dailyPrecip, dailyWind, uv));

            forecastDays.put(day);
        }
        return out;
    }

    static JSONObject adaptMinute(JSONObject oneMinRaw, JSONObject fifteenMinRaw) throws Exception {
        JSONObject zoneSource = fifteenMinRaw != null ? fifteenMinRaw : oneMinRaw;
        ZoneClock clock = responseClock(zoneSource);

        JSONObject out = new JSONObject();
        out.put("timeZone", timeZoneJson(clock));
        JSONArray segments = new JSONArray();
        out.put("segments", segments);
        out.put(META_KEY, metadata(clock, zoneSource));

        long oneMinMaxEndSec = Long.MIN_VALUE;
        Instant firstStart = null;
        Instant lastEnd = null;

        JSONArray minItems = oneMinRaw == null ? null : oneMinRaw.optJSONArray("data");
        if (minItems != null && minItems.length() > 0) {
            for (int i = 0; i < minItems.length(); i++) {
                JSONObject item = minItems.optJSONObject(i);
                if (item == null) continue;
                long dt = item.optLong("dt", 0L);
                if (dt <= 0L) continue;
                Double rateMmPerHour = finiteNumber(item, "precipitation");
                if (rateMmPerHour == null) continue;
                Instant start = Instant.ofEpochSecond(dt);
                Instant end = start.plusSeconds(60L);
                oneMinMaxEndSec = Math.max(oneMinMaxEndSec, end.getEpochSecond());

                double qpfMm = Math.max(0d, rateMmPerHour) / 60d;
                JSONObject segment = new JSONObject();
                JSONObject frame = new JSONObject();
                frame.put("startTime", start.toString());
                frame.put("endTime", end.toString());
                segment.put("timeFrame", frame);
                segment.put("qpf", precipitationQuantity(qpfMm));
                segment.put("type", qpfMm > 0d ? "RAIN" : "NONE");
                segment.put("intensity", minuteIntensityFromRate(rateMmPerHour));
                segments.put(segment);

                if (firstStart == null || start.isBefore(firstStart)) firstStart = start;
                if (lastEnd == null || end.isAfter(lastEnd)) lastEnd = end;
            }
        }

        JSONArray fifteenItems = fifteenMinRaw == null ? null : fifteenMinRaw.optJSONArray("data");
        if (fifteenItems != null) {
            for (int i = 0; i < fifteenItems.length(); i++) {
                JSONObject item = fifteenItems.optJSONObject(i);
                if (item == null) continue;
                long dt = item.optLong("dt", 0L);
                if (dt <= 0L) continue;
                if (oneMinMaxEndSec > 0L && dt < oneMinMaxEndSec) continue;
                Instant start = Instant.ofEpochSecond(dt);
                Instant end = start.plusSeconds(15L * 60L);

                Double pop = finiteNumber(item, "pop");
                Double rainMm = extractPrecipMm(item, "rain");
                Double snowMm = extractPrecipMm(item, "snow");
                Double genericPrecipMm = (rainMm == null && snowMm == null)
                        ? finiteNumber(item, "precipitation") : null;
                if (pop == null && rainMm == null && snowMm == null
                        && genericPrecipMm == null && firstWeatherItem(item) == null) {
                    continue;
                }
                double totalMm = genericPrecipMm != null
                        ? Math.max(0d, genericPrecipMm) : sumNonNull(rainMm, snowMm);
                JSONObject segment = new JSONObject();
                JSONObject frame = new JSONObject();
                frame.put("startTime", start.toString());
                frame.put("endTime", end.toString());
                segment.put("timeFrame", frame);
                if (pop != null) segment.put("probability", boundedPercent(pop * 100d));
                segment.put("qpf", precipitationQuantity(Math.max(0d, totalMm)));
                if (snowMm != null && snowMm > 0d) {
                    segment.put("snowfallAmount", precipitationQuantity(snowMm));
                }
                String type = minuteSegmentType(firstWeatherItem(item), rainMm, snowMm, totalMm);
                segment.put("type", type);
                segment.put("intensity", minuteIntensityFromRate(totalMm * 4d));
                segments.put(segment);

                if (firstStart == null || start.isBefore(firstStart)) firstStart = start;
                if (lastEnd == null || end.isAfter(lastEnd)) lastEnd = end;
            }
        }

        boolean hasOneMin = minItems != null && minItems.length() > 0;
        out.put("forecastKind", hasOneMin ? "OPENWEATHER_HYBRID_1MIN_15MIN" : "MODEL_FORECAST_15_MINUTE");
        out.put("isRadar", false);
        out.put("isObservation", false);
        out.put("complete", true);
        if (firstStart != null && lastEnd != null && lastEnd.isAfter(firstStart)) {
            JSONObject overall = new JSONObject();
            overall.put("startTime", firstStart.toString());
            overall.put("endTime", lastEnd.toString());
            out.put("overallPredictionTimeframe", overall);
        }
        return out;
    }

    static JSONObject adaptAlerts(JSONArray rawAlerts) throws Exception {
        JSONObject out = new JSONObject();
        JSONArray adapted = new JSONArray();
        if (rawAlerts != null) {
            for (int i = 0; i < rawAlerts.length(); i++) {
                JSONObject raw = rawAlerts.optJSONObject(i);
                if (raw == null) continue;
                JSONObject msg = raw.optJSONObject("msg");
                if (msg == null) msg = raw;
                String event = firstNonEmpty(msg.optString("event", ""), raw.optString("event", ""));
                String sender = firstNonEmpty(msg.optString("sender_name", ""), raw.optString("sender_name", ""));
                String description = firstNonEmpty(msg.optString("description", ""), raw.optString("description", ""));
                if (event.isEmpty() && description.isEmpty()) continue;

                JSONObject alert = new JSONObject();
                String id = firstNonEmpty(raw.optString("id", ""), event + ":" + msg.optLong("start", 0L));
                alert.put("alertId", id);
                alert.put("eventType", event.isEmpty() ? "WEATHER_ALERT" : event.toUpperCase(Locale.ROOT).replace(' ', '_'));
                alert.put("severity", inferAlertSeverity(event, description));
                JSONObject titleObj = new JSONObject();
                titleObj.put("text", event.isEmpty() ? "Weather alert" : event);
                alert.put("alertTitle", titleObj);
                if (!description.isEmpty()) alert.put("description", description);
                long startSec = msg.optLong("start", 0L);
                long endSec = msg.optLong("end", 0L);
                if (startSec > 0L) alert.put("effectiveTime", Instant.ofEpochSecond(startSec).toString());
                if (endSec > 0L) alert.put("expirationTime", Instant.ofEpochSecond(endSec).toString());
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

    private static JSONObject requestJson(
            Context context, String urlString, String kind, DiagnosticLog.Area area) throws Exception {
        List<ApiKeyPool.KeyEntry> candidates =
                ApiKeyPool.orderedCandidates(context, ApiKeyPool.Provider.OPEN_WEATHER);
        if (candidates.isEmpty()) {
            throw new IllegalStateException("OpenWeather API key is not configured");
        }

        ApiKeyPool.KeyEntry active = ApiKeyPool.activeKey(context, ApiKeyPool.Provider.OPEN_WEATHER);
        Exception nonQuotaFailure = null;
        for (ApiKeyPool.KeyEntry entry : candidates) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            if (GoogleWeatherQuota.isServerCoolingDownAnyProvider(context, "owm", entry.value)
                    || !OpenWeatherRequestBudgetManager.hasCapacityForKey(context, entry.value)) {
                continue;
            }
            OpenWeatherRequestBudgetManager.Decision budget =
                    OpenWeatherRequestBudgetManager.tryAcquireForKey(context, entry.value);
            if (!budget.allowed) continue;

            String separator = urlString.indexOf('?') >= 0 ? "&" : "?";
            String fullUrl = urlString + separator + "appid="
                    + URLEncoder.encode(entry.value, StandardCharsets.UTF_8.name());
            long diagnosticStart = android.os.SystemClock.elapsedRealtime();
            HttpURLConnection connection = null;
            try {
                connection = (HttpURLConnection) URI.create(fullUrl).toURL().openConnection();
                connection.setRequestMethod("GET");
                connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
                connection.setReadTimeout(READ_TIMEOUT_MS);
                connection.setUseCaches(false);
                connection.setInstanceFollowRedirects(false);
                connection.setRequestProperty("Accept", "application/json");
                connection.setRequestProperty("User-Agent", "ZwerkWeather-OpenWeather/1");

                int status = connection.getResponseCode();
                DiagnosticLog.http(area, status,
                        android.os.SystemClock.elapsedRealtime() - diagnosticStart);
                boolean success = status >= 200 && status < 300;
                int limit = success ? MAX_SUCCESS_BODY_BYTES : MAX_ERROR_BODY_BYTES;
                long declaredLength = connection.getContentLength();
                if (declaredLength > limit) {
                    throw new IOException("OpenWeather " + kind + " response exceeded the allowed size");
                }
                InputStream stream = success ? connection.getInputStream() : connection.getErrorStream();
                String body = readBounded(stream, limit);
                if (!success) {
                    if (GoogleWeatherQuota.isOpenWeatherQuotaError(status, body)) {
                        GoogleWeatherQuota.recordServerLimitForProvider(
                                context, "owm", entry.value, connection.getHeaderField("Retry-After"));
                        DiagnosticLog.event(area, DiagnosticLog.Event.REQUEST_LIMIT);
                        continue;
                    }
                    String safeReason = WeatherApiActivity.sanitizeServiceMessage(serviceMessage(body));
                    if (status == 401 || status == 403) {
                        nonQuotaFailure = new IOException("OpenWeather API key rejected (HTTP " + status + ")");
                        continue;
                    }
                    throw new IOException("OpenWeather " + kind + " request failed (HTTP " + status + ")"
                            + (safeReason.isEmpty() ? "" : ": " + safeReason));
                }
                if (body.trim().isEmpty()) {
                    throw new IOException("OpenWeather " + kind + " returned an empty response");
                }
                if (active == null || !entry.id.equals(active.id)) {
                    ApiKeyPool.setActiveKey(context, ApiKeyPool.Provider.OPEN_WEATHER, entry.id);
                }
                return new JSONObject(body);
            } catch (IOException networkOrFormatError) {
                throw networkOrFormatError;
            } finally {
                if (connection != null) connection.disconnect();
            }
        }
        if (nonQuotaFailure != null) throw nonQuotaFailure;
        throw new GoogleWeatherQuota.LimitException("OpenWeather request limit reached");
    }

    private static String readBounded(InputStream stream, int maxBytes) throws IOException {
        if (stream == null) return "";
        try (InputStream input = stream; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int total = 0;
            int read;
            while ((read = input.read(buffer)) != -1) {
                total += read;
                if (total > maxBytes) throw new IOException("OpenWeather response exceeded size limit");
                output.write(buffer, 0, read);
            }
            return new String(output.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static String serviceMessage(String body) {
        if (body == null || body.trim().isEmpty()) return "";
        try {
            JSONObject obj = new JSONObject(body);
            return firstNonEmpty(obj.optString("message", ""), obj.optString("reason", ""));
        } catch (Exception ignored) {
            return "";
        }
    }

    static final class ZoneClock {
        final ZoneId zone;
        final int offsetSeconds;
        final String id;

        ZoneClock(ZoneId zone, int offsetSeconds, String id) {
            this.zone = zone;
            this.offsetSeconds = offsetSeconds;
            this.id = id;
        }
    }

    private static ZoneClock responseClock(JSONObject raw) {
        String timezoneId = raw == null ? "" : raw.optString("timezone", "").trim();
        int offset = raw == null ? 0 : raw.optInt("timezone_offset", 0);
        ZoneId zone = null;
        if (!timezoneId.isEmpty()) {
            try { zone = ZoneId.of(timezoneId); } catch (Exception ignored) { }
        }
        if (zone == null) {
            try { zone = ZoneOffset.ofTotalSeconds(offset); }
            catch (Exception ignored) { zone = ZoneOffset.UTC; offset = 0; }
        }
        return new ZoneClock(zone, offset, timezoneId.isEmpty() ? zone.getId() : timezoneId);
    }

    private static JSONObject timeZoneJson(ZoneClock clock) throws Exception {
        JSONObject out = new JSONObject();
        out.put("id", clock.id);
        out.put("utcOffsetSeconds", clock.offsetSeconds);
        return out;
    }

    private static JSONObject metadata(ZoneClock clock, JSONObject raw) throws Exception {
        JSONObject meta = new JSONObject();
        meta.put("source", "OpenWeather One Call 4.0");
        meta.put("provider", OpenMeteoConfig.OPEN_WEATHER);
        meta.put("complete", true);
        if (clock != null) meta.put("timeZone", clock.id);
        Double lat = finiteNumber(raw, "lat");
        Double lon = finiteNumber(raw, "lon");
        if (lat != null) meta.put("gridLatitude", lat);
        if (lon != null) meta.put("gridLongitude", lon);
        return meta;
    }

    private static JSONObject firstDataItem(JSONObject root) {
        if (root == null) return null;
        JSONArray data = root.optJSONArray("data");
        return data != null && data.length() > 0 ? data.optJSONObject(0) : null;
    }

    private static JSONObject firstWeatherItem(JSONObject entry) {
        if (entry == null) return null;
        JSONArray array = entry.optJSONArray("weather");
        return array != null && array.length() > 0 ? array.optJSONObject(0) : null;
    }

    private static Boolean resolveDaytime(
            JSONObject item, long dt, JSONObject dailyRaw, ZoneClock clock) {
        JSONObject weatherObj = firstWeatherItem(item);
        if (weatherObj != null) {
            String icon = weatherObj.optString("icon", "").trim();
            if (icon.endsWith("d")) return Boolean.TRUE;
            if (icon.endsWith("n")) return Boolean.FALSE;
        }
        long sunrise = item.optLong("sunrise", 0L);
        long sunset = item.optLong("sunset", 0L);
        if (sunrise > 0L && sunset > sunrise) {
            return dt >= sunrise && dt < sunset;
        }
        if (dailyRaw != null && dt > 0L) {
            JSONArray days = dailyRaw.optJSONArray("data");
            if (days != null) {
                LocalDate targetDate = Instant.ofEpochSecond(dt).atZone(clock.zone).toLocalDate();
                for (int i = 0; i < days.length(); i++) {
                    JSONObject day = days.optJSONObject(i);
                    if (day == null) continue;
                    long dayDt = day.optLong("dt", 0L);
                    if (dayDt <= 0L) continue;
                    LocalDate dayDate = Instant.ofEpochSecond(dayDt).atZone(clock.zone).toLocalDate();
                    if (!dayDate.equals(targetDate)) continue;
                    long sr = day.optLong("sunrise", 0L);
                    long ss = day.optLong("sunset", 0L);
                    if (sr > 0L && ss > sr) return dt >= sr && dt < ss;
                }
            }
        }
        return null;
    }

    private static final class PeriodCondition {
        boolean any;
        int weatherId;
        int bestSeverity = Integer.MIN_VALUE;
        String description = "";
        Double maxPop;
        double rainMm;
        double snowMm;
        boolean hasRain;
        boolean hasSnow;
    }

    private static PeriodCondition aggregateHourlyCondition(
            JSONArray hourlyItems, LocalDate targetDate, boolean daytime,
            long sunriseSec, long sunsetSec, ZoneClock clock) {
        PeriodCondition out = new PeriodCondition();
        if (hourlyItems == null || targetDate == null) return out;
        for (int i = 0; i < hourlyItems.length(); i++) {
            JSONObject item = hourlyItems.optJSONObject(i);
            if (item == null) continue;
            long dt = item.optLong("dt", 0L);
            if (dt <= 0L) continue;
            LocalDate itemDate = Instant.ofEpochSecond(dt).atZone(clock.zone).toLocalDate();
            if (!targetDate.equals(itemDate)) continue;
            boolean itemDaytime;
            JSONObject weather = firstWeatherItem(item);
            String icon = weather == null ? "" : weather.optString("icon", "");
            if (icon.endsWith("d")) itemDaytime = true;
            else if (icon.endsWith("n")) itemDaytime = false;
            else if (sunriseSec > 0L && sunsetSec > sunriseSec) itemDaytime = dt >= sunriseSec && dt < sunsetSec;
            else {
                int hour = LocalDateTime.ofInstant(Instant.ofEpochSecond(dt), clock.zone).getHour();
                itemDaytime = hour >= 6 && hour < 20;
            }
            if (itemDaytime != daytime) continue;
            out.any = true;
            if (weather != null) {
                int id = weather.optInt("id", 0);
                int severity = owmSeverity(id);
                if (severity >= out.bestSeverity) {
                    out.bestSeverity = severity;
                    out.weatherId = id;
                    out.description = weather.optString("description", "");
                }
            }
            Double pop = finiteNumber(item, "pop");
            if (pop != null) out.maxPop = out.maxPop == null ? pop : Math.max(out.maxPop, pop);
            Double rain = extractPrecipMm(item, "rain");
            if (rain != null) { out.rainMm += Math.max(0d, rain); out.hasRain = true; }
            Double snow = extractPrecipMm(item, "snow");
            if (snow != null) { out.snowMm += Math.max(0d, snow); out.hasSnow = true; }
        }
        return out;
    }

    private static JSONObject buildDayPeriodForecast(
            boolean isDaytime,
            PeriodCondition agg,
            JSONObject fallbackWeather,
            JSONObject fallbackPrecip,
            JSONObject dailyWind,
            Double uv) throws Exception {
        JSONObject out = new JSONObject();
        out.put("isDaytime", isDaytime);
        if (agg != null && agg.any && agg.weatherId > 0) {
            out.put("weatherCondition", weatherCondition(agg.weatherId, agg.description));
            JSONObject precip = precipitation(
                    agg.maxPop,
                    agg.hasRain ? agg.rainMm : null,
                    agg.hasSnow ? agg.snowMm : null);
            if (precip.length() > 0) out.put("precipitation", precip);
        } else {
            if (fallbackWeather != null) {
                out.put("weatherCondition", weatherCondition(
                        fallbackWeather.optInt("id", 0),
                        fallbackWeather.optString("description", "")));
            }
            if (fallbackPrecip != null && fallbackPrecip.length() > 0) {
                out.put("precipitation", new JSONObject(fallbackPrecip.toString()));
            }
        }
        if (dailyWind != null && dailyWind.length() > 0) out.put("wind", new JSONObject(dailyWind.toString()));
        if (isDaytime && uv != null) out.put("uvIndex", roundedNonNegativeInt(uv));
        return out;
    }

    static Double extractPrecipMm(JSONObject entry, String field) {
        if (entry == null || field == null || !entry.has(field) || entry.isNull(field)) return null;
        Object raw = entry.opt(field);
        if (raw instanceof Number) {
            double v = ((Number) raw).doubleValue();
            return Double.isFinite(v) ? Math.max(0d, v) : null;
        }
        if (raw instanceof JSONObject obj) {
            for (String sub : new String[]{"1h", "15m", "3h", "amount", "value"}) {
                Double v = finiteNumber(obj, sub);
                if (v != null) return Math.max(0d, v);
            }
        }
        return null;
    }

    private static JSONObject precipitation(
            Double popZeroToOne, Double rainMm, Double snowMm) throws Exception {
        JSONObject out = new JSONObject();
        if (popZeroToOne != null) {
            JSONObject probability = new JSONObject();
            double pct = popZeroToOne <= 1.0001d ? popZeroToOne * 100d : popZeroToOne;
            probability.put("percent", boundedPercent(pct));
            out.put("probability", probability);
        }
        if (rainMm != null || snowMm != null) {
            double totalMm = sumNonNull(rainMm, snowMm);
            out.put("qpf", precipitationQuantity(totalMm));
        }
        if (rainMm != null) out.put("rainQpf", precipitationQuantity(Math.max(0d, rainMm)));
        if (snowMm != null) out.put("snowfallAmount", precipitationQuantity(Math.max(0d, snowMm)));
        return out;
    }

    private static JSONObject precipitationQuantity(double millimeters) throws Exception {
        JSONObject out = new JSONObject();
        out.put("quantity", Math.max(0d, millimeters));
        out.put("unit", "MILLIMETERS");
        return out;
    }

    private static JSONObject wind(
            Double speedMetersPerSec, Double gustMetersPerSec, Double directionDeg) throws Exception {
        JSONObject out = new JSONObject();
        if (speedMetersPerSec != null) out.put("speed", speedQuantity(speedMetersPerSec * 3.6d));
        if (gustMetersPerSec != null) out.put("gust", speedQuantity(gustMetersPerSec * 3.6d));
        if (directionDeg != null) {
            JSONObject direction = new JSONObject();
            double normalized = normalizeDegrees(directionDeg);
            direction.put("degrees", normalized);
            direction.put("cardinal", cardinalName(normalized));
            out.put("direction", direction);
        }
        return out;
    }

    private static JSONObject speedQuantity(double kmh) throws Exception {
        JSONObject out = new JSONObject();
        out.put("value", Math.max(0d, kmh));
        out.put("unit", "KILOMETERS_PER_HOUR");
        return out;
    }

    private static JSONObject pressure(Double hpa) throws Exception {
        JSONObject out = new JSONObject();
        if (hpa != null) {
            out.put("meanSeaLevelMillibars", hpa);
            out.put("meanSeaLevelHectopascals", hpa);
            out.put("value", hpa);
            out.put("unit", "HECTOPASCALS");
        }
        return out;
    }

    private static JSONObject visibility(Double meters) throws Exception {
        if (meters == null) return null;
        JSONObject out = new JSONObject();
        out.put("distance", Math.max(0d, meters) / 1000d);
        out.put("value", Math.max(0d, meters) / 1000d);
        out.put("unit", "KILOMETERS");
        return out;
    }

    private static void putTemperature(JSONObject target, String key, Double celsius) throws Exception {
        if (target == null || celsius == null) return;
        JSONObject value = new JSONObject();
        value.put("degrees", celsius);
        value.put("value", celsius);
        value.put("unit", "CELSIUS");
        target.put(key, value);
    }

    private static JSONObject weatherCondition(int owmId, String rawDescription) throws Exception {
        String type = mapOwmConditionType(owmId);
        String text = formatDescription(rawDescription, type);
        JSONObject out = new JSONObject();
        out.put("type", type);
        JSONObject description = new JSONObject();
        description.put("text", text);
        out.put("description", description);
        out.put("openWeatherId", owmId);
        return out;
    }

    static String mapOwmConditionType(int id) {
        if (id >= 200 && id < 300) {
            return (id == 212 || id == 221) ? "HEAVY_THUNDERSTORM" : "THUNDERSTORM";
        }
        if (id >= 300 && id < 400) {
            return id == 302 || id == 312 || id == 314 ? "HEAVY_DRIZZLE"
                    : id == 300 || id == 310 ? "LIGHT_DRIZZLE" : "DRIZZLE";
        }
        if (id >= 500 && id < 600) {
            if (id == 511) return "FREEZING_RAIN";
            if (id == 500) return "LIGHT_RAIN";
            if (id == 501) return "RAIN";
            if (id >= 502 && id <= 504) return "HEAVY_RAIN";
            if (id == 520) return "LIGHT_RAIN_SHOWERS";
            if (id == 522 || id == 531) return "HEAVY_RAIN_SHOWERS";
            return "RAIN_SHOWERS";
        }
        if (id >= 600 && id < 700) {
            if (id == 600 || id == 615 || id == 620) return "LIGHT_SNOW";
            if (id == 602 || id == 622) return "HEAVY_SNOW";
            if (id == 611 || id == 612 || id == 613) return "SLEET";
            return "SNOW";
        }
        if (id >= 700 && id < 800) {
            return (id == 771 || id == 781) ? "WINDY" : "FOG";
        }
        if (id == 800) return "CLEAR";
        if (id == 801) return "MOSTLY_CLEAR";
        if (id == 802) return "PARTLY_CLOUDY";
        if (id == 803) return "MOSTLY_CLOUDY";
        if (id == 804) return "CLOUDY";
        return "WEATHER_CONDITION_UNSPECIFIED";
    }

    private static int owmSeverity(int id) {
        if (id >= 200 && id < 300) return 110;
        if (id == 511) return 96;
        if (id >= 600 && id < 700) return id == 602 || id == 622 ? 92 : 78;
        if (id >= 500 && id < 600) return id == 502 || id == 503 || id == 504 || id == 522 ? 94 : 74;
        if (id >= 300 && id < 400) return 64;
        if (id >= 700 && id < 800) return 52;
        if (id == 804) return 30;
        if (id == 803) return 22;
        if (id == 802) return 18;
        if (id == 801) return 10;
        if (id == 800) return 0;
        return 1;
    }

    private static String minuteSegmentType(
            JSONObject weatherObj, Double rainMm, Double snowMm, double totalMm) {
        if (snowMm != null && snowMm > 0d && (rainMm == null || snowMm >= rainMm)) return "SNOW";
        if (weatherObj != null) {
            int id = weatherObj.optInt("id", 0);
            if (id >= 600 && id < 700) return "SNOW";
        }
        if (totalMm > 0d || (rainMm != null && rainMm > 0d)) return "RAIN";
        return "NONE";
    }

    private static String minuteIntensityFromRate(double rateMmPerHour) {
        if (rateMmPerHour <= 0d) return "NO_INTENSITY";
        if (rateMmPerHour <= 2.5d) return "LIGHT";
        if (rateMmPerHour <= 7.5d) return "MODERATE";
        return "HEAVY";
    }

    private static String inferAlertSeverity(String event, String description) {
        String text = ((event == null ? "" : event) + " " + (description == null ? "" : description))
                .toLowerCase(Locale.ROOT);
        if (text.contains("extreme") || text.contains("tornado") || text.contains("hurricane")) return "EXTREME";
        if (text.contains("severe") || text.contains("warning") || text.contains("red")) return "SEVERE";
        if (text.contains("watch") || text.contains("advisory") || text.contains("moderate")) return "MODERATE";
        return "MINOR";
    }

    private static String owmLanguage(String languageTag) {
        if (languageTag == null || languageTag.trim().isEmpty()) return "";
        String tag = languageTag.trim().replace('_', '-');
        int dash = tag.indexOf('-');
        String lang = dash > 0 ? tag.substring(0, dash) : tag;
        return lang.toLowerCase(Locale.ROOT);
    }

    private static String formatDescription(String raw, String fallbackType) {
        String trimmed = raw == null ? "" : raw.trim();
        if (!trimmed.isEmpty()) {
            return Character.toUpperCase(trimmed.charAt(0)) + trimmed.substring(1);
        }
        String pretty = fallbackType.toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(pretty.charAt(0)) + pretty.substring(1);
    }

    private static Instant localMidnightToInstant(LocalDate date, ZoneClock clock) {
        try { return date.atStartOfDay(clock.zone).toInstant(); }
        catch (Exception ignored) {
            return date.atStartOfDay().toInstant(ZoneOffset.ofTotalSeconds(clock.offsetSeconds));
        }
    }

    private static JSONObject displayDateTime(LocalDateTime local) throws Exception {
        JSONObject out = new JSONObject();
        out.put("year", local.getYear());
        out.put("month", local.getMonthValue());
        out.put("day", local.getDayOfMonth());
        out.put("hours", local.getHour());
        out.put("minutes", local.getMinute());
        return out;
    }

    private static JSONObject displayDate(LocalDate date) throws Exception {
        JSONObject out = new JSONObject();
        out.put("year", date.getYear());
        out.put("month", date.getMonthValue());
        out.put("day", date.getDayOfMonth());
        return out;
    }

    private static String moonPhaseName(double phase) {
        double p = normalizedFraction(phase);
        if (p < 0.0625d || p >= 0.9375d) return "NEW_MOON";
        if (p < 0.1875d) return "WAXING_CRESCENT";
        if (p < 0.3125d) return "FIRST_QUARTER";
        if (p < 0.4375d) return "WAXING_GIBBOUS";
        if (p < 0.5625d) return "FULL_MOON";
        if (p < 0.6875d) return "WANING_GIBBOUS";
        if (p < 0.8125d) return "LAST_QUARTER";
        return "WANING_CRESCENT";
    }

    private static double normalizedFraction(double value) {
        double result = value % 1d;
        return result < 0d ? result + 1d : result;
    }

    private static String cardinalName(double degrees) {
        final String[] names = {
                "NORTH", "NORTH_NORTHEAST", "NORTHEAST", "EAST_NORTHEAST",
                "EAST", "EAST_SOUTHEAST", "SOUTHEAST", "SOUTH_SOUTHEAST",
                "SOUTH", "SOUTH_SOUTHWEST", "SOUTHWEST", "WEST_SOUTHWEST",
                "WEST", "WEST_NORTHWEST", "NORTHWEST", "NORTH_NORTHWEST"
        };
        int index = (int) Math.floor((normalizeDegrees(degrees) + 11.25d) / 22.5d) % 16;
        return names[index];
    }

    private static double normalizeDegrees(double value) {
        double result = value % 360d;
        return result < 0d ? result + 360d : result;
    }

    private static int boundedPercent(double value) {
        return (int) Math.round(Math.max(0d, Math.min(100d, value)));
    }

    private static int roundedNonNegativeInt(double value) {
        return (int) Math.round(Math.max(0d, value));
    }

    private static Double finiteNumber(JSONObject object, String key) {
        if (object == null || key == null || !object.has(key) || object.isNull(key)) return null;
        double value = object.optDouble(key, Double.NaN);
        return Double.isFinite(value) ? value : null;
    }

    private static double sumNonNull(Double a, Double b) {
        return (a == null ? 0d : Math.max(0d, a)) + (b == null ? 0d : Math.max(0d, b));
    }

    private static Double maxNonNull(Double... values) {
        Double best = null;
        for (Double v : values) {
            if (v != null && (best == null || v > best)) best = v;
        }
        return best;
    }

    private static Double minNonNull(Double... values) {
        Double best = null;
        for (Double v : values) {
            if (v != null && (best == null || v < best)) best = v;
        }
        return best;
    }

    private static String firstNonEmpty(String a, String b) {
        if (a != null && !a.trim().isEmpty()) return a.trim();
        return b == null ? "" : b.trim();
    }

    private static JSONObject copy(JSONObject source) throws Exception {
        return source == null ? new JSONObject() : new JSONObject(source.toString());
    }

    private static void validateCoordinates(double lat, double lon) {
        if (!Double.isFinite(lat) || lat < -90d || lat > 90d) {
            throw new IllegalArgumentException("Latitude must be finite and between -90 and 90 degrees");
        }
        if (!Double.isFinite(lon) || lon < -180d || lon > 180d) {
            throw new IllegalArgumentException("Longitude must be finite and between -180 and 180 degrees");
        }
    }
}
