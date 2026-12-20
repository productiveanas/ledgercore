package com.productiveanas.ledgercore.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "journal_entries")
public class JournalEntry {

    @Id
    @Column(length = 64, nullable = false)
    private String id;

    @Column(name = "idempotency_key", length = 128, nullable = false, unique = true)
    private String idempotencyKey;

    @Column(length = 3, nullable = false)
    private String currency;

    @Column(name = "amount_minor", nullable = false)
    private long amountMinor;

    @Column(length = 255, nullable = false)
    private String reference;

    @Column(name = "source_account_id", length = 64, nullable = false)
    private String sourceAccountId;

    @Column(name = "destination_account_id", length = 64, nullable = false)
    private String destinationAccountId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected JournalEntry() {}

    public JournalEntry(
            String id,
            String idempotencyKey,
            String currency,
            long amountMinor,
            String reference,
            String sourceAccountId,
            String destinationAccountId,
            Instant createdAt
    ) {
        this.id = id;
        this.idempotencyKey = idempotencyKey;
        this.currency = currency;
        this.amountMinor = amountMinor;
        this.reference = reference;
        this.sourceAccountId = sourceAccountId;
        this.destinationAccountId = destinationAccountId;
        this.createdAt = createdAt;
    }

    public String getId() { return id; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public String getCurrency() { return currency; }
    public long getAmountMinor() { return amountMinor; }
    public String getReference() { return reference; }
    public String getSourceAccountId() { return sourceAccountId; }
    public String getDestinationAccountId() { return destinationAccountId; }
    public Instant getCreatedAt() { return createdAt; }
}
