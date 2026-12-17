package ca.joaoborges.finance.transaction;

import java.time.LocalDate;

/** The UTC day of an account's newest listed transaction. */
public record LatestTransaction(String accountName, LocalDate date) {
}
