# SpendLens

Event-driven personal finance, budget tracking, recurring subscription detection, and shared debt management platform built with Java 17, Spring Boot 3.4, Apache Kafka (KRaft), PostgreSQL 16, and Docker Compose.

## Services & Databases

| Service | Port | Database (Port) | Role | Kafka Topics |
|---|---:|---|---|---|
| `expense-service` | `8081` | `expense_db` (`5438`) | Expense ingestion, NLP/Groq parser, Telegram poller | Produces `expenses` |
| `budget-service` | `8082` | `budget_db` (`5434`) | Category limits, burn-rate & anomaly detection | Consumes `expenses`, produces `budget-alerts` |
| `subscription-service` | `8083` | `subscription_db` (`5435`) | Recurring payment detection & schedule tracking | Consumes `expenses`, produces `reminders` |
| `debt-service` | `8084` | `debt_db` (`5436`) | Shared expense splits & repayments | Consumes `expenses`, produces `reminders` |
| `notification-service` | `8085` | `notification_db` (`5437`) | Alert persistence & Telegram delivery | Consumes `budget-alerts`, `reminders` |

## Quick Start

1. Copy `.env.example` to `.env` and optionally fill in `TELEGRAM_BOT_TOKEN`, `TELEGRAM_CHAT_ID`, and `GROQ_API_KEY`.
2. Start all containers:
   ```powershell
   docker compose up --build -d
   docker compose ps
   ```

## Endpoints

- **Web UI / API Gateway:** http://localhost:3000
- **Kafka UI:** http://localhost:8090
- **Swagger UI:**
  - `expense-service`: http://localhost:8081/swagger-ui.html
  - `budget-service`: http://localhost:8082/swagger-ui.html
  - `subscription-service`: http://localhost:8083/swagger-ui.html
  - `debt-service`: http://localhost:8084/swagger-ui.html
  - `notification-service`: http://localhost:8085/swagger-ui.html

## Stop / Reset

```powershell
docker compose down      # Stop containers, keep database volumes
docker compose down -v   # Stop containers and wipe database volumes
```
