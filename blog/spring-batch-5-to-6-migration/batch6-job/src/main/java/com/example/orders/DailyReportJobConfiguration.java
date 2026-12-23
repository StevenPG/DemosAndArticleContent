package com.example.orders;

import java.time.LocalDate;

import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.job.parameters.RunIdIncrementer;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/** The very common "RunIdIncrementer plus command line parameters" setup. */
@Configuration
public class DailyReportJobConfiguration {

    @Bean
    public Job dailyReportJob(JobRepository jobRepository, Step reportStep) {
        return new JobBuilder("dailyReportJob", jobRepository)
                .incrementer(new RunIdIncrementer())
                .start(reportStep)
                .build();
    }

    @Bean
    public Step reportStep(JobRepository jobRepository, PlatformTransactionManager transactionManager,
            JdbcTemplate jdbcTemplate) {
        return new StepBuilder("reportStep", jobRepository)
                .tasklet((contribution, chunkContext) -> {
                    LocalDate runDate = (LocalDate) chunkContext.getStepContext().getJobParameters().get("runDate");
                    jdbcTemplate.update("""
                            INSERT INTO daily_report (run_date, order_count, batch)
                            SELECT ?, count(*), 'batch 6' FROM orders WHERE run_date = ?
                            """, runDate, runDate);
                    return RepeatStatus.FINISHED;
                }, transactionManager)
                .build();
    }
}
