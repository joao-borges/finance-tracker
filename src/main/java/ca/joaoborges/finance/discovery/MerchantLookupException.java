package ca.joaoborges.finance.discovery;

import lombok.Getter;

/** A lookup that produced no answer. Nothing is remembered, so the descriptor is tried again next time. */
@Getter
public class MerchantLookupException extends RuntimeException {

    /** True when every other lookup would fail the same way, so the run should end. */
    private final boolean stopsRun;

    public MerchantLookupException(final String message, final boolean stopsRun) {
        super(message);
        this.stopsRun = stopsRun;
    }

    public MerchantLookupException(final String message, final boolean stopsRun, final Throwable cause) {
        super(message, cause);
        this.stopsRun = stopsRun;
    }

}
