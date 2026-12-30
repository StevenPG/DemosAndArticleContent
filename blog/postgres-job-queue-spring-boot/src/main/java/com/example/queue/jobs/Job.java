package com.example.queue.jobs;

/** A claimed job. {@code attempts} counts this attempt, and doubles as the proof that we still own the lease. */
public record Job(long id, String payload, int attempts, int maxAttempts) {}
