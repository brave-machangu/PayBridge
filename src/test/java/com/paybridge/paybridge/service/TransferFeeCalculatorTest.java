package com.paybridge.paybridge.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class TransferFeeCalculatorTest {

    private final TransferFeeCalculator calculator = new TransferFeeCalculator();

    @ParameterizedTest(name = "amount {0} -> fee {1}")
    @CsvSource({
            "10.00, 2.00",
            "50.00, 2.00",
            "66.67, 2.00",
            "100.00, 3.00",
            "1000.00, 30.00"
    })
    void calculatesAssessmentFees(String amount, String expectedFee) {
        BigDecimal fee = calculator.calculateFee(new BigDecimal(amount));

        // BigDecimal.equals compares both value and scale, so 2.00 does not equal 2.0.
        assertEquals(new BigDecimal(expectedFee), fee);
        assertEquals(2, fee.scale());
    }

    @Test
    void roundsHalfUpToTwoDecimalPlaces() {
        // 75.50 * 0.03 = 2.2650: HALF_UP gives 2.27 (HALF_EVEN would give 2.26).
        BigDecimal fee = calculator.calculateFee(new BigDecimal("75.50"));

        assertEquals(new BigDecimal("2.27"), fee);
    }

    @Test
    void rejectsNullAmount() {
        NullPointerException exception =
                assertThrows(NullPointerException.class, () -> calculator.calculateFee(null));

        assertEquals("amount must not be null", exception.getMessage());
    }
}
