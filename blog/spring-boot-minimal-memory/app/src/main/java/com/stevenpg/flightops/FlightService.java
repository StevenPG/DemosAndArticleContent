package com.stevenpg.flightops;

import java.util.List;

import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional(readOnly = true)
class FlightService {

    private final FlightRepository flights;
    private final AircraftRepository aircraft;
    private final AirportRepository airports;

    FlightService(FlightRepository flights, AircraftRepository aircraft, AirportRepository airports) {
        this.flights = flights;
        this.aircraft = aircraft;
        this.airports = airports;
    }

    FlightDto get(long id) {
        return flights.findWithDetailsById(id).map(FlightService::toDto).orElseThrow(() -> notFound("flight " + id));
    }

    List<FlightDto> list(FlightStatus status, long after, int size) {
        return flights.findByStatusAndIdGreaterThanOrderById(status, after, PageRequest.of(0, Math.min(size, 100)))
                .stream().map(FlightService::toDto).toList();
    }

    AircraftSummary summarize(String tail) {
        return flights.summarize(tail).orElseThrow(() -> notFound("aircraft " + tail));
    }

    @Transactional
    FlightDto create(NewFlight in) {
        Aircraft plane = aircraft.findByTailNumber(in.tailNumber()).orElseThrow(() -> notFound("aircraft"));
        Airport from = airports.findByIcao(in.origin()).orElseThrow(() -> notFound("origin"));
        Airport to = airports.findByIcao(in.destination()).orElseThrow(() -> notFound("destination"));
        return toDto(flights.save(new Flight(in.callsign(), plane, from, to, in.departure(), in.arrival(),
                in.passengers())));
    }

    @Transactional
    FlightDto updateStatus(long id, FlightStatus status) {
        Flight flight = flights.findWithDetailsById(id).orElseThrow(() -> notFound("flight " + id));
        flight.setStatus(status);
        return toDto(flight);
    }

    private static FlightDto toDto(Flight f) {
        return new FlightDto(f.getId(), f.getCallsign(), f.getStatus(), f.getAircraft().getTailNumber(),
                f.getAircraft().getModel(), toDto(f.getOrigin()), toDto(f.getDestination()),
                f.getDeparture(), f.getArrival(), f.getPassengers());
    }

    private static FlightDto.AirportDto toDto(Airport a) {
        return new FlightDto.AirportDto(a.getIcao(), a.getName(), a.getLat(), a.getLon());
    }

    private static ResponseStatusException notFound(String what) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, what + " not found");
    }
}
