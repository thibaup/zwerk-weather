package com.zwerk.weather;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

final class OpenMeteoEnvironmentClient {
    private static final String[] POLLEN_KEYS = {
            "alder_pollen", "birch_pollen", "grass_pollen", "mugwort_pollen",
            "olive_pollen", "ragweed_pollen"
    };
    private static final String[] POLLEN_LABELS = {
            "Alder", "Birch", "Grass", "Mugwort", "Olive", "Ragweed"
    };
    private static final String AIR_VARS = "european_aqi,us_aqi,pm10,pm2_5,carbon_monoxide,"
            + "nitrogen_dioxide,sulphur_dioxide,ozone";
    private static final String POLLEN_VARS = "alder_pollen,birch_pollen,grass_pollen,"
            + "mugwort_pollen,olive_pollen,ragweed_pollen";

    private OpenMeteoEnvironmentClient() { }

    static OptionalDataState loadAirQuality(Context context, int generation, double lat, double lon,
            String language, String paidKey) throws Exception {
        JSONObject response = request(context, lat, lon, AIR_VARS, 2, paidKey,
                OpenMeteoRequestBudgetManager.Category.AIR_QUALITY);
        JSONObject current = response.optJSONObject("current");
        Double european = number(current, "european_aqi");
        Double us = number(current, "us_aqi");
        if (european == null && us == null) {
            return noData(generation, lat, lon, language,
                    UiTranslations.text(context, "Air quality has no data here"));
        }
        boolean useEuropean = european != null;
        int aqi = (int) Math.round(useEuropean ? european : us);
        String scale = useEuropean ? "European AQI" : "US AQI";
        String category = useEuropean ? europeanCategory(aqi) : usCategory(aqi);
        JSONObject details = new JSONObject();
        details.put("_openMeteo", true);
        details.put("current", current);
        details.put("raw", response);
        details.put("scale", scale);
        String localizedCategory = UiTranslations.text(context, category);
        return new OptionalDataState(generation, lat, lon, language, false, true,
                aqi + "\n" + localizedCategory,
                scale + " " + aqi + ", " + localizedCategory, details);
    }

    static OptionalDataState loadPollen(Context context, int generation, double lat, double lon,
            String language, String paidKey) throws Exception {
        JSONObject response = request(context, lat, lon, POLLEN_VARS, 4, paidKey,
                OpenMeteoRequestBudgetManager.Category.POLLEN);
        JSONObject current = response.optJSONObject("current");
        JSONObject hourly = response.optJSONObject("hourly");
        boolean anyReading = false;
        double highest = 0d;
        String dominant = "";
        for (int i = 0; i < POLLEN_KEYS.length; i++) {
            Double value = number(current, POLLEN_KEYS[i]);
            if (value == null) value = firstAvailable(hourly, POLLEN_KEYS[i]);
            if (value != null) {
                anyReading = true;
                if (value > highest) {
                    highest = value;
                    dominant = POLLEN_LABELS[i];
                }
            }
        }
        if (!anyReading) {
            return noData(generation, lat, lon, language,
                    UiTranslations.text(context, "Pollen unavailable here"));
        }
        JSONObject details = new JSONObject();
        details.put("_openMeteo", true);
        details.put("raw", response);
        if (highest <= 0d || dominant.isEmpty()) {
            String noneLabel = UiTranslations.text(context, "Pollen: None");
            String value = noneLabel + "\n0 " + UiTranslations.text(context, "grains/m³");
            return new OptionalDataState(generation, lat, lon, language, false, true,
                    value, UiTranslations.text(context, "No pollen detected"),
                    details);
        }
        String localizedPlant = UiTranslations.text(context, dominant);
        String value = localizedPlant + "\n" + format(highest) + " "
                + UiTranslations.text(context, "grains/m³");
        return new OptionalDataState(generation, lat, lon, language, false, true,
                value, localizedPlant + " " + UiTranslations.text(context, "pollen") + " "
                        + format(highest) + " "
                        + UiTranslations.text(context, "grains per cubic meter"),
                details);
    }

    static String[] pollenKeys() { return POLLEN_KEYS.clone(); }
    static String[] pollenLabels() { return POLLEN_LABELS.clone(); }

    static String europeanCategory(int aqi) {
        if (aqi <= 20) return "Good";
        if (aqi <= 40) return "Fair";
        if (aqi <= 60) return "Moderate";
        if (aqi <= 80) return "Poor";
        if (aqi <= 100) return "Very poor";
        return "Extremely poor";
    }

    static String usCategory(int aqi) {
        if (aqi <= 50) return "Good";
        if (aqi <= 100) return "Moderate";
        if (aqi <= 150) return "Unhealthy for sensitive groups";
        if (aqi <= 200) return "Unhealthy";
        if (aqi <= 300) return "Very unhealthy";
        return "Hazardous";
    }

