package ca.joaoborges.finance.discovery;

import ca.joaoborges.finance.common.FaviconService;
import ca.joaoborges.finance.merchant.Merchant;
import ca.joaoborges.finance.merchant.MerchantRepository;
import ca.joaoborges.finance.transaction.TransactionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * The database side of discovery. One short transaction per descriptor, always
 * after the API call, so no connection is held while waiting on it.
 */
@Service
@RequiredArgsConstructor
public class DiscoveredMerchantLinker {

    private final MerchantRepository merchantRepository;
    private final MerchantLookupRepository lookupRepository;
    private final TransactionRepository transactionRepository;
    private final FaviconService faviconService;

    /** Remembers the verdict and, when accepted, links the transactions. Returns how many were linked. */
    @Transactional
    public int record(final String descriptorKey, final MerchantVerdict verdict, final List<Long> transactionIds) {
        final Merchant merchant = verdict.accepted() ? findOrCreate(verdict) : null;
        lookupRepository.save(MerchantLookup.builder()
                .descriptorKey(descriptorKey)
                .outcome(verdict.accepted() ? LookupOutcome.IDENTIFIED : LookupOutcome.NOT_FOUND)
                .merchant(merchant)
                .reason(shortened(verdict.reason()))
                .lookedUpAt(Instant.now())
                .build());
        return merchant == null ? 0 : link(merchant, transactionIds);
    }

    /** Links transactions that still have no merchant; one the user picked meanwhile stays. */
    @Transactional
    public int link(final Merchant merchant, final List<Long> transactionIds) {
        return transactionRepository.linkMerchantWhereMissing(merchant, transactionIds);
    }

    private Merchant findOrCreate(final MerchantVerdict verdict) {
        return merchantRepository.findByNameIgnoreCase(verdict.name())
                .or(() -> onlyMerchantAt(verdict.website()))
                .orElseGet(() -> merchantRepository.save(Merchant.builder()
                        .name(verdict.name())
                        .website(verdict.website())
                        .logoUrl(faviconService.resolveLogoUrl(verdict.website()))
                        .build()));
    }

    /** Several merchants on one host leave a doubt about which is meant, so none is reused. */
    private Optional<Merchant> onlyMerchantAt(final String host) {
        final List<Merchant> merchants = merchantRepository.findAll().stream()
                .filter(merchant -> WebsiteHost.of(merchant.getWebsite()).filter(host::equals).isPresent())
                .toList();
        return merchants.size() == 1 ? Optional.of(merchants.getFirst()) : Optional.empty();
    }

    private String shortened(final String reason) {
        return reason == null || reason.length() <= MerchantLookup.MAX_REASON_LENGTH
                ? reason : reason.substring(0, MerchantLookup.MAX_REASON_LENGTH);
    }

}
