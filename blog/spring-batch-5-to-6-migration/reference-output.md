# Reference output

Printed by `scripts/show-evidence.sh` after `./gradlew test` in a clean clone on 2026-12-23. JDK 17.0.17, Spring Boot 3.5.16
and 4.2.1, Spring Batch 5.2.6 and 6.1.1, PostgreSQL 18.7. The order of the lines changes between runs.

```text
== batch5-job
Boot with Actuator, meters => [spring.batch.chunk.write, spring.batch.item.process, spring.batch.item.read, spring.batch.job, spring.batch.job.launch.count, spring.batch.step]
Own class in the default ExecutionContext serializer => {checkpoint=Checkpoint[file=orders.csv, line=10]}
Jackson 2 execution context => {"@class":"java.util.LinkedHashMap","orderReader.read.count":10,"lastId":["java.lang.Long",42],"runDate":["java.time.LocalDate",[2026,12,1]]}
retry after a failed SQL statement => COMPLETED, attempts 2, rows 2, rollbacks 1
ChunkListener.beforeChunk => in transaction
ChunkListener.afterChunk => no transaction
ChunkListener.afterChunk throws => FAILED, rows 2
retryLimit(3), writer always fails: write attempts => 3
retry after a partial write of [a, b] => COMPLETED, rows [a, b]
ItemProcessListener throws with skip(Exception.class) => COMPLETED, skipped 1, rows 2
retryLimit(3), processor always fails: process attempts => 3
No Boot, Metrics.globalRegistry only, meters => [spring.batch.chunk.write, spring.batch.item.process, spring.batch.item.read, spring.batch.job.launch.count]

== batch6-job
Boot with Actuator, meters => [spring.batch.chunk.write, spring.batch.item.process, spring.batch.item.read, spring.batch.job, spring.batch.job.launch.count, spring.batch.step]
javac on the Batch 5 job after rewrite-imports.sh => [OrderImportJobConfiguration.java:40: warning: [removal] <I,O>chunk(int,PlatformTransactionManager) in StepBuilder has been deprecated and marked for removal]
javac on taskExecutor(TaskExecutor) =>
  /Snippet.java:6: error: incompatible types: TaskExecutor cannot be converted to AsyncTaskExecutor
          new StepBuilder("step", jobRepository).<String, String>chunk(10).taskExecutor(taskExecutor);
                                                                                        ^
  Note: Some messages have been simplified; recompile with -Xdiags:verbose to get full output
  1 error
javac on FlatFileItemReaderBuilder<T> b = ....targetType(...) with 6.1 =>
  /Snippet.java:3: error: incompatible types: TargetTypeStage<String> cannot be converted to FlatFileItemReaderBuilder<String>
      FlatFileItemReaderBuilder<String> builder = new FlatFileItemReaderBuilder<String>().targetType(String.class);
                                                                                                    ^
  1 error
On FaultTolerantStepBuilder but not on ChunkOrientedStepBuilder => [backOffPolicy, chunk, chunkOperations, exceptionHandler, keyGenerator, noRetry, noRollback, noSkip, readerIsTransactionalQueue, retryContextCache, stepOperations]
javac on AsyncItemProcessor in both packages =>
  /Snippet.java:2: warning: [deprecation] AsyncItemProcessor in org.springframework.batch.integration.async has been deprecated
      org.springframework.batch.integration.async.AsyncItemProcessor<String, String> old;
                                                 ^
  1 warning
javac on @EnableBatchProcessing(dataSourceRef = ...) =>
  /Snippet.java:2: error: cannot find symbol
  @EnableBatchProcessing(dataSourceRef = "batchDataSource")
                         ^
    symbol:   method dataSourceRef()
    location: @interface EnableBatchProcessing
  1 error
javac on JobLauncher, JobExplorer, JobLauncherTestUtils =>
  /Snippet.java:5: warning: [removal] JobLauncher in org.springframework.batch.core.launch has been deprecated and marked for removal
      JobLauncher launcher;
      ^
  /Snippet.java:6: warning: [removal] JobExplorer in org.springframework.batch.core.repository.explore has been deprecated and marked for removal
      JobExplorer explorer;
      ^
  /Snippet.java:7: warning: [removal] JobLauncherTestUtils in org.springframework.batch.test has been deprecated and marked for removal
      JobLauncherTestUtils utils;
      ^
  3 warnings
javac on the unchanged Batch 5 job => [27 errors] [package org.springframework.batch.repeat does not exist, package org.springframework.batch.item does not exist, package org.springframework.batch.item.database does not exist, package org.springframework.batch.item.database.builder does not exist, package org.springframework.batch.item.file does not exist, package org.springframework.batch.item.file.builder does not exist]
javac on chunk(10, transactionManager) =>
  /Snippet.java:8: warning: [removal] <I,O>chunk(int,PlatformTransactionManager) in StepBuilder has been deprecated and marked for removal
              .<String, String>chunk(10, transactionManager)
              ^
    where I,O are type-variables:
      I extends Object declared in method <I,O>chunk(int,PlatformTransactionManager)
      O extends Object declared in method <I,O>chunk(int,PlatformTransactionManager)
  1 warning
Incrementer, jobOperator.start(job, {runDate, run.id=7}) used => {JobParameter{name='run.id', value=1, type=class java.lang.Long, identifying=true}}
Incrementer, jobOperator.run(job, {runDate, run.id=7}) used => {JobParameter{name='runDate', value=2026-12-01, type=class java.lang.String, identifying=true},JobParameter{name='run.id', value=7, type=class java.lang.Long, identifying=true}}
@EnableBatchProcessing alone, with a DataSource bean => ResourcelessJobRepository
DefaultBatchConfiguration subclass, with a DataSource bean => ResourcelessJobRepository
JobLauncher bean names => jobOperator
JobExplorer bean names => jobRepository
Batch 5 Jackson 2 context read by JacksonExecutionContextStringSerializer (Jackson 3) => {@class=java.util.LinkedHashMap (String), lastId=42 (Long), orderReader.read.count=10 (Integer), runDate=2026-12-01 (LocalDate)}
Batch 5 Jackson 2 context read by Jackson2ExecutionContextStringSerializer => {lastId=42 (Long), orderReader.read.count=10 (Integer), runDate=2026-12-01 (LocalDate)}
Own class in the default ExecutionContext serializer => java.lang.IllegalArgumentException: Failed to deserialize object <- java.io.InvalidClassException: filter status: REJECTED
Own class after setObjectInputFilter => {checkpoint=Checkpoint[file=orders.csv, line=10]}
afterChunk(ChunkContext) calls for 2 chunks, chunk(1) => 0
afterChunk(ChunkContext) calls for 2 chunks, chunk(1, transactionManager) => 3
retry after a failed SQL statement => FAILED, attempts 4, rows 0, rollbacks 1, failure: FatalStepExecutionException <- RetryException <- UncategorizedSQLException <- PSQLException <- PSQLException: ERROR: division by zero
skip after a failed SQL statement => COMPLETED, rows 2, skipped 0
ChunkListener.beforeChunk => in transaction
ChunkListener.afterChunk => in transaction
ChunkListener.afterChunk throws => FAILED, rows 0
retryLimit(3), writer always fails: write attempts => 4
retryLimit(3) with chunk(10, transactionManager): write attempts => 3
retry after a partial write of [a, b] => COMPLETED, rows [a, a, b]
ItemProcessListener throws with skip(Exception.class) => FAILED, skipped 0, rows 0, failure: FatalStepExecutionException <- IllegalStateException: audit log unavailable
retryLimit(3), processor always fails: process attempts => 4
No Boot, ObservationRegistry bean, meters => [spring.batch.chunk.write, spring.batch.item.process, spring.batch.item.read, spring.batch.job, spring.batch.job.launch.count, spring.batch.step]
No Boot, Metrics.globalRegistry only, meters => []
Bean injected for JobLauncherTestUtils => JobOperatorTestUtils
jobLauncherTestUtils.launchJob(parameters) => works

== upgrade-test
Batch 6 on the Batch 5 schema
  Caused by: org.postgresql.util.PSQLException: ERROR: relation "batch_job_instance_seq" does not exist
  after migration-postgresql.sql: exit 0
  job_instance_id, run_date, status, job_key | 1, 2026-12-01, COMPLETED, 0112149640799c98162367495d8f5cde | 2, 2026-12-02, COMPLETED, e1d4e8fa3370276fa467a6b79278a064

RunIdIncrementer plus runDate=2026-12-03 on the command line
  2026-12-23T14:00:00.241-05:00  WARN 24590 --- [orders] [           main] o.s.b.c.l.s.TaskExecutorJobOperator      : Attempting to launch job: [dailyReportJob] which defines an incrementer with additional parameters: [{JobParameter{name='runDate', value=2026-12-03, type=class java.time.LocalDate, identifying=true}}]. Additional parameters will be ignored.
  batch, run_date | batch 5, 2026-12-01 | batch 5, 2026-12-02 | batch 6, 2026-12-02

initialize-schema=always instead of the migration
  exit 1
  ]; ERROR: duplicate key value violates unique constraint "batch_job_instance_pkey"
  Detail: Key (job_instance_id)=(1) already exists.
  sequencename, last_value | batch_job_execution_seq, 2 | batch_job_instance_seq, 1 | batch_job_seq, 2

SPRING_BATCH_JDBC_SCHEMA_LEGACY=true
  2026-12-23T13:59:58.603-05:00  INFO 24386 --- [orders] [           main] o.s.b.c.r.s.JobRepositoryFactoryBean     : Using legacy name for job instance incrementer: JOB_SEQ
  5, then 6, then 5 again: job_instance_id | 1 | 2 | 3

spring-boot-starter-batch on Boot 4.2, same runDate twice
  exit codes 0 and 0, batch_job_execution rows 0, orders rows 40

Batch 5 run failed at order 13, Batch 6 run with the same runDate
  unfinished before the upgrade: job_name, job_instance_id, job_execution_id, status | orderImportJob, 1, 1, FAILED
  orders rows 30 (20 expected)
  job_instance_id, job_execution_id, status, read_count, write_count | 1, 1, FAILED, 15, 10 | 2, 2, COMPLETED, 20, 20

Same runDate again after a completed run
  Batch 5: Caused by: org.springframework.batch.core.repository.JobInstanceAlreadyCompleteException: A job instance already exists and is complete for identifying parameters={'runDate':'{value=2026-12-01, type=class java.time.LocalDate, identifying=true}'}.  If you want to run this job again, change the parameters.
  Batch 6: exit 0, orders rows 40 (20 expected)
  job_instance_id, job_name, job_key | 1, orderImportJob, 0112149640799c98162367495d8f5cde | 2, orderImportJob, c1c1ae3e277650c2d2a631e95ada02fd

After migrating JOB_KEY
  2026-12-23T14:00:03.603-05:00  INFO 24823 --- [orders] [           main] com.example.orders.JobKeyMigration       : Job keys migrated: 2, left alone: 0
  job_instance_id, job_execution_id, status, read_count, write_count | 1, 1, COMPLETED, 20, 20 | 2, 2, FAILED, 15, 10 | 2, 3, COMPLETED, 10, 10
  completed runDate again: Caused by: org.springframework.batch.core.launch.JobInstanceAlreadyCompleteException: A job instance already exists and is complete for identifying parameters={JobParameter{name='runDate', value=2026-12-01, type=class java.time.LocalDate, identifying=true}}.  If you want to run this job again, change the parameters.


```
