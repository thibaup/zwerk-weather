package com.zwerk.weather;

import android.Manifest;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;

import org.json.JSONObject;

import java.net.HttpURLConnection;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;

import com.zwerk.weather.PrecipitationForecast.RainEpisode;
import java.util.Locale;
import java.util.Map;

public final class RainAlertManager {
    private static final String UI_PREFS = "WEATHER_UI";
    private static final String PREF_RAIN_ALERTS = "rain_alerts";
    private static final String STATE_PREFS = "rain_alert_state_v1";
    private static final String API_KEY_FILE = "weather_api_key";
    private static final int JOB_ID = 0x05A772A1;
    private static final int IMMEDIATE_JOB_ID = 0x05A772A2;
    private static final long PERIOD_MILLIS = 15L * 60L * 1000L;
    private static final long FLEX_MILLIS = 5L * 60L * 1000L;
    private static final long ALERT_WINDOW_MILLIS = 30L * 60L * 1000L;
    /** Open-Meteo updates its models at most hourly, so a dry outlook stays valid for a while. */
    private static final long DRY_MODEL_REUSE_MILLIS = 45L * 60L * 1000L;
    private static final long DRY_MODEL_MARGIN_MILLIS = 2L * 60L * 60L * 1000L;
    private static final long EPISODE_MATCH_TOLERANCE_MILLIS = 20L * 60L * 1000L;
    private static final long ALERT_COOLDOWN_MILLIS = 60L * 60L * 1000L;
    private static final long STATE_RETENTION_MILLIS = 24L * 60L * 60L * 1000L;
    private static final String CHANNEL_ID = "rain_alerts";
    private static final int NOTIFICATION_ID = 0x5241494E;
    private static final Object ALERT_LOCK = new Object();

    private RainAlertManager() { }

    public static boolean isEnabled(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
                .getBoolean(PREF_RAIN_ALERTS, false);
    }

