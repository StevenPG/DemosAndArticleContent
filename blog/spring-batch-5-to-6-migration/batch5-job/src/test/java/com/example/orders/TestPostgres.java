package com.example.orders;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.DataSource;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.springframework.jdbc.core.JdbcTemplate;

/** One real PostgreSQL server for the test JVM, and a new database for each caller. */
final class TestPostgres {

    private static final AtomicInteger COUNTER = new AtomicInteger();

    private static final EmbeddedPostgres SERVER = start();

    static String newDatabase() {
        String name = "test_" + COUNTER.incrementAndGet();
        new JdbcTemplate(SERVER.getPostgresDatabase()).execute("CREATE DATABASE " + name);
        return name;
    }

    static DataSource dataSource(String name) {
        return SERVER.getDatabase("postgres", name);
    }

    static String url(String name) {
        return SERVER.getJdbcUrl("postgres", name);
    }

    private static EmbeddedPostgres start() {
        try {
            return EmbeddedPostgres.builder().start();
        }
        catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private TestPostgres() {
    }
}
