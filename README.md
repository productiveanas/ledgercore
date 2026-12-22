<p align="center">
  <img src="assets/cover.png" alt="LedgerCore — Zero-error banking transfers and ISO 20022 settlement" width="100%" />
</p>

# LedgerCore

[![CI](https://github.com/productiveanas/ledgercore/actions/workflows/ci.yml/badge.svg)](https://github.com/productiveanas/ledgercore/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-2563EB.svg)](LICENSE)

**Move money between accounts with zero double-charges, zero rounding errors, and a permanent audit trail. Built for banks and fintechs.**

---

## What It Does (In Plain English)

When software handles real money, ordinary database updates break quickly:
- If two people send money to each other at the exact same moment, naive row locks freeze in a **deadlock**.
- If a customer's internet drops and their app retries a payment, naive APIs **charge them twice**.
- If an app stores balances as decimals (`double`/`float`), rounding errors slowly **create or destroy cents**.

**LedgerCore solves all three at the foundation.** Every transfer is recorded as an immutable double-entry journal (`DEBIT` one account, `CREDIT` the other) using whole-number minor units (cents/kobo/pence), protected by canonical lock ordering, strict idempotency keys, role-based API security, and XML-escaped ISO 20022 (`pacs.008.001.08`) export.

## Why It Matters

Small accounting mistakes become massive legal and financial liabilities once transaction volume grows. LedgerCore proves mathematically—on every single transfer and via a live `/api/v1/audit/invariant` endpoint—that:

1. **Global Debits == Global Credits** across every ledger line ever written.
2. **Customer Balances == Total Issued Funds** (zero money created or lost).
3. **No account can ever go negative** (enforced both in Java and as a SQL `CHECK` constraint).

## Who It Helps

- **FinTech & Wallet Teams** building internal balance ledgers, payouts, or escrow flows.
- **Marketplaces & SaaS Platforms** that need reliable double-entry accounting without trusting ad-hoc balance columns.
- **Banking & Treasury Engineers** who need clean **ISO 20022 `pacs.008.001.08`** settlement messages ready for clearing systems.
- **Compliance & Audit Teams** who need read-only (`ROLE_AUDITOR`) access to verify global ledger invariants without any permission to move funds.

---

## Key Safeguards & Architecture

```
Client Request (X-API-Key)
        │
        ▼
┌──────────────────────────────┐
│ SecurityConfig (Stateless)   │  Constant-time MessageDigest.isEqual()
│ ROLE_WRITER vs ROLE_AUDITOR  │  JSON 401 / 403 handlers
└──────────────┬───────────────┘
               ▼
┌──────────────────────────────┐
│ LedgerController (REST/XML)  │  Bean Validation + GlobalExceptionHandler
│ + Iso20022XmlExporter        │  Strict XML escaping (pacs.008.001.08)
└──────────────┬───────────────┘
               ▼
┌──────────────────────────────┐
│ LedgerService                │
│ 1. Striped JVM locks         │  Always acquired in ascending stripe index
│ 2. Idempotency check in lock │  Same key + same payload = replay (200)
│    (prevents pool convoy)    │  Same key + diff payload = conflict (409)
│ 3. DB PESSIMISTIC_WRITE lock │  Always acquired in ascending accountId
│ 4. Whole-number minor units  │  Math.subtractExact / Math.addExact
└──────────────┬───────────────┘
               ▼
┌──────────────────────────────┐
│ Flyway + JPA + PostgreSQL/H2 │  V1__init_ledger.sql (CHECK constraints)
│ accounts / journal_entries / │  Immutable double-entry ledger_lines
│ ledger_lines                 │
└──────────────────────────────┘
```

### Real Engineering Catch During Testing
In the first chaos run (1,000 simultaneous Virtual Threads colliding on 10 hot accounts), checking `idempotencyKey` *before* acquiring the canonical lock caused 990 waiting threads to saturate all 32 Hikari database connections while lock-holding threads queued for a connection—a classic **pool-vs-lock convoy**. Moving the idempotency check inside the canonical lock block eliminated connection starvation, cutting wall time by **10.5%** and median latency (`p50`) by **13.6%**.

---

## Verified Local Benchmarks & Test Results

Executed locally on **OpenJDK Temurin 25.0.1** (compiled with `--release 21`), **Spring Boot 3.4.5**, **Flyway**, **HikariCP (32 max pool)**, and **H2 2.3 in PostgreSQL compatibility mode** (`mvn -B -o test`):

- **Result:** `Tests run: 3, Failures: 0, Errors: 0, Skipped: 0` (`BUILD SUCCESS`)
- **Integration Suite (`LedgerCoreIntegrationTest`):**
  - Enforces `401` on missing/bad `X-API-Key`, `403` when `ROLE_AUDITOR` attempts writes, `200` on public `/actuator/health` and auditor invariant reads.
  - Validates `400` (same-account transfer, currency mismatch), `422` (insufficient funds), and `409` (reused idempotency key with altered payload).
  - Parses generated **ISO 20022 `pacs.008.001.08`** XML strictly with `DocumentBuilderFactory` (DOCTYPE disabled) and verifies escaping of `&`, `<`, and `>` in owner names and references.
  - Passes a **50× simultaneous Virtual-Thread idempotency replay storm** on the same key: **1 created, 49 replayed, 0 errors**, exact single deduction.
- **Chaos Concurrency Benchmark (`LedgerChaosConcurrencyTest`):**
  - 10 customer accounts seeded with `1,000,000` cents each (**`10,000,000` cents** total pool).
  - **1,000 simultaneous Java 21 Virtual Threads** colliding at once (`CountDownLatch` barrier): **800 unique transfers** (deliberate back-to-back `A→B` and `B→A` opposing pairs) + **200 exact duplicate replays**.

| Run | Requests | Unique / Replayed | Errors / Deadlocks | Elapsed | Throughput | `p50` | `p95` | `p99` | Final Pool | Debits == Credits |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | :---: |
| Before convoy fix | 1,000 | 800 / 200 | **0 / 0** | 11,288.5 ms | 88.6 tx/s | 7,535.91 ms | 10,628.12 ms | 10,799.31 ms | `10,000,000` | `10,249,600 == 10,249,600` (`true`) |
| **After convoy fix** | **1,000** | **800 / 200** | **0 / 0** | **10,097.5 ms** | **99.0 tx/s** | **6,511.79 ms** | **9,427.85 ms** | **9,663.93 ms** | **`10,000,000`** | **`10,249,600 == 10,249,600` (`true`)** |

*Note on honest latency interpretation:* All 1,000 threads launch simultaneously against just **10 hot accounts**, so strict serialization allows at most ~5 concurrent account pairs at any instant (~10 ms serialized service time per transfer). The multi-second `p50`/`p95` reflects real queueing wait under extreme hot-key contention—not unmeasured mocks.

Exact output line:
```text
LEDGERCORE_CHAOS_BENCHMARK requests=1000 unique=800 replayed=200 errors=0 elapsed_ms=10097.5 tps=99.0 p50_ms=6511.79 p95_ms=9427.85 p99_ms=9663.93 pool_minor=10000000 debits_minor=10249600 credits_minor=10249600 balanced=true total_entries=810
```

---

## API Endpoints

All `/api/v1/**` endpoints require the `X-API-Key` header.

| Method & Path | Role Required | Purpose |
| --- | --- | --- |
| `GET /actuator/health` | Public | Liveness/readiness check |
| `POST /api/v1/accounts` | `ROLE_WRITER` | Create an account with optional opening balance (recorded via balanced `SYS-ISSUANCE-<CCY>` entry) |
| `GET /api/v1/accounts` | `ROLE_WRITER` / `ROLE_AUDITOR` | List all accounts and balances |
| `GET /api/v1/accounts/{id}` | `ROLE_WRITER` / `ROLE_AUDITOR` | Fetch one account |
| `POST /api/v1/transfers` | `ROLE_WRITER` | Execute idempotent double-entry transfer (`201` created, `200` replay, `409` payload mismatch, `422` insufficient funds) |
| `GET /api/v1/entries/{entryId}` | `ROLE_WRITER` / `ROLE_AUDITOR` | Fetch a journal entry and its `DEBIT`/`CREDIT` lines |
| `GET /api/v1/entries/{entryId}/pacs008` | `ROLE_WRITER` / `ROLE_AUDITOR` | Export XML-escaped ISO 20022 `pacs.008.001.08` payment message |
| `GET /api/v1/audit/invariant` | `ROLE_WRITER` / `ROLE_AUDITOR` | Verify `globalDebits == globalCredits` and `customerBalances == totalIssued` |

---

## Quick Start

### Run Locally (Standalone H2 PostgreSQL Mode)
```bash
mvn test
mvn spring-boot:run
```

### Run Full Stack (PostgreSQL 16 + Redis 7 + LedgerCore)
```bash
docker compose up --build
```

### Configuration (Environment Variables)
| Variable | Purpose | Default (local dev only) |
| --- | --- | --- |
| `DB_URL` | JDBC connection URL | In-memory H2 (PostgreSQL mode) |
| `DB_USER` / `DB_PASSWORD` | Database credentials | `sa` / empty |
| `DB_POOL_SIZE` | HikariCP max pool size | `24` |
| `LEDGER_WRITER_KEY` | API key for `ROLE_WRITER` | Dev placeholder — **override in prod** |
| `LEDGER_AUDITOR_KEY` | API key for `ROLE_AUDITOR` | Dev placeholder — **override in prod** |
| `LEDGER_BIC` | Institution BIC used in `pacs.008` XML | `LDGRUS33XXX` |
| `LEDGER_INSTITUTION_NAME` | Institution display name | `LedgerCore Settlement Network` |
| `PORT` | HTTP server port | `8080` |

---

## How to Use LedgerCore (By Role)

### 1. Finance Operations & Compliance Auditors (`ROLE_AUDITOR`)
Auditors receive a **read-only API key** (`LEDGER_AUDITOR_KEY`) that can verify every number without any ability to create accounts or move money:
1. **Verify the Global Ledger Proof:** Call `GET /api/v1/audit/invariant` with your auditor key and confirm three checks:
   - `balanced: true`
   - `globalDebitsMinor == globalCreditsMinor` (zero unbalanced entries)
   - `totalCustomerBalancesMinor == totalIssuedMinor` (zero value created or lost)
2. **Inspect Any Journal Entry:** Call `GET /api/v1/entries/<ENTRY_ID>` to view both immutable lines (`DEBIT` source, `CREDIT` destination) in whole minor units (cents/kobo/pence).
3. **Download a Bank Clearing Slip (ISO 20022 XML):** Call `GET /api/v1/entries/<ENTRY_ID>/pacs008` to save a valid, XML-escaped `pacs.008.001.08` message ready for clearing ingestion.
4. **Confirm Read-Only Isolation:** Attempting `POST /api/v1/transfers` with the auditor key immediately returns **`403 Forbidden`**.

```bash
AUDITOR_KEY="lc-auditor-dev-key-change-in-prod"
curl -s http://127.0.0.1:8080/api/v1/audit/invariant -H "X-API-Key: $AUDITOR_KEY"
curl -s http://127.0.0.1:8080/api/v1/entries/<ENTRY_ID>/pacs008 -H "X-API-Key: $AUDITOR_KEY" -o transfer_pacs008.xml
```

### 2. Developers / Integrators (`ROLE_WRITER`)
Start LedgerCore with `mvn spring-boot:run`, then run this complete copy-paste flow using the dev writer key (override via `LEDGER_WRITER_KEY` in production):

```bash
WRITER_KEY="lc-writer-dev-key-change-in-prod"

# 1. Create two USD accounts (amounts are whole minor units: 50000 = $500.00)
curl -i -X POST http://127.0.0.1:8080/api/v1/accounts \
  -H "X-API-Key: $WRITER_KEY" -H "Content-Type: application/json" \
  -d '{"id":"ACC-001","ownerName":"Alice Treasury","currency":"USD","initialBalanceMinor":50000}'

curl -i -X POST http://127.0.0.1:8080/api/v1/accounts \
  -H "X-API-Key: $WRITER_KEY" -H "Content-Type: application/json" \
  -d '{"id":"ACC-002","ownerName":"Bob Settlements","currency":"USD","initialBalanceMinor":10000}'

# 2. Execute an idempotent transfer ($125.00) -> 201 Created, replayed: false
curl -i -X POST http://127.0.0.1:8080/api/v1/transfers \
  -H "X-API-Key: $WRITER_KEY" -H "Content-Type: application/json" \
  -d '{
    "idempotencyKey": "pay-2026-0001",
    "sourceAccountId": "ACC-001",
    "destinationAccountId": "ACC-002",
    "amountMinor": 12500,
    "currency": "USD",
    "reference": "Invoice #1042"
  }'

# 3. Safe retry with SAME idempotencyKey & SAME payload -> 200 OK, replayed: true (no double charge!)
curl -i -X POST http://127.0.0.1:8080/api/v1/transfers \
  -H "X-API-Key: $WRITER_KEY" -H "Content-Type: application/json" \
  -d '{
    "idempotencyKey": "pay-2026-0001",
    "sourceAccountId": "ACC-001",
    "destinationAccountId": "ACC-002",
    "amountMinor": 12500,
    "currency": "USD",
    "reference": "Invoice #1042"
  }'

# 4. Tampered retry with SAME idempotencyKey & DIFFERENT amount -> 409 Conflict
curl -i -X POST http://127.0.0.1:8080/api/v1/transfers \
  -H "X-API-Key: $WRITER_KEY" -H "Content-Type: application/json" \
  -d '{
    "idempotencyKey": "pay-2026-0001",
    "sourceAccountId": "ACC-001",
    "destinationAccountId": "ACC-002",
    "amountMinor": 99999,
    "currency": "USD"
  }'
```

**Expected safety status codes:** `401` missing/invalid key · `403` wrong role · `400` same account or currency mismatch · `422` insufficient funds · `409` idempotency payload mismatch.

### 3. DevOps / Platform / Self-Hosters
- **Full Stack (PostgreSQL 16 + Redis 7 + LedgerCore):** Set strong `POSTGRES_PASSWORD`, `LEDGER_WRITER_KEY`, and `LEDGER_AUDITOR_KEY`, then run `docker compose up --build`. Flyway automatically applies `V1__init_ledger.sql` on startup with `hibernate.ddl-auto: validate`.
- **Health & Metrics:**
  - `GET /actuator/health` (public) — readiness/liveness probe
  - `GET /actuator/info` and `GET /actuator/metrics` (require `ROLE_WRITER` or `ROLE_AUDITOR` key)
- **Production Hardening:** Front the service with mTLS or OAuth 2.0 JWT at your API gateway and rotate API keys through a secrets manager.

### 4. Reviewers / Hiring Managers (60-Second Check)
```bash
mvn test
```
Runs RBAC & validation tests, strict DOCTYPE-disabled DOM parsing of escaped ISO 20022 `pacs.008.001.08` XML, a **50× Virtual-Thread idempotency replay storm**, and the **1,000 Virtual-Thread chaos concurrency benchmark** (`LEDGERCORE_CHAOS_BENCHMARK`). Expected: `Tests run: 3, Failures: 0, Errors: 0`, `errors=0`, `balanced=true`.

---

## Current Limitations & Production Roadmap
- Standalone local tests run against H2 (`MODE=PostgreSQL`) using the exact same Flyway `V1__init_ledger.sql` migration. Multi-instance PostgreSQL 16 locking is wired via `PESSIMISTIC_WRITE` in ascending `accountId` order, and `docker-compose.yml` provisions Postgres 16 + Redis 7; live Redis idempotency caching is planned as an optional read-through layer in front of the authoritative SQL `UNIQUE` constraint.
- API keys use stateless constant-time comparison for simplicity; enterprise deployments should front the service with mTLS / OAuth 2.0 JWT and rotate keys via a secrets manager.
