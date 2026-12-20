# Payment Service (InnoBoard)

Spring Boot microservice managing payments for orders.

## Stack

- Java 25 (LTS)
- Spring Boot 4.1.1 (Web MVC, Data MongoDB, Validation, Actuator)
- Spring Security OAuth2 Resource Server (JWT, RS256 via auth-service JWKS)
- MongoDB (collection `payments`)
- Kafka (KRaft, `apache/kafka:4.0.0`)
- Liquibase + liquibase-mongodb extension (collection/index migrations)
- Lombok

## Security

The service acts as an OAuth2 Resource Server. Incoming `Authorization: Bearer`
tokens are validated locally against the auth-service JWKS endpoint
(`GET /.well-known/jwks.json`), including signature, expiry and the
`type: access` claim check. The `role` claim is mapped to Spring Security
authorities (`ROLE_ADMIN`, `ROLE_USER`) and enforced with method-level security:

- the payment owner (`user_id`) is always taken from the JWT `user_id` claim,
  never from the request body (no BOLA/IDOR);
- `ADMIN` can read any payment and see global summaries;
- `USER` can only read own payments and own summary.

## Data model (Task: DB structure)

Document collection `payments` with fields:

| Field            | Description                          |
|------------------|--------------------------------------|
| `id`             | document id                          |
| `order_id`       | reference to the related order       |
| `user_id`        | reference to the paying user         |
| `status`         | payment status (PENDING / SUCCESS / FAILED) |
| `timestamp`      | payment timestamp                    |
| `payment_amount` | payment amount                       |

The collection and all indexes are created exclusively by Liquibase
(`src/main/resources/db/changelog`).

Indexes (each tied to a known access scenario):

| Index                            | Purpose                                          |
|----------------------------------|--------------------------------------------------|
| `idx_payments_user_id`           | payments of a user                               |
| `idx_payments_order_id`          | payments of an order                             |
| `idx_payments_status`            | payments filtered by status                      |
| `idx_payments_user_id_timestamp` | sum of payments in a date range for one user     |
| `idx_payments_timestamp`         | sum of payments in a date range for all users    |

`user_id` and `order_id` are logical references to other services and have no
database-level references (cross-service boundary).

## DAO Layer (Task: DAO Layer)

`PaymentEntity` (`@Document("payments")`) maps the schema fields
(`order_id`, `user_id`, `status`, `timestamp`, `payment_amount` — snake_case
in the document, camelCase in Java). `id` is a database-generated ObjectId;
amounts are `BigDecimal` (Decimal128), `timestamp` is `Instant`,
`user_id` is `Long`, and `status` is the `PaymentStatus` enum
(`PENDING` / `SUCCESS` / `FAILED`, stored by name).

`PaymentRepository` extends `MongoRepository` plus a custom fragment:

| Method | Purpose |
|--------|---------|
| `findPayments(userId, orderId, status, pageable)` | paginated payments by any combination of user/order/status (nulls skipped), sorted by timestamp |
| `sumByUserIdAndTimestampBetween(userId, from, to)` | total SUCCESS amount for one user in an inclusive date range |
| `sumByTimestampBetween(from, to)` | total SUCCESS amount for all users in an inclusive date range |

The two sum methods use aggregation (`match` + `group` → `$sum`) counting
`SUCCESS` payments only, backed by the `idx_payments_user_id_timestamp` /
`idx_payments_timestamp` indexes. `sum` returns `0` when the range matches no
payments.

## Service Layer (Task: Service Layer)

Controller operates DTOs, the DAO layer operates entities; mapping is done by
MapStruct (`PaymentMapper`).

Endpoints (`/api/payments`, all authenticated):

| Method | Path | Access | Purpose |
|--------|------|--------|---------|
| POST | `/api/payments` | any user | create payment: `userId` is taken from the JWT; stored as `PENDING`, returns **202 Accepted**; finalized asynchronously by the random-number API (even → SUCCESS, odd → FAILED) |
| GET | `/api/payments/{id}` | owner or ADMIN | single payment; 404 when missing, 403 when it belongs to someone else |
| GET | `/api/payments?userId=&orderId=&status=&page=&size=` | any user (paginated) | for a USER the `userId` filter is forced to the caller's own id; ADMIN may filter by any user or omit it |
| GET | `/api/payments/users/{user_id}/summary?from=&to=` | owner or ADMIN | total SUCCESS amount of one user in a date range |
| GET | `/api/payments/summary?from=&to=` | ADMIN | total SUCCESS amount of all users in a date range |

`CreatePaymentRequest` carries validation annotations (`@NotBlank` orderId,
`@NotNull @Positive` amount); invalid bodies → 400 with field errors. The
client never supplies `userId` — it comes from the JWT (rule: owner id is not
client-chosen). `timestamp` is set server-side, `id` is database-generated.

Payment lifecycle: `PENDING` → `SUCCESS` / `FAILED`. Creation stores the
`PENDING` document and returns 202 immediately; `PaymentFinalizationProcessor`
(`@Async`) calls the random-number API afterwards (3 attempts with backoff).
If the API stays unavailable, the payment is marked `FAILED` and the event is
published, so a payment never gets stuck in `PENDING`. Date-range sums count
`SUCCESS` payments only.

A second payment for the same order is rejected with 409 while a `PENDING` or
`SUCCESS` payment exists (backed by partial unique indexes in MongoDB and an
application-level check); after a `FAILED` payment the order can be paid
again. The service trusts `orderId` — it does not verify that the order
belongs to the payer; ownership is enforced by the Order Service and its
idempotent event consumer.

