package de.aivot.prosuna.backend.utils;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StringUtilsTest {
    @Test
    void randomStringUsesTheRequestedLengthAndOnlyAlphanumericCharacters() {
        var value = StringUtils.randomString(64);

        assertEquals(64, value.length());
        // PKCE code verifiers may only contain unreserved URL characters.
        assertTrue(value.matches("[A-Za-z0-9]+"));
    }

    @Test
    void randomStringReturnsDifferentValues() {
        assertNotEquals(StringUtils.randomString(64), StringUtils.randomString(64));
    }

    @Test
    void containsNulCharacterFindsNulInNestedStringsAndKeys() {
        assertTrue(StringUtils.containsNulCharacter("a\0"));
        assertTrue(StringUtils.containsNulCharacter(Map.of("key", List.of("a", "b\0"))));
        assertTrue(StringUtils.containsNulCharacter(Map.of("key\0", "value")));
        assertTrue(StringUtils.containsNulCharacter(new String[]{null, "a\0"}));
        assertFalse(StringUtils.containsNulCharacter(Map.of("key", List.of("a", 1, true))));
        assertFalse(StringUtils.containsNulCharacter(null));
    }
}
