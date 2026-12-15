package ca.joaoborges.finance.discovery;

import ca.joaoborges.finance.common.FaviconService;
import ca.joaoborges.finance.merchant.Merchant;
import ca.joaoborges.finance.merchant.MerchantRepository;
import ca.joaoborges.finance.transaction.TransactionRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DiscoveredMerchantLinkerTest {

    private static final String FAVICON = "https://www.google.com/s2/favicons?sz=64&domain=timhortons.ca";

    private final MerchantRepository merchantRepository = mock(MerchantRepository.class);
    private final MerchantLookupRepository lookupRepository = mock(MerchantLookupRepository.class);
    private final TransactionRepository transactionRepository = mock(TransactionRepository.class);
    private final FaviconService faviconService = mock(FaviconService.class);
    private final DiscoveredMerchantLinker linker = new DiscoveredMerchantLinker(
            merchantRepository, lookupRepository, transactionRepository, faviconService);

    private ArgumentCaptor<MerchantLookup> savedLookup() {
        final ArgumentCaptor<MerchantLookup> captor = ArgumentCaptor.forClass(MerchantLookup.class);
        verify(lookupRepository).save(captor.capture());
        return captor;
    }

    @Test
    void reusesMerchantWithTheSameNameIgnoringCase() {
        final Merchant existing = Merchant.builder().id(7L).name("Tim Hortons").build();
        when(merchantRepository.findByNameIgnoreCase("Tim Hortons")).thenReturn(Optional.of(existing));
        when(transactionRepository.linkMerchantWhereMissing(existing, List.of(1L))).thenReturn(1);

        final int linked = linker.record("tim hortons",
                MerchantVerdict.accept("Tim Hortons", "timhortons.ca", "official site"), List.of(1L));

        assertEquals(1, linked);
        verify(merchantRepository, never()).save(any(Merchant.class));
        assertEquals(LookupOutcome.IDENTIFIED, savedLookup().getValue().getOutcome());
    }

    @Test
    void reusesTheOnlyMerchantOnTheSameHost() {
        final Merchant lone = Merchant.builder().id(8L).name("Tims").website("https://www.timhortons.ca/").build();
        when(merchantRepository.findByNameIgnoreCase("Tim Hortons Canada")).thenReturn(Optional.empty());
        when(merchantRepository.findAll()).thenReturn(List.of(lone,
                Merchant.builder().id(9L).name("Other").website("https://other.com").build()));
        when(transactionRepository.linkMerchantWhereMissing(lone, List.of(1L))).thenReturn(1);

        final int linked = linker.record("tim hortons canada",
                MerchantVerdict.accept("Tim Hortons Canada", "timhortons.ca", "official site"), List.of(1L));

        assertEquals(1, linked);
        verify(merchantRepository, never()).save(any(Merchant.class));
    }

    @Test
    void createsMerchantWhenSeveralShareTheHost() {
        when(merchantRepository.findByNameIgnoreCase("Tim Hortons")).thenReturn(Optional.empty());
        when(merchantRepository.findAll()).thenReturn(List.of(
                Merchant.builder().id(8L).name("Tims").website("https://timhortons.ca").build(),
                Merchant.builder().id(9L).name("Tims 2").website("https://www.timhortons.ca/menu").build()));
        when(merchantRepository.save(any(Merchant.class))).thenAnswer(invocation -> invocation.getArgument(0));

        linker.record("tim hortons", MerchantVerdict.accept("Tim Hortons", "timhortons.ca", "official site"),
                List.of(1L));

        final ArgumentCaptor<Merchant> created = ArgumentCaptor.forClass(Merchant.class);
        verify(merchantRepository).save(created.capture());
        assertEquals("Tim Hortons", created.getValue().getName());
    }

    @Test
    void createdMerchantGetsItsWebsiteAndFaviconLogo() {
        when(merchantRepository.findByNameIgnoreCase("Tim Hortons")).thenReturn(Optional.empty());
        when(merchantRepository.findAll()).thenReturn(List.of());
        when(faviconService.resolveLogoUrl("timhortons.ca")).thenReturn(FAVICON);
        when(merchantRepository.save(any(Merchant.class))).thenAnswer(invocation -> invocation.getArgument(0));

        linker.record("tim hortons", MerchantVerdict.accept("Tim Hortons", "timhortons.ca", "official site"),
                List.of(1L));

        final ArgumentCaptor<Merchant> created = ArgumentCaptor.forClass(Merchant.class);
        verify(merchantRepository).save(created.capture());
        assertEquals("timhortons.ca", created.getValue().getWebsite());
        assertEquals(FAVICON, created.getValue().getLogoUrl());
    }

    @Test
    void longReasonIsShortenedToTheStoredLimit() {
        linker.record("key", MerchantVerdict.reject("x".repeat(600)), List.of());

        assertEquals(MerchantLookup.MAX_REASON_LENGTH, savedLookup().getValue().getReason().length());
    }

    @Test
    void notFoundIsSavedWithoutLinkingAnything() {
        final int linked = linker.record("key", MerchantVerdict.reject("nothing identified"), List.of(1L));

        assertEquals(0, linked);
        final MerchantLookup saved = savedLookup().getValue();
        assertEquals(LookupOutcome.NOT_FOUND, saved.getOutcome());
        assertNull(saved.getMerchant());
        assertEquals("nothing identified", saved.getReason());
        verify(transactionRepository, never()).linkMerchantWhereMissing(any(Merchant.class), anyList());
        verify(merchantRepository, never()).findByNameIgnoreCase(anyString());
    }
}
