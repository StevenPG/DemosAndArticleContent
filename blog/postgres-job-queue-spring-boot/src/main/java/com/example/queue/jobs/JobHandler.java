package com.example.queue.jobs;

@FunctionalInterface
public interface JobHandler {
    void handle(Job job) throws Exception;
}
