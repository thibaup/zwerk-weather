package com.zwerk.weather;

import android.util.Log;

import android.system.Os;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;


abstract class OptionalWeatherDataActivity extends WeatherApiActivity {
    private static final long OPTIONAL_CLEANUP_INTERVAL_MS = 60L * 60L * 1000L;
    private static volatile boolean legacyOptionalCleaned;
    private static volatile long lastOptionalCleanupAtMs;
    private final HashMap<String, SevereAlertCache.Entry> alertMemoryCache = new HashMap<>();
    private final HashSet<String> alertLoadsInFlight = new HashSet<>();
    private final Object[] optionalRequestLocks = new Object[16];
    private SevereAlertCache severeAlertCache;
    private static final long OPTIONAL_RESULT_GROUPING_MS = 80L;
    private boolean overviewRerenderHeld;
    private boolean overviewRerenderPending;
    private final Runnable optionalResultRerender = () -> {
        if (!isFinishing() && !isDestroyed()) rerenderOverviewPreservingScroll();
    };

    private Object optionalRequestLock(String scope) {
        int index = (scope.hashCode() & Integer.MAX_VALUE) % optionalRequestLocks.length;
        synchronized (optionalRequestLocks) {
            if (optionalRequestLocks[index] == null) optionalRequestLocks[index] = new Object();
            return optionalRequestLocks[index];
        }
    }

    boolean airQualityEnabled() {
        return weatherPreferences.airQualityEnabled();
    }

    boolean pollenEnabled() {
        return weatherPreferences.pollenEnabled();
    }

    boolean severeAlertsEnabled() {
        return SevereAlertManager.isEnabled(this);
    }

    void requestEnabledOptionalDataForCurrentScope() {
        // Every request first shows its loading state; rebuild the page once for all of them.
        overviewRerenderHeld = true;
        try {
            if (airQualityEnabled()) requestOptionalData(true, false, false);
            if (pollenEnabled()) requestOptionalData(false, true, false);
            if (severeAlertsEnabled()) requestSevereWeatherAlerts();
        } finally {
            overviewRerenderHeld = false;
            if (overviewRerenderPending) {
                overviewRerenderPending = false;
                rerenderOverviewPreservingScroll();
            }
        }
    }

    private void showOptionalDataLoading() {
        if (overviewRerenderHeld) overviewRerenderPending = true;
        else rerenderOverviewPreservingScroll();
    }

    /** Results tend to arrive together; one page rebuild then shows them all. */
    private void showOptionalDataResult() {
        if (mainScroll == null) {
            rerenderOverviewPreservingScroll();
            return;
        }
        mainScroll.removeCallbacks(optionalResultRerender);
        mainScroll.postDelayed(optionalResultRerender, OPTIONAL_RESULT_GROUPING_MS);
    }

    void applyOptionalPreferenceChanges(
            boolean airChanged, boolean pollenChanged, boolean alertsChanged,
            boolean requestEnabledData) {
        boolean rerender = false;
        synchronized (optionalDataLock) {
            if (airChanged) {
                airQualityRequestSerial++;
                airQualityState = null;
                rerender = true;
            }
            if (pollenChanged) {
                pollenRequestSerial++;
                pollenState = null;
                rerender = true;
            }
            if (alertsChanged) {
                severeAlertsRequestSerial++;
                severeAlertsState = null;
                rerender = true;
            }
        }
        if (rerender) rerenderOverviewPreservingScroll();
        if (!requestEnabledData) return;
        if (airChanged && airQualityEnabled()) requestOptionalData(true, false, false);
        if (pollenChanged && pollenEnabled()) requestOptionalData(false, true, false);
        if (alertsChanged && severeAlertsEnabled()) requestSevereWeatherAlerts();
    }

