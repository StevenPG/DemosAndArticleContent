package com.stevenpg.flightops;

import java.time.Instant;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Version;

@Entity
public class Flight {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "flight_seq")
    @SequenceGenerator(name = "flight_seq", sequenceName = "flight_seq", allocationSize = 50)
    private Long id;
    private String callsign;
    @Enumerated(EnumType.STRING)
    private FlightStatus status;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private Aircraft aircraft;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private Airport origin;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private Airport destination;
    private Instant departure;
    private Instant arrival;
    private int passengers;
    @Version
    private int version;

    protected Flight() {
    }

    Flight(String callsign, Aircraft aircraft, Airport origin, Airport destination,
            Instant departure, Instant arrival, int passengers) {
        this.callsign = callsign;
        this.status = FlightStatus.SCHEDULED;
        this.aircraft = aircraft;
        this.origin = origin;
        this.destination = destination;
        this.departure = departure;
        this.arrival = arrival;
        this.passengers = passengers;
    }

    public Long getId() {
        return id;
    }

    public String getCallsign() {
        return callsign;
    }

    public FlightStatus getStatus() {
        return status;
    }

    void setStatus(FlightStatus status) {
        this.status = status;
    }

    public Aircraft getAircraft() {
        return aircraft;
    }

    public Airport getOrigin() {
        return origin;
    }

    public Airport getDestination() {
        return destination;
    }

    public Instant getDeparture() {
        return departure;
    }

    public Instant getArrival() {
        return arrival;
    }

    public int getPassengers() {
        return passengers;
    }
}
