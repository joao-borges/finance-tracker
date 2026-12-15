package ca.joaoborges.finance.discovery;

import ca.joaoborges.finance.merchant.Merchant;
import ca.joaoborges.finance.transaction.Transaction;
import ca.joaoborges.finance.transaction.TransactionRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyIterable;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MerchantDiscoveryServiceTest {

    private final TransactionRepository transactionRepository = mock(TransactionRepository.class);
    private final MerchantLookupRepository lookupRepository = mock(MerchantLookupRepository.class);
    private final ClaudeMerchantClient merchantClient = mock(ClaudeMerchantClient.class);
    private final DiscoveredMerchantLinker linker = mock(DiscoveredMerchantLinker.class);

    private static Transaction transaction(final Long id, final String merchantName) {
        return Transaction.builder().id(id).merchantName(merchantName).build();
    }

    private static MerchantAnswer notFound() {
        return new MerchantAnswer(false, "", "", "unknown", List.of());
    }

    private MerchantDiscoveryService service(final int maxLookups) {
        return new MerchantDiscoveryService(transactionRepository, lookupRepository, merchantClient, linker,
                new DiscoveryProperties("sk-test", null, maxLookups, null));
    }

    private void givenTransactions(final Transaction... transactions) {
        when(transactionRepository.findAllById(anyIterable())).thenReturn(List.of(transactions));
    }

    private void givenNothingRemembered() {
        when(lookupRepository.findByDescriptorKey(anyString())).thenReturn(Optional.empty());
    }

    @Test
    void lookupsStopAtTheCap() {
        givenTransactions(transaction(1L, "SHOP ONE"), transaction(2L, "SHOP TWO"), transaction(3L, "SHOP THREE"));
        givenNothingRemembered();
        when(merchantClient.lookUp(any(StatementDescriptor.class))).thenReturn(notFound());

        service(2).discover(List.of(1L, 2L, 3L));

        verify(merchantClient, times(2)).lookUp(any(StatementDescriptor.class));
    }

    @Test
    void rememberedIdentifiedAnswerIsLinkedEvenPastTheCap() {
        final Merchant shop = Merchant.builder().id(5L).name("Shop").build();
        givenTransactions(transaction(1L, "SHOP ONE"), transaction(2L, "SHOP TWO"));
        givenNothingRemembered();
        when(lookupRepository.findByDescriptorKey("shop one")).thenReturn(Optional.of(MerchantLookup.builder()
                .descriptorKey("shop one")
                .outcome(LookupOutcome.IDENTIFIED)
                .merchant(shop)
                .build()));

        service(0).discover(List.of(1L, 2L));

        verify(linker).link(shop, List.of(1L));
        verifyNoInteractions(merchantClient);
    }

    @Test
    void rememberedNotFoundNeverCallsTheClient() {
        givenTransactions(transaction(1L, "SHOP ONE"));
        when(lookupRepository.findByDescriptorKey("shop one")).thenReturn(Optional.of(MerchantLookup.builder()
                .descriptorKey("shop one")
                .outcome(LookupOutcome.NOT_FOUND)
                .reason("ambiguous")
                .build()));

        service(10).discover(List.of(1L));

        verifyNoInteractions(merchantClient);
        verify(linker, never()).link(any(Merchant.class), anyList());
        verify(linker, never()).record(anyString(), any(MerchantVerdict.class), anyList());
    }

    @Test
    void stopsRunWhenALookupSaysTheRunCannotContinue() {
        givenTransactions(transaction(1L, "SHOP ONE"), transaction(2L, "SHOP TWO"));
        givenNothingRemembered();
        when(merchantClient.lookUp(any(StatementDescriptor.class)))
                .thenThrow(new MerchantLookupException("rejected", true));

        service(10).discover(List.of(1L, 2L));

        verify(merchantClient, times(1)).lookUp(any(StatementDescriptor.class));
        verify(linker, never()).record(anyString(), any(MerchantVerdict.class), anyList());
    }

    @Test
    void ordinaryFailureContinuesWithTheNextDescriptor() {
        givenTransactions(transaction(1L, "SHOP ONE"), transaction(2L, "SHOP TWO"));
        givenNothingRemembered();
        when(merchantClient.lookUp(any(StatementDescriptor.class)))
                .thenThrow(new MerchantLookupException("timed out", false))
                .thenReturn(notFound());

        service(10).discover(List.of(1L, 2L));

        verify(merchantClient, times(2)).lookUp(any(StatementDescriptor.class));
        verify(linker, times(1)).record(eq("shop two"), any(MerchantVerdict.class), eq(List.of(2L)));
    }

    @Test
    void sameDescriptorIsLookedUpOnceForAllItsTransactions() {
        givenTransactions(transaction(1L, "SHOP ONE"), transaction(2L, "shop  one"));
        givenNothingRemembered();
        when(merchantClient.lookUp(any(StatementDescriptor.class))).thenReturn(notFound());

        service(10).discover(List.of(1L, 2L));

        verify(merchantClient, times(1)).lookUp(any(StatementDescriptor.class));
        verify(linker).record(eq("shop one"), any(MerchantVerdict.class), eq(List.of(1L, 2L)));
    }
}
