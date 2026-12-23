package com.stevenpg.jacksonerrors;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Date;

public record Dates(
        Date utilDate,
        Instant instant,
        LocalDate localDate,
        OffsetDateTime offsetDateTime,
        ZonedDateTime zonedDateTime,
        Duration duration) {

    public static Dates sample() {
        Instant instant = Instant.parse("2026-12-15T09:30:00Z");
        return new Dates(
                Date.from(instant),
                instant,
                LocalDate.of(2026, 12, 15),
                OffsetDateTime.parse("2026-12-15T09:30:00-05:00"),
                ZonedDateTime.ofInstant(instant, ZoneId.of("America/New_York")),
                Duration.ofMinutes(90));
    }
}
