package com.paybridge.paybridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * Runs the reporting queries in database/queries.sql, unchanged, against PostgreSQL.
 *
 * <p>Enabled only when DB_URL is set. The database may already hold other rows, so each test
 * creates its own data, checks only those rows and is rolled back afterwards. Everything runs in
 * one transaction, so CURRENT_TIMESTAMP keeps the same value for the inserts and the query.
 */
@SpringBootTest
@Transactional
@EnabledIfEnvironmentVariable(named = "DB_URL", matches = ".+")
class ReportingQueriesIntegrationTest {

    private static final int QUERY_A = 0;
    private static final int QUERY_B = 1;
    private static final int QUERY_C = 2;

    private static List<String> queries;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private OffsetDateTime now;

    @BeforeAll
    static void loadQueries() throws IOException {
        // The file contains no semicolons other than the three statement terminators.
        String script = Files.readString(Path.of("database", "queries.sql"));
        queries = Arrays.stream(script.split(";")).map(String::strip).filter(sql -> !sql.isEmpty()).toList();
        assertEquals(3, queries.size(), "database/queries.sql should contain queries A, B and C");
    }

    @BeforeEach
    void readDatabaseTime() {
        now = jdbcTemplate.queryForObject("SELECT CURRENT_TIMESTAMP", OffsetDateTime.class);
    }

    @Test
    void queryAReturnsPendingTransfersOlderThanOneHourWithNames() {
        long customer = insertCustomer("Report Sender", "report-a@example.test");
        long recipient = insertRecipient(customer, "Report Recipient");
        long oldPending = insertTransfer(customer, recipient, "PENDING", "50.00", "2.00", now.minusHours(2));
        long recentPending = insertTransfer(customer, recipient, "PENDING", "50.00", "2.00", now.minusMinutes(30));
        long oldPaid = insertTransfer(customer, recipient, "PAID", "50.00", "2.00", now.minusHours(2));

        List<Map<String, Object>> rows = jdbcTemplate.queryForList(queries.get(QUERY_A));

        Map<String, Object> row = rowWith(rows, "transfer_id", oldPending);
        assertEquals("Report Sender", row.get("customer_name"));
        assertEquals("Report Recipient", row.get("recipient_name"));
        assertFalse(ids(rows, "transfer_id").contains(recentPending));
        assertFalse(ids(rows, "transfer_id").contains(oldPaid));
    }

    @Test
    void queryBTotalsAllStatusesInTheCurrentMonthOrderedByTotalDescending() {
        OffsetDateTime monthStart = jdbcTemplate.queryForObject(
                "SELECT DATE_TRUNC('month', CURRENT_TIMESTAMP)", OffsetDateTime.class);
        long customer = insertCustomer("Report Monthly", "report-b@example.test");
        long recipient = insertRecipient(customer, "Report Recipient");
        insertTransfer(customer, recipient, "PAID", "100.00", "3.00", now);
        insertTransfer(customer, recipient, "CANCELLED", "50.00", "2.00", monthStart);
        insertTransfer(customer, recipient, "PENDING", "25.00", "2.00", now);
        insertTransfer(customer, recipient, "FAILED", "10.00", "2.00", now);
        // One microsecond, PostgreSQL's timestamp resolution, before the current month starts.
        insertTransfer(customer, recipient, "PENDING", "200.00", "6.00", monthStart.minus(1, ChronoUnit.MICROS));

        long largerCustomer = insertCustomer("Report Larger", "report-b-larger@example.test");
        insertTransfer(largerCustomer, insertRecipient(largerCustomer, "Report Recipient"), "PAID", "500.00", "15.00", now);

        List<Map<String, Object>> rows = jdbcTemplate.queryForList(queries.get(QUERY_B));

        // 185.00 = 100.00 + 50.00 + 25.00 + 10.00: leaving out any one status, or including the
        // 200.00 transfer from the previous month, gives a different total.
        Map<String, Object> row = rowWith(rows, "customer_id", customer);
        assertEquals(new BigDecimal("185.00"), row.get("total_amount"));
        assertEquals(new BigDecimal("9.00"), row.get("total_fees"));

        assertEquals(new BigDecimal("500.00"), rowWith(rows, "customer_id", largerCustomer).get("total_amount"));
        List<Long> customerOrder = ids(rows, "customer_id");
        assertTrue(customerOrder.indexOf(largerCustomer) < customerOrder.indexOf(customer),
                "the customer with the larger total should be listed first");

        List<BigDecimal> totals = rows.stream().map(r -> (BigDecimal) r.get("total_amount")).toList();
        for (int i = 1; i < totals.size(); i++) {
            assertTrue(totals.get(i - 1).compareTo(totals.get(i)) >= 0,
                    "rows should be ordered by total_amount descending: " + totals);
        }
    }

    @Test
    void queryCListsOnlyCustomersWithoutAnyTransfer() {
        long withoutTransfers = insertCustomer("Report Inactive", "report-c-none@example.test");
        long withFailedTransfer = insertCustomer("Report Failed", "report-c-failed@example.test");
        long recipient = insertRecipient(withFailedTransfer, "Report Recipient");
        insertTransfer(withFailedTransfer, recipient, "FAILED", "50.00", "2.00", now);

        List<Long> ids = ids(jdbcTemplate.queryForList(queries.get(QUERY_C)), "id");

        assertTrue(ids.contains(withoutTransfers));
        assertFalse(ids.contains(withFailedTransfer));
    }

    private long insertCustomer(String fullName, String email) {
        return jdbcTemplate.queryForObject(
                "INSERT INTO customers (full_name, email) VALUES (?, ?) RETURNING id",
                Long.class, fullName, email);
    }

    private long insertRecipient(long customerId, String fullName) {
        return jdbcTemplate.queryForObject(
                "INSERT INTO recipients (customer_id, full_name) VALUES (?, ?) RETURNING id",
                Long.class, customerId, fullName);
    }

    private long insertTransfer(long customerId, long recipientId, String status,
                                String amount, String fee, OffsetDateTime createdAt) {
        BigDecimal amountValue = new BigDecimal(amount);
        BigDecimal feeValue = new BigDecimal(fee);
        return jdbcTemplate.queryForObject(
                "INSERT INTO transfers (customer_id, recipient_id, amount, fee, total, status, created_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?) RETURNING id",
                Long.class, customerId, recipientId, amountValue, feeValue, amountValue.add(feeValue),
                status, createdAt);
    }

    private static List<Long> ids(List<Map<String, Object>> rows, String column) {
        return rows.stream().map(row -> ((Number) row.get(column)).longValue()).toList();
    }

    private static Map<String, Object> rowWith(List<Map<String, Object>> rows, String column, long id) {
        return rows.stream()
                .filter(row -> ((Number) row.get(column)).longValue() == id)
                .findFirst()
                .orElseThrow(() -> new AssertionError(column + " " + id + " is missing from the query result"));
    }
}
