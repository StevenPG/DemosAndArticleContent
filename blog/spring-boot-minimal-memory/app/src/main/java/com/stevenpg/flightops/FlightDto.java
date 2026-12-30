package com.stevenpg.flightops;

import java.time.Instant;

public record FlightDto(Long id, String callsign, FlightStatus status, String tailNumber, String model,
        AirportDto origin, AirportDto destination, Instant departure, Instant arrival, int passengers) {

    public record AirportDto(String icao, String name, double lat, double lon) {
    }
}