    void requestSevereWeatherAlerts() {
        if (!severeAlertsEnabled()) return;
        final int generation = weatherRequestGeneration;
        final double lat = latitude;
        final double lon = longitude;
        final String language = Locale.getDefault().toLanguageTag();
        final String provider = OpenMeteoConfig.provider(this);
        final JSONArray alertIds = lastCurrentWeather != null && displayedForecastMatchesSelection()
                ? lastCurrentWeather.optJSONArray("_openWeatherAlertIds") : null;
        final String scopeKey = SevereAlertCache.key(lat, lon, language, provider);
        final long serial;
        final String requestKey;
        SevereAlertCache.Entry inMemory;
        boolean startLoad;
        synchronized (optionalDataLock) {
            OptionalDataState state = severeAlertsState;
            if (state != null && provider.equals(severeAlertsProvider)
                    && state.matches(generation, lat, lon, language)) return;
            severeAlertsProvider = provider;
            serial = severeAlertsRequestSerial;
            requestKey = scopeKey + "|" + generation + "|" + serial;
            inMemory = alertMemoryCache.get(scopeKey);
            if (inMemory != null && inMemory.fresh()) {
                severeAlertsState = alertState(generation, lat, lon, language,
                        inMemory.response);
                startLoad = false;
            } else {
                alertMemoryCache.remove(scopeKey);
                severeAlertsState = new OptionalDataState(
                        generation, lat, lon, language, true, false, "", "Weather alerts loading");
                startLoad = alertLoadsInFlight.add(requestKey);
            }
        }
        showOptionalDataLoading();
        if (inMemory != null && inMemory.fresh() || !startLoad) return;
        optionalExecutor.execute(() -> {
            SevereAlertCache.Entry result = null;
            boolean fetchedFromNetwork = false;
            try {
                if (severeAlertCache == null) severeAlertCache = new SevereAlertCache(this);
                result = severeAlertCache.read(lat, lon, language, provider);
                if (result == null && severeAlertsEnabled() && provider.equals(OpenMeteoConfig.provider(this))) {
                    JSONObject response = null;
                    if (OpenMeteoConfig.OPEN_WEATHER.equals(provider)) {
                        response = OpenWeatherClient.loadAlerts(this, lat, lon, language, alertIds);
                    } else if (OpenMeteoConfig.GOOGLE.equals(provider)) {
                        String key = readApiKey();
                        if (!key.isEmpty()) response = loadSevereAlerts(lat, lon, language, key);
                    }
                    if (response != null && provider.equals(OpenMeteoConfig.provider(this))) {
                        result = new SevereAlertCache.Entry(response, System.currentTimeMillis());
                        severeAlertCache.write(lat, lon, language, provider, response);
                        fetchedFromNetwork = true;
                    }
                }
            } catch (Exception ignored) { }
            final SevereAlertCache.Entry delivered = result;
            final boolean notify = fetchedFromNetwork;
            runOnUiThread(() -> {
                synchronized (optionalDataLock) {
                    alertLoadsInFlight.remove(requestKey);
                    if (serial != severeAlertsRequestSerial || !provider.equals(OpenMeteoConfig.provider(this))) return;
                    if (delivered != null && generation == weatherRequestGeneration) {
                        alertMemoryCache.put(scopeKey, delivered);
                    }
                }
                if (isFinishing() || isDestroyed() || generation != weatherRequestGeneration
                        || !severeAlertsEnabled()
                        || !SevereAlertCache.key(latitude, longitude,
                                Locale.getDefault().toLanguageTag(), provider).equals(scopeKey)) return;
                severeAlertsState = delivered == null
                        ? optionalUnavailable(generation, lat, lon, language,
                                "Weather alerts unavailable")
                        : alertState(generation, lat, lon, language,
                                delivered.response);
                if (notify && delivered != null) notifyNewSevereAlert(delivered.response);
                showOptionalDataResult();
            });
        });
    }

    private OptionalDataState alertState(int generation, double lat, double lon,
            String language, JSONObject response) {
        JSONArray alerts = response == null ? null : response.optJSONArray("weatherAlerts");
        int count = WeatherAlerts.active(alerts, System.currentTimeMillis()).length();
        return new OptionalDataState(generation, lat, lon, language, false, true,
                Integer.toString(count), count == 1 ? "1 active weather alert"
                        : count + " active weather alerts", response);
    }

