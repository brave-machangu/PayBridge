package com.paybridge.paybridge.model;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

/** A persisted row of the {@code transfers} table. */
public record Transfer(
        long id,
        long customerId,
        long recipientId,
        BigDecimal amount,
        BigDecimal fee,
        BigDecimal total,
        TransferStatus status,
        OffsetDateTime createdAt
) {
}
