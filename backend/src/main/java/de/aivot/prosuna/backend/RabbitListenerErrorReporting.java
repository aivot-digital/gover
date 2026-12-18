package de.aivot.prosuna.backend;

import jakarta.annotation.Nonnull;
import org.springframework.amqp.listener.ConditionalRejectingErrorHandler;
import org.springframework.amqp.rabbit.config.ContainerCustomizer;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Spring AMQP logs failed listener invocations only at WARN, which neither the Sentry Logback appender nor the error mail
 * reports, so they are logged at ERROR instead. The customizer applies to Spring Boot's default listener container
 * factory; custom factories must set it themselves.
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
            logger.error("Execution of Rabbit message listener failed.", t);
        }
    }
}
