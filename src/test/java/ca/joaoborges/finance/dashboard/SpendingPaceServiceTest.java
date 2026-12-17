package ca.joaoborges.finance.dashboard;

import ca.joaoborges.finance.budget.Budget;
import ca.joaoborges.finance.budget.BudgetRepository;
import ca.joaoborges.finance.category.Category;
import ca.joaoborges.finance.category.CategoryRepository;
import ca.joaoborges.finance.transaction.DailyNet;
import ca.joaoborges.finance.transaction.LatestTransaction;
import ca.joaoborges.finance.transaction.TransactionRepository;
import ca.joaoborges.finance.transaction.TransactionTotal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SpendingPaceServiceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 16);
    private static final Instant START = Instant.parse("2026-12-01T00:00:00Z");
    private static final Instant END = Instant.parse("2027-01-01T00:00:00Z");
    private static final Instant TOMORROW = Instant.parse("2026-12-17T00:00:00Z");

    private final CategoryRepository categoryRepository = mock(CategoryRepository.class);
    private final BudgetRepository budgetRepository = mock(BudgetRepository.class);
    private final TransactionRepository transactionRepository = mock(TransactionRepository.class);
    private final SpendingPaceService service =
            new SpendingPaceService(categoryRepository, budgetRepository, transactionRepository);

    @BeforeEach
    void noUncategorizedSpending() {
        when(transactionRepository.totalUncategorizedOutflow(START, END))
                .thenReturn(new TransactionTotal(BigDecimal.ZERO, 0));
    }

    @Test
    void plannedCountsOnlyTrackedCategoriesOfThisMonth() {
        final Category groceries = Category.builder().id(1L).name("Groceries").trackPace(true).build();
        final Category hidden = Category.builder().id(2L).name("Fun").trackPace(true).hidden(true).build();
        final Category thisMonthOnly = Category.builder().id(3L).name("Gift").trackPace(true).oneTimeMonth("2026-12").build();
        final Category otherMonthOnly = Category.builder().id(4L).name("Trip").trackPace(true).oneTimeMonth("2026-11").build();
        final Category rent = Category.builder().id(5L).name("Rent").build();
        when(categoryRepository.findByTrackPaceTrueAndIncomeFalseAndArchivedFalse())
                .thenReturn(List.of(groceries, hidden, thisMonthOnly, otherMonthOnly));
        when(budgetRepository.findByMonth("2026-12")).thenReturn(List.of(
                budget(groceries, "800"), budget(hidden, "200"), budget(thisMonthOnly, "50"),
                budget(otherMonthOnly, "999"), budget(rent, "2000")));
        when(transactionRepository.sumByDayForCategories(List.of(1L, 2L, 3L), START, END))
                .thenReturn(List.of(new DailyNet(LocalDate.of(2026, 12, 2), new BigDecimal("-75"))));
        when(transactionRepository.totalUncategorizedOutflow(START, END))
                .thenReturn(new TransactionTotal(new BigDecimal("-42.50"), 3));
        final List<LatestTransaction> latest = List.of(
                new LatestTransaction("Card", LocalDate.of(2026, 12, 12)),
                new LatestTransaction("Checking", LocalDate.of(2026, 12, 15)));
        when(transactionRepository.findLatestByAccountSpendingIn(List.of(1L, 2L, 3L), START, TOMORROW)).thenReturn(latest);

        final SpendingPace pace = service.forDay(TODAY);

        assertEquals(3, pace.trackedCategories());
        assertEquals(new BigDecimal("1050"), pace.planned());
        assertEquals(new BigDecimal("75"), pace.actual());
        assertEquals(new BigDecimal("42.50"), pace.uncategorizedAmount());
        assertEquals(3, pace.uncategorizedCount());
        assertEquals(latest, pace.latestTransactions());
    }

    @Test
    void noTrackedCategoriesSkipsTheSpendingQueries() {
        when(categoryRepository.findByTrackPaceTrueAndIncomeFalseAndArchivedFalse()).thenReturn(List.of());

        final SpendingPace pace = service.forDay(TODAY);

        assertEquals(0, pace.trackedCategories());
        assertEquals(BigDecimal.ZERO, pace.planned());
        assertEquals(BigDecimal.ZERO, pace.actual());
        assertEquals(List.of(), pace.latestTransactions());
        verify(transactionRepository, never()).sumByDayForCategories(any(), any(), any());
        verify(transactionRepository, never()).findLatestByAccountSpendingIn(any(), any(), any());
    }

    @Test
    void latestTransactionsStopAtTheMonthEndOnTheLastDay() {
        final Category groceries = Category.builder().id(1L).name("Groceries").trackPace(true).build();
        when(categoryRepository.findByTrackPaceTrueAndIncomeFalseAndArchivedFalse()).thenReturn(List.of(groceries));

        service.forDay(LocalDate.of(2026, 12, 31));

        verify(transactionRepository).findLatestByAccountSpendingIn(List.of(1L), START, END);
    }

    private static Budget budget(final Category category, final String planned) {
        return Budget.builder().month("2026-12").category(category).plannedAmount(new BigDecimal(planned)).build();
    }

}
