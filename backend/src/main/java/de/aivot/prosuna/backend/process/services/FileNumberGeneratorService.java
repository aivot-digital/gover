package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import de.aivot.prosuna.backend.utils.ApplicationTimeZone;
import de.aivot.prosuna.backend.utils.IdentifierTemplate;
import jakarta.annotation.Nonnull;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.ZonedDateTime;

/** Generates serial or template-based file numbers (Aktenzeichen) with counters across all instances. */
@Service
public class FileNumberGeneratorService {
    private final ProcessInstanceRepository processInstanceRepository;

    public FileNumberGeneratorService(ProcessInstanceRepository processInstanceRepository) {
        this.processInstanceRepository = processInstanceRepository;
    }

    /**
     * Generates the next file number for the template.
     *
     * <p>The lock is held until the caller's transaction commits, so the caller must store the file number in that
     * transaction. It must run at READ COMMITTED, as the instance execution transaction does, so that the counter
     * query after the lock sees file numbers committed while waiting.</p>
     */
    @Nonnull
    @Transactional(propagation = Propagation.MANDATORY)
    public String generateFileNumber(@Nonnull String template) throws ResponseException {
        return generateFileNumber(template, ZonedDateTime.now(ApplicationTimeZone.getZoneId()));
    }

    /**
     * Generates the next serial file number, one more than the highest file number that consists only of digits.
     * The same transaction requirements apply as for {@link #generateFileNumber(String)}.
     */
    @Nonnull
    @Transactional(propagation = Propagation.MANDATORY)
    public String generateSerialFileNumber() {
        processInstanceRepository.lockFileNumberGeneration();
        var currentCounter = processInstanceRepository.getMaxSerialFileNumber();
        return String.valueOf(currentCounter == null ? 1 : currentCounter + 1);
    }

    @Nonnull
    String generateFileNumber(@Nonnull String template, @Nonnull ZonedDateTime now) throws ResponseException {
        var rendered = IdentifierTemplate.parse(template, IdentifierTemplate.Target.FILE_NUMBER).render(now);
        processInstanceRepository.lockFileNumberGeneration();
        var currentCounter = processInstanceRepository.getMaxFileNumberIncrement(
                rendered.prefix(),
                rendered.suffix(),
                rendered.prefixLength(),
                rendered.suffixLength(),
                rendered.width(),
                rendered.expectedLength()
        );
        return rendered.next(currentCounter);
    }
}
