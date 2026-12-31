package de.aivot.prosuna.backend.communication.utils;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

/**
 * Compares email addresses with patterns. A pattern is either an exact address ({@code max@partner.de}) or stands for
 * every address of exactly one domain ({@code *@partner.de}), not of its subdomains.
 */
public final class EmailAddressPatternUtils {
    private static final String ANY_LOCAL_PART = "*";

    private EmailAddressPatternUtils() {
    }

    public static boolean isValid(@Nullable String pattern) {
        try {
            normalize(pattern);
            return true;
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    public static boolean matches(@Nullable String pattern, @Nullable String emailAddress) {
        final String normalizedPattern;
        final String normalizedAddress;
        try {
            normalizedPattern = normalize(pattern);
            normalizedAddress = EmailAddressUtils.normalizeTransportAddress(emailAddress);
        } catch (IllegalArgumentException ignored) {
            return false;
        }

        // Mail servers may treat local parts that differ only in case as separate mailboxes (RFC 5321, section 2.4).
        var localPart = localPart(normalizedPattern);
        return domain(normalizedPattern).equalsIgnoreCase(domain(normalizedAddress))
                && (localPart.equals(ANY_LOCAL_PART) || localPart.equals(localPart(normalizedAddress)));
    }

    @Nonnull
    private static String normalize(@Nullable String pattern) {
        // An asterisk is a valid character of a local part, so patterns are normalized like addresses.
        var normalized = EmailAddressUtils.normalizeTransportAddress(pattern);
        var localPart = localPart(normalized);
        if (localPart.contains(ANY_LOCAL_PART) && !localPart.equals(ANY_LOCAL_PART)) {
            throw new IllegalArgumentException("Ein Platzhalter muss für den gesamten Teil vor dem @ stehen.");
        }
        return normalized;
    }

    @Nonnull
    private static String localPart(@Nonnull String address) {
        return address.substring(0, address.lastIndexOf('@'));
    }

    @Nonnull
    private static String domain(@Nonnull String address) {
        return address.substring(address.lastIndexOf('@') + 1);
    }
}
