# PayBridge

PayBridge is a USD money-transfer service built for the Wiremit Graduate Trainee Technical Practical Assessment. Customers send transfers to recipients they have saved. The service validates each request, calculates the fee and total, and stores the transfer with a status that can be retrieved, filtered and cancelled.

PayBridge also includes a browser-based dashboard (plain HTML, CSS and JavaScript, served by Spring Boot) for creating, viewing, filtering and cancelling transfers through the same REST API.

PayBridge records and manages transfer records only. **It does not move or settle money** and has no connection to banks or payment networks.

## Engineering Focus

My primary focus for this assessment is DevOps engineering: the service builds, tests and runs the same way on any machine and in CI.

- **Docker:** a multi-stage image that contains only a Java 21 JRE and the application, and runs as a non-root user.
- **Docker Compose:** one command starts PostgreSQL and the API. The schema and sample data load on first start, and the API waits until the database is healthy.
- **Environment configuration:** credentials come from `.env` or environment variables, and none are committed.
- **Automated testing and GitHub Actions:** 38 unit, controller and PostgreSQL integration tests run on every push and pull request. The pipeline also builds the image and smoke-tests the running container.

## Technology Stack

| Area | Technology |
| --- | --- |
| Application | Java 21, Spring Boot 4.2 (Web MVC, Spring JDBC `JdbcTemplate`) |
| Database | PostgreSQL 16 |
| Build and tests | Maven 3.10 (wrapper included), JUnit 6, Spring MockMvc |
| Delivery | Docker, Docker Compose v2, GitHub Actions |

## Architecture

```text
Client ─► Controllers  ─► Service              ─► Repositories       ─► PostgreSQL 16
          HTTP mapping,   validation, fee and     parameterized SQL     constraints and
          status codes    total, transactions     via JdbcTemplate      persistence
```

`GlobalExceptionHandler` returns every error as RFC 9457 Problem Details JSON. Under Docker Compose, the API is published on `localhost:8081` and PostgreSQL on `localhost:5433`, both bound to `127.0.0.1`, and the data is kept in the named volume `paybridge_pgdata`.

```text
src/main/java/.../controller/   TransferController, HealthController
src/main/java/.../service/      TransferService, TransferFeeCalculator
src/main/java/.../repository/   TransferRepository, CustomerRepository  (also model/, dto/, exception/)
src/main/resources/static/      browser dashboard: index.html, css/styles.css, js/app.js
src/test/java/.../              unit, controller and PostgreSQL integration tests
database/                       schema.sql, sample_data.sql, queries.sql
Dockerfile, compose.yaml, .env.example, .github/workflows/ci.yml
```

## Design Decisions and Assumptions

| Decision | Reason |
| --- | --- |
| Money is `BigDecimal` in Java and `NUMERIC(12,2)` in PostgreSQL | Exact decimal arithmetic; floating-point types cannot represent many currency values exactly. |
| Fee is 3% of the amount, with a minimum of USD 2.00 | The brief's fee rule, implemented in one place: `TransferFeeCalculator`. |
| The fee is rounded to two decimal places with `HALF_UP` | The brief requires two decimal places but names no rounding mode, and `HALF_UP` is the common convention for currency: 75.50 × 3% = 2.265, which becomes 2.27. |
| The amount limits, USD 10.00 and 1,000.00, are inclusive | Both limits are treated as valid. They are checked in `TransferService` and by a database `CHECK` constraint. |
| Amounts with more than two decimal places are rejected with `400` | Otherwise `NUMERIC(12,2)` would silently round the customer's amount. |
| A composite foreign key, `(customer_id, recipient_id)` to `recipients(customer_id, id)` | The database guarantees that a transfer's recipient belongs to the sender, not merely that the recipient exists. |
| Cancellation is a single conditional `UPDATE ... WHERE status = 'PENDING'` | The update is atomic, so when two cancellations arrive at once, only one succeeds; the other receives `409`. |
| Query B includes transfers of every status | The brief does not restrict Query B by status. |
| The "current month" uses the database session time zone | The brief specifies no business time zone. The PostgreSQL image defaults to UTC, while clients such as DBeaver often use local time, so results near a month boundary can differ. |

## Database

`customers` send transfers to `recipients` they have saved, and each recipient belongs to exactly one customer. `transfers` stores the amount, fee, total, status (`PENDING`, `PAID`, `FAILED` or `CANCELLED`) and creation time. `CHECK` constraints enforce the amount range, `fee >= 0` and `total = amount + fee`. `sample_data.sql` contains synthetic data only: 4 customers, 4 recipients and 10 transfers covering all four statuses.

| Query (`database/queries.sql`) | Result |
| --- | --- |
| A | `PENDING` transfers older than one hour, with customer and recipient names |
| B | Total amount and total fees per customer for the current month, highest total first |
| C | Customers who have never made a transfer, of any status |

While Docker Compose is running, run the queries with:

```text
docker compose exec -T db psql -U paybridge -d paybridge < database/queries.sql              # Bash
Get-Content database/queries.sql | docker compose exec -T db psql -U paybridge -d paybridge   # PowerShell
```

## REST API

