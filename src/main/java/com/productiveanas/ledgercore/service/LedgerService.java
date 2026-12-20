package com.productiveanas.ledgercore.service;

import com.productiveanas.ledgercore.domain.Account;
import com.productiveanas.ledgercore.domain.Direction;
import com.productiveanas.ledgercore.domain.JournalEntry;
import com.productiveanas.ledgercore.domain.LedgerLine;
import com.productiveanas.ledgercore.repository.AccountRepository;
import com.productiveanas.ledgercore.repository.JournalEntryRepository;
import com.productiveanas.ledgercore.repository.LedgerLineRepository;
import com.productiveanas.ledgercore.service.LedgerExceptions.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;

@Service
public class LedgerService {

    public static final String SYSTEM_ISSUANCE_PREFIX = "SYS-ISSUANCE-";
    private static final int STRIPE_COUNT = 256;

    private final AccountRepository accountRepository;
    private final JournalEntryRepository journalEntryRepository;
    private final LedgerLineRepository ledgerLineRepository;
    private final TransactionTemplate transactionTemplate;
    private final ReentrantLock[] stripes = new ReentrantLock[STRIPE_COUNT];

    public record TransferCommand(
            String idempotencyKey,
            String sourceAccountId,
            String destinationAccountId,
            long amountMinor,
            String currency,
            String reference
    ) {}

    public record TransferResult(
            JournalEntry entry,
            List<LedgerLine> lines,
            boolean replayed
    ) {}

    public record InvariantReport(
            boolean balanced,
            long globalDebitsMinor,
            long globalCreditsMinor,
            long totalCustomerBalancesMinor,
            long totalIssuedMinor,
            long totalAccounts,
            long totalEntries,
            Instant checkedAt
    ) {}

