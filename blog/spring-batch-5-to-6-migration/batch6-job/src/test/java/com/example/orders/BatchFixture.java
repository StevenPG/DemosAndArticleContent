package com.example.orders;

import java.util.UUID;

import javax.sql.DataSource;

import org.springframework.batch.core.configuration.annotation.EnableBatchProcessing;
import org.springframework.batch.core.configuration.annotation.EnableJdbcJobRepository;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;

/** The Batch infrastructure without Spring Boot, on its own PostgreSQL database, plus an "items" table. */
final class BatchFixture implements AutoCloseable {

    final AnnotationConfigApplicationContext context;

    final JobRepository jobRepository;

    final PlatformTransactionManager transactionManager;

    final JdbcTemplate jdbc;

    BatchFixture(Class<?>... extraConfiguration) {
        this.context = new AnnotationConfigApplicationContext();
        this.context.register(Infrastructure.class);
        if (extraConfiguration.length > 0) {
            this.context.register(extraConfiguration);
        }
        this.context.refresh();
        this.jobRepository = this.context.getBean(JobRepository.class);
        this.transactionManager = this.context.getBean(PlatformTransactionManager.class);
        this.jdbc = new JdbcTemplate(this.context.getBean(DataSource.class));
        this.jdbc.execute("CREATE TABLE items (name VARCHAR(50) NOT NULL)");
    }

    JobExecution run(Step step) throws Exception {
        Job job = new JobBuilder("job-" + UUID.randomUUID(), this.jobRepository).start(step).build();
        return this.context.getBean(JobOperator.class).start(job, new JobParameters());
    }

    int itemCount() {
        return this.jdbc.queryForObject("SELECT count(*) FROM items", Integer.class);
    }

    @Override
    public void close() {
        this.context.close();
    }

    @Configuration
    @EnableBatchProcessing
    @EnableJdbcJobRepository
    static class Infrastructure {

        @Bean
        DataSource dataSource() {
            DataSource dataSource = TestPostgres.dataSource(TestPostgres.newDatabase());
            new ResourceDatabasePopulator(new ClassPathResource("org/springframework/batch/core/schema-postgresql.sql"))
                .execute(dataSource);
            return dataSource;
        }

        @Bean
        JdbcTransactionManager transactionManager(DataSource dataSource) {
            return new JdbcTransactionManager(dataSource);
        }
    }
}
