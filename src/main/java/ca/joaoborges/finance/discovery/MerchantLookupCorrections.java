package ca.joaoborges.finance.discovery;

import ca.joaoborges.finance.transaction.Transaction;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Carries a user's merchant edit over to the remembered lookup, so a merchant they
 * took off or replaced isn't linked again on the next charge with the same text.
 */
@Service
@RequiredArgsConstructor
public class MerchantLookupCorrections {

    private final MerchantLookupRepository lookupRepository;

    /** Call after the user changed the transaction's merchant. Does nothing for text never looked up. */
    @Transactional
    public void merchantEdited(final Transaction transaction) {
        // A split child doesn't keep the statement text; its parent does.
        final Transaction source = transaction.getSplitParent() == null ? transaction : transaction.getSplitParent();
        lookupRepository.findByDescriptorKey(StatementDescriptor.of(source).key()).ifPresent(lookup -> {
            final boolean cleared = transaction.getMerchant() == null;
            lookup.setOutcome(cleared ? LookupOutcome.NOT_FOUND : LookupOutcome.IDENTIFIED);
            lookup.setMerchant(transaction.getMerchant());
            lookup.setReason(cleared ? "cleared by user" : "set by user");
        });
    }

}
