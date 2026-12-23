# Spring Batch 5 to 6 migration: before, after, and the upgrade itself

The demo for [Spring Batch 5 to 6 Migration Guide](https://stevenpg.com/posts/spring-batch-5-to-6-migration-guide/).
It runs the same order import on Spring Batch 5 and Spring Batch 6, and then upgrades a Batch 5 metadata schema in place
on a real PostgreSQL server.

| Module | What it is |
|---|---|
| `batch5-job` | The job on Spring Boot 3.5.16 and Spring Batch 5.2.6 |
| `batch6-job` | The same job on Spring Boot 4.2.1 and Spring Batch 6.1.1 |
| `batch6-wrong-starter` | The `batch6-job` sources with `spring-boot-starter-batch`, which stores no metadata on Boot 4 |
| `upgrade-test` | Runs the real boot jars one after the other against one PostgreSQL database |

## Run it

You need a JDK 17, which compiles and runs everything. Gradle itself can run on a newer JDK (I used 25). You do not need
Docker: the tests start PostgreSQL 18.7 from the [embedded-postgres](https://github.com/zonkyio/embedded-postgres)
binaries. I ran this on macOS on arm64.

```bash
./gradlew test
```

```bash
scripts/show-evidence.sh
```

The second command prints what the tests measured. My output is in [reference-output.md](reference-output.md).

To compare the two versions of the job:

```bash
diff -u batch5-job/src/main/java/com/example/orders/OrderImportJobConfiguration.java batch6-job/src/main/java/com/example/orders/OrderImportJobConfiguration.java
```

To rewrite the moved packages in your own project (commit first, it edits in place):

```bash
scripts/rewrite-imports.sh path/to/your/src
```

## What each test proves

| Test | Claim |
|---|---|
| `UpgradeInPlaceTest` | The sequence rename, the legacy schema flag, `initialize-schema=always`, the changed `JOB_KEY`, failed Batch 5 runs, incrementers and command line parameters, the wrong starter |
| `FaultToleranceTest` (both jobs) | Retry limit, retry inside the transaction, listener exceptions, `ChunkListener` and the transaction, old `ChunkListener` methods on the new step |
| `ConfigurationTest` | Resourceless default, `JobLauncher` and `JobExplorer` injection, incrementers with `start` and `run` |
| `CompilerMessagesTest` | The exact `javac` errors and warnings, and that `rewrite-imports.sh` is enough to compile the Batch 5 job |
| `ExecutionContextSerializerTest` (both jobs) | Jackson 2 contexts read by Jackson 3, own classes in the default serializer |
| `PlainMetricsTest`, `BootMetricsTest` (both jobs) | Which meters each version publishes |
| `TestUtilsTest` | `JobOperatorTestUtils`, and tests that still inject `JobLauncherTestUtils` |

`JobKeyMigration` in `batch6-job` recalculates `JOB_KEY` for Batch 5 job instances. It is a workaround of mine and not part
of Spring Batch. Read the article before you use it, and back up `BATCH_JOB_INSTANCE` first.

## Not covered

Only PostgreSQL runs here. The SQL Server, Oracle, Db2, MySQL and MariaDB migration scripts are not tested.
