package com.zwerk.weather;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Finds a nearby populated place using the bundled GeoNames index. */
final class OfflinePlaceNames {
    static final String ASSET = "nearby-place-names.bin";
    private static final double EARTH_RADIUS_KM = 6371.0;
    private static final double MAX_ANGLE = 12.0 / EARTH_RADIUS_KM;
    private static final double COORDINATE_SCALE = 100_000.0;

    private OfflinePlaceNames() { }

    static String nearest(InputStream input, double latitude, double longitude) throws IOException {
        double latitudeWindow = Math.toDegrees(MAX_ANGLE);
        double minLatitude = (latitude - latitudeWindow) * COORDINATE_SCALE;
        double maxLatitude = (latitude + latitudeWindow) * COORDINATE_SCALE;
        double cosLatitude = Math.cos(Math.toRadians(latitude));
        double bestDistance = squaredHalfSine(MAX_ANGLE);
        String nearest = "";

        // Records are sorted by latitude. Read names only when a candidate is closer.
        DataInputStream places = new DataInputStream(new BufferedInputStream(input, 64 * 1024));
        int count = places.readInt();
        for (int i = 0; i < count; i++) {
            if (Thread.currentThread().isInterrupted()) return "";
            int placeLatitude = places.readInt();
            if (placeLatitude > maxLatitude) break;
            int placeLongitude = places.readInt();
            int nameLength = places.readUnsignedShort();
            if (placeLatitude >= minLatitude) {
                double lat = placeLatitude / COORDINATE_SCALE;
                double lon = placeLongitude / COORDINATE_SCALE;
                double distance = squaredHalfSine(Math.toRadians(lat - latitude))
                        + cosLatitude * Math.cos(Math.toRadians(lat))
                        * squaredHalfSine(Math.toRadians(lon - longitude));
                if (distance < bestDistance) {
                    byte[] name = new byte[nameLength];
                    places.readFully(name);
                    nearest = new String(name, StandardCharsets.UTF_8);
                    bestDistance = distance;
                    continue;
                }
            }
            if (places.skipBytes(nameLength) != nameLength) throw new EOFException();
        }
        return nearest;
    }

    private static double squaredHalfSine(double angle) {
        double sine = Math.sin(angle / 2.0);
        return sine * sine;
    }
}
