package com.stevenpg.flightops;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Same contract as the JPA application's FlightService, written with SQL. */
@Service
@Transactional(readOnly = true)
class FlightService {

    private static final String SELECT = """
            select f.id, f.callsign, f.status, a.tail_number, a.model, f.departure, f.arrival, f.passengers,
                   o.icao o_icao, o.name o_name, o.lat o_lat, o.lon o_lon,
                   d.icao d_icao, d.name d_name, d.lat d_lat, d.lon d_lon
            from flight f join aircraft a on a.id = f.aircraft_id
                 join airport o on o.id = f.origin_id join airport d on d.id = f.destination_id
            """;

    private final JdbcClient jdbc;

    FlightService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    FlightDto get(long id) {
        return jdbc.sql(SELECT + "where f.id = ?").param(id).query(FlightService::row).optional()
                .orElseThrow(() -> notFound("flight " + id));
    }

    List<FlightDto> list(FlightStatus status, long after, int size) {
        return jdbc.sql(SELECT + "where f.status = ? and f.id > ? order by f.id limit ?")
                .params(status.name(), after, Math.min(size, 100)).query(FlightService::row).list();
    }

    AircraftSummary summarize(String tail) {
        return jdbc.sql("""
                select a.tail_number, a.model, count(f.id), coalesce(sum(f.passengers), 0), max(f.arrival)
                from flight f join aircraft a on a.id = f.aircraft_id
                where a.tail_number = ? group by a.tail_number, a.model
                """).param(tail)
                .query((rs, n) -> new AircraftSummary(rs.getString(1), rs.getString(2), rs.getLong(3), rs.getLong(4),
                        rs.getObject(5, OffsetDateTime.class).toInstant()))
                .optional().orElseThrow(() -> notFound("aircraft " + tail));
    }

    @Transactional
    FlightDto create(NewFlight in) {
        long plane = id("select id from aircraft where tail_number = ?", in.tailNumber());
        long from = id("select id from airport where icao = ?", in.origin());
        long to = id("select id from airport where icao = ?", in.destination());
        long id = jdbc.sql("""
                insert into flight (id, callsign, status, aircraft_id, origin_id, destination_id, departure, arrival, passengers)
                values (nextval('flight_seq'), ?, 'SCHEDULED', ?, ?, ?, ?, ?, ?) returning id
                """).params(in.callsign(), plane, from, to, utc(in.departure()), utc(in.arrival()), in.passengers())
                .query(Long.class).single();
        return get(id);
    }

    @Transactional
    FlightDto updateStatus(long id, FlightStatus status) {
        jdbc.sql("update flight set status = ?, version = version + 1 where id = ?").params(status.name(), id).update();
        return get(id);
    }

    private long id(String sql, String key) {
        return jdbc.sql(sql).param(key).query(Long.class).optional().orElseThrow(() -> notFound(key));
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    private static FlightDto row(ResultSet rs, int n) throws SQLException {
        return new FlightDto(rs.getLong("id"), rs.getString("callsign"), FlightStatus.valueOf(rs.getString("status")),
                rs.getString("tail_number"), rs.getString("model"),
                new FlightDto.AirportDto(rs.getString("o_icao"), rs.getString("o_name"), rs.getDouble("o_lat"), rs.getDouble("o_lon")),
                new FlightDto.AirportDto(rs.getString("d_icao"), rs.getString("d_name"), rs.getDouble("d_lat"), rs.getDouble("d_lon")),
                rs.getObject("departure", OffsetDateTime.class).toInstant(),
                rs.getObject("arrival", OffsetDateTime.class).toInstant(), rs.getInt("passengers"));
    }

    private static ResponseStatusException notFound(String what) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, what + " not found");
    }
}
