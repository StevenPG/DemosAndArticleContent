package com.example.queue.jobs;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** N threads that claim, run and complete jobs. No connection or lock is held while a job runs. */
public class JobWorkers implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(JobWorkers.class);

    public record Settings(int threads, int batch, Duration lease, Duration poll, Duration firstRetry) {
        public static Settings of(int threads, int batch) {
            return new Settings(threads, batch, Duration.ofSeconds(60), Duration.ofMillis(100), Duration.ofSeconds(1));
        }
    }

    private final JobRepository jobs;
    private final JobHandler handler;
    private final Settings settings;
    private final JobSignal signal;
    private final List<Thread> threads = new ArrayList<>();
    private volatile boolean running = true;

    public JobWorkers(JobRepository jobs, JobHandler handler, Settings settings, JobSignal signalOrNull) {
        this.jobs = jobs;
        this.handler = handler;
        this.settings = settings;
        this.signal = signalOrNull;
        for (int i = 0; i < settings.threads(); i++) {
            threads.add(Thread.ofPlatform().name("job-worker-" + i).start(this::loop));
        }
    }

    private void loop() {
        while (running) {
            try {
                List<Job> claimed = jobs.claim(settings.batch(), settings.lease());
                if (claimed.isEmpty()) {
                    idle();
                } else {
                    run(claimed);
                }
            } catch (InterruptedException e) {
                return;
            } catch (Exception e) {
                // The database is unreachable or the claim failed. Whatever we held comes back when its lease ends.
                log.warn("Worker error, backing off: {}", e.toString());
                try {
                    Thread.sleep(1_000);
                } catch (InterruptedException stop) {
                    return;
                }
            }
        }
    }

    private void run(List<Job> claimed) throws InterruptedException {
        List<Job> done = new ArrayList<>(claimed.size());
        for (Job job : claimed) {
            try {
                handler.handle(job);
                done.add(job);
            } catch (InterruptedException e) {
                throw e;
            } catch (Exception e) {
                jobs.fail(job, e.toString(), backoff(job.attempts()));
            }
        }
        if (done.size() == 1) {
            if (!jobs.complete(done.getFirst())) {
                log.warn("Job {} finished after its lease ran out, so it ran more than once", done.getFirst().id());
            }
        } else if (!done.isEmpty() && jobs.completeAll(done) < done.size()) {
            log.warn("Part of a batch finished after its lease ran out, so it ran more than once");
        }
    }

    /** Exponential, plus up to 50% jitter so that jobs that failed together don't retry together. */
    private Duration backoff(int attempts) {
        long base = settings.firstRetry().toMillis() << Math.min(attempts - 1, 12);
        return Duration.ofMillis(base + ThreadLocalRandom.current().nextLong(base / 2 + 1));
    }

    /** Random between 50% and 150%, so that idle workers spread out instead of all polling at the same moment. */
    private void idle() throws InterruptedException {
        long poll = settings.poll().toMillis();
        long millis = poll / 2 + ThreadLocalRandom.current().nextLong(poll + 1);
        if (signal != null) {
            signal.await(millis);
        } else {
            Thread.sleep(millis);
        }
    }

    @Override
    public void close() {
        running = false;
        for (Thread t : threads) {
            try {
                t.join(5_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            t.interrupt();
        }
    }
}
