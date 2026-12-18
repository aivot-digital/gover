package de.aivot.prosuna.backend.mail.enums;

/**
 * Decides when backend errors are mailed to the report addresses.
 */
public enum ErrorMailPolicy {
    /** Only without Sentry. */
    FALLBACK,
    /** Also with Sentry. */
    ALWAYS,
    OFF,
}
