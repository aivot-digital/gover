package de.aivot.prosuna.backend.plugins.core.v1.nodes.triggers.manual;

import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.user.services.UserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.web.PageableHandlerMethodArgumentResolver;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ManualTriggerControllerV1Test {
    private final JsonMapper previous = JsonMapperTestUtils.installMapper();
    private final UserService users = mock(UserService.class);
    private final ManualTriggerServiceV1 triggers = mock(ManualTriggerServiceV1.class);
    private final ManualTriggerControllerV1 controller = new ManualTriggerControllerV1(users, triggers);

    @AfterEach
    void restoreMapper() {
        JsonMapperTestUtils.restoreMapper(previous);
    }

    @ParameterizedTest
    @CsvSource({"/api/manual-triggers/3/,", "/api/manual-triggers/3/tests/7/, 7"})
    void routesLiveAndTestRequestsSeparately(String path, Integer claim) throws Exception {
        var user = new UserEntity().setId("staff");
        when(users.fromJWTOrThrow(null)).thenReturn(user);
        var mvc = MockMvcBuilders.standaloneSetup(controller)
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver()).build();
        when(triggers.view(user, 3, claim)).thenReturn(new ManualTriggerServiceV1.StartView("Auskunft", 4, "Telefon", null, "call", null));
        when(triggers.start(eq(user), eq(3), eq(claim), eq(new AuthoredElementValues()), isNull(), isNull()))
                .thenReturn(new ManualTriggerServiceV1.StartResult(9L));

        mvc.perform(get(path)).andExpect(status().isOk()).andExpect(content().json("""
                {"processName":"Auskunft","processVersion":4,"name":"Telefon","icon":"call"}
                """));
        mvc.perform(post(path + "derive/").contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isOk());
        verify(triggers).derive(user, 3, claim, new AuthoredElementValues(), null);
        mvc.perform(multipart(path + "start/").param("inputs", "{}"))
                .andExpect(status().isOk()).andExpect(content().json("{\"instanceId\":9}"));
    }

    @Test
    void passesSearchAndPageParametersAndDefaultsToTwelveOptions() throws Exception {
        var user = new UserEntity().setId("staff");
        when(users.fromJWTOrThrow(null)).thenReturn(user);
        var mvc = MockMvcBuilders.standaloneSetup(controller)
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver(), new PageableHandlerMethodArgumentResolver()).build();
        when(triggers.available(eq(user), any(), anyString())).thenAnswer(call -> Page.empty(call.getArgument(1)));
        mvc.perform(get("/api/manual-triggers/")).andExpect(status().isOk()).andExpect(content().json("{\"content\":[]}"));
        verify(triggers).available(user, PageRequest.of(0, 12), "");
        mvc.perform(get("/api/manual-triggers/").param("search", "Post").param("page", "2").param("size", "5"))
                .andExpect(status().isOk());
        verify(triggers).available(user, PageRequest.of(2, 5), "Post");
    }

    @Test
    void requiresMultipartPostForStart() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(controller)
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver()).build();
        mvc.perform(get("/api/manual-triggers/3/start/")).andExpect(status().isMethodNotAllowed());
        mvc.perform(post("/api/manual-triggers/3/start/").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnsupportedMediaType());
        verifyNoMoreInteractions(triggers);
    }

    @Test
    void rejectsMissingStaffAndInvalidInputBeforeStarting() throws Exception {
        when(users.fromJWTOrThrow(null)).thenThrow(ResponseException.unauthorized());
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(ResponseException.class,
                () -> controller.list(null, PageRequest.of(0, 12), "")).getStatus());
        var jwt = mock(Jwt.class);
        when(users.fromJWTOrThrow(jwt)).thenReturn(new UserEntity());
        for (String invalid : new String[]{"{", "null"}) {
            var error = assertThrows(ResponseException.class, () -> controller.start(jwt, 3, null, invalid, null, null));
            assertEquals(HttpStatus.BAD_REQUEST, error.getStatus());
            assertNull(error.getDetails());
        }
        verifyNoInteractions(triggers);
    }
}
