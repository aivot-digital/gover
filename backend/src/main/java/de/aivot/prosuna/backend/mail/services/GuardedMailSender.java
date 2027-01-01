package de.aivot.prosuna.backend.mail.services;

import de.aivot.prosuna.backend.core.services.ExternalRequestGuard;
import jakarta.annotation.Nonnull;
import jakarta.mail.MessagingException;
import jakarta.mail.NoSuchProviderException;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import org.eclipse.angus.mail.smtp.SMTPTransport;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.stereotype.Component;

/**
 * Sends e-mails as {@link ExternalRequestGuard} demands. Connecting, logging in and naming the recipients is preparation,
 * because the mail server discards all of it unless the content follows. Only the command that announces the content is
 * checked and handed over under the lock on the instance.
 *
 * <p>A refused e-mail arrives as the cause of a {@code MailSendException}, see
 * {@link ExternalRequestGuard#requireNoneRefused()}.
 */
class GuardedMailSender extends JavaMailSenderImpl {
    GuardedMailSender(@Nonnull JavaMailSenderImpl settings) {
        setHost(settings.getHost());
        setPort(settings.getPort());
        setUsername(settings.getUsername());
        setPassword(settings.getPassword());
        setProtocol(settings.getProtocol());
        setDefaultEncoding(settings.getDefaultEncoding());
        setDefaultFileTypeMap(settings.getDefaultFileTypeMap());
        setJavaMailProperties(settings.getJavaMailProperties());
    }

    @Nonnull
    @Override
    protected Transport getTransport(@Nonnull Session session) throws NoSuchProviderException {
        var usual = super.getTransport(session);
        if (!(usual instanceof SMTPTransport)) throw new NoSuchProviderException("Only SMTP is supported");
        var encrypted = "smtps".equals(usual.getURLName().getProtocol());
        return new SMTPTransport(session, usual.getURLName(), encrypted ? "smtps" : "smtp", encrypted) {
            /** Chunked content would not be announced by the command that is checked. */
            @Override
            public boolean supportsExtension(String extension) {
                return !"CHUNKING".equalsIgnoreCase(extension) && super.supportsExtension(extension);
            }

            @Override
            protected void sendCommand(String command) throws MessagingException {
                if (!command.equals("DATA")) {
                    super.sendCommand(command);
                    return;
                }
                ExternalRequestGuard.dispatch(() -> {
                    super.sendCommand(command);
                    return null;
                });
            }
        };
    }

    /** Spring creates the mail sender from the settings of the installation. */
    @Component
    static class Installer implements BeanPostProcessor {
        @Override
        public Object postProcessAfterInitialization(@Nonnull Object bean, @Nonnull String beanName) {
            return bean instanceof JavaMailSenderImpl settings ? new GuardedMailSender(settings) : bean;
        }
    }
}
