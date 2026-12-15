package ca.joaoborges.finance.discovery;

/** What a merchant lookup concluded. A failed call has no outcome and is not stored. */
public enum LookupOutcome {
    IDENTIFIED,
    NOT_FOUND
}
