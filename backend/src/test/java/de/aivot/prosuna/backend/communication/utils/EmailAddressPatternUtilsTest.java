package de.aivot.prosuna.backend.communication.utils;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EmailAddressPatternUtilsTest {
    @ParameterizedTest
    @CsvSource(quoteCharacter = '`', value = {
            "max@partner.de, max@partner.de, true",
            "max@partner.de, max@Partner.DE, true",
            "max@partner.de, MAX@partner.de, false",
            "Max@partner.de, max@partner.de, false",
            "max@partner.de, maxi@partner.de, false",
            "max@partner.de, max@partner.de.evil.com, false",
            "*@partner.de, a@partner.de, true",
            "*@Partner.de, A@PARTNER.DE, true",
            "*@partner.de, a@evilpartner.de, false",
            "*@partner.de, a@partner.de.evil.com, false",
            "*@partner.de, a@sub.partner.de, false",
            "*@partner.de, `\"a@partner.de\"@evil.com`, false",
            "*@partner.de, `a@evil.com,b@partner.de`, false",
            "*@partner.de, partner.de, false",
            "*@müller.de, a@xn--mller-kva.de, true",
            "partner.de, a@partner.de, false",
            "m*@partner.de, max@partner.de, false",
    })
    void matchesExactAddressesAndWholeDomains(String pattern, String emailAddress, boolean expected) {
        assertEquals(expected, EmailAddressPatternUtils.matches(pattern, emailAddress));
    }

    @ParameterizedTest
    @ValueSource(strings = {"max@partner.de", " *@partner.de ", "*@müller.de"})
    void acceptsAddressesAndDomainWildcards(String pattern) {
        assertTrue(EmailAddressPatternUtils.isValid(pattern));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"*", "@partner.de", "partner.de", "m*@partner.de", "**@partner.de", "*@*.partner.de", "*@*"})
    void rejectsOtherWildcardsAndIncompleteAddresses(String pattern) {
        assertFalse(EmailAddressPatternUtils.isValid(pattern));
    }
}
