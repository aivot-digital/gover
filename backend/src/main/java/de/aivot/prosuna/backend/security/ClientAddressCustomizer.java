package de.aivot.prosuna.backend.security;

import jakarta.annotation.Nonnull;
import org.apache.catalina.valves.RemoteIpValve;
import org.springframework.boot.tomcat.autoconfigure.TomcatServerProperties;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.stereotype.Component;

/**
 * Lets {@code request.getRemoteAddr()} return the client address behind reverse proxies. Tomcat reads
 * {@code X-Forwarded-For} from the end and stops at the first address that is not a trusted proxy, so entries that a
 * client sends itself are ignored. Clients with a private address look like trusted proxies, so they can still claim
 * another address if the reverse proxy extends their header instead of replacing it.
 * <p>
 * Spring Boot already does this on Kubernetes. {@code server.forward-headers-strategy=native} would do it everywhere,
 * but also apply {@code X-Forwarded-Proto}. The backend would then send its own HSTS policy including all subdomains,
 * although the reverse proxy is responsible for it.
 */
@Component
public class ClientAddressCustomizer implements WebServerFactoryCustomizer<TomcatServletWebServerFactory> {
    private final TomcatServerProperties.Remoteip properties;

    public ClientAddressCustomizer(TomcatServerProperties tomcatProperties) {
        this.properties = tomcatProperties.getRemoteip();
    }

    @Override
    public void customize(@Nonnull TomcatServletWebServerFactory factory) {
        // The customizer of Spring Boot has a higher precedence, so its valve is already present.
        if (factory.getEngineValves().stream().anyMatch(RemoteIpValve.class::isInstance)) {
            return;
        }

        var valve = new RemoteIpValve();
        valve.setProtocolHeader(null);
        valve.setInternalProxies(properties.getInternalProxies());
        valve.setTrustedProxies(properties.getTrustedProxies());
        factory.addEngineValves(valve);
    }
}
