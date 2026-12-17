package ca.joaoborges.finance.dashboard;

import ca.joaoborges.finance.transaction.LatestTransaction;
import lombok.Builder;

import java.math.BigDecimal;
import java.util.List;

/**
 * Current-month spending of the tracked categories against a straight-line pace.
 * Spend reads positive everywhere; {@code difference} is actual minus expected, so
 * positive means over pace. {@code cumulativeActual} has one value per day, from
 * day 1 up to {@code today}. {@code latestTransactions} covers the accounts the tracked
 * spending comes from, the one furthest behind first.
 */
@Builder(toBuilder = true)
public record SpendingPace(
        String month,
        int daysInMonth,
        int today,
        int trackedCategories,
        BigDecimal planned,
        BigDecimal actual,
        BigDecimal expected,
        BigDecimal difference,
        BigDecimal leftPerDay,
        List<BigDecimal> cumulativeActual,
        List<LatestTransaction> latestTransactions,
        BigDecimal uncategorizedAmount,
        long uncategorizedCount) {
}
