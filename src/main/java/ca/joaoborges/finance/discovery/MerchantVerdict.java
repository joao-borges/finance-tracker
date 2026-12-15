package ca.joaoborges.finance.discovery;

/**
 * What the gate made of an answer. {@code name} and {@code website} (a bare host,
 * the form merchants store) are set only when {@code accepted}.
 */
public record MerchantVerdict(boolean accepted, String name, String website, String reason) {

    static MerchantVerdict accept(final String name, final String website, final String reason) {
        return new MerchantVerdict(true, name, website, reason);
    }

    static MerchantVerdict reject(final String reason) {
        return new MerchantVerdict(false, null, null, reason);
    }

}
