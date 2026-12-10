# PayBridge

PayBridge is a small USD money-transfer service built for the Wiremit Graduate Trainee Technical Practical Assessment.

In the assessment scenario, customers send USD to recipients they have saved. Each transfer amount must be between USD 10 and USD 1,000, the fee is 3% of the amount with a minimum of USD 2.00, and the customer pays the amount plus the fee.

## Implementation Status

| Task | Scope | Status |
| --- | --- | --- |
| 01 – Database | PostgreSQL schema, sample data and reporting queries | **Complete** |
| 02 – Fee calculation | `BigDecimal` fee calculator with unit tests | **Complete** |
| 03 – REST API | Five endpoints on PostgreSQL through Spring JDBC, with automated tests | **Complete** |
| 04 – Run it anywhere | Dockerfile, Docker Compose, `.env.example`, GitHub Actions CI | Not yet implemented |
| 05 – Presentation | Live demonstration and walkthrough | Not yet delivered |

The application also contains a preliminary `GET /api/welcome` endpoint from an initial Spring Boot exercise, which is not an assessment deliverable.

## Engineering Focus

My primary engineering strength, and my chosen focus for this assessment, is DevOps engineering. The aim is a service that another developer can build, test and run the same way on any machine.

Planned emphasis for Task 04:

- Containerizing the Spring Boot application with a Dockerfile.
- Starting the API and PostgreSQL together with Docker Compose, with the schema and sample data loaded automatically.
- Reading database settings from environment variables, with a committed `.env.example` and no committed secrets.
- Running the automated tests on every push with GitHub Actions.
- Keeping development and execution environments reproducible.

