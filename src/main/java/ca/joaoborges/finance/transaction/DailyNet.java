package ca.joaoborges.finance.transaction;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Signed sum of one UTC day's transactions (negative = net outflow). */
public record DailyNet(LocalDate day, BigDecimal amount) {
}
