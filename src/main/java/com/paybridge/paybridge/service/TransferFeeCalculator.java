package com.paybridge.paybridge.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

import org.springframework.stereotype.Component;

/**
 * Calculates the fee for a USD transfer: {@code fee = max(2.00, amount * 0.03)}.
 *
 * <p>The result is rounded to two decimal places using {@link RoundingMode#HALF_UP}.
 * Amount range validation (USD 10.00 to 1,000.00) is the caller's responsibility.
 */
@Component
public class TransferFeeCalculator {

    static final BigDecimal FEE_RATE = new BigDecimal("0.03");
    static final BigDecimal MINIMUM_FEE = new BigDecimal("2.00");
    private static final int MONEY_SCALE = 2;

    public BigDecimal calculateFee(BigDecimal amount) {
        Objects.requireNonNull(amount, "amount must not be null");

        BigDecimal percentageFee = amount.multiply(FEE_RATE);
        return percentageFee.max(MINIMUM_FEE).setScale(MONEY_SCALE, RoundingMode.HALF_UP);
    }
}
