package ca.joaoborges.finance.discovery;

import ca.joaoborges.finance.transaction.Transaction;
import ca.joaoborges.finance.transaction.TransactionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * One discovery run over the transactions an import left without a merchant.
 * Remembered answers are applied first and cost nothing; only descriptors never
 * seen before go to the API, up to the configured cap.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class MerchantDiscoveryService {

    private final TransactionRepository transactionRepository;
    private final MerchantLookupRepository lookupRepository;
    private final ClaudeMerchantClient merchantClient;
    private final DiscoveredMerchantLinker linker;
    private final DiscoveryProperties properties;

    /** Transactions sharing a descriptor key, looked up once for all of them. */
    private record Group(StatementDescriptor descriptor, List<Long> transactionIds) {
    }

    /** Deliberately not transactional: the API calls in here can take minutes. */
    public void discover(final List<Long> transactionIds) {
        final Map<String, Group> unknown = new LinkedHashMap<>();
        int linked = 0;
        for (final Map.Entry<String, Group> entry : groupByDescriptor(transactionIds).entrySet()) {
            final Optional<MerchantLookup> remembered = lookupRepository.findByDescriptorKey(entry.getKey());
            if (remembered.isEmpty()) {
                unknown.put(entry.getKey(), entry.getValue());
            } else if (remembered.get().getOutcome() == LookupOutcome.IDENTIFIED) {
                linked += linker.link(remembered.get().getMerchant(), entry.getValue().transactionIds());
            }
        }
        linked += lookUp(unknown);
        log.info("Merchant discovery linked {} transaction(s); {} descriptor(s) were new", linked, unknown.size());
    }

    private Map<String, Group> groupByDescriptor(final List<Long> transactionIds) {
        final Map<String, Group> groups = new LinkedHashMap<>();
        for (final Transaction transaction : transactionRepository.findAllById(transactionIds)) {
            final StatementDescriptor descriptor = StatementDescriptor.of(transaction);
            final String key = descriptor.key();
            if (transaction.getMerchant() != null || key.isEmpty() || MerchantlessDescriptors.matches(descriptor)) {
                continue;
            }
            groups.computeIfAbsent(key, ignored -> new Group(descriptor, new ArrayList<>()))
                    .transactionIds().add(transaction.getId());
        }
        return groups;
    }

    private int lookUp(final Map<String, Group> unknown) {
        int linked = 0;
        int lookups = 0;
        for (final Map.Entry<String, Group> entry : unknown.entrySet()) {
            if (lookups >= properties.maxLookupsPerRun()) {
                log.warn("Merchant discovery reached its cap of {} lookup(s); {} descriptor(s) left out",
                        properties.maxLookupsPerRun(), unknown.size() - lookups);
                break;
            }
            lookups++;
            final List<Long> transactionIds = entry.getValue().transactionIds();
            try {
                final MerchantAnswer answer = merchantClient.lookUp(entry.getValue().descriptor());
                linked += linker.record(entry.getKey(), MerchantGate.judge(answer), transactionIds);
            } catch (final RuntimeException logged) {
                if (Thread.currentThread().isInterrupted()) {
                    log.info("Merchant discovery stopped: the application is shutting down");
                    break;
                }
                if (logged instanceof MerchantLookupException failure && failure.isStopsRun()) {
                    log.warn("Merchant discovery stopped with {} descriptor(s) not looked up. Check the API key, the credit "
                                    + "balance and limits, the model id, and that web search is enabled in the Claude Console",
                            unknown.size() - lookups + 1, logged);
                    break;
                }
                log.warn("Merchant lookup failed for transaction(s) {}", transactionIds, logged);
            }
        }
        return linked;
    }

}
