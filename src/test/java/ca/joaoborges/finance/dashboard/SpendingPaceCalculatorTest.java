package ca.joaoborges.finance.dashboard;

import ca.joaoborges.finance.transaction.DailyNet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpendingPaceCalculatorTest {

    private static final BigDecimal PLANNED = new BigDecimal("3100");

    @Test
    void firstDayExpectsOneDayOfBudgetAndHasOnePoint() {
        final SpendingPace pace = SpendingPaceCalculator.calculate(
                LocalDate.of(2026, 12, 1), PLANNED, List.of(net("2026-12-01", "-40")));

        assertEquals("2026-12", pace.month());
        assertEquals(1, pace.today());
        assertMoney("100", pace.expected());
        assertMoney("40", pace.actual());
        assertMoney("-60", pace.difference());
        assertEquals(1, pace.cumulativeActual().size());
        // 3,060 over all 31 days, today included; rounded down from 98.709.
        assertMoney("98.70", pace.leftPerDay());
    }

    @Test
    void lastDayExpectsTheWholeBudgetAndLeavesTheRestForToday() {
        final SpendingPace pace = SpendingPaceCalculator.calculate(
                LocalDate.of(2026, 12, 31), PLANNED, List.of(net("2026-12-10", "-3000")));

        assertMoney("3100", pace.expected());
        assertMoney("100", pace.leftPerDay());
        assertEquals(31, pace.cumulativeActual().size());
    }

    @ParameterizedTest
    @CsvSource({
            "2026-02-14, 28, 1550.00",
            "2028-02-14, 29, 1496.55",
            "2026-11-14, 30, 1446.67",
            "2026-12-14, 31, 1400.00"})
    void expectedFollowsTheMonthLength(final LocalDate today, final int daysInMonth, final String expected) {
        final SpendingPace pace = SpendingPaceCalculator.calculate(today, PLANNED, List.of());

        assertEquals(daysInMonth, pace.daysInMonth());
        assertMoney(expected, pace.expected());
    }

    @Test
    void refundLowersTheLineOnItsOwnDay() {
        final SpendingPace pace = SpendingPaceCalculator.calculate(LocalDate.of(2026, 12, 4), PLANNED,
                List.of(net("2026-12-03", "50"), net("2026-12-01", "-200")));

        assertSeries(List.of("200", "200", "150", "150"), pace.cumulativeActual());
        assertMoney("150", pace.actual());
    }

    @Test
    void refundsBeyondSpendingGoNegative() {
        final SpendingPace pace = SpendingPaceCalculator.calculate(LocalDate.of(2026, 12, 2), PLANNED,
                List.of(net("2026-12-01", "30")));

        assertMoney("-30", pace.actual());
        assertMoney("-230", pace.difference());
    }

    @Test
    void overBudgetLeavesNothingPerDay() {
        final SpendingPace pace = SpendingPaceCalculator.calculate(LocalDate.of(2026, 12, 20), PLANNED,
                List.of(net("2026-12-05", "-3400.50")));

        assertMoney("1400.50", pace.difference());
        assertMoney("0", pace.leftPerDay());
    }

    @Test
    void zeroPlannedStillReportsSpending() {
        final SpendingPace pace = SpendingPaceCalculator.calculate(LocalDate.of(2026, 12, 10), BigDecimal.ZERO,
                List.of(net("2026-12-05", "-25")));

        assertMoney("0", pace.expected());
        assertMoney("25", pace.difference());
        assertMoney("0", pace.leftPerDay());
    }

    @Test
    void postDatedSpendingLandsOnTodaySoTheTotalStaysComplete() {
        final SpendingPace pace = SpendingPaceCalculator.calculate(LocalDate.of(2026, 12, 3), PLANNED,
                List.of(net("2026-12-01", "-10"), net("2026-12-03", "-5"), net("2026-12-28", "-100")));

        assertSeries(List.of("10", "10", "115"), pace.cumulativeActual());
        assertMoney("115", pace.actual());
    }

    @Test
    void noSpendingIsAFlatZeroLine() {
        final SpendingPace pace = SpendingPaceCalculator.calculate(LocalDate.of(2026, 12, 3), PLANNED, List.of());

        assertSeries(List.of("0", "0", "0"), pace.cumulativeActual());
    }

    private static DailyNet net(final String day, final String amount) {
        return new DailyNet(LocalDate.parse(day), new BigDecimal(amount));
    }

    private static void assertSeries(final List<String> expected, final List<BigDecimal> actual) {
        assertEquals(expected.size(), actual.size());
        for (int index = 0; index < expected.size(); index++) {
            assertMoney(expected.get(index), actual.get(index));
        }
    }

    private static void assertMoney(final String expected, final BigDecimal actual) {
        assertTrue(new BigDecimal(expected).compareTo(actual) == 0, () -> "expected " + expected + " but was " + actual);
    }

}