    private JSONObject loadSevereAlerts(double lat, double lon, String language, String key)
            throws Exception {
        StringBuilder address = new StringBuilder(WEATHER_ALERTS_ENDPOINT)
                .append("?location.latitude=").append(lat)
                .append("&location.longitude=").append(lon);
        if (!language.isEmpty()) {
            address.append("&languageCode=")
                    .append(URLEncoder.encode(language, StandardCharsets.UTF_8.name()));
        }
        String baseAddress = address.toString();
        JSONObject response = null;
        JSONArray combinedAlerts = new JSONArray();
        HashSet<String> seenTokens = new HashSet<>();
        String pageToken = "";
        do {
            String pageAddress = baseAddress;
            if (!pageToken.isEmpty()) {
                pageAddress += "&pageToken="
                        + URLEncoder.encode(pageToken, StandardCharsets.UTF_8.name());
            }
            JSONObject page = requestOptionalJson("weather-alerts", pageAddress, "GET", null);
            if (response == null) response = page;
            JSONArray pageAlerts = page.optJSONArray("weatherAlerts");
            if (pageAlerts != null) {
                for (int i = 0; i < pageAlerts.length(); i++) {
                    JSONObject alert = pageAlerts.optJSONObject(i);
                    if (alert != null) combinedAlerts.put(alert);
                }
            }
            String next = page.optString("nextPageToken", "").trim();
            pageToken = next.isEmpty() || !seenTokens.add(next) ? "" : next;
        } while (!pageToken.isEmpty());
        if (response == null) response = new JSONObject();
        response.put("weatherAlerts", combinedAlerts);
        response.remove("nextPageToken");
        response.put("_fetchedAtMillis", System.currentTimeMillis());
        return response;
    }

    void requestOptionalData(boolean airQuality, boolean pollen, boolean force) {
        if (airQuality == pollen) return;
        final boolean enabled = airQuality ? airQualityEnabled() : pollenEnabled();
        if (!enabled) return;

        final int generation = weatherRequestGeneration;
        final double lat = latitude;
        final double lon = longitude;
        final String language = Locale.getDefault().toLanguageTag();
        final String initialProvider = OpenMeteoConfig.provider(this);
        final boolean useOpenMeteoEnv = OpenMeteoConfig.OPEN_METEO.equals(initialProvider)
                || OpenMeteoConfig.OPEN_WEATHER.equals(initialProvider);
        final String providerScope = OpenMeteoConfig.cacheScope(this);
        final long requestSerial;
        synchronized (optionalDataLock) {
            OptionalDataState state = airQuality ? airQualityState : pollenState;
            if (state != null && state.matches(generation, lat, lon, language)) {
                if (state.loading) return;
                if (!force) return;
            }
            requestSerial = airQuality ? ++airQualityRequestSerial : ++pollenRequestSerial;
            OptionalDataState loading = new OptionalDataState(
                    generation, lat, lon, language,
                    true, false, "Loading…",
                    airQuality ? "Air quality loading" : "Pollen loading");
            if (airQuality) airQualityState = loading;
            else pollenState = loading;
        }
        showOptionalDataLoading();

        optionalExecutor.execute(() -> {
            OptionalDataState result;
            String endpointName = useOpenMeteoEnv ? "open-meteo-air-quality"
                    : airQuality ? "air-quality-current" : "pollen-forecast";
            try {
                String fetchScope = (airQuality ? "air" : "pollen") + "|" + providerScope
                        + "|" + String.format(Locale.US, "%.5f|%.5f", lat, lon)
                        + "|" + language;
                synchronized (optionalRequestLock(fetchScope)) {
                    OptionalDataState cached = force
                            ? null
                            : readFreshOptionalDataCache(
                                    airQuality, generation, lat, lon, language);
                    if (cached != null) {
                        result = cached;
                    } else {
                        String key = useOpenMeteoEnv
                                ? OpenMeteoConfig.readCustomerKey(this) : readApiKey();
                        if (useOpenMeteoEnv) {
                            result = airQuality
                                    ? OpenMeteoEnvironmentClient.loadAirQuality(
                                            this, generation, lat, lon, language, key)
                                    : OpenMeteoEnvironmentClient.loadPollen(
                                            this, generation, lat, lon, language, key);
                        } else if (key.isEmpty()) {
                            result = optionalUnavailable(
                                    generation, lat, lon, language,
                                    airQuality ? "Air quality unavailable" : "Pollen unavailable");
                        } else {
                            result = GoogleWeatherQuota.withAccessFallback(
                                    () -> airQuality
                                            ? loadAirQualityState(generation, lat, lon, language, key)
                                            : loadPollenState(generation, lat, lon, language, key),
                                    () -> {
                                        requireOptionalScopeCurrent(generation, lat, lon, language);
                                        String modelKey = OpenMeteoConfig.readCustomerKey(this);
                                        return airQuality
                                                ? OpenMeteoEnvironmentClient.loadAirQuality(
                                                        this, generation, lat, lon, language, modelKey)
                                                : OpenMeteoEnvironmentClient.loadPollen(
                                                        this, generation, lat, lon, language, modelKey);
                                    });
                        }
                        if ((result.available || isOptionalNoData(result))
                                && providerScope.equals(OpenMeteoConfig.cacheScope(this))) {
                            persistOptionalDataCacheQuietly(
                                    airQuality, generation, lat, lon, language,
                                    result, requestSerial);
                        }
                    }
                }
            } catch (OptionalRequestException error) {
                if (isDebugBuild()) {
                    Log.d(LOG_TAG, "optional endpoint=" + endpointName
                            + " status=" + error.statusCode
                            + " reason=" + error.reason);
                }
                boolean keyBlocked = error.statusCode == 403
                        && "API_KEY_SERVICE_BLOCKED".equals(error.reason);
                boolean requestLimited = "APP_REQUEST_LIMIT".equals(error.reason);
                result = optionalUnavailable(
                        generation, lat, lon, language,
                        requestLimited ? "Limit reached" : (keyBlocked ? "Key blocked" : "Unavailable"),
                        requestLimited
                                ? error.detail
                                : keyBlocked
                                ? (airQuality
                                        ? "Air Quality API is not allowed by this API key's restrictions"
                                        : "Pollen API is not allowed by this API key's restrictions")
                                : (airQuality ? "Air quality unavailable" : "Pollen unavailable"));
            } catch (Exception ignored) {
                if (isDebugBuild()) {
                    Log.d(LOG_TAG, "optional endpoint=" + endpointName + " status=local-error");
                }
                result = optionalUnavailable(
                        generation, lat, lon, language,
                        airQuality ? "Air quality unavailable" : "Pollen unavailable");
            }

            final OptionalDataState delivered = result;
            runOnUiThread(() -> {
                if (!optionalScopeCurrent(generation, lat, lon, language)
                        || !initialProvider.equals(OpenMeteoConfig.provider(this))) return;
                if (airQuality && !airQualityEnabled()) return;
                if (pollen && !pollenEnabled()) return;
                synchronized (optionalDataLock) {
                    long currentSerial = airQuality ? airQualityRequestSerial : pollenRequestSerial;
                    if (requestSerial != currentSerial) return;
                    OptionalDataState pending = airQuality ? airQualityState : pollenState;
                    if (pending == null || !pending.matches(generation, lat, lon, language)) return;
                    if (airQuality) airQualityState = delivered;
                    else pollenState = delivered;
                }
                showOptionalDataResult();
            });
        });
    }