Current state: the application already reads its database settings from environment variables (see [Configuration](#3-configure-and-run-the-application)). Docker is used only to run a local PostgreSQL container. The Dockerfile, Docker Compose setup, `.env.example` and CI workflow have not been implemented yet.

## Technology Stack

| Component | Version | Notes |
| --- | --- | --- |
| Java | 21 | Set by `java.version` in `pom.xml` |
| Spring Boot | 4.2.0 | `spring-boot-starter-webmvc`, `spring-boot-starter-jdbc` (`JdbcTemplate`, HikariCP connection pool) |
| Maven | 3.10.2 | Provided by the Maven Wrapper; no separate installation needed |
| PostgreSQL | 16 | Official `postgres:16-alpine` Docker image |
| PostgreSQL JDBC driver | 42.7.14 | Managed by Spring Boot |
| JUnit Jupiter | 6.1.3 | Managed by Spring Boot through `spring-boot-starter-webmvc-test` |
| Docker | — | Currently used only to run PostgreSQL locally |

## Project Structure

```text
paybridge/
├── database/
│   ├── schema.sql          # Tables, keys, constraints and indexes
│   ├── sample_data.sql     # Synthetic sample records
│   └── queries.sql         # Reporting queries A, B and C
├── src/
│   ├── main/
│   │   ├── java/com/paybridge/paybridge/
│   │   │   ├── PaybridgeApplication.java
│   │   │   ├── controller/     # TransferController, HealthController, WelcomeController
│   │   │   ├── service/        # TransferService, TransferFeeCalculator
│   │   │   ├── repository/     # CustomerRepository, TransferRepository (SQL)
│   │   │   ├── model/          # Transfer, TransferStatus
│   │   │   ├── dto/            # CreateTransferRequest, HealthResponse, WelcomeResponse
│   │   │   └── exception/      # Domain exceptions, GlobalExceptionHandler
│   │   └── resources/application.properties
│   └── test/java/com/paybridge/paybridge/
│       ├── PaybridgeApplicationTests.java
│       ├── TransferApiIntegrationTest.java
│       ├── controller/         # TransferControllerTest, HealthControllerTest
│       └── service/            # TransferFeeCalculatorTest
├── .mvn/wrapper/
├── mvnw / mvnw.cmd
├── pom.xml
└── README.md
```

## Database

### Schema

`database/schema.sql` creates three tables.

| Table | Columns | Keys and constraints |
| --- | --- | --- |
| `customers` | `id`, `full_name`, `email`, `created_at` | `id` primary key; `email` required and unique |
| `recipients` | `id`, `customer_id`, `full_name`, `email`, `created_at` | `id` primary key; `customer_id` foreign key to `customers`; unique `(customer_id, id)`; `email` optional |
| `transfers` | `id`, `customer_id`, `recipient_id`, `amount`, `fee`, `total`, `status`, `created_at` | `id` primary key; `customer_id` foreign key to `customers`; composite foreign key `(customer_id, recipient_id)` to `recipients(customer_id, id)` |

Relationships:

- A customer can save many recipients, and each recipient belongs to exactly one customer.
- A customer can have many transfers.
- Each transfer refers to one of the sending customer's own recipients.

The composite foreign key enforces recipient ownership. A foreign key on `recipient_id` alone would only prove that the recipient exists. Referencing `(customer_id, recipient_id)` means the database rejects a transfer to a recipient saved by a different customer.

Check constraints on `transfers`:

| Constraint | Rule |
| --- | --- |
| `chk_transfers_amount` | `amount BETWEEN 10.00 AND 1000.00` |
| `chk_transfers_fee` | `fee >= 0.00` |
| `chk_transfers_total` | `total = amount + fee` |
| `chk_transfers_status` | `status IN ('PENDING', 'PAID', 'FAILED', 'CANCELLED')` |

Data types:

- Identifiers: `BIGINT GENERATED BY DEFAULT AS IDENTITY`.
- Money: `NUMERIC(12,2)`, which stores exact decimal values. Floating-point types are avoided because they cannot represent many decimal amounts exactly.
- Timestamps: `TIMESTAMPTZ`, defaulting to `CURRENT_TIMESTAMP`.

Indexes:

- `idx_transfers_status_created_at (status, created_at)` supports finding pending transfers by age (Query A).
- `idx_transfers_customer_created_at (customer_id, created_at DESC)` supports listing a customer's transfers newest first.

The database does not enforce the fee formula itself. It enforces only that the fee is non-negative and that the total equals the amount plus the fee. The formula is implemented in the application (see [Fee Calculation](#fee-calculation)).

### Sample Data

`database/sample_data.sql` inserts synthetic records only:

- 4 customers, 4 recipients and 10 transfers.
- All four statuses: 5 `PENDING`, 3 `PAID`, 1 `FAILED`, 1 `CANCELLED`.
- Transfer timestamps relative to when the script runs, from 30 minutes to two months in the past, so the data covers the current month and earlier months.
- One customer with no recipients or transfers, so Query C returns a result.
- Sample fee values that follow the brief's fee rule.

The rows are inserted with explicit IDs. The script then restarts each identity sequence so that new rows receive IDs after the sample data.

### Reporting Queries

`database/queries.sql` contains three queries:

| Query | Result |
| --- | --- |
| A | `PENDING` transfers created more than one hour ago, with customer and recipient names, oldest first |
| B | Total amount and total fees per customer for the current calendar month, highest total first |
| C | Customers who have never made a transfer |

## Fee Calculation

`TransferFeeCalculator` (`service` package) is a Spring `@Component` that calculates:

```text
fee = max(2.00, amount × 0.03)
```

- All monetary arithmetic uses `BigDecimal`; `double` and `float` are never used for money.
- The 3% rate and the USD 2.00 minimum fee are constants created from decimal strings, so they are exact.
- The result is always rounded to two decimal places with `RoundingMode.HALF_UP`.
- A `null` amount is rejected with a `NullPointerException` ("amount must not be null").
- The calculator does not validate the USD 10.00–1,000.00 range. `TransferService` checks the range before calling it.

| Amount | Fee |
| --- | --- |
| 10.00 | 2.00 |
| 50.00 | 2.00 |
| 66.67 | 2.00 |
| 100.00 | 3.00 |
| 1000.00 | 30.00 |

## REST API

The API follows a controller → service → repository structure:

- **Controllers** map HTTP requests to service calls.
- **`TransferService`** applies the business rules and transaction boundaries, and calls the injected `TransferFeeCalculator`.
- **Repositories** run parameterized SQL through `JdbcTemplate` against the schema in `database/schema.sql`.
- **`GlobalExceptionHandler`** turns every error into a consistent JSON response.

### Endpoints

| Method | Path | Success | Errors |
| --- | --- | --- | --- |
| `GET` | `/health` | `200` `{"status":"ok"}` | `503` database unavailable |
| `POST` | `/transfers` | `201` with the saved transfer and a `Location` header | `400` invalid input, unknown customer or recipient not owned by the customer |
| `GET` | `/transfers/{id}` | `200` | `404` |
| `PATCH` | `/transfers/{id}/cancel` | `200` with status `CANCELLED` | `404` missing, `409` not `PENDING` |
| `GET` | `/customers/{id}/transfers` | `200`, newest first; optional `?status=` | `400` invalid status, `404` unknown customer |

### Create a Transfer

```http
POST /transfers
Content-Type: application/json

{"customerId": 1, "recipientId": 2, "amount": 100.00}
```

```http
HTTP/1.1 201 Created
Location: /transfers/11
Content-Type: application/json

{"id":11,"customerId":1,"recipientId":2,"amount":100.00,"fee":3.00,"total":103.00,"status":"PENDING","createdAt":"2026-12-10T10:43:04.345345Z"}
```

`POST /transfers` validates the request in this order:

1. `customerId`, `recipientId` and `amount` are present.
2. The amount is between 10.00 and 1,000.00 USD inclusive, with no more than two decimal places.
3. The customer exists.
4. The recipient belongs to that customer.

It then calculates the fee with `TransferFeeCalculator`, sets `total = amount + fee` using `BigDecimal`, and saves the transfer as `PENDING` in one transaction. The response is the row PostgreSQL returned (`INSERT ... RETURNING`), including the generated `id` and `createdAt`.

### Cancel and List Transfers

`PATCH /transfers/{id}/cancel` runs one conditional statement: `UPDATE transfers SET status = 'CANCELLED' WHERE id = ? AND status = 'PENDING'`. If two cancellation requests arrive at the same time, PostgreSQL's row lock lets only one of them update the row; the other receives `409 Conflict`.

`GET /customers/{id}/transfers` orders by `created_at DESC, id DESC`. `?status=` accepts `PENDING`, `PAID`, `FAILED` or `CANCELLED`.

### Error Responses

Errors use the RFC 9457 Problem Details format (`Content-Type: application/problem+json`):

```json
{"detail":"amount must be between 10.00 and 1000.00 USD","status":400,"title":"Bad Request"}
```

| Situation | Status | `detail` |
| --- | --- | --- |
| Missing field | `400` | `amount is required` |
| Amount out of range | `400` | `amount must be between 10.00 and 1000.00 USD` |
| More than two decimal places | `400` | `amount must not have more than 2 decimal places` |
| Unknown customer (create) | `400` | `Customer 99 does not exist` |
| Recipient of another customer | `400` | `Recipient 3 does not belong to customer 1` |
| Malformed JSON | `400` | `Failed to read request` |
| Invalid status filter | `400` | `status must be one of [PENDING, PAID, FAILED, CANCELLED]` |
| Unknown transfer | `404` | `Transfer 99 was not found` |
| Unknown customer (list) | `404` | `Customer 99 was not found` |
| Cancelling a non-`PENDING` transfer | `409` | `Transfer 3 cannot be cancelled because its status is PAID; only PENDING transfers can be cancelled` |
| Database unreachable | `503` | `Database is unavailable` |
| Unexpected error | `500` | `An unexpected error occurred` |

Unexpected errors are logged on the server. Stack traces, SQL and connection details are never returned to the client.

## Getting Started

### Prerequisites

- JDK 21
- Docker, to run PostgreSQL
- Internet access on the first build, so the Maven Wrapper can download Maven and the project dependencies
- Optional: a SQL client such as DBeaver

### 1. Start PostgreSQL

Choose your own local password and use it in place of `YOUR_LOCAL_PASSWORD`. Do not commit it.

```bash
docker run --name paybridge-postgres -e POSTGRES_DB=paybridge -e POSTGRES_USER=paybridge -e POSTGRES_PASSWORD=YOUR_LOCAL_PASSWORD -p 5432:5432 -d postgres:16-alpine
```

Check that the database is accepting connections:

```bash
docker exec paybridge-postgres pg_isready -U paybridge -d paybridge
```

### 2. Run the SQL Scripts

Copy the scripts into the container and run them in order. These commands work in PowerShell and in Bash on macOS and Linux. In Git Bash on Windows, run `export MSYS_NO_PATHCONV=1` first so that the `/tmp/...` container paths are not rewritten as Windows paths.

```bash
docker cp database/. paybridge-postgres:/tmp/paybridge-sql/
docker exec paybridge-postgres psql -U paybridge -d paybridge -v ON_ERROR_STOP=1 -f /tmp/paybridge-sql/schema.sql
docker exec paybridge-postgres psql -U paybridge -d paybridge -v ON_ERROR_STOP=1 -f /tmp/paybridge-sql/sample_data.sql
docker exec paybridge-postgres psql -U paybridge -d paybridge -f /tmp/paybridge-sql/queries.sql
```

Alternatively, connect a SQL client to `localhost:5432` (database `paybridge`, user `paybridge`) and run the three files in the same order.

The scripts expect an empty database: `schema.sql` does not drop existing tables. To start again from scratch, remove the container and its data volume, then repeat step 1. This permanently deletes the container's data.

```bash
docker rm -f -v paybridge-postgres
```

### 3. Configure and Run the Application

The database connection is read from environment variables:

| Variable | Default | Description |
| --- | --- | --- |
| `DB_URL` | `jdbc:postgresql://localhost:5432/paybridge` | JDBC URL of the PostgreSQL database |
| `DB_USERNAME` | `paybridge` | Database user |
| `DB_PASSWORD` | *(none)* | Database password; must be set |

```powershell
# Windows (PowerShell)
$env:DB_PASSWORD = "YOUR_LOCAL_PASSWORD"
.\mvnw.cmd spring-boot:run
```

```bash
# macOS / Linux
DB_PASSWORD=YOUR_LOCAL_PASSWORD ./mvnw spring-boot:run
```

The application starts on port 8080. It starts even if the database is down; `/health` then returns `503` within about five seconds.

```bash
curl http://localhost:8080/health
curl -i -X POST http://localhost:8080/transfers -H "Content-Type: application/json" -d '{"customerId":1,"recipientId":2,"amount":100.00}'
curl http://localhost:8080/transfers/11
curl -X PATCH http://localhost:8080/transfers/11/cancel
curl "http://localhost:8080/customers/1/transfers?status=PENDING"
```

In PowerShell, use `curl.exe` instead of `curl`. Replace `11` with the `id` returned when you create the transfer.

### 4. Run the Tests

```powershell
# Windows
.\mvnw.cmd test
```

```bash
# macOS / Linux
./mvnw test
```

| Test class | Database needed | Coverage |
| --- | --- | --- |
| `TransferFeeCalculatorTest` | No | The five assessment fee cases, `HALF_UP` rounding, null input |
| `TransferControllerTest` | No; repositories are mocked | Every endpoint and validation rule through HTTP, using the real `TransferService` and `TransferFeeCalculator` |
| `HealthControllerTest` | No; `JdbcTemplate` is mocked | `200` when the database responds, `503` without internal details when it does not |
| `TransferApiIntegrationTest` | Yes | The real SQL against PostgreSQL: create and retrieve, recipient ownership, cancel once then `409`, newest-first ordering and status filter, health |
| `PaybridgeApplicationTests` | No | The application context starts |

`TransferApiIntegrationTest` runs only when `DB_URL` is set, and it needs a database with `schema.sql` applied. Each test creates its own data and is rolled back afterwards, so existing rows are not changed. Without `DB_URL`, Maven reports these tests as skipped.

```powershell
# Windows (PowerShell): run every test, including the integration tests
$env:DB_URL = "jdbc:postgresql://localhost:5432/paybridge"
$env:DB_PASSWORD = "YOUR_LOCAL_PASSWORD"
.\mvnw.cmd test
```

```bash
# macOS / Linux
DB_URL=jdbc:postgresql://localhost:5432/paybridge DB_PASSWORD=YOUR_LOCAL_PASSWORD ./mvnw test
```

## Assumptions

These apply where the assessment brief does not specify the behaviour:

- **Currency:** all monetary values are USD, so no currency column is stored.
- **Amount limits:** the limits are inclusive, so USD 10.00 and USD 1,000.00 are both valid.
- **Fee rounding:** the brief requires two decimal places but does not name a rounding mode. Fees are rounded `HALF_UP`, so 75.50 × 0.03 = 2.265 becomes 2.27.
- **Amount precision:** amounts with more than two decimal places are rejected with `400` rather than rounded, because `NUMERIC(12,2)` would otherwise round them silently. Whole numbers are accepted and stored with two decimal places (`250` becomes `250.00`).
- **Health check:** `/health` returns `503 Service Unavailable` when the database cannot be reached. Other endpoints return the same `503` in that situation.
- **Unknown customer when listing:** `GET /customers/{id}/transfers` returns `404` for a customer that does not exist, and `200` with an empty list for an existing customer with no transfers.
- **Status filter:** `?status=` is case-sensitive and must exactly match one of the four stored statuses.
- **Cancellation:** only `PENDING` transfers can be cancelled. Cancelling an already-cancelled transfer returns `409`, not `200`.
- **Query B statuses:** Query B includes transfers of every status, because the brief does not specify a status filter.
- **Query B rows:** Query B lists only customers with at least one transfer in the current month. Customers with no transfers this month are omitted rather than shown with zero totals.
- **Query C:** any transfer, whatever its status, counts as having sent a transfer. A customer whose only transfers failed or were cancelled is therefore not listed.
- **Time zones:** timestamps are stored as `TIMESTAMPTZ`. The "current month" boundary in Query B uses the database session time zone, not a fixed business time zone. The official PostgreSQL image defaults to UTC, while JDBC-based clients such as DBeaver usually set the session to the client's local time zone (for example, Harare, UTC+2). Results near a month boundary can therefore differ between clients.
- **Sample data:** sample records are synthetic and use the reserved `.test` email domain.
- **Sample timestamps:** sample timestamps are relative to when `sample_data.sql` runs, so the results of Queries A and B depend on when the scripts are executed. Near the start of a month, some recent sample transfers fall in the previous month.

## Configuration and Security

- No passwords, keys or other credentials are committed. The commands above use the placeholder `YOUR_LOCAL_PASSWORD`.
- Database credentials come only from environment variables. `DB_PASSWORD` has no default in `application.properties`.
- Error responses never include stack traces, SQL or connection details; those are logged on the server only.
- All SQL uses `?` parameters, so request values are never concatenated into SQL.
- `.gitignore` excludes `.env` and `.env.*` files, except `.env.example`, in preparation for Task 04.
- The repository contains no real customer data.
