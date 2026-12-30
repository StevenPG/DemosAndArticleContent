package com.example.queue.jobs;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.postgresql.PGConnection;

/**
 * Optional: wakes idle workers through LISTEN/NOTIFY. It only shortens the wait. Polling still finds jobs whose
 * notification was missed, retries that became due and leases that ran out.
 */
public class JobSignal implements AutoCloseable {

    private final Semaphore wakeups = new Semaphore(0);
    private final Thread thread;
    private volatile boolean running = true;

    /** Needs its own connection: a pooled one would lose its LISTEN when it goes back to the pool. */
    public JobSignal(String url, String user, String password) {
        thread = Thread.ofPlatform().daemon().name("job-listen").start(() -> {
            while (running) {
                try (Connection c = DriverManager.getConnection(url, user, password)) {
                    c.createStatement().execute("LISTEN job");
                    while (running) {
                        var received = c.unwrap(PGConnection.class).getNotifications(1_000);
                        if (received != null && received.length > 0) {
                            wakeups.release(received.length);
                        }
                    }
                } catch (Exception e) {
                    sleep(1_000);
                }
            }
        });
    }

    void await(long millis) throws InterruptedException {
        wakeups.tryAcquire(millis, TimeUnit.MILLISECONDS);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void close() {
        running = false;
        thread.interrupt();
    }
}
