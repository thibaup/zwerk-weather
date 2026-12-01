package com.zwerk.weather;

import android.content.Context;
import android.location.Address;
import android.location.Geocoder;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

/** Gives Android a short head start, then looks up a nearby place on the device. */
final class DevicePlaceNameLookup {
    private static final int MAX_PLATFORM_RESULTS = 3;
    private static final long PLATFORM_TIMEOUT_MILLIS = 2000L;

    private final Context app;
    private final Executor legacyExecutor;
    private final ExecutorService offlineExecutor = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private Request current;
    private Runnable fallback;
    private Future<?> offlineTask;

    private record Request(double latitude, double longitude, Consumer<String> callback) { }

    DevicePlaceNameLookup(Context context, Executor legacyExecutor) {
        app = context.getApplicationContext();
        this.legacyExecutor = legacyExecutor;
    }

    // Lookup and cancellation are called from the main thread.
    void lookup(double latitude, double longitude, Locale locale, boolean allowPlatform,
            Consumer<String> callback) {
        cancel();
        Request request = new Request(latitude, longitude, callback);
        current = request;
        fallback = () -> startFallback(request);

        try {
            if (allowPlatform && Geocoder.isPresent()) {
                Geocoder geocoder = new Geocoder(app, locale);
                main.postDelayed(fallback, PLATFORM_TIMEOUT_MILLIS);
                if (Build.VERSION.SDK_INT >= 33) {
                    geocoder.getFromLocation(latitude, longitude, MAX_PLATFORM_RESULTS,
                            new Geocoder.GeocodeListener() {
                                @Override public void onGeocode(List<Address> addresses) {
                                    platformFinished(request, addresses);
                                }

                                @Override public void onError(String errorMessage) {
                                    platformFinished(request, null);
                                }
                            });
                } else {
                    legacyExecutor.execute(() -> legacyLookup(geocoder, request));
                }
                return;
            }
        } catch (RuntimeException ignored) {
            // The system geocoder is optional, including on devices with no backend.
        }
        startFallback(request);
    }

    @SuppressWarnings("deprecation")
    private void legacyLookup(Geocoder geocoder, Request request) {
        try {
            platformFinished(request, geocoder.getFromLocation(
                    request.latitude(), request.longitude(), MAX_PLATFORM_RESULTS));
        } catch (IOException | RuntimeException ignored) {
            platformFinished(request, null);
        }
    }

    private void platformFinished(Request request, List<Address> addresses) {
        main.post(() -> {
            if (current != request || fallback == null) return;
            String name = LocationNaming.devicePlaceName(addresses);
            if (name.isEmpty()) {
                startFallback(request);
            } else {
                clearFallback();
                finish(request, name);
            }
        });
    }

    private void startFallback(Request request) {
        if (current != request || fallback == null) return;
        clearFallback();
        offlineTask = offlineExecutor.submit(() -> {
            String name = "";
            try (InputStream input = app.getAssets().open(OfflinePlaceNames.ASSET)) {
                name = OfflinePlaceNames.nearest(input, request.latitude(), request.longitude());
            } catch (IOException ignored) {
                // The caller can continue with a generic device location label.
            }
            String result = name;
            main.post(() -> finish(request, result));
        });
    }

    private void finish(Request request, String name) {
        if (current != request) return;
        current = null;
        offlineTask = null;
        request.callback().accept(name);
    }

    private void clearFallback() {
        if (fallback == null) return;
        main.removeCallbacks(fallback);
        fallback = null;
    }

    private void cancel() {
        current = null;
        clearFallback();
        if (offlineTask != null) {
            offlineTask.cancel(true);
            offlineTask = null;
        }
    }

    void close() {
        cancel();
        offlineExecutor.shutdownNow();
    }
}
