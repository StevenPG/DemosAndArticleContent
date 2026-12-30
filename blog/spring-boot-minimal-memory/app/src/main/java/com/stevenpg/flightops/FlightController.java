package com.stevenpg.flightops;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
class FlightController {

    record StatusChange(@NotNull FlightStatus status) {
    }

    private final FlightService service;

    FlightController(FlightService service) {
        this.service = service;
    }

    @GetMapping("/flights/{id}")
    FlightDto get(@PathVariable long id) {
        return service.get(id);
    }

    @GetMapping("/flights")
    List<FlightDto> list(@RequestParam FlightStatus status, @RequestParam(defaultValue = "0") long after,
            @RequestParam(defaultValue = "20") int size) {
        return service.list(status, after, size);
    }

    @GetMapping("/aircraft/{tail}/summary")
    AircraftSummary summary(@PathVariable String tail) {
        return service.summarize(tail);
    }

    @PostMapping("/flights")
    @ResponseStatus(HttpStatus.CREATED)
    FlightDto create(@Valid @RequestBody NewFlight flight) {
        return service.create(flight);
    }

    @PatchMapping("/flights/{id}/status")
    FlightDto updateStatus(@PathVariable long id, @Valid @RequestBody StatusChange change) {
        return service.updateStatus(id, change.status());
    }
}
