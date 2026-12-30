package com.example.queue.bench;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AlterConfigOp;
import org.apache.kafka.clients.admin.ConfigEntry;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.config.ConfigResource;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.DefaultShareConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ConcurrentMessageListenerContainer;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.MessageListener;
import org.springframework.kafka.listener.ShareKafkaMessageListenerContainer;

/** Kafka through spring-kafka. Client settings are the defaults unless they are set here. */
final class KafkaContender implements Contender {

    /** The client default since Kafka 4.0. */
    static final int DEFAULT_LINGER = 5;

    enum Mode { GROUP_COMMIT_PER_BATCH, GROUP_COMMIT_PER_RECORD, SHARE_GROUP }

    static final int PARTITIONS = Integer.getInteger("kafka.partitions", 16);

    private final String servers;
    private final Mode mode;
    private final boolean fsyncEveryWrite;
    private final int lingerMillis;
    private DefaultKafkaProducerFactory<String, String> producers;
    private KafkaTemplate<String, String> template;
    private String topic;
    private int next;

    KafkaContender(String servers, Mode mode, boolean fsyncEveryWrite, int lingerMillis) {
        this.servers = servers;
        this.mode = mode;
        this.fsyncEveryWrite = fsyncEveryWrite;
        this.lingerMillis = lingerMillis;
        newProducer();
    }

    private void newProducer() {
        if (producers != null) {
            producers.destroy();
        }
        producers = new DefaultKafkaProducerFactory<>(Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, servers,
                ProducerConfig.ACKS_CONFIG, "all",
                ProducerConfig.LINGER_MS_CONFIG, lingerMillis,
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class));
        template = new KafkaTemplate<>(producers);
    }

    long bytesOnDisk() throws Exception {
        try (Admin admin = Admin.create(Map.of("bootstrap.servers", servers))) {
            return admin.describeLogDirs(List.of(1)).allDescriptions().get().get(1).values().stream()
                    .flatMap(dir -> dir.replicaInfos().entrySet().stream())
                    .filter(e -> e.getKey().topic().equals(topic))
                    .mapToLong(e -> e.getValue().size())
                    .sum();
        }
    }

    /** For the crash test, where two processes share one topic. */
    void useTopic(String name) {
        this.topic = name;
    }

    String topic() {
        return topic;
    }

    @Override
    public void reset() throws Exception {
        try (Admin admin = Admin.create(Map.of("bootstrap.servers", servers))) {
            var old = admin.listTopics().names().get().stream().filter(t -> t.startsWith("jobs")).toList();
            admin.deleteTopics(old).all().get();
        }
        create("jobs-" + System.currentTimeMillis());
    }

    void create(String name) throws Exception {
        useTopic(name);
        Map<String, String> config = new HashMap<>();
        if (fsyncEveryWrite) {
            config.put("flush.messages", "1");
        }
        try (Admin admin = Admin.create(Map.of("bootstrap.servers", servers))) {
            admin.createTopics(List.of(new NewTopic(topic, PARTITIONS, (short) 1).configs(config))).all().get();
            if (mode == Mode.SHARE_GROUP) {
                // Share groups start at "latest" by default, and it is a group setting, not a client one.
                admin.incrementalAlterConfigs(Map.of(
                        new ConfigResource(ConfigResource.Type.GROUP, topic),
                        List.of(new AlterConfigOp(new ConfigEntry("share.auto.offset.reset", "earliest"),
                                AlterConfigOp.OpType.SET)))).all().get();
            }
            awaitLeaders(admin);
        }
        newProducer();
        template.partitionsFor(topic);
    }

    /** createTopics returns before every partition accepts writes. Producing earlier measures retries. */
    private void awaitLeaders(Admin admin) throws Exception {
        Map<TopicPartition, OffsetSpec> latest = new HashMap<>();
        for (int p = 0; p < PARTITIONS; p++) {
            latest.put(new TopicPartition(topic, p), OffsetSpec.latest());
        }
        for (int attempt = 0; ; attempt++) {
            try {
                admin.listOffsets(latest).all().get(5, TimeUnit.SECONDS);
                Thread.sleep(500);
                return;
            } catch (ExecutionException | TimeoutException e) {
                if (attempt == 50) {
                    throw e;
                }
                Thread.sleep(100);
            }
        }
    }

    @Override
    public void enqueue(String payload) throws Exception {
        template.send(topic, payload).get(30, TimeUnit.SECONDS);
    }

    @Override
    public void enqueueAll(List<String> payloads) throws Exception {
        // Spread evenly, so that a drain never waits on one crowded partition.
        List<CompletableFuture<?>> sent = new ArrayList<>(payloads.size());
        synchronized (this) {
            for (String p : payloads) {
                sent.add(template.send(topic, next++ % PARTITIONS, null, p));
            }
        }
        template.flush();
        for (var f : sent) {
            f.get(30, TimeUnit.SECONDS);
        }
    }

    @Override
    public AutoCloseable startWorkers(int workers, Consumer<String> handler) {
        Map<String, Object> config = new HashMap<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, servers,
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class));
        var properties = new ContainerProperties(topic);
        properties.setGroupId(topic);
        properties.setMessageListener((MessageListener<String, String>) r -> handler.accept(r.value()));

        if (mode == Mode.SHARE_GROUP) {
            var container = new ShareKafkaMessageListenerContainer<>(
                    new DefaultShareConsumerFactory<String, String>(config), properties);
            container.setConcurrency(workers);
            container.start();
            return container::stop;
        }
        config.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        properties.setAckMode(mode == Mode.GROUP_COMMIT_PER_RECORD
                ? ContainerProperties.AckMode.RECORD : ContainerProperties.AckMode.BATCH);
        var container = new ConcurrentMessageListenerContainer<>(
                new DefaultKafkaConsumerFactory<String, String>(config), properties);
        container.setConcurrency(workers);
        container.start();
        return container::stop;
    }
}
