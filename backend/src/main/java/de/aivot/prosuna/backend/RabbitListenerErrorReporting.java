package de.aivot.prosuna.backend;

import io.sentry.Sentry;
import jakarta.annotation.Nonnull;
import org.springframework.amqp.listener.ConditionalRejectingErrorHandler;
import org.springframework.amqp.rabbit.config.ContainerCustomizer;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Spring AMQP logs failed listener invocations only at WARN, so the Sentry Logback appender does not report them.
 * The customizer applies to Spring Boot's default listener container factory; custom factories must set it themselves.
 */
@Configuration
public class RabbitListenerErrorReporting {
    @Bean
    @Nonnull
    public static ContainerCustomizer<SimpleMessageListenerContainer> sentryListenerErrorCustomizer() {
        return container -> container.setErrorHandler(new SentryReportingErrorHandler());
    }

    static class SentryReportingErrorHandler extends ConditionalRejectingErrorHandler {
        @Override
        protected void log(@Nonnull Throwable t) {
            super.log(t);
            Sentry.captureException(t);
        }
    }
}
