package com.example.orders;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.batch.core.repository.dao.DefaultExecutionContextSerializer;
import org.springframework.batch.core.repository.dao.Jackson2ExecutionContextStringSerializer;

class ExecutionContextSerializerTest {

    record Checkpoint(String file, long line) implements Serializable {
    }

    /** Keeps ../shared/batch5-jackson2-context.json honest. The Batch 6 module reads that file. */
    @Test
    void jackson2OutputIsTheSharedFile() throws Exception {
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("orderReader.read.count", 10);
        context.put("lastId", 42L);
        context.put("runDate", LocalDate.of(2026, 12, 1));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new Jackson2ExecutionContextStringSerializer().serialize(context, out);
        String json = out.toString(StandardCharsets.UTF_8);
        Evidence.record("Jackson 2 execution context", json);
        assertThat(json).isEqualTo(Files.readString(Path.of("../shared/batch5-jackson2-context.json")).strip());
    }

    @Test
    void ownClassInTheDefaultSerializer() throws Exception {
        DefaultExecutionContextSerializer serializer = new DefaultExecutionContextSerializer();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        serializer.serialize(Map.of("checkpoint", new Checkpoint("orders.csv", 10)), out);
        Map<String, Object> read = serializer.deserialize(new ByteArrayInputStream(out.toByteArray()));
        Evidence.record("Own class in the default ExecutionContext serializer", read);
        assertThat(read).containsKey("checkpoint");
    }
}
