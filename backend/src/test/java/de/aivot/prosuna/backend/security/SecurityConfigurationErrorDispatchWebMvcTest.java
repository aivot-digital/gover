package de.aivot.prosuna.backend.security;

import de.aivot.prosuna.backend.user.repositories.UserApiKeyRepository;
import de.aivot.prosuna.backend.user.repositories.UserRepository;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.RequestDispatcher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.OAuth2ResourceServerAutoConfiguration;
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.web.OAuth2ResourceServerWebSecurityAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * MockMvc does not forward unhandled exceptions to the error page, so these tests send the forward that the servlet
 * container would send.
 */
@WebMvcTest(
        excludeAutoConfiguration = {
                OAuth2ResourceServerAutoConfiguration.class,
                OAuth2ResourceServerWebSecurityAutoConfiguration.class
        }
)
@ContextConfiguration(classes = {
        SecurityConfiguration.class,
        RedisCsrfTokenRepository.class,
        CsrfResponseHeaderFilter.class
})
class SecurityConfigurationErrorDispatchWebMvcTest {
    private static final String INTERNAL_DETAIL = "ERROR: unsupported Unicode escape sequence";

    @Autowired
    private WebApplicationContext applicationContext;

    @Autowired
    private FilterChainProxy springSecurityFilterChain;

    private MockMvc mockMvc;

    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> valueOperations = mock(ValueOperations.class);

    @MockitoBean
    private StringRedisTemplate redis;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @MockitoBean
    private UserApiKeyRepository userApiKeyRepository;

    @MockitoBean
    private UserRepository userRepository;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(applicationContext)
                .addFilters(springSecurityFilterChain)
                .build();
        when(redis.opsForValue()).thenReturn(valueOperations);
    }

    @Test
    void answersUnhandledErrorOfAnonymousRequestWithStatusOnly() throws Exception {
        var body = mockMvc
                .perform(post("/error")
                        .with(forwardedUnhandledException())
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isInternalServerError())
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(JsonMapper.shared().readValue(body, Map.class))
                .containsOnlyKeys("timestamp", "status", "error")
                .containsEntry("status", 500)
                .containsEntry("error", "Internal Server Error");
    }

    @Test
    void rendersUnhandledErrorForBrowsersWithoutInternalDetails() throws Exception {
        mockMvc
                .perform(get("/error")
                        .with(forwardedUnhandledException())
                        .accept(MediaType.TEXT_HTML))
                .andExpect(status().isInternalServerError())
                .andExpect(content().string(not(containsString(INTERNAL_DETAIL))))
                .andExpect(content().string(not(containsString(IllegalStateException.class.getName()))));
    }

    @Test
    void keepsDirectRequestsToErrorControllerAuthenticated() throws Exception {
        mockMvc
                .perform(get("/error"))
                .andExpect(status().isUnauthorized());
    }

    /**
     * Sets the attributes Tomcat sets when it forwards an exception that escaped the dispatcher servlet, such as the
     * rejected payload of a public webhook call.
     */
    private static RequestPostProcessor forwardedUnhandledException() {
        return request -> {
            request.setDispatcherType(DispatcherType.ERROR);
            request.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, 500);
            request.setAttribute(RequestDispatcher.ERROR_REQUEST_URI, "/api/public/webhook/process/hook/json/");
            request.setAttribute(RequestDispatcher.ERROR_MESSAGE, INTERNAL_DETAIL);
            request.setAttribute(RequestDispatcher.ERROR_EXCEPTION, new IllegalStateException(INTERNAL_DETAIL));
            return request;
        };
    }
}
