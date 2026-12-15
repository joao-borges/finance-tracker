package ca.joaoborges.finance.discovery;

import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Optional;

/**
 * Decides whether an answer is safe to act on without a person looking at it. A
 * wrong link is worse than none, so the reported website has to be one the web
 * searches really returned, not one the model remembered or made up.
 */
public final class MerchantGate {

    static final int MAX_NAME_LENGTH = 100;

    /**
     * Social and directory sites. A page on one of them is not the merchant's own
     * site, though their bare front pages can be.
     */
    private static final List<String> PLATFORM_HOSTS = List.of(
            "facebook.com", "instagram.com", "tiktok.com", "x.com", "twitter.com", "linkedin.com",
            "youtube.com", "linktr.ee", "yelp.com", "yelp.ca", "yellowpages.ca", "yellowpages.com",
            "tripadvisor.com", "tripadvisor.ca", "foursquare.com", "google.com");

    public static MerchantVerdict judge(final MerchantAnswer answer) {
        if (!answer.found()) {
            return MerchantVerdict.reject(StringUtils.hasText(answer.reason()) ? answer.reason() : "not identified");
        }
        final String name = answer.name() == null ? "" : answer.name().replaceAll("\\s+", " ").trim();
        if (name.isEmpty() || name.length() > MAX_NAME_LENGTH) {
            return MerchantVerdict.reject("the reported name is blank or too long");
        }
        final Optional<String> website = WebsiteHost.of(answer.website());
        if (website.isEmpty()) {
            return MerchantVerdict.reject("the reported website is not a usable address");
        }
        if (WebsiteHost.hasPath(answer.website()) && onPlatform(website.get())) {
            return MerchantVerdict.reject("the reported website is a page on " + website.get()
                    + ", not the merchant's own site");
        }
        final boolean seenInSearch = answer.searchedUrls().stream()
                .map(WebsiteHost::of)
                .flatMap(Optional::stream)
                .anyMatch(host -> WebsiteHost.sameSite(website.get(), host));
        if (!seenInSearch) {
            return MerchantVerdict.reject("the reported website " + website.get() + " was not in the search results");
        }
        return MerchantVerdict.accept(name, website.get(), answer.reason());
    }

    private static boolean onPlatform(final String host) {
        return PLATFORM_HOSTS.stream().anyMatch(platform -> WebsiteHost.sameSite(host, platform));
    }

    private MerchantGate() {
    }

}