    boolean optionalScopeCurrent(
            int generation, double lat, double lon, String language) {
        return generation == weatherRequestGeneration
                && Double.doubleToLongBits(latitude) == Double.doubleToLongBits(lat)
                && Double.doubleToLongBits(longitude) == Double.doubleToLongBits(lon)
                && Locale.getDefault().toLanguageTag().equals(language);
    }

    void requireOptionalScopeCurrent(
            int generation, double lat, double lon, String language)
            throws SupersededWeatherRequestException {
        if (!optionalScopeCurrent(generation, lat, lon, language)) {
            throw new SupersededWeatherRequestException();
        }
    }

    OptionalDataState optionalUnavailable(
            int generation,
            double lat,
            double lon,
            String language,
            String accessibility) {
        return optionalUnavailable(
                generation, lat, lon, language, "Unavailable", accessibility);
    }

    OptionalDataState optionalUnavailable(
            int generation,
            double lat,
            double lon,
            String language,
            String value,
            String accessibility) {
        return new OptionalDataState(
                generation, lat, lon, language,
                false, false, value, accessibility);
    }

    private OptionalDataState optionalNoData(int generation, double lat, double lon,
            String language, String message) {
        JSONObject marker = new JSONObject();
        try { marker.put("_noData", true); } catch (Exception ignored) { }
        return new OptionalDataState(generation, lat, lon, language,
                false, false, "Unavailable", message, marker);
    }

    private static boolean isOptionalNoData(OptionalDataState state) {
        return state != null && !state.available && state.details != null
                && state.details.optBoolean("_noData", false);
    }

    void rerenderOverviewPreservingScroll() {
        if (lastCurrentWeather == null || lastDailyWeather == null) return;
        int scrollY = mainScroll == null ? 0 : mainScroll.getScrollY();
        renderOverviewContent();
        if (activePageContent == overviewPageContent && mainScroll != null) {
            mainScroll.post(() -> mainScroll.scrollTo(0, Math.max(0, scrollY)));
        }
        if (headerGlass != null) headerGlass.requestBlurRefresh();
    }