Writes rely on single-document atomicity: this deployment runs standalone
MongoDB without a replica set, so `MongoTransactionManager` is unavailable.
The same reason is documented in the JavaDoc of the write path.

## Kafka (Task: Kafka)

Kafka runs in Docker (KRaft, `apache/kafka:4.0.0`). After a payment reaches a
final state and the result is saved, the service publishes a single
`PAYMENT_COMPLETED` event as JSON (Boot ObjectMapper, String payload) to the
`payment-events` topic, keyed by `orderId`. No intermediate events are sent
for `PENDING` payments.

```json
{"type":"PAYMENT_COMPLETED","paymentId":"...","orderId":"...","userId":1,
 "status":"SUCCESS","timestamp":"...ISO-8601...","paymentAmount":99.99}
```

Order Service consumes this topic and moves the order status
(`SUCCESS` → `PAID`, `FAILED` → `PAYMENT_FAILED`, only from `NEW`); records
with unknown `type` or unknown status are dead-lettered by the consumer.

Kafka delivery is at-least-once and publishing is not atomic with the Mongo
save (standalone MongoDB has no transactions to coordinate across systems).
Finalization is idempotent: the terminal status is written with a conditional
update matched only against a still-`PENDING` document, so a repeated or
concurrent finalization (recovery job, second instance) can never overwrite
the first result or publish a conflicting event.

Every final payment carries an `event_sent` flag that is set by an atomic
single-field update only after a successful send. A scheduled recovery job
(`PaymentRecoveryJob`) re-finalizes `PENDING` payments older than
`PENDING_STALE_DURATION` (a crash between save and finalization can no longer
leave a payment pending forever) and republishes results whose `event_sent`
flag is still false, but only after a grace period past `finalized_at`
(`RESEND_GRACE_DURATION`) — a send that is still in flight is not duplicated.
Each payment is processed independently (one failure does not stop the rest),
and the resend query is backed by a partial index. The consumer is idempotent
for already processed orders, so at-least-once redelivery is safe.

All settings are provided via environment variables. Local values live in an
ignored `.env` (see `.env.example`):

| Variable         | Default (local)                              | Description                    |
|------------------|----------------------------------------------|--------------------------------|
| `EVENT_RESEND_DELAY`   | `PT30S`                                | Recovery job: unsent-event republication interval |
| `PENDING_RECHECK_DELAY` | `PT30S`                               | Recovery job: stale-PENDING re-check interval     |
| `PENDING_STALE_DURATION` | `PT1M`                               | A PENDING payment older than this is re-finalized |
| `RESEND_GRACE_DURATION` | `PT10S`                              | Resend only results finalized earlier than now minus this |
| `MONGO_URI`      | — (docker profile only)                      | MongoDB connection URI (compose sets it) |
| `SERVER_PORT`    | `8084`                                       | HTTP port                      |
| `AUTH_SERVICE_URL` | `http://localhost:8081`                    | auth-service base URL (JWKS)   |
| `MONGO_USER`     | — (no default, required)                     | Mongo user (compose + local profile) |
| `MONGO_PASSWORD` | — (no default, required)                     | Mongo password (compose + local profile) |
| `MONGO_DB`       | — (no default, required)                     | Mongo database (compose + local profile) |
| `KAFKA_BOOTSTRAP_SERVERS` | `localhost:29092`                   | Kafka brokers (EXTERNAL listener of the dev compose) |
| `PAYMENT_EVENTS_TOPIC` | `payment-events`                        | PAYMENT_COMPLETED event topic  |
| `RANDOM_NUMBER_URL` | random.org integers endpoint               | External random number API     |
| `RANDOM_NUMBER_CONNECT_TIMEOUT` | `2s`                           | Random API connect timeout     |
| `RANDOM_NUMBER_READ_TIMEOUT` | `5s`                              | Random API read timeout        |

## Running locally

Start the dev infrastructure — its host ports (Mongo 27017, Kafka EXTERNAL
listener 29092) are published by the dev compose so a locally run application
can reach them:

```bash
docker compose up -d payment-mongo payment-kafka
```

Then run the app locally with the `local` profile (JWT validation requires a
running auth-service):

```bash
cp .env.example .env
set -a; source .env; set +a   # MONGO_USER, MONGO_PASSWORD, MONGO_DB, ...
export JAVA_HOME=/path/to/jdk-25
./mvnw spring-boot:run
```

The `local` profile builds the Mongo URI from `MONGO_USER` / `MONGO_PASSWORD`
/ `MONGO_DB` (the dev compose Mongo has auth enabled, so the connection string
is `mongodb://<user>:<pass>@localhost:27017/<db>?authSource=admin`);
`AUTH_SERVICE_URL` points at the locally running auth-service. The `docker`
profile takes `MONGO_URI` and `payment-kafka:9092` from the compose
environment.

## Profiles

- `application.yml` — shared settings (server, security, Liquibase, Kafka
  serializers, recovery timeouts);
- `application-local.yml` — host-specific addresses for running the app on the
  host against the dev compose (`localhost` Mongo/Kafka, random.org);
- `application-docker.yml` — in-container addresses
  (`MONGO_URI`, `payment-kafka:9092`).

## Running with docker compose

```bash
cp .env.example .env
docker compose up -d --build
```

The application itself publishes no host port — externally the system is
reachable only through the api-gateway (in the `infra` repository). The
developer ports above (27017/29092) exist only so the locally run app can
reach its own infrastructure; the master compose in `infra` publishes nothing
but the gateway.

Liquibase applies the changelogs on app startup (collection `payments` +
indexes).
