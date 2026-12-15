package ca.joaoborges.finance.discovery;

import org.apache.hc.client5.http.psl.PublicSuffixMatcher;
import org.apache.hc.client5.http.psl.PublicSuffixMatcherLoader;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/** Reduces a website or page URL to a comparable host, and compares two of them. */
public final class WebsiteHost {

    private static final Pattern SCHEME = Pattern.compile("^https?://", Pattern.CASE_INSENSITIVE);
    private static final Pattern AFTER_AUTHORITY = Pattern.compile("[/?#].*$", Pattern.DOTALL);
    private static final Pattern HOST_PART = Pattern.compile("^[^/?#]*");
    private static final Pattern QUERY_AND_FRAGMENT = Pattern.compile("[?#].*$", Pattern.DOTALL);
    private static final Pattern IPV4 = Pattern.compile("[0-9.]+");
    private static final PublicSuffixMatcher PUBLIC_SUFFIXES = PublicSuffixMatcherLoader.getDefault();

    /**
     * The lowercase host without {@code www.}, or empty when the value is not an
     * http(s) URL or bare host under a registrable domain. That excludes public
     * suffixes ("com", "co.uk"), IP addresses and single labels.
     */
    public static Optional<String> of(final String website) {
        if (!StringUtils.hasText(website)) {
            return Optional.empty();
        }
        final String withoutScheme = SCHEME.matcher(website.trim()).replaceFirst("");
        final String authority = AFTER_AUTHORITY.matcher(withoutScheme).replaceFirst("");
        try {
            final URI uri = new URI("https://" + authority);
            if (uri.getHost() == null || uri.getUserInfo() != null) {
                return Optional.empty();
            }
            final String host = trimmed(uri.getHost().toLowerCase(Locale.ROOT));
            return hasRegistrableDomain(host) ? Optional.of(host) : Optional.empty();
        } catch (final URISyntaxException ignored) {
            return Optional.empty();
        }
    }

    /**
     * True when the URL has a path beyond the bare {@code /} root. A query or
     * fragment on its own doesn't count, and neither does a bare host.
     */
    public static boolean hasPath(final String website) {
        final String withoutScheme = SCHEME.matcher(website.trim()).replaceFirst("");
        final String afterHost = HOST_PART.matcher(withoutScheme).replaceFirst("");
        final String path = QUERY_AND_FRAGMENT.matcher(afterHost).replaceFirst("");
        return !path.isEmpty() && !path.equals("/");
    }

    /** Same host, or one is a subdomain of the other. Both must come from {@link #of}. */
    public static boolean sameSite(final String host, final String otherHost) {
        return host.equals(otherHost) || host.endsWith("." + otherHost) || otherHost.endsWith("." + host);
    }

    private static String trimmed(final String host) {
        final String withoutRootDot = host.endsWith(".") ? host.substring(0, host.length() - 1) : host;
        return withoutRootDot.startsWith("www.") ? withoutRootDot.substring(4) : withoutRootDot;
    }

    private static boolean hasRegistrableDomain(final String host) {
        if (IPV4.matcher(host).matches()) {
            return false;
        }
        final String domain = PUBLIC_SUFFIXES.getDomainRoot(host);
        return domain != null && domain.contains(".");
    }

    private WebsiteHost() {
    }

}
