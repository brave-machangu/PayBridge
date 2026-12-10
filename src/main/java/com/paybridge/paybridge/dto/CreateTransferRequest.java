package com.paybridge.paybridge.dto;

import java.math.BigDecimal;

/** Request body for {@code POST /transfers}. Fields are nullable so missing values can be reported. */
public record CreateTransferRequest(Long customerId, Long recipientId, BigDecimal amount) {
}
