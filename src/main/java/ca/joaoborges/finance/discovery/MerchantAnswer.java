package ca.joaoborges.finance.discovery;

import java.util.List;

/**
 * Claude's answer to one lookup, before {@link MerchantGate} decides whether to
 * believe it.
 *
 * @param searchedUrls every page the web searches of this lookup returned
 */
public record MerchantAnswer(boolean found, String name, String website, String reason, List<String> searchedUrls) {
}
