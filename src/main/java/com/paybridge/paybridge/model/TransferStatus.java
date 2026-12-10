package com.paybridge.paybridge.model;

/** The four statuses permitted by the {@code chk_transfers_status} database constraint. */
public enum TransferStatus {
    PENDING,
    PAID,
    FAILED,
    CANCELLED
}
