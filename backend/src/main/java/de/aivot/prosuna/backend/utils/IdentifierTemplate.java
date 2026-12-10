package de.aivot.prosuna.backend.utils;

import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.math.BigInteger;
import java.time.ZonedDateTime;
import java.util.Locale;
import java.util.regex.Pattern;

/** Parses the common identifier syntax and renders the parts on either side of the counter. */
public record IdentifierTemplate(
        @Nonnull String prefixTemplate,
        @Nonnull String suffixTemplate,
        int width,
        @Nonnull Target target
) {
    private static final int MIN_WIDTH = 4;
    private static final int MAX_WIDTH = 12;
    private static final Pattern TOKEN = Pattern.compile("%(?:(?:YYYY|YY)(?!Y)|[MDhm]|I\\(([0-9]{1,2})\\))");
    private static final String SUPPORTED_TOKENS = "%YYYY, %YY, %M, %D, %h, %m und %I(n)";
    private static final Pattern DATA_OBJECT_LITERAL = Pattern.compile("[A-Za-z0-9._~-]");

    public enum Target {
        CASE_NUMBER("Die erzeugte Vorgangskennung", 96, 36),
        DATA_OBJECT_ID("Die erzeugte Datenobjekt-ID", 64, 64),
        // Matches the varchar(96) elements of process_instances.assigned_file_numbers.
        FILE_NUMBER("Das erzeugte Aktenzeichen", 96, 96);

        private final String label;
        private final int templateLimit;
        private final int identifierLimit;

        Target(String label, int templateLimit, int identifierLimit) {
            this.label = label;
            this.templateLimit = templateLimit;
            this.identifierLimit = identifierLimit;
        }
    }

    @Nonnull
    public static IdentifierTemplate parse(@Nonnull String template, @Nonnull Target target) throws ResponseException {
        if (template.isBlank()) {
            throw ResponseException.badRequest("Geben Sie eine Formatvorlage an.");
        }
        if (template.length() > target.templateLimit) {
            throw ResponseException.badRequest("Die Formatvorlage darf höchstens %d Zeichen lang sein.", target.templateLimit);
        }

        int counterStart = -1;
        int counterEnd = -1;
        int width = 0;
        int renderedLength = 0;
        var matcher = TOKEN.matcher(template);
        for (int index = 0; index < template.length();) {
            if (template.charAt(index) == '%') {
                matcher.region(index, template.length());
                if (!matcher.lookingAt()) {
                    throw ResponseException.badRequest(
                            "Unbekannter Platzhalter in der Formatvorlage an Position %d. Unterstützt werden %s.",
                            template.codePointCount(0, index) + 1, SUPPORTED_TOKENS
                    );
                }
                if (matcher.group(1) != null) {
                    if (counterStart >= 0) {
                        throw missingOrRepeatedCounter();
                    }
                    width = Integer.parseInt(matcher.group(1));
                    if (width < MIN_WIDTH || width > MAX_WIDTH) {
                        throw ResponseException.badRequest(
                                "Die Zählerbreite muss zwischen %d und %d Stellen liegen.", MIN_WIDTH, MAX_WIDTH
                        );
                    }
                    counterStart = index;
                    counterEnd = matcher.end();
                    renderedLength += width;
                } else {
                    renderedLength += "%YYYY".equals(matcher.group()) ? 4 : 2;
                }
                index = matcher.end();
                continue;
            }

            int next = index + Character.charCount(template.codePointAt(index));
            if (target == Target.DATA_OBJECT_ID
                    && !DATA_OBJECT_LITERAL.matcher(template).region(index, next).matches()) {
                throw ResponseException.badRequest(
                        "Verwenden Sie außerhalb der Platzhalter nur die Buchstaben A bis Z und a bis z, Ziffern, " +
                                "Bindestriche, Unterstriche, Punkte oder Tilden."
                );
            }
            renderedLength++;
            index = next;
        }

        if (counterStart < 0) {
            throw missingOrRepeatedCounter();
        }
        if (renderedLength > target.identifierLimit) {
            throw lengthExceeded(target);
        }
        return new IdentifierTemplate(template.substring(0, counterStart), template.substring(counterEnd), width, target);
    }

    private static ResponseException missingOrRepeatedCounter() {
        return ResponseException.badRequest("Verwenden Sie genau einen Zählerplatzhalter im Format %I(n).");
    }

    private static ResponseException lengthExceeded(Target target) {
        return ResponseException.badRequest("%s darf höchstens %d Zeichen lang sein.", target.label, target.identifierLimit);
    }

    @Nonnull
    public Rendered render(@Nonnull ZonedDateTime time) {
        return new Rendered(render(prefixTemplate, time), render(suffixTemplate, time), width, target);
    }

    @Nonnull
    private static String render(@Nonnull String text, @Nonnull ZonedDateTime time) {
        return TOKEN.matcher(text).replaceAll(match -> switch (match.group()) {
            case "%YYYY" -> String.format(Locale.ROOT, "%04d", time.getYear());
            case "%YY" -> String.format(Locale.ROOT, "%02d", time.getYear() % 100);
            case "%M" -> String.format(Locale.ROOT, "%02d", time.getMonthValue());
            case "%D" -> String.format(Locale.ROOT, "%02d", time.getDayOfMonth());
            case "%h" -> String.format(Locale.ROOT, "%02d", time.getHour());
            case "%m" -> String.format(Locale.ROOT, "%02d", time.getMinute());
            default -> throw new IllegalStateException("Unexpected identifier template token: " + match.group());
        });
    }

    public record Rendered(
            @Nonnull String prefix,
            @Nonnull String suffix,
            int width,
            @Nonnull Target target
    ) {
        public int prefixLength() {
            return prefix.codePointCount(0, prefix.length());
        }

        public int suffixLength() {
            return suffix.codePointCount(0, suffix.length());
        }

        public int expectedLength() {
            return prefixLength() + width + suffixLength();
        }

        @Nonnull
        public String next(@Nullable BigInteger currentCounter) throws ResponseException {
            if (expectedLength() > target.identifierLimit) {
                throw lengthExceeded(target);
            }
            var counter = currentCounter == null ? BigInteger.ONE : currentCounter.add(BigInteger.ONE);
            var number = String.format(Locale.ROOT, "%0" + width + "d", counter);
            // Data object templates use the width as padding. Case number lookup matches exactly that width.
            int maximumWidth = target == Target.DATA_OBJECT_ID
                    ? target.identifierLimit - prefixLength() - suffixLength()
                    : width;
            if (number.length() > maximumWidth) {
                throw ResponseException.conflict("Der Zähler für dieses Kennungsmuster ist ausgeschöpft.");
            }
            return prefix + number + suffix;
        }
    }
}
