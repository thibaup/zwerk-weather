package com.zwerk.weather;

/** The location, language and requested provider belonging to one forecast load. */
final class ForecastScope {
    static final double COORDINATE_TOLERANCE = 0.00001d;
    final double latitude;
    final double longitude;
    final String language;
    final String locationId;
    final String providerScope;

    ForecastScope(double latitude, double longitude, String language, String locationId, String providerScope) {
        this.latitude = latitude;
        this.longitude = longitude;
        this.language = language == null ? "" : language;
        this.locationId = locationId == null ? "" : locationId;
        this.providerScope = providerScope == null ? "" : providerScope;
    }

    boolean matches(double lat, double lon, String lang, String locId, String provScope) {
        return matchesCurrent(lat, lon, lang, locId)
                && providerScope.equals(provScope == null ? "" : provScope);
    }

    boolean matchesCurrent(double lat, double lon, String lang, String locId) {
        return Math.abs(latitude - lat) <= COORDINATE_TOLERANCE
                && Math.abs(longitude - lon) <= COORDINATE_TOLERANCE
                && language.equals(lang == null ? "" : lang)
                && locationId.equals(locId == null ? "" : locId);
    }

    String widgetLocationScope() {
        return PrecipitationWidgetData.locationScope(latitude, longitude, providerScope);
    }
}