    /** Reconciles the persisted periodic job with the current rain-alert preference. */
    public static void reconcile(Context context) {
        Context app = context.getApplicationContext();
        JobScheduler scheduler = (JobScheduler) app.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (scheduler == null) return;
        if (!isEnabled(app)) {
            scheduler.cancel(JOB_ID);
            scheduler.cancel(IMMEDIATE_JOB_ID);
            return;
        }
        if (scheduler.getPendingJob(JOB_ID) != null) return;

        JobInfo job = new JobInfo.Builder(
                JOB_ID, new ComponentName(app, RainAlertJobService.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .setPeriodic(PERIOD_MILLIS, FLEX_MILLIS)
                .build();
        scheduler.schedule(job);
    }

    /** Starts one check soon after the switch is enabled, without waiting for the periodic job. */
    public static void checkSoon(Context context) {
        Context app = context.getApplicationContext();
        if (!isEnabled(app) || !canPostNotifications(app)) return;
        JobScheduler scheduler = (JobScheduler) app.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (scheduler == null) return;
        JobInfo job = new JobInfo.Builder(
                IMMEDIATE_JOB_ID, new ComponentName(app, RainAlertJobService.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .build();
        scheduler.schedule(job);
    }

    static void performBackgroundCheck(Context context) {
        Context app = context.getApplicationContext();
        if (!isEnabled(app) || !canPostNotifications(app)) return;

        LocationTarget location = resolveLocation(app);
        if (location == null) return;

        String source = OpenMeteoConfig.precipitationCacheScope(app);
        String language = AppLocaleManager.activeLocale(AppLocaleManager.wrap(app)).toLanguageTag();
        try {
            boolean google = OpenMeteoConfig.GOOGLE.equals(source);
            boolean openWeather = OpenMeteoConfig.OPEN_WEATHER_RAIN_SCOPE.equals(source);
            boolean useFallback = google && !GoogleWeatherQuota.hasAnyAvailableGoogleKey(
                    app, ApiRequestBudgetManager.Category.WEATHER_PRO);
            boolean owmFallback = openWeather && !hasAvailableOpenWeatherKey(app);
            MinuteCacheStore.Snapshot cached = MinuteCacheStore.readFresh(
                    app, location.lat, location.lon, language, source, DRY_MODEL_REUSE_MILLIS);
            if (cached != null && System.currentTimeMillis() - cached.fetchedAtMillis >= PERIOD_MILLIS
                    && !isDryModelOutlook(cached.response)) {
                cached = null;
            }
            JSONObject response;
            if (cached != null && cached.response != null
                    && (!google || !cached.response.has("_openMeteo") || useFallback)
                    && (!openWeather || !cached.response.has("_openMeteo") || owmFallback)) {
                response = cached.response;
            } else {
                Instant startedAt = Instant.now();
                response = loadMinuteForecast(app, source, location, useFallback || owmFallback, startedAt, language);
                if (response != null && scopeCurrent(app, source, location)) {
                    Instant endOfSharedWindow = startedAt.plus(Duration.ofHours(6));
                    if (response.has("_openMeteo")
                            || response.has(OpenWeatherClient.META_KEY)
                            || !PrecipitationForecast.continuousCoverageEnd(
                            response, startedAt, endOfSharedWindow).isBefore(endOfSharedWindow)) {
                        MinuteCacheStore.write(app, location.lat, location.lon, language,
                                source, startedAt.toEpochMilli(), response);
                    }
                }
            }
            if (scopeCurrent(app, source, location)) {
                evaluateMinuteForecast(app, response, location.lat, location.lon, location.name);
            }
        } catch (Exception ignored) {
            // A failed or superseded refresh should never produce a notification.
        }
    }

    /** True when model data shows no rain for hours, so this check needs no network at all. */
    private static boolean isDryModelOutlook(JSONObject response) {
        if (response == null || !response.has("_openMeteo")) return false;
        Instant now = Instant.now();
        return PrecipitationForecast.isDry(response, now, now.plusMillis(DRY_MODEL_MARGIN_MILLIS));
    }

    private static JSONObject loadMinuteForecast(Context app, String source, LocationTarget location,
            boolean useFallback, Instant startedAt, String language) throws Exception {
        if (OpenMeteoConfig.OPEN_WEATHER_RAIN_SCOPE.equals(source) && !useFallback) {
            try {
                return OpenWeatherClient.loadMinute(app, location.lat, location.lon, language);
            } catch (GoogleWeatherQuota.LimitException | GoogleWeatherQuota.AccessException limited) {
                // Fall back to Open-Meteo when all saved OpenWeather keys hit quota.
            }
        }
        if (OpenMeteoConfig.GOOGLE.equals(source) && !useFallback) {
            if (!ApiKeyPool.hasKeys(app, ApiKeyPool.Provider.GOOGLE)) return null;
            try {
                return PrecipitationForecast.loadGoogle("", location.lat, location.lon,
                        startedAt, Duration.ofMillis(ALERT_WINDOW_MILLIS), address -> {
                            if (!scopeCurrent(app, source, location)) throw new InterruptedException();
                            return BackgroundWeatherRequest.request(
                                    app, address, DiagnosticLog.Area.PRECIPITATION);
                        });
            } catch (GoogleWeatherQuota.LimitException limited) {
                // Fall through to the model forecast while Google is limited.
            }
        }
        if (!scopeCurrent(app, source, location)) throw new InterruptedException();
        return OpenMeteoForecastClient.loadMinute(app, location.lat, location.lon,
                OpenMeteoConfig.model(app), OpenMeteoConfig.readCustomerKey(app));
    }

    private static boolean hasAvailableOpenWeatherKey(Context context) {
        for (ApiKeyPool.KeyEntry entry : ApiKeyPool.orderedCandidates(
                context, ApiKeyPool.Provider.OPEN_WEATHER)) {
            if (!GoogleWeatherQuota.isServerCoolingDownAnyProvider(context, "owm", entry.value)
                    && OpenWeatherRequestBudgetManager.hasCapacityForKey(context, entry.value)) {
                return true;
            }
        }
        return false;
    }

    private static boolean scopeCurrent(Context context, String source, LocationTarget requested) {
        if (Thread.currentThread().isInterrupted()
                || !source.equals(OpenMeteoConfig.precipitationCacheScope(context))) return false;
        LocationTarget selected = resolveLocation(context);
        return selected != null && selected.lat == requested.lat && selected.lon == requested.lon;
    }

    /** Evaluates an already-fetched minute response and posts at most one deduplicated alert. */
    public static boolean evaluateMinuteForecast(
            Context context,
            JSONObject response,
            double lat,
            double lon,
            String locationName) {
        Context app = context.getApplicationContext();
        if (!isEnabled(app) || !canPostNotifications(app) || response == null) return false;
        if (!validCoordinates(lat, lon)) return false;

        Instant now = Instant.now();
        RainEpisode episode = PrecipitationForecast.nextRain(response, now,
                now.plusMillis(ALERT_WINDOW_MILLIS));
        if (episode == null) return false;

        synchronized (ALERT_LOCK) {
            String locationKey = locationStateKey(lat, lon);
            SharedPreferences state = app.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE);
            long nowMillis = now.toEpochMilli();
            long lastAt = state.getLong("last_at_" + locationKey, 0L);
            long lastStart = state.getLong("last_start_" + locationKey, 0L);
            long lastEnd = state.getLong("last_end_" + locationKey, 0L);
            long startMillis = episode.start.toEpochMilli();
            long endMillis = episode.end.toEpochMilli();

            boolean overlappingEpisode = lastStart > 0L && lastEnd > 0L
                    && startMillis <= lastEnd + EPISODE_MATCH_TOLERANCE_MILLIS
                    && endMillis >= lastStart - EPISODE_MATCH_TOLERANCE_MILLIS;
            boolean coolingDown = lastAt > 0L
                    && nowMillis >= lastAt
                    && nowMillis - lastAt < ALERT_COOLDOWN_MILLIS;
            if (overlappingEpisode || coolingDown) return false;

            if (!postNotification(app, episode, now, displayLocation(locationName, lat, lon))) {
                return false;
            }

            SharedPreferences.Editor editor = state.edit();
            long cutoffMillis = nowMillis - STATE_RETENTION_MILLIS;
            Map<String, ?> entries = state.getAll();
            for (Map.Entry<String, ?> entry : entries.entrySet()) {
                String prefKey = entry.getKey();
                if (prefKey == null) continue;
                String suffix = null;
                if (prefKey.startsWith("last_at_")) {
                    suffix = prefKey.substring("last_at_".length());
                } else if (prefKey.startsWith("last_start_")) {
                    suffix = prefKey.substring("last_start_".length());
                } else if (prefKey.startsWith("last_end_")) {
                    suffix = prefKey.substring("last_end_".length());
                }
                if (suffix == null || suffix.equals(locationKey)) continue;
                long recordedAt = state.getLong("last_at_" + suffix, 0L);
                if (recordedAt <= 0L || recordedAt < cutoffMillis || recordedAt > nowMillis + ALERT_WINDOW_MILLIS) {
                    editor.remove(prefKey);
                }
            }
            editor.putLong("last_at_" + locationKey, nowMillis)
                    .putLong("last_start_" + locationKey, startMillis)
                    .putLong("last_end_" + locationKey, endMillis)
                    .apply();
            return true;
        }
    }

    private static boolean postNotification(
            Context context, RainEpisode episode, Instant now, String location) {
        if (!canPostNotifications(context)) return false;
        Context localized = AppLocaleManager.wrap(context);
        NotificationManager manager =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) return false;

        NotificationChannel existing = manager.getNotificationChannel(CHANNEL_ID);
        if (existing == null) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, UiTranslations.text(localized, "Rain alerts"),
                    NotificationManager.IMPORTANCE_HIGH);
            channel.setDescription(UiTranslations.text(localized,
                    "Imminent rain alerts for the selected Zwerk Weather location."));
            manager.createNotificationChannel(channel);
        } else if (existing.getImportance() == NotificationManager.IMPORTANCE_NONE) {
            return false;
        }

        Intent openApp = new Intent(context, MainActivity.class)
                .setAction(MainActivity.ACTION_WIDGET_PRECIPITATION)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent contentIntent = PendingIntent.getActivity(
                context,
                0,
                openApp,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        long seconds = Math.max(0L, Duration.between(now, episode.start).getSeconds());
        long minutes = (seconds + 59L) / 60L;
        boolean underway = episode.start.isBefore(now);
        String timing = underway || minutes <= 1L
                ? UiTranslations.text(localized, "now")
                : UiTranslations.text(localized, "in about") + " " + minutes
                        + " " + UiTranslations.text(localized, "min");
        String intensity = friendlyIntensity(episode.intensity);
        StringBuilder body = new StringBuilder();
        if (!intensity.isEmpty()) {
            String rain = "Light".equals(intensity) ? "Slight rain" : intensity + " rain";
            body.append(UiTranslations.text(localized, rain));
            if (!underway) body.append(" · ").append(timing);
        } else if (underway) {
            body.append(UiTranslations.text(localized, "rain in progress"));
        } else {
            body.append(UiTranslations.text(localized, "rain expected")).append(' ').append(timing);
        }
        body.append(" · ").append(location);
        if (episode.probability != null) {
            body.append(" · ").append(episode.probability).append("% ")
                    .append(UiTranslations.text(localized, "chance"));
        }

        Notification notification = new Notification.Builder(localized, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notify_rain)
                .setContentTitle(UiTranslations.text(localized,
                        underway ? "Rain nearby now"
                                : minutes <= 1L ? "Rain starting now" : "Rain starting soon"))
                .setContentText(body.toString())
                .setStyle(new Notification.BigTextStyle().bigText(body.toString()))
                .setCategory(Notification.CATEGORY_EVENT)
                .setAutoCancel(true)
                .setContentIntent(contentIntent)
                .setWhen(episode.start.toEpochMilli())
                .setShowWhen(true)
                .build();
        try {
            manager.notify(NOTIFICATION_ID, notification);
            return true;
        } catch (SecurityException ignored) {
            return false;
        }
    }

    private static boolean canPostNotifications(Context context) {
        NotificationManager manager =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null || !manager.areNotificationsEnabled()) return false;
        if (Build.VERSION.SDK_INT >= 33
                && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        NotificationChannel channel = manager.getNotificationChannel(CHANNEL_ID);
        return channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    private static LocationTarget resolveLocation(Context context) {
        try {
            CityManagerActivity.LocationSnapshot selected =
                    CityManagerActivity.getSelectedLocation(context);
            if (selected != null && validCoordinates(selected.lat, selected.lon)) {
                return new LocationTarget(selected.lat, selected.lon, selected.name);
            }
        } catch (Exception ignored) { }

        SharedPreferences legacy = context.getSharedPreferences("MainActivity", Context.MODE_PRIVATE);
        if (!legacy.contains("lat") || !legacy.contains("lon")) return null;
        try {
            double lat = legacy.getFloat("lat", Float.NaN);
            double lon = legacy.getFloat("lon", Float.NaN);
            if (!validCoordinates(lat, lon)) return null;
            return new LocationTarget(lat, lon, legacy.getString("name", ""));
        } catch (ClassCastException ignored) {
            return null;
        }
    }

    private static boolean validCoordinates(double lat, double lon) {
        return Double.isFinite(lat) && Double.isFinite(lon)
                && lat >= -90d && lat <= 90d && lon >= -180d && lon <= 180d;
    }

    static String readApiKey(Context context) {
        return ApiKeyPool.activeKeyValue(context, ApiKeyPool.Provider.GOOGLE);
    }

    static void applyAndroidApiKeyRestrictionHeaders(
            Context context, HttpURLConnection connection) {
        if (connection == null) return;
        String certificate = signingCertificateSha1(context);
        if (certificate.isEmpty()) return;
        connection.setRequestProperty("X-Android-Package", context.getPackageName());
        connection.setRequestProperty("X-Android-Cert", certificate.replace(":", ""));
    }

    private static String signingCertificateSha1(Context context) {
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(
                    context.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
            if (info.signingInfo == null) return "";
            android.content.pm.Signature[] signatures = info.signingInfo.getApkContentsSigners();
            if (signatures == null || signatures.length == 0) return "";
            byte[] digest = MessageDigest.getInstance("SHA-1")
                    .digest(signatures[0].toByteArray());
            StringBuilder value = new StringBuilder();
            for (byte part : digest) {
                if (value.length() > 0) value.append(':');
                value.append(String.format(Locale.US, "%02X", part & 0xff));
            }
            return value.toString();
        } catch (Exception ignored) {
            return "";
        }
    }

    private static String locationStateKey(double lat, double lon) {
        return Math.round(lat * 10000d) + "_" + Math.round(lon * 10000d);
    }

    private static String displayLocation(String name, double lat, double lon) {
        String safe = name == null ? "" : name.replaceAll("[\\r\\n\\t]+", " ").trim();
        if (safe.length() > 72) safe = safe.substring(0, 69) + "…";
        if (!safe.isEmpty()) return safe;
        return String.format(Locale.getDefault(), "%.3f, %.3f", lat, lon);
    }

    private static String friendlyIntensity(String intensity) {
        if (intensity == null) return "";
        String value = intensity.trim();
        if (!"LIGHT".equalsIgnoreCase(value)
                && !"MODERATE".equalsIgnoreCase(value)
                && !"HEAVY".equalsIgnoreCase(value)) {
            return "";
        }
        String lower = value.replace('_', ' ').toLowerCase(Locale.ROOT);
        return Character.toUpperCase(lower.charAt(0)) + lower.substring(1);
    }

    private static final class LocationTarget {
        final double lat;
        final double lon;
        final String name;

        LocationTarget(double lat, double lon, String name) {
            this.lat = lat;
            this.lon = lon;
            this.name = name == null ? "" : name;
        }
    }

}
