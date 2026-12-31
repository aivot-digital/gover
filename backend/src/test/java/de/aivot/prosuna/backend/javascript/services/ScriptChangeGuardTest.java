package de.aivot.prosuna.backend.javascript.services;

import de.aivot.prosuna.backend.javascript.exceptions.ScriptChangeRejectedException;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ScriptChangeGuardTest {
    private final List<String> steps = new ArrayList<>();

    @Test
    void savesPermittedChangesWithinTheAttemptAndPassesOnTheirFailure() throws Exception {
        var conflict = ResponseException.conflict("Bereits vorhanden");
        try (var ignored = ScriptChangeGuard.readOnly(change -> {
            steps.add("lock");
            change.run();
            return steps.add("commit");
        })) {
            assertThrows(ScriptChangeRejectedException.class, () -> ScriptChangeGuard.change(() -> steps.add("rejected")));
            try (var ignoredToo = ScriptChangeGuard.allowChanges()) {
                assertEquals("saved", ScriptChangeGuard.change(() -> {
                    steps.add("save");
                    return "saved";
                }));
                assertSame(conflict, assertThrows(ResponseException.class, () -> ScriptChangeGuard.change(() -> {
                    throw conflict;
                })));
            }
            assertThrows(ScriptChangeRejectedException.class, () -> ScriptChangeGuard.change(() -> steps.add("rejected")));
        }
        // A failed change leaves the attempt with its exception, so nothing of it is committed.
        assertEquals(List.of("lock", "save", "commit", "lock"), steps);
        assertEquals("direct", ScriptChangeGuard.change(() -> "direct"));
    }

    @Test
    void refusesPermittedChangesOnceTheTaskHasEnded() {
        try (var ignored = ScriptChangeGuard.readOnly(change -> false); var ignoredToo = ScriptChangeGuard.allowChanges()) {
            assertThrows(IllegalStateException.class, () -> ScriptChangeGuard.change(() -> steps.add("saved")));
        }
        assertEquals(List.of(), steps);
    }
}
