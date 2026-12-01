package com.zwerk.weather;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Encrypted storage and active-key rotation for multiple API keys per provider.
 * Keeps legacy single-key files synchronized so upgrades and backups remain compatible.
 */
final class ApiKeyPool {
    private static final String STATE_PREFS = "api_key_pool_state_v1";
    private static final String ACTIVE_PREFIX = "active_id_";
    private static final int MAX_LABEL_LENGTH = 40;
    private static final int MAX_KEYS_PER_PROVIDER = 24;

    enum Provider {
        GOOGLE("google", "weather_api_keys_v2", WeatherActivityFoundation.API_KEY_FILE),
        OPEN_WEATHER("open_weather", "openweather_api_keys_v2", null),
        OPEN_METEO("open_meteo", "open_meteo_api_keys_v2", "open_meteo_customer_key");

        final String id;
        final String poolFile;
        final String legacyFile;

        Provider(String id, String poolFile, String legacyFile) {
            this.id = id;
            this.poolFile = poolFile;
            this.legacyFile = legacyFile;
        }
    }

    static final class KeyEntry {
        final String id;
        final String label;
        final String value;
        final long addedAt;

        KeyEntry(String id, String label, String value, long addedAt) {
            this.id = id;
            this.label = label;
            this.value = value;
            this.addedAt = addedAt;
        }

        String maskedTail() {
            if (value == null || value.length() < 8) return "••••";
            return "••••" + value.substring(value.length() - 4);
        }
    }

    interface KeyPredicate {
        boolean test(KeyEntry entry);
    }

    private ApiKeyPool() { }

    static synchronized List<KeyEntry> list(Context context, Provider provider) {
        if (context == null || provider == null) return Collections.emptyList();
        Context app = appContext(context);
        String rawPool = ApiKeyStore.read(app, provider.poolFile);
        List<KeyEntry> entries = parsePool(rawPool);
        if (entries.isEmpty() && provider.legacyFile != null) {
            String legacy = sanitizeKeyValue(ApiKeyStore.read(app, provider.legacyFile));
            if (!legacy.isEmpty()) {
                entries = new ArrayList<>(1);
                entries.add(new KeyEntry(keyId(legacy), "Key 1", legacy, System.currentTimeMillis()));
            }
        }
        return Collections.unmodifiableList(entries);
    }

    static synchronized boolean hasKeys(Context context, Provider provider) {
        return !list(context, provider).isEmpty();
    }

    static synchronized KeyEntry activeKey(Context context, Provider provider) {
        List<KeyEntry> entries = list(context, provider);
        if (entries.isEmpty()) return null;
        String activeId = readActiveId(context, provider);
        if (!activeId.isEmpty()) {
            for (KeyEntry entry : entries) {
                if (activeId.equals(entry.id)) return entry;
            }
        }
        return entries.get(0);
    }

    static synchronized String activeKeyValue(Context context, Provider provider) {
        KeyEntry active = activeKey(context, provider);
        return active == null ? "" : active.value;
    }

