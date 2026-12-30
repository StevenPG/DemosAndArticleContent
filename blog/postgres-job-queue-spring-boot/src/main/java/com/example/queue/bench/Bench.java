package com.example.queue.bench;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** java -jar app.jar --bench=enqueue|drain|slow-jobs|latency|sustained|crash. Appends CSV rows to --out. */
@Component
@ConditionalOnProperty("bench")
class Bench implements ApplicationRunner {

    private final DataSource dataSource;
    private final JdbcTemplate jdbc;
    private final String[] db;
    private final String kafka;
    private final Map<String, String> options = new java.util.HashMap<>();
    private final Map<String, HikariDataSource> pools = new java.util.HashMap<>();
    private PrintStream out;

    Bench(DataSource dataSource,
            @Value("${spring.datasource.url}") String url,
            @Value("${spring.datasource.username}") String user,
            @Value("${spring.datasource.password}") String password,
            @Value("${spring.kafka.bootstrap-servers}") String kafka) {
        this.dataSource = dataSource;
        this.jdbc = new JdbcTemplate(dataSource);
        this.db = new String[] {url, user, password};
        this.kafka = kafka;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        args.getOptionNames().forEach(n -> options.put(n, args.getOptionValues(n).isEmpty()
                ? "" : args.getOptionValues(n).getFirst()));
        Path file = Path.of(options.getOrDefault("out", "results/raw-" + options.get("bench") + ".csv"));
        out = new PrintStream(Files.newOutputStream(file, java.nio.file.StandardOpenOption.CREATE,
                java.nio.file.StandardOpenOption.APPEND), true);
        int reps = number("reps", 3);
        switch (options.get("bench")) {
            case "enqueue" -> enqueue(reps);
            case "drain" -> drain(reps);
            case "slow-jobs" -> slowJobs(reps);
            case "latency" -> latency(reps);
            case "sustained" -> sustained();
            case "crash" -> crash();
            default -> throw new IllegalArgumentException(options.get("bench"));
        }
        System.exit(0);
    }

    private Contender contender(String name) {
        Duration lease = Duration.ofSeconds(number("lease", 60));
        return switch (name) {
            case "handwritten" -> new PostgresContenders.HandWritten(jdbc, 1, lease, null, false);
            case "handwritten-limit-param" ->
                    new PostgresContenders.HandWritten(jdbc, 1, lease, null, true);
            case "handwritten-batch50" -> new PostgresContenders.HandWritten(jdbc, 50, lease, null, false);
            case "handwritten-notify" -> new PostgresContenders.HandWritten(jdbc, 1, lease, db, false);
            case "handwritten-async-commit" -> new PostgresContenders.HandWritten(
                    new JdbcTemplate(pool("synchronous_commit=off")), 1, lease, null, false);
            // Not a real disk: the server waits 1 ms before each WAL flush, about what a network disk costs.
            case "handwritten-slow-disk" -> new PostgresContenders.HandWritten(
                    new JdbcTemplate(pool("commit_delay=1000 -c commit_siblings=0")), 1, lease, null, false);
            case "pgmq" -> new PostgresContenders.Pgmq(jdbc, 1, lease);
            case "pgmq-batch50" -> new PostgresContenders.Pgmq(jdbc, 50, lease);
            case "db-scheduler" -> new PostgresContenders.DbScheduler(dataSource);
            case "kafka" -> new KafkaContender(kafka, KafkaContender.Mode.GROUP_COMMIT_PER_BATCH, false, KafkaContender.DEFAULT_LINGER);
            case "kafka-linger0" ->
                    new KafkaContender(kafka, KafkaContender.Mode.GROUP_COMMIT_PER_BATCH, false, 0);
            case "kafka-commit-per-record" ->
                    new KafkaContender(kafka, KafkaContender.Mode.GROUP_COMMIT_PER_RECORD, false, KafkaContender.DEFAULT_LINGER);
            case "kafka-share-group" -> new KafkaContender(kafka, KafkaContender.Mode.SHARE_GROUP, false, KafkaContender.DEFAULT_LINGER);
            case "kafka-fsync" -> new KafkaContender(kafka, KafkaContender.Mode.GROUP_COMMIT_PER_BATCH, true, KafkaContender.DEFAULT_LINGER);
            default -> throw new IllegalArgumentException(name);
        };
    }

    private HikariDataSource pool(String setting) {
        return pools.computeIfAbsent(setting, this::newPool);
    }

