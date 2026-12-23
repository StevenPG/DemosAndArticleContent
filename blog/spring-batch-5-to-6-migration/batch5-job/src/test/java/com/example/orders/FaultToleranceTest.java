package com.example.orders;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.ChunkListener;
import org.springframework.batch.core.ItemProcessListener;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.Step;
import org.springframework.batch.core.StepExecution;
import org.springframework.batch.core.scope.context.ChunkContext;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.item.support.ListItemReader;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** The same steps, faults and database in both modules. Only the builder calls and the expected results differ. */
class FaultToleranceTest {

    static class FlakyServiceException extends RuntimeException {

        FlakyServiceException() {
            super("service unavailable");
        }
    }

    @Test
    void retryLimitOnAWriter() throws Exception {
        try (BatchFixture batch = new BatchFixture()) {
            AtomicInteger attempts = new AtomicInteger();
            Step step = new StepBuilder("step", batch.jobRepository)
                    .<String, String>chunk(10, batch.transactionManager)
                    .reader(new ListItemReader<>(List.of("a", "b")))
                    .writer(chunk -> {
                        attempts.incrementAndGet();
                        throw new FlakyServiceException();
                    })
                    .faultTolerant()
                    .retry(FlakyServiceException.class)
                    .retryLimit(3)
                    .build();
            batch.run(step);
            Evidence.record("retryLimit(3), writer always fails: write attempts", attempts);
            assertThat(attempts).hasValue(3);
        }
    }

    @Test
    void retryLimitOnAProcessor() throws Exception {
        try (BatchFixture batch = new BatchFixture()) {
            AtomicInteger attempts = new AtomicInteger();
            Step step = new StepBuilder("step", batch.jobRepository)
                    .<String, String>chunk(10, batch.transactionManager)
                    .reader(new ListItemReader<>(List.of("a")))
                    .processor(item -> {
                        attempts.incrementAndGet();
                        throw new FlakyServiceException();
                    })
                    .writer(chunk -> { })
                    .faultTolerant()
                    .retry(FlakyServiceException.class)
                    .retryLimit(3)
                    .build();
            batch.run(step);
            Evidence.record("retryLimit(3), processor always fails: process attempts", attempts);
            assertThat(attempts).hasValue(3);
        }
    }

    /** The first attempt runs a statement that PostgreSQL rejects. The second attempt is fine. */
    @Test
    void retryAfterAFailedStatement() throws Exception {
        try (BatchFixture batch = new BatchFixture()) {
            AtomicInteger attempts = new AtomicInteger();
            Step step = new StepBuilder("step", batch.jobRepository)
                    .<String, String>chunk(10, batch.transactionManager)
                    .reader(new ListItemReader<>(List.of("a", "b")))
                    .writer(chunk -> {
                        if (attempts.incrementAndGet() == 1) {
                            batch.jdbc.queryForObject("SELECT 1 / 0", Integer.class);
                        }
                        chunk.forEach(item -> batch.jdbc.update("INSERT INTO items VALUES (?)", item));
                    })
                    .faultTolerant()
                    .retry(DataAccessException.class)
                    .retryLimit(3)
                    .build();
            JobExecution execution = batch.run(step);
            StepExecution stepExecution = execution.getStepExecutions().iterator().next();
            Evidence.record("retry after a failed SQL statement", execution.getStatus() + ", attempts " + attempts
                    + ", rows " + batch.itemCount() + ", rollbacks " + stepExecution.getRollbackCount()
                    + rootCause(stepExecution));
            assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
            assertThat(batch.itemCount()).isEqualTo(2);
        }
    }

    /** The first attempt inserts one of two rows, then fails without breaking the transaction. */
    @Test
    void retryAfterAPartialWrite() throws Exception {
        try (BatchFixture batch = new BatchFixture()) {
            AtomicInteger attempts = new AtomicInteger();
            Step step = new StepBuilder("step", batch.jobRepository)
                    .<String, String>chunk(10, batch.transactionManager)
                    .reader(new ListItemReader<>(List.of("a", "b")))
                    .writer(chunk -> {
                        boolean firstAttempt = attempts.incrementAndGet() == 1;
                        for (String item : chunk) {
                            batch.jdbc.update("INSERT INTO items VALUES (?)", item);
                            if (firstAttempt) {
                                throw new FlakyServiceException();
                            }
                        }
                    })
                    .faultTolerant()
                    .retry(FlakyServiceException.class)
                    .retryLimit(3)
                    .build();
            JobExecution execution = batch.run(step);
            List<String> rows = batch.jdbc.queryForList("SELECT name FROM items ORDER BY name", String.class);
            Evidence.record("retry after a partial write of [a, b]", execution.getStatus() + ", rows " + rows);
            assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
            assertThat(rows).containsExactly("a", "b");
        }
    }

    @Test
    void anExceptionInAListener() throws Exception {
        try (BatchFixture batch = new BatchFixture()) {
            Step step = new StepBuilder("step", batch.jobRepository)
                    .<String, String>chunk(10, batch.transactionManager)
                    .reader(new ListItemReader<>(List.of("a", "b", "c")))
                    .processor(item -> item)
                    .writer(chunk -> chunk.forEach(item -> batch.jdbc.update("INSERT INTO items VALUES (?)", item)))
                    .listener(new ItemProcessListener<String, String>() {
                        @Override
                        public void afterProcess(String item, String result) {
                            if (item.equals("b")) {
                                throw new IllegalStateException("audit log unavailable");
                            }
                        }
                    })
                    .faultTolerant()
                    .skip(Exception.class)
                    .skipLimit(5)
                    .build();
            JobExecution execution = batch.run(step);
            StepExecution stepExecution = execution.getStepExecutions().iterator().next();
            Evidence.record("ItemProcessListener throws with skip(Exception.class)", execution.getStatus() + ", skipped "
                    + stepExecution.getSkipCount() + ", rows " + batch.itemCount() + rootCause(stepExecution));
            assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        }
    }

    @Test
    void chunkListenerCallbacksAndTheTransaction() throws Exception {
        try (BatchFixture batch = new BatchFixture()) {
            ChunkListener listener = new ChunkListener() {
                @Override
                public void beforeChunk(ChunkContext context) {
                    Evidence.record("ChunkListener.beforeChunk", transaction());
                }

                @Override
                public void afterChunk(ChunkContext context) {
                    Evidence.record("ChunkListener.afterChunk", transaction());
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                    throw new IllegalStateException("notification failed");
                }
            };
            Step step = new StepBuilder("step", batch.jobRepository)
                    .<String, String>chunk(10, batch.transactionManager)
                    .reader(new ListItemReader<>(List.of("a", "b")))
                    .writer(chunk -> chunk.forEach(item -> batch.jdbc.update("INSERT INTO items VALUES (?)", item)))
                    .listener(listener)
                    .build();
            JobExecution execution = batch.run(step);
            Evidence.record("ChunkListener.afterChunk throws", execution.getStatus() + ", rows " + batch.itemCount());
            assertThat(batch.itemCount()).isEqualTo(2);
        }
    }

    private static String transaction() {
        return TransactionSynchronizationManager.isActualTransactionActive() ? "in transaction" : "no transaction";
    }

    private static String rootCause(StepExecution stepExecution) {
        return stepExecution.getFailureExceptions().stream().findFirst().map(failure -> {
            StringBuilder chain = new StringBuilder(", failure: ");
            for (Throwable t = failure; t != null; t = t.getCause()) {
                chain.append(t.getClass().getSimpleName()).append(t.getCause() != null ? " <- " : ": " + t.getMessage());
            }
            return chain.toString();
        }).orElse("");
    }
}
