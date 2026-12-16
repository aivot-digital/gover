package de.aivot.prosuna.backend.mail.services;

import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.classic.spi.ThrowableProxy;
import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.audit.services.ScopedAuditService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.mail.enums.MailTemplate;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.system.services.SystemService;
import jakarta.annotation.Nonnull;
import jakarta.mail.MessagingException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

@Component
public class ExceptionMailService {
    private static final Logger logger = LoggerFactory.getLogger(ExceptionMailService.class);

    private final ScopedAuditService auditService;

    private final MailService mailService;
    private final ProsunaConfig prosunaConfig;
    private final SystemService systemService;

    @Autowired
    public ExceptionMailService(
            AuditService auditService,
            MailService mailService,
            ProsunaConfig prosunaConfig,
            SystemService systemService) {
        this.auditService = auditService.createScopedAuditService(ExceptionMailService.class, "E-Mail");
        this.mailService = mailService;
        this.prosunaConfig = prosunaConfig;
        this.systemService = systemService;
    }

    /**
     * Sends the report and throws if no report address received it. The mail names the exception types and their stack
     * frames but no exception message: messages are free-form and can carry application data, so they stay local as they
     * do for Sentry. The additional context must follow the same rule.
     */
    public void send(@Nonnull Throwable exception, @Nonnull Map<String, String> additionalContext) {
        String title = "Es ist ein Fehler aufgetreten";

        var stackTrace = new StringBuilder();
        appendStackTrace(stackTrace, "", new ThrowableProxy(exception));

        var context = new HashMap<String, Object>();
        context.put("stackTrace", stackTrace.toString());
        context.put("additionalContext", additionalContext);

        var systemTheme = systemService
                .retrieveDefaultTheme();

        var mailReached = false;
        for (String mail : prosunaConfig.getReportMail()) {
            try {
                mailService.sendMail(
                        systemTheme,
                        mail,
                        Optional.empty(),
                        Optional.empty(),
                        "[Prosuna] " + title,
                        MailTemplate.UnhandledSystemException,
                        context,
                        Optional.empty()
                );
                mailReached = true;
            } catch (MessagingException | IOException e) {
                logger.warn("Could not mail the error report to a report address", e);
                auditService.create()
                        .withException(e, this.getClass()).log();
            } catch (ResponseException e) {
                throw new RuntimeException(e);
            }
        }
        if (!mailReached) {
            throw new RuntimeException("Exception occurred and no admin mail reached", exception);
        }
    }

    // Throwable.printStackTrace would include the messages.
    private static void appendStackTrace(@Nonnull StringBuilder text, @Nonnull String prefix, @Nonnull IThrowableProxy throwable) {
        text.append(prefix).append(throwable.getClassName()).append('\n');
        var frames = throwable.getStackTraceElementProxyArray();
        for (var i = 0; i < frames.length - throwable.getCommonFrames(); i++) {
            text.append('\t').append(frames[i]).append('\n');
        }
        if (throwable.getCommonFrames() > 0) {
            text.append("\t... ").append(throwable.getCommonFrames()).append(" more\n");
        }
        for (var suppressed : throwable.getSuppressed()) {
            appendStackTrace(text, "Suppressed: ", suppressed);
        }
        if (throwable.getCause() != null) {
            appendStackTrace(text, "Caused by: ", throwable.getCause());
        }
    }
}
