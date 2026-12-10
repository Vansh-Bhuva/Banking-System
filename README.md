# Banking System

A Spring Boot microservices-based digital banking system with JWT authentication, account management, transfers, fraud detection, notifications, and Redis-backed rate limiting.

## Architecture

```text
                         ┌──────────────┐
Client ────────────────► │  API Gateway │ :8080
                         └──────┬───────┘
                                │
       ┌───────────┬─────────────┼──────────────┬──────────────┐
       │           │             │              │              │
┌──────▼──────┐ ┌──▼──────────┐ ┌▼────────────┐ ┌▼───────────┐ │
│ Auth        │ │ Account     │ │ Transaction│ │ Notification│
│ :8086       │ │ :8081       │ │ :8082      │ │ :8085      │ │
└──────┬──────┘ └──┬──────────┘ └┬───────────┘ └┬───────────┘ │
       │           │             │              │              │
       │           └────── Kafka events ────────┴──────────────┘
       │                          │
       │                 ┌────────▼────────┐
       └────────────────►│ Fraud Detection │ :8084
                         └────────┬────────┘
                                  │
          ┌────────── MySQL ──────┼──────── Redis ───┐
          │                       │                   │
          └────────────── Docker infrastructure ────┘
```

## Features

- Account applications, email verification, KYC submission, and admin review
- JWT-based login and role-protected user/admin APIs
- Account creation, balances, deposits, freezes, and reactivation
- Beneficiary management and verified money transfers
- Kafka-driven transaction and fraud events
- Fraud alerts and configurable fraud rules
- Transaction, KYC, and fraud notifications by email
- Redis-backed OTP storage and API gateway rate limiting
- Admin dashboards for users, accounts, transactions, and fraud alerts

## Services

| Service | Port | Database | Responsibility |
|---|---:|---|---|
| API Gateway | 8080 | Redis | Routes requests, JWT configuration, CORS, and rate limiting |
| Account Service | 8081 | `account_db` | Accounts, balances, deposits, and account administration |
| Transaction Service | 8082 | `transaction_db` | Transfers, beneficiaries, transaction history, and Kafka events |
| Fraud Detection Service | 8084 | `fraud_db` | Consumes transaction events and creates fraud alerts |
| Notification Service | 8085 | `notification_db` | Consumes events and sends email notifications |
| Auth Service | 8086 | `auth_db` | Authentication, account requests, profiles, passwords, and KYC |

## Technology Stack

- Java 17
- Spring Boot 3.x and Spring Boot 4.x (Auth service)
- Spring Cloud Gateway
- Spring Data JPA / Hibernate
- Spring Security and JJWT
- MySQL 8.4
- Redis
- Apache Kafka
- Spring Mail
- OpenFeign
- Maven
- Docker Compose

## Prerequisites

- JDK 17
- Maven 3.9+ or a module's Maven Wrapper
- Docker with Docker Compose
- A Gmail account or another SMTP provider for email features

## Configuration

The services load optional root configuration from `application.properties`. Create this file in the repository root:

```properties
# MySQL
DB_HOST=localhost
DB_PORT=3306
DB_USERNAME=banking
DB_PASSWORD=banking

# Redis
REDIS_HOST=localhost
REDIS_PORT=6379

# Kafka
KAFKA_BOOTSTRAP_SERVERS=localhost:9092

# Email
MAIL_USERNAME=your-email@gmail.com
MAIL_PASSWORD=your-app-password

# Security
JWT_SECRET=replace-with-a-long-random-secret
JWT_EXPIRATION=86400000
INTERNAL_KEY=replace-with-a-long-random-internal-key
```

Create a root `.env` file for Docker Compose:

```dotenv
MYSQL_ROOT_PASSWORD=root-password
MYSQL_DATABASE=banking
MYSQL_USER=banking
MYSQL_PASSWORD=banking
```

`application.properties` and `.env` are ignored by Git. Never use the example secrets in production.

## Running the Infrastructure

Start MySQL, Redis, Zookeeper, and Kafka:

```bash
docker compose up -d
docker compose ps
```

The infrastructure exposes:

| Service | Local address |
|---|---|
| MySQL | `localhost:3306` |
| Redis | `localhost:6379` |
| Kafka | `localhost:9092` |

## Running the Services

Build all Maven modules:

```bash
mvn clean package -DskipTests
```

Start each Spring Boot application in a separate terminal:

```bash
cd auth-service && ./mvnw spring-boot:run
cd account-service && mvn spring-boot:run
cd transaction-service && mvn spring-boot:run
cd fraud-detection-service && mvn spring-boot:run
cd notification-service && mvn spring-boot:run
cd api-gateway && mvn spring-boot:run
```

Start dependencies before the application services. The gateway should be started last.

## Default Access

The Auth service seeds an administrator on startup:

| Role | Email | Password |
|---|---|---|
| Admin | `admin@bank.local` | `Admin@123` |

Change the seeded credentials immediately outside a local development environment.

## API Access

All public and admin routes can be reached through the gateway:

```text
http://localhost:8080
```

Example routes:

| Area | Route |
|---|---|
| Account application | `POST /api/auth/account-requests` |
| Email verification | `POST /api/auth/account-requests/verify-email` |
| Login | `POST /api/auth/login` |
| Password reset | `POST /api/auth/password/otp`, `POST /api/auth/password/reset` |
| Accounts | `/api/v1/accounts/**` |
| Transactions | `/api/v1/transactions/**` |
| Beneficiaries | `/api/v1/beneficiaries/**` |
| Notifications | `/api/v1/notifications/**` |
| Admin APIs | `/api/v1/admin/**` |

For protected routes, send the JWT in the Authorization header:

```http
Authorization: Bearer <jwt-token>
```

Health endpoints are available at `/actuator/health` on each application. Account and transaction services also expose Swagger UI:

- `http://localhost:8081/swagger-ui/index.html`
- `http://localhost:8082/swagger-ui/index.html`

## Testing

Run the complete Maven reactor:

```bash
mvn test
```

Run tests for an individual service:

```bash
mvn -f account-service/pom.xml test
mvn -f api-gateway/pom.xml test
mvn -f auth-service/pom.xml test
mvn -f fraud-detection-service/pom.xml test
mvn -f notification-service/pom.xml test
mvn -f transaction-service/pom.xml test
```

Stop the infrastructure:

```bash
docker compose down
```

To remove the persisted MySQL volume:

```bash
docker compose down -v
```

## Repository Layout

```text
.
├── api-gateway/
├── auth-service/
├── account-service/
├── transaction-service/
├── fraud-detection-service/
├── notification-service/
├── docker-compose.yml
└── pom.xml
```
