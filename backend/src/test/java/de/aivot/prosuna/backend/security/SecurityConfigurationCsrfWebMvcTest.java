package de.aivot.prosuna.backend.security;

import de.aivot.prosuna.backend.security.reporting.CspReportController;
import de.aivot.prosuna.backend.system.controllers.AuthController;
import de.aivot.prosuna.backend.user.entities.UserApiKeyEntity;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.user.repositories.UserApiKeyRepository;
import de.aivot.prosuna.backend.user.repositories.UserRepository;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.OAuth2ResourceServerAutoConfiguration;
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.web.OAuth2ResourceServerWebSecurityAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.DefaultCsrfToken;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = SecurityConfigurationCsrfWebMvcTest.TestController.class,
        excludeAutoConfiguration = {
                OAuth2ResourceServerAutoConfiguration.class,
                OAuth2ResourceServerWebSecurityAutoConfiguration.class
        }
)
@ContextConfiguration(classes = SecurityConfigurationCsrfWebMvcTest.TestController.class)
@Import({
        SecurityConfiguration.class,
        RedisCsrfTokenRepository.class,
        CsrfResponseHeaderFilter.class
})
class SecurityConfigurationCsrfWebMvcTest {
    private static final String ACCESS_TOKEN = "staff-access-token";
    private static final String CSRF_ID = "csrf-id";
    private static final String API_KEY = ApiKeyJwtDecoder.API_KEY_PREFIX + "test-key";
    private static final String API_KEY_USER_ID = "00000000-0000-0000-0000-000000000001";

    @Autowired
    private WebApplicationContext applicationContext;

    @Autowired
    private FilterChainProxy springSecurityFilterChain;

    private MockMvc mockMvc;

    @MockitoBean
    private StringRedisTemplate redis;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @MockitoBean
    private UserApiKeyRepository userApiKeyRepository;

    @MockitoBean
    private UserRepository userRepository;

    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> valueOperations = mock(ValueOperations.class);

    @BeforeEach
    void setUp() {
        // Register the chain so the CSRF response filter runs at its configured security-filter position
        mockMvc = MockMvcBuilders.webAppContextSetup(applicationContext)
                .addFilters(springSecurityFilterChain)
                .build();
        when(redis.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("csrf:token:" + CSRF_ID)).thenReturn("stored-csrf-token");
        when(jwtDecoder.decode(ACCESS_TOKEN)).thenReturn(Jwt
                .withTokenValue(ACCESS_TOKEN)
                .header("alg", "none")
                .subject("staff-user")
                .claim("realm_access", Map.of("roles", List.of("user")))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build());
        when(userApiKeyRepository.findByKeyHashOfActiveUser(ApiKeyJwtDecoder.hash(API_KEY))).thenReturn(Optional.of(new UserApiKeyEntity()
                .setId(1)
                .setName("Test")
                .setCreated(Instant.now())
                .setUserId(API_KEY_USER_ID)
                .setExpiration(Instant.now().plusSeconds(60))
                .setKeyHash(ApiKeyJwtDecoder.hash(API_KEY))));
    }

    @Test
    void rejectsStateChangingRequestsWithAccessCookieWithoutCsrfToken() throws Exception {
        mockMvc
                .perform(post("/api/csrf-test/")
                        .cookie(accessCookie(), csrfCookie()))
                .andExpect(status().isForbidden());
    }

    @Test
    void acceptsStateChangingRequestsWithAccessCookieAndCsrfToken() throws Exception {
        mockMvc
                .perform(post("/api/csrf-test/")
                        .cookie(accessCookie(), csrfCookie())
                        .header(RedisCsrfTokenRepository.HEADER_NAME, createMaskedCsrfToken()))
                .andExpect(status().isOk());
    }

    @Test
    void acceptsSafeRequestsWithAccessCookieWithoutCsrfToken() throws Exception {
        mockMvc
                .perform(get("/api/csrf-test/")
                        .cookie(accessCookie(), csrfCookie()))
                .andExpect(status().isOk());
    }

