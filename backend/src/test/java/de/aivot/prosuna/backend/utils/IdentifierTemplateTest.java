package de.aivot.prosuna.backend.utils;

import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;

import java.math.BigInteger;
import java.time.ZonedDateTime;

import static de.aivot.prosuna.backend.utils.IdentifierTemplate.Target.CASE_NUMBER;
import static de.aivot.prosuna.backend.utils.IdentifierTemplate.Target.DATA_OBJECT_ID;
import static de.aivot.prosuna.backend.utils.IdentifierTemplate.Target.FILE_NUMBER;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class IdentifierTemplateTest {
    private static final ZonedDateTime TIME = ZonedDateTime.parse("2026-03-05T07:09:00+01:00[Europe/Berlin]");

    @ParameterizedTest
    @EnumSource(IdentifierTemplate.Target.class)
    void rendersTheSameTokensAndCounterInBothDomains(IdentifierTemplate.Target target) throws ResponseException {
        var rendered = IdentifierTemplate.parse("REG-%YYYY-%M-%I(12)-%YY-%D-%h-%m", target).render(TIME);

        assertEquals("REG-2026-03-123456789013-26-05-07-09", rendered.next(BigInteger.valueOf(123456789012L)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"REG-%Y-%I(4)", "REG-%YYY-%I(4)", "REG-%YYYY", "REG-%I(4)-%I(5)", "REG-%I(3)", "REG-%I(13)", "REG-%I4"})
    void rejectsInvalidNewTemplates(String template) {
        assertThrows(ResponseException.class, () -> IdentifierTemplate.parse(template, CASE_NUMBER));
        assertThrows(ResponseException.class, () -> IdentifierTemplate.parse(template, DATA_OBJECT_ID));
        assertThrows(ResponseException.class, () -> IdentifierTemplate.parse(template, FILE_NUMBER));
    }

    @Test
    void validatesLengthAndLiteralCharactersForTheIdentifierTarget() throws ResponseException {
        var longTemplate = "A".repeat(32) + "-%I(4)";
        assertEquals(37, IdentifierTemplate.parse(longTemplate, DATA_OBJECT_ID).render(TIME).next(null).length());
        assertThrows(ResponseException.class, () -> IdentifierTemplate.parse(longTemplate, CASE_NUMBER));
        assertEquals("VG/0001", IdentifierTemplate.parse("VG/%I(4)", CASE_NUMBER).render(TIME).next(null));
        assertThrows(ResponseException.class, () -> IdentifierTemplate.parse("VG/%I(4)", DATA_OBJECT_ID));
        assertEquals("32.1 – 0001/26", IdentifierTemplate.parse("32.1 – %I(4)/%YY", FILE_NUMBER).render(TIME).next(null));
        assertEquals("A".repeat(84) + "000000000001",
                IdentifierTemplate.parse("A".repeat(84) + "%I(12)", FILE_NUMBER).render(TIME).next(null));
        assertEquals("Das erzeugte Aktenzeichen darf höchstens 96 Zeichen lang sein.", assertThrows(ResponseException.class,
                () -> IdentifierTemplate.parse("A".repeat(85) + "%I(12)", FILE_NUMBER)).getMessage());
    }

    @Test
    void reportsWhenTheFixedCounterWidthIsExhausted() throws ResponseException {
        var rendered = IdentifierTemplate.parse("REG-%I(4)", CASE_NUMBER).render(TIME);

        assertEquals("REG-9999", rendered.next(BigInteger.valueOf(9998)));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseException.class, () -> rendered.next(BigInteger.valueOf(9999))).getStatus());
    }

    @Test
    void growsTheDataObjectCounterUpToTheIdentifierLengthLimit() throws ResponseException {
        var prefix = "A".repeat(59);
        var rendered = IdentifierTemplate.parse(prefix + "%I(4)", DATA_OBJECT_ID).render(TIME);

        assertEquals(prefix + "0001", rendered.next(null));
        assertEquals(prefix + "10000", rendered.next(BigInteger.valueOf(9999)));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseException.class, () -> rendered.next(BigInteger.valueOf(99999))).getStatus());
    }
}
