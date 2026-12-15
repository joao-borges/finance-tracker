package ca.joaoborges.finance.discovery;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MerchantGateTest {

    private static MerchantAnswer found(final String name, final String website, final List<String> searched) {
        return new MerchantAnswer(true, name, website, "official site", searched);
    }

    @Test
    void notFoundIsRejectedWithItsReason() {
        final MerchantVerdict verdict = MerchantGate.judge(
                new MerchantAnswer(false, "", "", "several businesses share this name", List.of()));

        assertFalse(verdict.accepted());
        assertEquals("several businesses share this name", verdict.reason());
    }

    @Test
    void notFoundWithoutReasonGetsADefaultReason() {
        final MerchantVerdict verdict = MerchantGate.judge(new MerchantAnswer(false, "", "", null, List.of()));

        assertEquals("not identified", verdict.reason());
    }

    @Test
    void blankNameIsRejected() {
        final MerchantVerdict verdict = MerchantGate.judge(
                found("   ", "https://shop.com", List.of("https://shop.com/")));

        assertFalse(verdict.accepted());
        assertEquals("the reported name is blank or too long", verdict.reason());
    }

    @Test
    void nameOverTheLimitIsRejected() {
        final MerchantVerdict verdict = MerchantGate.judge(
                found("x".repeat(101), "https://shop.com", List.of("https://shop.com/")));

        assertFalse(verdict.accepted());
        assertEquals("the reported name is blank or too long", verdict.reason());
    }

    @Test
    void unusableWebsiteIsRejected() {
        final MerchantVerdict verdict = MerchantGate.judge(
                found("Shop", "not a url", List.of("https://shop.com/")));

        assertFalse(verdict.accepted());
        assertEquals("the reported website is not a usable address", verdict.reason());
    }

    @Test
    void websiteMissingFromSearchResultsIsRejected() {
        final MerchantVerdict verdict = MerchantGate.judge(
                found("Shop", "https://shop.com", List.of("https://other.com/")));

        assertFalse(verdict.accepted());
        assertEquals("the reported website shop.com was not in the search results", verdict.reason());
    }

    @Test
    void subdomainOfASearchedSiteIsAccepted() {
        final MerchantVerdict verdict = MerchantGate.judge(
                found("Shop", "https://shop.example.com", List.of("https://example.com/menu")));

        assertTrue(verdict.accepted());
        assertEquals("shop.example.com", verdict.website());
    }

    @Test
    void parentOfASearchedSubdomainIsAccepted() {
        final MerchantVerdict verdict = MerchantGate.judge(
                found("Shop", "https://example.com", List.of("https://shop.example.com/")));

        assertTrue(verdict.accepted());
    }

    @Test
    void unusableResultUrlsAreIgnoredWhenMatching() {
        final MerchantVerdict accepted = MerchantGate.judge(found("Shop", "https://shop.com",
                List.of("", "not a url", "ftp://shop.com/", "https://shop.com/")));
        final MerchantVerdict rejected = MerchantGate.judge(found("Shop", "https://shop.com",
                List.of("", "ftp://shop.com/")));

        assertTrue(accepted.accepted());
        assertFalse(rejected.accepted());
        assertEquals("the reported website shop.com was not in the search results", rejected.reason());
    }

    @Test
    void storesNameWithSpacesCollapsedAndWebsiteAsBareLowercaseHost() {
        final MerchantVerdict verdict = MerchantGate.judge(found("  Tim   Hortons \n",
                "https://www.TimHortons.ca/menu", List.of("https://timhortons.ca/")));

        assertTrue(verdict.accepted());
        assertEquals("Tim Hortons", verdict.name());
        assertEquals("timhortons.ca", verdict.website());
        assertEquals("official site", verdict.reason());
    }

    @Test
    void pageOnASocialPlatformIsRejectedEvenWhenSearched() {
        final String page = "https://www.facebook.com/some-shop";
        final MerchantVerdict verdict = MerchantGate.judge(found("Some Shop", page, List.of(page)));

        assertFalse(verdict.accepted());
        assertEquals("the reported website is a page on facebook.com, not the merchant's own site",
                verdict.reason());
    }

    @Test
    void pageOnAPlatformSubdomainIsRejected() {
        final String page = "https://m.yelp.com/biz/some-shop";
        final MerchantVerdict verdict = MerchantGate.judge(found("Some Shop", page, List.of(page)));

        assertFalse(verdict.accepted());
        assertEquals("the reported website is a page on m.yelp.com, not the merchant's own site",
                verdict.reason());
    }

    @Test
    void bareFrontPageOfAPlatformIsAccepted() {
        final MerchantVerdict facebook = MerchantGate.judge(
                found("Some Shop", "https://facebook.com/", List.of("https://facebook.com/")));
        final MerchantVerdict google = MerchantGate.judge(
                found("Google", "https://google.com/", List.of("https://google.com/")));

        assertTrue(facebook.accepted());
        assertEquals("facebook.com", facebook.website());
        assertTrue(google.accepted());
    }
}
