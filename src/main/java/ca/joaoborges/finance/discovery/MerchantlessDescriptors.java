package ca.joaoborges.finance.discovery;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Recognizes statement text that has no merchant behind it: person-to-person and
 * bank-internal movements. They are kept from ever leaving the app, since they can
 * carry people's names.
 *
 * <p>Whole words and phrases only, so "INTERAC PURCHASE - FOO", "PINTEREST" or
 * "LIQUOR DEPOT" still count as merchants.
 */
public final class MerchantlessDescriptors {

    private static final List<Pattern> PHRASES = List.of(
            // E-transfers and transfers; a "transfer station" is a waste depot.
            phrase("\\b(e-? ?)?(transfers?|tfrs?|trfs?|trsf|xfers?)\\b(?! (station|stn)\\b)"),
            phrase("\\bauto-?deposit\\b"),
            phrase("\\b(zelle|venmo|virement)\\b"),
            // Bill, card and loan payments.
            phrase("^payments?$"),
            phrase("^payment (received|thank you|from|to)\\b"),
            phrase("\\bpayment ?- ?thank you\\b"),
            phrase("\\bpayment received\\b"),
            phrase("\\bbill (payment|pymt|pay)\\b"),
            phrase("\\b(credit card|visa|mastercard|amex|loan|mortgage|line of credit) (payment|pymt)\\b"),
            phrase("\\b(online|online banking|internet banking|telephone banking) (payment|pymt)\\b"),
            phrase("\\bpaiement (merci|recu|reçu|de facture)\\b"),
            // Money coming in.
            phrase("\\b(payroll|salary)\\b"),
            phrase("^deposit\\b"),
            phrase("\\bdeposit$"),
            phrase("\\b(direct|mobile|cheque|cash|branch|atm|abm) deposit\\b"),
            // Interest and bank fees.
            phrase("^interest\\b"),
            phrase("\\binterest (charges?|paid|earned|payment|credit|adjustment)\\b"),
            phrase("\\b(purchase|cash advance|deposit|credit|overdraft|loan|savings) interest\\b"),
            phrase("^((monthly|annual|service|account|plan|transaction|bank|other|late|administration) )+(fees?|charges?)\\b"),
            phrase("\\b(overdraft|nsf|atm|abm|network|maintenance|overlimit|cash advance|late payment|"
                    + "foreign (currency|transaction)) (fees?|charges?)\\b"),
            // Cash and cheques; a "POS withdrawal" is a purchase.
            phrase("\\b(?<!\\bpos )withdrawal\\b"),
            phrase("\\b(atm|abm) (w/d|wd)\\b"),
            phrase("\\bptb (w/d|wd)\\b"),
            phrase("\\bcash advance\\b"),
            phrase("^(atm|abm)\\b"),
            phrase("\\b(cheque|chq)\\b"),
            phrase("^check( ?#? ?\\d+)?$"));

    public static boolean matches(final StatementDescriptor descriptor) {
        return matches(descriptor.text()) || matches(descriptor.payee());
    }

    static boolean matches(final String text) {
        return text != null && PHRASES.stream().anyMatch(phrase -> phrase.matcher(text).find());
    }

    private static Pattern phrase(final String regex) {
        return Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS);
    }

    private MerchantlessDescriptors() {
    }

}
