package com.stevenpg.plain;

import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.catalina.startup.Tomcat;
import tools.jackson.databind.json.JsonMapper;

/**
 * The same API with no Spring at all: Tomcat, Hikari and Jackson created with {@code new} and
 * called directly. This is the floor for "instantiate everything yourself", not a recommendation.
 */
public class PlainFlightOps extends HttpServlet {

    enum Status { SCHEDULED, BOARDING, AIRBORNE, LANDED, CANCELLED }

    record AirportDto(String icao, String name, double lat, double lon) {
    }

    record FlightDto(long id, String callsign, Status status, String tailNumber, String model, AirportDto origin,
            AirportDto destination, Instant departure, Instant arrival, int passengers) {
    }

    record Summary(String tailNumber, String model, long flights, long passengers, Instant lastArrival) {
    }

    record NewFlight(String callsign, String tailNumber, String origin, String destination, Instant departure,
            Instant arrival, int passengers) {
    }

    record StatusChange(Status status) {
    }

    private static final Pattern CALLSIGN = Pattern.compile("[A-Z]{3}[0-9]{1,4}");
    private static final String SELECT = """
            select f.id, f.callsign, f.status, a.tail_number, a.model, o.icao, o.name, o.lat, o.lon,
                   d.icao, d.name, d.lat, d.lon, f.departure, f.arrival, f.passengers
            from flight f join aircraft a on a.id = f.aircraft_id
                 join airport o on o.id = f.origin_id join airport d on d.id = f.destination_id
            """;

    private final HikariDataSource db;
    private final JsonMapper json = new JsonMapper();

    PlainFlightOps(HikariDataSource db) {
        this.db = db;
    }

    public static void main(String[] args) throws Exception {
        long start = System.nanoTime();
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl("jdbc:postgresql://" + env("DB_HOST", "db") + ":5432/flightops");
        config.setUsername("flightops");
        config.setPassword(env("DB_PASSWORD", "flightops"));

        Tomcat tomcat = new Tomcat();
        tomcat.setBaseDir(System.getProperty("java.io.tmpdir"));
        tomcat.setPort(8080);
        var context = tomcat.addContext("", null);
        Tomcat.addServlet(context, "api", new PlainFlightOps(new HikariDataSource(config)));
        context.addServletMappingDecoded("/api/*", "api");
        tomcat.getConnector();
        tomcat.start();
        System.out.printf("Started in %.3f seconds%n", (System.nanoTime() - start) / 1e9);
        tomcat.getServer().await();
    }

    @Override
    protected void service(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] path = req.getPathInfo().split("/");     // "", "flights", "{id}", ...
        try (Connection c = db.getConnection()) {
            Object body = switch (req.getMethod() + " " + path[1] + " " + path.length) {
                case "GET flights 3" -> one(c, Long.parseLong(path[2]));
                case "GET flights 2" -> list(c, SELECT + "where f.status = ? and f.id > ? order by f.id limit ?",
                        Status.valueOf(req.getParameter("status")).name(), Long.parseLong(req.getParameter("after")),
                        Math.min(Integer.parseInt(req.getParameter("size")), 100));
                case "GET aircraft 4" -> summary(c, path[2]);
                case "POST flights 2" -> create(c, json.readValue(req.getInputStream(), NewFlight.class));
                case "PATCH flights 4" -> update(c, Long.parseLong(path[2]),
                        json.readValue(req.getInputStream(), StatusChange.class).status());
                default -> null;
            };
            resp.setStatus(body == null ? 404 : req.getMethod().equals("POST") ? 201 : 200);
            resp.setContentType("application/json");
            if (body != null) {
                resp.getOutputStream().write(json.writeValueAsBytes(body));
            }
        } catch (IllegalArgumentException e) {
            resp.setStatus(400);
        } catch (SQLException e) {
            resp.setStatus(500);
        }
    }

    private static FlightDto one(Connection c, long id) throws SQLException {
        List<FlightDto> found = list(c, SELECT + "where f.id = ?", id);
        return found.isEmpty() ? null : found.getFirst();
    }

    private static List<FlightDto> list(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = bind(c, sql, params); ResultSet rs = ps.executeQuery()) {
            List<FlightDto> out = new ArrayList<>();
            while (rs.next()) {
                out.add(new FlightDto(rs.getLong(1), rs.getString(2), Status.valueOf(rs.getString(3)), rs.getString(4),
                        rs.getString(5), new AirportDto(rs.getString(6), rs.getString(7), rs.getDouble(8), rs.getDouble(9)),
                        new AirportDto(rs.getString(10), rs.getString(11), rs.getDouble(12), rs.getDouble(13)),
                        instant(rs, 14), instant(rs, 15), rs.getInt(16)));
            }
            return out;
        }
    }

    private static Summary summary(Connection c, String tail) throws SQLException {
        try (PreparedStatement ps = bind(c, """
                select a.tail_number, a.model, count(f.id), coalesce(sum(f.passengers), 0), max(f.arrival)
                from flight f join aircraft a on a.id = f.aircraft_id
                where a.tail_number = ? group by a.tail_number, a.model
                """, tail); ResultSet rs = ps.executeQuery()) {
            return rs.next()
                    ? new Summary(rs.getString(1), rs.getString(2), rs.getLong(3), rs.getLong(4), instant(rs, 5))
                    : null;
        }
    }

    private static FlightDto create(Connection c, NewFlight in) throws SQLException {
        Instant now = Instant.now();
        if (in.callsign() == null || !CALLSIGN.matcher(in.callsign()).matches() || in.passengers() < 0
                || !in.departure().isAfter(now) || !in.arrival().isAfter(now)) {
            throw new IllegalArgumentException();
        }
        long id = id(c, """
                insert into flight (id, callsign, status, aircraft_id, origin_id, destination_id, departure, arrival, passengers)
                values (nextval('flight_seq'), ?, 'SCHEDULED', ?, ?, ?, ?, ?, ?) returning id
                """, in.callsign(), id(c, "select id from aircraft where tail_number = ?", in.tailNumber()),
                id(c, "select id from airport where icao = ?", in.origin()),
                id(c, "select id from airport where icao = ?", in.destination()),
                in.departure().atOffset(ZoneOffset.UTC), in.arrival().atOffset(ZoneOffset.UTC), in.passengers());
        return one(c, id);
    }

    private static FlightDto update(Connection c, long id, Status status) throws SQLException {
        try (PreparedStatement ps = bind(c, "update flight set status = ?, version = version + 1 where id = ?",
                status.name(), id)) {
            ps.executeUpdate();
        }
        return one(c, id);
    }

    private static long id(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = bind(c, sql, params); ResultSet rs = ps.executeQuery()) {
            if (!rs.next()) {
                throw new IllegalArgumentException();
            }
            return rs.getLong(1);
        }
    }

    private static PreparedStatement bind(Connection c, String sql, Object... params) throws SQLException {
        PreparedStatement ps = c.prepareStatement(sql);
        for (int i = 0; i < params.length; i++) {
            ps.setObject(i + 1, params[i]);
        }
        return ps;
    }

    private static Instant instant(ResultSet rs, int column) throws SQLException {
        return rs.getObject(column, OffsetDateTime.class).toInstant();
    }

    private static String env(String name, String fallback) {
        return System.getenv().getOrDefault(name, fallback);
    }
}
