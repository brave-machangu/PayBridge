# PayBridge

PayBridge is a USD money-transfer service built for the Wiremit Graduate Trainee Technical Practical Assessment. Customers send money to recipients they have saved. The service validates each transfer, calculates its fee and records the transfer with a status that can be queried and cancelled.

The implementation consists of:

- A PostgreSQL schema whose constraints protect amounts, totals, statuses and recipient ownership, with synthetic sample data and three reporting queries.
- An exact `BigDecimal` fee calculation.
- A REST API to create, retrieve, cancel and list transfers, with a health check that tests the database connection.
- Docker and GitHub Actions tooling that builds, tests and runs the service.

PayBridge records transfers and manages their status; it does not move money. There is no settlement and no connection to banks or payment networks. Only the sample data contains `PAID` and `FAILED` transfers.

## Engineering Focus

My primary focus for this assessment is DevOps engineering: a service that any developer, or a CI runner, can build, test and run in the same way.

| Area | Implementation |
| --- | --- |
| Containerization | A multi-stage `Dockerfile` builds with the Maven Wrapper and ships only a Java 21 JRE and the application jar, running as a non-root user. |
| Orchestration | `compose.yaml` starts PostgreSQL and then the API, which waits until the database health check passes. The schema and sample data load automatically on first start. |
| Configuration | Database settings come from environment variables, supplied by `.env` under Compose. No credentials are committed, and Compose refuses to start without a password. |
| PostgreSQL integration | Spring `JdbcTemplate` with parameterized SQL. Schema constraints back up the application's validation. |
| Automated testing | Unit, controller and PostgreSQL integration tests, including tests of the reporting queries. |
| Continuous integration | GitHub Actions runs the full test suite against PostgreSQL started from the same `compose.yaml`, then builds the image and smoke-tests the running container. |

## Technology Stack

| Component | Version |
| --- | --- |
| Java | 21 (Eclipse Temurin) |
| Spring Boot | 4.2.0 (Spring Framework 7.1.0, embedded Tomcat 11), web MVC and JDBC starters |
| Database access | Spring `JdbcTemplate`, HikariCP 7.1.0, PostgreSQL JDBC driver 42.7.14 |
| PostgreSQL | 16 (`postgres:16-alpine`) |
| Build | Maven 3.10.2 through the Maven Wrapper |
| Testing | JUnit Jupiter 6.1.3, Mockito 5.24, Spring MockMvc |
| Containers and CI | Docker with Compose v2; images `eclipse-temurin:21-jdk-noble` (build stage) and `eclipse-temurin:21-jre-alpine` (runtime stage); GitHub Actions on `ubuntu-24.04` |

## Architecture

Requests pass through three layers:

- **Controllers** (`TransferController`, `HealthController`) map HTTP requests to service calls and return JSON.
- **`TransferService`** validates requests, applies the business rules, calls `TransferFeeCalculator` and defines the transaction boundaries.
- **Repositories** (`TransferRepository`, `CustomerRepository`) run parameterized SQL through `JdbcTemplate`.

`GlobalExceptionHandler` converts every error into an RFC 9457 Problem Details response.

Under Docker Compose, both ports are published on `127.0.0.1` only:

```text
localhost:8081 ──► app  paybridge:local, container port 8080, non-root user
                    │   jdbc:postgresql://db:5432/paybridge
                    ▼
localhost:5433 ──► db   postgres:16-alpine ──► named volume paybridge_pgdata
```

```text
database/                         schema.sql, sample_data.sql, queries.sql
src/main/java/.../controller/     TransferController, HealthController
src/main/java/.../service/        TransferService, TransferFeeCalculator
src/main/java/.../repository/     TransferRepository, CustomerRepository
src/main/java/.../{model,dto,exception}/   records, request/response types, error handling
src/test/java/...                 unit, controller and integration tests
Dockerfile, compose.yaml, .dockerignore, .env.example, .github/workflows/ci.yml
```

## Database

