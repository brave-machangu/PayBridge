package com.paybridge.paybridge.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Queries on customers and the recipients each customer has saved. */
@Repository
public class CustomerRepository {

    private final JdbcTemplate jdbcTemplate;

    public CustomerRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public boolean existsById(long customerId) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM customers WHERE id = ?)",
                Boolean.class, customerId));
    }

    public boolean hasRecipient(long customerId, long recipientId) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM recipients WHERE id = ? AND customer_id = ?)",
                Boolean.class, recipientId, customerId));
    }
}
