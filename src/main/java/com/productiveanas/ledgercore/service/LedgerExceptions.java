package com.productiveanas.ledgercore.service;

public final class LedgerExceptions {
    private LedgerExceptions() {}

    public static class AccountNotFoundException extends RuntimeException {
        public AccountNotFoundException(String id) { super("Account not found: " + id); }
    }

    public static class EntryNotFoundException extends RuntimeException {
        public EntryNotFoundException(String id) { super("Journal entry not found: " + id); }
    }

    public static class DuplicateAccountException extends RuntimeException {
        public DuplicateAccountException(String id) { super("Account already exists: " + id); }
    }

    public static class InsufficientFundsException extends RuntimeException {
        public InsufficientFundsException(String id, long available, long requested) {
            super("Insufficient funds in account " + id + ": available=" + available + ", requested=" + requested);
        }
    }

    public static class CurrencyMismatchException extends RuntimeException {
        public CurrencyMismatchException(String message) { super(message); }
    }

    public static class SameAccountTransferException extends RuntimeException {
        public SameAccountTransferException(String id) {
            super("Source and destination accounts must differ: " + id);
        }
    }

    public static class IdempotencyConflictException extends RuntimeException {
        public IdempotencyConflictException(String key) {
            super("Idempotency key already used with a different transfer payload: " + key);
        }
    }

    public static class InvariantViolationException extends RuntimeException {
        public InvariantViolationException(String message) { super(message); }
    }
}
