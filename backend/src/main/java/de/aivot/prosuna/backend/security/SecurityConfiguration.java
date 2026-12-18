package de.aivot.prosuna.backend.security;

import de.aivot.prosuna.backend.security.reporting.CspReportController;
import de.aivot.prosuna.backend.system.controllers.AuthController;
import de.aivot.prosuna.backend.user.repositories.UserApiKeyRepository;
import de.aivot.prosuna.backend.user.repositories.UserRepository;
import de.aivot.prosuna.backend.user.services.UserService;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.annotation.Nonnull;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthenticatedAuthorizationManager;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManagers;
import org.springframework.security.authorization.AuthorizationResult;
import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.AndRequestMatcher;
import org.springframework.security.web.util.matcher.NegatedRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

import java.util.*;
import java.util.function.Supplier;
import java.util.stream.Stream;

@Configuration
@EnableWebSecurity
public class SecurityConfiguration {
    /**
     * State-changing requests that need a CSRF token: every unsafe method except for the anonymous public endpoints, the
     * actuator and requests authenticated by an API key in the authorization header.
     */
    private static final RequestMatcher CSRF_PROTECTION_MATCHER = new AndRequestMatcher(
            CsrfFilter.DEFAULT_CSRF_MATCHER,
            new NegatedRequestMatcher(new OrRequestMatcher(
                    PathPatternRequestMatcher.withDefaults().matcher("/api/public/**"),
                    PathPatternRequestMatcher.withDefaults().matcher("/api/actuator/**"),
                    request -> ApiKeyJwtDecoder.resolveApiKey(request) != null
            ))
    );

