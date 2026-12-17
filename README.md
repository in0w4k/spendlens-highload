# SpendLens

Event-driven personal finance platform: expense capture, budget tracking, recurring subscription detection and shared debt management. Built with Java 17, Spring Boot 3.4, Apache Kafka 3.9 (KRaft), PostgreSQL 16, Redis 7, Nginx and Docker Compose.

## Architecture

![SpendLens architecture](docs/architecture.png)

```mermaid
flowchart TB
    client([Web UI / Telegram Mini App]) --> nginx[Nginx :3000<br/>API gateway + round-robin LB]

    subgraph svc [Spring Boot services]
        direction LR
        expense[expense-service :8081]
        b1[budget-service-1 :8082]
        b2[budget-service-2 :8086]
        sub[subscription-service :8083]
        debt[debt-service :8084]
        notif[notification-service :8085]
    end

    nginx --> expense & sub & debt & notif
    nginx -->|budget_backend| b1 & b2

    subgraph kafka [Kafka KRaft x3 · RF=3 · min ISR=2]
        direction LR
        T1{{expenses}}
        T2{{budget-alerts}}
        T3{{reminders}}
        DLT{{expenses.DLT / budget-alerts.DLT / reminders.DLT}}
    end

    expense -->|outbox relay, acks=all| T1
    T1 --> b1 & b2 & sub & debt
    b1 & b2 --> T2
    sub & debt --> T3
    T2 & T3 --> notif
    T1 & T2 & T3 -.->|after 3 retries| DLT

    subgraph data [Storage]
        direction LR
        edb[(expense_db :5438<br/>monthly partitions)]
        bdb[(budget_db :5434)]
        redis[(Redis 7 :6379)]
        sdb[(subscription_db :5435)]
        ddb[(debt_db :5436)]
        ndb[(notification_db :5437)]
    end

    expense --- edb
    b1 & b2 --- bdb
    b1 & b2 --- redis
    sub --- sdb
    debt --- ddb
    notif --- ndb
```

## Topology

| Component | Container | Host port | Notes |
|---|---|---:|---|
| Kafka broker + controller 1 | `spendlens-kafka-1` | `9092` | KRaft `broker,controller`, node id 1, internal `kafka-1:29092`, controller `kafka-1:29093` |
| Kafka broker + controller 2 | `spendlens-kafka-2` | `9094` | node id 2 |
| Kafka broker + controller 3 | `spendlens-kafka-3` | `9096` | node id 3 |
| Kafka UI | `spendlens-kafka-ui` | `8090` | bootstrap `kafka-1:29092,kafka-2:29092,kafka-3:29092` |
| Redis 7 | `spendlens-redis` | `6379` | budget statistics cache, `allkeys-lru`, 128 MB |
| `expense-service` | `spendlens-expense-service` | `8081` | expense ingestion, smart text parser, outbox, analytics, Protobuf |
| `budget-service` × 2 | `spendlens-budget-service-1`, `-2` | `8082`, `8086` | stateless replicas behind Nginx, shared `budget_db`, shared Redis |
| `subscription-service` | `spendlens-subscription-service` | `8083` | recurring payment detection |
| `debt-service` | `spendlens-debt-service` | `8084` | shared expense splits and repayments |
| `notification-service` | `spendlens-notification-service` | `8085` | alert persistence and Telegram delivery |
| Nginx (Web UI + gateway) | `spendlens-web-ui` | `3000` | static UI, reverse proxy, round-robin LB for `/api/v1/budgets` |
| PostgreSQL 16 × 5 | `spendlens-*-db` | `5438`, `5434`, `5435`, `5436`, `5437` | database per service |

Cluster settings: `KAFKA_DEFAULT_REPLICATION_FACTOR=3`, `KAFKA_MIN_INSYNC_REPLICAS=2`, `KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR=3`, `KAFKA_TRANSACTION_STATE_LOG_REPLICATION_FACTOR=3`, `KAFKA_TRANSACTION_STATE_LOG_MIN_ISR=2`, `KAFKA_NUM_PARTITIONS=3`. Every JVM runs with `-Xmx256m -Xms128m` and every Kafka broker with `-Xmx256M -Xms128M`.

## Services and Kafka topics

| Service | Database | Consumes | Produces |
|---|---|---|---|
| `expense-service` | `expense_db` | | `expenses` (via transactional outbox) |
| `budget-service` | `budget_db` | `expenses` | `budget-alerts` |
| `subscription-service` | `subscription_db` | `expenses` | `reminders` |
| `debt-service` | `debt_db` | `expenses` | `reminders` |
| `notification-service` | `notification_db` | `budget-alerts`, `reminders` | |

Failed records are retried 3 times with exponential back-off (500 ms, ×2) by `DefaultErrorHandler`, then published by `DeadLetterPublishingRecoverer` to `expenses.DLT`, `budget-alerts.DLT` or `reminders.DLT`.

## DDIA concepts in the code

