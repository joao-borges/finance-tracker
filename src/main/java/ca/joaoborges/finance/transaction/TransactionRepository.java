package ca.joaoborges.finance.transaction;

import ca.joaoborges.finance.account.Account;
import ca.joaoborges.finance.common.SourceType;
import ca.joaoborges.finance.common.TransactionPredicates;
import ca.joaoborges.finance.ingest.ImportRun;
import ca.joaoborges.finance.merchant.Merchant;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.rest.core.annotation.RepositoryRestResource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

@RepositoryRestResource(exported = false)
public interface TransactionRepository extends JpaRepository<Transaction, Long>, JpaSpecificationExecutor<Transaction> {

    /** Review-queue size (visible, non-quarantined, non-split). */
    long countByNeedsReviewTrueAndSplitFalseAndDedupFalse();

    /** SimpleFIN dedup: has this provider transaction id already been imported? */
    boolean existsBySimplefinId(String simplefinId);

    /** Content hashes of all live (non-quarantined) transactions, for cross-source dedup. */
    @Query("SELECT t.contentHash FROM Transaction t WHERE t.dedup = false")
    List<String> findLiveContentHashes();

    /** Statement hashes of live rows from one source (exact-day dedup within a source). */
    @Query("""
            SELECT t.statementHash FROM Transaction t
            WHERE t.dedup = false AND t.statementHash IS NOT NULL AND t.source = :source
            """)
    List<String> findLiveStatementHashesBySource(@Param("source") SourceType source);

    /** Statement hashes of live rows from OTHER sources (probed ±days for date skew). */
    @Query("""
            SELECT t.statementHash FROM Transaction t
            WHERE t.dedup = false AND t.statementHash IS NOT NULL AND t.source <> :source
            """)
    List<String> findLiveStatementHashesExcludingSource(@Param("source") SourceType source);

    /** Rows still missing the backfilled statement hash (see StatementHashBackfill). */
    List<Transaction> findByStatementHashIsNull();

    /** Uncategorized transactions eligible for a retroactive rule run. */
    List<Transaction> findByCategoryIsNullAndSplitFalseAndDedupFalse();

    /** Merchant-less transactions, for retroactively applying a merchant rule. */
    List<Transaction> findByMerchantIsNullAndSplitFalseAndDedupFalse();

    /** Unreviewed transactions, for retroactively applying an approve-only rule. */
    List<Transaction> findByNeedsReviewTrueAndSplitFalseAndDedupFalse();

    /** Default transaction list: visible rows (no split parents, no quarantined dups), newest first. */
    List<Transaction> findBySplitFalseAndDedupFalseOrderByPostedAtDesc();

    /** Quarantined duplicates for the restore UI, newest first. */
    List<Transaction> findByDedupTrueOrderByPostedAtDesc();

    /** Children of a split parent (for re-split / unsplit). */
    List<Transaction> findBySplitParent(Transaction parent);

    /** Refund legs pointing at a purchase (for detaching before deletion). */
    List<Transaction> findByMatchedWith(Transaction purchase);

    /** Everything one import run produced — quarantined rows and split children included. */
    List<Transaction> findByImportRun(ImportRun run);

    /** The rows an import run produced, as the import detail lists them (split children fold into their parent). */
    List<Transaction> findByImportRunAndSplitParentIsNullOrderByPostedAtDesc(ImportRun run);

    /** All transactions of an account (hash recompute after a merge). */
    List<Transaction> findByAccount(Account account);

    /** Reassign all of a merged source account's transactions to the canonical account. */
    @Modifying
    @Query("UPDATE Transaction t SET t.account = :target WHERE t.account = :source")
    int reassignAccount(@Param("source") Account source, @Param("target") Account target);

    /**
     * Link a discovered merchant. The null check sits in the update itself, so a
     * merchant the user picked in the meantime is never overwritten.
     */
    @Modifying
    @Query("UPDATE Transaction t SET t.merchant = :merchant WHERE t.id IN :ids AND t.merchant IS NULL")
    int linkMerchantWhereMissing(@Param("merchant") Merchant merchant, @Param("ids") List<Long> ids);