| Table | Purpose | Key constraints |
| --- | --- | --- |
| `customers` | Customers who send transfers | Unique `email` |
| `recipients` | Saved recipients; each belongs to one customer | Foreign key to `customers`; unique `(customer_id, id)` |
| `transfers` | One row per transfer | Composite foreign key `(customer_id, recipient_id)` to `recipients(customer_id, id)` |

The composite foreign key enforces recipient ownership: the database rejects a transfer to a recipient saved by a different customer. Check constraints on `transfers` enforce `amount BETWEEN 10.00 AND 1000.00`, `fee >= 0.00`, `total = amount + fee`, and a status of `PENDING`, `PAID`, `FAILED` or `CANCELLED`. Money columns are `NUMERIC(12,2)`, which stores exact decimals, and timestamps are `TIMESTAMPTZ`. Two indexes support the pending-transfer query and customer history, newest first. The fee formula itself is enforced by the application, not the database.

`sample_data.sql` inserts synthetic records only, with `.test` email addresses: 4 customers, 4 recipients and 10 transfers covering all four statuses. Timestamps are relative to the time the script runs, and one customer has no transfers.

| Query (`queries.sql`) | Returns |
| --- | --- |
| A | `PENDING` transfers created more than one hour ago, with customer and recipient names, oldest first |
| B | Total amount and total fees per customer for the current calendar month, highest total first |
| C | Customers who have never made a transfer |

## Fee Calculation

```text
fee   = max(2.00, amount × 0.03), rounded to 2 decimal places (HALF_UP)
total = amount + fee
```

`TransferFeeCalculator` uses `BigDecimal` throughout; `double` and `float` are never used for money. The 3% rate and the USD 2.00 minimum are built from decimal strings, so they are exact. The amount range is validated by `TransferService` before the fee is calculated.

| Amount | Fee | Total |
| --- | --- | --- |
| 10.00 | 2.00 | 12.00 |
| 75.50 | 2.27 (2.265 rounded up) | 77.77 |
| 100.00 | 3.00 | 103.00 |
| 1000.00 | 30.00 | 1030.00 |

## REST API

| Method | Path | Success | Errors |
| --- | --- | --- | --- |
| `GET` | `/health` | `200` `{"status":"ok"}` | `503` |
| `POST` | `/transfers` | `201` with the saved transfer and a `Location` header | `400` |
| `GET` | `/transfers/{id}` | `200` | `404` |
| `PATCH` | `/transfers/{id}/cancel` | `200` with status `CANCELLED` | `404`, `409` |
| `GET` | `/customers/{id}/transfers` | `200`, newest first; optional `?status=` | `400`, `404` |

`POST /transfers` checks, in this order, that all three fields are present, that the amount is between 10.00 and 1000.00 inclusive with at most two decimal places, that the customer exists, and that the recipient belongs to that customer. It then calculates the fee and total and saves the transfer as `PENDING` in one transaction. A cancellation is a single conditional `UPDATE ... WHERE status = 'PENDING'`, so when two cancellations arrive at once, one succeeds and the other receives `409`.

```http
POST /transfers
Content-Type: application/json

{"customerId": 1, "recipientId": 2, "amount": 100.00}
```

```http
HTTP/1.1 201 Created
Location: /transfers/11
Content-Type: application/json

{"id":11,"customerId":1,"recipientId":2,"amount":100.00,"fee":3.00,"total":103.00,"status":"PENDING","createdAt":"2026-12-10T12:17:11.34678Z"}
```

Errors use `application/problem+json`, for example `{"detail":"amount must be between 10.00 and 1000.00 USD","status":400,"title":"Bad Request"}`. Stack traces, SQL and connection details are never returned.