| # | Topic | Mechanism | Where |
|---:|---|---|---|
| 1 | Reliability, scalability, maintainability | Two stateless `budget-service` replicas behind an Nginx upstream, container healthchecks on `/actuator/health`, bounded JVM heaps, `depends_on: service_healthy` start ordering | `docker-compose.yml`, `web-ui/nginx.conf` |
| 2 | Data models and query languages | Relational schema per service plus a document-style `JSONB debtor_shares` column with a GIN index; analytics with SQL window functions (`SUM(...) OVER (ORDER BY day)` for the running total) | `expense-service/.../V1__init_expense_schema.sql`, `ExpenseAnalyticsService.java` |
| 3 | Storage and retrieval | Composite B-tree indexes `(user_id, category, created_at DESC)`, partial index on pending outbox rows, `EXPLAIN (ANALYZE, BUFFERS)` verification | `V1__init_expense_schema.sql`, `benchmarks/run_benchmarks.py` |
| 4 | Encoding and evolution | Protobuf (`expense_events.proto`, numbered fields, `schema_version`) vs JSON size and speed; `application/x-protobuf` endpoint | `common-events/src/main/proto`, `ExpenseProtoCodec.java`, `/api/v1/expenses/{userId}/encoding-benchmark` |
| 5 | Replication | Kafka replication factor 3, `min.insync.replicas=2`, producers with `acks=all`, `enable.idempotence=true`, `retries=10` | `docker-compose.yml`, `*/application.yml`, `KafkaTopicConfig.java` |
| 6 | Partitioning | PostgreSQL range partitioning of `expenses` by month (`expenses_2026_10` … `expenses_2027_01`, default partition) with partition pruning; Kafka topics with 3 partitions keyed by `userId` | `V1__init_expense_schema.sql`, `KafkaTopicConfig.java` |
| 7 | Transactions | Pessimistic `SELECT … FOR UPDATE` (`@Lock(PESSIMISTIC_WRITE)`) plus optimistic `@Version` on `shared_debts` to prevent lost updates; `FOR UPDATE SKIP LOCKED` in the outbox relay; HTTP `Idempotency-Key` table | `SharedDebtRepository.java`, `SharedDebt.java`, `OutboxEventRepository.java`, `IdempotencyKey.java` |
| 8 | Trouble with distributed systems | Retries with exponential back-off, timeouts, Dead Letter Topics, idempotent consumers (`INSERT … ON CONFLICT (event_id) DO NOTHING`), chaos test that stops a broker | `*/config/KafkaConsumerConfig.java`, `ProcessedEventRepository.java`, `benchmarks/run_benchmarks.py --chaos` |
| 9 | Consistency and consensus | KRaft controller quorum (`1@kafka-1,2@kafka-2,3@kafka-3`) elects partition leaders through Raft; writes keep succeeding with 2 of 3 nodes; Redis cache entries evicted on every write to keep reads consistent | `docker-compose.yml`, `BudgetAnalyzerService.java` |
| 10 | Stream processing and derived data | Transactional outbox → Kafka → derived views in budget, subscription and debt databases; saga compensation on `ExpenseDeleted`; Redis as a derived cache with `X-Cache: HIT/MISS` | `OutboxRelayService.java`, `BudgetAnalyzerService.java`, `DebtAppService.java`, `SubscriptionDetectorService.java` |

Schemas of all five databases are managed by Flyway (`db/migration/V1__*.sql`) and Hibernate runs with `ddl-auto: validate`.

## Quick start

1. Copy `.env.example` to `.env` and optionally set `TELEGRAM_BOT_TOKEN`, `TELEGRAM_CHAT_ID` and `GROQ_API_KEY`.
2. Start everything:
   ```powershell
   docker compose up --build -d
   docker compose ps
   ```
   First start takes a few minutes: the Maven build runs inside Docker, and the services wait until all three Kafka brokers, Redis and their databases are healthy.

If you ran an older version that created tables with `ddl-auto: update`, reset the volumes once with `docker compose down -v` so Flyway can create the schemas.

## Endpoints

- Web UI and API gateway: http://localhost:3000 (the **Analytics & System** tab shows category analytics, the running total, `X-Cache` / `X-Instance-Id` of the last budget response and a JSON vs Protobuf comparison)
- Kafka UI: http://localhost:8090
- Health: `GET http://localhost:808{1..5}/actuator/health`
- Swagger UI: `http://localhost:<service-port>/swagger-ui.html`

| Method | Path | Notes |
|---|---|---|
| `POST` | `/api/v1/expenses` | `Idempotency-Key: <uuid>` header; a repeat returns `200 OK` with `X-Idempotency-Replayed: true` |
| `GET` | `/api/v1/expenses/{userId}/analytics` | spending by category and running total by day |
| `GET` | `/api/v1/expenses/{userId}/protobuf` | `application/x-protobuf` |
| `GET` | `/api/v1/expenses/{userId}/encoding-benchmark` | JSON vs Protobuf bytes and serialization time |
| `GET` | `/api/v1/budgets/{userId}/stats` | `X-Cache: HIT \| MISS`, `X-Instance-Id: budget-1 \| budget-2` |
| `POST` | `/api/v1/debts`, `/api/v1/repayments` | debt creation and repayment under row-level locks |

## Benchmarks

```powershell
python benchmarks/run_benchmarks.py          # seed, EXPLAIN, locking, idempotency, cache/LB, encoding
python benchmarks/run_benchmarks.py --chaos  # also stops kafka-2 and checks failover
python benchmarks/run_benchmarks.py --skip-seed
```

The script uses only the Python 3 standard library and `docker exec` for `psql`. It seeds 50,000 expenses spread over October to December 2026, checks that a December query touches only `expenses_2026_12`, runs 10 parallel repayments of 1000.00 against a 10000.00 debt, sends 5 requests with one `Idempotency-Key`, measures Redis HIT/MISS latency and the Nginx split between replicas, compares JSON and Protobuf, and with `--chaos` writes an expense while `spendlens-kafka-2` is stopped. The report is also saved to `benchmarks/last_run.txt`.

### Results

Output of `python benchmarks/run_benchmarks.py --chaos`:

```text
BENCHMARK_OUTPUT_PLACEHOLDER
```

## Stop / reset

```powershell
docker compose down      # stop containers, keep volumes
docker compose down -v   # stop containers and wipe Kafka and database volumes
```
