package com.example.orders;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import io.micrometer.core.instrument.Metrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobParameters;
import org.springframework.batch.core.Step;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.item.support.ListItemReader;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

/** Without Boot, Batch 5 published to Micrometer's global registry with no configuration. */
class PlainMetricsTest {

    /** The job and the step have to be beans: Batch adds the observation support in a bean post-processor. */
    @Configuration
    static class JobConfiguration {

        @Bean
        Job job(JobRepository jobRepository, Step step) {
            return new JobBuilder("job", jobRepository).start(step).build();
        }

        @Bean
        Step step(JobRepository jobRepository, PlatformTransactionManager transactionManager) {
            return new StepBuilder("step", jobRepository)
                .<String, String>chunk(10, transactionManager)
                .reader(new ListItemReader<>(List.of("a")))
                .writer(chunk -> { })
                .build();
        }
    }

    @Test
    void theGlobalRegistry() throws Exception {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        Metrics.addRegistry(registry);
        try (BatchFixture batch = new BatchFixture(JobConfiguration.class)) {
            batch.context.getBean(JobLauncher.class).run(batch.context.getBean(Job.class), new JobParameters());
            List<String> meters = BatchMeters.in(registry);
            Evidence.record("No Boot, Metrics.globalRegistry only, meters", meters);
            assertThat(meters).contains("spring.batch.item.read", "spring.batch.job.launch.count");
        }
        finally {
            Metrics.removeRegistry(registry);
        }
    }
}
