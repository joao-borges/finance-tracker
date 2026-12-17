package ca.joaoborges.finance.simplefin;

import ca.joaoborges.finance.account.Account;
import ca.joaoborges.finance.account.AccountRepository;
import ca.joaoborges.finance.account.AccountType;
import ca.joaoborges.finance.budget.BudgetAlertService;
import ca.joaoborges.finance.category.Category;
import ca.joaoborges.finance.common.ContentHashing;
import ca.joaoborges.finance.common.SourceType;
import ca.joaoborges.finance.discovery.MerchantDiscoveryTrigger;
import ca.joaoborges.finance.ingest.ImportRun;
import ca.joaoborges.finance.ingest.ImportRunRepository;
import ca.joaoborges.finance.ingest.ImportStatus;
import ca.joaoborges.finance.ingest.ImportSummary;
import ca.joaoborges.finance.rule.Rule;
import ca.joaoborges.finance.rule.RuleEngine;
import ca.joaoborges.finance.rule.RuleRepository;
import ca.joaoborges.finance.transaction.Transaction;
import ca.joaoborges.finance.transaction.TransactionRepository;
import ca.joaoborges.finance.webhook.DiscordNotifier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static ca.joaoborges.finance.simplefin.SimpleFinStatusDigest.STALE_AFTER;

