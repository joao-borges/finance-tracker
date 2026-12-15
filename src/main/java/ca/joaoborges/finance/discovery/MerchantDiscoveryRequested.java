package ca.joaoborges.finance.discovery;

import java.util.List;

/** Published inside an import's transaction; handled once that transaction has committed. */
public record MerchantDiscoveryRequested(List<Long> transactionIds) {
}
