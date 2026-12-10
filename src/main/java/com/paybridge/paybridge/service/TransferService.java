package com.paybridge.paybridge.service;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.paybridge.paybridge.dto.CreateTransferRequest;
import com.paybridge.paybridge.exception.InvalidRequestException;
import com.paybridge.paybridge.exception.InvalidTransferStateException;
import com.paybridge.paybridge.exception.NotFoundException;
import com.paybridge.paybridge.model.Transfer;
import com.paybridge.paybridge.model.TransferStatus;
import com.paybridge.paybridge.repository.CustomerRepository;
import com.paybridge.paybridge.repository.TransferRepository;

@Service
public class TransferService {

    static final BigDecimal MINIMUM_AMOUNT = new BigDecimal("10.00");
    static final BigDecimal MAXIMUM_AMOUNT = new BigDecimal("1000.00");
    private static final int MONEY_SCALE = 2;

    private final CustomerRepository customerRepository;
    private final TransferRepository transferRepository;
    private final TransferFeeCalculator feeCalculator;

    public TransferService(CustomerRepository customerRepository,
                           TransferRepository transferRepository,
                           TransferFeeCalculator feeCalculator) {
        this.customerRepository = customerRepository;
        this.transferRepository = transferRepository;
        this.feeCalculator = feeCalculator;
    }

    @Transactional
    public Transfer createTransfer(CreateTransferRequest request) {
        long customerId = required(request.customerId(), "customerId");
        long recipientId = required(request.recipientId(), "recipientId");
        BigDecimal amount = validAmount(required(request.amount(), "amount"));

        if (!customerRepository.existsById(customerId)) {
            throw new InvalidRequestException("Customer " + customerId + " does not exist");
        }
        if (!customerRepository.hasRecipient(customerId, recipientId)) {
            throw new InvalidRequestException(
                    "Recipient " + recipientId + " does not belong to customer " + customerId);
        }

        BigDecimal fee = feeCalculator.calculateFee(amount);
        BigDecimal total = amount.add(fee);
        return transferRepository.insert(customerId, recipientId, amount, fee, total, TransferStatus.PENDING);
    }

    public Transfer getTransfer(long id) {
        return transferRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("Transfer " + id + " was not found"));
    }

    @Transactional
    public Transfer cancelTransfer(long id) {
        Optional<Transfer> cancelled = transferRepository.cancelIfPending(id);
        if (cancelled.isPresent()) {
            return cancelled.get();
        }
        // Nothing was updated: the transfer is either missing (404) or no longer PENDING (409).
        Transfer existing = getTransfer(id);
        throw new InvalidTransferStateException("Transfer " + id + " cannot be cancelled because its status is "
                + existing.status() + "; only PENDING transfers can be cancelled");
    }

    public List<Transfer> listCustomerTransfers(long customerId, String status) {
        TransferStatus statusFilter = status == null ? null : parseStatus(status);
        if (!customerRepository.existsById(customerId)) {
            throw new NotFoundException("Customer " + customerId + " was not found");
        }
        return transferRepository.findByCustomerId(customerId, statusFilter);
    }

    private static <T> T required(T value, String fieldName) {
        if (value == null) {
            throw new InvalidRequestException(fieldName + " is required");
        }
        return value;
    }

    /** Checks the USD 10.00 to 1,000.00 inclusive range and returns the amount with two decimal places. */
    private static BigDecimal validAmount(BigDecimal amount) {
        if (amount.compareTo(MINIMUM_AMOUNT) < 0 || amount.compareTo(MAXIMUM_AMOUNT) > 0) {
            throw new InvalidRequestException(
                    "amount must be between " + MINIMUM_AMOUNT + " and " + MAXIMUM_AMOUNT + " USD");
        }
        // Reject fractions of a cent rather than letting NUMERIC(12,2) round them silently.
        if (amount.stripTrailingZeros().scale() > MONEY_SCALE) {
            throw new InvalidRequestException("amount must not have more than 2 decimal places");
        }
        return amount.setScale(MONEY_SCALE);
    }

    private static TransferStatus parseStatus(String status) {
        try {
            return TransferStatus.valueOf(status);
        } catch (IllegalArgumentException ex) {
            throw new InvalidRequestException(
                    "status must be one of " + Arrays.toString(TransferStatus.values()));
        }
    }
}
