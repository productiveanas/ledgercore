package com.productiveanas.ledgercore;

import com.productiveanas.ledgercore.service.LedgerService;
import com.productiveanas.ledgercore.service.LedgerService.TransferCommand;
import com.productiveanas.ledgercore.service.LedgerService.TransferResult;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:ledgercore_chaos;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
        "spring.datasource.hikari.maximum-pool-size=32"
})
class LedgerChaosConcurrencyTest {

    @Autowired private LedgerService ledgerService;

    @Test
    void survives1000VirtualThreadOpposingTransfersWithZeroDeadlocksAndExactConservation() throws Exception {
        final int accountCount = 10;
        final long initialPerAccount = 1_000_000L; // $10,000.00 each
        final long expectedTotalPool = accountCount * initialPerAccount; // 10,000,000 cents

        List<String> accountIds = new ArrayList<>();
        for (int i = 0; i < accountCount; i++) {
            String id = String.format("CHAOS-ACC-%02d", i);
            accountIds.add(id);
            ledgerService.createAccount(id, "Chaos Account " + i, "USD", initialPerAccount);
        }

        final int uniqueTransfers = 800;
        final int duplicateTransfers = 200;
        final int totalRequests = uniqueTransfers + duplicateTransfers;

        List<TransferCommand> commands = new ArrayList<>(totalRequests);
        for (int i = 0; i < uniqueTransfers; i++) {
            // Deliberately pair opposing transfers (A->B and B->A) back-to-back to provoke deadlocks
            int a = (i / 2) % accountCount;
            int b = (a + 1 + ((i / 2) % (accountCount - 1))) % accountCount;
            String src = (i % 2 == 0) ? accountIds.get(a) : accountIds.get(b);
            String dst = (i % 2 == 0) ? accountIds.get(b) : accountIds.get(a);
            long amount = 100L + (i % 500);
            commands.add(new TransferCommand("chaos-key-" + i, src, dst, amount, "USD", "Chaos tx " + i));
        }
        // Append 200 exact duplicates of earlier keys
        for (int i = 0; i < duplicateTransfers; i++) {
            TransferCommand orig = commands.get(i * 3 % uniqueTransfers);
            commands.add(orig);
        }
        Collections.shuffle(commands, new java.util.Random(42L));

        CountDownLatch ready = new CountDownLatch(totalRequests);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger created = new AtomicInteger();
        AtomicInteger replayed = new AtomicInteger();
        LongAdder totalErrors = new LongAdder();
        List<Throwable> firstErrors = Collections.synchronizedList(new ArrayList<>());
        long[] latenciesNanos = new long[totalRequests];

        long wallStart = System.nanoTime();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var futures = new ArrayList<java.util.concurrent.Future<?>>(totalRequests);
            for (int i = 0; i < totalRequests; i++) {
                final int idx = i;
                final TransferCommand cmd = commands.get(i);
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    try {
                        go.await();
                        long t0 = System.nanoTime();
                        TransferResult result = ledgerService.transfer(cmd);
                        latenciesNanos[idx] = System.nanoTime() - t0;
                        if (result.replayed()) {
                            replayed.incrementAndGet();
                        } else {
                            created.incrementAndGet();
                        }
                    } catch (Throwable t) {
                        totalErrors.increment();
                        if (firstErrors.size() < 5) {
                            firstErrors.add(t);
                        }
                    }
                }));
            }
            assertThat(ready.await(15, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            for (var f : futures) {
                f.get(60, TimeUnit.SECONDS);
            }
        }
        double elapsedMs = (System.nanoTime() - wallStart) / 1_000_000.0;

        Arrays.sort(latenciesNanos);
        double p50Ms = percentile(latenciesNanos, 0.50);
        double p95Ms = percentile(latenciesNanos, 0.95);
        double p99Ms = percentile(latenciesNanos, 0.99);
        double throughput = totalRequests / (elapsedMs / 1000.0);

        long finalPool = 0L;
        for (String id : accountIds) {
            finalPool += ledgerService.getAccount(id).getBalanceMinor();
        }
        var audit = ledgerService.verifyGlobalInvariant();

        System.out.printf(
                "LEDGERCORE_CHAOS_BENCHMARK requests=%d unique=%d replayed=%d errors=%d elapsed_ms=%.1f tps=%.1f p50_ms=%.2f p95_ms=%.2f p99_ms=%.2f pool_minor=%d debits_minor=%d credits_minor=%d balanced=%s total_entries=%d%n",
                totalRequests, created.get(), replayed.get(), totalErrors.sum(),
                elapsedMs, throughput, p50Ms, p95Ms, p99Ms,
                finalPool, audit.globalDebitsMinor(), audit.globalCreditsMinor(),
                audit.balanced(), audit.totalEntries()
        );

        assertThat(firstErrors).isEmpty();
        assertThat(totalErrors.sum()).isZero();
        assertThat(created.get()).isEqualTo(uniqueTransfers);
        assertThat(replayed.get()).isEqualTo(duplicateTransfers);
        assertThat(finalPool).isEqualTo(expectedTotalPool);
        assertThat(audit.balanced()).isTrue();
        assertThat(audit.globalDebitsMinor()).isEqualTo(audit.globalCreditsMinor());
        assertThat(audit.totalCustomerBalancesMinor()).isEqualTo(expectedTotalPool);
        assertThat(audit.totalIssuedMinor()).isEqualTo(expectedTotalPool);
        // 10 opening funding entries + 800 unique transfer entries = 810
        assertThat(audit.totalEntries()).isEqualTo(accountCount + uniqueTransfers);
    }

    private static double percentile(long[] sortedNanos, double p) {
        int idx = (int) Math.min(sortedNanos.length - 1, Math.floor(p * sortedNanos.length));
        return sortedNanos[idx] / 1_000_000.0;
    }
}
