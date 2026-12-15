package ca.joaoborges.finance.discovery;

import ca.joaoborges.finance.merchant.Merchant;
import ca.joaoborges.finance.transaction.Transaction;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MerchantLookupCorrectionsTest {

    private static final String TEXT = "TIM HORTONS 4521";
    private static final String KEY = "tim hortons";

    private final MerchantLookupRepository lookupRepository = mock(MerchantLookupRepository.class);
    private final MerchantLookupCorrections corrections = new MerchantLookupCorrections(lookupRepository);

    private static Transaction transaction(final Merchant merchant) {
        return Transaction.builder().description(TEXT).merchantName(TEXT).merchant(merchant).build();
    }

    private static MerchantLookup identified(final Merchant merchant) {
        return MerchantLookup.builder()
                .descriptorKey(KEY)
                .outcome(LookupOutcome.IDENTIFIED)
                .merchant(merchant)
                .reason("official site")
                .lookedUpAt(Instant.now())
                .build();
    }

    @Test
    void clearingTheMerchantMakesTheRememberedAnswerNotFound() {
        final MerchantLookup lookup = identified(Merchant.builder().name("Tims").build());
        when(lookupRepository.findByDescriptorKey(KEY)).thenReturn(Optional.of(lookup));

        corrections.merchantEdited(transaction(null));

        assertEquals(LookupOutcome.NOT_FOUND, lookup.getOutcome());
        assertNull(lookup.getMerchant());
        assertEquals("cleared by user", lookup.getReason());
    }

    @Test
    void changingTheMerchantRemembersTheNewOne() {
        final MerchantLookup lookup = identified(Merchant.builder().name("Tims").build());
        final Merchant replacement = Merchant.builder().name("Tim Hortons").build();
        when(lookupRepository.findByDescriptorKey(KEY)).thenReturn(Optional.of(lookup));

        corrections.merchantEdited(transaction(replacement));

        assertEquals(LookupOutcome.IDENTIFIED, lookup.getOutcome());
        assertEquals(replacement, lookup.getMerchant());
        assertEquals("set by user", lookup.getReason());
    }

    @Test
    void editForTextNeverLookedUpDoesNothing() {
        when(lookupRepository.findByDescriptorKey(KEY)).thenReturn(Optional.empty());

        assertDoesNotThrow(() -> corrections.merchantEdited(transaction(null)));

        verify(lookupRepository).findByDescriptorKey(KEY);
        verify(lookupRepository, never()).save(any(MerchantLookup.class));
    }

    @Test
    void splitChildUsesTheParentsStatementText() {
        final MerchantLookup lookup = identified(Merchant.builder().name("Tims").build());
        final Transaction parent = transaction(null);
        final Transaction child = Transaction.builder()
                .splitParent(parent)
                .merchant(Merchant.builder().name("Tim Hortons").build())
                .build();
        when(lookupRepository.findByDescriptorKey(KEY)).thenReturn(Optional.of(lookup));

        corrections.merchantEdited(child);

        verify(lookupRepository).findByDescriptorKey(KEY);
        verify(lookupRepository, never()).findByDescriptorKey("");
        assertEquals(LookupOutcome.IDENTIFIED, lookup.getOutcome());
    }
}
