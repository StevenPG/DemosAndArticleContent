package com.example.orders;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;

import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
/** The Boot application with Actuator: which spring.batch meters does it publish? */
@SpringBootTest(properties = { "spring.batch.job.enabled=false", "spring.batch.jdbc.initialize-schema=always" })
class BootMetricsTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        String database = TestPostgres.newDatabase();
        registry.add("spring.datasource.url", () -> TestPostgres.url(database));
    }

    @Test
    void metersAfterOneRun(@Autowired JobOperator launcher, @Autowired Job orderImportJob, @Autowired MeterRegistry registry)
            throws Exception {
        JobParameters parameters = new JobParametersBuilder().addLocalDate("runDate", LocalDate.of(2026, 12, 1))
            .toJobParameters();
        launcher.start(orderImportJob, parameters);

        List<String> meters = BatchMeters.in(registry);
        Evidence.record("Boot with Actuator, meters", meters);
        assertThat(meters).contains("spring.batch.job", "spring.batch.step");
    }
}
