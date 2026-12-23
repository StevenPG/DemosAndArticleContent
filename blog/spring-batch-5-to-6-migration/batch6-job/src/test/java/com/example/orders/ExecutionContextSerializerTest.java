package com.example.orders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputFilter;
import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;
import org.springframework.batch.core.repository.ExecutionContextSerializer;
import org.springframework.batch.core.repository.dao.DefaultExecutionContextSerializer;
import org.springframework.batch.core.repository.dao.Jackson2ExecutionContextStringSerializer;
import org.springframework.batch.core.repository.dao.JacksonExecutionContextStringSerializer;

class ExecutionContextSerializerTest {

    record Checkpoint(String file, long line) implements Serializable {
    }

    @Test
    @SuppressWarnings("removal")
    void readingAContextThatBatch5WroteWithJackson2() throws Exception {
        String json = Files.readString(Path.of("../shared/batch5-jackson2-context.json")).strip();
        Evidence.record("Batch 5 Jackson 2 context read by JacksonExecutionContextStringSerializer (Jackson 3)",
                read(new JacksonExecutionContextStringSerializer(), json));
        Evidence.record("Batch 5 Jackson 2 context read by Jackson2ExecutionContextStringSerializer",
                read(new Jackson2ExecutionContextStringSerializer(), json));
    }

    @Test
    void ownClassInTheDefaultSerializer() throws Exception {
        DefaultExecutionContextSerializer serializer = new DefaultExecutionContextSerializer();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        serializer.serialize(Map.of("checkpoint", new Checkpoint("orders.csv", 10)), out);

        Throwable failure = catchThrowable(() -> serializer.deserialize(new ByteArrayInputStream(out.toByteArray())));
        Evidence.record("Own class in the default ExecutionContext serializer", failure + " <- " + failure.getCause());
        assertThat(failure).hasRootCauseInstanceOf(java.io.InvalidClassException.class);

        serializer.setObjectInputFilter(ObjectInputFilter.Config
            .createFilter("com.example.orders.*;" + DefaultExecutionContextSerializer.DEFAULT_FILTER_PATTERN));
        Map<String, Object> read = serializer.deserialize(new ByteArrayInputStream(out.toByteArray()));
        Evidence.record("Own class after setObjectInputFilter", read);
        assertThat(read).containsKey("checkpoint");
    }

    private static String read(ExecutionContextSerializer serializer, String json) {
        try {
            Map<String, String> typed = new TreeMap<>();
            serializer.deserialize(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)))
                .forEach((key, value) -> typed.put(key, value + " (" + value.getClass().getSimpleName() + ")"));
            return typed.toString();
        }
        catch (Exception ex) {
            return ex + " <- " + ex.getCause();
        }
    }
}
