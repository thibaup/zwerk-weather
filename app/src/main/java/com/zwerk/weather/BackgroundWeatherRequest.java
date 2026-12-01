package com.zwerk.weather;

import android.content.Context;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Google requests made by scheduled jobs share the same local request budget and key rotation. */
final class BackgroundWeatherRequest {
    static JSONObject request(Context context, String address, DiagnosticLog.Area area) throws Exception {
        String googleApiKey = null;
        if (isGoogleApisUrl(address) && !hasKeyQueryParam(address)) {
            java.util.List<ApiKeyPool.KeyEntry> candidates =
                    ApiKeyPool.orderedCandidates(context, ApiKeyPool.Provider.GOOGLE);
            if (!candidates.isEmpty()) {
                return requestWithKeyPool(context, address, area, candidates);
            }
            googleApiKey = ApiKeyStore.read(context, WeatherActivityFoundation.API_KEY_FILE);
        }
        return request(context, address, area, googleApiKey);
    }

    private static JSONObject requestWithKeyPool(
            Context context,
            String address,
            DiagnosticLog.Area area,
            java.util.List<ApiKeyPool.KeyEntry> candidates) throws Exception {
        ApiKeyPool.KeyEntry active = ApiKeyPool.activeKey(context, ApiKeyPool.Provider.GOOGLE);
        for (ApiKeyPool.KeyEntry entry : candidates) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            if (GoogleWeatherQuota.isServerCoolingDown(context, entry.value)
                    || !ApiRequestBudgetManager.hasCapacityForKey(
                            context, ApiRequestBudgetManager.Category.WEATHER, entry.value)) {
                continue;
            }
            try {
                JSONObject res = requestSingleKey(context, address, area, entry.value, true);
                if (active == null || !entry.id.equals(active.id)) {
                    ApiKeyPool.setActiveKey(context, ApiKeyPool.Provider.GOOGLE, entry.id);
                }
                return res;
            } catch (GoogleWeatherQuota.LimitException ignoredAndRotate) {
                // Cooldown/budget already recorded; advance to next saved key.
            }
        }
        DiagnosticLog.event(area, DiagnosticLog.Event.REQUEST_LIMIT);
        throw new GoogleWeatherQuota.LimitException("Weather request limit reached");
    }

    static JSONObject request(Context context, String address, DiagnosticLog.Area area,
            String googleApiKey) throws Exception {
        return requestSingleKey(context, address, area, googleApiKey, false);
    }

    private static JSONObject requestSingleKey(Context context, String address, DiagnosticLog.Area area,
            String googleApiKey, boolean perKeyBudget) throws Exception {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        boolean limitBlocked = perKeyBudget
                ? (GoogleWeatherQuota.isServerCoolingDown(context, googleApiKey)
                        || !ApiRequestBudgetManager.tryAcquireForKey(
                                context, ApiRequestBudgetManager.Category.WEATHER, googleApiKey).allowed)
                : (GoogleWeatherQuota.shouldUseFallback(context, googleApiKey)
                        || !ApiRequestBudgetManager.tryAcquire(
                                context, ApiRequestBudgetManager.Category.WEATHER).allowed);
        if (limitBlocked) {
            DiagnosticLog.event(area, DiagnosticLog.Event.REQUEST_LIMIT);
            throw new GoogleWeatherQuota.LimitException("Weather request limit reached");
        }
        long diagnosticStart = android.os.SystemClock.elapsedRealtime();
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(12_000);
        connection.setReadTimeout(18_000);
        connection.setRequestProperty("Accept", "application/json");
        if (googleApiKey != null && !googleApiKey.trim().isEmpty()) {
            connection.setRequestProperty("X-Goog-Api-Key", googleApiKey.trim());
        }
        RainAlertManager.applyAndroidApiKeyRestrictionHeaders(context, connection);
        try {
            int status = connection.getResponseCode();
            DiagnosticLog.http(area, status, android.os.SystemClock.elapsedRealtime() - diagnosticStart);
            if (status != 200) {
                String body = WeatherApiActivity.readUtf8Bounded(connection.getErrorStream(), 8 * 1024);
                String reason = WeatherApiActivity.optionalFailureReason(body, status);
                String serviceStatus = WeatherApiActivity.parseSafeServiceError(body).status;
                if (GoogleWeatherQuota.isServerQuotaError(status, reason)
                        || GoogleWeatherQuota.isServerQuotaError(status, serviceStatus)) {
                    GoogleWeatherQuota.recordServerLimit(
                            context, googleApiKey, connection.getHeaderField("Retry-After"));
                    throw new GoogleWeatherQuota.LimitException("Google Weather quota reached");
                }
                throw new IllegalStateException("Weather service unavailable");
            }
            try (InputStream input = connection.getInputStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                    if (output.size() + count > 2 * 1024 * 1024) throw new IllegalStateException("Response too large");
                    output.write(buffer, 0, count);
                }
                return new JSONObject(output.toString(StandardCharsets.UTF_8.name()));
            }
        } finally { connection.disconnect(); }
    }

    private static boolean isGoogleApisUrl(String address) {
        if (address == null) return false;
        try {
            String host = new URL(address).getHost();
            if (host == null) return false;
            String lower = host.toLowerCase(Locale.ROOT);
            return "googleapis.com".equals(lower) || lower.endsWith(".googleapis.com");
        } catch (Exception ignored) {
            return false;
        }
    }

    private static boolean hasKeyQueryParam(String address) {
        if (address == null) return false;
        int q = address.indexOf('?');
        if (q < 0) return false;
        String query = address.substring(q + 1);
        return query.startsWith("key=") || query.contains("&key=");
    }
}