| Status | When | Example `detail` |
| --- | --- | --- |
| `400` | Missing field, malformed JSON, invalid amount, unknown customer, recipient of another customer, or invalid status filter | `Recipient 3 does not belong to customer 1` |
| `404` | Unknown transfer, or unknown customer when listing | `Transfer 99 was not found` |
| `409` | Cancelling a transfer that is not `PENDING` | `Transfer 3 cannot be cancelled because its status is PAID; only PENDING transfers can be cancelled` |
| `503` | Database unreachable | `Database is unavailable` |
| `500` | Unexpected error, which is logged on the server | `An unexpected error occurred` |

## Running with Docker Compose

Requires Docker with Compose v2 (Docker Desktop on Windows and macOS). No JDK is needed. The first build needs internet access and takes a few minutes. In PowerShell, use `curl.exe` instead of `curl`.

1. Create `.env` from the template:

   ```text
   Copy-Item .env.example .env        # PowerShell
   cp .env.example .env               # macOS, Linux, Git Bash
   ```

2. Open `.env` and set `DB_PASSWORD` to a password of your choice. `.env` is ignored by Git. The other values default to `DB_USERNAME=paybridge`, `POSTGRES_PORT=5433` and `APP_PORT=8081`; change the ports if they are in use. Variables already set in your shell override `.env`.

3. Build and start both services. The command returns once both health checks pass:

   ```bash
   docker compose up --detach --build --wait
   ```

4. Check container health:

   ```bash
   docker compose ps                    # both services show (healthy)
   curl http://localhost:8081/health    # {"status":"ok"}
   ```

5. Use the API, inspect the logs and run the reporting queries:

   ```bash
   curl http://localhost:8081/customers/1/transfers
   curl -i -X POST http://localhost:8081/transfers -H "Content-Type: application/json" -d '{"customerId":1,"recipientId":2,"amount":100.00}'
   docker compose logs app
   docker compose exec -T db psql -U paybridge -d paybridge < database/queries.sql
   ```

   In PowerShell, run the queries with `Get-Content database/queries.sql | docker compose exec -T db psql -U paybridge -d paybridge`.

6. Stop the containers:

   ```bash
   docker compose down              # remove the containers; keep the database
   docker compose down --volumes    # also delete the database
   ```

The database is stored in the named volume `paybridge_pgdata`, so it survives `docker compose down`, image rebuilds and restarts. The schema and sample data are loaded only when the volume is empty, which means only on the first start. Changes to the SQL files, or to `DB_PASSWORD`, therefore take effect only after `docker compose down --volumes`, which permanently deletes all data in the database.

## Local Development

To change and debug code, run PostgreSQL from Compose and the application on your machine (requires JDK 21):

```powershell
docker compose up --detach --wait db
$env:DB_URL = "jdbc:postgresql://localhost:5433/paybridge"
$env:DB_PASSWORD = "YOUR_LOCAL_PASSWORD"    # the value in .env
.\mvnw.cmd spring-boot:run
```

On macOS or Linux, run `export DB_URL=jdbc:postgresql://localhost:5433/paybridge DB_PASSWORD=YOUR_LOCAL_PASSWORD` after starting `db`, then `./mvnw spring-boot:run`. The application then listens on `http://localhost:8080`. It reads `DB_URL` (default `jdbc:postgresql://localhost:5432/paybridge`), `DB_USERNAME` (default `paybridge`) and `DB_PASSWORD` (no default; required).

## Testing

| Test class | Type | Needs PostgreSQL |
| --- | --- | --- |
| `TransferFeeCalculatorTest` | Unit: the five assessment fee cases, `HALF_UP` rounding, null input | No |
| `TransferControllerTest` | Controller: every endpoint and validation rule, using the real service and calculator with mocked repositories | No |
| `HealthControllerTest` | Controller: `200`, and `503` without internal details | No |
| `PaybridgeApplicationTests` | The application context starts | No |
| `TransferApiIntegrationTest` | Integration: create and retrieve, recipient ownership, cancel then `409`, ordering and status filter, health | Yes |
| `ReportingQueriesIntegrationTest` | Integration: runs queries A, B and C from `database/queries.sql` | Yes |

Run the unit and controller tests, which need no database:

