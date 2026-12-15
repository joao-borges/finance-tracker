package ca.joaoborges.finance.discovery;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class StatementDescriptorTest {

    @Test
    void descriptionIsPreferredOverName() {
        final StatementDescriptor descriptor = StatementDescriptor.of("TIM HORTONS  4521", "Tim Hortons");

        assertEquals("TIM HORTONS 4521", descriptor.text());
        assertEquals("Tim Hortons", descriptor.payee());
    }

    @Test
    void nameIsUsedAsTextWhenThereIsNoDescription() {
        final StatementDescriptor descriptor = StatementDescriptor.of(null, "Tim Hortons");

        assertEquals("Tim Hortons", descriptor.text());
    }

    @Test
    void payeeIsNullWhenItEqualsTheTextIgnoringCaseAndSpacing() {
        final StatementDescriptor descriptor = StatementDescriptor.of("Tim   Hortons", "tim hortons");

        assertNull(descriptor.payee());
    }

    @Test
    void keyLowercasesCollapsesSpacesAndDropsLongDigitRunsButKeepsShortOnes() {
        final StatementDescriptor descriptor = StatementDescriptor.of("POS   12  SHOP 4521", null);

        assertEquals("pos 12 shop", descriptor.key());
    }

    @Test
    void digitsOnlyTextGivesBlankKey() {
        final StatementDescriptor descriptor = StatementDescriptor.of("12345", null);

        assertEquals("", descriptor.key());
    }

    @Test
    void keyIsTruncatedAt512Characters() {
        final StatementDescriptor descriptor = StatementDescriptor.of("a".repeat(600), null);

        assertEquals(512, descriptor.key().length());
    }
}