    public LedgerService(
            AccountRepository accountRepository,
            JournalEntryRepository journalEntryRepository,
            LedgerLineRepository ledgerLineRepository,
            PlatformTransactionManager transactionManager
    ) {
        this.accountRepository = accountRepository;
        this.journalEntryRepository = journalEntryRepository;
        this.ledgerLineRepository = ledgerLineRepository;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripes[i] = new ReentrantLock();
        }
    }

    public Account createAccount(String accountId, String ownerName, String currency, long initialBalanceMinor) {
        String id = accountId.trim();
        String ccy = currency.trim().toUpperCase(Locale.ROOT);
        if (id.startsWith(SYSTEM_ISSUANCE_PREFIX)) {
            throw new IllegalArgumentException("Account ID prefix " + SYSTEM_ISSUANCE_PREFIX + " is reserved.");
        }
        if (initialBalanceMinor < 0) {
            throw new IllegalArgumentException("Initial balance cannot be negative.");
        }

        String issuanceId = SYSTEM_ISSUANCE_PREFIX + ccy;
        return withCanonicalLocks(id, issuanceId, () -> Objects.requireNonNull(transactionTemplate.execute(status -> {
            if (accountRepository.existsById(id)) {
                throw new DuplicateAccountException(id);
            }
            Instant now = Instant.now();
            Account account = accountRepository.save(new Account(id, ownerName.trim(), ccy, initialBalanceMinor, now));

            if (initialBalanceMinor > 0) {
                Account issuance = accountRepository.findByIdForUpdate(issuanceId)
                        .orElseGet(() -> accountRepository.save(
                                new Account(issuanceId, "System Issuance Counter (" + ccy + ")", ccy, 0L, now)));
                issuance.setBalanceMinor(Math.addExact(issuance.getBalanceMinor(), initialBalanceMinor), now);
                accountRepository.save(issuance);

                String entryId = "JE-" + UUID.randomUUID();
                JournalEntry opening = new JournalEntry(
                        entryId,
                        "OPEN:" + id,
                        ccy,
                        initialBalanceMinor,
                        "Opening funding for account " + id,
                        issuanceId,
                        id,
                        now
                );
                journalEntryRepository.save(opening);

                LedgerLine debit = new LedgerLine(
                        "LL-" + UUID.randomUUID(), entryId, issuanceId, Direction.DEBIT, initialBalanceMinor, ccy, now);
                LedgerLine credit = new LedgerLine(
                        "LL-" + UUID.randomUUID(), entryId, id, Direction.CREDIT, initialBalanceMinor, ccy, now);
                ledgerLineRepository.saveAll(List.of(debit, credit));
            }
            return account;
        })));
    }

    public TransferResult transfer(TransferCommand cmd) {
        String key = cmd.idempotencyKey().trim();
        String srcId = cmd.sourceAccountId().trim();
        String dstId = cmd.destinationAccountId().trim();
        String ccy = cmd.currency().trim().toUpperCase(Locale.ROOT);
        long amount = cmd.amountMinor();

        if (amount <= 0) {
            throw new IllegalArgumentException("Transfer amount must be positive minor units.");
        }
        if (srcId.equals(dstId)) {
            throw new SameAccountTransferException(srcId);
        }
        if (srcId.startsWith(SYSTEM_ISSUANCE_PREFIX) || dstId.startsWith(SYSTEM_ISSUANCE_PREFIX)) {
            throw new IllegalArgumentException("Transfers involving system issuance accounts are forbidden.");
        }

        // Outer canonical striped JVM locks guarantee commit-before-next-acquire and zero deadlocks.
        // Keeping the idempotency lookup inside the locked transaction prevents un-locked callers from
        // starving the Hikari connection pool during hot-key bursts.
        return withCanonicalLocks(srcId, dstId, () -> Objects.requireNonNull(transactionTemplate.execute(status -> {
            // Idempotency check inside lock + DB transaction
            var existing = journalEntryRepository.findByIdempotencyKey(key);
            if (existing.isPresent()) {
                return verifyAndReplay(existing.get(), srcId, dstId, amount, ccy);
            }

            // Inner canonical DB row lock ordering protects multi-instance PostgreSQL deployments
            String firstId = srcId.compareTo(dstId) < 0 ? srcId : dstId;
            String secondId = srcId.compareTo(dstId) < 0 ? dstId : srcId;

            Account first = accountRepository.findByIdForUpdate(firstId)
                    .orElseThrow(() -> new AccountNotFoundException(firstId));
            Account second = accountRepository.findByIdForUpdate(secondId)
                    .orElseThrow(() -> new AccountNotFoundException(secondId));

            Account src = srcId.equals(firstId) ? first : second;
            Account dst = dstId.equals(firstId) ? first : second;

            if (!src.getCurrency().equals(ccy) || !dst.getCurrency().equals(ccy)) {
                throw new CurrencyMismatchException(
                        "Currency mismatch: request=" + ccy + ", src=" + src.getCurrency() + ", dst=" + dst.getCurrency());
            }
            if (src.getBalanceMinor() < amount) {
                throw new InsufficientFundsException(srcId, src.getBalanceMinor(), amount);
            }

            Instant now = Instant.now();
            src.setBalanceMinor(Math.subtractExact(src.getBalanceMinor(), amount), now);
            dst.setBalanceMinor(Math.addExact(dst.getBalanceMinor(), amount), now);
            accountRepository.save(src);
            accountRepository.save(dst);

            String entryId = "JE-" + UUID.randomUUID();
            JournalEntry entry = new JournalEntry(
                    entryId,
                    key,
                    ccy,
                    amount,
                    cmd.reference() == null || cmd.reference().isBlank() ? "Transfer " + entryId : cmd.reference().trim(),
                    srcId,
                    dstId,
                    now
            );
            journalEntryRepository.save(entry);

            LedgerLine debit = new LedgerLine(
                    "LL-" + UUID.randomUUID(), entryId, srcId, Direction.DEBIT, amount, ccy, now);
            LedgerLine credit = new LedgerLine(
                    "LL-" + UUID.randomUUID(), entryId, dstId, Direction.CREDIT, amount, ccy, now);

            if (debit.getAmountMinor() != credit.getAmountMinor()) {
                throw new InvariantViolationException("Journal entry lines do not balance for " + entryId);
            }
            ledgerLineRepository.saveAll(List.of(debit, credit));

            return new TransferResult(entry, List.of(debit, credit), false);
        })));
    }

    @Transactional(readOnly = true)
    public Account getAccount(String id) {
        return accountRepository.findById(id)
                .orElseThrow(() -> new AccountNotFoundException(id));
    }

    @Transactional(readOnly = true)
    public List<Account> listAccounts() {
        return accountRepository.findAll();
    }

    @Transactional(readOnly = true)
    public TransferResult getEntry(String entryId) {
        JournalEntry entry = journalEntryRepository.findById(entryId)
                .orElseThrow(() -> new EntryNotFoundException(entryId));
        List<LedgerLine> lines = ledgerLineRepository.findByEntryIdOrderByDirectionAsc(entryId);
        return new TransferResult(entry, lines, false);
    }

    @Transactional(readOnly = true)
    public InvariantReport verifyGlobalInvariant() {
        long debits = ledgerLineRepository.sumByDirection(Direction.DEBIT);
        long credits = ledgerLineRepository.sumByDirection(Direction.CREDIT);
        long customerBalances = accountRepository.sumCustomerBalances();
        long issued = accountRepository.sumSystemIssuance();
        boolean balanced = (debits == credits) && (customerBalances == issued);
        return new InvariantReport(
                balanced,
                debits,
                credits,
                customerBalances,
                issued,
                accountRepository.count(),
                journalEntryRepository.count(),
                Instant.now()
        );
    }

    private TransferResult verifyAndReplay(
            JournalEntry existing,
            String srcId,
            String dstId,
            long amount,
            String ccy
    ) {
        boolean matches = existing.getSourceAccountId().equals(srcId)
                && existing.getDestinationAccountId().equals(dstId)
                && existing.getAmountMinor() == amount
                && existing.getCurrency().equals(ccy);
        if (!matches) {
            throw new IdempotencyConflictException(existing.getIdempotencyKey());
        }
        List<LedgerLine> lines = ledgerLineRepository.findByEntryIdOrderByDirectionAsc(existing.getId());
        return new TransferResult(existing, lines, true);
    }

    private <T> T withCanonicalLocks(String idA, String idB, java.util.function.Supplier<T> action) {
        int idxA = stripeIndex(idA);
        int idxB = stripeIndex(idB);
        if (idxA == idxB) {
            ReentrantLock lock = stripes[idxA];
            lock.lock();
            try {
                return action.get();
            } finally {
                lock.unlock();
            }
        }
        ReentrantLock first = stripes[Math.min(idxA, idxB)];
        ReentrantLock second = stripes[Math.max(idxA, idxB)];
        first.lock();
        try {
            second.lock();
            try {
                return action.get();
            } finally {
                second.unlock();
            }
        } finally {
            first.unlock();
        }
    }

    private static int stripeIndex(String id) {
        return Math.floorMod(id.hashCode(), STRIPE_COUNT);
    }
}
