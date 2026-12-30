package com.example.queue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.example.queue.orders.OrderService;
import com.example.queue.pgmq.PgmqClient;
import com.github.kagkarlsson.scheduler.SchedulerClient;
import com.github.kagkarlsson.scheduler.task.helper.OneTimeTask;
import com.github.kagkarlsson.scheduler.task.helper.Tasks;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Write an order, enqueue its job, then fail before the commit. What is left behind? */
@SpringBootTest(properties = "db-scheduler.enabled=true")
class RollbackTest {

    /** The starter builds a SchedulerClient that joins Spring's transactions. */
    @TestConfiguration
    static class SchedulerTask {
        static final OneTimeTask<Void> CONFIRM = Tasks.oneTime("confirm").execute((instance, context) -> {});

        @Bean
        OneTimeTask<Void> confirm() {
            return CONFIRM;
        }
    }

    @Autowired OrderService orders;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate transaction;
    @Autowired PgmqClient pgmq;
    @Autowired SchedulerClient scheduler;
    @Autowired KafkaTemplate<String, String> kafka;
    @Value("${spring.kafka.bootstrap-servers}") String kafkaServers;

    @BeforeEach
    void empty() {
        jdbc.execute("TRUNCATE job, job_dead, orders, scheduled_tasks");
    }

    @Test
    void handWrittenJobCommitsWithTheOrder() {
        orders.place("alice");
        assertThat(count("orders")).isEqualTo(1);
        assertThat(count("job")).isEqualTo(1);
    }

    @Test
    void handWrittenJobRollsBackWithTheOrder() {
        placeThenFail(() -> orders.place("alice"));
        report("hand-written", count("job"));
        assertThat(count("job")).isZero();
    }

    @Test
    void pgmqMessageRollsBackWithTheOrder() {
        assumeTrue(jdbc.queryForObject("SELECT to_regclass('pgmq.q_jobs') IS NOT NULL", Boolean.class));
        jdbc.execute("TRUNCATE pgmq.q_jobs");
        placeThenFail(() -> pgmq.send("jobs", "{\"orderId\": 1}"));
        report("pgmq", count("pgmq.q_jobs"));
        assertThat(count("pgmq.q_jobs")).isZero();
    }

    @Test
    void dbSchedulerTaskRollsBackWithTheOrder() {
        // An hour ahead, so that the running scheduler can't execute it and hide a failure.
        var later = Instant.now().plusSeconds(3600);
        scheduler.scheduleIfNotExists(SchedulerTask.CONFIRM.instance("kept"), later);
        placeThenFail(() -> scheduler.scheduleIfNotExists(SchedulerTask.CONFIRM.instance("rolled-back"), later));
        report("db-scheduler", count("scheduled_tasks") - 1);
        assertThat(jdbc.queryForList("SELECT task_instance FROM scheduled_tasks", String.class))
                .containsExactly("kept");
    }

    @Test
    void kafkaRecordSurvivesTheRollback() {
        String topic = "rollback-" + UUID.randomUUID();
        placeThenFail(() -> kafka.send(topic, "{\"orderId\": 1}").join());
        int records = 0;
        try (var consumer = new KafkaConsumer<>(Map.<String, Object>of(
                "bootstrap.servers", kafkaServers, "group.id", topic, "auto.offset.reset", "earliest"),
                new StringDeserializer(), new StringDeserializer())) {
            consumer.subscribe(List.of(topic));
            for (int i = 0; i < 20 && records == 0; i++) {
                records = consumer.poll(Duration.ofSeconds(1)).count();
            }
        }
        report("Kafka", records);
        assertThat(records).isEqualTo(1);
    }

    /**
     * A transactional producer makes spring-kafka tie its own transaction to the database one. It commits after the
     * database does, so a rollback works, but a crash between the two commits loses the record.
     */
    @Test
    void kafkaTransactionIsAbortedWithTheOrder() {
        String topic = "rollback-" + UUID.randomUUID();
        var factory = new DefaultKafkaProducerFactory<String, String>(Map.of(
                "bootstrap.servers", kafkaServers,
                "key.serializer", StringSerializer.class, "value.serializer", StringSerializer.class));
        factory.setTransactionIdPrefix(topic);
        var transactional = new KafkaTemplate<>(factory);
        placeThenFail(() -> transactional.send(topic, "rolled back").join());
        kafka.send(topic, "end").join(); // the topic has one partition, so everything before this has been read
        List<String> seen = new ArrayList<>();
        try (var consumer = new KafkaConsumer<>(Map.<String, Object>of(
                "bootstrap.servers", kafkaServers, "group.id", topic, "auto.offset.reset", "earliest",
                "isolation.level", "read_committed"),
                new StringDeserializer(), new StringDeserializer())) {
            consumer.subscribe(List.of(topic));
            for (int i = 0; i < 20 && !seen.contains("end"); i++) {
                consumer.poll(Duration.ofSeconds(1)).forEach(r -> seen.add(r.value()));
            }
        }
        factory.destroy();
        report("Kafka tx", seen.size() - 1);
        assertThat(seen).containsExactly("end");
    }

    private void placeThenFail(Runnable enqueue) {
        assertThatThrownBy(() -> transaction.executeWithoutResult(tx -> {
            jdbc.update("INSERT INTO orders (customer) VALUES ('bob')");
            enqueue.run();
            throw new IllegalStateException("payment declined");
        })).hasMessage("payment declined");
        assertThat(count("orders")).isZero();
    }

    private static void report(String queue, long left) {
        System.out.printf("after rollback: %-13s orders=0 jobs=%d%n", queue, left);
    }

    private long count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class);
    }
}
