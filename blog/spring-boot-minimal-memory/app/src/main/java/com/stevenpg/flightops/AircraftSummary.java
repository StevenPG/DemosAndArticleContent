package com.stevenpg.flightops;

import java.time.Instant;

public record AircraftSummary(String tailNumber, String model, long flights, long passengers, Instant lastArrival) {
}
