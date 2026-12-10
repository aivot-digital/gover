package de.aivot.prosuna.backend.process.configs;

import jakarta.annotation.Nonnull;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;

@Configuration
public class ProcessChangeHistoryConfiguration {
    /**
     * Replaces the Hibernate dialect of the entity manager factory before it initializes. Spring Boot offers no
     * customizer for the dialect, and the JPA transaction manager always takes the dialect of the factory.
     */
    @Bean
    public static BeanPostProcessor processChangeContextJpaDialectPostProcessor() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessBeforeInitialization(@Nonnull Object bean, @Nonnull String beanName) {
                if (bean instanceof LocalContainerEntityManagerFactoryBean factory) {
                    factory.setJpaDialect(new ProcessChangeContextJpaDialect());
                }
                return bean;
            }
        };
    }
}