```bash
./mvnw test "-Dtest=*ControllerTest,TransferFeeCalculatorTest"         # Windows: .\mvnw.cmd
```

The integration tests run only when `DB_URL` is set; otherwise Maven reports them as skipped. They need a database with `schema.sql` applied, and the Compose `db` service is the simplest option. Each test creates its own rows and is rolled back afterwards. Identity sequences are not rolled back, however, so later transfer IDs skip numbers.

Run the complete verification suite, 38 tests including the integration tests, with the Compose `db` service running:

```powershell
$env:DB_URL = "jdbc:postgresql://localhost:5433/paybridge"
$env:DB_PASSWORD = "YOUR_LOCAL_PASSWORD"
.\mvnw.cmd clean verify
```

On macOS or Linux, run `DB_URL=jdbc:postgresql://localhost:5433/paybridge DB_PASSWORD=YOUR_LOCAL_PASSWORD ./mvnw clean verify`. A complete run reports `Tests run: 38, Failures: 0, Errors: 0, Skipped: 0`.

## Continuous Integration

`.github/workflows/ci.yml` runs on every push and pull request to `main`. On a GitHub-hosted Ubuntu runner it:

1. Starts PostgreSQL with `docker compose up --wait db`, using a random password generated and masked for that run.
2. Runs `./mvnw -B clean verify` against that database, and fails if any test was skipped, so the integration tests cannot be bypassed silently.
3. Builds the Docker image, starts the application container, and checks that `/health` returns `{"status":"ok"}` and that sample transfer 1 is served.
4. Prints the container logs if a step failed, and always removes the containers and the database volume.

The workflow has read-only repository permissions, uses no stored secrets and pushes no images.

## Assumptions

- **Currency:** all amounts are USD, so no currency is stored.
- **Amount limits:** inclusive, so 10.00 and 1000.00 are both valid.
- **Fee rounding:** the brief requires two decimal places but names no rounding mode. `HALF_UP` is used, so 75.50 × 0.03 = 2.265 becomes 2.27.
- **Amount precision:** amounts with more than two decimal places are rejected with `400` rather than rounded. Whole numbers are accepted and stored as, for example, `250.00`.
- **API behaviour:** only `PENDING` transfers can be cancelled, and cancelling again returns `409`. Listing an unknown customer returns `404`, and an existing customer with no transfers returns `[]`. `?status=` is case-sensitive.
- **Query B:** includes transfers of every status, because the brief does not restrict them. It lists only customers with at least one transfer in the current month.
- **Query C:** a transfer of any status, including `FAILED` or `CANCELLED`, counts as having made a transfer.
- **Time zones:** the current month in Query B uses the database session time zone. The PostgreSQL image defaults to UTC, while JDBC clients such as DBeaver usually use the client's local zone, so results near a month boundary can differ.
- **Sample data:** timestamps are relative to when `sample_data.sql` runs, so the results of Queries A and B depend on when the data was loaded.

## Security and Limitations

PayBridge is an assessment prototype. **It is not suitable for processing real customer funds** without additional security and financial controls. In particular, it has:

- **No authentication or authorization.** Any client can create, read or cancel any customer's transfers.
- **No idempotency keys.** Retrying `POST /transfers` creates a second transfer.
- **No settlement.** No money moves, and no endpoint marks a transfer `PAID` or `FAILED`.
- **No audit trail, rate limiting or TLS.** The API serves plain HTTP, and the database password is an environment variable rather than a value from a secrets manager.

Controls that are in place:

- No credentials are committed. `.env` is ignored by Git and excluded from the Docker build context, and `.env.example` contains no password. `DB_PASSWORD` has no default, and Docker Compose refuses to start without it.
- All SQL uses `?` parameters. Error responses never include stack traces, SQL or connection details.
- The container runs as an unprivileged user. The runtime image has no JDK, build tools or source code, and the ports are published on `127.0.0.1` only.
- All sample data is synthetic.
