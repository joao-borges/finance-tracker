package ca.joaoborges.finance.discovery;

import ca.joaoborges.finance.match.MatchType;
import ca.joaoborges.finance.transaction.Transaction;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class MerchantDiscoveryTriggerTest {

    private static final DiscoveryProperties ENABLED = new DiscoveryProperties("sk-test", null, null, null);
    private static final DiscoveryProperties DISABLED = new DiscoveryProperties(null, null, null, null);

    private final ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);

    private static Transaction transaction(final Long id, final String merchantName, final String simplefinId,
                                           final MatchType matchType) {
        return Transaction.builder()
                .id(id)
                .merchantName(merchantName)
                .simplefinId(simplefinId)
                .matchType(matchType)
                .build();
    }

    @Test
    void disabledFeaturePublishesNothing() {
        new MerchantDiscoveryTrigger(DISABLED, publisher)
                .requestFor(List.of(transaction(1L, "TIM HORTONS", null, null)));

        verifyNoInteractions(publisher);
    }

    @Test
    void transferIsDroppedAndRefundIsKept() {
        new MerchantDiscoveryTrigger(ENABLED, publisher).requestFor(List.of(
                transaction(1L, "TD TRANSFER", null, MatchType.TRANSFER),
                transaction(2L, "AMAZON REFUND", null, MatchType.REFUND)));

        verify(publisher).publishEvent(new MerchantDiscoveryRequested(List.of(2L)));
    }

    @Test
    void rowNamedOnlyByItsProviderIdIsDropped() {
        new MerchantDiscoveryTrigger(ENABLED, publisher)
                .requestFor(List.of(transaction(1L, "tx-123", "tx-123", null)));

        verifyNoInteractions(publisher);
    }

    @Test
    void nothingIsPublishedWhenNoRowsRemain() {
        new MerchantDiscoveryTrigger(ENABLED, publisher).requestFor(List.of());

        verifyNoInteractions(publisher);
    }
}
