package com.example.queue.orders;

import com.example.queue.jobs.JobRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrderService {

    private final JdbcTemplate jdbc;
    private final JobRepository jobs;

    public OrderService(JdbcTemplate jdbc, JobRepository jobs) {
        this.jdbc = jdbc;
        this.jobs = jobs;
    }

    /** The order and its job commit together or not at all. */
    @Transactional
    public long place(String customer) {
        long orderId = jdbc.queryForObject(
                "INSERT INTO orders (customer) VALUES (?) RETURNING id", Long.class, customer);
        jobs.enqueue("{\"type\": \"send-confirmation\", \"orderId\": " + orderId + "}");
        return orderId;
    }
}
