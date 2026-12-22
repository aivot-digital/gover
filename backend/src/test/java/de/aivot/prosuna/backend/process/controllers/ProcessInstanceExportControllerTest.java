package de.aivot.prosuna.backend.process.controllers;

import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.process.services.instanceexport.ExportRequest;
import de.aivot.prosuna.backend.process.services.instanceexport.ExportScope;
import de.aivot.prosuna.backend.process.services.instanceexport.ProcessInstanceExportService;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.user.services.UserService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProcessInstanceExportControllerTest {
    private final UserService users = mock();
    private final ProcessInstanceExportService exports = mock();
    private final ProcessInstanceExportController controller = new ProcessInstanceExportController(users, exports);

    @Test
    void requiresAnAuthenticatedAccountForBothOperations() throws Exception {
        when(users.fromJWT(null)).thenReturn(Optional.empty());
        assertEquals(401, assertThrows(ResponseException.class, () -> controller.options(null, 17)).getStatus().value());
        var request = new ExportRequest(ExportScope.Pdf, null, null, null);
        assertEquals(401, assertThrows(ResponseException.class, () -> controller.download(null, 17, request)).getStatus().value());
        verifyNoInteractions(exports);
    }

    @ParameterizedTest
    @EnumSource(ExportScope.class)
    void returnsNonCacheableAttachmentWithServerFilename(ExportScope scope) throws Exception {
        var actor = new UserEntity().setId("user");
        when(users.fromJWT(null)).thenReturn(Optional.of(actor));
        controller.options(null, 17);
        verify(exports).options(actor, 17);
        var request = new ExportRequest(scope, null, null, null);
        var fileName = scope == ExportScope.Pdf ? "Prüfung.pdf" : "Prüfung.zip";
        var data = new byte[]{1, 2, 3};
        when(exports.download(actor, 17, request)).thenReturn(new ProcessInstanceExportService.Result(fileName, data, Instant.EPOCH, 4));
        var result = controller.download(null, 17, request);
        assertTrue(result.getHeaders().getContentDisposition().isAttachment());
        assertEquals(fileName, result.getHeaders().getContentDisposition().getFilename());
        assertEquals("no-store", result.getHeaders().getCacheControl());
        assertEquals(scope.mimeType(), result.getHeaders().getContentType().toString());
        assertArrayEquals(data, result.getBody());
    }
}
