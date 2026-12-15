package ca.joaoborges.finance.ingest;

import ca.joaoborges.finance.account.Account;
import ca.joaoborges.finance.account.AccountRepository;
import ca.joaoborges.finance.account.AccountType;
import ca.joaoborges.finance.budget.BudgetAlertService;
import ca.joaoborges.finance.category.Category;
import ca.joaoborges.finance.common.ContentHashing;
import ca.joaoborges.finance.common.SourceType;
import ca.joaoborges.finance.csv.ParsedTransaction;
import ca.joaoborges.finance.discovery.MerchantDiscoveryTrigger;
import ca.joaoborges.finance.rule.Rule;
import ca.joaoborges.finance.rule.RuleEngine;
import ca.joaoborges.finance.rule.RuleRepository;
import ca.joaoborges.finance.transaction.Transaction;
import ca.joaoborges.finance.transaction.TransactionRepository;
import ca.joaoborges.finance.webhook.DiscordNotifier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Shared ingest pipeline: turns parsed rows (from any CSV format) into
 * transactions — find-or-create the account, run the rules engine, persist, and
 * record an {@link ImportRun}. Source-specific parsing lives in the csv package;
 * everything downstream is identical regardless of source.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class IngestService {

    private static final String DEFAULT_CURRENCY = "CAD";

    private final AccountRepository accountRepository;
    private final TransactionRepository transactionRepository;
    private final RuleRepository ruleRepository;
    private final ImportRunRepository importRunRepository;
    private final RuleEngine ruleEngine;
    private final DiscordNotifier discordNotifier;
    private final BudgetAlertService budgetAlertService;
    private final MerchantDiscoveryTrigger merchantDiscoveryTrigger;
    private final ca.joaoborges.finance.match.MatchingService matchingService;
    private final ca.joaoborges.finance.transaction.DeletedTransactionKeyRepository deletedTransactionKeyRepository;

    /** Per category+month spend added by this import, for budget/threshold crossing checks. */
    private record AlertKey(Long categoryId, YearMonth month) {
    }

    @Transactional
    public ImportRun ingest(final List<ParsedTransaction> rows, final SourceType source, final String fileName) {
        final ImportRun run = importRunRepository.save(ImportRun.builder()
                .source(source)
                .status(ImportStatus.RUNNING)
                .startedAt(Instant.now())
                .fileName(fileName)
                .build());

        final List<Rule> enabledRules = ruleRepository.findByEnabledTrueOrderByPriorityAscIdAsc();
        final Instant fallbackPostedAt = Instant.now();
        // Live content hashes already in the DB (from prior runs / SimpleFIN). A row
        // matching one is a re-import overlap → quarantine it (is_dedup), restorable.
        // We deliberately do NOT add this run's own hashes, so same-day identical
        // legitimate charges in one file all survive.
        final Set<String> existingHashes = new HashSet<>(transactionRepository.findLiveContentHashes());
        // Same-source rows compare on the exact day; other sources are probed
        // ±2 days because banks skew transaction vs posted dates across sources.
        final Set<String> sameSourceStatementHashes =
                new HashSet<>(transactionRepository.findLiveStatementHashesBySource(source));
        final Set<String> crossSourceStatementHashes =
                new HashSet<>(transactionRepository.findLiveStatementHashesExcludingSource(source));
        final Set<String> deletedKeys = new HashSet<>(deletedTransactionKeyRepository.findAllKeys());
        final Map<String, Integer> byAccount = new LinkedHashMap<>();
        final Map<AlertKey, BigDecimal> spendByCategoryMonth = new HashMap<>();
        final Map<Long, Category> categoriesById = new HashMap<>();
        final List<Transaction> unmatchedByRules = new ArrayList<>();
        int newCount = 0;
        int dedupCount = 0;
        int reviewed = 0;
        int needsReview = 0;

        for (final ParsedTransaction row : rows) {
            // No import floor here: a CSV upload is always deliberate, and the
            // operator picked the file's date range themselves. The floor exists
            // to stop the automatic SimpleFIN window dragging in old history,
            // and silently dropping hand-picked rows only looks like a bug.
            final Instant postedAt = row.postedAt() != null ? row.postedAt() : fallbackPostedAt;
            final Account account = resolveAccount(row.accountName());
            final String accountKey = String.valueOf(account.getId());
            final String hash = ContentHashing.of(accountKey, postedAt, row.amount(), row.merchantName());
            // A CSV row's merchant IS the raw statement text, so the statement
            // hash lines up with SimpleFIN rows hashed on their description.
            final String statementHash = ContentHashing.ofStatement(
                    accountKey, postedAt, row.amount(), row.merchantName());
            if (deletedKeys.contains(hash)) {
                // Deliberately deleted by the operator — skip silently, don't quarantine.
                dedupCount++;
                continue;
            }
            final boolean duplicate = existingHashes.contains(hash)
                    || sameSourceStatementHashes.contains(statementHash)
                    || ContentHashing.statementProbes(accountKey, postedAt, row.amount(), row.merchantName(), 2)
                            .stream().anyMatch(crossSourceStatementHashes::contains);
            final Transaction transaction = Transaction.builder()
                    .account(account)
                    .source(source)
                    .merchantName(row.merchantName())
                    .amount(row.amount())
                    .postedAt(postedAt)
                    .sourcePostedAt(postedAt)
                    .currency(account.getCurrency())
                    .contentHash(hash)
                    .statementHash(statementHash)
                    .dedupKey(hash)
                    .dedup(duplicate)
                    .needsReview(!duplicate)
                    .importRun(run)
                    .build();

            if (duplicate) {
                transactionRepository.save(transaction);
                dedupCount++;
                continue;
            }

            if (account.isOffBudget()) {
                // Off-budget account: outside the budget, pre-reviewed, no
                // category — the operator can still override per transaction.
                transaction.setExcludedFromBudget(true);
                transaction.setNeedsReview(false);
            } else if (ruleEngine.categorize(transaction, enabledRules).isEmpty()) {
                unmatchedByRules.add(transaction);
            }
            transactionRepository.save(transaction);
            matchingService.matchNewTransaction(transaction);
            byAccount.merge(account.getName(), 1, Integer::sum);
            newCount++;
            if (transaction.isNeedsReview()) {
                needsReview++;
            } else {
                reviewed++;
            }

            final Category category = transaction.getCategory();
            if (category != null && !category.isIncome()) {
                final AlertKey key = new AlertKey(category.getId(),
                        YearMonth.from(transaction.getPostedAt().atZone(ZoneOffset.UTC)));
                spendByCategoryMonth.merge(key, transaction.getAmount().negate(), BigDecimal::add);
                categoriesById.putIfAbsent(category.getId(), category);
            }
        }


        run.setNewCount(newCount);
        run.setDedupCount(dedupCount);
        run.setAccountCount(byAccount.size());
        run.setStatus(ImportStatus.SUCCESS);
        run.setFinishedAt(Instant.now());
        final ImportRun saved = importRunRepository.save(run);

        merchantDiscoveryTrigger.requestFor(unmatchedByRules);
        discordNotifier.sendImportSummary(new ImportSummary(fileName, newCount, reviewed, needsReview, byAccount));
        spendByCategoryMonth.forEach((key, delta) ->
                budgetAlertService.checkAfterSpend(categoriesById.get(key.categoryId()), key.month(), delta));
        return saved;
    }

    /**
     * Finds (or creates) the account for an import key, following a merge link so
     * transactions always attach to the canonical account.
     */
    private Account resolveAccount(final String importRef) {
        final Account account = accountRepository.findByImportRef(importRef)
                .orElseGet(() -> accountRepository.save(Account.builder()
                        .name(importRef)
                        .importRef(importRef)
                        .type(guessType(importRef))
                        .currency(DEFAULT_CURRENCY)
                        .build()));
        return account.getMergedInto() != null ? account.getMergedInto() : account;
    }

    private AccountType guessType(final String name) {
        final String lower = name.toLowerCase(Locale.ROOT);
        if (lower.contains("visa") || lower.contains("mastercard") || lower.contains("amex") || lower.contains("credit")) {
            return AccountType.CREDIT_CARD;
        }
        if (lower.contains("saving")) {
            return AccountType.SAVINGS;
        }
        if (lower.contains("loan")) {
            return AccountType.LOAN;
        }
        return AccountType.CHECKING;
    }

}
