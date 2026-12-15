# Spring Boot 4.1 → 4.2: What's New and What Breaks

Companion project for [Spring Boot 4.1 → 4.2: What's New and What Breaks](https://stevenpg.com/posts/spring-boot-4-2-whats-new-what-breaks).

A deliberately tiny Spring MVC app used to check the post's claims on a real build, plus an identical
baseline app built against both 4.1 and 4.2 for side-by-side behavior and startup comparisons.

| Piece            | Version                                    |
| ---------------- | ------------------------------------------ |
| Spring Boot      | **4.2.0** (and 4.1.2 for the baseline)     |
| Spring Framework | **7.1.0** (7.0.10 on 4.1.2)                |
| Java             | 25 (21 works: `-Djava.version=21`)         |
| Build            | Maven (wrapper included)                   |

## What it demonstrates

The main app (project root, Boot 4.2):

1. **HTTP `QUERY`**: `DemoController` maps `RequestMethod.QUERY` on `/products/search` with a JSON body.
2. **Problem details for every unhandled exception**: `WebConfig` calls
   `ProblemDetailsConfigurer.renderUnhandledExceptions(true)`, so `/boom` returns `application/problem+json`
   without leaking the exception message.
3. **`RestTemplate` deprecation**: `LegacyClient` injects `RestTemplateBuilder`. Compile with
   `-Dmaven.compiler.showDeprecation=true` to see the "deprecated and marked for removal" warnings.
4. **`RestTestClient` replacing `TestRestTemplate`**: `Boot42ApplicationTests` uses
   `@AutoConfigureRestTestClient`, including a `QUERY` request and a problem-detail assertion.
5. **Properties migrator fail mode**: `spring-boot-properties-migrator` is on the runtime classpath.

`startup-baseline/boot-4.1` and `startup-baseline/boot-4.2` contain the **same source code** (the main app without
the 4.2-only `QUERY` mapping and `WebConfig`) with different Boot parents.

## Running it

```bash
# Tests (QUERY, RestTestClient, problem details)
./mvnw test

# Run the app
./mvnw spring-boot:run

curl -X QUERY -H 'Content-Type: application/json' \
  -d '{"term":"boots","limit":5}' localhost:8080/products/search
curl -i localhost:8080/boom

# Properties migrator: a key that moved in 4.2 now fails startup
./mvnw -q -DskipTests package
java -jar target/boot42-0.0.1-SNAPSHOT.jar \
  --server.tomcat.use-relative-redirects=false \
  --spring.properties.migrator.fail=on-warning

# 4.1 vs 4.2: malformed Accept headers (200 → 406), relative redirects, and
# X-Forwarded-Prefix being ignored behind a proxy
./scripts/behavior-diff.sh

# 4.1 vs 4.2: startup time, 12 alternating runs, prints medians
./scripts/compare-startup.sh 12
```

## Reference results

Behavior checks (`./scripts/behavior-diff.sh`), run on 4.2.0 GA. The first three rows were also the same on 4.2.0-RC2:

| Check                                                     | 4.1.2                           | 4.2.0     |
| --------------------------------------------------------- | ------------------------------- | --------- |
| `Accept: text/plain;charset=UTF-8;CHARSET=…`              | 200                             | 406       |
| `Accept: text/plain;foo`                                  | 200                             | 406       |
| `redirect:/hello` → `Location`                            | `http://localhost:18081/hello`  | `/hello`  |
| Same, behind a proxy sending `X-Forwarded-Prefix: /api`   | `https://example.com/api/hello` | `/hello`  |
| Same, with `server.request.header.forwarded.use-prefix`   | n/a                             | `/api/hello` |

The proxy rows use the `framework` strategy and also send `X-Forwarded-Proto: https` and `X-Forwarded-Host: example.com`.

Startup (`./scripts/compare-startup.sh`), medians. Compare each row with its own baseline, since the machines differ:

| Run                                                                                   | `Started … in`, 4.1.2 → 4.2 | `process running for`, 4.1.2 → 4.2 |
| ------------------------------------------------------------------------------------- | --------------------------- | ---------------------------------- |
| 4.2.0-RC2, Apple M3 Pro, Temurin 25, n=12 ([raw](startup-baseline/raw-results-rc2.txt)) | 1.011 s → 0.950 s (−6%)     | 1.206 s → 1.116 s (−7%)            |
| 4.2.0 GA, 4-core Linux VM, JDK 21, n=20 ([raw](startup-baseline/raw-results-ga.txt))    | 2.651 s → 2.442 s (−8%)     | 3.154 s → 2.853 s (−10%)           |
