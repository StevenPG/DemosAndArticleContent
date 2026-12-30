# How Little Memory Can Spring Boot Run In?

A small but real Spring Boot 4.2 API (REST, JPA, Postgres, Actuator), measured under a
memory limit the kernel enforces. Every memory setting is applied on its own first, so you
can see which ones do anything. Then the useful ones are combined and the limit is lowered
until the app breaks.

Accompanies the post **[How Little Memory Can Spring Boot Run In?](https://stevenpg.com/posts/spring-boot-minimal-memory/)**.

## Just want the configuration?

`compose.yaml` is the recommended setup: 256 MiB hard limit, no swap, no application code changes.

```bash
docker compose up --build -d
curl localhost:8080/api/flights/1
docker compose down -v
```

## Layout

```
app/                the API on Spring Boot + JPA. ManualApplication.java is the hand-wired version
app/jdbc/           the same endpoints on JdbcClient instead of Hibernate
app/plain/          the same endpoints with no Spring: Tomcat, HikariCP, Jackson and `new`
db/init.sql         200 airports, 500 aircraft, 50,000 flights, from a fixed formula
loadgen/            closed-loop load generator in Go (standard library only)
Dockerfile          one file, one build target per variant
scripts/bench.py    build, measure, limit search, soak, NMT, class counts
scripts/report.py   results/*.json -> results/results.md
results/            the numbers used in the post. results.md is generated
```

## Requirements

Docker with BuildKit, Python 3.11+, 4 CPUs and about 15 GB of disk. No JDK, Go or Python
packages are needed on the host. Works on cgroup v1 and v2; the published numbers are from v1.

Everything is pinned: Temurin 25.0.5.1_2 and 27.0.1.1_4, GraalVM CE 25.0.2, Spring Boot 4.2.1,
Gradle 9.3.0 (wrapper), Postgres 18.7, Go 1.27.5.

## Reproduce it

```bash
python3 scripts/bench.py build        # all images; the native image alone takes 5-10 minutes
python3 scripts/bench.py rows --smoke --rounds 1 --out smoke.json   # optional: does everything run?

# one change at a time, 3 interleaved rounds, about 95 s per run
python3 scripts/bench.py rows --only baseline,g1,jdk27,jdk27-serial,xmx128,xmx64,xmx48,compact-headers,codecache-32m,c1-only,xss256k,tomcat-10,virtual-threads,hikari-3,malloc-arena-1,trim-native-heap,alpine-musl,aot-cache,aot-cache-fixed,lazy-init,spring-aot,no-actuator,manual-wiring,jdbc,no-spring,native

# the combinations next to a fresh baseline
python3 scripts/bench.py rows --only baseline,xmx48,xmx48-compact,tuned,tuned-jdbc,tuned-plain,native --out combined.json

python3 scripts/bench.py classes
python3 scripts/bench.py nmt

# hard limits, 3 rounds each. The first (512) is the reference that "usable" is judged against
python3 scripts/bench.py limits tuned 512 256 224 208 192 176 160
python3 scripts/bench.py limits tuned-jdbc 512 144 128 112 104 96
python3 scripts/bench.py limits tuned-plain 512 96 88 80 72
python3 scripts/bench.py limits native 512 128 112 96 80
python3 scripts/bench.py limits defaults 512 352 320 304 256

# 200 clients instead of 16, with and without the Tomcat thread cap
python3 scripts/bench.py limits tuned 256 --conns 200 --out conns.json
python3 scripts/bench.py limits tuned-200-threads 256 --conns 200 --out conns.json

python3 scripts/bench.py soak tuned 256 --minutes 15
python3 scripts/bench.py soak tuned 208 --minutes 15
python3 scripts/bench.py soak tuned-jdbc 128 --minutes 15
python3 scripts/bench.py soak tuned 192 --minutes 15
python3 scripts/bench.py soak tuned-jdbc 104 --minutes 15
python3 scripts/bench.py soak defaults 320 --minutes 15   # dies
python3 scripts/bench.py soak defaults 352 --minutes 15
python3 scripts/bench.py soak defaults 384 --minutes 15

# the recommendation in compose.yaml: `tuned` without the diagnostic flag
python3 scripts/bench.py soak tuned-no-diagnostic 256 --minutes 15
python3 scripts/bench.py limits tuned-no-diagnostic 512 256 224 --out no-diagnostic.json
python3 scripts/bench.py limits tuned-jdbc-no-diagnostic 512 144 128 --out no-diagnostic.json

python3 scripts/bench.py report       # writes results/results.md
```

The commands append to the JSON files, so move `results/` aside first to start from nothing.
The whole set takes about seven hours. To check a single row: `rows --only c1-only --rounds 1 --out mine.json`.

Run one `bench.py` command at a time: they share container names. `limits` and `soak` drop the
**host's** page cache before each run, and the harness starts a privileged container to do that and to
read cgroup files, so use a machine where that is fine.

Settings by environment variable:

| Variable | Default | Use |
|---|---|---|
| `APP_CPUS`, `DB_CPUS`, `LOAD_CPUS` | `0,1`, `2`, `3` | CPU pinning |
| `DOCKER_BUILD_ARGS` | empty | extra `docker build` arguments, e.g. `--build-arg BUILD_IMAGE=my-jdk-with-proxy-ca` behind a TLS proxy |

## How it measures

- **Limit**: `docker run --memory N --memory-swap N`, so there is no swap to hide in.
- **RSS**: `VmRSS` from `/proc/<pid>/status`, split into private memory (`RssAnon`) and file-backed
  memory (`RssFile`). Read from another container so that measuring costs the app nothing.
- **Startup**: container start to the first `200` from an endpoint that reads the database.
- **Load**: 16 connections, each sending the next request when the last one returns. 55% read one, 20%
  list 20, 10% aggregate, 10% insert, 5% update. `rows`: 30 s warm-up, 20 s measured. `limits`: 10 s and 60 s.
- **GC %**: stop-the-world pause time from `-Xlog:gc` over the measured window.
- **Cold cache**: before each limit run the old container is removed and the page cache dropped. Otherwise
  the jars and `libjvm.so` are already in memory, charged to somebody else, and the limit looks lower than it is.
- **usable** in the limit tables: no kill, no failed request, and at least 80% of the throughput the same
  configuration reached at the largest limit.

Postgres runs on tmpfs with `fsync=off` to keep the disk out of the results. Don't copy that part.
