package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.asset.permissions.AssetPermissionProvider;
import de.aivot.prosuna.backend.asset.repositories.VStorageIndexItemWithAssetRepository;
import de.aivot.prosuna.backend.elements.models.elements.form.input.HtmlTemplateInputElementResolver;
import de.aivot.prosuna.backend.elements.models.elements.form.input.HtmlTemplateInputElementValue;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.PdfActionNodeV1;
import de.aivot.prosuna.backend.process.dtos.ProcessNodePdfPreviewRequest;
import de.aivot.prosuna.backend.process.dtos.ProcessNodePdfPreviewTestValues;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionMissingValue;
import de.aivot.prosuna.backend.process.permissions.ProcessPermissionProvider;
import de.aivot.prosuna.backend.process.repositories.ProcessNodeRepository;
import de.aivot.prosuna.backend.services.PdfService;
import de.aivot.prosuna.backend.services.pdf.PdfHtmlSections;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URISyntaxException;
import java.util.Map;

@Service
public class ProcessNodePdfPreviewService {
    private final ProcessNodeRepository nodes;
    private final ProcessNodeDefinitionService definitions;
    private final VStorageIndexItemWithAssetRepository assets;
    private final PermissionService permissions;
    private final HtmlTemplateInputElementResolver templateResolver;
    private final PdfService pdfService;

    public ProcessNodePdfPreviewService(@Nonnull ProcessNodeRepository nodes,
                                        @Nonnull ProcessNodeDefinitionService definitions,
                                        @Nonnull VStorageIndexItemWithAssetRepository assets,
                                        @Nonnull PermissionService permissions,
                                        @Nonnull HtmlTemplateInputElementResolver templateResolver,
                                        @Nonnull PdfService pdfService) {
        this.nodes = nodes;
        this.definitions = definitions;
        this.assets = assets;
        this.permissions = permissions;
        this.templateResolver = templateResolver;
        this.pdfService = pdfService;
    }

    @Nonnull
    public byte[] render(@Nullable String userId,
                         @Nonnull Integer nodeId,
                         @Nonnull ProcessNodePdfPreviewRequest request) throws ResponseException {
        requirePreviewAccess(userId, nodeId);

        assets.findByAssetKey(request.assetKey())
                .filter(asset -> !asset.getMissing() && !asset.getDirectory())
                .filter(asset -> MediaType.TEXT_HTML_VALUE.equals(asset.getMimeType()))
                .orElseThrow(ResponseException::notFound);

        var value = new HtmlTemplateInputElementValue()
                .setAssetKey(request.assetKey().toString())
                .setSlots(request.slots())
                .setClearedSlots(request.clearedSlots());
        try {
            var sections = PdfHtmlSections.parse(templateResolver.resolvePreview(value, request.testData().toExecutionData()));
            return pdfService.generatePdfFromHtml(sections.content(), sections.header(), sections.footer());
        } catch (PdfService.InvalidLetterLayoutException | ProcessNodeExecutionExceptionInvalidConfiguration
                 | ProcessNodeExecutionExceptionMissingValue e) {
            throw ResponseException.badRequest(e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw ResponseException.internalServerError("Die Erstellung der Druckvorschau wurde unterbrochen.", e);
        } catch (IOException | URISyntaxException | ProcessNodeExecutionException e) {
            throw ResponseException.internalServerError("Die Druckvorschau konnte nicht erstellt werden.", e);
        }
    }

    @Nonnull
    public ProcessNodePdfPreviewTestValues getSampleData(@Nullable String userId,
                                                       @Nonnull Integer nodeId) throws ResponseException {
        requirePreviewAccess(userId, nodeId);
        return sampleData();
    }

    private void requirePreviewAccess(@Nullable String userId, @Nonnull Integer nodeId) throws ResponseException {
        if (userId == null) {
            throw ResponseException.unauthorized();
        }
        permissions.requireSystemPermission(userId, AssetPermissionProvider.ASSET_READ);
        var node = nodes.findById(nodeId).orElseThrow(ResponseException::notFound);
        permissions.requireProcessPermission(userId, node.getProcessId(), ProcessPermissionProvider.PROCESS_DEFINITION_UPDATE);
        if (definitions.getProcessNodeDefinition(node, PdfActionNodeV1.class).isEmpty()) {
            throw ResponseException.badRequest("Die Druckvorschau ist für PDF-Aktionen verfügbar.");
        }
    }

    @Nonnull
    private static ProcessNodePdfPreviewTestValues sampleData() {
        return new ProcessNodePdfPreviewTestValues(
                Map.of(
                        "brief", Map.of(
                                "versendendeStelle", "Beispielverwaltung",
                                "kontakt", "Toni Beispiel",
                                "telefon", "01234 567890",
                                "email", "kontakt@example.org",
                                "betreff", "Ihre Anfrage",
                                "nachricht", "Guten Tag Lina Beispiel,\n\nvielen Dank für Ihre Anfrage. Dieses Schreiben enthält Beispieldaten für die Druckvorschau."
                        ),
                        "person", Map.of("vorname", "Lina", "nachname", "Beispiel"),
                        "anschrift", Map.of(
                                "strasse", "Beispielweg",
                                "hausnummer", "12",
                                "plz", "12345",
                                "ort", "Musterstadt"
                        )
                ),
                Map.of("caseNumber", "BEISPIEL-001"),
                Map.of()
        );
    }
}