    @Test
    void rejectsStateChangingRequestsWithAccessCookieAndWrongCsrfToken() throws Exception {
        mockMvc
                .perform(post("/api/csrf-test/")
                        .cookie(accessCookie(), csrfCookie())
                        .header(RedisCsrfTokenRepository.HEADER_NAME, "wrong-csrf-token"))
                .andExpect(status().isForbidden());
    }

    @Test
    void keepsPublicEndpointsExcludedFromCsrfProtection() throws Exception {
        mockMvc
                .perform(post("/api/public/csrf-test/")
                        .cookie(accessCookie()))
                .andExpect(status().isOk());
    }

    @Test
    void passesBearerTokensThatAreNoApiKeysToPublicEndpoints() throws Exception {
        // Webhook triggers check their own bearer tokens, so the token must not be decoded as a JWT and rejected.
        mockMvc
                .perform(post("/api/public/csrf-test/")
                        .header("Authorization", "Bearer webhook-token"))
                .andExpect(status().isOk());

        verify(jwtDecoder, never()).decode("webhook-token");
    }

    @Test
    void acceptsCspReportsWithoutAuthenticatingCookiesOrAccessingRedis() throws Exception {
        mockMvc.perform(post(CspReportController.PATH)
                        .cookie(new Cookie(AuthController.ACCESS_COOKIE_NAME, "stale-token")))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist(RedisCsrfTokenRepository.HEADER_NAME));

