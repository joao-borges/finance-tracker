package ca.joaoborges.finance.dashboard;

import ca.joaoborges.finance.transaction.DailyNet;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;

/** The spending pace arithmetic, free of any data access. */
public final class SpendingPaceCalculator {

    private static final int MONEY_SCALE = 2;

    /**
     * Fill in the date and money figures for the month {@code today} falls in.
     *
     * <p>Spending posted after {@code today} (a post-dated entry, or a bank row
     * already on tomorrow's UTC date) counts on today's point, so {@code actual}
     * always equals the budget page's month total.
     *
     * @param spending signed daily sums of that month (negative = outflow), in any order
     */
    public static SpendingPace calculate(final LocalDate today, final BigDecimal planned, final List<DailyNet> spending) {
        final int daysInMonth = today.lengthOfMonth();
        final int day = today.getDayOfMonth();
        final List<BigDecimal> cumulative = cumulative(day, spending);
        final BigDecimal actual = cumulative.getLast();
        final BigDecimal expected = planned.multiply(BigDecimal.valueOf(day))
                .divide(BigDecimal.valueOf(daysInMonth), MONEY_SCALE, RoundingMode.HALF_UP);
        // Rounded down: spending exactly this much every day never ends over budget.
        final BigDecimal leftPerDay = planned.subtract(actual)
                .max(BigDecimal.ZERO)
                .divide(BigDecimal.valueOf(daysInMonth - day + 1L), MONEY_SCALE, RoundingMode.DOWN);

        return SpendingPace.builder()
                .month(YearMonth.from(today).toString())
                .daysInMonth(daysInMonth)
                .today(day)
                .planned(planned)
                .actual(actual)
                .expected(expected)
                .difference(actual.subtract(expected))
                .leftPerDay(leftPerDay)
                .cumulativeActual(cumulative)
                .build();
    }

    private static List<BigDecimal> cumulative(final int today, final List<DailyNet> spending) {
        final BigDecimal[] spentByDay = new BigDecimal[today];
        for (final DailyNet net : spending) {
            final int index = Math.min(net.day().getDayOfMonth(), today) - 1;
            final BigDecimal spent = net.amount().negate();
            spentByDay[index] = spentByDay[index] == null ? spent : spentByDay[index].add(spent);
        }
        final List<BigDecimal> cumulative = new ArrayList<>(today);
        BigDecimal total = BigDecimal.ZERO;
        for (final BigDecimal spent : spentByDay) {
            if (spent != null) {
                total = total.add(spent);
            }
            cumulative.add(total);
        }
        return List.copyOf(cumulative);
    }

    private SpendingPaceCalculator() {
    }

}
