package ca.joaoborges.finance.dashboard;

import ca.joaoborges.finance.budget.Budget;
import ca.joaoborges.finance.budget.BudgetRepository;
import ca.joaoborges.finance.category.Category;
import ca.joaoborges.finance.category.CategoryRepository;
import ca.joaoborges.finance.transaction.DailyNet;
import ca.joaoborges.finance.transaction.LatestTransaction;
import ca.joaoborges.finance.transaction.TransactionRepository;
import ca.joaoborges.finance.transaction.TransactionTotal;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

/**
 * Expected-versus-actual spending for the current month over the categories
 * flagged {@code trackPace}. See "Spending pace" in {@code DESIGN.md}.
 */
@Service
@RequiredArgsConstructor
public class SpendingPaceService {

    /** Decides which day "today" is; posted days and month boundaries stay UTC, as in the budget. */
    private static final ZoneId HOME_ZONE = ZoneId.of("America/Vancouver");

    private final CategoryRepository categoryRepository;
    private final BudgetRepository budgetRepository;
    private final TransactionRepository transactionRepository;

    @Transactional(readOnly = true)
    public SpendingPace currentMonth() {
        return forDay(LocalDate.now(HOME_ZONE));
    }

    @Transactional(readOnly = true)
    public SpendingPace forDay(final LocalDate today) {
        final YearMonth yearMonth = YearMonth.from(today);
        final String month = yearMonth.toString();
        final Instant start = yearMonth.atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        final Instant end = yearMonth.plusMonths(1).atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant();

        final List<Long> trackedIds = categoryRepository.findByTrackPaceTrueAndIncomeFalseAndArchivedFalse().stream()
                .filter(category -> category.getOneTimeMonth() == null || category.getOneTimeMonth().equals(month))
                .map(Category::getId)
                .toList();
        final BigDecimal planned = budgetRepository.findByMonth(month).stream()
                .filter(budget -> trackedIds.contains(budget.getCategory().getId()))
                .map(Budget::getPlannedAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        final List<DailyNet> spending = trackedIds.isEmpty()
                ? List.of()
                : transactionRepository.sumByDayForCategories(trackedIds, start, end);
        // Cut off after today: a future-dated row says nothing about how current an account is.
        final Instant tomorrow = today.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        final List<LatestTransaction> latestTransactions = trackedIds.isEmpty()
                ? List.of()
                : transactionRepository.findLatestByAccountSpendingIn(trackedIds, start, tomorrow);
        final TransactionTotal uncategorized = transactionRepository.totalUncategorizedOutflow(start, end);

        return SpendingPaceCalculator.calculate(today, planned, spending).toBuilder()
                .trackedCategories(trackedIds.size())
                .latestTransactions(latestTransactions)
                .uncategorizedAmount(uncategorized.amount().negate())
                .uncategorizedCount(uncategorized.count())
                .build();
    }

}
