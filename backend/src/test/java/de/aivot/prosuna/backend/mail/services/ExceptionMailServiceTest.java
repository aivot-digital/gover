package de.aivot.prosuna.backend.mail.services;

import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.mail.enums.MailTemplate;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.payment.exceptions.PaymentException;
import de.aivot.prosuna.backend.system.services.SystemService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class ExceptionMailServiceTest {
    @Test
    void mailsExceptionTypesAndStackFramesButNoExceptionMessage() throws Exception {
        var mailService = mock(MailService.class);
        var prosunaConfig = new ProsunaConfig();
        prosunaConfig.setReportMail(List.of("admin@example.org"));
        var service = new ExceptionMailService(mock(AuditService.class), mailService, prosunaConfig, mock(SystemService.class));
        var cause = new PaymentException("Payer Max Mustermann, Musterstraße 1, 12345 Musterstadt was rejected");
        cause.addSuppressed(new IllegalArgumentException("Closing the connection of Max Mustermann failed"));
        var failure = ResponseException.internalServerError("Die Zahlung von Max Mustermann konnte nicht gestartet werden.", cause);

        service.send(failure, Map.of("Logger", "test"));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> mail = ArgumentCaptor.forClass(Map.class);
        verify(mailService).sendMail(any(), eq("admin@example.org"), any(), any(), eq("[Prosuna] Es ist ein Fehler aufgetreten"),
                eq(MailTemplate.UnhandledSystemException), mail.capture(), any());
        assertFalse(mail.getValue().toString().contains("Muster"), mail.getValue().toString());
        assertEquals(Map.of("Logger", "test"), mail.getValue().get("additionalContext"));
        var stackTrace = (String) mail.getValue().get("stackTrace");
        assertTrue(stackTrace.startsWith(ResponseException.class.getName() + "\n\tat "), stackTrace);
        assertTrue(stackTrace.contains("Caused by: " + PaymentException.class.getName() + "\n\tat "), stackTrace);
        assertTrue(stackTrace.contains("Suppressed: " + IllegalArgumentException.class.getName() + "\n\tat "), stackTrace);
        assertTrue(stackTrace.contains(getClass().getName() + ".mailsExceptionTypesAndStackFramesButNoExceptionMessage"), stackTrace);
    }
}
