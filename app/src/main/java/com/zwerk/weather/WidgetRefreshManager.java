package com.zwerk.weather;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.PersistableBundle;
import org.json.JSONArray;
import org.json.JSONObject;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;

/** Network-constrained widget recovery. Receivers only render and schedule this worker. */
final class WidgetRefreshManager {
    private static final int PERIODIC_JOB = 0x05A77301;
    private static final int RECOVERY_JOB = 0x05A77302;
    private static final long MINUTE_RETRY_MILLIS = 15L * 60_000L;
    private static final String MINUTE_ATTEMPT_AT = "minute_attempt_at";
    private static final String MINUTE_ATTEMPT_SCOPE = "minute_attempt_scope";
    private static final String API_ROOT = "https://weather.googleapis.com/v1/";
    private WidgetRefreshManager() { }

    static boolean hasWidgets(Context context) {
        return WeatherWidgetProvider.widgetIds(context).length > 0
                || PrecipitationWidgetProvider.widgetIds(context).length > 0
                || CombinedForecastWidgetProvider.widgetIds(context).length > 0;
    }

    static void reconcile(Context context) {
        JobScheduler scheduler = context.getSystemService(JobScheduler.class);
        if (scheduler == null) return;
        if (!hasWidgets(context)) {
            scheduler.cancel(PERIODIC_JOB);
            scheduler.cancel(RECOVERY_JOB);
            return;
        }
        Map<String, Target> targets = Target.forWidgets(context);
        purgeExpired(WidgetConfiguration.snapshot(context, ""));
        for (Target target : targets.values()) {
            if (!target.snapshotCity.isEmpty()) purgeExpired(target.snapshot(context));
        }
        ComponentName service = new ComponentName(context, WidgetRefreshJobService.class);
        if (scheduler.getPendingJob(PERIODIC_JOB) == null) {
            scheduler.schedule(new JobInfo.Builder(PERIODIC_JOB, service)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true)
                    .setPeriodic(15L * 60_000L, 5L * 60_000L).build());
        }
        // Publishing sends widget redraw broadcasts while this job is still running.
        // Replacing its ID here would cancel the very refresh that just published.
        if (WidgetRefreshJobService.isRunning()) return;
        if (targets.isEmpty()) { scheduler.cancel(RECOVERY_JOB); return; }
        long now = System.currentTimeMillis();
        long dueAt = Long.MAX_VALUE;
        StringBuilder fingerprint = new StringBuilder();
        for (Target target : targets.values()) {
            SharedPreferences prefs = target.snapshot(context);
            long fetchedAt = new WeatherWidgetTimeline(prefs, now).forecastFetchedAt(target.daily);
            long minuteDueAt = minuteDueAt(context, target, now);
            long baseDueAt = needsBaseRefresh(context, target, now)
                    ? now : fetchedAt + WidgetRefreshPolicy.REFRESH_MILLIS;
            dueAt = Math.min(dueAt, Math.min(baseDueAt, minuteDueAt));
            fingerprint.append(target.snapshotCity).append('|').append(target.scope).append('|')
                    .append(target.units).append('|').append(target.language).append('|')
                    .append(target.precipitation ? target.precipitationProvider : "").append('|')
                    .append(fetchedAt).append('|').append(minuteDueAt <= now ? 0L : minuteDueAt).append('\n');
        }
        boolean immediate = dueAt <= now;
        PersistableBundle plan = new PersistableBundle();
        plan.putString("targets", fingerprint.toString());
        plan.putBoolean("immediate", immediate);
        JobInfo pending = scheduler.getPendingJob(RECOVERY_JOB);
        if (pending != null && samePlan(pending.getExtras(), plan)) return;
        long delay = immediate ? 0L : Math.max(0L, dueAt - now);
        scheduler.schedule(new JobInfo.Builder(RECOVERY_JOB, service)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true)
                .setMinimumLatency(delay)
                .setBackoffCriteria(60_000L, JobInfo.BACKOFF_POLICY_LINEAR)
                .setExtras(plan).build());
    }

    private static boolean samePlan(PersistableBundle first, PersistableBundle second) {
        for (String key : second.keySet()) {
            if (!java.util.Objects.equals(first.get(key), second.get(key))) return false;
        }
        return true;
    }

    static boolean needsRefresh(Context context) {
        long now = System.currentTimeMillis();
        for (Target target : Target.forWidgets(context).values()) {
            if (needsBaseRefresh(context, target, now) || minuteDueAt(context, target, now) <= now) {
                return true;
            }
        }
        return false;
    }

    private static long minuteDueAt(Context context, Target target, long now) {
        if (!target.precipitation) return Long.MAX_VALUE;
        SharedPreferences prefs = target.snapshot(context);
        long due = now;
        if (target.scope.equals(prefs.getString(PrecipitationWidgetProvider.KEY_LOCATION_SCOPE, ""))
                && PrecipitationWidgetProvider.freshMinutes(context, prefs, now) != null) {
            due = prefs.getLong(PrecipitationWidgetProvider.KEY_MINUTE_FETCHED_AT_MS, 0L)
                    + WidgetRefreshPolicy.REFRESH_MILLIS;
        }
        long attempted = prefs.getLong(MINUTE_ATTEMPT_AT, 0L);
        if (target.minuteScope().equals(prefs.getString(MINUTE_ATTEMPT_SCOPE, ""))
                && ForecastClock.withinAge(attempted, now, MINUTE_RETRY_MILLIS)) {
            due = Math.max(due, attempted + MINUTE_RETRY_MILLIS);
        }
        return due;
    }

    private static boolean needsBaseRefresh(Context context, Target target, long now) {
        SharedPreferences prefs = target.snapshot(context);
        WeatherWidgetTimeline timeline = new WeatherWidgetTimeline(prefs, now);
        boolean coverage = timeline.firstIndex >= 0
                && (!target.daily || timeline.days.length() > 0)
                && new WidgetForecastFormatter(context).temperatureUnitSymbol().equals(
                        prefs.getString(WeatherWidgetProvider.KEY_UNIT, ""));
        return WidgetRefreshPolicy.needsRefresh(prefs.getBoolean(WeatherWidgetProvider.KEY_HAS_SNAPSHOT, false),
                target.scope.equals(prefs.getString(PrecipitationWidgetProvider.KEY_LOCATION_SCOPE, "")),
                coverage, timeline.forecastFetchedAt(target.daily), now);
    }

    /** Purge payloads once, under the publishing lock; never clear unrelated shared state. */
    private static void purgeExpired(SharedPreferences prefs) {
        synchronized (WeatherWidgetSnapshotPublisher.class) {
            long now = System.currentTimeMillis();
            SharedPreferences.Editor editor = null;
            if (prefs.getBoolean(WeatherWidgetProvider.KEY_HAS_SNAPSHOT, false)) {
                WeatherWidgetTimeline timeline = new WeatherWidgetTimeline(prefs, now);
                if (!timeline.retained) {
                    editor = prefs.edit();
                    editor.putBoolean(WeatherWidgetProvider.KEY_HAS_SNAPSHOT, false);
                    for (String key : new String[]{WeatherWidgetProvider.KEY_TEMPERATURE,
                            WeatherWidgetProvider.KEY_CONDITION, WeatherWidgetProvider.KEY_CONDITION_TYPE,
                            WeatherWidgetProvider.KEY_ADVICE, WeatherWidgetProvider.KEY_OBSERVATION_EPOCH_MS,
                            WeatherWidgetProvider.KEY_UPDATED_EPOCH_MS}) editor.remove(key);
                }
                if (!timeline.retained || !ForecastClock.withinAge(timeline.hourlyFetchedAt, now, timeline.retention)) {
                    if (prefs.contains(WeatherWidgetProvider.KEY_HOURLY_JSON)
                            || prefs.contains(WeatherWidgetTimeline.HOURLY_FETCHED_AT)) {
                        if (editor == null) editor = prefs.edit();
                        editor.remove(WeatherWidgetProvider.KEY_HOURLY_JSON)
                                .remove(WeatherWidgetTimeline.HOURLY_FETCHED_AT);
                    }
                }
                if (!timeline.retained || !ForecastClock.withinAge(timeline.dailyFetchedAt, now, timeline.retention)) {
                    if (prefs.contains(WeatherWidgetProvider.KEY_DAILY_JSON)
                            || prefs.contains(WeatherWidgetTimeline.DAILY_FETCHED_AT)
                            || prefs.contains(WeatherWidgetProvider.KEY_DAILY_HIGH)
                            || prefs.contains(WeatherWidgetProvider.KEY_DAILY_LOW)) {
                        if (editor == null) editor = prefs.edit();
                        editor.remove(WeatherWidgetProvider.KEY_DAILY_JSON)
                                .remove(WeatherWidgetTimeline.DAILY_FETCHED_AT)
                                .remove(WeatherWidgetProvider.KEY_DAILY_HIGH)
                                .remove(WeatherWidgetProvider.KEY_DAILY_LOW);
                    }
                }
            }
            long minutesAt = prefs.getLong(PrecipitationWidgetProvider.KEY_MINUTE_FETCHED_AT_MS, 0L);
            if (!ForecastClock.withinAge(minutesAt, now, ForecastClock.FRESH_MILLIS)
                    && (prefs.contains(PrecipitationWidgetProvider.KEY_MINUTE_JSON)
                            || prefs.contains(PrecipitationWidgetProvider.KEY_MINUTE_FETCHED_AT_MS))) {
                if (editor == null) editor = prefs.edit();
                editor.remove(PrecipitationWidgetProvider.KEY_MINUTE_JSON)
                        .remove(PrecipitationWidgetProvider.KEY_MINUTE_FETCHED_AT_MS);
            }
            if (editor != null) editor.apply();
        }
    }

    /** Returns false for a recoverable failure; JobScheduler retries with backoff. */
    static boolean refresh(Context context) {
        // A deadline may run a job despite its network constraint. Don't spend request
        // budget while offline; cached responses can still be republished below.
        ConnectivityManager networks = context.getSystemService(ConnectivityManager.class);
        NetworkCapabilities network = networks == null ? null : networks.getNetworkCapabilities(networks.getActiveNetwork());
        boolean online = network != null && network.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                && network.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        boolean success = true;
        for (Target target : Target.forWidgets(context).values()) {
            if (Thread.currentThread().isInterrupted()) return false;
            success &= refreshTarget(context, target, online);
        }
        return success;
    }

    private static boolean refreshTarget(Context context, Target target, boolean online) {
        boolean success = true;
        if (needsBaseRefresh(context, target, System.currentTimeMillis())) {
            try {
                target.requireCurrent(context);
                long startedAt = System.currentTimeMillis();
                ForecastDiskCache cache = new ForecastDiskCache(context);
                ForecastDiskCache.Snapshot saved = cache.readFresh(target.lat, target.lon,
                        target.language, target.id + "|" + target.provider);
                JSONObject current, hourly, daily;
                long fetchedAt;
                boolean google = OpenMeteoConfig.GOOGLE.equals(target.provider);
                boolean openWeather = OpenMeteoConfig.OPEN_WEATHER.equals(target.provider);
                boolean googleQuotaFallback = google && !GoogleWeatherQuota.hasAnyAvailableGoogleKey(
                        context, ApiRequestBudgetManager.Category.WEATHER);
                boolean openWeatherQuotaFallback = openWeather && !hasAvailableOpenWeatherKey(context);
                boolean bypassSavedFallback = saved != null && saved.current.has("_openMeteo")
                        && ((google && !googleQuotaFallback) || (openWeather && !openWeatherQuotaFallback));
                if (saved != null && !bypassSavedFallback && ForecastClock.withinAge(saved.fetchedAtMillis,
                        System.currentTimeMillis(), WidgetRefreshPolicy.REFRESH_MILLIS)
                        && new WidgetForecastFormatter(context).degreesOrNull(saved.current.optJSONObject("temperature")) != null
                        && saved.hourly.optJSONArray("forecastHours") != null
                        && saved.hourly.optJSONArray("forecastHours").length() > 0
                        && (!target.daily || (saved.daily != null
                                && saved.daily.optJSONArray("forecastDays") != null
                                && saved.daily.optJSONArray("forecastDays").length() > 0))) {
                    current = saved.current; hourly = saved.hourly; daily = saved.daily;
                    fetchedAt = saved.fetchedAtMillis;
                } else {
                    if (!online) return false;
                    if (openWeather && !openWeatherQuotaFallback) {
                        try {
                            OpenMeteoForecastClient.Forecast forecast =
                                    OpenWeatherClient.loadForecast(context, target.lat, target.lon, target.language);
                            current = forecast.current; hourly = forecast.hourly; daily = forecast.daily;
                        } catch (GoogleWeatherQuota.LimitException limited) {
                            target.requireCurrent(context);
                            OpenMeteoForecastClient.Forecast forecast = loadOpenMeteoForecast(context, target);
                            current = forecast.current; hourly = forecast.hourly; daily = forecast.daily;
                        }
                    } else if (!google || googleQuotaFallback) {
                        OpenMeteoForecastClient.Forecast forecast = loadOpenMeteoForecast(context, target);
                        current = forecast.current; hourly = forecast.hourly; daily = forecast.daily;
                    } else {
                        if (!ApiKeyPool.hasKeys(context, ApiKeyPool.Provider.GOOGLE)) {
                            throw new IllegalStateException("Weather key unavailable");
                        }
                        String query = googleQuery(target);
                        try {
                            current = BackgroundWeatherRequest.request(
                                    context, API_ROOT + "currentConditions:lookup" + query,
                                    DiagnosticLog.Area.WIDGET);
                            target.requireCurrent(context);
                            try {
                                hourly = BackgroundWeatherRequest.request(
                                        context, API_ROOT + "forecast/hours:lookup"
                                                + query + "&hours=24&pageSize=24",
                                        DiagnosticLog.Area.WIDGET);
                            } catch (GoogleWeatherQuota.LimitException limited) { throw limited; }
                            catch (InterruptedException stopped) { throw stopped; }
                            catch (Exception unavailable) { hourly = new JSONObject(); }
                            target.requireCurrent(context);
                            try {
                                daily = BackgroundWeatherRequest.request(
                                        context, API_ROOT + "forecast/days:lookup"
                                                + query + "&days=10&pageSize=10",
                                        DiagnosticLog.Area.WIDGET);
                            } catch (GoogleWeatherQuota.LimitException limited) { throw limited; }
                            catch (InterruptedException stopped) { throw stopped; }
                            catch (Exception unavailable) { daily = new JSONObject(); }
                        } catch (GoogleWeatherQuota.LimitException limited) {
                            target.requireCurrent(context);
                            OpenMeteoForecastClient.Forecast forecast = loadOpenMeteoForecast(context, target);
                            current = forecast.current; hourly = forecast.hourly; daily = forecast.daily;
                        }
                    }
                    fetchedAt = startedAt;
                    target.requireCurrent(context);
                    if (current != null && hourly != null && daily != null
                            && hourly.optJSONArray("forecastHours") != null
                            && hourly.optJSONArray("forecastHours").length() > 0
                            && daily.optJSONArray("forecastDays") != null
                            && daily.optJSONArray("forecastDays").length() > 0) {
                        cache.persist(target.lat, target.lon, target.language,
                                target.id + "|" + target.provider,
                                current, hourly, daily, fetchedAt);
                    }
                }
                target.requireCurrent(context);
                current.put(SavedForecast.FETCHED_AT, fetchedAt);
                ZoneId zone = WeatherActivityFoundation.responseZone(current, hourly, daily);
                JSONArray days = daily.optJSONArray("forecastDays");
                JSONObject today = null;
                for (int i = 0; days != null && i < days.length(); i++) {
                    JSONObject day = days.optJSONObject(i);
                    long start = SavedForecast.epoch(day, "startTime"), end = SavedForecast.epoch(day, "endTime");
                    if (start <= System.currentTimeMillis() && end > System.currentTimeMillis()) { today = day; break; }
                }
                synchronized (WeatherWidgetSnapshotPublisher.class) {
                    target.requireCurrent(context);
                    boolean published = new WeatherWidgetSnapshotPublisher(context, new WidgetForecastFormatter(context))
                            .publish(current, today, hourly, daily, zone, target.name, target.lat, target.lon,
                                    target.snapshot(context));
                    if (!published) throw new IllegalStateException("Missing current temperature");
                }
                if (needsBaseRefresh(context, target, System.currentTimeMillis())) success = false;
            } catch (Exception failure) {
                DiagnosticLog.error(DiagnosticLog.Area.WIDGET, failure);
                success = false;
            }
        }
        long now = System.currentTimeMillis();
        if (minuteDueAt(context, target, now) <= now && target.isCurrent(context)) {
            try {
                MinuteCacheStore.Snapshot cachedMinutes = MinuteCacheStore.readFresh(
                        context, target.lat, target.lon, target.language,
                        target.precipitationProvider, WidgetRefreshPolicy.REFRESH_MILLIS);
                JSONObject minutes;
                long minuteFetchedAt;
                boolean google = OpenMeteoConfig.GOOGLE.equals(target.precipitationProvider);
                boolean openWeather = OpenMeteoConfig.OPEN_WEATHER.equals(target.precipitationProvider);
                boolean useFallback = google && !GoogleWeatherQuota.hasAnyAvailableGoogleKey(
                        context, ApiRequestBudgetManager.Category.WEATHER);
                boolean owmFallback = openWeather && !hasAvailableOpenWeatherKey(context);
                if (cachedMinutes != null && cachedMinutes.response != null
                        && ((!google || !cachedMinutes.response.has("_openMeteo") || useFallback)
                                && (!openWeather || !cachedMinutes.response.has("_openMeteo") || owmFallback))) {
                    minutes = cachedMinutes.response;
                    minuteFetchedAt = cachedMinutes.fetchedAtMillis;
                } else {
                    if (!online) return false;
                    long startedAt = System.currentTimeMillis();
                    synchronized (WeatherWidgetSnapshotPublisher.class) {
                        target.requireCurrent(context);
                        target.snapshot(context).edit()
                                .putString(MINUTE_ATTEMPT_SCOPE, target.minuteScope())
                                .putLong(MINUTE_ATTEMPT_AT, startedAt).apply();
                    }
                    if (openWeather && !owmFallback) {
                        try {
                            minutes = OpenWeatherClient.loadMinute(
                                    context, target.lat, target.lon, target.language);
                        } catch (GoogleWeatherQuota.LimitException limited) {
                            target.requireCurrent(context);
                            minutes = loadOpenMeteoMinute(context, target);
                        }
                    } else if (!google || useFallback) {
                        minutes = loadOpenMeteoMinute(context, target);
                    } else {
                        if (!ApiKeyPool.hasKeys(context, ApiKeyPool.Provider.GOOGLE)) return success;
                        try {
                            minutes = PrecipitationForecast.loadGoogle("", target.lat, target.lon,
                                    Instant.now(), Duration.ofHours(6), address -> {
                                        target.requireCurrent(context);
                                        return BackgroundWeatherRequest.request(
                                                context, address, DiagnosticLog.Area.PRECIPITATION);
                                    });
                        } catch (GoogleWeatherQuota.LimitException limited) {
                            target.requireCurrent(context);
                            minutes = loadOpenMeteoMinute(context, target);
                        }
                    }
                    minuteFetchedAt = startedAt;
                    target.requireCurrent(context);
                    if (minutes != null) {
                        MinuteCacheStore.write(context, target.lat, target.lon, target.language,
                                target.precipitationProvider, minuteFetchedAt, minutes);
                    }
                }
                synchronized (WeatherWidgetSnapshotPublisher.class) {
                    target.requireCurrent(context);
                    PrecipitationWidgetProvider.publishMinute(context, minutes, minuteFetchedAt,
                            target.lat, target.lon, target.snapshot(context));
                }
            } catch (Exception failure) {
                DiagnosticLog.error(DiagnosticLog.Area.PRECIPITATION, failure);
                // Hourly quantities remain usable when minute data is unsupported.
            }
        }
        return success;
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

    private static OpenMeteoForecastClient.Forecast loadOpenMeteoForecast(
            Context context, Target target) throws Exception {
        return OpenMeteoForecastClient.loadForecast(context, target.lat, target.lon,
                OpenMeteoConfig.model(context), OpenMeteoConfig.readCustomerKey(context));
    }

    private static JSONObject loadOpenMeteoMinute(Context context, Target target) throws Exception {
        return OpenMeteoForecastClient.loadMinute(context, target.lat, target.lon,
                OpenMeteoConfig.model(context), OpenMeteoConfig.readCustomerKey(context));
    }

    private static String googleQuery(Target target) throws Exception {
        return "?location.latitude=" + target.lat + "&location.longitude=" + target.lon
                + "&unitsSystem=METRIC&languageCode=" + URLEncoder.encode(target.language, StandardCharsets.UTF_8.name());
    }

    private static final class Target {
        final String snapshotCity, id, name, provider, precipitationProvider, language, scope, units;
        final double lat, lon;
        boolean precipitation;
        boolean daily;

        Target(Context context, String snapshotCity, String id, String name, double lat, double lon) {
            this.snapshotCity = snapshotCity;
            this.id = id;
            this.name = name;
            this.lat = lat;
            this.lon = lon;
            provider = OpenMeteoConfig.cacheScope(context);
            precipitationProvider = OpenMeteoConfig.precipitationCacheScope(context);
            Context localized = AppLocaleManager.wrap(context);
            language = AppLocaleManager.activeLocale(localized).toLanguageTag();
            scope = PrecipitationWidgetData.locationScope(lat, lon, provider);
            WeatherPreferences prefs = new WeatherPreferences(context);
            boolean fahrenheit = WeatherPreferences.TEMP_FAHRENHEIT.equals(prefs.temperatureUnit());
            units = prefs.temperatureUnit() + "|" + prefs.windUnit(fahrenheit)
                    + "|" + prefs.pressureUnit() + "|" + prefs.visibilityUnit(fahrenheit)
                    + "|" + prefs.precipitationUnit(fahrenheit);
        }
        static Map<String, Target> forWidgets(Context context) {
            Map<String, Target> targets = new LinkedHashMap<>();
            Target selected = selected(context);
            for (int id : WeatherWidgetProvider.widgetIds(context)) add(context, targets, selected, id, false, false);
            for (int id : PrecipitationWidgetProvider.widgetIds(context)) add(context, targets, selected, id, true, false);
            for (int id : CombinedForecastWidgetProvider.widgetIds(context)) add(context, targets, selected, id, false, true);
            return targets;
        }

        private static void add(Context context, Map<String, Target> targets,
                Target selected, int widgetId, boolean precipitation, boolean daily) {
            CityManagerActivity.LocationSnapshot city = WidgetConfiguration.read(context, widgetId).city(context);
            Target target = city == null ? selected : targets.computeIfAbsent(city.id,
                    key -> new Target(context, key, city.id, city.name, city.lat, city.lon));
            if (target == null) return;
            target.precipitation |= precipitation;
            target.daily |= daily;
            targets.put(target.snapshotCity, target);
        }

        private static Target selected(Context context) {
            CityManagerActivity.LocationSnapshot selected = CityManagerActivity.getSelectedLocation(context);
            if (selected != null && valid(selected.lat, selected.lon)) {
                return new Target(context, "", selected.id, selected.name, selected.lat, selected.lon);
            }
            SharedPreferences legacy = context.getSharedPreferences("MainActivity", Context.MODE_PRIVATE);
            try {
                double lat = legacy.getFloat("lat", Float.NaN), lon = legacy.getFloat("lon", Float.NaN);
                return valid(lat, lon) ? new Target(context, "", "", legacy.getString("name", ""), lat, lon) : null;
            } catch (ClassCastException ignored) { return null; }
        }

        SharedPreferences snapshot(Context context) {
            return WidgetConfiguration.snapshot(context, snapshotCity);
        }

        String minuteScope() {
            return scope + "|" + precipitationProvider;
        }

        boolean isCurrent(Context context) {
            if (Thread.currentThread().isInterrupted()) return false;
            Target current = forWidgets(context).get(snapshotCity);
            return current != null && id.equals(current.id) && scope.equals(current.scope)
                    && precipitation == current.precipitation
                    && precipitationProvider.equals(current.precipitationProvider)
                    && language.equals(current.language) && units.equals(current.units);
        }
        void requireCurrent(Context context) throws InterruptedException {
            if (!isCurrent(context)) throw new InterruptedException("Widget location or settings changed");
        }
        static boolean valid(double lat, double lon) {
            return Double.isFinite(lat) && Double.isFinite(lon)
                    && lat >= -90d && lat <= 90d && lon >= -180d && lon <= 180d;
        }
    }
}