    private HikariDataSource newPool(String setting) {
        var config = new HikariConfig();
        config.setJdbcUrl(db[0]);
        config.setUsername(db[1]);
        config.setPassword(db[2]);
        config.setMaximumPoolSize(20);
        config.addDataSourceProperty("options", "-c " + setting);
        return new HikariDataSource(config);
    }

    private int number(String name, int fallback) {
        return Integer.parseInt(options.getOrDefault(name, "" + fallback));
    }

    private List<String> contenders(String... defaults) {
        String only = options.get("only");
        return only == null ? List.of(defaults) : List.of(only.split(","));
    }

    /** About 200 bytes. n identifies the job, t is when it was due to be sent (System.nanoTime). */
    static String payload(long n, long t) {
        return "{\"n\": %d, \"t\": %d, \"type\": \"send-confirmation\", \"customer\": \"customer-%d@example.com\", \"note\": \"%s\"}"
                .formatted(n, t, n % 1000, "x".repeat(70));
    }

    private static long field(String payload, String name) {
        int i = payload.indexOf("\"" + name + "\":") + name.length() + 3;
        while (payload.charAt(i) == ' ') {
            i++;
        }
        int end = i;
        while (Character.isDigit(payload.charAt(end)) || payload.charAt(end) == '-') {
            end++;
        }
        return Long.parseLong(payload, i, end, 10);
    }

    private void row(Object... values) {
        String line = String.join(",", Arrays.stream(values).map(String::valueOf).toList());
        out.println(line);
        System.out.println(line);
    }

