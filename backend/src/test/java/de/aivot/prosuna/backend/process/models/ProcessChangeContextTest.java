package de.aivot.prosuna.backend.process.models;

import de.aivot.prosuna.backend.process.enums.ProcessChangeActorType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.HandlerMapping;

import static org.junit.jupiter.api.Assertions.*;

class ProcessChangeContextTest {
    @AfterEach
    void clearRequest() {
        RequestContextHolder.resetRequestAttributes();
        SecurityContextHolder.clearContext();
    }

    @Test
    void attributesARequestToTheStaffMemberOfTheToken() {
        var request = new MockHttpServletRequest("PUT", "/api/process-nodes/17/");
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/process-nodes/{id}/");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        var jwt = Jwt.withTokenValue("token").header("alg", "none").claim("sub", "user-1").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));

        var first = ProcessChangeContext.current();
        var second = ProcessChangeContext.current();

        assertEquals(ProcessChangeActorType.USER, first.actorType());
        assertEquals("user-1", first.actorId());
        assertEquals("PUT /api/process-nodes/{id}/", first.requestRoute());
        assertEquals(first.changeSetId(), second.changeSetId());
    }

    @Test
    void marksRequestsWithoutStaffMemberAsUnattributed() {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest("POST", "/api/public/forms/")));

        var context = ProcessChangeContext.current();

        assertEquals(ProcessChangeActorType.UNATTRIBUTED, context.actorType());
        assertNull(context.actorId());
        // Without a mapped pattern, the path of the request stands in for it.
        assertEquals("POST /api/public/forms/", context.requestRoute());
    }

    @Test
    void attributesWorkOutsideRequestsToTheSystem() {
        var first = ProcessChangeContext.current();
        var second = ProcessChangeContext.current();

        assertEquals(ProcessChangeActorType.SYSTEM, first.actorType());
        assertNull(first.actorId());
        assertNull(first.requestRoute());
        assertNotEquals(first.changeSetId(), second.changeSetId());
    }
}
