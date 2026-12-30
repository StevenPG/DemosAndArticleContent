package com.example.queue.bench;

import java.util.List;
import java.util.function.Consumer;

/** One queue implementation, reduced to what the benchmark needs. */
interface Contender {

    /** Starts from an empty queue. */
    void reset() throws Exception;

    /** Returns once the job is stored as durably as this contender promises. */
    void enqueue(String payload) throws Exception;

    void enqueueAll(List<String> payloads) throws Exception;

    AutoCloseable startWorkers(int workers, Consumer<String> handler) throws Exception;

    /** The table behind the queue, or null when it is not a Postgres table. */
    default String table() {
        return null;
    }
}
