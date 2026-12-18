package de.aivot.prosuna.backend.process.services;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.*;

class ProcessChangeIntegrityServiceTest {
    private final EntityManager entityManager = mock(EntityManager.class);
    private final Query sealQuery = mock(Query.class);
    private final Query problemQuery = mock(Query.class);
    private final Query headQuery = mock(Query.class);
    private final Query redactionQuery = mock(Query.class);
    private final Logger logger = (Logger) LoggerFactory.getLogger(ProcessChangeIntegrityService.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private ProcessChangeIntegrityService service;

    @BeforeEach
    void setUp() {
        when(entityManager.createNativeQuery(contains("fun_seal_process_changes"))).thenReturn(sealQuery);
        when(entityManager.createNativeQuery(contains("fun_find_process_change_problems"))).thenReturn(problemQuery);
        when(entityManager.createNativeQuery(contains("from process_change_seals"))).thenReturn(headQuery);
        when(entityManager.createNativeQuery(contains("reason"))).thenReturn(redactionQuery);
        for (var query : List.of(sealQuery, problemQuery, headQuery, redactionQuery)) {
            when(query.setParameter(anyString(), any())).thenReturn(query);
        }
        when(problemQuery.getResultList()).thenReturn(List.of());
        when(headQuery.getResultList()).thenReturn(List.of());
        when(redactionQuery.getResultList()).thenReturn(List.of());
        service = new ProcessChangeIntegrityService(entityManager, mock(PlatformTransactionManager.class));
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void detachAppender() {
        logger.detachAppender(appender);
    }

    @Test
    void sealsUntilTheQueueIsEmpty() {
        when(sealQuery.getSingleResult()).thenReturn(500, 500, 12);

        service.sealPendingChanges();

        verify(entityManager, times(3)).createNativeQuery(contains("fun_seal_process_changes"));
    }

    @Test
    void doesNotReportEachFailedSealingAttempt() {
        when(sealQuery.getSingleResult()).thenThrow(new IllegalStateException("connection lost"));

        service.sealPendingChanges();

        assertEquals(1, appender.list.size());
        assertEquals(List.of(), reported());
    }

    @Test
    void reportsProblemsAsTheLoggedException() {
        when(problemQuery.getResultList()).thenReturn(List.<Object[]>of(new Object[]{12, 345L, "NODE", "7", "ENTRY_CHANGED"}));

        service.checkNightly();

        var message = reportedMessage();
        assertTrue(message.contains("1 problem(s)"), message);
        assertTrue(message.contains("ENTRY_CHANGED"), message);
    }

    @Test
    void reportsNothingForAnIntactHistory() {
        service.checkNightly();

        assertEquals(List.of(), reported());
    }

    @Test
    void reportsAFailedCheck() {
        when(problemQuery.getResultList()).thenThrow(new IllegalStateException("connection lost"));

        service.checkNightly();

        assertTrue(reportedMessage().contains("failed"), reportedMessage());
    }

    @Test
    void reportsTheRemovalsOfTheLastDay() {
        when(redactionQuery.getResultList()).thenReturn(List.<Object[]>of(
                new Object[]{12, 345L, "prosuna", "2026-12-02T02:15:00Z", "API-Schlüssel versehentlich eingefügt, E. Muster"}));

        service.checkNightly();

        var message = reportedMessage();
        assertTrue(message.contains("1 recorded removal(s)"), message);
        assertTrue(message.contains(
                "Entry 345 of process 12 by prosuna at 2026-12-02T02:15:00Z: API-Schlüssel versehentlich eingefügt, E. Muster"),
                message);
    }

    @Test
    void reportsAFailedRemovalReport() {
        when(redactionQuery.getResultList()).thenThrow(new IllegalStateException("connection lost"));

        service.checkNightly();

        var message = reportedMessage();
        assertTrue(message.contains("removals"), message);
    }

    @Test
    void logsTheLatestSealOfEachChain() {
        when(headQuery.getResultList()).thenReturn(List.<Object[]>of(new Object[]{12, 34L, "ab12", 2L}));

        service.checkNightly();

        var heads = appender.list.stream().filter(event -> event.getFormattedMessage().contains("chain head")).toList();
        assertEquals(1, heads.size());
        assertEquals("Process change history chain head: process 12 has seal 34 with hash ab12 and 2 recorded removal(s).",
                heads.getFirst().getFormattedMessage());
        assertTrue(heads.getFirst().getKeyValuePairs().stream().anyMatch(pair -> pair.key.equals("hash") && pair.value.equals("ab12")));
        assertTrue(heads.getFirst().getKeyValuePairs().stream().anyMatch(pair -> pair.key.equals("redactions") && pair.value.equals(2L)));
    }

    // The Sentry appender and the error mail report every error log with an exception.
    private List<Throwable> reported() {
        return appender.list.stream()
                .filter(event -> event.getLevel() == Level.ERROR && event.getThrowableProxy() != null)
                .map(event -> ((ThrowableProxy) event.getThrowableProxy()).getThrowable())
                .toList();
    }

    private String reportedMessage() {
        assertEquals(1, reported().size());
        return reported().getFirst().getMessage();
    }
}
