package com.example.queue.jobs;

import java.time.Duration;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** The whole queue. Every method is one statement, so every method is atomic with or without a transaction. */
@Repository
public class JobRepository {

    private final JdbcTemplate jdbc;

    public JobRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Joins the caller's transaction, if there is one. */
    public long enqueue(String payload) {
        return jdbc.queryForObject("INSERT INTO job (payload) VALUES (?::jsonb) RETURNING id", Long.class, payload);
    }

    public void enqueueAll(List<String> payloads) {
        jdbc.update("INSERT INTO job (payload) SELECT unnest(?::jsonb[])", (Object) payloads.toArray(String[]::new));
    }

    /** Wakes listening workers. Postgres delivers it when the surrounding transaction commits. */
    public void notifyWorkers() {
        jdbc.query("SELECT pg_notify('job', '')", rs -> {});
    }

    /**
     * The batch size is part of the SQL on purpose. With LIMIT ?, Postgres can't estimate the row count, rejects the
     * cached generic plan and plans the statement again on every claim.
     */
    protected static final String CLAIM = """
            WITH next AS MATERIALIZED (
                SELECT id
                FROM job
                WHERE run_at <= now() AND attempts < max_attempts
                ORDER BY run_at, id
                LIMIT %d
                FOR UPDATE SKIP LOCKED
            )
            UPDATE job
            SET run_at = now() + ? * interval '1 millisecond', attempts = job.attempts + 1
            FROM next
            WHERE job.id = next.id
            RETURNING job.id, job.payload::text, job.attempts, job.max_attempts
            """;

    public List<Job> claim(int batch, Duration lease) {
        return jdbc.query(CLAIM.formatted(batch),
                (rs, i) -> new Job(rs.getLong(1), rs.getString(2), rs.getInt(3), rs.getInt(4)),
                lease.toMillis());
    }

    /** False means the lease ran out and another worker has claimed the job since. */
    public boolean complete(Job job) {
        return jdbc.update("DELETE FROM job WHERE id = ? AND attempts = ?", job.id(), job.attempts()) == 1;
    }

    public int completeAll(List<Job> jobs) {
        return jdbc.update("""
                DELETE FROM job
                USING unnest(?::bigint[], ?::int[]) AS done (id, attempts)
                WHERE job.id = done.id AND job.attempts = done.attempts
                """,
                jobs.stream().map(Job::id).toArray(Long[]::new),
                jobs.stream().map(Job::attempts).toArray(Integer[]::new));
    }

    /** For jobs that can outlive the lease. False means it is already lost: stop working. */
    public boolean extendLease(Job job, Duration lease) {
        return jdbc.update("""
                UPDATE job SET run_at = now() + ? * interval '1 millisecond' WHERE id = ? AND attempts = ?
                """, lease.toMillis(), job.id(), job.attempts()) == 1;
    }

    public void fail(Job job, String error, Duration retryIn) {
        if (job.attempts() >= job.maxAttempts()) {
            jdbc.update("""
                    WITH dead AS (
                        DELETE FROM job WHERE id = ? AND attempts = ? RETURNING *
                    )
                    INSERT INTO job_dead (id, payload, attempts, last_error, created_at)
                    SELECT id, payload, attempts, ?, created_at FROM dead
                    """, job.id(), job.attempts(), error);
        } else {
            jdbc.update("""
                    UPDATE job SET run_at = now() + ? * interval '1 millisecond', last_error = ?
                    WHERE id = ? AND attempts = ?
                    """, retryIn.toMillis(), error, job.id(), job.attempts());
        }
    }

    /** Jobs that killed their worker on the last attempt never reach fail(). Run this on a schedule. */
    public int buryAbandoned() {
        return jdbc.update("""
                WITH dead AS (
                    DELETE FROM job
                    WHERE id IN (
                        SELECT id FROM job
                        WHERE run_at <= now() AND attempts >= max_attempts
                        FOR UPDATE SKIP LOCKED
                    )
                    RETURNING *
                )
                INSERT INTO job_dead (id, payload, attempts, last_error, created_at)
                SELECT id, payload, attempts, coalesce(last_error, 'worker died on the last attempt'), created_at
                FROM dead
                """);
    }
}
