package com.paybridge.paybridge.repository;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import com.paybridge.paybridge.model.Transfer;
import com.paybridge.paybridge.model.TransferStatus;

@Repository
public class TransferRepository {

    private static final String COLUMNS =
            "id, customer_id, recipient_id, amount, fee, total, status, created_at";

    private static final String SELECT_TRANSFERS = "SELECT " + COLUMNS + " FROM transfers";

    private static final RowMapper<Transfer> TRANSFER_MAPPER = (rs, rowNum) -> new Transfer(
            rs.getLong("id"),
            rs.getLong("customer_id"),
            rs.getLong("recipient_id"),
            rs.getBigDecimal("amount"),
            rs.getBigDecimal("fee"),
            rs.getBigDecimal("total"),
            TransferStatus.valueOf(rs.getString("status")),
            rs.getObject("created_at", OffsetDateTime.class));

    private final JdbcTemplate jdbcTemplate;

    public TransferRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** Inserts a transfer and returns the stored row, including the generated id and created_at. */
    public Transfer insert(long customerId, long recipientId, BigDecimal amount,
                           BigDecimal fee, BigDecimal total, TransferStatus status) {
        return jdbcTemplate.queryForObject(
                "INSERT INTO transfers (customer_id, recipient_id, amount, fee, total, status) "
                        + "VALUES (?, ?, ?, ?, ?, ?) RETURNING " + COLUMNS,
                TRANSFER_MAPPER, customerId, recipientId, amount, fee, total, status.name());
    }

    public Optional<Transfer> findById(long id) {
        return jdbcTemplate.query(SELECT_TRANSFERS + " WHERE id = ?", TRANSFER_MAPPER, id)
                .stream()
                .findFirst();
    }

    /**
     * Cancels the transfer only if it is still PENDING, in one atomic statement.
     * Returns empty when the transfer does not exist or is no longer PENDING.
     */
    public Optional<Transfer> cancelIfPending(long id) {
        return jdbcTemplate.query(
                        "UPDATE transfers SET status = ? WHERE id = ? AND status = ? RETURNING " + COLUMNS,
                        TRANSFER_MAPPER,
                        TransferStatus.CANCELLED.name(), id, TransferStatus.PENDING.name())
                .stream()
                .findFirst();
    }

    /** Lists a customer's transfers newest first, optionally filtered by status (null means all). */
    public List<Transfer> findByCustomerId(long customerId, TransferStatus status) {
        String newestFirst = " ORDER BY created_at DESC, id DESC";
        if (status == null) {
            return jdbcTemplate.query(
                    SELECT_TRANSFERS + " WHERE customer_id = ?" + newestFirst,
                    TRANSFER_MAPPER, customerId);
        }
        return jdbcTemplate.query(
                SELECT_TRANSFERS + " WHERE customer_id = ? AND status = ?" + newestFirst,
                TRANSFER_MAPPER, customerId, status.name());
    }
}