    void cleanupOptionalCaches() {
        if (!legacyOptionalCleaned) {
            legacyOptionalCleaned = true;
            File filesDir = getFilesDir();
            File cacheDir = getCacheDir();
            if (filesDir != null && !filesDir.equals(cacheDir)) {
                CacheKeys.deleteLegacyFiles(
                        filesDir, AIR_QUALITY_CACHE_ROOT_PREFIX, POLLEN_CACHE_ROOT_PREFIX);
            }
        }
        long now = System.currentTimeMillis();
        if (lastOptionalCleanupAtMs > 0L && now >= lastOptionalCleanupAtMs
                && now - lastOptionalCleanupAtMs < OPTIONAL_CLEANUP_INTERVAL_MS) {
            return;
        }
        lastOptionalCleanupAtMs = now;
        File[] files = getCacheDir().listFiles();
        if (files == null) return;
        for (File file : files) {
            if (file == null || !file.isFile()) continue;
            String name = file.getName();
            boolean airRoot = name.startsWith(AIR_QUALITY_CACHE_ROOT_PREFIX);
            boolean pollenRoot = name.startsWith(POLLEN_CACHE_ROOT_PREFIX);
            if (!airRoot && !pollenRoot) continue;
            String currentPrefix = airRoot
                    ? AIR_QUALITY_CACHE_FILE_PREFIX : POLLEN_CACHE_FILE_PREFIX;
            long maxAge = airRoot
                    ? AIR_QUALITY_CACHE_MAX_AGE_MILLIS : POLLEN_CACHE_MAX_AGE_MILLIS;
            boolean currentFile = name.startsWith(currentPrefix)
                    && name.endsWith(OPTIONAL_CACHE_FILE_SUFFIX);
            long modified = file.lastModified();
            if (!currentFile || modified <= 0L || now - modified < 0L
                    || now - modified >= maxAge) {
                file.delete();
            }
        }
    }

    File optionalDataCacheFile(
            boolean airQuality, double lat, double lon, String language) {
        String identity = String.format(Locale.US, "%.5f|%.5f", lat, lon)
                + "|" + (language == null ? "" : language)
                + "|" + OpenMeteoConfig.cacheScope(this);
        String prefix = airQuality
                ? AIR_QUALITY_CACHE_FILE_PREFIX : POLLEN_CACHE_FILE_PREFIX;
        return new File(
                getCacheDir(),
                prefix + CacheKeys.sha256Hex16(identity) + OPTIONAL_CACHE_FILE_SUFFIX);
    }

