package com.example.orders;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import io.micrometer.core.instrument.Metrics;
import io.micrometer.core.instrument.observation.DefaultMeterObservationHandler;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.item.support.ListItemReader;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

/** Without Boot, Batch 6 publishes nothing until there is an ObservationRegistry bean. */
class PlainMetricsTest {

    static final SimpleMeterRegistry REGISTRY = new SimpleMeterRegistry();

    @Configuration
    static class ObservationConfiguration {

        @Bean
        ObservationRegistry observationRegistry() {
            ObservationRegistry registry = ObservationRegistry.create();
            registry.observationConfig().observationHandler(DefaultMeterObservationHandler.builder(REGISTRY).build());
            return registry;
        }
    }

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
                .<String, String>chunk(10)
                .transactionManager(transactionManager)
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
            run(batch);
            List<String> meters = BatchMeters.in(registry);
            Evidence.record("No Boot, Metrics.globalRegistry only, meters", meters);
            assertThat(meters).isEmpty();
        }
        finally {
            Metrics.removeRegistry(registry);
        }
    }

    @Test
    void anObservationRegistryBean() throws Exception {
        try (BatchFixture batch = new BatchFixture(JobConfiguration.class, ObservationConfiguration.class)) {
            run(batch);
            List<String> meters = BatchMeters.in(REGISTRY);
            Evidence.record("No Boot, ObservationRegistry bean, meters", meters);
            assertThat(meters).contains("spring.batch.job", "spring.batch.step");
        }
    }

    private static void run(BatchFixture batch) throws Exception {
        batch.context.getBean(JobOperator.class).start(batch.context.getBean(Job.class), new JobParameters());
    }
}