| Method | Path | Success response |
| --- | --- | --- |
| `GET` | `/health` | `200` `{"status":"ok"}`, or `503` if the database is unreachable |
| `POST` | `/transfers` | `201` with the transfer and a `Location` header |
| `GET` | `/transfers/{id}` | `200` with the transfer |
| `PATCH` | `/transfers/{id}/cancel` | `200` with status `CANCELLED` |
| `GET` | `/customers/{id}/transfers` | `200`, newest first; optional `?status=` filter |

Example request and response. The `id` (also used in `Location`) and `createdAt` values below are illustrative only; the database generates them for each transfer:

```http
POST /transfers
Content-Type: application/json

{"customerId": 1, "recipientId": 2, "amount": 100.00}

HTTP/1.1 201 Created
Location: /transfers/11

{"id":11,"customerId":1,"recipientId":2,"amount":100.00,"fee":3.00,"total":103.00,"status":"PENDING","createdAt":"2026-12-10T12:17:11.346785Z"}
```

Errors are returned as `application/problem+json` with a `detail` message, and never include stack traces, SQL or connection details. **`400`** means invalid input or a broken business rule, such as an amount outside the limits or a recipient that belongs to another customer. **`404`** means the transfer or customer was not found, **`409`** means the transfer is not `PENDING` and cannot be cancelled, and **`503`** means the database is unavailable.

## Getting Started

Prerequisites: Docker with Compose v2 (Docker Desktop on Windows and macOS). A local JDK is not needed.

1. Create `.env` from the template. If `.env` already exists, these commands leave it unchanged:

   ```text
   [ -e .env ] || cp .env.example .env                          # Bash
   if (-not (Test-Path .env)) { Copy-Item .env.example .env }   # PowerShell
   ```

   Then edit `.env` and set `DB_PASSWORD` to a password of your choice; Compose refuses to start while it is empty. If port `5433` or `8081` is in use, change `POSTGRES_PORT` or `APP_PORT`.

2. Start PostgreSQL and the API, then check their health. `up --wait` returns once both services are healthy:

   ```bash
   docker compose up --detach --build --wait
   docker compose ps                       # both services show (healthy)
   curl http://localhost:8081/health       # {"status":"ok"}
   ```

3. Open **http://localhost:8081** in a browser to use the dashboard. To call the API directly instead, create a transfer and list the customer's transfers:

   ```bash
   curl -i -X POST http://localhost:8081/transfers -H "Content-Type: application/json" -d '{"customerId":1,"recipientId":2,"amount":100.00}'
   curl http://localhost:8081/customers/1/transfers
   ```

   In PowerShell, use `curl.exe` for the `GET` requests, and send the `POST` with `Invoke-RestMethod -Method Post -Uri http://localhost:8081/transfers -ContentType application/json -Body '{"customerId":1,"recipientId":2,"amount":100.00}'`.

4. Stop the application with `docker compose down`. This removes the containers but keeps the database.

> **Warning:** `docker compose down --volumes` permanently deletes all database data, including every transfer created through the API. The next start reloads the original sample data.

## Testing and CI/CD

Unit and controller tests need no database. The PostgreSQL integration tests, which cover the API and the reporting queries, run only when `DB_URL` points to a database with `schema.sql` applied, such as the Compose `db` service. Without `DB_URL`, Maven reports them as skipped. The tests roll back their data. Run the complete suite with the `DB_PASSWORD` value from `.env`:

```powershell
docker compose up --detach --wait db
$env:DB_URL = "jdbc:postgresql://localhost:5433/paybridge"; $env:DB_PASSWORD = "YOUR_PASSWORD"
.\mvnw.cmd clean verify
```

On macOS or Linux, run `DB_URL=jdbc:postgresql://localhost:5433/paybridge DB_PASSWORD=YOUR_PASSWORD ./mvnw clean verify`. A successful run reports `Tests run: 38, Failures: 0, Errors: 0, Skipped: 0`. To run the API from source instead (JDK 21 required), set the same variables and run `.\mvnw.cmd spring-boot:run`. The API then listens on `http://localhost:8080`.

GitHub Actions (`.github/workflows/ci.yml`) runs on every push and pull request to `main`. It starts PostgreSQL with a random, masked password and runs `./mvnw -B clean verify`, failing the build if any test was skipped. It then builds the Docker image, starts the container and checks `/health` and a sample transfer. At the end, it always removes the containers and database volume it created. These exist only on the temporary GitHub-hosted runner, so CI never affects a developer's local containers or database.

## Security and Limitations

PayBridge is an assessment prototype, **not production-ready financial infrastructure**, and must not be used to process real customer funds.

- **No authentication or authorization:** any client can create, view or cancel any customer's transfers.
- **No idempotency keys:** retrying `POST /transfers` creates a duplicate transfer.
- **No payment settlement:** no money moves, and no endpoint marks a transfer `PAID` or `FAILED`; those statuses appear only in the sample data.
- **No TLS, rate limiting or audit trail.**

Controls in place: no credentials are committed, since `.env` is excluded from both Git and the Docker build. All SQL is parameterized, error responses contain no internal details, and the container runs as a non-root user with its ports bound to `127.0.0.1`.
