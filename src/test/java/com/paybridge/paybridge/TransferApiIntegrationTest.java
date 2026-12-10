package com.paybridge.paybridge;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/**
 * Runs the API against a real PostgreSQL database that already has database/schema.sql applied.
 *
 * <p>Enabled only when DB_URL is set (with DB_USERNAME and DB_PASSWORD). Each test creates its own
 * data and runs in a transaction that is rolled back afterwards, so existing rows are not changed.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@EnabledIfEnvironmentVariable(named = "DB_URL", matches = ".+")
class TransferApiIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private long customerId;
    private long recipientId;

    @BeforeEach
    void createCustomerWithRecipient() {
        customerId = insertCustomer("integration-sender@example.test");
        recipientId = insertRecipient(customerId);
    }

    @Test
    void createsAndRetrievesTransfer() throws Exception {
        String location = mockMvc.perform(post("/transfers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(transferJson(customerId, recipientId, "100.00")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(content().string(containsString("\"amount\":100.00")))
                .andExpect(content().string(containsString("\"fee\":3.00")))
                .andExpect(content().string(containsString("\"total\":103.00")))
                .andReturn().getResponse().getHeader("Location");

        mockMvc.perform(get(location))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customerId").value(customerId))
                .andExpect(jsonPath("$.recipientId").value(recipientId))
                .andExpect(jsonPath("$.createdAt").isNotEmpty());

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT amount, fee, total, status FROM transfers WHERE customer_id = ?", customerId);
        assertEquals(new BigDecimal("100.00"), row.get("amount"));
        assertEquals(new BigDecimal("3.00"), row.get("fee"));
        assertEquals(new BigDecimal("103.00"), row.get("total"));
        assertEquals("PENDING", row.get("status"));
    }

    @Test
    void rejectsRecipientOfAnotherCustomerWithoutSavingAnything() throws Exception {
        long otherCustomerId = insertCustomer("integration-other@example.test");
        long otherRecipientId = insertRecipient(otherCustomerId);

        mockMvc.perform(post("/transfers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(transferJson(customerId, otherRecipientId, "50.00")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(
                        "Recipient " + otherRecipientId + " does not belong to customer " + customerId));

        assertEquals(0, countTransfers(customerId));
    }

    @Test
    void cancelsPendingTransferOnlyOnce() throws Exception {
        long transferId = insertTransfer("PENDING", OffsetDateTime.now());

        mockMvc.perform(patch("/transfers/{id}/cancel", transferId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        mockMvc.perform(patch("/transfers/{id}/cancel", transferId))
                .andExpect(status().isConflict());

        assertEquals("CANCELLED", jdbcTemplate.queryForObject(
                "SELECT status FROM transfers WHERE id = ?", String.class, transferId));
    }

    @Test
    void listsCustomerTransfersNewestFirstAndFiltersByStatus() throws Exception {
        long oldest = insertTransfer("PAID", OffsetDateTime.parse("2026-01-01T10:00:00Z"));
        long newest = insertTransfer("PENDING", OffsetDateTime.parse("2026-03-01T10:00:00Z"));
        long middle = insertTransfer("PAID", OffsetDateTime.parse("2026-02-01T10:00:00Z"));

        mockMvc.perform(get("/customers/{id}/transfers", customerId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].id").value(newest))
                .andExpect(jsonPath("$[1].id").value(middle))
                .andExpect(jsonPath("$[2].id").value(oldest));

        mockMvc.perform(get("/customers/{id}/transfers", customerId).param("status", "PAID"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value(middle))
                .andExpect(jsonPath("$[1].id").value(oldest));
    }

    @Test
    void healthReportsOkWhenDatabaseIsReachable() throws Exception {
        mockMvc.perform(get("/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"));
    }

    private long insertCustomer(String email) {
        return jdbcTemplate.queryForObject(
                "INSERT INTO customers (full_name, email) VALUES ('Integration Customer', ?) RETURNING id",
                Long.class, email);
    }

    private long insertRecipient(long ownerId) {
        return jdbcTemplate.queryForObject(
                "INSERT INTO recipients (customer_id, full_name) VALUES (?, 'Integration Recipient') RETURNING id",
                Long.class, ownerId);
    }

    private long insertTransfer(String status, OffsetDateTime createdAt) {
        return jdbcTemplate.queryForObject(
                "INSERT INTO transfers (customer_id, recipient_id, amount, fee, total, status, created_at) "
                        + "VALUES (?, ?, 50.00, 2.00, 52.00, ?, ?) RETURNING id",
                Long.class, customerId, recipientId, status, createdAt);
    }

    private int countTransfers(long ownerId) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM transfers WHERE customer_id = ?", Integer.class, ownerId);
    }

    private static String transferJson(long customerId, long recipientId, String amount) {
        return "{\"customerId\": %d, \"recipientId\": %d, \"amount\": %s}"
                .formatted(customerId, recipientId, amount);
    }
}
