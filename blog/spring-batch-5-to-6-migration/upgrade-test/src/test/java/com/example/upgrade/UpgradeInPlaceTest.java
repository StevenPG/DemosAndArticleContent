package com.example.upgrade;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.jar.JarFile;
import java.util.jar.JarInputStream;
import java.util.stream.Collectors;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Runs the Batch 5 jar, then the Batch 6 jar, as separate processes against the same real PostgreSQL database.
 * Each test starts from an empty database with the metadata schema that Batch 5.2.6 ships.
 */
class UpgradeInPlaceTest {

    private static final String BATCH_5 = System.getProperty("batch5.jar");

    private static final String BATCH_6 = System.getProperty("batch6.jar");

    private static final String SCRIPTS = "org/springframework/batch/core/";

    private static EmbeddedPostgres postgres;

    @BeforeAll
    static void startPostgres() throws IOException {
        postgres = EmbeddedPostgres.builder().start();
    }

    @AfterAll
    static void stopPostgres() throws IOException {
        postgres.close();
    }

    @Test
    void batch6FailsUntilTheSequenceIsRenamed() throws Exception {
        Database db = batch5Database("no_migration");
        assertThat(db.run(BATCH_5, "runDate=2026-12-01,java.time.LocalDate").exitCode()).isZero();

        Run beforeMigration = db.run(BATCH_6, "runDate=2026-12-02,java.time.LocalDate");
        assertThat(beforeMigration.exitCode()).isNotZero();
        String error = beforeMigration.line("ERROR: relation");
        assertThat(error).contains("relation \"batch_job_instance_seq\" does not exist");

        db.execute(script(BATCH_6, "migration/6.0/migration-postgresql.sql"));
        Run afterMigration = db.run(BATCH_6, "runDate=2026-12-02,java.time.LocalDate");
        assertThat(afterMigration.exitCode()).isZero();

        record("Batch 6 on the Batch 5 schema", error, "after migration-postgresql.sql: exit " + afterMigration.exitCode(),
                db.table("SELECT i.job_instance_id, p.parameter_value AS run_date, e.status, i.job_key "
                        + "FROM batch_job_instance i JOIN batch_job_execution e USING (job_instance_id) "
                        + "JOIN batch_job_execution_params p USING (job_execution_id) ORDER BY 1"));
    }

    @Test
    void initializeSchemaAlwaysCreatesASecondSequenceThatRestartsAtOne() throws Exception {
        Database db = batch5Database("init_always");
        db.run(BATCH_5, "runDate=2026-12-01,java.time.LocalDate");
        db.run(BATCH_5, "runDate=2026-12-02,java.time.LocalDate");

        Run run = db.run(BATCH_6, "runDate=2026-12-03,java.time.LocalDate", "--spring.batch.jdbc.initialize-schema=always");

        record("initialize-schema=always instead of the migration", "exit " + run.exitCode(),
                run.line("ERROR: duplicate key"), run.line("Detail: Key"),
                db.table("SELECT sequencename, last_value FROM pg_sequences WHERE sequencename LIKE 'batch_job%seq' ORDER BY 1"));
        assertThat(run.exitCode()).isNotZero();
        assertThat(run.output()).contains("duplicate key value violates unique constraint \"batch_job_instance_pkey\"");
    }

    @Test
    void legacySchemaFlagKeepsTheOldSequenceSoBothVersionsCanRun() throws Exception {
        Database db = batch5Database("legacy_flag");
        assertThat(db.run(BATCH_5, "runDate=2026-12-01,java.time.LocalDate").exitCode()).isZero();
        Run batch6 = db.runWithEnvironment(Map.of("SPRING_BATCH_JDBC_SCHEMA_LEGACY", "true"), BATCH_6,
                "runDate=2026-12-02,java.time.LocalDate");
        assertThat(batch6.exitCode()).isZero();
        assertThat(db.run(BATCH_5, "runDate=2026-12-03,java.time.LocalDate").exitCode()).isZero();

        String ids = db.table("SELECT job_instance_id FROM batch_job_instance ORDER BY 1");
        assertThat(ids).isEqualTo("job_instance_id | 1 | 2 | 3");
        record("SPRING_BATCH_JDBC_SCHEMA_LEGACY=true", batch6.line("Using legacy name"), "5, then 6, then 5 again: " + ids);
    }

