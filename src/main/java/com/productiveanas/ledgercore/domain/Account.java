package com.productiveanas.ledgercore.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "accounts")
public class Account {

    @Id
    @Column(length = 64, nullable = false)
    private String id;

    @Column(name = "owner_name", length = 160, nullable = false)
    private String ownerName;

    @Column(length = 3, nullable = false)
    private String currency;

    @Column(name = "balance_minor", nullable = false)
    private long balanceMinor;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Account() {}

    public Account(String id, String ownerName, String currency, long balanceMinor, Instant now) {
        this.id = id;
        this.ownerName = ownerName;
        this.currency = currency;
        this.balanceMinor = balanceMinor;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public String getId() { return id; }
    public String getOwnerName() { return ownerName; }
    public String getCurrency() { return currency; }
    public long getBalanceMinor() { return balanceMinor; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }

    public void setBalanceMinor(long balanceMinor, Instant updatedAt) {
        if (balanceMinor < 0) {
            throw new IllegalArgumentException("Account balance cannot be negative: " + id);
        }
        this.balanceMinor = balanceMinor;
        this.updatedAt = updatedAt;
    }
}
