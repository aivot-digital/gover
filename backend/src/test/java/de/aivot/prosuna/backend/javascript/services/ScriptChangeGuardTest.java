package de.aivot.prosuna.backend.javascript.services;

import de.aivot.prosuna.backend.javascript.exceptions.ScriptChangeRejectedException;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentSetEntity;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceAttachmentSetRepository;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentSetService;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class ScriptChangeGuardTest {
    private final List<String> steps = new ArrayList<>();

    @Test
    void savesPermittedChangesWithinTheAttemptAndPassesOnTheirFailure() {
        var failure = new IllegalArgumentException("Nicht speicherbar");
        try (var ignored = ScriptChangeGuard.readOnly(change -> {
            steps.add("lock");
            change.run();
            return steps.add("commit");
        })) {
            assertThrows(ScriptChangeRejectedException.class, ScriptChangeGuard::requireChangesAllowed);
            // The element itself saves its data without the attempt, e.g. the attachments that it creates.
            assertEquals("element", ScriptChangeGuard.save(() -> "element"));
            try (var ignoredToo = ScriptChangeGuard.allowChanges()) {
                ScriptChangeGuard.requireChangesAllowed();
                assertEquals("saved", ScriptChangeGuard.save(() -> {
                    steps.add("save");
                    return "saved";
                }));
                assertSame(failure, assertThrows(IllegalArgumentException.class, () -> ScriptChangeGuard.save(() -> {
                    throw failure;
                })));
            }
            assertThrows(ScriptChangeRejectedException.class, ScriptChangeGuard::requireChangesAllowed);
        }
        // A failed change leaves the attempt with its exception, so nothing of it is committed.
        assertEquals(List.of("lock", "save", "commit", "lock"), steps);
        assertEquals("direct", ScriptChangeGuard.save(() -> "direct"));
    }

    @Test
    void refusesPermittedChangesOnceTheTaskHasEnded() {
        try (var ignored = ScriptChangeGuard.readOnly(change -> false); var ignoredToo = ScriptChangeGuard.allowChanges()) {
            assertThrows(IllegalStateException.class, () -> ScriptChangeGuard.save(() -> steps.add("saved")));
        }
        assertEquals(List.of(), steps);
    }

    @Test
    void refusesANewAttachmentSetOnceTheTaskHasEnded() {
        var sets = mock(ProcessInstanceAttachmentSetRepository.class);
        try (var ignored = ScriptChangeGuard.readOnly(change -> false); var ignoredToo = ScriptChangeGuard.allowChanges()) {
            assertThrows(IllegalStateException.class, () -> new ProcessInstanceAttachmentSetService(sets).create(new ProcessInstanceAttachmentSetEntity()));
        }
        verifyNoInteractions(sets);
    }
}
