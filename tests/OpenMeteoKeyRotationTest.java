package com.zwerk.weather;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;

/** Offline checks for Open-Meteo's shared paid-key rotation loop. */
public final class OpenMeteoKeyRotationTest {
    private static int checks;

    public static void main(String[] args) throws Exception {
        skipsKeyWithoutLocalCapacity();
        rotatesAfterQuotaResponse();
        handlesLastSlotAndCooldown();
        doesNotRotateAfterGenericFailure();
        System.out.println("Passed " + checks + " Open-Meteo key rotation checks.");
    }

    private static void skipsKeyWithoutLocalCapacity() throws Exception {
        List<ApiKeyPool.KeyEntry> keys = keys();
        final String[] requested = {""};
        final String[] activated = {""};
        String result = OpenMeteoForecastClient.withKeyRotation(keys, entry -> {
            requested[0] = entry.value;
            return "ok";
        }, policy("backup", activated, new String[1]));
        check("ok".equals(result), "capacity fallback returns the successful response");
        check("backup".equals(requested[0]), "key with capacity receives request");
        check("backup".equals(activated[0]), "successful backup becomes active");
    }

    private static void rotatesAfterQuotaResponse() throws Exception {
        List<ApiKeyPool.KeyEntry> keys = keys();
        final String[] requested = {""};
        final String[] recorded = {""};
        final String[] retry = {""};
        String result = OpenMeteoForecastClient.withKeyRotation(keys, entry -> {
            requested[0] += entry.value + ",";
            if ("primary".equals(entry.value)) {
                throw new OpenMeteoForecastClient.QuotaHttpException(
                        "60", new IOException("HTTP 429"));
            }
            return "backup response";
        }, new OpenMeteoForecastClient.KeyRotationPolicy() {
            @Override public boolean canTry(ApiKeyPool.KeyEntry entry) { return true; }
            @Override public void onQuota(ApiKeyPool.KeyEntry entry, String retryAfter) {
                recorded[0] = entry.value;
                retry[0] = retryAfter;
            }
            @Override public void onSuccess(ApiKeyPool.KeyEntry entry) { }
        });
        check("backup response".equals(result), "quota fallback returns backup response");
        check("primary,backup,".equals(requested[0]), "429 retries the next candidate");
        check("primary".equals(recorded[0]) && "60".equals(retry[0]),
                "quota handler receives the limited key and retry hint");
    }

    private static void handlesLastSlotAndCooldown() throws Exception {
        String[] activated = new String[1];
        String[] quota = new String[1];
        String result = OpenMeteoForecastClient.withKeyRotation(keys(), entry -> {
            if ("primary".equals(entry.value)) {
                throw new OpenMeteoForecastClient.LocalBudgetException("last slot used");
            }
            return entry.value;
        }, policy("", activated, quota));
        check("backup".equals(result) && "backup".equals(activated[0]), "late local limit uses backup");
        check(quota[0] == null, "local limits do not trigger server cooldown");
        try {
            OpenMeteoForecastClient.withKeyRotation(keys().subList(0, 1), entry -> {
                throw new AssertionError("cooled-down key should not be requested");
            }, policy("backup", activated, quota));
            throw new AssertionError("expected no usable keys");
        } catch (IOException expected) {
            check(expected.getMessage().contains("limit"), "single key respects cooldown");
        }
    }

    private static void doesNotRotateAfterGenericFailure() throws Exception {
        List<ApiKeyPool.KeyEntry> keys = keys();
        IOException expected = new IOException("invalid request");
        final int[] requests = {0};
        try {
            OpenMeteoForecastClient.withKeyRotation(keys, entry -> {
                requests[0]++;
                throw expected;
            }, policy("", new String[1], new String[1]));
            throw new AssertionError("generic request failure should propagate");
        } catch (IOException actual) {
            check(actual == expected, "generic failure is preserved");
        }
        check(requests[0] == 1, "generic failure does not consume another key");
    }

    private static OpenMeteoForecastClient.KeyRotationPolicy policy(
            String available, String[] activated, String[] quotaKey) {
        return new OpenMeteoForecastClient.KeyRotationPolicy() {
            @Override public boolean canTry(ApiKeyPool.KeyEntry entry) {
                return available.isEmpty() || entry.value.equals(available);
            }
            @Override public void onQuota(ApiKeyPool.KeyEntry entry, String retryAfter) {
                quotaKey[0] = entry.value;
            }
            @Override public void onSuccess(ApiKeyPool.KeyEntry entry) {
                activated[0] = entry.value;
            }
        };
    }

    private static List<ApiKeyPool.KeyEntry> keys() {
        return Arrays.asList(
                new ApiKeyPool.KeyEntry("primary-id", "Primary", "primary", 1L),
                new ApiKeyPool.KeyEntry("backup-id", "Backup", "backup", 2L));
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }
}