    static synchronized List<KeyEntry> orderedCandidates(Context context, Provider provider) {
        List<KeyEntry> entries = list(context, provider);
        if (entries.size() <= 1) return entries;
        String activeId = readActiveId(context, provider);
        int start = 0;
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).id.equals(activeId)) {
                start = i;
                break;
            }
        }
        ArrayList<KeyEntry> ordered = new ArrayList<>(entries.size());
        for (int offset = 0; offset < entries.size(); offset++) {
            ordered.add(entries.get((start + offset) % entries.size()));
        }
        return Collections.unmodifiableList(ordered);
    }

    static synchronized KeyEntry addKey(
            Context context, Provider provider, String label, String rawValue) throws IOException {
        if (context == null || provider == null) throw new IllegalArgumentException("Missing provider");
        String value = sanitizeKeyValue(rawValue);
        if (value.isEmpty()) throw new IOException("Invalid API key");
        Context app = appContext(context);
        ArrayList<KeyEntry> updated = new ArrayList<>(list(app, provider));
        String id = keyId(value);
        for (int i = 0; i < updated.size(); i++) {
            KeyEntry existing = updated.get(i);
            if (existing.id.equals(id) || existing.value.equals(value)) {
                String cleanLabel = cleanLabel(label, existing.label);
                KeyEntry replacement = new KeyEntry(id, cleanLabel, value, existing.addedAt);
                updated.set(i, replacement);
                String activeId = readActiveId(app, provider);
                saveAll(app, provider, updated, activeId.isEmpty() ? id : activeId);
                return replacement;
            }
        }
        if (updated.size() >= MAX_KEYS_PER_PROVIDER) {
            throw new IOException("Key limit reached for provider");
        }
        String fallbackLabel = "Key " + (updated.size() + 1);
        KeyEntry created = new KeyEntry(
                id, cleanLabel(label, fallbackLabel), value, System.currentTimeMillis());
        updated.add(created);
        String activeId = readActiveId(app, provider);
        if (activeId.isEmpty() || updated.size() == 1) {
            activeId = created.id;
        }
        saveAll(app, provider, updated, activeId);
        return created;
    }

    static synchronized void replaceSingleKey(
            Context context, Provider provider, String rawValue) throws IOException {
        if (context == null || provider == null) return;
        String value = sanitizeKeyValue(rawValue);
        Context app = appContext(context);
        if (value.isEmpty()) {
            saveAll(app, provider, Collections.emptyList(), "");
            return;
        }
        ArrayList<KeyEntry> existing = new ArrayList<>(list(app, provider));
        if (existing.size() <= 1) {
            KeyEntry single = new KeyEntry(keyId(value), "Key 1", value, System.currentTimeMillis());
            saveAll(app, provider, Collections.singletonList(single), single.id);
        } else {
            addKey(app, provider, "", value);
            setActiveKey(app, provider, keyId(value));
        }
    }

    static synchronized boolean removeKey(Context context, Provider provider, String keyId) throws IOException {
        if (context == null || provider == null || keyId == null || keyId.trim().isEmpty()) return false;
        Context app = appContext(context);
        List<KeyEntry> current = list(app, provider);
        ArrayList<KeyEntry> remaining = new ArrayList<>(current.size());
        boolean removed = false;
        for (KeyEntry entry : current) {
            if (keyId.equals(entry.id)) {
                removed = true;
            } else {
                remaining.add(entry);
            }
        }
        if (!removed) return false;
        String activeId = readActiveId(app, provider);
        if (keyId.equals(activeId)) {
            activeId = remaining.isEmpty() ? "" : remaining.get(0).id;
        }
        saveAll(app, provider, remaining, activeId);
        return true;
    }

    static synchronized boolean setActiveKey(Context context, Provider provider, String keyId) {
        if (context == null || provider == null || keyId == null || keyId.trim().isEmpty()) return false;
        Context app = appContext(context);
        List<KeyEntry> entries = list(app, provider);
        KeyEntry chosen = null;
        for (KeyEntry entry : entries) {
            if (keyId.equals(entry.id)) {
                chosen = entry;
                break;
            }
        }
        if (chosen == null) return false;
        writeActiveId(app, provider, chosen.id);
        mirrorLegacyFileQuietly(app, provider, chosen.value);
        return true;
    }

    static synchronized KeyEntry selectAvailableKey(
            Context context, Provider provider, KeyPredicate canUse) {
        List<KeyEntry> candidates = orderedCandidates(context, provider);
        if (candidates.isEmpty()) return null;
        KeyEntry currentActive = activeKey(context, provider);
        for (KeyEntry candidate : candidates) {
            if (canUse == null || canUse.test(candidate)) {
                if (currentActive == null || !candidate.id.equals(currentActive.id)) {
                    setActiveKey(context, provider, candidate.id);
                }
                return candidate;
            }
        }
        return null;
    }

    static synchronized void saveAll(
            Context context, Provider provider, List<KeyEntry> entries, String preferredActiveId)
            throws IOException {
        Context app = appContext(context);
        ArrayList<KeyEntry> clean = new ArrayList<>();
        if (entries != null) {
            for (KeyEntry entry : entries) {
                if (entry == null) continue;
                String value = sanitizeKeyValue(entry.value);
                if (value.isEmpty()) continue;
                String id = keyId(value);
                boolean duplicate = false;
                for (KeyEntry existing : clean) {
                    if (existing.id.equals(id)) {
                        duplicate = true;
                        break;
                    }
                }
                if (!duplicate) {
                    clean.add(new KeyEntry(
                            id,
                            cleanLabel(entry.label, "Key " + (clean.size() + 1)),
                            value,
                            entry.addedAt > 0L ? entry.addedAt : System.currentTimeMillis()));
                }
            }
        }
        if (clean.isEmpty()) {
            ApiKeyStore.delete(app, provider.poolFile);
            if (provider.legacyFile != null) ApiKeyStore.delete(app, provider.legacyFile);
            writeActiveId(app, provider, "");
            return;
        }
        String activeId = "";
        KeyEntry activeEntry = clean.get(0);
        if (preferredActiveId != null && !preferredActiveId.isEmpty()) {
            for (KeyEntry entry : clean) {
                if (preferredActiveId.equals(entry.id)) {
                    activeId = entry.id;
                    activeEntry = entry;
                    break;
                }
            }
        }
        if (activeId.isEmpty()) activeId = activeEntry.id;

        String serialized = serializePool(clean);
        ApiKeyStore.write(app, provider.poolFile, serialized);
        if (provider.legacyFile != null) {
            ApiKeyStore.write(app, provider.legacyFile, activeEntry.value);
        }
        writeActiveId(app, provider, activeId);
    }

    static String serializePool(List<KeyEntry> entries) {
        JSONArray array = new JSONArray();
        if (entries != null) {
            for (KeyEntry entry : entries) {
                if (entry == null || entry.value == null || entry.value.trim().isEmpty()) continue;
                try {
                    JSONObject item = new JSONObject();
                    item.put("label", cleanLabel(entry.label, "Key"));
                    item.put("value", entry.value.trim());
                    item.put("addedAt", entry.addedAt);
                    array.put(item);
                } catch (Exception ignored) { }
            }
        }
        return array.length() == 0 ? "" : array.toString();
    }

    static List<KeyEntry> parsePool(String raw) {
        if (raw == null || raw.trim().isEmpty()) return new ArrayList<>(0);
        String trimmed = raw.trim();
        ArrayList<KeyEntry> out = new ArrayList<>();
        if (!trimmed.startsWith("[")) {
            String single = sanitizeKeyValue(trimmed);
            if (!single.isEmpty()) {
                out.add(new KeyEntry(keyId(single), "Key 1", single, System.currentTimeMillis()));
            }
            return out;
        }
        try {
            JSONArray array = new JSONArray(trimmed);
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) continue;
                String value = sanitizeKeyValue(item.optString("value", ""));
                if (value.isEmpty()) continue;
                String id = keyId(value);
                boolean duplicate = false;
                for (KeyEntry existing : out) {
                    if (existing.id.equals(id)) {
                        duplicate = true;
                        break;
                    }
                }
                if (duplicate) continue;
                String label = cleanLabel(item.optString("label", ""), "Key " + (out.size() + 1));
                long addedAt = item.optLong("addedAt", 0L);
                out.add(new KeyEntry(id, label, value, addedAt));
            }
        } catch (Exception ignored) { }
        return out;
    }

    static String sanitizeKeyValue(String rawValue) {
        if (rawValue == null) return "";
        String value = rawValue.trim();
        if (value.length() < 8 || value.length() > 512) return "";
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isWhitespace(c) || Character.isISOControl(c)) return "";
        }
        return value;
    }

    static String keyId(String rawKey) {
        if (rawKey == null || rawKey.trim().isEmpty()) return "";
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(rawKey.trim().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(16);
            for (int i = 0; i < 8 && i < digest.length; i++) {
                hex.append(String.format(Locale.ROOT, "%02x", digest[i] & 0xff));
            }
            return hex.toString();
        } catch (Exception impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    private static String cleanLabel(String rawLabel, String fallback) {
        String base = rawLabel == null ? "" : rawLabel.replaceAll("[\\r\\n\\t]+", " ").trim();
        if (base.isEmpty()) return fallback;
        return base.length() > MAX_LABEL_LENGTH ? base.substring(0, MAX_LABEL_LENGTH).trim() : base;
    }

    private static String readActiveId(Context context, Provider provider) {
        SharedPreferences prefs = appContext(context)
                .getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE);
        return prefs.getString(ACTIVE_PREFIX + provider.id, "");
    }

    private static void writeActiveId(Context context, Provider provider, String id) {
        appContext(context).getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(ACTIVE_PREFIX + provider.id, id == null ? "" : id)
                .apply();
    }

    private static void mirrorLegacyFileQuietly(Context context, Provider provider, String value) {
        if (provider.legacyFile == null) return;
        try {
            if (value == null || value.trim().isEmpty()) ApiKeyStore.delete(context, provider.legacyFile);
            else ApiKeyStore.write(context, provider.legacyFile, value);
        } catch (Exception ignored) { }
    }

    private static Context appContext(Context context) {
        Context app = context.getApplicationContext();
        return app == null ? context : app;
    }
}
