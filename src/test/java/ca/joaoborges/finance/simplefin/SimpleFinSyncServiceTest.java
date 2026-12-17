package ca.joaoborges.finance.simplefin;

import ca.joaoborges.finance.account.Account;
import ca.joaoborges.finance.account.AccountRepository;
import ca.joaoborges.finance.budget.BudgetAlertService;
import ca.joaoborges.finance.common.ImportCutoff;
import ca.joaoborges.finance.discovery.MerchantDiscoveryTrigger;
import ca.joaoborges.finance.ingest.ImportRun;
import ca.joaoborges.finance.ingest.ImportRunRepository;
import ca.joaoborges.finance.ingest.ImportStatus;
import ca.joaoborges.finance.ingest.ImportSummary;
import ca.joaoborges.finance.match.MatchingService;
import ca.joaoborges.finance.rule.RuleEngine;
import ca.joaoborges.finance.rule.RuleRepository;
import ca.joaoborges.finance.transaction.DeletedTransactionKeyRepository;
import ca.joaoborges.finance.transaction.TransactionRepository;
import ca.joaoborges.finance.webhook.DiscordNotifier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class SimpleFinSyncServiceTest {

    private static final Instant WINDOW_START = Instant.parse("2026-12-01T00:00:00Z");

    private final SimpleFinConnectionRepository connectionRepository = mock(SimpleFinConnectionRepository.class);
    private final SimpleFinClient simpleFinClient = mock(SimpleFinClient.class);
    private final AccountRepository accountRepository = mock(AccountRepository.class);
    private final ImportRunRepository importRunRepository = mock(ImportRunRepository.class);
    private final DiscordNotifier discordNotifier = mock(DiscordNotifier.class);

    private final SimpleFinSyncService syncService = new SimpleFinSyncService(
            connectionRepository,
            simpleFinClient,
            new ObjectMapper(),
            accountRepository,
            mock(TransactionRepository.class),
            mock(RuleRepository.class),
            importRunRepository,
            mock(RuleEngine.class),
            discordNotifier,
            mock(BudgetAlertService.class),
            mock(MerchantDiscoveryTrigger.class),
            mock(MatchingService.class),
            new ImportCutoff(""),
            mock(DeletedTransactionKeyRepository.class));

    @BeforeEach
    void connected() {
        when(connectionRepository.findFirstByOrderByIdAsc()).thenReturn(Optional.of(
                SimpleFinConnection.builder().accessUrl("https://bridge.example/simplefin").build()));
        when(importRunRepository.save(any(ImportRun.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private void bridgeAnswers(final String payload) {
        when(simpleFinClient.fetchAccounts(any(), any(), any())).thenReturn(payload);
    }

    private void linkedAccounts(final Account... accounts) {
        when(accountRepository.findBySimplefinIdIsNotNullAndMergedIntoIsNullAndArchivedFalse())
                .thenReturn(List.of(accounts));
    }

    private static Account account(final String name, final Instant syncedThrough) {
        return Account.builder().name(name).syncedThrough(syncedThrough).build();
    }

    @Test
    void partialRunReturnsBridgeIssuesAndStaleAccounts() {
        bridgeAnswers("{\"errors\":[\"Amex: auth required\",\"\"],\"accounts\":[]}");
        linkedAccounts(
                account("Amex Cobalt", Instant.parse("2026-12-12T20:00:00Z")),
                account("Never Reached", null),
                account("Chequing", Instant.now().minus(Duration.ofHours(1))));

        final SimpleFinSyncService.SyncResult result = syncService.sync(WINDOW_START, null);

        assertEquals(ImportStatus.PARTIAL, result.run().getStatus());
        assertEquals(List.of("Amex: auth required"), result.bridgeIssues());
        assertEquals(List.of("Amex Cobalt (data through Dec 12)", "Never Reached (never synced)"),
                result.staleAccounts());
    }

    @Test
    void accountTenDaysBehindIsStaleWithoutAnyBridgeError() {
        bridgeAnswers("{\"errors\":[],\"accounts\":[]}");
        final Instant tenDaysAgo = Instant.now().minus(Duration.ofDays(10));
        linkedAccounts(account("Amex Cobalt", tenDaysAgo));

        // The window starts at the account's own old watermark, as "Sync now" does.
        final SimpleFinSyncService.SyncResult result = syncService.sync(tenDaysAgo.minus(Duration.ofDays(2)), null);

        assertEquals(ImportStatus.PARTIAL, result.run().getStatus());
        assertEquals(List.of(), result.bridgeIssues());
        assertEquals(1, result.staleAccounts().size());
        assertTrue(result.staleAccounts().getFirst().startsWith("Amex Cobalt (data through "));
    }

    @Test
    void accountJustInsideTheStaleThresholdIsNotStale() {
        bridgeAnswers("{\"errors\":[],\"accounts\":[]}");
        linkedAccounts(account("Chequing", Instant.now().minus(Duration.ofHours(47))));

        final SimpleFinSyncService.SyncResult result = syncService.sync(WINDOW_START, null);

        assertEquals(ImportStatus.SUCCESS, result.run().getStatus());
        assertEquals(List.of(), result.staleAccounts());
    }

    @Test
    void neverSyncedAccountIsListed() {
        bridgeAnswers("{\"errors\":[],\"accounts\":[]}");
        linkedAccounts(account("New Card", null));

        final SimpleFinSyncService.SyncResult result = syncService.sync(WINDOW_START, null);

        assertEquals(ImportStatus.PARTIAL, result.run().getStatus());
        assertEquals(List.of("New Card (never synced)"), result.staleAccounts());
    }

    @Test
    void rangeImportOverOldDatesWithFreshAccountsStaysSuccess() {
        bridgeAnswers("{\"errors\":[],\"accounts\":[]}");
        linkedAccounts(account("Chequing", Instant.now().minus(Duration.ofHours(1))));

        final SimpleFinSyncService.SyncResult result = syncService.sync(
                Instant.parse("2025-01-01T00:00:00Z"), Instant.parse("2025-03-01T00:00:00Z"));

        assertEquals(ImportStatus.SUCCESS, result.run().getStatus());
        assertEquals(List.of(), result.staleAccounts());
    }

    @Test
    void cleanRunIsASuccessWithNothingToReport() {
        bridgeAnswers("{\"errors\":[],\"accounts\":[]}");
        linkedAccounts(account("Chequing", Instant.now().minus(Duration.ofHours(1))));

        final SimpleFinSyncService.SyncResult result = syncService.sync(WINDOW_START, null);

        assertEquals(ImportStatus.SUCCESS, result.run().getStatus());
        assertEquals(List.of(), result.bridgeIssues());
        assertEquals(List.of(), result.staleAccounts());
    }

    @Test
    void bridgeIssuesSendOnlyTheImportSummaryToDiscord() {
        bridgeAnswers("{\"errors\":[\"Amex: auth required\"],\"accounts\":[]}");
        linkedAccounts();

        syncService.sync(WINDOW_START, null);

        verify(discordNotifier).sendImportSummary(any(ImportSummary.class));
        verifyNoMoreInteractions(discordNotifier);
    }

}
