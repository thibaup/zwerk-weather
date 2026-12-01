package com.zwerk.weather;

import android.location.Address;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

public final class CityRadarTest {
    private static int checks;
    public static void main(String[] args) throws Exception {
        Address place = new Address(Locale.ENGLISH);
        place.setLocality("  Gent  "); place.setAdminArea("Flanders"); place.setSubAdminArea("Gent");
        place.setCountryName("Belgium"); place.setFeatureName("123 Main Street");
        check(LocationNaming.cityName(place, "manual").equals("Gent"), "municipality before a road feature");
        check(LocationNaming.regionLabel(place, "Gent").equals("Flanders · Belgium"), "distinct region and country");
        check(LocationNaming.cityName(null, "My cabin").equals("My cabin"), "custom fallback preserved");
        place.setLocality(null); place.setAdminArea(null); place.setSubAdminArea(null);
        check(LocationNaming.cityName(place, "My cabin").equals("My cabin"), "street cannot replace custom name");
        place.setFeatureName("50.8, 4.3");
        check(LocationNaming.cityName(place, "").isEmpty(), "coordinate cannot become a GPS place name");
        check(LocationNaming.choose("Unknown", "", "", "Baker Street", "Home").equals("Home"), "unknown and road rejected");
        check(LocationNaming.choose("", "", "", "Hoofdstraat", "Home").equals("Home"), "Dutch road feature rejected");
        check(!LocationNaming.isPlaceName("51.000°, 3.000°"), "decimal-degree coordinate label is not a place name");
        place.setAdminArea("Flanders");
        check(LocationNaming.devicePlaceName(List.of(place)).isEmpty(),
                "reverse geocoder region alone falls through to the offline lookup");
        place.setSubLocality("  Wondelgem ");
        check(LocationNaming.devicePlaceName(List.of(place)).equals("Wondelgem"),
                "a named district can label a device location");
        Address city = new Address(Locale.ENGLISH);
        city.setLocality("Gent");
        check(LocationNaming.devicePlaceName(List.of(place, city)).equals("Gent"),
                "the whole municipality takes precedence over a sublocality");
        checkOfflinePlaceNames();

        JSONObject valid = new JSONObject().put("name", "Gent").put("latitude", 51.05).put("longitude", 3.72)
                .put("admin1", "Flanders").put("country", "Belgium").put("country_code", "BE");
        JSONArray results = new JSONArray().put(valid)
                .put(new JSONObject().put("name", "Bad").put("latitude", 999).put("longitude", 4))
                .put(new JSONObject().put("name", "No coordinates"))
                .put(new JSONObject().put("latitude", 51).put("longitude", 4));
        List<Address> parsed = CitySearchClient.parse(new JSONObject().put("results", results), Locale.forLanguageTag("nl"));
        check(parsed.size() == 1, "malformed place results are excluded");
        check(parsed.get(0).getCountryCode().equals("BE") && parsed.get(0).getLatitude() == 51.05,
                "coordinates and context retained");
        check(CitySearchClient.parse(new JSONObject(), Locale.ENGLISH).isEmpty(), "empty search is handled");
        boolean failed = false;
        try { CitySearchClient.parse(new JSONObject().put("error", true), Locale.ENGLISH); }
        catch (IOException expected) { failed = true; }
        check(failed, "API error triggers platform fallback");
        String url = CitySearchClient.requestUrl("São Paulo & Gent", "pt");
        check(url.contains("S%C3%A3o+Paulo+%26+Gent") && url.contains("language=pt"), "search and locale encoded");
        check(CitySearchClient.requestUrl("Paris", "en&bad=1").contains("language=en&format=json"), "language input bounded");
        JSONArray many = new JSONArray(); for (int i = 0; i < 20; i++) many.put(valid);
        check(CitySearchClient.parse(new JSONObject().put("results", many), Locale.ENGLISH).size() == 10, "result count bounded");

        RadarMapTransform old = new RadarMapTransform(50.85, 4.35, 6, 512);
        RadarMapTransform same = new RadarMapTransform(50.85, 4.35, 6, 512);
        near(same.scaleFrom(old), 1, "unchanged camera scale");
        near(same.translationX(old, 1200), 0, "unchanged X");
        near(same.translationY(old, 1000), 0, "unchanged Y");
        RadarMapTransform zoom = new RadarMapTransform(50.85, 4.35, 7, 512);
        near(zoom.scaleFrom(old), 2, "one zoom level doubles pixels");
        near(zoom.translationX(old, 1200), -600, "zoom centered horizontally");
        near(zoom.translationY(old, 1000), -500, "zoom centered vertically");
        RadarMapTransform east = new RadarMapTransform(50.85, 5.35, 6, 512);
        near(east.translationX(old, 1200), -old.worldSize / 360d, "pan moves retained tiles opposite camera");
        RadarMapTransform across = new RadarMapTransform(0, -179, 6, 512);
        near(across.translationX(new RadarMapTransform(0, 179, 6, 512), 1200),
                -old.worldSize * 2 / 360d, "dateline takes short path");
        check(Double.isFinite(new RadarMapTransform(90, 0, 7, 512).centerY), "Mercator poles clamped");

        // RadarPlaybackClock speed scaling and >= 1.3s final-frame pause before looping.
        check(RadarPlaybackClock.normalizeSpeed(0.5f) == 0.5f, "0.5x radar speed normalized");
        check(RadarPlaybackClock.normalizeSpeed(2.0f) == 2.0f, "2x radar speed normalized");
        check(RadarPlaybackClock.normalizeSpeed(1.3f) == 1.0f, "unknown radar speed defaults to 1x");
        check(RadarPlaybackClock.nextSpeed(0.5f) == 1.0f
                && RadarPlaybackClock.nextSpeed(1.0f) == 2.0f
                && RadarPlaybackClock.nextSpeed(2.0f) == 0.5f, "radar speed cycles 0.5x -> 1x -> 2x -> 0.5x");
        check(RadarPlaybackClock.frameDelayMillis(650L, 1.0f, 1, 6) == 650L, "1x frame delay matches base");
        check(RadarPlaybackClock.frameDelayMillis(650L, 0.5f, 1, 6) == 1300L, "0.5x speed doubles frame delay");
        check(RadarPlaybackClock.frameDelayMillis(650L, 2.0f, 1, 6) == 325L, "2x speed halves frame delay");
        check(RadarPlaybackClock.frameDelayMillis(650L, 2.0f, 5, 6) >= 1300L, "2x final frame pauses >= 1.3s");
        check(RadarPlaybackClock.frameDelayMillis(650L, 1.0f, 5, 6) >= 1300L, "1x final frame pauses >= 1.3s");
        check(RadarPlaybackClock.frameDelayMillis(650L, 0.5f, 5, 6) >= 1950L, "0.5x final frame adds loop pause");
        System.out.println("City search and radar projection: " + checks + " checks passed.");
    }
    private static void checkOfflinePlaceNames() throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (DataOutputStream index = new DataOutputStream(buffer)) {
            index.writeInt(3);
            writePlace(index, -20, 150, "Far South");
            writePlace(index, 51, 3.80, "Nearby");
            writePlace(index, 51.01, 3.72, "Sint-Amands");
        }
        byte[] data = buffer.toByteArray();
        check(OfflinePlaceNames.nearest(new ByteArrayInputStream(data), 51, 3.72)
                        .equals("Sint-Amands"),
                "offline lookup chooses the closest candidate, including across latitude rows");
        check(OfflinePlaceNames.nearest(new ByteArrayInputStream(data), 0, 0).isEmpty(),
                "offline lookup leaves remote locations unnamed");
    }

    private static void writePlace(DataOutputStream data, double lat, double lon, String name)
            throws IOException {
        byte[] encoded = name.getBytes(StandardCharsets.UTF_8);
        data.writeInt((int) Math.round(lat * 100_000));
        data.writeInt((int) Math.round(lon * 100_000));
        data.writeShort(encoded.length);
        data.write(encoded);
    }

    private static void check(boolean value, String label) {
        checks++; if (!value) throw new AssertionError(label);
    }
    private static void near(double actual, double expected, String label) {
        check(Math.abs(actual - expected) < 0.000001, label + ": " + actual);
    }
}
