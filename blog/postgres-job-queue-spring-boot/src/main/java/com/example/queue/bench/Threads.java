package com.example.queue.bench;

import java.util.ArrayList;
import java.util.List;

final class Threads {

    interface Step {
        void run() throws Exception;
    }

    private Threads() {}

    static AutoCloseable loop(int threads, Step step) {
        var running = new java.util.concurrent.atomic.AtomicBoolean(true);
        List<Thread> all = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            all.add(Thread.ofPlatform().start(() -> {
                while (running.get()) {
                    try {
                        step.run();
                    } catch (InterruptedException e) {
                        return;
                    } catch (Exception e) {
                        if (running.get()) {
                            throw new IllegalStateException(e);
                        }
                    }
                }
            }));
        }
        return () -> {
            running.set(false);
            for (Thread t : all) {
                t.join(5_000);
                t.interrupt();
            }
        };
    }
}
