package com.example.orders;

import java.math.BigDecimal;
import java.time.LocalDate;

import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.item.ItemProcessor;
import org.springframework.batch.infrastructure.item.database.JdbcBatchItemWriter;
import org.springframework.batch.infrastructure.item.database.builder.JdbcBatchItemWriterBuilder;
import org.springframework.batch.infrastructure.item.file.FlatFileItemReader;
import org.springframework.batch.infrastructure.item.file.builder.FlatFileItemReaderBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.transaction.PlatformTransactionManager;

/** Imports one day of orders. The runDate parameter identifies the job instance. */
@Configuration
public class OrderImportJobConfiguration {

    @Bean
    public Job orderImportJob(JobRepository jobRepository, Step importStep) {
        return new JobBuilder("orderImportJob", jobRepository)
                .start(importStep)
                .build();
    }

    @Bean
    public Step importStep(JobRepository jobRepository, PlatformTransactionManager transactionManager,
            FlatFileItemReader<Order> orderReader, ItemProcessor<Order, Order> orderProcessor,
            JdbcBatchItemWriter<Order> orderWriter) {
        return new StepBuilder("importStep", jobRepository)
                .<Order, Order>chunk(5)
                .transactionManager(transactionManager)
                .reader(orderReader)
                .processor(orderProcessor)
                .writer(orderWriter)
                .faultTolerant()
                .retry(TransientDataAccessException.class)
                .retryLimit(2) // 3 in Batch 5: the limit used to include the first attempt
                .build();
    }

    @Bean
    public FlatFileItemReader<Order> orderReader() {
        return new FlatFileItemReaderBuilder<Order>()
                .name("orderReader")
                .resource(new ClassPathResource("data/orders.csv"))
                .linesToSkip(1)
                .delimited()
                .names("orderId", "customer", "amount")
                .fieldSetMapper(fields -> new Order(fields.readLong("orderId"), fields.readString("customer"),
                        new BigDecimal(fields.readString("amount"))))
                .build();
    }

    @Bean
    public ItemProcessor<Order, Order> orderProcessor(@Value("${demo.fail-at-order}") long failAtOrder) {
        return order -> {
            if (order.orderId() == failAtOrder) {
                throw new IllegalStateException("Simulated failure at order " + order.orderId());
            }
            return order;
        };
    }

    @Bean
    @StepScope
    public JdbcBatchItemWriter<Order> orderWriter(javax.sql.DataSource dataSource,
            @Value("#{jobParameters['runDate']}") LocalDate runDate) {
        return new JdbcBatchItemWriterBuilder<Order>()
                .dataSource(dataSource)
                .sql("INSERT INTO orders (run_date, order_id, customer, amount) VALUES (?, ?, ?, ?)")
                .itemPreparedStatementSetter((order, ps) -> {
                    ps.setObject(1, runDate);
                    ps.setLong(2, order.orderId());
                    ps.setString(3, order.customer());
                    ps.setBigDecimal(4, order.amount());
                })
                .build();
    }
}