    @Test
    void batch6DoesNotRecogniseAJobInstanceThatBatch5Completed() throws Exception {
        Database db = batch5Database("already_complete");
        db.run(BATCH_5, "runDate=2026-12-01,java.time.LocalDate");
        Run batch5Again = db.run(BATCH_5, "runDate=2026-12-01,java.time.LocalDate");
        assertThat(batch5Again.exitCode()).isNotZero();
        assertThat(batch5Again.output()).contains("JobInstanceAlreadyCompleteException");

        db.execute(script(BATCH_6, "migration/6.0/migration-postgresql.sql"));
        Run batch6 = db.run(BATCH_6, "runDate=2026-12-01,java.time.LocalDate");
        assertThat(batch6.exitCode()).isZero();
        assertThat(db.count("orders")).isEqualTo(40);

        record("Same runDate again after a completed run", "Batch 5: " + batch5Again.line("JobInstanceAlreadyCompleteException"),
                "Batch 6: exit " + batch6.exitCode() + ", orders rows " + db.count("orders") + " (20 expected)",
                db.table("SELECT job_instance_id, job_name, job_key FROM batch_job_instance ORDER BY 1"));
    }

    @Test
    void batch6StartsAFailedBatch5InstanceFromTheBeginning() throws Exception {
        Database db = batch5Database("failed_restart");
        Run failed = db.run(BATCH_5, "runDate=2026-12-01,java.time.LocalDate", "--demo.fail-at-order=13");
        assertThat(failed.exitCode()).isNotZero();
        assertThat(db.count("orders")).isEqualTo(10);

        String unfinished = db.table("""
                SELECT i.job_name, i.job_instance_id, e.job_execution_id, e.status
                FROM batch_job_instance i
                JOIN batch_job_execution e ON e.job_execution_id = (
                    SELECT max(job_execution_id) FROM batch_job_execution WHERE job_instance_id = i.job_instance_id)
                WHERE e.status NOT IN ('COMPLETED', 'ABANDONED')""");
        assertThat(unfinished).endsWith("orderImportJob, 1, 1, FAILED");

        db.execute(script(BATCH_6, "migration/6.0/migration-postgresql.sql"));
        Run batch6 = db.run(BATCH_6, "runDate=2026-12-01,java.time.LocalDate");
        assertThat(batch6.exitCode()).isZero();

        record("Batch 5 run failed at order 13, Batch 6 run with the same runDate", "unfinished before the upgrade: " + unfinished,
                "orders rows " + db.count("orders") + " (20 expected)", db.steps());
        assertThat(db.count("orders")).isEqualTo(30);
    }

    @Test
    void migratingTheJobKeysRestoresBothBehaviours() throws Exception {
        Database db = batch5Database("rekeyed");
        db.run(BATCH_5, "runDate=2026-12-01,java.time.LocalDate");
        db.run(BATCH_5, "runDate=2026-12-02,java.time.LocalDate", "--demo.fail-at-order=13");
        assertThat(db.count("orders")).isEqualTo(30);
        db.execute(script(BATCH_6, "migration/6.0/migration-postgresql.sql"));

        // The failed instance resumes at the failed chunk.
        Run restart = db.run(BATCH_6, "runDate=2026-12-02,java.time.LocalDate", "--demo.migrate-job-keys=true");
        assertThat(restart.exitCode()).isZero();
        assertThat(db.count("orders")).isEqualTo(40);

        // The completed instance is refused again.
        Run rerun = db.run(BATCH_6, "runDate=2026-12-01,java.time.LocalDate");
        assertThat(rerun.exitCode()).isNotZero();
        assertThat(rerun.output()).contains("JobInstanceAlreadyCompleteException");
        assertThat(db.count("orders")).isEqualTo(40);

        record("After migrating JOB_KEY", restart.line("Job keys migrated"), db.steps(),
                "completed runDate again: " + rerun.line("JobInstanceAlreadyCompleteException"));
    }

    @Test
    void jobWithAnIncrementerIgnoresCommandLineParameters() throws Exception {
        String report = "--spring.batch.job.name=dailyReportJob";
        Database db = batch5Database("incrementer");
        db.run(BATCH_5, "runDate=2026-12-01,java.time.LocalDate", report);
        db.run(BATCH_5, "runDate=2026-12-02,java.time.LocalDate", report);
        db.execute(script(BATCH_6, "migration/6.0/migration-postgresql.sql"));
        Run batch6 = db.run(BATCH_6, "runDate=2026-12-03,java.time.LocalDate", report);
        assertThat(batch6.exitCode()).isZero();

        String reports = db.table("SELECT batch, run_date FROM daily_report ORDER BY ctid");
        assertThat(reports).isEqualTo("batch, run_date | batch 5, 2026-12-01 | batch 5, 2026-12-02 | batch 6, 2026-12-02");
        record("RunIdIncrementer plus runDate=2026-12-03 on the command line", batch6.line("Additional parameters will be ignored"),
                reports);
    }

