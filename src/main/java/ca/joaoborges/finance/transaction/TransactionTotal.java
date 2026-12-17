package ca.joaoborges.finance.transaction;

import java.math.BigDecimal;

/** Signed sum and row count of a set of transactions. */
public record TransactionTotal(BigDecimal amount, long count) {
}
