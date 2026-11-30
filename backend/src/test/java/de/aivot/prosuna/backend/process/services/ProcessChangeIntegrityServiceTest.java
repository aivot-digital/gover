package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.mail.services.ExceptionMailService;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.*;

class ProcessChangeIntegrityServiceTest {
    private final EntityManager entityManager = mock(EntityManager.class);
    private final Query query = mock(Query.class);
    private final ExceptionMailService exceptionMailService = mock(ExceptionMailService.class);
    private ProcessChangeIntegrityService service;

    @BeforeEach
    void setUp() {
        when(entityManager.createNativeQuery(anyString())).thenReturn(query);
        when(query.setParameter(anyString(), any())).thenReturn(query);
        var prosunaConfig = mock(ProsunaConfig.class);
        when(prosunaConfig.getSentryServer()).thenReturn("");
        service = new ProcessChangeIntegrityService(entityManager, mock(PlatformTransactionManager.class), prosunaConfig,
                exceptionMailService);
    }

    @Test
    void sealsUntilTheQueueIsEmpty() {
        when(query.getSingleResult()).thenReturn(500, 500, 12);

        service.sealPendingChanges();

        verify(entityManager, times(3)).createNativeQuery(contains("fun_seal_process_changes"));
    }

    @Test
    void reportsProblemsWithoutSentryByMail() {
        when(query.getResultList()).thenReturn(List.<Object[]>of(new Object[]{12, 345L, "NODE", "7", "ENTRY_CHANGED"}));

        service.checkNightly();

        var exception = ArgumentCaptor.forClass(Exception.class);
        verify(exceptionMailService).send(exception.capture());
        assertTrue(exception.getValue().getMessage().contains("1 problem(s)"), exception.getValue().getMessage());
        assertTrue(exception.getValue().getMessage().contains("ENTRY_CHANGED"), exception.getValue().getMessage());
    }

    @Test
    void reportsNothingForAnIntactHistory() {
        when(query.getResultList()).thenReturn(List.of());

        service.checkNightly();

        verifyNoInteractions(exceptionMailService);
    }

    @Test
    void reportsAFailedCheck() {
        when(query.getResultList()).thenThrow(new IllegalStateException("connection lost"));

        service.checkNightly();

        verify(exceptionMailService).send(any(Exception.class));
    }
}
