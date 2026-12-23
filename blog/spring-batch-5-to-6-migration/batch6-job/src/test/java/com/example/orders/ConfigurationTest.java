package com.example.orders;

import static org.assertj.core.api.Assertions.assertThat;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.batch.core.configuration.annotation.EnableBatchProcessing;
import org.springframework.batch.core.configuration.support.DefaultBatchConfiguration;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.job.parameters.RunIdIncrementer;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.repository.explore.JobExplorer;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.test.util.AopTestUtils;

@SuppressWarnings("removal")
class ConfigurationTest {

    @Configuration
    static class Database {

        @Bean
        DataSource dataSource() {
            return TestPostgres.dataSource(TestPostgres.newDatabase());
        }

        @Bean
        JdbcTransactionManager transactionManager(DataSource dataSource) {
            return new JdbcTransactionManager(dataSource);
        }
    }

    @Configuration
    @EnableBatchProcessing
    static class AnnotationOnly {
    }

    @Configuration
    static class DefaultConfiguration extends DefaultBatchConfiguration {
    }

    @Test
    void theDefaultRepositoryIsResourceless() {
        assertThat(repositoryType(AnnotationOnly.class)).isEqualTo("ResourcelessJobRepository");
        assertThat(repositoryType(DefaultConfiguration.class)).isEqualTo("ResourcelessJobRepository");
        Evidence.record("@EnableBatchProcessing alone, with a DataSource bean", repositoryType(AnnotationOnly.class));
        Evidence.record("DefaultBatchConfiguration subclass, with a DataSource bean", repositoryType(DefaultConfiguration.class));
    }

    @Test
    void theOldTypesAreStillInjectable() {
        try (BatchFixture batch = new BatchFixture()) {
            assertThat(batch.context.getBean(JobLauncher.class)).isSameAs(batch.context.getBean(JobOperator.class));
            assertThat(batch.context.getBean(JobExplorer.class)).isSameAs(batch.context.getBean(JobRepository.class));
            Evidence.record("JobLauncher bean names", String.join(", ", batch.context.getBeanNamesForType(JobLauncher.class)));
            Evidence.record("JobExplorer bean names", String.join(", ", batch.context.getBeanNamesForType(JobExplorer.class)));
        }
    }

    @Test
    void incrementerAndParameters() throws Exception {
        try (BatchFixture batch = new BatchFixture()) {
            Job job = new JobBuilder("job", batch.jobRepository).incrementer(new RunIdIncrementer())
                .start(new StepBuilder("step", batch.jobRepository)
                    .tasklet((contribution, context) -> RepeatStatus.FINISHED)
                    .build())
                .build();
            JobParameters parameters = new JobParametersBuilder().addString("runDate", "2026-12-01")
                .addLong("run.id", 7L)
                .toJobParameters();
            JobOperator operator = batch.context.getBean(JobOperator.class);
            JobExecution started = operator.start(job, parameters);
            JobExecution run = ((JobLauncher) operator).run(job, parameters);
            Evidence.record("Incrementer, jobOperator.start(job, {runDate, run.id=7}) used", started.getJobParameters());
            Evidence.record("Incrementer, jobOperator.run(job, {runDate, run.id=7}) used", run.getJobParameters());
            assertThat(started.getJobParameters().getString("runDate")).isNull();
            assertThat(run.getJobParameters().getString("runDate")).isEqualTo("2026-12-01");
        }
    }

    private static String repositoryType(Class<?> configuration) {
        try (var context = new AnnotationConfigApplicationContext(Database.class, configuration)) {
            Object target = AopTestUtils.getUltimateTargetObject(context.getBean(JobRepository.class));
            return target.getClass().getSimpleName();
        }
    }
}
