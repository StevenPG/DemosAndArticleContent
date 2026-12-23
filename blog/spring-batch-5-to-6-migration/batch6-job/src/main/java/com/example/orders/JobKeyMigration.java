package com.example.orders;

import java.nio.charset.StandardCharsets;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.job.DefaultJobKeyGenerator;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.JobInstance;
import org.springframework.batch.core.job.parameters.JobParameter;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.util.DigestUtils;

/**
 * One-off fix for job instances created by Batch 5.
 *
 * <p>JOB_KEY is an MD5 of the identifying parameters. Batch 6 renders those parameters differently before
 * hashing, so it does not recognise any Batch 5 instance that had identifying parameters. This recalculates the
 * key, but only for a row whose stored key is exactly what Batch 5 would have produced.
 *
 * <p>Enable it once with --demo.migrate-job-keys=true. It runs before Boot launches the job. Stop every Batch 5
 * application first, and back up BATCH_JOB_INSTANCE.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@ConditionalOnBooleanProperty("demo.migrate-job-keys")
class JobKeyMigration implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(JobKeyMigration.class);

    private final JobRepository jobRepository;

    private final JdbcClient jdbcClient;

    JobKeyMigration(JobRepository jobRepository, JdbcClient jdbcClient) {
        this.jobRepository = jobRepository;
        this.jdbcClient = jdbcClient;
    }

    @Override
    public void run(ApplicationArguments args) {
        int migrated = 0;
        int skipped = 0;
        for (String jobName : this.jobRepository.getJobNames()) {
            for (JobInstance instance : this.jobRepository.getJobInstances(jobName, 0, Integer.MAX_VALUE)) {
                JobExecution last = this.jobRepository.getLastJobExecution(instance);
                if (last != null && migrate(instance, last.getJobParameters())) {
                    migrated++;
                }
                else {
                    skipped++;
                }
            }
        }
        log.info("Job keys migrated: {}, left alone: {}", migrated, skipped);
    }

    private boolean migrate(JobInstance instance, JobParameters parameters) {
        String newKey = new DefaultJobKeyGenerator().generateKey(parameters);
        return this.jdbcClient
            .sql("UPDATE batch_job_instance SET job_key = :newKey WHERE job_instance_id = :id AND job_key = :oldKey")
            .param("newKey", newKey)
            .param("id", instance.getId())
            .param("oldKey", batch5Key(parameters))
            .update() == 1 && !newKey.equals(batch5Key(parameters));
    }

    /** The string that Batch 5's DefaultJobKeyGenerator hashed. */
    static String batch5Key(JobParameters parameters) {
        StringBuilder source = new StringBuilder();
        parameters.parameters()
            .stream()
            .filter(JobParameter::identifying)
            .sorted(java.util.Comparator.comparing(JobParameter::name))
            .forEach(p -> source.append(p.name())
                .append("={value=")
                .append(p.value())
                .append(", type=")
                .append(p.type())
                .append(", identifying=true};"));
        return DigestUtils.md5DigestAsHex(source.toString().getBytes(StandardCharsets.UTF_8));
    }
}
