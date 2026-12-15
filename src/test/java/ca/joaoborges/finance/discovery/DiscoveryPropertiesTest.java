package ca.joaoborges.finance.discovery;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DiscoveryPropertiesTest {

    @Test
    void blankValuesFallBackToDefaultsAndLeaveFeatureOff() {
        final DiscoveryProperties properties = new DiscoveryProperties("  ", "  ", null, " ");

        assertFalse(properties.enabled());
        assertEquals(DiscoveryProperties.DEFAULT_MODEL, properties.model());
        assertEquals(DiscoveryProperties.DEFAULT_MAX_LOOKUPS, properties.maxLookupsPerRun());
        assertEquals(DiscoveryProperties.DEFAULT_API_URL, properties.apiUrl());
    }

    @Test
    void nullValuesFallBackToDefaults() {
        final DiscoveryProperties properties = new DiscoveryProperties(null, null, null, null);

        assertEquals("", properties.apiKey());
        assertEquals(DiscoveryProperties.DEFAULT_MODEL, properties.model());
        assertEquals(100, properties.maxLookupsPerRun());
        assertEquals(DiscoveryProperties.DEFAULT_API_URL, properties.apiUrl());
    }

    @Test
    void keyTurnsTheFeatureOnAndIsTrimmed() {
        final DiscoveryProperties properties = new DiscoveryProperties(" sk-test ", null, 5, null);

        assertTrue(properties.enabled());
        assertEquals("sk-test", properties.apiKey());
    }

    @Test
    void toStringLeavesOutTheKey() {
        final String text = new DiscoveryProperties("sk-secret-123", null, 5, null).toString();

        assertTrue(text.contains("enabled=true"));
        assertFalse(text.contains("sk-secret-123"));
    }
}