    /**
     * Actual spend for a category in a month — mirrors the budget predicate in
     * {@link ca.joaoborges.finance.common.TransactionPredicates#COUNTS_IN_BUDGET}.
     */
    @Query("""
            SELECT COALESCE(SUM(t.amount), 0) FROM Transaction t
            WHERE t.category.id = :categoryId
              AND t.postedAt >= :start AND t.postedAt < :end
              AND t.split = false AND t.dedup = false
              AND t.excludedFromBudget = false AND t.awaitingRefund = false
            """)
    BigDecimal sumForCategoryInMonth(@Param("categoryId") Long categoryId,
                                     @Param("start") Instant start,
                                     @Param("end") Instant end);

    /**
     * Net budget-countable amount per UTC day over a set of categories. The day is
     * taken at UTC inside the query: a plain cast would use the database session's
     * timezone, which follows the JVM's.
     */
    @Query("SELECT new ca.joaoborges.finance.transaction.DailyNet("
            + "CAST(function('timezone', 'UTC', t.postedAt) AS LocalDate), SUM(t.amount)) "
            + "FROM Transaction t WHERE t.category.id IN :categoryIds "
            + "AND t.postedAt >= :start AND t.postedAt < :end AND " + TransactionPredicates.COUNTS_IN_BUDGET
            + " GROUP BY CAST(function('timezone', 'UTC', t.postedAt) AS LocalDate)")
    List<DailyNet> sumByDayForCategories(@Param("categoryIds") List<Long> categoryIds,
                                         @Param("start") Instant start,
                                         @Param("end") Instant end);

    /** Budget-countable outflows no category claims yet, so no budget line shows them. */
    @Query("SELECT new ca.joaoborges.finance.transaction.TransactionTotal(COALESCE(SUM(t.amount), 0), COUNT(t)) "
            + "FROM Transaction t WHERE t.category IS NULL AND t.amount < 0 "
            + "AND t.postedAt >= :start AND t.postedAt < :end AND " + TransactionPredicates.COUNTS_IN_BUDGET)
    TransactionTotal totalUncategorizedOutflow(@Param("start") Instant start, @Param("end") Instant end);

    /**
     * Newest listed transaction, of any kind, per on-budget active account that has
     * budget-countable spending in one of the categories; longest behind first. Both
     * conditions look at the same date range, so one grouped pass over it is enough.
     */
    @Query("SELECT new ca.joaoborges.finance.transaction.LatestTransaction("
            + "account.name, CAST(function('timezone', 'UTC', MAX(t.postedAt)) AS LocalDate)) "
            + "FROM Transaction t JOIN t.account account "
            + "WHERE account.offBudget = false AND account.archived = false "
            + "AND t.postedAt >= :start AND t.postedAt < :end AND " + TransactionPredicates.VISIBLE_IN_LIST
            + " GROUP BY account.id, account.name "
            + "HAVING COUNT(CASE WHEN t.category.id IN :categoryIds AND " + TransactionPredicates.COUNTS_IN_BUDGET
            + " THEN 1 END) > 0 ORDER BY MAX(t.postedAt), account.name")
    List<LatestTransaction> findLatestByAccountSpendingIn(@Param("categoryIds") List<Long> categoryIds,
                                                          @Param("start") Instant start,
                                                          @Param("end") Instant end);

    /**
     * Live (non-split, non-dedup), not-yet-matched transactions in a date window,
     * for the matcher. Chronological so scans process (and reserve) purchases
     * deterministically — earlier refunds claim first.
     */
    @Query("""
            SELECT t FROM Transaction t
            WHERE t.split = false AND t.dedup = false AND t.matchedWith IS NULL
              AND t.postedAt >= :start AND t.postedAt < :end
            ORDER BY t.postedAt ASC, t.id ASC
            """)
    List<Transaction> findMatchCandidates(@Param("start") Instant start, @Param("end") Instant end);

    /**
     * Outflows in a date window that could be a bank charge — split children
     * excluded (the parent is the charged row), split parents kept.
     */
    @Query("""
            SELECT t FROM Transaction t
            WHERE t.splitParent IS NULL AND t.dedup = false AND t.amount < 0
              AND t.postedAt >= :start AND t.postedAt < :end
            ORDER BY t.postedAt ASC, t.id ASC
            """)
    List<Transaction> findOutflowsBetween(@Param("start") Instant start, @Param("end") Instant end);

    /** Total of refunds already matched to a purchase (positive). Supports one-to-many refunds. */
    @Query("""
            SELECT COALESCE(SUM(t.amount), 0) FROM Transaction t
            WHERE t.matchedWith = :purchase AND t.matchType = ca.joaoborges.finance.match.MatchType.REFUND
            """)
    BigDecimal sumRefundedAgainst(@Param("purchase") Transaction purchase);

}
