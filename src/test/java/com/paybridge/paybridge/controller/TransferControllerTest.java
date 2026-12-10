package com.paybridge.paybridge.controller;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.CannotCreateTransactionException;

import com.paybridge.paybridge.model.Transfer;
import com.paybridge.paybridge.model.TransferStatus;
import com.paybridge.paybridge.repository.CustomerRepository;
import com.paybridge.paybridge.repository.TransferRepository;
import com.paybridge.paybridge.service.TransferFeeCalculator;
import com.paybridge.paybridge.service.TransferService;

/**
 * Tests the HTTP API with the real service and fee calculator. Only the repositories are mocked,
 * so no database is needed. SQL behaviour is covered by TransferApiIntegrationTest.
 */
@WebMvcTest(TransferController.class)
@Import({TransferService.class, TransferFeeCalculator.class})
class TransferControllerTest {

    private static final OffsetDateTime CREATED_AT = OffsetDateTime.parse("2026-12-10T08:00:00Z");

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private CustomerRepository customerRepository;

    @MockitoBean
    private TransferRepository transferRepository;

    // --- POST /transfers ---

    @Test
    void createsPendingTransferWithCalculatedFeeAndTotal() throws Exception {
        allowCustomerOneToPayRecipientTwo();
        when(transferRepository.insert(anyLong(), anyLong(), any(), any(), any(), any()))
                .thenReturn(transfer(11, TransferStatus.PENDING));

        postTransfer("1", "2", "100.00")
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/transfers/11"))
                .andExpect(jsonPath("$.id").value(11))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(content().string(containsString("\"fee\":3.00")))
                .andExpect(content().string(containsString("\"total\":103.00")));

        // BigDecimal.equals checks scale too, so this proves exact two-decimal values are saved.
        verify(transferRepository).insert(1L, 2L, new BigDecimal("100.00"), new BigDecimal("3.00"),
                new BigDecimal("103.00"), TransferStatus.PENDING);
    }

    @ParameterizedTest(name = "amount {0} is accepted")
    @CsvSource({
            "10.00, 2.00, 12.00",
            "1000.00, 30.00, 1030.00"
    })
    void acceptsAmountsAtTheInclusiveLimits(String amount, String fee, String total) throws Exception {
        allowCustomerOneToPayRecipientTwo();
        when(transferRepository.insert(anyLong(), anyLong(), any(), any(), any(), any()))
                .thenReturn(transfer(11, TransferStatus.PENDING));

        postTransfer("1", "2", amount).andExpect(status().isCreated());

        verify(transferRepository).insert(1L, 2L, new BigDecimal(amount), new BigDecimal(fee),
                new BigDecimal(total), TransferStatus.PENDING);
    }

    @ParameterizedTest(name = "amount {0} is rejected")
    @CsvSource(delimiter = '|', value = {
            "9.99    | amount must be between 10.00 and 1000.00 USD",
            "1000.01 | amount must be between 10.00 and 1000.00 USD",
            "10.001  | amount must not have more than 2 decimal places"
    })
    void rejectsInvalidAmount(String amount, String expectedDetail) throws Exception {
        postTransfer("1", "2", amount)
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value(expectedDetail));

