package com.zwerk.weather;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAccessor;

final class ForecastClock {
    static final long FRESH_MILLIS = 60L * 60L * 1000L;
    static final long OFFLINE_MILLIS = 48L * FRESH_MILLIS;

    private ForecastClock() { }

    static long retentionMillis(boolean openMeteo) {
        // Google Weather current conditions and hourly forecasts may be cached for one hour.
        return openMeteo ? OFFLINE_MILLIS : FRESH_MILLIS;
    }

    static boolean withinAge(long fetchedAt, long now, long maxAge) {
        return fetchedAt > 0L && now >= fetchedAt && now - fetchedAt < maxAge;
    }

    static boolean contains(long start, long end, long now) {
        return start > 0L && end > start && start <= now && now < end;
    }

    static boolean matchesHour(String timestamp, LocalDate date, String clock, ZoneId zone,
            Instant selectedStart) {
        if (timestamp == null || timestamp.trim().isEmpty() || zone == null) return false;
        try {
            TemporalAccessor parsed = DateTimeFormatter.ISO_DATE_TIME.parseBest(
                    timestamp.trim(), OffsetDateTime::from, LocalDateTime::from);
            LocalDateTime local;
            if (parsed instanceof OffsetDateTime offset) {
                if (selectedStart != null) {
                    return offset.toInstant().truncatedTo(ChronoUnit.MINUTES)
                            .equals(selectedStart.truncatedTo(ChronoUnit.MINUTES));
                }
                local = offset.atZoneSameInstant(zone).toLocalDateTime();
            } else {
                local = LocalDateTime.from(parsed);
            }
            return date != null && clock != null && local.toLocalDate().equals(date)
                    && local.toLocalTime().truncatedTo(ChronoUnit.MINUTES).equals(LocalTime.parse(clock));
        } catch (DateTimeParseException ignored) {
            return false;
        }
    }

    static int currentHour(long[] starts, long[] ends, long now) {
        for (int i = 0; i < Math.min(starts.length, ends.length); i++) {
            if (contains(starts[i], ends[i], now)) return i;
        }
        return -1;
    }

    static int firstUnexpiredHour(long[] starts, long[] ends, long now) {
        for (int i = 0; i < Math.min(starts.length, ends.length); i++) {
            if (starts[i] > 0L && ends[i] > starts[i] && ends[i] > now) return i;
        }
        return -1;
    }
}
