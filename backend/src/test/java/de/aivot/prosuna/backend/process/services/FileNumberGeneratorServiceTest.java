package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.process.entities.FileNumberCounterEntity;
import de.aivot.prosuna.backend.process.repositories.FileNumberCounterRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FileNumberGeneratorServiceTest {
    private static final ZonedDateTime NOW = ZonedDateTime.of(2026, 5, 29, 14, 7, 0, 0, ZoneId.of("Europe/Berlin"));

    private final ProcessInstanceRepository repository = mock(ProcessInstanceRepository.class);
    private final FileNumberCounterRepository counters = mock(FileNumberCounterRepository.class);
    private final FileNumberGeneratorService service = new FileNumberGeneratorService(repository, counters);

    @Test
    void readsTheCounterOnlyAfterLockingAndContinuesItWithinTheRenderedBucket() throws ResponseException {
        when(repository.getMaxFileNumberIncrement("32.1-", "/26", 5, 3, 4, 12)).thenReturn(41L);

        assertEquals("32.1-0042/26", service.generateFileNumber("32.1-%I(4)/%YY", NOW));

        var order = inOrder(repository, counters);
        order.verify(repository).lockFileNumberGeneration();
        order.verify(counters).findById("32.1-%I(4)/26");
        order.verify(counters).save(any());
        assertSaved("32.1-%I(4)/26", 42);
    }

    @Test
    void startsANewBucketAtOne() throws ResponseException {
        assertEquals("AZ-2026-0001", service.generateFileNumber("AZ-%YYYY-%I(4)", NOW));
        assertSaved("AZ-2026-%I(4)", 1);
    }

    @Test
    void doesNotReissueTheNumberOfADeletedInstance() throws ResponseException {
        // AZ-2026-0002 was issued, but its instance was deleted, so only AZ-2026-0001 is still assigned.
        when(counters.findById("AZ-2026-%I(4)")).thenReturn(Optional.of(new FileNumberCounterEntity("AZ-2026-%I(4)", 2L)));
        when(repository.getMaxFileNumberIncrement("AZ-2026-", "", 8, 0, 4, 12)).thenReturn(1L);

        assertEquals("AZ-2026-0003", service.generateFileNumber("AZ-%YYYY-%I(4)", NOW));
        assertSaved("AZ-2026-%I(4)", 3);
    }

    @Test
    void continuesAboveAHigherAssignedFileNumber() throws ResponseException {
        when(counters.findById("AZ-2026-%I(4)")).thenReturn(Optional.of(new FileNumberCounterEntity("AZ-2026-%I(4)", 2L)));
        when(repository.getMaxFileNumberIncrement("AZ-2026-", "", 8, 0, 4, 12)).thenReturn(7L);

        assertEquals("AZ-2026-0008", service.generateFileNumber("AZ-%YYYY-%I(4)", NOW));
        assertSaved("AZ-2026-%I(4)", 8);
    }

    @Test
    void anExhaustedCounterDoesNotAdvanceTheSeries() {
        when(counters.findById("AZ-2026-%I(4)")).thenReturn(Optional.of(new FileNumberCounterEntity("AZ-2026-%I(4)", 9999L)));

        assertThrows(ResponseException.class, () -> service.generateFileNumber("AZ-%YYYY-%I(4)", NOW));
        verify(counters, never()).save(any());
    }

    @Test
    void continuesTheHighestNumericFileNumberAfterLocking() {
        when(repository.getMaxSerialFileNumber()).thenReturn(41L);

        assertEquals("42", service.generateSerialFileNumber());

        var order = inOrder(repository, counters);
        order.verify(repository).lockFileNumberGeneration();
        order.verify(counters).findById("%I");
        order.verify(counters).save(any());
        assertSaved("%I", 42);
    }

    @Test
    void doesNotReissueTheSerialNumberOfADeletedInstance() {
        when(counters.findById("%I")).thenReturn(Optional.of(new FileNumberCounterEntity("%I", 5L)));
        when(repository.getMaxSerialFileNumber()).thenReturn(3L);

        assertEquals("6", service.generateSerialFileNumber());
        assertSaved("%I", 6);
    }

    @Test
    void startsSerialFileNumbersAtOne() {
        assertEquals("1", service.generateSerialFileNumber());
    }

    @Test
    void rejectsAnInvalidTemplateBeforeLocking() {
        assertThrows(ResponseException.class, () -> service.generateFileNumber("AZ-%YYYY", NOW));
        verifyNoInteractions(repository, counters);
    }

    private void assertSaved(String series, long lastValue) {
        var saved = ArgumentCaptor.forClass(FileNumberCounterEntity.class);
        verify(counters).save(saved.capture());
        assertEquals(series, saved.getValue().getSeries());
        assertEquals(lastValue, saved.getValue().getLastValue());
    }
}