    /**
     * Anonymous monitoring requests: the overall status, the Kubernetes probes and the Prometheus scrape. The actuator
     * only listens on the internal management port, so these paths are not reachable through the main server port. HEAD
     * is allowed as well as GET, because external monitors may use it.
     */
    static final RequestMatcher MONITORING_REQUESTS = new OrRequestMatcher(
            Stream.of(
                            "/api/actuator/health",
                            "/api/actuator/health/liveness",
                            "/api/actuator/health/readiness",
                            "/api/actuator/prometheus"
                    )
                    .flatMap(path -> Stream.<RequestMatcher>of(
                            PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.GET, path),
                            PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.HEAD, path)
                    ))
                    .toList()
    );

    // Same-origin browser reports can carry a stale access cookie. Collect them without involving the session.
    static final RequestMatcher CSP_REPORT_REQUEST = PathPatternRequestMatcher.withDefaults()
            .matcher(HttpMethod.POST, CspReportController.PATH);

    private final RedisCsrfTokenRepository csrfTokenRepository;
    private final CsrfResponseHeaderFilter csrfResponseHeaderFilter;
    private final JwtDecoder jwtDecoder;
    private final UserApiKeyRepository userApiKeyRepository;
    private final UserRepository userRepository;
    private final ObjectProvider<MeterRegistry> meterRegistry;

    @Autowired
    public SecurityConfiguration(
            RedisCsrfTokenRepository csrfTokenRepository,
            CsrfResponseHeaderFilter csrfResponseHeaderFilter,
            JwtDecoder jwtDecoder,
            // Lazy, so slice tests that import this configuration without JPA repositories still start
            @Lazy UserApiKeyRepository userApiKeyRepository,
            @Lazy UserRepository userRepository,
            // Not lazy like the repository: a proxy of the concrete MeterRegistry class would break its internal calls.
            // Slice tests without metrics fall back to a local registry.
            ObjectProvider<MeterRegistry> meterRegistry
    ) {
        this.csrfTokenRepository = csrfTokenRepository;
        this.csrfResponseHeaderFilter = csrfResponseHeaderFilter;
        this.jwtDecoder = jwtDecoder;
        this.userApiKeyRepository = userApiKeyRepository;
        this.userRepository = userRepository;
        this.meterRegistry = meterRegistry;
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
                .csrf(csrf -> csrf
                        .csrfTokenRepository(csrfTokenRepository)
                        // The resource server exempts every request that carries a bearer token from CSRF protection,
                        // because bearer tokens are usually sent in a header. Prosuna reads the staff token from the
                        // access cookie, which browsers attach automatically, so these requests need CSRF protection.
                        // The resource server adds its exemption to the configured matcher, so the matcher of the
                        // filter is replaced after all configurers ran.
                        .withObjectPostProcessor(new ObjectPostProcessor<CsrfFilter>() {
                            @Override
                            public <O extends CsrfFilter> O postProcess(O filter) {
                                filter.setRequireCsrfProtectionMatcher(CSRF_PROTECTION_MATCHER);
                                return filter;
                            }
                        })
                )

                .authorizeHttpRequests(
                        requests -> requests
                                // The servlet container forwards unhandled exceptions to Spring Boot's error
                                // controller. Without this, anonymous requests such as public webhook calls would
                                // answer with 401 instead of the error status. Direct requests to /error stay
                                // authenticated, and application.yml keeps internal details out of the error body.
                                .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                                .requestMatchers("/api/public/**").permitAll()
                                .requestMatchers(MONITORING_REQUESTS).permitAll()
                                .requestMatchers("/api/auth/login").permitAll()
                                .requestMatchers("/api/auth/refresh").permitAll()
                                .requestMatchers("/api/auth/logout").permitAll()
                                .requestMatchers("/api/auth/oidc-callback").permitAll()
                                .anyRequest().access(AuthorizationManagers.allOf(
                                        AuthenticatedAuthorizationManager.authenticated(),
                                        this::authorizeActiveAccount
                                ))
                )

                .oauth2ResourceServer(resourceServer -> resourceServer.jwt(jwt -> jwt
                        .decoder(new ApiKeyJwtDecoder(jwtDecoder, userApiKeyRepository, meterRegistry.getIfAvailable(SimpleMeterRegistry::new)))
                ))

                .addFilterAfter(csrfResponseHeaderFilter, CsrfFilter.class);

        return http.build();
    }

    /**
     * Rejects requests of disabled or deleted accounts, whose access tokens stay valid until they expire. Permission
     * checks read the user ID from the token, so this cannot rely on {@link UserService#fromJWT}. The check lives here
     * rather than in the token decoder, so such an access cookie still reaches the public and sign-in endpoints. Accounts
     * that were not imported yet pass: they hold no permissions, and their import in {@code fromJWT} checks them.
     */
    @Nonnull
    private AuthorizationResult authorizeActiveAccount(@Nonnull Supplier<? extends Authentication> authentication,
                                                       @Nonnull RequestAuthorizationContext context) {
        if (!(authentication.get() instanceof JwtAuthenticationToken token)) {
            return new AuthorizationDecision(true);
        }
        var userId = UserService.getIdFromJWT(token.getToken());
        return new AuthorizationDecision(userId == null || userRepository
                .findById(userId)
                .map(UserService::isActiveAccount)
                .orElse(true));
    }

    @Bean
    public BearerTokenResolver bearerTokenResolver(@Nonnull JwtDecoder decoder) {
        return new BearerResolver(AuthController.ACCESS_COOKIE_NAME, decoder);
    }

    private record BearerResolver(@Nonnull String cookieName,
                                  @Nonnull JwtDecoder decoder) implements BearerTokenResolver {
        @Override
        public String resolve(@Nonnull HttpServletRequest request) {
            if (CSP_REPORT_REQUEST.matches(request)) {
                return null;
            }

            // An API key in the header wins over the access cookie, so the CSRF exemption of API key requests can
            // never apply to a request that is authenticated by the cookie
            var apiKey = ApiKeyJwtDecoder.resolveApiKey(request);
            if (apiKey != null) {
                return apiKey;
            }

            Cookie[] cookies = request.getCookies();

            if (cookies == null) {
                return null;
            }

            return Arrays
                    .stream(cookies)
                    .filter(cookie -> cookie.getName().equals(cookieName))
                    .map(Cookie::getValue)
                    .findFirst()
                    // API keys are only accepted from the authorization header, never from the access cookie
                    .filter(token -> !token.startsWith(ApiKeyJwtDecoder.API_KEY_PREFIX))
                    .orElse(null);
        }
    }
}
