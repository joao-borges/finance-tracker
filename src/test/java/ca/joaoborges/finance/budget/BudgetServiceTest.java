package ca.joaoborges.finance.budget;

import ca.joaoborges.finance.category.CategoryGroupRepository;
import ca.joaoborges.finance.category.CategoryRepository;
import ca.joaoborges.finance.transaction.TransactionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.YearMonth;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class BudgetServiceTest {

    private static final String PAST_MONTH = "2000-01";

    private final BudgetRepository budgetRepository = mock(BudgetRepository.class);
    private final CategoryRepository categoryRepository = mock(CategoryRepository.class);
    private final BudgetService service = new BudgetService(
            budgetRepository,
            categoryRepository,
            mock(CategoryGroupRepository.class),
            mock(TransactionRepository.class),
            mock(BudgetTemplateEntryRepository.class));

    @Test
    void pastMonthIsRejectedWhenLocked() {
        final ResponseStatusException rejected = assertThrows(ResponseStatusException.class,
                () -> service.setBudgets(PAST_MONTH, List.of(), false, false));

        assertEquals(HttpStatus.BAD_REQUEST, rejected.getStatusCode());
        assertEquals("Past months are read-only", rejected.getReason());
        verifyNoInteractions(budgetRepository);
    }

    @Test
    void pastMonthIsRejectedWhenLockedForClear() {
        assertThrows(ResponseStatusException.class, () -> service.clear(PAST_MONTH, false, false));
        verifyNoInteractions(budgetRepository);
    }

    @Test
    void pastMonthIsAcceptedWhenUnlocked() {
        assertDoesNotThrow(() -> service.setBudgets(PAST_MONTH, List.of(), false, true));
        verify(budgetRepository, atLeastOnce()).findByMonth(PAST_MONTH);
    }

    @Test
    void currentMonthIsEditableWithoutUnlock() {
        final String current = YearMonth.now().toString();

        assertDoesNotThrow(() -> service.setBudgets(current, List.of(), false, false));
    }

    @Test
    void invalidMonthIsRejectedEvenWhenUnlocked() {
        final ResponseStatusException rejected = assertThrows(ResponseStatusException.class,
                () -> service.setBudgets("not-a-month", List.of(), false, true));

        assertEquals("Month must be YYYY-MM", rejected.getReason());
    }

}
