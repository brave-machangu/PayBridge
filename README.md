# PayBridge

PayBridge is a small USD money-transfer service built for the Wiremit Graduate Trainee Technical Practical Assessment.

In the assessment scenario, customers send USD to recipients they have saved. Each transfer amount must be between USD 10 and USD 1,000, the fee is 3% of the amount with a minimum of USD 2.00, and the customer pays the amount plus the fee.

## Implementation Status

| Task | Scope | Status |
| --- | --- | --- |
| 01 – Database | PostgreSQL schema, sample data and reporting queries | **Complete** |
| 02 – Fee calculation | `BigDecimal` fee calculator with unit tests | **Complete** |
| 03 – REST API | Five endpoints on PostgreSQL through Spring JDBC, with automated tests | **Complete** |
| 04 – Run it anywhere | Dockerfile, Docker Compose, `.env.example`, GitHub Actions CI | **Complete** |
| 05 – Presentation | Live demonstration and walkthrough | Not yet delivered |

The application also contains a preliminary `GET /api/welcome` endpoint from an initial Spring Boot exercise, which is not an assessment deliverable.

## Engineering Focus

My primary engineering strength, and my chosen focus for this assessment, is DevOps engineering. The aim is a service that another developer can build, test and run the same way on any machine.

Task 04 delivers this as follows:

- One command, `docker compose up --detach --build --wait`, builds the API and starts it with PostgreSQL. The schema and sample data load automatically on first start.
- A multi-stage Dockerfile produces a runtime image that contains only a Java 21 JRE and the packaged application, and runs as a non-root user.
- All configuration comes from environment variables. `.env.example` documents them, and no credentials are committed.
- Health checks control the startup order. The API starts only after PostgreSQL accepts connections, and is reported healthy only when it can query the database.
- GitHub Actions runs the full test suite against PostgreSQL started from the same `compose.yaml`, then builds the image and smoke-tests the running container.

## Technology Stack

| Component | Version | Notes |
| --- | --- | --- |
| Java | 21 | Set by `java.version` in `pom.xml` |
| Spring Boot | 4.2.0 | `spring-boot-starter-webmvc`, `spring-boot-starter-jdbc` (`JdbcTemplate`, HikariCP connection pool) |
| Maven | 3.10.2 | Provided by the Maven Wrapper; no separate installation needed |
| PostgreSQL | 16 | Official `postgres:16-alpine` Docker image |
| PostgreSQL JDBC driver | 42.7.14 | Managed by Spring Boot |
| JUnit Jupiter | 6.1.3 | Managed by Spring Boot through `spring-boot-starter-webmvc-test` |
| Docker and Docker Compose | Compose v2 | Builds the application image and runs PostgreSQL and the API together |
| Base images | — | `eclipse-temurin:21-jdk-noble` (build stage), `eclipse-temurin:21-jre-alpine` (runtime stage) |
| GitHub Actions | — | CI on `ubuntu-24.04` with `actions/checkout@v7` and `actions/setup-java@v6` |

## Project Structure

```text
paybridge/
├── .github/workflows/
│   └── ci.yml              # GitHub Actions pipeline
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
├── .dockerignore           # Limits the Docker build context to the files the build needs
├── .env.example            # Template for the Docker Compose .env file (no real values)
├── compose.yaml            # PostgreSQL and API services
├── Dockerfile              # Multi-stage image build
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

## Docker Architecture

Docker Compose runs two services on a private Compose network. Their ports are published on `127.0.0.1` only, so they cannot be reached from other machines.

```text
Host (127.0.0.1)        Docker Compose project "paybridge"
----------------        -----------------------------------------------------------
localhost:8081  ──────► app  image paybridge:local, port 8080, user 10001 (not root)
                              │  DB_URL=jdbc:postgresql://db:5432/paybridge
                              ▼
localhost:5433  ──────► db   image postgres:16-alpine, port 5432
                              │
                              ▼
                        named volume paybridge_pgdata  →  /var/lib/postgresql/data
