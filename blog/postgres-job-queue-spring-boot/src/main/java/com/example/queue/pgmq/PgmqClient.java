package com.example.queue.pgmq;

import java.time.Duration;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** pgmq is SQL functions, so the "client" is a few JdbcTemplate calls. */
@Repository
public class PgmqClient {

    public record Message(long id, int readCount, String payload) {}

    private final JdbcTemplate jdbc;

    public PgmqClient(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long send(String queue, String payload) {
        return jdbc.queryForObject("SELECT pgmq.send(?, ?::jsonb)", Long.class, queue, payload);
    }

    public void sendBatch(String queue, List<String> payloads) {
        jdbc.query("SELECT pgmq.send_batch(?, ?::jsonb[])", rs -> {}, queue, payloads.toArray(String[]::new));
    }

    /** Hides the messages from other readers for the visibility timeout. */
    public List<Message> read(String queue, Duration visibility, int batch) {
        return jdbc.query("SELECT msg_id, read_ct, message::text FROM pgmq.read(?, ?, ?)",
                (rs, i) -> new Message(rs.getLong(1), rs.getInt(2), rs.getString(3)),
                queue, (int) visibility.toSeconds(), batch);
    }

    public void delete(String queue, List<Long> ids) {
        if (ids.size() == 1) {
            jdbc.query("SELECT pgmq.delete(?, ?::bigint)", rs -> {}, queue, ids.getFirst());
        } else {
            jdbc.query("SELECT pgmq.delete(?, ?::bigint[])", rs -> {}, queue, ids.toArray(Long[]::new));
        }
    }
}