        verifyNoInteractions(transferRepository);
    }

    @Test
    void rejectsMissingAmount() throws Exception {
        mockMvc.perform(post("/transfers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customerId\": 1, \"recipientId\": 2}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("amount is required"));
    }

    @Test
    void rejectsMalformedJson() throws Exception {
        mockMvc.perform(post("/transfers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customerId\": "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Failed to read request"));
    }

    @Test
    void rejectsNonexistentCustomer() throws Exception {
        when(customerRepository.existsById(99)).thenReturn(false);

        postTransfer("99", "2", "100.00")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Customer 99 does not exist"));

        verifyNoInteractions(transferRepository);
    }

    @Test
    void rejectsRecipientBelongingToAnotherCustomer() throws Exception {
        when(customerRepository.existsById(1)).thenReturn(true);
        when(customerRepository.hasRecipient(1, 3)).thenReturn(false);

        postTransfer("1", "3", "100.00")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Recipient 3 does not belong to customer 1"));

        verifyNoInteractions(transferRepository);
    }

    @Test
    void returnsServiceUnavailableWhenTransactionCannotStart() throws Exception {
        // In production, @Transactional throws this when it cannot get a database connection.
        when(customerRepository.existsById(1))
                .thenThrow(new CannotCreateTransactionException("Could not open JDBC Connection for transaction"));

        postTransfer("1", "2", "100.00")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.detail").value("Database is unavailable"));
    }

    // --- GET /transfers/{id} ---

    @Test
    void returnsExistingTransfer() throws Exception {
        when(transferRepository.findById(11)).thenReturn(Optional.of(transfer(11, TransferStatus.PENDING)));

        mockMvc.perform(get("/transfers/11"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(11))
                .andExpect(jsonPath("$.customerId").value(1))
                .andExpect(jsonPath("$.recipientId").value(2))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.createdAt").value("2026-12-10T08:00:00Z"));
    }

    @Test
    void returnsNotFoundForMissingTransfer() throws Exception {
        when(transferRepository.findById(99)).thenReturn(Optional.empty());

        mockMvc.perform(get("/transfers/99"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Transfer 99 was not found"));
    }

    // --- PATCH /transfers/{id}/cancel ---

    @Test
    void cancelsPendingTransfer() throws Exception {
        when(transferRepository.cancelIfPending(11)).thenReturn(Optional.of(transfer(11, TransferStatus.CANCELLED)));

        mockMvc.perform(patch("/transfers/11/cancel"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    @Test
    void returnsConflictWhenTransferIsNotPending() throws Exception {
        when(transferRepository.cancelIfPending(5)).thenReturn(Optional.empty());
        when(transferRepository.findById(5)).thenReturn(Optional.of(transfer(5, TransferStatus.CANCELLED)));

        mockMvc.perform(patch("/transfers/5/cancel"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(
                        "Transfer 5 cannot be cancelled because its status is CANCELLED; "
                                + "only PENDING transfers can be cancelled"));
    }

    @Test
    void returnsNotFoundWhenCancellingMissingTransfer() throws Exception {
        when(transferRepository.cancelIfPending(99)).thenReturn(Optional.empty());
        when(transferRepository.findById(99)).thenReturn(Optional.empty());

        mockMvc.perform(patch("/transfers/99/cancel"))
                .andExpect(status().isNotFound());
    }

    // --- GET /customers/{id}/transfers ---

    @Test
    void listsCustomerTransfers() throws Exception {
        when(customerRepository.existsById(1)).thenReturn(true);
        when(transferRepository.findByCustomerId(1, null))
                .thenReturn(List.of(transfer(12, TransferStatus.PENDING), transfer(11, TransferStatus.PAID)));

        mockMvc.perform(get("/customers/1/transfers"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value(12))
                .andExpect(jsonPath("$[1].id").value(11));
    }

    @Test
    void filtersCustomerTransfersByStatus() throws Exception {
        when(customerRepository.existsById(1)).thenReturn(true);
        when(transferRepository.findByCustomerId(1, TransferStatus.PAID))
                .thenReturn(List.of(transfer(11, TransferStatus.PAID)));

        mockMvc.perform(get("/customers/1/transfers").param("status", "PAID"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].status").value("PAID"));
    }

    @Test
    void rejectsInvalidStatusFilter() throws Exception {
        mockMvc.perform(get("/customers/1/transfers").param("status", "DONE"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("status must be one of [PENDING, PAID, FAILED, CANCELLED]"));

        verifyNoInteractions(transferRepository);
    }

    @Test
    void returnsNotFoundForUnknownCustomer() throws Exception {
        when(customerRepository.existsById(99)).thenReturn(false);

        mockMvc.perform(get("/customers/99/transfers"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Customer 99 was not found"));
    }

    private void allowCustomerOneToPayRecipientTwo() {
        when(customerRepository.existsById(1)).thenReturn(true);
        when(customerRepository.hasRecipient(1, 2)).thenReturn(true);
    }

    private ResultActions postTransfer(String customerId, String recipientId, String amount) throws Exception {
        String body = "{\"customerId\": %s, \"recipientId\": %s, \"amount\": %s}"
                .formatted(customerId, recipientId, amount);
        return mockMvc.perform(post("/transfers").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static Transfer transfer(long id, TransferStatus status) {
        return new Transfer(id, 1, 2, new BigDecimal("100.00"), new BigDecimal("3.00"),
                new BigDecimal("103.00"), status, CREATED_AT);
    }
}
