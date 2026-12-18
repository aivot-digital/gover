package de.aivot.prosuna.backend.process.models;

import de.aivot.prosuna.backend.process.enums.ProcessChangeActorType;
import de.aivot.prosuna.backend.user.services.UserService;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.HandlerMapping;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;

/**
 * Who changes a process model and which user action a change belongs to. The database trigger
 * {@code fun_record_process_change} reads these values from transaction-local settings and stores them with each entry
 * of the change history.
 */
public record ProcessChangeContext(
        @Nonnull UUID changeSetId,
        @Nonnull ProcessChangeActorType actorType,
        @Nullable String actorId,
        @Nullable String requestRoute
) {
    private static final String CHANGE_SET_ID_ATTRIBUTE = ProcessChangeContext.class.getName() + ".changeSetId";

    /**
     * Resolves the context of the current thread. All transactions of one request share a change set, because a single
     * user action such as creating a draft saves the version, its process elements and its connections separately.
     */
    @Nonnull
    public static ProcessChangeContext current() {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)) {
            // Background work has no request: each transaction is a change set of its own.
            return new ProcessChangeContext(UUID.randomUUID(), ProcessChangeActorType.SYSTEM, null, null);
        }

        var request = attributes.getRequest();
        var changeSetId = (UUID) request.getAttribute(CHANGE_SET_ID_ATTRIBUTE);
        if (changeSetId == null) {
            changeSetId = UUID.randomUUID();
            request.setAttribute(CHANGE_SET_ID_ATTRIBUTE, changeSetId);
        }

        var authentication = SecurityContextHolder.getContext().getAuthentication();
        var userId = authentication != null && authentication.getPrincipal() instanceof Jwt jwt ?
                UserService.getIdFromJWT(jwt) : null;

        return new ProcessChangeContext(
                changeSetId,
                userId != null ? ProcessChangeActorType.USER : ProcessChangeActorType.UNATTRIBUTED,
                userId,
                route(request)
        );
    }

    /**
     * Hands the context to the database for the current transaction only, so pooled connections never carry it into
     * another request.
     */
    public void applyTo(@Nonnull Connection connection) throws SQLException {
        try (var statement = connection.prepareStatement("""
                select set_config('prosuna.change_set_id', ?, true),
                       set_config('prosuna.actor_type', ?, true),
                       set_config('prosuna.actor_id', ?, true),
                       set_config('prosuna.request_route', ?, true)
                """)) {
            statement.setString(1, changeSetId.toString());
            statement.setString(2, actorType.name());
            // An empty setting counts as missing in the trigger.
            statement.setString(3, actorId != null ? actorId : "");
            statement.setString(4, requestRoute != null ? requestRoute : "");
            statement.execute();
        }
    }

    @Nonnull
    private static String route(@Nonnull HttpServletRequest request) {
        // The mapped pattern (e.g. "/api/process-nodes/{id}/") groups requests without the IDs of the concrete call.
        var pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        return request.getMethod() + " " + (pattern != null ? pattern : request.getRequestURI());
    }
}