```

| Service | What it runs | Health check | Starts after |
| --- | --- | --- | --- |
| `db` | `postgres:16-alpine` with database `paybridge`. `database/schema.sql` and `database/sample_data.sql` are mounted read-only into `/docker-entrypoint-initdb.d/`. | `pg_isready -h 127.0.0.1` | — |
| `app` | The image built from `Dockerfile` | `GET /health` returns `200` | `db` is healthy |

Startup order:

1. `db` starts. If its data volume is empty, PostgreSQL runs `01-schema.sql` and then `02-sample_data.sql`.
2. The `db` health check passes once PostgreSQL accepts TCP connections. While the init scripts run, PostgreSQL listens only on a local socket, so a TCP check cannot pass before initialization has finished.
3. `app` starts only when `db` is healthy (`depends_on` with `condition: service_healthy`). It connects to `db:5432`; Compose's network resolves the service name `db` to the database container.
4. `app` is reported healthy when `/health` returns `200`, which requires a successful database query.

The image is built in two stages:

| Stage | Base image | Contents |
| --- | --- | --- |
| Build | `eclipse-temurin:21-jdk-noble` | Runs the project's Maven Wrapper, so the image uses the same Maven version as local builds and CI. `pom.xml` is copied before the source code, so the dependency download is cached as a separate layer and repeated only when `pom.xml` changes. |
| Runtime | `eclipse-temurin:21-jre-alpine` | Only the JRE and the packaged jar. There is no source code, Maven or JDK. The jar is owned by root and readable, but not writable, by the unprivileged `paybridge` user. |

`ENTRYPOINT` uses the exec form, so Java runs as process 1 and receives the stop signal directly. Spring Boot then shuts down gracefully. Tests are not run during the image build, because CI runs the full test suite against PostgreSQL before it builds the image.

`.dockerignore` excludes everything by default and allows only `mvnw`, `.mvn/`, `pom.xml` and `src/`. This keeps `.git`, `target/`, `.env` files, private documentation and IDE settings out of the build context. Any new file stays excluded unless it is added explicitly.

## Running PayBridge

There are two ways to run PayBridge. They use different ports, so both can run at the same time.

| | Containerized (Docker Compose) | Local development |
| --- | --- | --- |
| Application | Runs in the `app` container | Runs on your machine with `mvnw spring-boot:run` |
| PostgreSQL | `db` service on `localhost:5433` | A `paybridge-postgres` container you start yourself, on `localhost:5432` |
| Schema and sample data | Loaded automatically on first start | Loaded manually with `psql` |
| Configuration | `.env` file | `DB_URL`, `DB_USERNAME` and `DB_PASSWORD` environment variables |
| API address | `http://localhost:8081` | `http://localhost:8080` |
| Use it for | Running the complete system as it is delivered, as CI does | Changing and debugging code, running tests from the IDE |

### Prerequisites

| Requirement | Containerized | Local development |
| --- | --- | --- |
| Docker with Compose v2 (`docker compose`); on Windows and macOS, Docker Desktop | Required | Required, to run PostgreSQL |
| JDK 21 | Not needed; the image build uses its own JDK | Required |
| Internet access on the first build, for the base images, Maven and the project dependencies | Required | Required |
| A SQL client such as DBeaver | Optional | Optional |

## Run with Docker Compose

All commands run from the project root and work in PowerShell and in Bash. In PowerShell, use `curl.exe` instead of `curl`.

### 1. Configure the Environment

Create `.env` from the template:

```powershell
# Windows (PowerShell)
Copy-Item .env.example .env
```

```bash
# macOS / Linux / Git Bash
cp .env.example .env
```

Open `.env` and set `DB_PASSWORD` to a password of your choice. `.env` is ignored by Git; never commit it.

| Variable | Default | Purpose |
| --- | --- | --- |
| `DB_USERNAME` | `paybridge` | PostgreSQL user, created on first start and used by the application |
| `DB_PASSWORD` | *(none)* | PostgreSQL password; required. Compose refuses to start while it is empty. |
| `POSTGRES_PORT` | `5433` | Host port for PostgreSQL |
| `APP_PORT` | `8081` | Host port for the API |

`DB_URL` is not configurable here. Compose sets it to `jdbc:postgresql://db:5432/paybridge`, the database's address inside the Compose network. The `5432` in it is the container port; `POSTGRES_PORT` changes only the port published on the host.

Variables already set in your shell take precedence over `.env`. If you set `$env:DB_PASSWORD` for local development in the same PowerShell window, Compose uses that value. Open a new terminal, or run `Remove-Item Env:DB_PASSWORD`, first.

### 2. Start the System

```bash
docker compose up --detach --build --wait
```

The command builds the image, starts both containers and returns once both health checks pass. The first build downloads Maven and the dependencies and takes a few minutes; later builds reuse the cached layers. Run the same command again after changing the code to rebuild and restart the application.

### 3. Verify the Running Application

```bash
docker compose ps
curl http://localhost:8081/health
curl http://localhost:8081/customers/1/transfers
curl -i -X POST http://localhost:8081/transfers -H "Content-Type: application/json" -d '{"customerId":1,"recipientId":2,"amount":100.00}'
```

