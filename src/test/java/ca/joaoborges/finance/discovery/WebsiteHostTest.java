package ca.joaoborges.finance.discovery;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WebsiteHostTest {

    @Test
    void reducesUrlToLowercaseHostWithoutSchemeWwwPathPortOrTrailingDot() {
        assertEquals(Optional.of("example.com"), WebsiteHost.of("https://www.Example.COM:8443/menu?x=1"));
        assertEquals(Optional.of("example.com"), WebsiteHost.of("http://example.com."));
        assertEquals(Optional.of("example.com"), WebsiteHost.of("  example.com/menu  "));
    }

    @Test
    void keepsSubdomainsOtherThanWww() {
        assertEquals(Optional.of("shop.example.ca"), WebsiteHost.of("https://shop.example.ca"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "com", "co.uk", "192.168.0.1", "localhost", "ftp://example.com",
            "javascript:alert(1)", "https://user:pw@example.com"})
    void unusableValuesGiveNoHost(final String value) {
        assertEquals(Optional.empty(), WebsiteHost.of(value));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void blankValuesGiveNoHost(final String value) {
        assertEquals(Optional.empty(), WebsiteHost.of(value));
    }

    @Test
    void sameSiteAcceptsEqualParentAndSubdomain() {
        assertTrue(WebsiteHost.sameSite("foo.com", "foo.com"));
        assertTrue(WebsiteHost.sameSite("shop.foo.com", "foo.com"));
        assertTrue(WebsiteHost.sameSite("foo.com", "shop.foo.com"));
    }

    @Test
    void sameSiteRejectsSuffixThatIsNotASubdomain() {
        assertFalse(WebsiteHost.sameSite("evilfoo.com", "foo.com"));
        assertFalse(WebsiteHost.sameSite("foo.com", "evilfoo.com"));
    }

    @Test
    void hasPathIsTrueOnlyBeyondTheBareRoot() {
        assertTrue(WebsiteHost.hasPath("https://www.facebook.com/some-shop"));
        assertTrue(WebsiteHost.hasPath("https://x.com/a?b"));
        assertFalse(WebsiteHost.hasPath("https://facebook.com/"));
        assertFalse(WebsiteHost.hasPath("https://facebook.com"));
        assertFalse(WebsiteHost.hasPath("facebook.com"));
        assertFalse(WebsiteHost.hasPath("https://google.com/?q=x"));
        assertFalse(WebsiteHost.hasPath("https://shop.com?x=1"));
    }
}
