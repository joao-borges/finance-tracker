package ca.joaoborges.finance.discovery;

import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Runs discovery on one background thread of its own, once the import has
 * committed, so a lookup can neither delay nor fail an import.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class MerchantDiscoveryListener {

    private static final int SHUTDOWN_SECONDS = 5;

    private final MerchantDiscoveryService discoveryService;

    /**
     * Not a bean, because Spring Boot drops its own task executor when it finds
     * one. Virtual, because an interrupt then aborts an HTTP call in progress.
     */
    private final ExecutorService executor = Executors.newSingleThreadExecutor(
            Thread.ofVirtual().name("merchant-discovery").factory());

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onRequested(final MerchantDiscoveryRequested event) {
        executor.execute(() -> run(event));
    }

    private void run(final MerchantDiscoveryRequested event) {
        try {
            discoveryService.discover(event.transactionIds());
        } catch (final RuntimeException logged) {
            log.warn("Merchant discovery run failed", logged);
        }
    }

    @PreDestroy
    void shutDown() throws InterruptedException {
        executor.shutdownNow();
        if (!executor.awaitTermination(SHUTDOWN_SECONDS, TimeUnit.SECONDS)) {
            log.warn("Merchant discovery did not stop within {} seconds", SHUTDOWN_SECONDS);
        }
    }

}
