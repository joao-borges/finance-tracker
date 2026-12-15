package ca.joaoborges.finance.discovery;

import ca.joaoborges.finance.match.MatchType;
import ca.joaoborges.finance.transaction.Transaction;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Where both import paths (SimpleFIN and CSV) hand over the rows no rule matched.
 * Does nothing without an API key.
 */
@Service
@RequiredArgsConstructor
public class MerchantDiscoveryTrigger {

    private final DiscoveryProperties properties;
    private final ApplicationEventPublisher eventPublisher;

    /**
     * Call once, after the import loop: a later row can still pair with an earlier
     * one as a transfer, which then has no merchant to find.
     */
    public void requestFor(final List<Transaction> unmatchedByRules) {
        if (!properties.enabled()) {
            return;
        }
        final List<Long> transactionIds = unmatchedByRules.stream()
                .filter(MerchantDiscoveryTrigger::mayHaveMerchant)
                .map(Transaction::getId)
                .toList();
        if (!transactionIds.isEmpty()) {
            eventPublisher.publishEvent(new MerchantDiscoveryRequested(transactionIds));
        }
    }

    /** SimpleFIN rows with no text at all carry their provider id as the merchant name. */
    static boolean mayHaveMerchant(final Transaction transaction) {
        return transaction.getMatchType() != MatchType.TRANSFER
                && !transaction.getMerchantName().equals(transaction.getSimplefinId());
    }

}