/**
 * SimpleFIN sync: pull accounts/balances/posted transactions and run them
 * through the same downstream pipeline as CSV (rules → review, budget alerts,
 * import summary). Accounts upsert by {@code simplefin_id}; transactions dedup
 * by the provider id (posted-only). The access URL is a secret kept in the DB.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class SimpleFinSyncService {

    private static final ZoneId DISPLAY_ZONE = ZoneId.of("America/Vancouver");
    private static final DateTimeFormatter DISPLAY_DAY = DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH);

    private final SimpleFinConnectionRepository connectionRepository;
    private final SimpleFinClient simpleFinClient;
    private final ObjectMapper objectMapper;
    private final AccountRepository accountRepository;
    private final TransactionRepository transactionRepository;
    private final RuleRepository ruleRepository;
    private final ImportRunRepository importRunRepository;
    private final RuleEngine ruleEngine;
    private final DiscordNotifier discordNotifier;
    private final BudgetAlertService budgetAlertService;
    private final MerchantDiscoveryTrigger merchantDiscoveryTrigger;
    private final ca.joaoborges.finance.match.MatchingService matchingService;
    private final ca.joaoborges.finance.common.ImportCutoff importCutoff;
    private final ca.joaoborges.finance.transaction.DeletedTransactionKeyRepository deletedTransactionKeyRepository;

    private record AlertKey(Long categoryId, YearMonth month) {
    }

    /** A finished run plus what it could not reach; the two lists are not stored. */
    public record SyncResult(ImportRun run, List<String> bridgeIssues, List<String> staleAccounts) {
    }

    /**
     * Incremental sync window for "Sync now": from the furthest-behind account's
     * watermark to now, rather than a fixed lookback.
     * See {@link SyncWindow} for why, and for the clamps.
     */
    private Instant defaultStart() {
        return SyncWindow.startFrom(accountRepository.earliestSyncedThrough(), Instant.now());
    }

    @Transactional
    public void setup(final String setupToken) {
        if (!StringUtils.hasText(setupToken)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Setup token is required");
        }
        final String accessUrl = simpleFinClient.claim(setupToken);
        final SimpleFinConnection connection = connectionRepository.findFirstByOrderByIdAsc()
                .orElseGet(SimpleFinConnection::new);
        connection.setAccessUrl(accessUrl);
        connectionRepository.save(connection);
    }

    @Transactional(readOnly = true)
    public SimpleFinConnection connection() {
        return connectionRepository.findFirstByOrderByIdAsc().orElse(null);
    }

    /** Incremental sync over the default recent window ("Sync now"). */
    @Transactional
    public SyncResult sync() {
        // Automatic window: the import floor applies, so a first-ever sync can't
        // drag in years of history.
        return sync(defaultStart(), null, true);
    }

    /**
     * Sync transactions posted in [startDate, endDate). endDate null = up to now.
     * Used for the forced custom-range import from the UI — the operator named
     * the range, so the import floor is deliberately NOT applied.
     */
    @Transactional
    public SyncResult sync(final Instant startDate, final Instant endDate) {
        return sync(startDate, endDate, false);
    }

    private SyncResult sync(final Instant startDate, final Instant endDate, final boolean enforceCutoff) {
        final SimpleFinConnection connection = connectionRepository.findFirstByOrderByIdAsc()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "SimpleFIN is not connected"));
        final JsonNode root = objectMapper.readTree(
                simpleFinClient.fetchAccounts(connection.getAccessUrl(), startDate, endDate));

        // The bridge reports per-connection problems (e.g. "Auth required") in an
        // errors array while still returning the healthy accounts — surface them,
        // or a dead bank connection silently stops producing transactions.
        final List<String> bridgeIssues = new ArrayList<>();
        for (final JsonNode error : root.path("errors")) {
            final String issue = error.asString("");
            if (StringUtils.hasText(issue)) {
                bridgeIssues.add(issue);
            }
        }
        if (!bridgeIssues.isEmpty()) {
            log.warn("SimpleFIN bridge reported issues: {}", bridgeIssues);
        }

        final ImportRun run = importRunRepository.save(ImportRun.builder()
                .source(SourceType.SIMPLEFIN)
                .status(ImportStatus.RUNNING)
                .startedAt(Instant.now())
                .fileName("SimpleFIN sync")
                .build());

        final List<Rule> enabledRules = ruleRepository.findByEnabledTrueOrderByPriorityAscIdAsc();
        final Map<String, Integer> byAccount = new LinkedHashMap<>();
        final Map<AlertKey, BigDecimal> spendByCategoryMonth = new HashMap<>();
        final Map<Long, Category> categoriesById = new HashMap<>();
        final List<Transaction> unmatchedByRules = new ArrayList<>();
        int newCount = 0;
        int dedupCount = 0;
        int reviewed = 0;
        int needsReview = 0;

        final JsonNode accounts = root.path("accounts");
        // All account ids in this payload — an existing account whose id is absent
        // here is orphaned (a bridge reconnect rotated it) and eligible for relink.
        final Set<String> payloadAccountIds = new HashSet<>();
        for (int i = 0; i < accounts.size(); i++) {
            payloadAccountIds.add(accounts.get(i).path("id").asString(""));
        }
        // Live content hashes from prior runs, snapshotted before the loop so
        // same-day identical legitimate charges within this payload all survive.
        final Set<String> existingHashes = new HashSet<>(transactionRepository.findLiveContentHashes());
        // Same-source rows compare on the exact day; other sources are probed
        // ±2 days because banks skew transaction vs posted dates across sources.
        final Set<String> sameSourceStatementHashes =
                new HashSet<>(transactionRepository.findLiveStatementHashesBySource(SourceType.SIMPLEFIN));
        final Set<String> crossSourceStatementHashes =
                new HashSet<>(transactionRepository.findLiveStatementHashesExcludingSource(SourceType.SIMPLEFIN));
        final Set<String> deletedKeys = new HashSet<>(deletedTransactionKeyRepository.findAllKeys());
        for (int i = 0; i < accounts.size(); i++) {
            final JsonNode accountNode = accounts.get(i);
            final String simplefinId = accountNode.path("id").asString("");
            if (!StringUtils.hasText(simplefinId)) {
                continue;
            }
            final Account account = upsertAccount(accountNode, simplefinId, payloadAccountIds);
            final Account canonical = account.getMergedInto() != null ? account.getMergedInto() : account;

            final JsonNode txns = accountNode.path("transactions");
            for (int j = 0; j < txns.size(); j++) {
                final JsonNode txNode = txns.get(j);
                if (txNode.path("pending").asBoolean(false)) {
                    continue;
                }
                final long posted = txNode.path("posted").asLong(0);
                final String txId = txNode.path("id").asString("");
                if (posted <= 0 || !StringUtils.hasText(txId)) {
                    continue;
                }
                final Instant postedAt = Instant.ofEpochSecond(posted);
                if (enforceCutoff && importCutoff.excludes(postedAt)) {
                    continue;
                }
                if (deletedKeys.contains(txId + ":" + posted)) {
                    // Deliberately deleted by the operator — never resurrect.
                    dedupCount++;
                    continue;
                }
                if (transactionRepository.existsBySimplefinId(txId)) {
                    dedupCount++;
                    continue;
                }

                final BigDecimal amount = new BigDecimal(txNode.path("amount").asString("0"));
                final String merchant = merchantOf(txNode, txId);
                final String rawDescription = txNode.path("description").asString("");
                final String accountKey = String.valueOf(canonical.getId());
                final String hash = ContentHashing.of(accountKey, postedAt, amount, merchant);
                // The statement hash keys on the raw description so the same
                // charge collides with a CSV import of the same statement text.
                final String statementText = StringUtils.hasText(rawDescription) ? rawDescription : merchant;
                final String statementHash = ContentHashing.ofStatement(accountKey, postedAt, amount, statementText);
                // Tier 2: an unknown simplefin id whose content matches a live row
                // is a re-import under a rotated id (bridge reconnect) or a charge
                // already ingested from a CSV → quarantine (restorable), keeping
                // the new id so the next sync skips at tier 1.
                final boolean duplicate = existingHashes.contains(hash)
                        || sameSourceStatementHashes.contains(statementHash)
                        || ContentHashing.statementProbes(accountKey, postedAt, amount, statementText, 2)
                                .stream().anyMatch(crossSourceStatementHashes::contains);
                final Transaction transaction = Transaction.builder()
                        .account(canonical)
                        .source(SourceType.SIMPLEFIN)
                        .simplefinId(txId)
                        .merchantName(merchant)
                        // Keep the raw statement text — the payee is derived and lossy.
                        .description(StringUtils.hasText(rawDescription) ? rawDescription : null)
                        .amount(amount)
                        .postedAt(postedAt)
                        .sourcePostedAt(postedAt)
                        .currency(canonical.getCurrency())
                        .contentHash(hash)
                        .statementHash(statementHash)
                        .dedupKey(txId + ":" + posted)
                        .dedup(duplicate)
                        .needsReview(!duplicate)
                        .importRun(run)
                        .build();

                if (duplicate) {
                    transactionRepository.save(transaction);
                    dedupCount++;
                    continue;
                }

                if (canonical.isOffBudget()) {
                    // Off-budget account: outside the budget, pre-reviewed, no
                    // category — the operator can still override per transaction.
                    transaction.setExcludedFromBudget(true);
                    transaction.setNeedsReview(false);
                } else if (ruleEngine.categorize(transaction, enabledRules).isEmpty()) {
                    unmatchedByRules.add(transaction);
                }
                transactionRepository.save(transaction);
                matchingService.matchNewTransaction(transaction);
                newCount++;
                byAccount.merge(canonical.getName(), 1, Integer::sum);
                if (transaction.isNeedsReview()) {
                    needsReview++;
                } else {
                    reviewed++;
                }

                final Category category = transaction.getCategory();
                if (category != null && !category.isIncome()) {
                    final AlertKey key = new AlertKey(category.getId(),
                            YearMonth.from(transaction.getPostedAt().atZone(ZoneOffset.UTC)));
                    spendByCategoryMonth.merge(key, amount.negate(), BigDecimal::add);
                    categoriesById.putIfAbsent(category.getId(), category);
                }
            }
        }

        // An account whose data stops more than STALE_AFTER before now didn't sync,
        // whether or not the bridge bothered to say so in `errors`.
        final List<String> stale = staleAccounts(Instant.now());
        if (!stale.isEmpty()) {
            log.warn("SimpleFIN accounts with data older than {}: {}", STALE_AFTER, stale);
        }

        run.setNewCount(newCount);
        run.setDedupCount(dedupCount);
        run.setErrorCount(bridgeIssues.size());
        run.setAccountCount(byAccount.size());
        // A run that couldn't reach every account is not a success — calling it
        // one is what let a dead Amex connection go unnoticed for a week.
        run.setStatus(bridgeIssues.isEmpty() && stale.isEmpty() ? ImportStatus.SUCCESS : ImportStatus.PARTIAL);
        run.setFinishedAt(Instant.now());
        final ImportRun saved = importRunRepository.save(run);

        connection.setLastSyncedAt(Instant.now());
        connectionRepository.save(connection);

        merchantDiscoveryTrigger.requestFor(unmatchedByRules);
        discordNotifier.sendImportSummary(new ImportSummary("SimpleFIN sync", newCount, reviewed, needsReview, byAccount));
        spendByCategoryMonth.forEach((key, delta) ->
                budgetAlertService.checkAfterSpend(categoriesById.get(key.categoryId()), key.month(), delta));
        return new SyncResult(saved, bridgeIssues, stale);
    }

    /**
     * Accounts whose data reaches back more than {@link SimpleFinStatusDigest#STALE_AFTER}
     * before {@code now} (or that never synced), each with how far the data reaches.
     * Independent of the requested window: a bank that silently stopped delivering
     * must show even when "Sync now" starts at its own old watermark. Hidden
     * accounts count: hidden is a display choice, not a statement that the
     * account stopped mattering.
     */
    private List<String> staleAccounts(final Instant now) {
        final Instant cutoff = now.minus(STALE_AFTER);
        return accountRepository.findBySimplefinIdIsNotNullAndMergedIntoIsNullAndArchivedFalse().stream()
                .filter(account -> account.getSyncedThrough() == null
                        || account.getSyncedThrough().isBefore(cutoff))
                .map(account -> account.getName() + (account.getSyncedThrough() == null
                        ? " (never synced)"
                        : " (data through " + DISPLAY_DAY.format(account.getSyncedThrough().atZone(DISPLAY_ZONE)) + ")"))
                .toList();
    }

    private Account upsertAccount(final JsonNode accountNode, final String simplefinId,
                                  final Set<String> payloadAccountIds) {
        final String name = accountNode.path("name").asString(simplefinId);
        final String rawCurrency = accountNode.path("currency").asString("CAD");
        final String currency = rawCurrency.length() == 3 ? rawCurrency : "CAD";

        final Account account = accountRepository.findBySimplefinId(simplefinId)
                .or(() -> relinkCandidate(name, simplefinId, payloadAccountIds))
                .orElseGet(() -> Account.builder()
                        .simplefinId(simplefinId)
                        .name(name)
                        .type(guessType(name))
                        .currency(currency)
                        .build());
        account.setSimplefinId(simplefinId);
        account.setSimplefinName(name);
        account.setCurrency(currency);
        final String balance = accountNode.path("balance").asString("");
        if (StringUtils.hasText(balance)) {
            account.setBalance(new BigDecimal(balance));
        }
        final long balanceDate = accountNode.path("balance-date").asLong(0);
        if (balanceDate > 0) {
            final Instant reachedBankAt = Instant.ofEpochSecond(balanceDate);
            account.setBalanceDate(reachedBankAt);
            // The watermark only moves forward, and only as far as the bridge
            // actually reached the bank. A dead connection keeps answering with
            // the same stale balance-date, so this pins — which is exactly what
            // makes the next window reach back over the gap.
            advanceWatermark(account, reachedBankAt);
            // A merged-away account is the canonical's live feed (typically a
            // bridge reconnect that rotated the id): its transactions land on the
            // canonical, so its freshness must too, or the canonical — still
            // holding the dead id — reads as stale forever and pins the window.
            if (account.getMergedInto() != null) {
                advanceWatermark(account.getMergedInto(), reachedBankAt);
            }
        }
        account.setLastSyncedAt(Instant.now());
        return accountRepository.save(account);
    }

    private void advanceWatermark(final Account account, final Instant reachedBankAt) {
        if (account.getSyncedThrough() == null || reachedBankAt.isAfter(account.getSyncedThrough())) {
            account.setSyncedThrough(reachedBankAt);
        }
    }

    /**
     * A bridge reconnect rotates simplefin ids but keeps the bank-reported
     * account names. When an unknown id arrives, adopt it onto the single
     * existing account with the same bridge name whose own id no longer appears
     * in this payload (i.e. it was orphaned by the reconnect). Ambiguous name
     * matches fall through to account creation — resolve those by manual merge.
     */
    private Optional<Account> relinkCandidate(final String name, final String simplefinId,
                                              final Set<String> payloadAccountIds) {
        final List<Account> orphaned = accountRepository
                .findBySimplefinNameAndSimplefinIdNot(name, simplefinId).stream()
                .filter(candidate -> !payloadAccountIds.contains(candidate.getSimplefinId()))
                .toList();
        if (orphaned.size() != 1) {
            return Optional.empty();
        }
        final Account adopted = orphaned.getFirst();
        log.warn("SimpleFIN id rotated for account '{}' ({}): relinking {} -> {}",
                adopted.getName(), name, adopted.getSimplefinId(), simplefinId);
        return Optional.of(adopted);
    }

    private String merchantOf(final JsonNode txNode, final String fallback) {
        final String payee = txNode.path("payee").asString("");
        final String description = txNode.path("description").asString("");
        if (StringUtils.hasText(payee)) {
            // The bridge's payee is usually the cleaner merchant name, but its
            // extraction sometimes keeps only the trailing city (payee "Vancouver"
            // for "FIGS&STICKS Vancouver"). When the payee is a strict suffix of
            // the description, the description is the faithful descriptor.
            if (StringUtils.hasText(description)) {
                final String payeeLower = payee.trim().toLowerCase(Locale.ROOT);
                final String descriptionLower = description.trim().toLowerCase(Locale.ROOT);
                if (!descriptionLower.equals(payeeLower) && descriptionLower.endsWith(payeeLower)) {
                    return description;
                }
            }
            return payee;
        }
        return StringUtils.hasText(description) ? description : fallback;
    }

    private AccountType guessType(final String name) {
        final String lower = name.toLowerCase(Locale.ROOT);
        if (lower.contains("visa") || lower.contains("mastercard") || lower.contains("amex")
                || lower.contains("credit") || lower.contains("card")) {
            return AccountType.CREDIT_CARD;
        }
        if (lower.contains("saving")) {
            return AccountType.SAVINGS;
        }
        if (lower.contains("loan") || lower.contains("mortgage")) {
            return AccountType.LOAN;
        }
        return AccountType.CHECKING;
    }

}
