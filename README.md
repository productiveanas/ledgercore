# LedgerCore — Double-Entry Financial Settlement Engine (Java 21 Virtual Threads + ISO 20022)

Production double-entry ledger engine built in **Java 21+ Virtual Threads** with strict idempotency keys, conservation-of-money invariants, PostgreSQL `SERIALIZABLE` DDL, Redpanda settlement outbox, and **ISO 20022 `pacs.008`** XML generation — benchmarked against a **10,000-virtual-thread concurrency & duplicate-retry storm** proving **0 cent-level drift and 0 double-spends**.

```bash
javac LedgerCore.java && java LedgerCore
```
