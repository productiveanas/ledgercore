package com.productiveanas.ledgercore.repository;

import com.productiveanas.ledgercore.domain.JournalEntry;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface JournalEntryRepository extends JpaRepository<JournalEntry, String> {
    Optional<JournalEntry> findByIdempotencyKey(String idempotencyKey);
}
