package com.stevenpg.flightops;

import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface AirportRepository extends JpaRepository<Airport, Long> {

    Optional<Airport> findByIcao(String icao);
}

interface AircraftRepository extends JpaRepository<Aircraft, Long> {

    Optional<Aircraft> findByTailNumber(String tailNumber);
}

interface FlightRepository extends JpaRepository<Flight, Long> {

    @EntityGraph(attributePaths = {"aircraft", "origin", "destination"})
    Optional<Flight> findWithDetailsById(Long id);

    @EntityGraph(attributePaths = {"aircraft", "origin", "destination"})
    List<Flight> findByStatusAndIdGreaterThanOrderById(FlightStatus status, Long afterId, Pageable page);

    @Query("""
            select new com.stevenpg.flightops.AircraftSummary(
                a.tailNumber, a.model, count(f), coalesce(sum(f.passengers), 0), max(f.arrival))
            from Flight f join f.aircraft a
            where a.tailNumber = :tail
            group by a.tailNumber, a.model
            """)
    Optional<AircraftSummary> summarize(String tail);
}
