package com.example.queue.bench;

import com.example.queue.jobs.Job;
import com.example.queue.jobs.JobRepository;
import com.example.queue.jobs.JobSignal;
import com.example.queue.jobs.JobWorkers;
import com.example.queue.pgmq.PgmqClient;
import com.github.kagkarlsson.scheduler.Scheduler;
import com.github.kagkarlsson.scheduler.SchedulerClient;
import com.github.kagkarlsson.scheduler.serializer.Serializer;
import com.github.kagkarlsson.scheduler.task.TaskInstance;
import com.github.kagkarlsson.scheduler.task.helper.OneTimeTask;
import com.github.kagkarlsson.scheduler.task.helper.Tasks;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

final class PostgresContenders {

    private PostgresContenders() {}

    private static void empty(JdbcTemplate jdbc, String table) {
        jdbc.execute("TRUNCATE " + table);
        jdbc.execute("CHECKPOINT");
    }

    /** The SKIP LOCKED queue from the article. */
    record HandWritten(JdbcTemplate jdbc, int batch, Duration lease, String[] listenOn, boolean limitAsParameter)
            implements Contender {

        private JobRepository jobs() {
            return limitAsParameter ? new LimitAsParameter(jdbc) : new JobRepository(jdbc);
        }

        @Override
        public void reset() {
            empty(jdbc, "job");
        }

        @Override
        public void enqueue(String payload) {
            if (listenOn == null) {
                jobs().enqueue(payload);
            } else {
                // One statement, so the notification costs no extra round trip.
                jdbc.query("WITH j AS (INSERT INTO job (payload) VALUES (?::jsonb)) SELECT pg_notify('job', '')",
                        rs -> {}, payload);
            }
        }

        @Override
        public void enqueueAll(List<String> payloads) {
            jobs().enqueueAll(payloads);
        }

        @Override
        public AutoCloseable startWorkers(int workers, Consumer<String> handler) {
            var settings = new JobWorkers.Settings(
                    workers, batch, lease, Duration.ofMillis(100), Duration.ofSeconds(1));
            var signal = listenOn == null ? null : new JobSignal(listenOn[0], listenOn[1], listenOn[2]);
            var running = new JobWorkers(jobs(), job -> handler.accept(job.payload()), settings, signal);
            return () -> {
                running.close();
                if (signal != null) {
                    signal.close();
                }
            };
        }

        @Override
        public String table() {
            return "job";
        }
    }

    /** The same claim with LIMIT ? instead of LIMIT 1, to show what re-planning costs. */
    static final class LimitAsParameter extends JobRepository {

        private final JdbcTemplate jdbc;

        LimitAsParameter(JdbcTemplate jdbc) {
            super(jdbc);
            this.jdbc = jdbc;
        }

        @Override
        public List<Job> claim(int batch, Duration lease) {
            return jdbc.query(CLAIM.replace("LIMIT %d", "LIMIT ?"),
                    (rs, i) -> new Job(rs.getLong(1), rs.getString(2), rs.getInt(3), rs.getInt(4)),
                    batch, lease.toMillis());
        }
    }

    /** pgmq with the same loop: read, run, delete, and a 50-150 ms pause when the queue is empty. */
    record Pgmq(JdbcTemplate jdbc, int batch, Duration visibility) implements Contender {

        @Override
        public void reset() {
            empty(jdbc, "pgmq.q_jobs");
        }

        @Override
        public void enqueue(String payload) {
            new PgmqClient(jdbc).send("jobs", payload);
        }

        @Override
        public void enqueueAll(List<String> payloads) {
            new PgmqClient(jdbc).sendBatch("jobs", payloads);
        }

        @Override
        public AutoCloseable startWorkers(int workers, Consumer<String> handler) {
            var client = new PgmqClient(jdbc);
            return Threads.loop(workers, () -> {
                var messages = client.read("jobs", visibility, batch);
                if (messages.isEmpty()) {
                    Thread.sleep(ThreadLocalRandom.current().nextLong(50, 151));
                    return;
                }
                messages.forEach(m -> handler.accept(m.payload()));
                client.delete("jobs", messages.stream().map(PgmqClient.Message::id).toList());
            });
        }

        @Override
        public String table() {
            return "pgmq.q_jobs";
        }
    }

    /** db-scheduler, polling with lock-and-fetch (SKIP LOCKED) and the limits from its own performance docs. */
    static final class DbScheduler implements Contender {

        /** The payload is already JSON text, so store it as is and skip Java serialization. */
        private static final Serializer TEXT = new Serializer() {
            @Override
            public byte[] serialize(Object data) {
                return data == null ? null : data.toString().getBytes(StandardCharsets.UTF_8);
            }

            @Override
            public <T> T deserialize(Class<T> type, byte[] data) {
                return data == null ? null : type.cast(new String(data, StandardCharsets.UTF_8));
            }
        };

        private final DataSource dataSource;
        private final JdbcTemplate jdbc;
        private final OneTimeTask<String> definition = task(p -> {});
        private final SchedulerClient client;

        DbScheduler(DataSource dataSource) {
            this.dataSource = dataSource;
            this.jdbc = new JdbcTemplate(dataSource);
            this.client = SchedulerClient.Builder.create(dataSource, definition).serializer(TEXT).build();
        }

        private static OneTimeTask<String> task(Consumer<String> handler) {
            return Tasks.oneTime("job", String.class).execute((instance, context) -> handler.accept(instance.getData()));
        }

        @Override
        public void reset() {
            empty(jdbc, "scheduled_tasks");
        }

        @Override
        public void enqueue(String payload) {
            client.scheduleIfNotExists(definition.instance(UUID.randomUUID().toString(), payload), Instant.now());
        }

        @Override
        public void enqueueAll(List<String> payloads) {
            List<TaskInstance<?>> instances = new ArrayList<>(payloads.size());
            for (String p : payloads) {
                instances.add(definition.instance(UUID.randomUUID().toString(), p));
            }
            client.scheduleBatch(instances, Instant.now());
        }

        @Override
        public AutoCloseable startWorkers(int workers, Consumer<String> handler) {
            Scheduler scheduler = Scheduler.create(dataSource, task(handler))
                    .serializer(TEXT)
                    .threads(workers)
                    .pollUsingLockAndFetch(4.0, 20.0)
                    .pollingInterval(Duration.ofMillis(100))
                    .shutdownMaxWait(Duration.ofSeconds(5))
                    .build();
            scheduler.start();
            return scheduler::stop;
        }

        @Override
        public String table() {
            return "scheduled_tasks";
        }
    }
}