        verifyNoInteractions(redis, jwtDecoder);
    }

    @Test
    void acceptsStateChangingRequestsWithApiKeyWithoutCsrfTokenAsTheKeyUser() throws Exception {
        mockMvc
                .perform(post("/api/csrf-test/")
                        .header("Authorization", "Bearer " + API_KEY))
                .andExpect(status().isOk())
                .andExpect(content().string(API_KEY_USER_ID));
    }

    @Test
    void acceptsApiKeyAfterSeveralSpaces() throws Exception {
        mockMvc
                .perform(post("/api/csrf-test/")
                        .header("Authorization", "Bearer   " + API_KEY))
                .andExpect(status().isOk())
                .andExpect(content().string(API_KEY_USER_ID));
    }

    @Test
    void prefersApiKeyAfterSeveralSpacesOverAccessCookie() throws Exception {
        mockMvc
                .perform(post("/api/csrf-test/")
                        .cookie(accessCookie(), csrfCookie())
                        .header("Authorization", "Bearer   " + API_KEY))
                .andExpect(status().isOk())
                .andExpect(content().string(API_KEY_USER_ID));
    }

    @Test
    void rejectsUnknownApiKeyInsteadOfFallingBackToAccessCookie() throws Exception {
        // The API key exempts the request from CSRF protection, so the cookie must not authenticate it instead
        mockMvc
                .perform(post("/api/csrf-test/")
                        .cookie(accessCookie(), csrfCookie())
                        .header("Authorization", "Bearer " + ApiKeyJwtDecoder.API_KEY_PREFIX + "unknown"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void issuesCsrfTokenForAccessCookieRequests() throws Exception {
        mockMvc
                .perform(get("/api/csrf-test/")
                        .cookie(accessCookie(), csrfCookie()))
                .andExpect(status().isOk())
                .andExpect(header().exists(RedisCsrfTokenRepository.HEADER_NAME));
    }

    @Test
    void issuesNoCsrfTokenForApiKeyRequests() throws Exception {
        // API clients usually keep no cookies, so every request would store another unused token in Redis
        mockMvc
                .perform(get("/api/csrf-test/")
                        .header("Authorization", "Bearer " + API_KEY))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist(RedisCsrfTokenRepository.HEADER_NAME));

        verifyNoInteractions(redis);
    }

    @Test
    void rejectsApiKeyFromAccessCookie() throws Exception {
        mockMvc
                .perform(get("/api/csrf-test/")
                        .cookie(new Cookie(AuthController.ACCESS_COOKIE_NAME, API_KEY)))
                .andExpect(status().isUnauthorized());
    }

    // OP#1622
    @Test
    void letsUnauthenticatedCallersReceiveTheErrorOfTheirRequest() throws Exception {
        // An exception that no handler turns into a response is forwarded to the error page. Without access to it, a
        // public endpoint answered an anonymous caller with an empty 401 instead of the server error.
        mockMvc
                .perform(get("/error").with(request -> {
                    request.setDispatcherType(DispatcherType.ERROR);
                    request.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, 500);
                    request.setAttribute(RequestDispatcher.ERROR_REQUEST_URI, "/api/public/csrf-test/");
                    return request;
                }))
                .andExpect(status().isInternalServerError());
    }

    @Test
    void keepsTheErrorPageClosedToDirectRequests() throws Exception {
        mockMvc
                .perform(get("/error"))
                .andExpect(status().isUnauthorized());
    }

    @ParameterizedTest
    @CsvSource({"true, false, 200", "false, false, 403", "true, true, 403"})
    void acceptsAccessTokensOnlyOfActiveAccounts(boolean enabled, boolean deletedInIdp, int expectedStatus) throws Exception {
        when(userRepository.findById("staff-user")).thenReturn(Optional.of(new UserEntity()
                .setId("staff-user")
                .setEnabled(enabled)
                .setDeletedInIdp(deletedInIdp)));

        mockMvc
                .perform(get("/api/csrf-test/")
                        .cookie(accessCookie(), csrfCookie()))
                .andExpect(status().is(expectedStatus));
    }

    @Test
    void acceptsAccessTokensOfAccountsNotImportedYet() throws Exception {
        when(userRepository.findById("staff-user")).thenReturn(Optional.empty());

        mockMvc
                .perform(get("/api/csrf-test/")
                        .cookie(accessCookie(), csrfCookie()))
                .andExpect(status().isOk());
    }

    @Test
    void keepsPublicEndpointsReachableWithAccessCookieOfDisabledAccount() throws Exception {
        when(userRepository.findById("staff-user")).thenReturn(Optional.of(new UserEntity()
                .setId("staff-user")
                .setEnabled(false)
                .setDeletedInIdp(false)));

        mockMvc
                .perform(post("/api/public/csrf-test/")
                        .cookie(accessCookie()))
                .andExpect(status().isOk());
    }

    /**
     * Masks the stored token like the CSRF token that the backend hands out in the response header, which the frontend
     * sends back unchanged.
     */
    private static String createMaskedCsrfToken() {
        var request = new MockHttpServletRequest();
        new XorCsrfTokenRequestAttributeHandler().handle(
                request,
                new MockHttpServletResponse(),
                () -> new DefaultCsrfToken(
                        RedisCsrfTokenRepository.HEADER_NAME,
                        RedisCsrfTokenRepository.PARAMETER_NAME,
                        "stored-csrf-token"
                )
        );
        return ((CsrfToken) request.getAttribute(CsrfToken.class.getName())).getToken();
    }

    private static Cookie accessCookie() {
        return new Cookie(AuthController.ACCESS_COOKIE_NAME, ACCESS_TOKEN);
    }

    private static Cookie csrfCookie() {
        return new Cookie(RedisCsrfTokenRepository.COOKIE_NAME, CSRF_ID);
    }

    @RestController
    static class TestController {
        @GetMapping("/api/csrf-test/")
        public String read() {
            return "read";
        }

        @PostMapping("/api/csrf-test/")
        public String change(@AuthenticationPrincipal Jwt jwt) {
            return jwt.getSubject();
        }

        @PostMapping("/api/public/csrf-test/")
        public String changePublic() {
            return "changed";
        }

        @PostMapping(CspReportController.PATH)
        public String reportCsp() {
            return "accepted";
        }
    }
}
