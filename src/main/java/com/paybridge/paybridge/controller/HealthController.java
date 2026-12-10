package com.paybridge.paybridge.controller;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.paybridge.paybridge.dto.HealthResponse;

@RestController
public class HealthController {

    private final JdbcTemplate jdbcTemplate;

    public HealthController(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Returns {"status":"ok"} once the database answers a trivial query. If the database cannot be
     * reached, GlobalExceptionHandler turns the connection failure into HTTP 503.
     */
    @GetMapping("/health")
    public HealthResponse health() {
        jdbcTemplate.queryForObject("SELECT 1", Integer.class);
        return new HealthResponse("ok");
    }
}
