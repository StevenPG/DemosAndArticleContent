package com.example.orders;

import java.util.List;
import java.util.stream.StreamSupport;

import io.micrometer.core.instrument.MeterRegistry;

/** Names of the spring.batch meters that recorded something. Unused ones can leak in from the static registry. */
final class BatchMeters {

    static List<String> in(MeterRegistry registry) {
        return registry.getMeters()
            .stream()
            .filter(meter -> StreamSupport.stream(meter.measure().spliterator(), false).anyMatch(m -> m.getValue() > 0))
            .map(meter -> meter.getId().getName())
            .filter(name -> name.startsWith("spring.batch"))
            .distinct()
            .sorted()
            .toList();
    }

    private BatchMeters() {
    }
}