    static Double number(JSONObject object, String key) {
        if (object == null || key == null || !object.has(key) || object.isNull(key)) return null;
        double value = object.optDouble(key, Double.NaN);
        return Double.isFinite(value) ? value : null;
    }

    static Double numberAt(JSONObject object, String key, int index) {
        JSONArray values = object == null ? null : object.optJSONArray(key);
        if (values == null || index < 0 || index >= values.length() || values.isNull(index)) return null;
        double value = values.optDouble(index, Double.NaN);
        return Double.isFinite(value) ? value : null;
    }

    static String format(double value) {
        return String.format(Locale.getDefault(), value < 10d ? "%.1f" : "%.0f", value);
    }

    private static Double firstAvailable(JSONObject hourly, String key) {
        JSONArray values = hourly == null ? null : hourly.optJSONArray(key);
        if (values == null) return null;
        for (int i = 0; i < Math.min(values.length(), 24); i++) {
            Double value = numberAt(hourly, key, i);
            if (value != null) return value;
        }
        return null;
    }

    private static OptionalDataState noData(int generation, double lat, double lon,
            String language, String message) throws Exception {
        JSONObject marker = new JSONObject();
        marker.put("_noData", true);
        marker.put("_openMeteo", true);
        return new OptionalDataState(generation, lat, lon, language, false, false,
                "Unavailable", message, marker);
    }

    private static JSONObject request(Context context, double lat, double lon, String variables,
            int days, String paidKey, OpenMeteoRequestBudgetManager.Category category)
            throws Exception {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        if (!Double.isFinite(lat) || !Double.isFinite(lon)
                || lat < -90d || lat > 90d || lon < -180d || lon > 180d) {
            throw new IllegalArgumentException("Invalid weather coordinates");
        }
        String key = paidKey == null ? "" : paidKey.trim();
        if (key.isEmpty()) {
            return requestForKey(context, lat, lon, variables, days, "", category);
        }

        java.util.List<ApiKeyPool.KeyEntry> candidates =
                ApiKeyPool.orderedCandidates(context, ApiKeyPool.Provider.OPEN_METEO);
        if (candidates.isEmpty()) {
            return requestForKey(context, lat, lon, variables, days, key, category);
        }
        return OpenMeteoForecastClient.withKeyRotation(candidates,
                entry -> requestForKey(context, lat, lon, variables, days, entry.value, category),
                OpenMeteoForecastClient.rotationPolicy(context, key));
    }

    private static JSONObject requestForKey(Context context, double lat, double lon,
            String variables, int days, String key,
            OpenMeteoRequestBudgetManager.Category category) throws Exception {
        String host = key.isEmpty() ? "air-quality-api.open-meteo.com"
                : "customer-air-quality-api.open-meteo.com";
        String address = "https://" + host + "/v1/air-quality?latitude=" + lat
                + "&longitude=" + lon + "&current=" + variables + "&hourly=" + variables
                + "&timezone=auto&forecast_days=" + days;
        if (!key.isEmpty()) {
            address += "&apikey=" + URLEncoder.encode(key, StandardCharsets.UTF_8.name());
        }
        OpenMeteoRequestBudgetManager.Decision budget =
                OpenMeteoRequestBudgetManager.tryAcquireForKey(context, category, key);
        if (!budget.allowed) {
            DiagnosticLog.event(DiagnosticLog.Area.OPEN_METEO, DiagnosticLog.Event.REQUEST_LIMIT);
            throw new OpenMeteoForecastClient.LocalBudgetException(budget.message);
        }
        long diagnosticStart = android.os.SystemClock.elapsedRealtime();
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(8000);
        connection.setReadTimeout(12000);
        connection.setRequestProperty("Accept", "application/json");
        try {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            int status = connection.getResponseCode();
            DiagnosticLog.http(DiagnosticLog.Area.OPEN_METEO, status,
                    android.os.SystemClock.elapsedRealtime() - diagnosticStart);
            if (status < 200 || status >= 300) {
                IOException failure = new IOException("Open-Meteo air quality HTTP " + status);
                if (status == 429 && !key.isEmpty()) {
                    throw new OpenMeteoForecastClient.QuotaHttpException(
                            connection.getHeaderField("Retry-After"), failure);
                }
                throw failure;
            }
            try (InputStream input = connection.getInputStream()) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                JSONObject result = new JSONObject(
                        WeatherApiActivity.readUtf8Strict(input, WeatherApiActivity.MAX_OPTIONAL_JSON_RESPONSE_BYTES));
                if (result.optBoolean("error", false)) {
                    throw new java.io.IOException("Open-Meteo air quality request failed");
                }
                return result;
            }
        } catch (InterruptedException interrupted) {
            throw interrupted;
        } catch (Exception error) {
            DiagnosticLog.error(DiagnosticLog.Area.OPEN_METEO, error);
            throw error;
        } finally {
            connection.disconnect();
        }
    }
}