`docker compose ps` should show both services as `(healthy)`, and `/health` should return `{"status":"ok"}`. The other endpoints are described under [REST API](#rest-api).

To open a SQL shell on the Compose database, or to run the reporting queries against it:

```bash
docker compose exec db psql -U paybridge -d paybridge
```

```powershell
# Windows (PowerShell)
Get-Content database/queries.sql | docker compose exec -T db psql -U paybridge -d paybridge
```

```bash
# macOS / Linux / Git Bash
docker compose exec -T db psql -U paybridge -d paybridge < database/queries.sql
```

A SQL client can also connect to `localhost:5433`, with database `paybridge`, user `paybridge` and the password from `.env`.

### 4. Inspect Container Logs

The application and PostgreSQL write their logs to standard output, where Docker collects them.

```bash
docker compose logs app            # application log
docker compose logs db             # PostgreSQL log, including the init scripts on first start
docker compose logs --follow app   # stream new lines; press Ctrl+C to stop
```

### 5. Stop the Containers

```bash
docker compose stop    # stop the containers; start them again with: docker compose start
docker compose down    # remove the containers and the network; the database volume is kept
```

### 6. How the Database Volume Persists

PostgreSQL stores its data in the named volume `paybridge_pgdata`. Docker manages the volume separately from the containers, so the data survives `docker compose stop`, `docker compose down`, image rebuilds and container restarts.

The init scripts run only when the volume is empty, which means only on the very first start. On later starts, the `db` log shows `Skipping initialization`. As a result:

- Transfers you create through the API remain after a restart.
- Changes to `database/schema.sql` or `database/sample_data.sql` do not affect an existing volume.
- The database password is set when the volume is initialized. Changing `DB_PASSWORD` in `.env` later does not change it, and the application then fails to authenticate (`/health` returns `503`).
- If an init script fails on the first start, the `db` container stops and the volume remains partly initialized. Correct the script, then reset the database.

```bash
docker volume ls --filter name=paybridge_pgdata
```

### 7. Reset the Database

Resetting deletes the volume, so the next start loads the schema and sample data again. Do this only when you intend to discard the data: for example, to restore the sample data before a demonstration, after changing the SQL scripts, or after changing `DB_PASSWORD`.

```bash
docker compose down --volumes
docker compose up --detach --build --wait
```

**This permanently deletes all data in the Compose database**, including every transfer created through the API. It does not affect the separate `paybridge-postgres` container used for local development.

## Local Development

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

The integration tests can also run against the Compose database, as CI does. Use `jdbc:postgresql://localhost:5433/paybridge` as `DB_URL` and the password from `.env`.

The test rows are rolled back, but PostgreSQL does not roll back identity sequence values. After a test run, the next transfer created through the API therefore receives a higher ID than the sample data suggests (for example `16` instead of `11`).

## Continuous Integration

`.github/workflows/ci.yml` runs on every push to `main` and on every pull request that targets `main`. It has one job on a GitHub-hosted `ubuntu-24.04` runner, which uses the same `compose.yaml` as local containerized runs.

| Step | Purpose |
| --- | --- |
| Check out the repository | `persist-credentials: false`, so the GitHub token is not left in the checkout |
| Generate a disposable database password | `openssl rand -hex 24` creates a new password for each run. It is masked in the logs and protects only that run's throwaway database. |
| Set up Java 21 | Temurin JDK 21, with the Maven dependency cache |
| Start PostgreSQL and wait until it is healthy | `docker compose up --detach --wait db` loads the schema and sample data, as it does locally |
| Make the Maven Wrapper executable | `mvnw` is stored in Git without the executable bit, which Linux needs to run `./mvnw` |
| Run the full test suite | `./mvnw -B clean verify`, with `DB_URL=jdbc:postgresql://localhost:5433/paybridge` and the job's `DB_USERNAME` and `DB_PASSWORD` |
| Fail if any test was skipped | The integration tests skip themselves when `DB_URL` is missing. This step fails the build if any Surefire report records a skipped test, so a configuration mistake cannot produce a passing build without the integration tests. |
| Build the Docker image | `docker compose build app` |
| Start the application and wait until it is healthy | `docker compose up --detach --wait app` |
| Smoke-test the running container | `/health` must return `{"status":"ok"}`, and `/transfers/1` must return the sample transfer, which proves the init scripts ran |
| Show container status and logs | Runs only when an earlier step failed |
| Remove containers, network and database volume | `docker compose down --volumes --remove-orphans`; runs on success, failure and cancellation |

Other settings:

- `permissions: contents: read`. The workflow cannot push code, publish packages or change the repository.
- No image is pushed to a registry, and nothing is deployed.
- No GitHub secret is required, so pull requests from forks run the same checks.
- A newer push to the same branch or pull request cancels the run still in progress, and each run has a 20-minute time limit.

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

- No passwords, keys or other credentials are committed. The commands above use the placeholder `YOUR_LOCAL_PASSWORD`, and `.env.example` leaves `DB_PASSWORD` empty.
- Database credentials come only from environment variables. `DB_PASSWORD` has no default in `application.properties`, and Docker Compose refuses to start while it is empty.
- `.gitignore` excludes `.env` and `.env.*` files, except `.env.example`. `.dockerignore` keeps `.env` files out of the Docker build context, so credentials never reach an image layer.
- The application container runs as an unprivileged user (UID 10001), and its runtime image contains no compiler, build tool or source code.
- The Compose ports are published on `127.0.0.1` only.
- CI generates a new, masked database password for every run, and the workflow has read-only repository permissions.
- Error responses never include stack traces, SQL or connection details; those are logged on the server only.
- All SQL uses `?` parameters, so request values are never concatenated into SQL.
- The repository contains no real customer data.