    private static List<String> batchOf(long from, int size) {
        List<String> batch = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            batch.add(payload(from + i, 0));
        }
        return batch;
    }

    // ---------------------------------------------------------------- enqueue

    private void enqueue(int reps) throws Exception {
        for (int rep = 0; rep <= reps; rep++) { // rep 0 warms up the JVM and is not recorded
            for (String name : contenders("handwritten", "handwritten-async-commit", "handwritten-slow-disk", "pgmq",
                    "db-scheduler", "kafka", "kafka-linger0", "kafka-fsync")) {
                Contender c = contender(name);
                for (int[] shape : new int[][] {{1, 1}, {16, 1}, {4, 100}}) {
                    double rate = enqueueRate(c, shape[0], shape[1], rep == 0 ? 2 : 5);
                    if (rep > 0) {
                        row(name, shape[0], shape[1], rep, Math.round(rate));
                    }
                }
            }
        }
    }

    private double enqueueRate(Contender c, int threads, int batch, int seconds) throws Exception {
        c.reset();
        AtomicLong count = new AtomicLong();
        var producers = Threads.loop(threads, () -> {
            if (batch == 1) {
                c.enqueue(payload(count.get(), 0));
            } else {
                c.enqueueAll(batchOf(count.get(), batch));
            }
            count.addAndGet(batch);
        });
        Thread.sleep(1_000);
        long start = System.nanoTime();
        long before = count.get();
        Thread.sleep(seconds * 1_000L);
        double rate = (count.get() - before) / ((System.nanoTime() - start) / 1e9);
        producers.close();
        return rate;
    }

    // ---------------------------------------------------------------- drain

    private void drain(int reps) throws Exception {
        for (int rep = 0; rep <= reps; rep++) {
            for (String name : contenders("handwritten", "handwritten-limit-param", "pgmq", "db-scheduler", "kafka-commit-per-record",
                    "handwritten-slow-disk", "handwritten-batch50", "pgmq-batch50", "kafka", "kafka-share-group")) {
                for (int workers : new int[] {1, 4, 16}) {
                    int jobs = switch (name) {
                        case "kafka" -> 3_000_000;
                        case "kafka-share-group" -> 1_000_000;
                        case "handwritten-batch50", "pgmq-batch50" -> workers == 1 ? 150_000 : 300_000;
                        default -> workers == 1 ? 15_000 : 50_000;
                    };
                    double rate = drainRate(contender(name), workers, rep == 0 ? jobs / 5 : jobs, 0);
                    if (rep > 0) {
                        row(name, workers, jobs, rep, Math.round(rate));
                    }
                }
            }
        }
    }

    private void slowJobs(int reps) throws Exception {
        for (int rep = 1; rep <= reps; rep++) {
            for (String name : contenders(
                    "handwritten", "pgmq", "db-scheduler", "kafka", "kafka-share-group")) {
                for (int workers : new int[] {1, 4, 16, 64}) {
                    double rate = drainRate(contender(name), workers, workers * 600, 10);
                    row(name, workers, workers * 600, rep, Math.round(rate));
                }
            }
        }
    }

    /**
     * Loads the queue, then starts the workers. The rate covers the stretch from 10% to 90% of the jobs, which leaves
     * out start-up, consumer group joins and the tail.
     */
    private double drainRate(Contender c, int workers, int jobs, int jobMillis) throws Exception {
        c.reset();
        for (int i = 0; i < jobs; i += 1_000) {
            c.enqueueAll(batchOf(i, Math.min(1_000, jobs - i)));
        }
        if (c.table() != null) {
            jdbc.execute("VACUUM ANALYZE " + c.table());
            jdbc.execute("CHECKPOINT");
        }
        BitSet seen = new BitSet(jobs);
        AtomicInteger duplicates = new AtomicInteger();
        AtomicInteger done = new AtomicInteger();
        AtomicLong t10 = new AtomicLong();
        AtomicLong t90 = new AtomicLong();
        CountDownLatch finished = new CountDownLatch(1);
        var workersHandle = c.startWorkers(workers, p -> {
            if (jobMillis > 0) {
                LockSupport.parkNanos(jobMillis * 1_000_000L);
            }
            int n = (int) field(p, "n");
            synchronized (seen) {
                if (seen.get(n)) {
                    duplicates.incrementAndGet();
                    return;
                }
                seen.set(n);
            }
            int d = done.incrementAndGet();
            if (d == jobs / 10) {
                t10.set(System.nanoTime());
            } else if (d == jobs - jobs / 10) {
                t90.set(System.nanoTime());
            } else if (d == jobs) {
                finished.countDown();
            }
        });
        boolean ok = finished.await(180, TimeUnit.SECONDS);
        workersHandle.close();
        if (!ok || duplicates.get() > 0) {
            row("# PROBLEM", c, "done=" + done, "of=" + jobs, "duplicates=" + duplicates);
        }
        if (c.table() != null) {
            Long left = jdbc.queryForObject("SELECT count(*) FROM " + c.table(), Long.class);
            if (left != 0) {
                row("# PROBLEM", c, "rows left", left);
            }
        }
        return (jobs - 2 * (jobs / 10)) / ((t90.get() - t10.get()) / 1e9);
    }

    // ---------------------------------------------------------------- latency

    private void latency(int reps) throws Exception {
        int workers = 8;
        for (int rep = 0; rep <= reps; rep++) {
            for (String name : contenders("handwritten", "handwritten-notify", "pgmq", "db-scheduler", "kafka",
                    "kafka-share-group")) {
                for (int rate : new int[] {10, 200, 1_000}) {
                    if (rep == 0 && rate != 1_000) {
                        continue;
                    }
                    Contender c = contender(name);
                    c.reset();
                    var samples = new ConcurrentLinkedQueue<Long>();
                    var handle = c.startWorkers(workers, p -> samples.add(System.nanoTime() - field(p, "t")));
                    produce(c, rate, 10); // lets consumer groups join and rebalance
                    for (int i = 0; i < 100 && samples.size() < rate * 10; i++) {
                        Thread.sleep(100);
                    }
                    samples.clear();
                    produce(c, rate, rep == 0 ? 5 : 15);
                    Thread.sleep(1_000);
                    handle.close();
                    if (rep > 0) {
                        long[] s = samples.stream().mapToLong(Long::longValue).sorted().toArray();
                        row(name, rate, workers, rep, s.length, ms(s, 0.50), ms(s, 0.95), ms(s, 0.99));
                    }
                }
            }
        }
    }

    private static String ms(long[] sorted, double q) {
        return sorted.length == 0 ? "" : "%.2f".formatted(sorted[(int) Math.min(sorted.length - 1, q * sorted.length)] / 1e6);
    }

    /** Open loop: jobs are due at a fixed rate, and latency counts from when a job was due, not when it was sent. */
    private void produce(Contender c, int perSecond, int seconds) throws Exception {
        long start = System.nanoTime();
        AtomicInteger next = new AtomicInteger();
        int total = perSecond * seconds;
        try (var pool = Executors.newFixedThreadPool(16)) {
            for (int i = 0; i < 16; i++) {
                pool.submit(() -> {
                    int n;
                    while ((n = next.getAndIncrement()) < total) {
                        long due = start + n * 1_000_000_000L / perSecond;
                        long wait;
                        while ((wait = due - System.nanoTime()) > 0) {
                            LockSupport.parkNanos(wait);
                        }
                        c.enqueue(payload(n, due));
                    }
                    return null;
                });
            }
        }
    }

    // ---------------------------------------------------------------- sustained load and bloat

    /**
     * A steady producer and 8 workers for --seconds. With --hold=a-b, another session holds a snapshot open from
     * second a to second b, the way a slow report or an abandoned transaction does.
     */
    private void sustained() throws Exception {
        String name = options.get("only");
        String label = options.getOrDefault("label", name);
        int rep = number("rep", 1);
        int rate = number("rate", 500);
        int seconds = number("seconds", 240);
        Contender c = contender(name);
        c.reset();
        if (c.table() != null) {
            jdbc.execute("ALTER TABLE " + c.table() + " RESET (autovacuum_vacuum_scale_factor, "
                    + "autovacuum_vacuum_threshold, autovacuum_vacuum_cost_delay)");
            if (options.containsKey("tuned")) {
                jdbc.execute("ALTER TABLE " + c.table() + " SET (autovacuum_vacuum_scale_factor = 0, "
                        + "autovacuum_vacuum_threshold = 1000, autovacuum_vacuum_cost_delay = 0)");
            }
        }
        var samples = new ConcurrentLinkedQueue<Long>();
        AtomicLong handled = new AtomicLong();
        var handle = c.startWorkers(8, p -> {
            handled.incrementAndGet();
            samples.add(System.nanoTime() - field(p, "t"));
        });
        var producer = Thread.ofPlatform().start(() -> {
            try {
                produce(c, rate, seconds);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        String[] hold = options.getOrDefault("hold", "-1--1").split("-(?=\\d)", 2);
        int from = options.containsKey("hold") ? Integer.parseInt(hold[0]) : -1;
        int to = options.containsKey("hold") ? Integer.parseInt(hold[1]) : -1;
        Connection holder = null;
        long start = System.nanoTime();
        try (Connection monitor = DriverManager.getConnection(db[0], db[1], db[2])) {
            for (int t = 5; t <= seconds; t += 5) {
                if (t - 5 == from) {
                    holder = DriverManager.getConnection(db[0], db[1], db[2]);
                    holder.setAutoCommit(false);
                    holder.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
                    // Never touches the queue table. A snapshot is enough.
                    holder.createStatement().execute("SELECT count(*) FROM orders");
                }
                if (t - 5 == to && holder != null) {
                    holder.rollback();
                    holder.close();
                }
                TimeUnit.NANOSECONDS.sleep(start + t * 1_000_000_000L - System.nanoTime());
                long[] s = drainSamples(samples);
                String table;
                if (c.table() != null) {
                    try (var rs = monitor.createStatement().executeQuery("""
                            SELECT n_dead_tup, pg_table_size(relid), pg_indexes_size(relid), autovacuum_count
                            FROM pg_stat_user_tables WHERE relid = '%s'::regclass""".formatted(c.table()))) {
                        rs.next();
                        table = rs.getLong(1) + "," + rs.getLong(2) + "," + rs.getLong(3) + "," + rs.getLong(4);
                    }
                } else {
                    table = "," + ((KafkaContender) c).bytesOnDisk() + ",0,0";
                }
                row(label, rep, rate, t, s.length, ms(s, 0.5), ms(s, 0.99), rate * (long) t - handled.get(), table);
            }
        }
        producer.join();
        handle.close();
    }

    private static long[] drainSamples(ConcurrentLinkedQueue<Long> samples) {
        List<Long> taken = new ArrayList<>();
        Long s;
        while ((s = samples.poll()) != null) {
            taken.add(s);
        }
        return taken.stream().mapToLong(Long::longValue).sorted().toArray();
    }

    // ---------------------------------------------------------------- crash

    /** --role=victim enqueues one job, takes it and hangs. --role=rescuer waits for the job to come back. */
    private void crash() throws Exception {
        String name = options.get("only");
        Contender c = contender(name);
        boolean victim = "victim".equals(options.get("role"));
        if (victim) {
            c.reset();
            if (c instanceof KafkaContender k) {
                Files.writeString(Path.of(options.get("topic-file")), k.topic());
            }
        } else if (c instanceof KafkaContender k) {
            k.useTopic(Files.readString(Path.of(options.get("topic-file"))));
        }
        CountDownLatch rescued = new CountDownLatch(1);
        c.startWorkers(1, p -> {
            System.out.println("HANDLING " + System.currentTimeMillis());
            while (victim) {
                LockSupport.park();
            }
            rescued.countDown();
        });
        System.out.println("STARTED");
        if (victim) {
            Thread.sleep(name.startsWith("kafka") ? 6_000 : 500);
            c.enqueue(payload(1, 0));
        }
        rescued.await();
        Thread.sleep(500);
        // halt, not exit: a clean shutdown is not what is being measured
        Runtime.getRuntime().halt(0);
    }
}
