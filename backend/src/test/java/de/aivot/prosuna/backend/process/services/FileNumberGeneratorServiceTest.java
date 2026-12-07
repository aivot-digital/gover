package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import org.junit.jupiter.api.Test;

import java.time.ZoneId;
import java.time.ZonedDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FileNumberGeneratorServiceTest {
    private static final ZonedDateTime NOW = ZonedDateTime.of(2026, 5, 29, 14, 7, 0, 0, ZoneId.of("Europe/Berlin"));

    private final ProcessInstanceRepository repository = mock(ProcessInstanceRepository.class);
    private final FileNumberGeneratorService service = new FileNumberGeneratorService(repository);

    @Test
    void readsTheCounterOnlyAfterLockingAndContinuesItWithinTheRenderedBucket() throws ResponseException {
        when(repository.getMaxFileNumberIncrement("32.1-", "/26", 5, 3, 4, 12)).thenReturn(41L);

        assertEquals("32.1-0042/26", service.generateFileNumber("32.1-%I(4)/%YY", NOW));

        var order = inOrder(repository);
        order.verify(repository).lockFileNumberGeneration();
        order.verify(repository).getMaxFileNumberIncrement("32.1-", "/26", 5, 3, 4, 12);
    }

    @Test
    void startsANewBucketAtOne() throws ResponseException {
        assertEquals("AZ-2026-0001", service.generateFileNumber("AZ-%YYYY-%I(4)", NOW));
    }

    @Test
    void continuesTheHighestNumericFileNumberAfterLocking() {
        when(repository.getMaxSerialFileNumber()).thenReturn(41L);

        assertEquals("42", service.generateSerialFileNumber());

        var order = inOrder(repository);
        order.verify(repository).lockFileNumberGeneration();
        order.verify(repository).getMaxSerialFileNumber();
    }

    @Test
    void startsSerialFileNumbersAtOne() {
        assertEquals("1", service.generateSerialFileNumber());
    }

    @Test
    void rejectsAnInvalidTemplateBeforeLocking() {
        assertThrows(ResponseException.class, () -> service.generateFileNumber("AZ-%YYYY", NOW));
        verifyNoInteractions(repository);
    }
}