    OptionalDataState readFreshOptionalDataCache(
            boolean airQuality,
            int generation,
            double lat,
            double lon,
            String language) {
        cleanupOptionalCaches();
        File cacheFile = optionalDataCacheFile(airQuality, lat, lon, language);
        if (!cacheFile.isFile()) return null;
        try (BufferedReader reader = new BufferedReader(new FileReader(cacheFile))) {
            StringBuilder body = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) body.append(line);
            if (body.length() == 0) {
                cacheFile.delete();
                return null;
            }
            JSONObject root = new JSONObject(body.toString());
            if (root.optInt("schema", -1) != 2
                    || !Boolean.toString(airQuality).equals(root.optString("airQuality", ""))) {
                cacheFile.delete();
                return null;
            }
            boolean available = root.optBoolean("available", true);
            JSONObject details = root.optJSONObject("details");
            boolean noData = details != null && details.optBoolean("_noData", false);
            if (!available && !noData) return null;
            boolean partialAirQuality = airQuality && available && details != null
                    && !details.optBoolean("forecastComplete", true);
            long maxAge = (noData || partialAirQuality) ? 15L * 60L * 1000L
                    : airQuality ? AIR_QUALITY_CACHE_MAX_AGE_MILLIS
                    : POLLEN_CACHE_MAX_AGE_MILLIS;
            double cachedLat = root.optDouble("latitude", Double.NaN);
            double cachedLon = root.optDouble("longitude", Double.NaN);
            String scopeLanguage = language == null ? "" : language;
            if (Double.isNaN(cachedLat)
                    || Double.isNaN(cachedLon)
                    || Math.abs(cachedLat - lat) > 0.00001d
                    || Math.abs(cachedLon - lon) > 0.00001d
                    || !scopeLanguage.equals(root.optString("language", ""))) {
                return null;
            }
            long fetchedAtMillis = root.optLong("fetchedAtMillis", 0L);
            long age = System.currentTimeMillis() - fetchedAtMillis;
            if (fetchedAtMillis <= 0L || age < 0L || age >= maxAge) {
                cacheFile.delete();
                return null;
            }
            String value = root.optString("value", "").trim();
            String accessibility = root.optString("accessibility", "").trim();
            if (airQuality && available && (details == null
                    || details.optJSONObject("current") == null)) {
                cacheFile.delete();
                return null;
            }
            if (value.isEmpty()) {
                cacheFile.delete();
                return null;
            }
            return new OptionalDataState(
                    generation, lat, lon, scopeLanguage,
                    false, available, value, accessibility, details);
        } catch (Exception ignored) {
            cacheFile.delete();
            return null;
        }
    }

    void persistOptionalDataCacheQuietly(
            boolean airQuality,
            int generation,
            double lat,
            double lon,
            String language,
            OptionalDataState state,
            long requestSerial) {
        if (state == null || (!state.available && !isOptionalNoData(state))
                || state.value.trim().isEmpty()) return;
        cleanupOptionalCaches();
        File cacheFile = optionalDataCacheFile(airQuality, lat, lon, language);
        File tempFile = new File(cacheFile.getParentFile(), cacheFile.getName() + ".tmp");
        try {
            JSONObject root = new JSONObject();
            root.put("schema", 2);
            root.put("airQuality", Boolean.toString(airQuality));
            root.put("latitude", lat);
            root.put("longitude", lon);
            root.put("language", language == null ? "" : language);
            root.put("fetchedAtMillis", System.currentTimeMillis());
            root.put("available", state.available);
            root.put("value", state.value);
            root.put("accessibility", state.accessibility);
            if (state.details != null) root.put("details", state.details);
            byte[] encoded = root.toString().getBytes(StandardCharsets.UTF_8);
            if (tempFile.exists() && !tempFile.delete()) return;
            try (FileOutputStream out = new FileOutputStream(tempFile)) {
                out.write(encoded);
                out.flush();
                out.getFD().sync();
            }
            // A completed response is useful if the user swiped away while it was loading.
            Os.rename(tempFile.getAbsolutePath(), cacheFile.getAbsolutePath());
        } catch (Exception ignored) {
            // Optional environmental caches are best-effort and never affect weather rendering.
        } finally {
            if (tempFile.exists()) tempFile.delete();
        }
    }


    OptionalDataState loadAirQualityState(
            int generation,
            double lat,
            double lon,
            String language,
            String key) throws Exception {
        requireOptionalScopeCurrent(generation, lat, lon, language);
        JSONObject location = new JSONObject();
        location.put("latitude", lat);
        location.put("longitude", lon);
        JSONObject body = new JSONObject();
        body.put("location", location);
        body.put("universalAqi", true);
        JSONArray computations = new JSONArray();
        computations.put("HEALTH_RECOMMENDATIONS");
        computations.put("DOMINANT_POLLUTANT_CONCENTRATION");
        computations.put("POLLUTANT_CONCENTRATION");
        computations.put("POLLUTANT_ADDITIONAL_INFO");
        body.put("extraComputations", computations);
        if (language != null && !language.isEmpty()) body.put("languageCode", language);

        JSONObject response = requestOptionalJson(
                "air-quality-current", AIR_QUALITY_CURRENT_ENDPOINT, "POST", body);
        JSONArray indexes = response.optJSONArray("indexes");
        JSONObject universal = null;
        if (indexes != null) {
            for (int i = 0; i < indexes.length(); i++) {
                JSONObject candidate = indexes.optJSONObject(i);
                if (candidate != null && "uaqi".equalsIgnoreCase(candidate.optString("code", ""))) {
                    universal = candidate;
                    break;
                }
            }
        }
        if (universal == null || !universal.has("aqi") || universal.isNull("aqi")) {
            return optionalNoData(generation, lat, lon, language, "Air quality has no data");
        }
        int aqi = universal.optInt("aqi", Integer.MIN_VALUE);
        if (aqi == Integer.MIN_VALUE) {
            return optionalNoData(generation, lat, lon, language, "Air quality has no data");
        }
        String category = stringValue(universal, "category");
        String displayAqi = stringValue(universal, "aqiDisplay");
        String value = displayAqi.isEmpty() ? Integer.toString(aqi) : displayAqi;
        if (!category.isEmpty()) value += "\n" + category;
        String accessibility = "Universal AQI " + aqi
                + (category.isEmpty() ? "" : ", " + category);

        JSONObject forecastBody = new JSONObject();
        requireOptionalScopeCurrent(generation, lat, lon, language);
        forecastBody.put("location", location);
        forecastBody.put("universalAqi", true);
        if (language != null && !language.isEmpty()) {
            forecastBody.put("languageCode", language);
        }
        Instant start = Instant.now().plus(Duration.ofHours(1));
        JSONObject period = new JSONObject();
        period.put("startTime", DateTimeFormatter.ISO_INSTANT.format(start));
        period.put("endTime", DateTimeFormatter.ISO_INSTANT.format(start.plus(Duration.ofHours(23))));
        forecastBody.put("period", period);
        forecastBody.put("pageSize", 24);
        JSONArray forecastComputations = new JSONArray();
        forecastComputations.put("DOMINANT_POLLUTANT_CONCENTRATION");
        forecastBody.put("extraComputations", forecastComputations);
        JSONObject forecast;
        boolean forecastComplete;
        try {
            requireOptionalScopeCurrent(generation, lat, lon, language);
            forecast = requestOptionalJson(
                    "air-quality-forecast",
                    AIR_QUALITY_FORECAST_ENDPOINT,
                    "POST",
                    forecastBody);
            forecastComplete = true;
        } catch (GoogleWeatherQuota.AccessException denied) {
            throw denied;
        } catch (Exception ignored) {
            // Current AQI remains useful when the separate forecast event is unavailable.
            forecast = new JSONObject();
            forecastComplete = false;
        }
        JSONObject details = new JSONObject();
        details.put("current", response);
        details.put("forecast", forecast);
        details.put("forecastComplete", forecastComplete);
        return new OptionalDataState(
                generation, lat, lon, language,
                false, true, value, accessibility, details);
    }

    OptionalDataState loadPollenState(
            int generation,
            double lat,
            double lon,
            String language,
            String key) throws Exception {
        requireOptionalScopeCurrent(generation, lat, lon, language);
        StringBuilder address = new StringBuilder(POLLEN_ENDPOINT)
                .append("?location.latitude=").append(lat)
                .append("&location.longitude=").append(lon)
                .append("&days=5&pageSize=5&plantsDescription=false");
        if (language != null && !language.isEmpty()) {
            address.append("&languageCode=")
                    .append(URLEncoder.encode(language, StandardCharsets.UTF_8.name()));
        }
        requireOptionalScopeCurrent(generation, lat, lon, language);
        JSONObject response = requestOptionalJson(
                "pollen-forecast", address.toString(), "GET", null);
        return GooglePollenParser.parseResponse(response, generation, lat, lon, language);
    }

    JSONObject requestOptionalJson(
            String endpointName,
            String address,
            String method,
            JSONObject requestBody) throws Exception {
        // This method only serves Google endpoints. A provider switch can happen
        // after a queued optional task was created but before it reaches HTTP.
        if (!OpenMeteoConfig.isGoogle(this)) {
            throw new SupersededWeatherRequestException();
        }
        ApiRequestBudgetManager.Category category = "pollen-forecast".equals(endpointName)
                ? ApiRequestBudgetManager.Category.POLLEN
                : "weather-alerts".equals(endpointName)
                ? ApiRequestBudgetManager.Category.WEATHER_ESSENTIALS
                : ApiRequestBudgetManager.Category.AIR_QUALITY;
        java.util.List<ApiKeyPool.KeyEntry> candidates =
                ApiKeyPool.orderedCandidates(this, ApiKeyPool.Provider.GOOGLE);
        if (candidates.isEmpty()) {
            throw new OptionalRequestException(-1, endpointName, "NO_API_KEY");
        }
        ApiKeyPool.KeyEntry active = ApiKeyPool.activeKey(this, ApiKeyPool.Provider.GOOGLE);
        String lastLimitDetail = "";
        String scope = GoogleWeatherQuota.accessScope(address);
        boolean denied = false;
        for (ApiKeyPool.KeyEntry entry : candidates) {
            String apiKey = entry.value;
            if (GoogleWeatherQuota.isAccessCoolingDown(this, apiKey, scope)) {
                denied = true;
                continue;
            }
            if (GoogleWeatherQuota.isServerCoolingDown(this, apiKey, category)) {
                continue;
            }
            ApiRequestBudgetManager.Decision budget =
                    ApiRequestBudgetManager.tryAcquireForKey(this, category, apiKey);
            if (!budget.allowed) {
                lastLimitDetail = budget.message;
                continue;
            }
            try {
                JSONObject res = executeOptionalGoogleRequest(endpointName, address, method, requestBody, apiKey, category);
                if (active == null || !entry.id.equals(active.id)) {
                    ApiKeyPool.setActiveKey(this, ApiKeyPool.Provider.GOOGLE, entry.id);
                }
                return res;
            } catch (OptionalRequestException error) {
                if (GoogleWeatherQuota.isAccessDenied(error.statusCode)) {
                    denied = true;
                    continue;
                }
                if (GoogleWeatherQuota.isServerQuotaError(error.statusCode, error.reason)) {
                    lastLimitDetail = error.detail;
                    continue;
                }
                throw error;
            }
        }
        if (denied) throw new GoogleWeatherQuota.AccessException();
        DiagnosticLog.event(DiagnosticLog.Area.OPTIONAL, DiagnosticLog.Event.REQUEST_LIMIT);
        throw new OptionalRequestException(-2, endpointName, "APP_REQUEST_LIMIT", lastLimitDetail);
    }

    private JSONObject executeOptionalGoogleRequest(
            String endpointName,
            String address,
            String method,
            JSONObject requestBody,
            String apiKey, ApiRequestBudgetManager.Category category) throws Exception {
        long diagnosticStart = android.os.SystemClock.elapsedRealtime();
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(12000);
        connection.setReadTimeout(18000);
        connection.setRequestProperty("Accept", "application/json");
        if (apiKey != null && !apiKey.isEmpty()) {
            connection.setRequestProperty("X-Goog-Api-Key", apiKey);
        }
        applyAndroidApiKeyRestrictionHeaders(connection);
        connection.setRequestMethod(method);
        if (requestBody != null) {
            byte[] encoded = requestBody.toString().getBytes(StandardCharsets.UTF_8);
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            connection.setFixedLengthStreamingMode(encoded.length);
            try (java.io.OutputStream out = connection.getOutputStream()) {
                out.write(encoded);
            }
        }
        try {
            int code = connection.getResponseCode();
            DiagnosticLog.http(DiagnosticLog.Area.OPTIONAL, code, android.os.SystemClock.elapsedRealtime() - diagnosticStart);
            if (code < 200 || code >= 300) {
                String errorBody = readUtf8Bounded(
                        connection.getErrorStream(), ERROR_BODY_LIMIT_BYTES);
                String reason = optionalFailureReason(errorBody, code);
                if (GoogleWeatherQuota.isAccessDenied(code)) {
                    GoogleWeatherQuota.recordAccessDenied(this, apiKey, GoogleWeatherQuota.accessScope(address));
                } else if (GoogleWeatherQuota.isServerQuotaError(code, reason)) {
                    GoogleWeatherQuota.recordServerLimit(
                            this, apiKey, connection.getHeaderField("Retry-After"), category);
                }
                throw new OptionalRequestException(code, endpointName, reason);
            }
            String payload = readUtf8Strict(
                    connection.getInputStream(), MAX_OPTIONAL_JSON_RESPONSE_BYTES);
            if (payload.trim().isEmpty()) {
                throw new OptionalRequestException(code, endpointName, "EMPTY_RESPONSE");
            }
            try {
                return new JSONObject(payload);
            } catch (Exception ignored) {
                throw new OptionalRequestException(code, endpointName, "INVALID_RESPONSE");
            }
        } catch (SocketTimeoutException ignored) {
            DiagnosticLog.error(DiagnosticLog.Area.OPTIONAL, ignored);
            throw new OptionalRequestException(-1, endpointName, "TIMEOUT");
        } catch (IOException ignored) {
            DiagnosticLog.error(DiagnosticLog.Area.OPTIONAL, ignored);
            throw new OptionalRequestException(-1, endpointName, "NETWORK");
        } finally {
            connection.disconnect();
        }
    }

    void notifyNewSevereAlert(JSONObject response) {
        SevereAlertManager.notifyIfNew(this, response);
    }

    static String alertTitle(JSONObject alert) {
        if (alert == null) return "";
        JSONObject localized = alert.optJSONObject("alertTitle");
        if (localized != null) return localized.optString("text", "").trim();
        return alert.optString("alertTitle", "").trim();
    }

    static String prettyEnum(String value) {
        if (value == null || value.trim().isEmpty()) return "";
        String normalized = value.trim().toLowerCase(Locale.getDefault()).replace('_', ' ');
        return Character.toUpperCase(normalized.charAt(0)) + normalized.substring(1);
    }


}
