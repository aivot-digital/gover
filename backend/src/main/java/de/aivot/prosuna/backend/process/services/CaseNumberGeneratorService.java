package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.process.enums.CaseNumberType;
import de.aivot.prosuna.backend.process.utils.CrockfordCaseNumber;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import de.aivot.prosuna.backend.utils.ApplicationTimeZone;
import de.aivot.prosuna.backend.utils.IdentifierTemplate;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.hibernate.id.uuid.UuidVersion7Strategy;
import org.springframework.stereotype.Service;

import java.math.BigInteger;
import java.time.ZonedDateTime;
import java.util.UUID;

/** Generates case numbers and keeps their counters scoped to the instance. */
@Service
public class CaseNumberGeneratorService {
    private final ProcessInstanceRepository processInstanceRepository;

    public CaseNumberGeneratorService(ProcessInstanceRepository processInstanceRepository) {
        this.processInstanceRepository = processInstanceRepository;
    }

    /**
     * Validates the template before it is stored on a process version.
     *
     * <p>Validation happens up front so invalid templates fail at configuration time instead of later during instance
     * creation, where the resulting error would be harder to recover from.</p>
     */
    public void validateCaseNumberTemplate(@Nullable String caseNumberTemplate) throws ResponseException {
        if (caseNumberTemplate == null) {
            return;
        }

        IdentifierTemplate.parse(caseNumberTemplate, IdentifierTemplate.Target.CASE_NUMBER);
    }

    /**
     * Generates a case number using the selected format.
     *
     * <p>The database remains the final uniqueness guard, but template generation still reads the current maximum increment
     * for the rendered prefix/suffix pair so numbering stays monotonic for the active time bucket.</p>
     */
    @Nonnull
    public String generateCaseNumber(@Nonnull CaseNumberType type, @Nullable String caseNumberTemplate) throws ResponseException {
        validateConfiguration(type, caseNumberTemplate);
        return switch (type) {
            case CROCKFORD_BASE32 -> CrockfordCaseNumber.generate();
            case UUID_V4 -> UUID.randomUUID().toString();
            // Hibernate's UUIDv7 strategy generates locally and does not use the persistence session.
            case UUID_V7 -> UuidVersion7Strategy.INSTANCE.generateUuid(null).toString();
            case TEMPLATE -> generateCaseNumber(caseNumberTemplate, ZonedDateTime.now(ApplicationTimeZone.getZoneId()));
        };
    }

    public void validateConfiguration(@Nonnull CaseNumberType type, @Nullable String template) throws ResponseException {
        if (type == null) throw ResponseException.badRequest("Bitte wählen Sie einen Typ der Vorgangskennung aus.");
        if (type == CaseNumberType.TEMPLATE) {
            if (template == null) throw ResponseException.badRequest("Bitte geben Sie eine Formatvorlage für die Vorgangskennung an.");
            validateCaseNumberTemplate(template);
        } else if (template != null) {
            throw ResponseException.badRequest("Eine Formatvorlage kann nur für den Kennungstyp „Eigene Formatvorlage“ verwendet werden.");
        }
    }

    @Nonnull
    String generateCaseNumber(@Nonnull String caseNumberTemplate, @Nonnull ZonedDateTime now) throws ResponseException {
        var rendered = IdentifierTemplate.parse(caseNumberTemplate, IdentifierTemplate.Target.CASE_NUMBER).render(now);
        var currentCounter = processInstanceRepository.getMaxCaseNumberIncrement(
                rendered.prefix(),
                rendered.suffix(),
                rendered.prefixLength(),
                rendered.suffixLength(),
                rendered.prefixLength() + 1,
                rendered.width(),
                rendered.expectedLength()
        );
        return rendered.next(currentCounter == null ? null : BigInteger.valueOf(currentCounter));
    }
}
