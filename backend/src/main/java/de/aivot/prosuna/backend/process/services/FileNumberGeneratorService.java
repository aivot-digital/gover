package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.process.entities.FileNumberCounterEntity;
import de.aivot.prosuna.backend.process.repositories.FileNumberCounterRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import de.aivot.prosuna.backend.utils.ApplicationTimeZone;
import de.aivot.prosuna.backend.utils.IdentifierTemplate;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigInteger;
import java.time.ZonedDateTime;
import java.util.Objects;

/**
 * Generates serial or template-based file numbers (Aktenzeichen) with counters across all instances.
 *
 * <p>Each series keeps the last issued counter value, so a number is not issued again after the instance holding it
 * was deleted. The counter also continues above any matching file number already assigned, for example one taken
 * over from another system.</p>
 */
@Service
public class FileNumberGeneratorService {
    /** Templates allow no literal {@code %}, so no rendered template series can take this key. */
    private static final String SERIAL_SERIES = "%I";

    private final ProcessInstanceRepository processInstanceRepository;
    private final FileNumberCounterRepository fileNumberCounterRepository;

    public FileNumberGeneratorService(ProcessInstanceRepository processInstanceRepository,
                                      FileNumberCounterRepository fileNumberCounterRepository) {
        this.processInstanceRepository = processInstanceRepository;
        this.fileNumberCounterRepository = fileNumberCounterRepository;
    }

    /**
     * Generates the next file number for the template.
     *
     * <p>The lock is held until the caller's transaction commits, so the caller must store the file number in that
     * transaction. It must run at READ COMMITTED, as the instance execution transaction does, so that the counter
     * queries after the lock see file numbers and counters committed while waiting.</p>
     */
    @Nonnull
    @Transactional(propagation = Propagation.MANDATORY)
    public String generateFileNumber(@Nonnull String template) throws ResponseException {
        return generateFileNumber(template, ZonedDateTime.now(ApplicationTimeZone.getZoneId()));
    }

    /**
     * Generates the next serial file number, one more than the last issued one and the highest file number that
     * consists only of digits. The same transaction requirements apply as for {@link #generateFileNumber(String)}.
     */
    @Nonnull
    @Transactional(propagation = Propagation.MANDATORY)
    public String generateSerialFileNumber() {
        processInstanceRepository.lockFileNumberGeneration();
        var counter = currentCounter(SERIAL_SERIES, processInstanceRepository.getMaxSerialFileNumber());
        return String.valueOf(issue(SERIAL_SERIES, counter));
    }

    @Nonnull
    String generateFileNumber(@Nonnull String template, @Nonnull ZonedDateTime now) throws ResponseException {
        var rendered = IdentifierTemplate.parse(template, IdentifierTemplate.Target.FILE_NUMBER).render(now);
        processInstanceRepository.lockFileNumberGeneration();
        var series = rendered.prefix() + "%I(" + rendered.width() + ")" + rendered.suffix();
        var counter = currentCounter(series, processInstanceRepository.getMaxFileNumberIncrement(
                rendered.prefix(),
                rendered.suffix(),
                rendered.prefixLength(),
                rendered.suffixLength(),
                rendered.width(),
                rendered.expectedLength()
        ));
        // Render first: an exhausted counter or a too long number must not advance the series.
        var fileNumber = rendered.next(BigInteger.valueOf(counter));
        issue(series, counter);
        return fileNumber;
    }

    private long currentCounter(@Nonnull String series, @Nullable Long highestAssigned) {
        var lastIssued = fileNumberCounterRepository.findById(series)
                .map(FileNumberCounterEntity::getLastValue)
                .orElse(0L);
        return Math.max(lastIssued, Objects.requireNonNullElse(highestAssigned, 0L));
    }

    private long issue(@Nonnull String series, long currentCounter) {
        var next = currentCounter + 1;
        fileNumberCounterRepository.save(new FileNumberCounterEntity(series, next));
        return next;
    }
}
