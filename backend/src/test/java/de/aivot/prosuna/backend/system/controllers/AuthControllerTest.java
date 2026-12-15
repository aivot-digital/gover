package de.aivot.prosuna.backend.system.controllers;

import de.aivot.prosuna.backend.core.exceptions.HttpConnectionException;
import de.aivot.prosuna.backend.core.services.HttpService;
import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.system.controllers.AuthController;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AuthControllerTest {
    @Mock
    private HttpService httpService;
    @Mock
    private CsrfTokenRepository csrfTokenRepository;
    @Mock
    private StringRedisTemplate redis;
    @Mock
    private ValueOperations<String, String> valueOperations;

    private AuthController controller;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        when(redis.opsForValue()).thenReturn(valueOperations);
        controller = new AuthController(httpService, csrfTokenRepository, redis);
        ReflectionTestUtils.setField(controller, "hostname", "https://prosuna.example.com");
        ReflectionTestUtils.setField(controller, "oidcHostname", "https://auth.example.com");
        ReflectionTestUtils.setField(controller, "oidcInternalHostname", "https://auth.example.com");
        ReflectionTestUtils.setField(controller, "oidcRealm", "prosuna");
        ReflectionTestUtils.setField(controller, "oidcClientId", "prosuna-client");
        ReflectionTestUtils.setField(controller, "oidcClientSecret", "prosuna-secret");
    }

    @Test
    void loginShouldStartPkceFlowWithoutSendingClientSecretToBrowser() throws Exception {
        var request = new MockHttpServletRequest();
        request.setServletPath("/api/auth/login");
        var response = new MockHttpServletResponse();

        controller.login(request, response, "/staff/dashboard");

        var location = response.getRedirectedUrl();
        assertNotNull(location);
        assertFalse(location.contains("client_secret"));

        var params = UriComponentsBuilder
                .fromUriString(location)
                .build()
                .getQueryParams();
        var state = params.getFirst("state");
        assertNotNull(state);
        assertFalse(state.isBlank());
        assertEquals("prosuna-client", params.getFirst("client_id"));
        assertEquals("https://prosuna.example.com/api/auth/oidc-callback", params.getFirst("redirect_uri"));
        assertEquals("code", params.getFirst("response_type"));
        assertEquals("openid profile email", URLDecoder.decode(params.getFirst("scope"), StandardCharsets.UTF_8));
        assertEquals("S256", params.getFirst("code_challenge_method"));
        assertNotNull(params.getFirst("code_challenge"));

        var authFlowCookie = findCookie(response, AuthController.AUTH_FLOW_COOKIE_NAME, "/api/auth/");
        assertNotNull(authFlowCookie);
        assertEquals(state, authFlowCookie.getValue());
        assertEquals(600, authFlowCookie.getMaxAge());
        assertTrue(authFlowCookie.getSecure());
        assertTrue(authFlowCookie.isHttpOnly());
        assertEquals("Lax", authFlowCookie.getAttribute("SameSite"));

        verify(valueOperations).set(
                eq("auth:pkce:" + state),
                argThat(value ->
                        value.contains("\"redirectUri\":\"https://prosuna.example.com/api/auth/oidc-callback\"") &&
                                value.contains("\"appUri\":\"/staff/dashboard\"") &&
                                value.contains("\"codeVerifier\":")
                ),
                eq(Duration.ofMinutes(10))
        );
    }

    @Test
    void loginSerializationFailureDoesNotExposeTechnicalDetails() throws Exception {
        var mapper = mock(JsonMapper.class);
        var cause = mock(JacksonException.class);
        when(cause.getMessage()).thenReturn("Internal serialization details");
        when(cause.getStackTrace()).thenReturn(new StackTraceElement[0]);
        when(mapper.writeValueAsString(any())).thenThrow(cause);
        var request = new MockHttpServletRequest();
        request.setServletPath("/api/auth/login");
        var response = new MockHttpServletResponse();

        var previousMapper = JsonMapperTestUtils.installMapper();
        try {
            ReflectionTestUtils.setField(JsonMapperFactory.class, "mapper", mapper);
            var exception = assertThrows(ResponseException.class, () -> controller.login(request, response, "/staff"));

            assertEquals("Die Anmeldung konnte nicht vorbereitet werden.", exception.getTitle());
            assertNull(exception.getDetails());
            assertSame(cause, exception.getCause());
            assertNull(response.getRedirectedUrl());
            verifyNoInteractions(valueOperations);
        } finally {
            JsonMapperTestUtils.restoreMapper(previousMapper);
        }
    }

    @Test
    void loginShouldAllowProsunaHostnameAppRedirectOrigin() throws Exception {
        var request = new MockHttpServletRequest();
        request.setServletPath("/api/auth/login");
        var response = new MockHttpServletResponse();

        controller.login(request, response, "https://prosuna.example.com/staff/dashboard");

        assertNotNull(response.getRedirectedUrl());
        verify(valueOperations).set(
                anyString(),
                argThat(value -> value.contains("\"appUri\":\"https://prosuna.example.com/staff/dashboard\"")),
                eq(Duration.ofMinutes(10))
        );
    }

    @Test
    void loginShouldRejectDisallowedAppRedirectBeforeStoringState() {
        var request = new MockHttpServletRequest();
        request.setServletPath("/api/auth/login");
        var response = new MockHttpServletResponse();

        assertThrows(ResponseException.class, () -> controller.login(request, response, "https://evil.example/dashboard"));

        assertNull(response.getRedirectedUrl());
        verify(valueOperations, never()).set(anyString(), anyString(), any(Duration.class));
        verifyNoInteractions(httpService);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/staff/dashboard?filter=A%20B#results",
            "https://prosuna.example.com:19443/staff/dashboard?filter=A%20B#results"
    })
    void callbackShouldValidateStateAndRedirectToConfiguredHttpsOrigin(String appUri) throws Exception {
        ReflectionTestUtils.setField(controller, "hostname", "https://prosuna.example.com:19443");
        when(valueOperations.getAndDelete("auth:pkce:state")).thenReturn("""
                {"codeVerifier":"verifier","redirectUri":"https://prosuna.example.com:19443/api/auth/oidc-callback","appUri":"%s"}
                """.formatted(appUri));

        var tokenResponse = mock(HttpResponse.class);
        when(tokenResponse.statusCode()).thenReturn(200);
        when(tokenResponse.body()).thenReturn("""
                {"access_token":"access-token","refresh_token":"refresh-token","expires_in":60,"refresh_expires_in":120}
                """);
        when(httpService.postFormUrlEncoded(
                eq(URI.create("https://auth.example.com/realms/prosuna/protocol/openid-connect/token")),
                argThat(payload ->
                        "authorization_code".equals(payload.get("grant_type")) &&
                                "prosuna-client".equals(payload.get("client_id")) &&
                                "prosuna-secret".equals(payload.get("client_secret")) &&
                                "authorization-code".equals(payload.get("code")) &&
                                "https://prosuna.example.com:19443/api/auth/oidc-callback".equals(payload.get("redirect_uri")) &&
                                "verifier".equals(payload.get("code_verifier"))
                )
        )).thenReturn(tokenResponse);

        var response = new MockHttpServletResponse();

        var modelAndView = controller.idpCallback(response, "state", "authorization-code", "state");

        assertEquals("redirect:https://prosuna.example.com:19443/staff/dashboard?filter=A%20B#results", modelAndView.getViewName());
        assertNotNull(findCookie(response, AuthController.ACCESS_COOKIE_NAME, "/api/"));
        assertNotNull(findCookie(response, AuthController.REFRESH_COOKIE_NAME, "/api/auth/"));
        assertClearsCookie(response, AuthController.AUTH_FLOW_COOKIE_NAME, "/api/auth/");
    }

    @Test
    void callbackShouldRejectDisallowedStoredAppRedirectWithoutTokenRequest() {
        when(valueOperations.getAndDelete("auth:pkce:state")).thenReturn("""
                {"codeVerifier":"verifier","redirectUri":"https://prosuna.example.com/api/auth/oidc-callback","appUri":"https://evil.example/dashboard"}
                """);

        var response = new MockHttpServletResponse();

        var modelAndView = controller.idpCallback(response, "state", "authorization-code", "state");

        assertCallbackError(
                modelAndView,
                response,
                400,
                "Weiterleitungsadresse nicht erlaubt",
                """
                        Die Anmeldung wurde vom Identitätsanbieter beantwortet, konnte aber wegen einer nicht erlaubten Weiterleitungsadresse nicht abgeschlossen werden.
                        Bitte melden Sie das Problem für eine Fehlerbehebung.
                        """,
                "/api/auth/login?app_uri=/staff"
        );
        verifyNoInteractions(httpService);
        assertClearsCookie(response, AuthController.AUTH_FLOW_COOKIE_NAME, "/api/auth/");
    }

    @Test
    void callbackShouldRejectMismatchedStateWithoutTokenRequest() {
        var response = new MockHttpServletResponse();

        var modelAndView = controller.idpCallback(response, "state", "code", "other-state");

        assertCallbackError(
                modelAndView,
                response,
                400,
                "Sicherheitsprüfung fehlgeschlagen",
                """
                        Die Sicherheitsprüfung der Anmeldung ist fehlgeschlagen.
                        Der sogenannte „state“-Wert stimmt nicht mehr mit der gestarteten Anmeldung überein.
                        Das kann zum Beispiel bei einem alten Browser-Tab oder einer parallel gestarteten Anmeldung passieren.
                        Bitte starten Sie die Anmeldung erneut.
                        """,
                "/api/auth/login?app_uri=/staff"
        );
        verify(valueOperations, never()).getAndDelete(anyString());
        verifyNoInteractions(httpService);
        assertClearsCookie(response, AuthController.AUTH_FLOW_COOKIE_NAME, "/api/auth/");
    }

    @Test
    void callbackShouldRejectExpiredStateWithoutTokenRequest() {
        when(valueOperations.getAndDelete("auth:pkce:state")).thenReturn(null);

        var response = new MockHttpServletResponse();

        var modelAndView = controller.idpCallback(response, "state", "code", "state");

        assertCallbackError(
                modelAndView,
                response,
                400,
                "Anmeldung abgelaufen",
                """
                        Die Anmeldung hat zu lange gedauert.
                        Aus Sicherheitsgründen kann diese Anmeldung nicht mehr fortgesetzt werden.
                        Bitte starten Sie die Anmeldung erneut.
                        """,
                "/api/auth/login?app_uri=/staff"
        );
        verifyNoInteractions(httpService);
        assertClearsCookie(response, AuthController.AUTH_FLOW_COOKIE_NAME, "/api/auth/");
    }

    @Test
    void callbackShouldReuseStoredAppRedirectWhenCodeIsMissing() {
        when(valueOperations.get("auth:pkce:state")).thenReturn("""
                {"codeVerifier":"verifier","redirectUri":"https://prosuna.example.com/api/auth/oidc-callback","appUri":"/staff/dashboard"}
                """);

        var response = new MockHttpServletResponse();

        var modelAndView = controller.idpCallback(response, "state", null, "state");

        assertCallbackError(
                modelAndView,
                response,
                400,
                "Kein Autorisierungscode erhalten",
                """
                        Bei der Anmeldung wurde kein erforderlicher Autorisierungscode zurückgegeben.
                        Deshalb konnte die Anmeldung nicht abgeschlossen werden.
                        Bitte starten Sie die Anmeldung erneut.
                        """,
                "/api/auth/login?app_uri=/staff/dashboard"
        );
        verifyNoInteractions(httpService);
        assertClearsCookie(response, AuthController.AUTH_FLOW_COOKIE_NAME, "/api/auth/");
    }

    @Test
    void callbackShouldNotShowRestartLinkWhenTokenRequestFails() throws Exception {
        when(valueOperations.getAndDelete("auth:pkce:state")).thenReturn("""
                {"codeVerifier":"verifier","redirectUri":"https://prosuna.example.com/api/auth/oidc-callback","appUri":"/staff/dashboard"}
                """);

        var tokenResponse = mock(HttpResponse.class);
        when(tokenResponse.statusCode()).thenReturn(500);
        when(httpService.postFormUrlEncoded(any(), any())).thenReturn(tokenResponse);

        var response = new MockHttpServletResponse();

        var modelAndView = controller.idpCallback(response, "state", "authorization-code", "state");

        assertCallbackError(
                modelAndView,
                response,
                500,
                "Die Anmeldung konnte nicht abgeschlossen werden. HTTP-Statuscode des Identitätsanbieters: 500",
                """
                        Die Antwort des Identitätsanbieters konnte bei der Anmeldung nicht korrekt verarbeitet werden.
                        Deshalb konnte die Anmeldung nicht abgeschlossen werden.
                        Bitte versuchen Sie die Anmeldung erneut.
                        Falls der Fehler weiterhin auftritt, melden Sie das Problem für eine Fehlerbehebung.
                        """,
                null
        );
        assertNull(findCookie(response, AuthController.ACCESS_COOKIE_NAME, "/api/"));
        assertNull(findCookie(response, AuthController.REFRESH_COOKIE_NAME, "/api/auth/"));
        assertClearsCookie(response, AuthController.AUTH_FLOW_COOKIE_NAME, "/api/auth/");
    }

    @Test
    void refreshShouldUseClientSecret() throws Exception {
        var tokenResponse = mock(HttpResponse.class);
        when(tokenResponse.statusCode()).thenReturn(200);
        when(tokenResponse.body()).thenReturn("""
                {"access_token":"access-token","refresh_token":"refresh-token","expires_in":60,"refresh_expires_in":120}
                """);
        when(httpService.postFormUrlEncoded(
                eq(URI.create("https://auth.example.com/realms/prosuna/protocol/openid-connect/token")),
                argThat(payload ->
                        "refresh_token".equals(payload.get("grant_type")) &&
                                "prosuna-client".equals(payload.get("client_id")) &&
                                "prosuna-secret".equals(payload.get("client_secret")) &&
                                "refresh-token".equals(payload.get("refresh_token"))
                )
        )).thenReturn(tokenResponse);

        var response = new MockHttpServletResponse();

        var authStatus = controller.refresh(response, "refresh-token");

        assertNotNull(authStatus);
        assertNotNull(findCookie(response, AuthController.ACCESS_COOKIE_NAME, "/api/"));
        assertNotNull(findCookie(response, AuthController.REFRESH_COOKIE_NAME, "/api/auth/"));
    }

    @Test
    void createCodeChallengeShouldUseS256() throws Exception {
        var challenge = AuthController.createCodeChallenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk");

        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", challenge);
    }

    @Test
    void logoutShouldPerformOidcLogoutAndClearCookies() throws Exception {
        var logoutResponse = mock(HttpResponse.class);
        when(logoutResponse.statusCode()).thenReturn(204);
        when(httpService.postFormUrlEncoded(
                eq(URI.create("https://auth.example.com/realms/prosuna/protocol/openid-connect/logout")),
                argThat(payload ->
                        "prosuna-client".equals(payload.get("client_id")) &&
                                "refresh-token".equals(payload.get("refresh_token")) &&
                                "prosuna-secret".equals(payload.get("client_secret"))
                )
        )).thenReturn(logoutResponse);

        var request = new MockHttpServletRequest();
        var response = new MockHttpServletResponse();

        controller.logout(request, response, "refresh-token");

        assertEquals(204, response.getStatus());
        assertClearsCookie(response, AuthController.ACCESS_COOKIE_NAME, "/api/");
        assertClearsCookie(response, AuthController.REFRESH_COOKIE_NAME, "/api/auth/");
        verify(csrfTokenRepository).saveToken(null, request, response);
        verify(httpService).postFormUrlEncoded(
                eq(URI.create("https://auth.example.com/realms/prosuna/protocol/openid-connect/logout")),
                argThat(payload ->
                        "prosuna-client".equals(payload.get("client_id")) &&
                                "refresh-token".equals(payload.get("refresh_token")) &&
                                "prosuna-secret".equals(payload.get("client_secret"))
                )
        );
    }

    @Test
    void logoutShouldClearCookiesWithoutOidcLogoutWhenRefreshCookieIsMissing() throws Exception {
        var request = new MockHttpServletRequest();
        var response = new MockHttpServletResponse();

        controller.logout(request, response, null);

        assertEquals(204, response.getStatus());
        assertClearsCookie(response, AuthController.ACCESS_COOKIE_NAME, "/api/");
        assertClearsCookie(response, AuthController.REFRESH_COOKIE_NAME, "/api/auth/");
        verify(csrfTokenRepository).saveToken(null, request, response);
        verifyNoInteractions(httpService);
    }

    @Test
    void logoutShouldClearCookiesWhenOidcLogoutFails() throws Exception {
        var logoutResponse = mock(HttpResponse.class);
        when(logoutResponse.statusCode()).thenReturn(400);
        when(httpService.postFormUrlEncoded(
                eq(URI.create("https://auth.example.com/realms/prosuna/protocol/openid-connect/logout")),
                argThat(payload -> "refresh-token".equals(payload.get("refresh_token")))
        )).thenReturn(logoutResponse);

        var request = new MockHttpServletRequest();
        var response = new MockHttpServletResponse();

        var exception = assertThrows(ResponseException.class, () -> controller.logout(request, response, "refresh-token"));
        assertEquals("Die Abmeldung beim Identitätsanbieter konnte nicht abgeschlossen werden.", exception.getTitle());
        assertNull(exception.getDetails());
        assertClearsCookie(response, AuthController.ACCESS_COOKIE_NAME, "/api/");
        assertClearsCookie(response, AuthController.REFRESH_COOKIE_NAME, "/api/auth/");
        verify(csrfTokenRepository).saveToken(null, request, response);
    }

    @Test
    void logoutConnectionFailurePreservesItsCauseWithoutExposingIt() throws Exception {
        var cause = new HttpConnectionException(new IOException("Internal connection details"));
        when(httpService.postFormUrlEncoded(any(URI.class), any())).thenThrow(cause);
        var request = new MockHttpServletRequest();
        var response = new MockHttpServletResponse();

        var exception = assertThrows(ResponseException.class, () -> controller.logout(request, response, "refresh-token"));

        assertEquals("Die Abmeldung beim Identitätsanbieter konnte nicht abgeschlossen werden.", exception.getTitle());
        assertNull(exception.getDetails());
        assertSame(cause, exception.getCause());
        assertClearsCookie(response, AuthController.ACCESS_COOKIE_NAME, "/api/");
        assertClearsCookie(response, AuthController.REFRESH_COOKIE_NAME, "/api/auth/");
        verify(csrfTokenRepository).saveToken(null, request, response);
    }

    private static Cookie findCookie(
            MockHttpServletResponse response,
            String name,
            String path
    ) {
        return Arrays
                .stream(response.getCookies())
                .filter(candidate -> name.equals(candidate.getName()))
                .filter(candidate -> path.equals(candidate.getPath()))
                .findFirst()
                .orElse(null);
    }

    private static void assertCallbackError(
            ModelAndView modelAndView,
            MockHttpServletResponse response,
            int status,
            String message,
            String description,
            String restartLoginUrl
    ) {
        assertEquals("auth/oidc-callback-error", modelAndView.getViewName());
        assertEquals(status, response.getStatus());
        assertEquals(message, modelAndView.getModel().get("message"));
        assertEquals(description, modelAndView.getModel().get("description"));
        assertEquals(restartLoginUrl, modelAndView.getModel().get("restartLoginUrl"));
    }

    private static void assertClearsCookie(
            MockHttpServletResponse response,
            String name,
            String path
    ) {
        var cookie = findCookie(response, name, path);

        assertNotNull(cookie);
        assertEquals("", cookie.getValue());
        assertEquals(0, cookie.getMaxAge());
        assertTrue(cookie.getSecure());
        assertTrue(cookie.isHttpOnly());
    }
}
