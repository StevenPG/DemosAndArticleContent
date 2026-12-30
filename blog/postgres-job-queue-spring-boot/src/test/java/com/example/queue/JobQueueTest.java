package com.example.queue;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.queue.jobs.Job;
import com.example.queue.jobs.JobRepository;
import com.example.queue.jobs.JobWorkers;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/** What the hand-written queue promises. Needs the containers from compose.yaml. */
@SpringBootTest
class JobQueueTest {

    private static final Duration LEASE = Duration.ofSeconds(30);

    @Autowired JobRepository jobs;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void emptyQueue() {
        jdbc.execute("TRUNCATE job, job_dead");
    }

    @Test
    void sixteenWorkersNeverClaimTheSameJobTwice() throws Exception {
        jobs.enqueueAll(IntStream.range(0, 5_000).mapToObj(i -> "{\"n\": " + i + "}").toList());
        Map<Long, Integer> claims = new ConcurrentHashMap<>();
        try (var pool = Executors.newFixedThreadPool(16)) {
            List<Future<?>> all = IntStream.range(0, 16).<Future<?>>mapToObj(i -> pool.submit(() -> {
                List<Job> batch;
                while (!(batch = jobs.claim(7, LEASE)).isEmpty()) {
                    assertThat(batch).hasSizeLessThanOrEqualTo(7);
                    batch.forEach(j -> claims.merge(j.id(), 1, Integer::sum));
                }
            })).toList();
            for (var f : all) {
                f.get();
            }
        }
        assertThat(claims).hasSize(5_000);
        assertThat(claims.values()).containsOnly(1);
    }

    @Test
    void failedJobIsRetriedAndThenDeadLettered() throws Exception {
        long id = jobs.enqueue("{\"n\": 1}");
        jdbc.update("UPDATE job SET max_attempts = 3");
        List<Integer> attempts = new java.util.concurrent.CopyOnWriteArrayList<>();
        var settings = new JobWorkers.Settings(2, 1, LEASE, Duration.ofMillis(20), Duration.ofMillis(50));
        try (var workers = new JobWorkers(jobs, job -> {
            attempts.add(job.attempts());
            throw new IllegalStateException("mail server said no");
        }, settings, null)) {
            await(() -> count("job_dead") == 1);
        }
        assertThat(attempts).containsExactly(1, 2, 3);
        assertThat(count("job")).isZero();
        assertThat(jdbc.queryForMap("SELECT id, attempts, last_error FROM job_dead"))
                .containsEntry("id", id)
                .containsEntry("attempts", 3)
                .containsEntry("last_error", "java.lang.IllegalStateException: mail server said no");
    }

    @Test
    void expiredLeaseMakesTheJobClaimableAndLocksOutTheOldWorker() throws Exception {
        jobs.enqueue("{\"n\": 1}");
        Job stalled = jobs.claim(1, Duration.ofMillis(200)).getFirst();
        assertThat(jobs.claim(1, LEASE)).isEmpty();
        Thread.sleep(300);

        Job second = jobs.claim(1, LEASE).getFirst();
        assertThat(second.id()).isEqualTo(stalled.id());
        assertThat(second.attempts()).isEqualTo(2);

        // The first worker wakes up. It must not delete, extend or reschedule the job it no longer owns.
        assertThat(jobs.complete(stalled)).isFalse();
        assertThat(jobs.completeAll(List.of(stalled))).isZero();
        assertThat(jobs.extendLease(stalled, LEASE)).isFalse();
        jobs.fail(stalled, "late", Duration.ZERO);
        assertThat(jobs.claim(1, LEASE)).isEmpty();

        assertThat(jobs.complete(second)).isTrue();
        assertThat(count("job")).isZero();
    }

    @Test
    void jobThatKillsItsWorkerEveryTimeEndsUpDead() throws Exception {
        jobs.enqueue("{\"n\": 1}");
        jdbc.update("UPDATE job SET max_attempts = 2");
        for (int i = 0; i < 2; i++) {
            assertThat(jobs.claim(1, Duration.ofMillis(50))).hasSize(1); // and then the process dies
            Thread.sleep(100);
        }
        assertThat(jobs.claim(1, LEASE)).isEmpty();
        assertThat(jobs.buryAbandoned()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT last_error FROM job_dead", String.class))
                .isEqualTo("worker died on the last attempt");
    }

    private long count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class);
    }

    private static void await(java.util.function.BooleanSupplier condition) throws InterruptedException {
        for (int i = 0; i < 200 && !condition.getAsBoolean(); i++) {
            Thread.sleep(50);
        }
        assertThat(condition.getAsBoolean()).isTrue();
    }
}
