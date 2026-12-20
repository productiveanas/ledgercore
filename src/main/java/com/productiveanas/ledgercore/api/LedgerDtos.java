package com.productiveanas.ledgercore.api;

import com.productiveanas.ledgercore.domain.Account;
import com.productiveanas.ledgercore.domain.Direction;
import com.productiveanas.ledgercore.domain.JournalEntry;
import com.productiveanas.ledgercore.domain.LedgerLine;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;

public final class LedgerDtos {
    private LedgerDtos() {}

    public record CreateAccountRequest(
            @NotBlank @Size(max = 64) String id,
            @NotBlank @Size(max = 160) String ownerName,
            @NotBlank @Pattern(regexp = "^[A-Za-z]{3}$", message = "Currency must be a 3-letter ISO code") String currency,
            @Min(0) long initialBalanceMinor
    ) {}

    public record TransferRequest(
            @NotBlank @Size(max = 128) String idempotencyKey,
            @NotBlank @Size(max = 64) String sourceAccountId,
            @NotBlank @Size(max = 64) String destinationAccountId,
            @Min(1) long amountMinor,
            @NotBlank @Pattern(regexp = "^[A-Za-z]{3}$", message = "Currency must be a 3-letter ISO code") String currency,
            @Size(max = 255) String reference
    ) {}

    public record AccountResponse(
            String id,
            String ownerName,
            String currency,
            long balanceMinor,
            Instant createdAt,
            Instant updatedAt
    ) {
        public static AccountResponse from(Account a) {
            return new AccountResponse(a.getId(), a.getOwnerName(), a.getCurrency(),
                    a.getBalanceMinor(), a.getCreatedAt(), a.getUpdatedAt());
        }
    }

    public record LedgerLineResponse(
            String id,
            String accountId,
            Direction direction,
            long amountMinor,
            String currency
    ) {
        public static LedgerLineResponse from(LedgerLine l) {
            return new LedgerLineResponse(l.getId(), l.getAccountId(), l.getDirection(),
                    l.getAmountMinor(), l.getCurrency());
        }
    }

    public record TransferResponse(
            String entryId,
            String idempotencyKey,
            String currency,
            long amountMinor,
            String sourceAccountId,
            String destinationAccountId,
            String reference,
            boolean replayed,
            Instant createdAt,
            List<LedgerLineResponse> lines
    ) {
        public static TransferResponse from(JournalEntry entry, List<LedgerLine> lines, boolean replayed) {
            return new TransferResponse(
                    entry.getId(),
                    entry.getIdempotencyKey(),
                    entry.getCurrency(),
                    entry.getAmountMinor(),
                    entry.getSourceAccountId(),
                    entry.getDestinationAccountId(),
                    entry.getReference(),
                    replayed,
                    entry.getCreatedAt(),
                    lines.stream().map(LedgerLineResponse::from).toList()
            );
        }
    }

    public record ErrorResponse(String error, String message, Instant timestamp) {}
}
