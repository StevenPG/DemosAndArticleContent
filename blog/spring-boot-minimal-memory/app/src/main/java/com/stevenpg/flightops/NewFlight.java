package com.stevenpg.flightops;

import java.time.Instant;

import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

record NewFlight(
        @NotNull @Pattern(regexp = "[A-Z]{3}[0-9]{1,4}") String callsign,
        @NotNull String tailNumber,
        @NotNull @Pattern(regexp = "[A-Z0-9]{4}") String origin,
        @NotNull @Pattern(regexp = "[A-Z0-9]{4}") String destination,
        @NotNull @Future Instant departure,
        @NotNull @Future Instant arrival,
        @Min(0) int passengers) {
}
