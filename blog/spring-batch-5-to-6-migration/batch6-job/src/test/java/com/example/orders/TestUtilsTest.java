package com.example.orders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.infrastructure.item.ExecutionContext;
import org.springframework.batch.test.JobLauncherTestUtils;
import org.springframework.batch.test.JobOperatorTestUtils;
import org.springframework.batch.test.context.SpringBatchTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** @SpringBatchTest on Batch 6: what happens to a test that still injects JobLauncherTestUtils? */
@SpringBatchTest
@SpringBootTest(properties = { "spring.batch.job.enabled=false", "spring.batch.jdbc.initialize-schema=always" })
@SuppressWarnings("removal")
class TestUtilsTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        String database = TestPostgres.newDatabase();
        registry.add("spring.datasource.url", () -> TestPostgres.url(database));
    }

    @Autowired
    JobLauncherTestUtils jobLauncherTestUtils;

    @Autowired
    JobOperatorTestUtils jobOperatorTestUtils;

    @Autowired
    @Qualifier("orderImportJob")
    Job job;

    @Test
    void theNewUtility() throws Exception {
        this.jobOperatorTestUtils.setJob(this.job);
        assertThat(this.jobOperatorTestUtils.startJob(runDate(1)).getStatus()).isEqualTo(BatchStatus.COMPLETED);
        assertThat(this.jobOperatorTestUtils.startStep("importStep", runDate(2), new ExecutionContext()).getStatus())
            .isEqualTo(BatchStatus.COMPLETED);
    }

    @Test
    void theOldUtility() {
        Evidence.record("Bean injected for JobLauncherTestUtils", this.jobLauncherTestUtils.getClass().getSimpleName());
        this.jobLauncherTestUtils.setJob(this.job);
        Throwable failure = catchThrowable(() -> this.jobLauncherTestUtils.launchJob(runDate(3)));
        Evidence.record("jobLauncherTestUtils.launchJob(parameters)", failure == null ? "works" : failure);
    }

    private static JobParameters runDate(int day) {
        return new JobParametersBuilder().addLocalDate("runDate", LocalDate.of(2026, 12, day)).toJobParameters();
    }
}
