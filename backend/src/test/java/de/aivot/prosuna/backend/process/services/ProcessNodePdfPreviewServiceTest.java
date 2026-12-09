package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.asset.entities.VStorageIndexItemWithAssetEntity;
import de.aivot.prosuna.backend.asset.permissions.AssetPermissionProvider;
import de.aivot.prosuna.backend.asset.repositories.VStorageIndexItemWithAssetRepository;
import de.aivot.prosuna.backend.elements.models.elements.form.input.HtmlTemplateInputElementResolver;
import de.aivot.prosuna.backend.elements.models.elements.form.input.HtmlTemplateInputElementValue;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.PdfActionNodeV1;
import de.aivot.prosuna.backend.process.dtos.ProcessNodePdfPreviewRequest;
import de.aivot.prosuna.backend.process.dtos.ProcessNodePdfPreviewTestValues;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionMissingValue;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionUnknown;
import de.aivot.prosuna.backend.process.permissions.ProcessPermissionProvider;
import de.aivot.prosuna.backend.process.repositories.ProcessNodeRepository;
import de.aivot.prosuna.backend.services.PdfService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ProcessNodePdfPreviewServiceTest {
    private static final String USER_ID = "staff";
    private static final int NODE_ID = 17;
    private static final int PROCESS_ID = 42;

    private final ProcessNodeRepository nodes = mock(ProcessNodeRepository.class);
    private final ProcessNodeDefinitionService definitions = mock(ProcessNodeDefinitionService.class);
    private final VStorageIndexItemWithAssetRepository assets = mock(VStorageIndexItemWithAssetRepository.class);
    private final PermissionService permissions = mock(PermissionService.class);
    private final HtmlTemplateInputElementResolver resolver = mock(HtmlTemplateInputElementResolver.class);
    private final PdfService pdf = mock(PdfService.class);
    private final ProcessNodePdfPreviewService preview = new ProcessNodePdfPreviewService(
            nodes, definitions, assets, permissions, resolver, pdf);

    private final ProcessNodePdfPreviewRequest request = new ProcessNodePdfPreviewRequest(
            UUID.randomUUID(), Map.of("betreff", "Neuer Betreff"), Set.of("datum"),
            new ProcessNodePdfPreviewTestValues(null, null, null));
    private final ProcessNodeEntity node = new ProcessNodeEntity().setProcessId(PROCESS_ID);

    @BeforeEach
    void setUp() {
        when(nodes.findById(NODE_ID)).thenReturn(Optional.of(node));
    }

    @Test
    void rendersDraftValuesWithEmptyTestDataForTheAuthorizedProcess() throws Exception {
        stubPdfNodeAndTemplate();
        when(resolver.resolvePreview(any(), any())).thenReturn("<p>Inhalt</p><!-- FUSSZEILE --><p>Fuß</p>");
        var expectedPdf = new byte[]{1, 2, 3};
        when(pdf.generatePdfFromHtml("<p>Inhalt</p>", "", "<p>Fuß</p>")).thenReturn(expectedPdf);

        assertArrayEquals(expectedPdf, preview.render(USER_ID, NODE_ID, request));

        verify(permissions).requireSystemPermission(USER_ID, AssetPermissionProvider.ASSET_READ);
        verify(permissions).requireProcessPermission(USER_ID, PROCESS_ID, ProcessPermissionProvider.PROCESS_DEFINITION_UPDATE);
        var expectedTemplate = new HtmlTemplateInputElementValue()
                .setAssetKey(request.assetKey().toString())
                .setSlots(request.slots())
                .setClearedSlots(request.clearedSlots());
        verify(resolver).resolvePreview(argThat(expectedTemplate::equals), argThat(data ->
                data.getProcessData().isEmpty() && data.getProcessMetadata().isEmpty() && data.getNodeData().isEmpty()));
    }

    @Test
    void rendersWithTheSuppliedRootsAndDoesNotFillRemovedExamples() throws Exception {
        stubPdfNodeAndTemplate();
        when(resolver.resolvePreview(any(), any())).thenReturn("<p>Test</p>");

        var processData = new HashMap<String, Object>();
        processData.put("absentInOutput", null);
        processData.put("amount", 0);
        var nodeData = Map.<String, Object>of("check", Map.of("passed", false));
        var testData = new ProcessNodePdfPreviewTestValues(processData, null, nodeData);
        preview.render(USER_ID, NODE_ID, new ProcessNodePdfPreviewRequest(
                request.assetKey(), request.slots(), request.clearedSlots(), testData));

        verify(resolver).resolvePreview(any(), argThat(data ->
                processData.equals(data.getProcessData())
                        && data.getProcessMetadata().isEmpty()
                        && nodeData.equals(data.getNodeData())));
    }

    @Test
    void rejectsBlankTemplateContentBeforeGeneratingAPdf() throws Exception {
        stubPdfNodeAndTemplate();
        when(resolver.resolvePreview(any(), any())).thenReturn(" \n\t");

        var error = assertThrows(ResponseException.class, () -> preview.render(USER_ID, NODE_ID, request));
        assertEquals(HttpStatus.BAD_REQUEST, error.getStatus());
        assertEquals("Die Dokumentvorlage enthält keinen HTML-Abschnitt für den Dokumentinhalt.", error.getTitle());
        verifyNoInteractions(pdf);
    }

    @Test
    void reportsTheMissingValueMessageInThePreview() throws Exception {
        stubPdfNodeAndTemplate();
        var failure = new ProcessNodeExecutionExceptionMissingValue("Die ausgewählte HTML-Dokumentvorlage wurde nicht gefunden.");
        when(resolver.resolvePreview(any(), any())).thenThrow(failure);

        var error = assertThrows(ResponseException.class, () -> preview.render(USER_ID, NODE_ID, request));

        assertEquals(HttpStatus.BAD_REQUEST, error.getStatus());
        assertEquals(failure.getMessage(), error.getTitle());
        verifyNoInteractions(pdf);
    }

    @Test
    void reportsAnUnexpectedFailureAsAPreviewServerError() throws Exception {
        stubPdfNodeAndTemplate();
        var failure = new ProcessNodeExecutionExceptionUnknown("Internal diagnostic");
        when(resolver.resolvePreview(any(), any())).thenThrow(failure);

        var error = assertThrows(ResponseException.class, () -> preview.render(USER_ID, NODE_ID, request));

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, error.getStatus());
        assertEquals("Die Druckvorschau konnte nicht erstellt werden.", error.getTitle());
        assertSame(failure, error.getCause());
        verifyNoInteractions(pdf);
    }

    @Test
    void returnsTheExamplesOnlyForAnAuthorizedPdfAction() throws Exception {
        when(definitions.getProcessNodeDefinition(node, PdfActionNodeV1.class))
                .thenReturn(Optional.of(mock(PdfActionNodeV1.class)));

        assertEquals("BEISPIEL-001", preview.getSampleData(USER_ID, NODE_ID).instanceData().get("caseNumber"));
        verifyNoInteractions(assets, resolver, pdf);

        doThrow(ResponseException.forbidden()).when(permissions)
                .requireProcessPermission(USER_ID, PROCESS_ID, ProcessPermissionProvider.PROCESS_DEFINITION_UPDATE);
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseException.class,
                () -> preview.getSampleData(USER_ID, NODE_ID)).getStatus());
    }

    @Test
    void deniesPreviewWithoutTheProcessGrantBeforeLoadingTheTemplate() throws Exception {
        doThrow(ResponseException.forbidden()).when(permissions)
                .requireProcessPermission(USER_ID, PROCESS_ID, ProcessPermissionProvider.PROCESS_DEFINITION_UPDATE);

        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseException.class,
                () -> preview.render(USER_ID, NODE_ID, request)).getStatus());

        verifyNoInteractions(assets, resolver, pdf);
    }

    @Test
    void deniesPreviewWithoutAssetReadBeforeLoadingTheNode() throws Exception {
        doThrow(ResponseException.forbidden()).when(permissions)
                .requireSystemPermission(USER_ID, AssetPermissionProvider.ASSET_READ);

        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseException.class,
                () -> preview.render(USER_ID, NODE_ID, request)).getStatus());

        verifyNoInteractions(nodes, assets, resolver, pdf);
    }

    private void stubPdfNodeAndTemplate() {
        when(definitions.getProcessNodeDefinition(node, PdfActionNodeV1.class))
                .thenReturn(Optional.of(mock(PdfActionNodeV1.class)));
        when(assets.findByAssetKey(request.assetKey()))
                .thenReturn(Optional.of(new VStorageIndexItemWithAssetEntity()
                        .setMimeType("text/html").setDirectory(false).setMissing(false)));
    }
}
