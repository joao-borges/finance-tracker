package ca.joaoborges.finance.discovery;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MerchantlessDescriptorsTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "E-TFR", "EMAIL TRFS", "INTERAC E-TRANSFER", "PAYMENT - THANK YOU", "BILL PAYMENT",
            "PAYROLL DEPOSIT", "MOBILE DEPOSIT", "INTEREST CHARGE", "MONTHLY FEE", "ATM WITHDRAWAL",
            "CHEQUE 1234", "VIREMENT"})
    void skipsPersonToPersonBankInternalAndCashText(final String text) {
        assertTrue(MerchantlessDescriptors.matches(StatementDescriptor.of(text, null)));
    }

    @Test
    void skipsWhenOnlyThePayeeMatches() {
        final StatementDescriptor descriptor = StatementDescriptor.of("PURCHASE 4321", "Payment received");

        assertTrue(MerchantlessDescriptors.matches(descriptor));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "INTERAC PURCHASE - FOO", "PINTEREST", "LIQUOR DEPOT", "TRANSFER STATION",
            "POS WITHDRAWAL STARBUCKS", "ATMOSPHERE", "CHECKERS"})
    void keepsTextThatNamesAMerchant(final String text) {
        assertFalse(MerchantlessDescriptors.matches(StatementDescriptor.of(text, null)));
    }
}
