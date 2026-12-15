package ca.joaoborges.finance.discovery;

import ca.joaoborges.finance.transaction.Transaction;
import org.springframework.util.StringUtils;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * What a transaction's statement says about its merchant — the only transaction
 * data a lookup ever sends out.
 *
 * @param text  the raw statement text
 * @param payee the source's own payee name, null when it adds nothing to {@code text}
 */
public record StatementDescriptor(String text, String payee) {

    static final int MAX_KEY_LENGTH = 512;

    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    /** Store, terminal and reference numbers change from one charge to the next. */
    private static final Pattern LONG_DIGIT_RUN = Pattern.compile("\\d{3,}");

    public static StatementDescriptor of(final Transaction transaction) {
        return of(transaction.getDescription(), transaction.getMerchantName());
    }

    public static StatementDescriptor of(final String description, final String merchantName) {
        final String payee = collapse(merchantName);
        final String text = StringUtils.hasText(description) ? collapse(description) : payee;
        return new StatementDescriptor(text, payee.isEmpty() || payee.equalsIgnoreCase(text) ? null : payee);
    }

    /**
     * Key under which the answer is remembered: lowercase, single-spaced, without
     * digit runs of 3 or more. Blank when the text has nothing to look up.
     */
    public String key() {
        final String withoutNumbers = LONG_DIGIT_RUN.matcher(text.toLowerCase(Locale.ROOT)).replaceAll("");
        final String key = collapse(withoutNumbers);
        return key.length() <= MAX_KEY_LENGTH ? key : key.substring(0, MAX_KEY_LENGTH);
    }

    private static String collapse(final String value) {
        return value == null ? "" : WHITESPACE.matcher(value).replaceAll(" ").trim();
    }

}