    @Test
    void theBoot3StarterNameStoresNoMetadata() throws Exception {
        Database db = batch5Database("wrong_starter");
        db.execute(script(BATCH_6, "migration/6.0/migration-postgresql.sql"));
        String wrongStarter = System.getProperty("batch6.wrong-starter.jar");
        Run first = db.run(wrongStarter, "runDate=2026-12-01,java.time.LocalDate");
        Run second = db.run(wrongStarter, "runDate=2026-12-01,java.time.LocalDate");
        assertThat(first.exitCode()).isZero();
        assertThat(second.exitCode()).isZero();
        assertThat(db.count("batch_job_execution")).isZero();
        assertThat(db.count("orders")).isEqualTo(40);
        assertThat(first.output()).doesNotContain(" WARN ");
        assertThat(second.output()).doesNotContain(" WARN ");
        record("spring-boot-starter-batch on Boot 4.2, same runDate twice", "exit codes " + first.exitCode() + " and " + second.exitCode()
                + ", batch_job_execution rows " + db.count("batch_job_execution") + ", orders rows " + db.count("orders"));
    }

    // --- helpers ---------------------------------------------------------------------------------------------------

    private static Database batch5Database(String name) throws Exception {
        try (Connection connection = postgres.getPostgresDatabase().getConnection();
                Statement statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE " + name);
        }
        Database db = new Database(name);
        db.execute(script(BATCH_5, "schema-postgresql.sql"));
        return db;
    }

    /** Reads a script out of the spring-batch-core jar inside the boot jar, so it is the one that really ships. */
    private static String script(String bootJar, String path) throws IOException {
        try (JarFile jar = new JarFile(bootJar)) {
            var core = jar.stream().filter(entry -> entry.getName().contains("spring-batch-core")).findFirst().orElseThrow();
            try (InputStream stream = jar.getInputStream(core); JarInputStream nested = new JarInputStream(stream)) {
                for (var entry = nested.getNextJarEntry(); entry != null; entry = nested.getNextJarEntry()) {
                    if (entry.getName().equals(SCRIPTS + path)) {
                        return new String(nested.readAllBytes(), StandardCharsets.UTF_8);
                    }
                }
            }
        }
        throw new IllegalArgumentException(path + " is not in " + bootJar);
    }

    private static synchronized void record(String title, String... lines) throws IOException {
        StringJoiner text = new StringJoiner("\n  ", title + "\n  ", "\n\n");
        for (String line : lines) {
            text.add(line);
        }
        System.out.print(text);
        Files.writeString(Path.of(System.getProperty("evidence.file")), text.toString(), StandardOpenOption.CREATE,
                StandardOpenOption.APPEND);
    }

    record Run(int exitCode, String output) {

        String line(String text) {
            return this.output.lines().filter(line -> line.contains(text)).findFirst().map(String::strip)
                    .orElse("<no line containing: " + text + ">");
        }
    }

    record Database(String name) {

        Run run(String jar, String... args) throws Exception {
            return runWithEnvironment(Map.of(), jar, args);
        }

        Run runWithEnvironment(Map<String, String> environment, String jar, String... args) throws Exception {
            List<String> command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-XX:TieredStopAtLevel=1", "-jar", jar));
            command.addAll(List.of(args));
            ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true);
            builder.environment().put("DB_URL", postgres.getJdbcUrl("postgres", this.name));
            builder.environment().putAll(environment);
            Process process = builder.start();
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            return new Run(process.waitFor(), output);
        }

        void execute(String sql) throws SQLException {
            try (Connection connection = postgres.getDatabase("postgres", this.name).getConnection();
                    Statement statement = connection.createStatement()) {
                statement.execute(sql);
            }
        }

        long count(String table) throws SQLException {
            return Long.parseLong(table("SELECT count(*) FROM " + table).split(" \\| ")[1]);
        }

        String steps() throws SQLException {
            return table("SELECT job_instance_id, job_execution_id, s.status, read_count, write_count "
                    + "FROM batch_step_execution s JOIN batch_job_execution USING (job_execution_id) ORDER BY 2");
        }

        /** Header and rows on one line, separated by pipes. */
        String table(String sql) throws SQLException {
            try (Connection connection = postgres.getDatabase("postgres", this.name).getConnection();
                    Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery(sql)) {
                int columns = rows.getMetaData().getColumnCount();
                List<String> lines = new ArrayList<>();
                List<String> cells = new ArrayList<>();
                for (int i = 1; i <= columns; i++) {
                    cells.add(rows.getMetaData().getColumnLabel(i));
                }
                lines.add(String.join(", ", cells));
                while (rows.next()) {
                    cells.clear();
                    for (int i = 1; i <= columns; i++) {
                        cells.add(String.valueOf(rows.getObject(i)));
                    }
                    lines.add(cells.stream().collect(Collectors.joining(", ")));
                }
                return String.join(" | ", lines);
            }
        }
    }
}
