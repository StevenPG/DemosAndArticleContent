# Postgres as a Job Queue in Spring Boot, Measured Against Kafka

A job queue in one Postgres table with `FOR UPDATE SKIP LOCKED`, used from Spring Boot, with retries, dead-lettering
and crash recovery. Plus a benchmark that puts it next to [pgmq](https://github.com/pgmq/pgmq),
[db-scheduler](https://github.com/kagkarlsson/db-scheduler) and Kafka on the same machine with the same payload.

Accompanies the post
**[Do You Really Need Kafka? Postgres as a Job Queue in Spring Boot](https://stevenpg.com/posts/postgres-job-queue-spring-boot/)**.

## Versions

| What | Version | Pinned in |
| --- | --- | --- |
| Java | 21 | `build.gradle.kts` (toolchain) |
| Gradle | 9.6.0 | `gradle/wrapper/gradle-wrapper.properties` |
| Spring Boot (spring-kafka 4.2.1, kafka-clients 4.4.0, pgjdbc 42.7.15) | 4.2.1 | `build.gradle.kts` |
| db-scheduler | 17.3.0 | `build.gradle.kts` |
| Postgres + pgmq | 18.7 + 1.13.2 | `compose.yaml` |
| Kafka | 4.4.0 | `compose.yaml` |

pgmq supports Postgres 15 to 18, which is why the main runs use 18. See [Postgres 19](#postgres-19).

## Layout

```
compose.yaml                         Postgres (port 55432) and a single Kafka broker (port 59092)
src/main/resources/db/migration/     V1 is the whole hand-written queue: two tables and one index
src/main/java/.../jobs/              JobRepository (all the SQL), JobWorkers (the loop), JobSignal (LISTEN/NOTIFY)
src/main/java/.../orders/            OrderService: writes an order and enqueues its job in one transaction
src/main/java/.../pgmq/              pgmq through JdbcTemplate
src/main/java/.../bench/             the benchmark
src/test/java/                       JobQueueTest (retries, dead letters, leases), RollbackTest (all four queues)
scripts/run_all.sh                   every benchmark, one after another
scripts/crash_test.py                kill -9 in the middle of a job
scripts/held_snapshot.sh             EXPLAIN of one claim while a snapshot is held open
scripts/other_postgres.sh            the short run on another Postgres image
scripts/report.py                    raw CSV to Markdown tables
results/                             the numbers in the post: results.md, environment.txt, raw-*.csv, crash.md
```

## Run it

Needs Docker, JDK 21 and Python 3.9+. Ports 55432 and 59092 must be free.

```bash
docker compose up -d --wait
./gradlew test            # about a minute, prints what each queue keeps after a rollback
./gradlew bootJar
```

If Maven Central answers the first build with HTTP 429 (too many requests), run it again with `--max-workers=1`.

All benchmarks, three repeats, about two and a half hours. Close everything else first. This overwrites `results/`,
so pass another directory to keep the published numbers:

```bash
scripts/run_all.sh 3 my-results
cat my-results/results.md
```

Or one at a time:

```bash
JAR=build/libs/postgres-job-queue-spring-boot-0.0.1-SNAPSHOT.jar
mkdir -p my-results

# drain rate at 1, 4 and 16 workers, two contenders, one repeat
java -jar $JAR --bench=drain --only=handwritten,kafka --reps=1 --out=my-results/raw-drain.csv

# also: --bench=enqueue, --bench=slow-jobs, --bench=latency

# 1,000 jobs/s for 3 minutes, while another session holds a snapshot open from second 30 to second 105
java -jar $JAR --bench=sustained --only=handwritten --rate=1000 --seconds=180 --hold=30-105 \
  --out=my-results/raw-sustained.csv

python3 scripts/crash_test.py 1

# what one claim reads from the index before and after, with a snapshot held open
scripts/held_snapshot.sh
```

Clean up with `docker compose down -v`.

## How the benchmark works

- **Same machine for everything.** The JVM, Postgres and Kafka share the same CPUs. Contenders run one at a time and
  take turns within each repeat, so a slow minute on a shared machine doesn't hit only one of them.
- **Same payload.** About 200 bytes of JSON.
- **Durability.** Postgres defaults: `fsync=on`, `synchronous_commit=on`. Kafka: `acks=all` on one broker with no
  replicas, and no fsync per message, which is Kafka's default. `kafka-fsync` sets `flush.messages=1`.
- **Every contender starts empty.** `TRUNCATE` and `CHECKPOINT`, or a new topic with 16 partitions.
- **Enqueue.** One second of ramp-up, then five measured. Each call waits until the job is stored.
- **Drain.** Load the queue, start the workers, and time the stretch from 10% to 90% of the jobs. The handler checks
  that every job arrives exactly once and the bench checks that the table is empty at the end. A violation is written
  to the CSV as `# PROBLEM`, and `report.py` refuses to make tables from it.
- **Latency.** Jobs are due at a fixed rate, and latency counts from when a job was due to when the handler gets it.
- **Sustained.** A steady 1,000 jobs/s and 8 workers, sampled every five seconds. In the `-held` runs another session
  opens a `REPEATABLE READ` transaction, reads an unrelated table once, and then sits there.
- **Repeats.** Three recorded per number, reported as median (lowest-highest). Enqueue, drain and latency also have an
  unrecorded warm-up repeat.

What the contender names mean:

| Name | What it is |
| --- | --- |
| `handwritten` | the queue from the post, one job per claim |
| `handwritten-batch50`, `pgmq-batch50` | 50 jobs per claim, deleted in one statement |
| `handwritten-limit-param` | the same claim with `LIMIT ?` instead of a literal |
| `handwritten-notify` | idle workers are woken by `LISTEN`/`NOTIFY` |
| `handwritten-async-commit` | `synchronous_commit=off`: a crash can lose the last commits |
| `handwritten-slow-disk` | `commit_delay=1000`: Postgres waits 1 ms before each WAL flush. A simulation, not a disk |
| `handwritten-tuned-autovacuum` | autovacuum triggers at 1,000 dead rows, without cost delay |
| `db-scheduler` | lock-and-fetch polling every 100 ms, thresholds 4.0 and 20.0 from its performance docs |
| `kafka` | consumer group, offsets committed per poll, `linger.ms` at its default of 5 |
| `kafka-commit-per-record` | the same, committing after every record |
| `kafka-share-group` | share group (Kafka's own queue semantics), records acknowledged one by one |
| `kafka-linger0` | producer sends at once instead of waiting 5 ms for more records |

## Things to know before comparing your numbers

- The pgmq image is not a stock Postgres configuration. It sets `autovacuum_vacuum_scale_factor=0.1`,
  `autovacuum_vacuum_cost_limit=10000` and `random_page_cost=1.1`, and preloads `pg_stat_statements` and
  `pg_partman_bgw`. `compose.yaml` adds `shared_buffers=1GB` and `max_wal_size=4GB`.
- Single-job commits are limited by how fast your disk can flush. Check yours:
  `docker exec -u postgres jobqueue-postgres sh -c 'cd "$PGDATA" && pg_test_fsync -s 2; rm -f pg_test_fsync.out'`.
  The machine behind `results/` flushes in about 50 µs, which is much faster than most network disks.
- The Kafka share group's drain rate is erratic. `results/raw-share-group-rerun.csv` is a second run of only that
  contender: one of its three 4-worker runs was five times as fast as the others. I don't know why.
- `results/crash.md` comes from a separate run with five repeats, after I added the one-partition case.
- `results/environment.txt` describes that machine: a shared 4-CPU cloud VM.

## Postgres 19

pgmq has no Postgres 19 build yet, so 19 got a shorter run without it. The stock `postgres:18` image got the same run,
to check that the pgmq image's settings don't decide the results:

```bash
scripts/other_postgres.sh postgres:19 my-results/postgres-19        # about 15 minutes, deletes the current containers
docker compose down -v && docker compose up -d --wait               # back to the pgmq image
```

Drain with 16 workers in jobs/s (median of three), and the median wait at second 105 of one held-snapshot run:

| Image | Hand-written | 50 per claim | db-scheduler | Wait, 1 per claim | Wait, 50 per claim |
| --- | ---: | ---: | ---: | ---: | ---: |
| pgmq image, Postgres 18.7 | 6,912 | 58,723 | 15,972 | 30.6 s (3 runs) | 14 ms (3 runs) |
| `postgres:18` (18.7) | 6,054 | 53,273 | 13,963 | 24.5 s | 11 ms |
| `postgres:19` (19.0) | 6,604 | 53,466 | 15,996 | 24.1 s | 35 ms |

All tests pass on all three images, except that the pgmq test is skipped where there is no pgmq. The `postgres:18` and
`postgres:19` tags move with minor releases. `results/*/environment.txt` has the exact versions.
