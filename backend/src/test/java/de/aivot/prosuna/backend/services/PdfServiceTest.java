package de.aivot.prosuna.backend.services;

import com.sun.net.httpserver.HttpServer;
import de.aivot.prosuna.backend.config.entities.SystemConfigEntity;
import de.aivot.prosuna.backend.enums.XBezahldienstPaymentMethod;
import de.aivot.prosuna.backend.config.services.SystemConfigService;
import de.aivot.prosuna.backend.core.configs.ProviderNameSystemConfigDefinition;
import de.aivot.prosuna.backend.core.properties.HttpServiceProperties;
import de.aivot.prosuna.backend.core.services.ExternalRequestGuard;
import de.aivot.prosuna.backend.core.services.HttpService;
import de.aivot.prosuna.backend.department.entities.VDepartmentShadowedEntity;
import de.aivot.prosuna.backend.department.repositories.VDepartmentShadowedRepository;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.elements.form.content.ImageContentElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.FormLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.steps.GenericStepElement;
import de.aivot.prosuna.backend.elements.services.ElementDerivationService;
import de.aivot.prosuna.backend.identity.repositories.IdentityProviderRepository;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.models.config.GotenbergConfig;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.payment.entities.PaymentTransactionEntity;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentInformation;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentRequest;
import de.aivot.prosuna.backend.payment.repositories.PaymentProviderRepository;
import de.aivot.prosuna.backend.asset.repositories.AssetRepository;
import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.elements.models.elements.steps.BaseStepElement;
import de.aivot.prosuna.backend.elements.models.elements.ElementValueFunctions;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.steps.GenericStepElement;
import de.aivot.prosuna.backend.elements.services.AssetSelectionValidationService;
import de.aivot.prosuna.backend.elements.services.AuthoredInputValueService;
import de.aivot.prosuna.backend.elements.services.CodeListElementOptionsService;
import de.aivot.prosuna.backend.elements.services.InputVariableResolver;
import de.aivot.prosuna.backend.javascript.models.JavascriptCode;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.nocode.services.NoCodeEvaluationService;
import de.aivot.prosuna.backend.payment.repositories.PaymentTransactionRepository;
import de.aivot.prosuna.backend.payment.services.PaymentProviderDefinitionsService;
import de.aivot.prosuna.backend.pdf.models.PrintableFormPdfData;
import de.aivot.prosuna.backend.pdf.enums.FormPdfScope;
import de.aivot.prosuna.backend.plugins.form.v1.nodes.FormTriggerConfigV1;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntityId;
import de.aivot.prosuna.backend.process.repositories.ProcessRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessVersionRepository;
import de.aivot.prosuna.backend.services.pdf.PdfLogoService;
import de.aivot.prosuna.backend.services.pdf.PdfTemplateAssetService;
import de.aivot.prosuna.backend.submission.services.ElementDataTransformService;
import de.aivot.prosuna.backend.theme.entities.ThemeEntity;
import de.aivot.prosuna.backend.theme.services.ThemeService;
import de.aivot.prosuna.backend.utils.MultipartUtils;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.graalvm.polyglot.Context;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.MultiValueMap;

import java.io.IOException;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PdfServiceTest {
    private PdfService pdfService;
    private VDepartmentShadowedRepository vDepartmentShadowedRepository;
    private ProcessRepository processRepository;
    private ProcessVersionRepository processVersionRepository;
    private ElementDerivationService elementDerivationService;
    private ThemeService themeService;
    private GotenbergConfig gotenbergConfig;
    private HttpService httpService;
    private PdfLogoService pdfLogoService;
    private PdfTemplateAssetService pdfTemplateAssetService;
    private SystemConfigService systemConfigService;
    private Method injectBaseUrlIntoHTMLMethod;
    private Method resolvePdfDepartmentMethod;

    @BeforeEach
    void setUp() throws Exception {
        var prosunaConfig = new ProsunaConfig();
        prosunaConfig.setProsunaHostname("https://prosuna.example/");
        vDepartmentShadowedRepository = mock(VDepartmentShadowedRepository.class);
        processRepository = mock(ProcessRepository.class);
        processVersionRepository = mock(ProcessVersionRepository.class);
        elementDerivationService = mock(ElementDerivationService.class);
        themeService = mock(ThemeService.class);
        gotenbergConfig = mock(GotenbergConfig.class);
        httpService = mock(HttpService.class);
        pdfLogoService = mock(PdfLogoService.class);
        pdfTemplateAssetService = mock(PdfTemplateAssetService.class);
        systemConfigService = mock(SystemConfigService.class);

        pdfService = new PdfService(
                gotenbergConfig,
                systemConfigService,
                vDepartmentShadowedRepository,
                processRepository,
                processVersionRepository,
                pdfLogoService,
                pdfTemplateAssetService,
                prosunaConfig,
                mock(PaymentTransactionRepository.class),
                mock(IdentityProviderRepository.class),
                mock(PaymentProviderRepository.class),
                mock(PaymentProviderDefinitionsService.class),
                httpService,
                elementDerivationService,
                themeService,
                new SimpleMeterRegistry()
        );

        injectBaseUrlIntoHTMLMethod = PdfService.class
                .getDeclaredMethod("injectBaseUrlIntoHTML", String.class);
        injectBaseUrlIntoHTMLMethod.setAccessible(true);

        resolvePdfDepartmentMethod = PdfService.class
                .getDeclaredMethod("resolvePdfDepartment", FormLayoutElement.class, Integer.class);
        resolvePdfDepartmentMethod.setAccessible(true);
    }

    /** The document can contain case data, so an element must not send it after its task has ended. */
    @Test
    void generatePdfFromHtmlSendsNothingAfterTheTaskHasEnded() throws Exception {
        var received = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            received.incrementAndGet();
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        when(gotenbergConfig.getHost()).thenReturn("127.0.0.1");
        when(gotenbergConfig.getPort()).thenReturn(String.valueOf(server.getAddress().getPort()));
        var connection = new HttpServiceProperties();
        connection.setConnectionTimeoutSeconds(1);
        connection.setReadTimeoutSeconds(5);
        ReflectionTestUtils.setField(pdfService, "httpService", new HttpService(connection));

        try (var ignored = ExternalRequestGuard.startWith(request -> false)) {
            assertThrows(ExternalRequestGuard.RefusedException.class,
                    () -> pdfService.generatePdfFromHtml("<body>Bescheid</body>", null, null));
        } finally {
            server.stop(0);
        }

        assertEquals(0, received.get());
    }

    @Test
    void generatePdfFromHtmlChecksOnlyTemplatesWithTheDinLetterLayout() throws Exception {
        @SuppressWarnings("unchecked")
        HttpResponse<byte[]> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(400);
        when(response.body()).thenReturn("The expression 'throw new Error(\"Invalid letter layout\")' (waitForExpression) returned an exception or undefined"
                .getBytes(StandardCharsets.UTF_8));
        when(gotenbergConfig.getHost()).thenReturn("gotenberg");
        when(gotenbergConfig.getPort()).thenReturn("3000");
        when(httpService.postMultipart(any(), any())).thenReturn(response);

        assertThrows(PdfService.InvalidLetterLayoutException.class, () -> pdfService.generatePdfFromHtml("""
                <head>
                    <META CONTENT='din-5008' name = "prosuna-letter-layout" />
                </head>
                <body>Brief</body>
                """, null, null));
        assertThrowsExactly(IOException.class, () -> pdfService.generatePdfFromHtml("""
                <head>
                    <!-- <meta name="prosuna-letter-layout" content="din-5008"> -->
                    <meta data-help='name="prosuna-letter-layout"' content="din-5008">
                </head>
                <body>Dokument</body>
                """, null, null));

        var multipartCaptor = ArgumentCaptor.forClass(MultipartUtils.MultipartBodyPublisher.class);
        verify(httpService, times(2)).postMultipart(any(), multipartCaptor.capture());
        var submittedParts = multipartCaptor.getAllValues();
        @SuppressWarnings("unchecked")
        var letterParts = (MultiValueMap<String, Object>) submittedParts.getFirst().build();
        @SuppressWarnings("unchecked")
        var genericParts = (MultiValueMap<String, Object>) submittedParts.getLast().build();
        assertEquals("print", letterParts.getFirst("emulatedMediaType"));
        assertTrue(letterParts.containsKey("waitForExpression"));
        assertFalse(genericParts.containsKey("emulatedMediaType"));
        assertFalse(genericParts.containsKey("waitForExpression"));
    }

    @ParameterizedTest
    @MethodSource("customizedLetterAddresses")
    void checksCustomizedLetterAddressesAfterRemovingOuterBlankLines(String input, String expectedAddress, Object expectedResult) {
        var expression = (String) ReflectionTestUtils.getField(PdfService.class, "CHECK_LETTER_LAYOUT");
        try (var js = Context.create("js")) {
            js.getBindings("js").putMember("input", input);
            js.eval("js", """
                    const box = {scrollWidth: 100, clientWidth: 100, scrollHeight: 50, clientHeight: 50};
                    const address = {...box, textContent: input, childElementCount: 0, querySelector: () => null};
                    const sender = {...box, textContent: 'Beispielverwaltung'};
                    const document = {
                        fonts: {status: 'loaded'},
                        querySelector: selector => {
                            if (selector === '[data-prosuna-letter-address]') return address;
                            if (selector === '[data-prosuna-letter-return]') return sender;
                            return box;
                        },
                    };
                    """);

            var result = js.eval("js", "try { " + expression + " } catch (error) { error.message }");
            assertEquals(expectedResult, result.as(Object.class));
            assertEquals(expectedAddress, js.eval("js", "address.textContent").asString());
        }
    }

    private static Stream<Arguments> customizedLetterAddresses() {
        var address = "Beispielweg 12\n12345 Musterstadt";
        var withInnerBlankLine = "Beispielweg 12\n \n12345 Musterstadt";
        return Stream.of(
                Arguments.of(" \n" + address, address, true),
                Arguments.of(address + "\n ", address, true),
                Arguments.of(withInnerBlankLine, withInnerBlankLine, "Invalid letter layout")
        );
    }

    @Test
    void generatePdfFromHtmlDoesNotMisreportOtherGotenbergErrorsAsInvalidLetterLayouts() throws Exception {
        @SuppressWarnings("unchecked")
        HttpResponse<byte[]> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(400);
        when(response.body()).thenReturn("Chromium failed to print the PDF".getBytes(StandardCharsets.UTF_8));
        when(gotenbergConfig.getHost()).thenReturn("gotenberg");
        when(gotenbergConfig.getPort()).thenReturn("3000");
        when(httpService.postMultipart(any(), any())).thenReturn(response);

        assertThrowsExactly(IOException.class, () -> pdfService.generatePdfFromHtml("""
                <head><meta name="prosuna-letter-layout" content="din-5008"></head>
                <body>Brief</body>
                """, null, null));
    }

    @Test
    void generatePaymentConfirmationEmbedsResolvedLogoInSubmittedHtml() throws Exception {
        var logoAssetKey = UUID.randomUUID();
        var logoDataUrl = "data:image/png;base64,bG9nbw==";
        var expectedPdf = "%PDF".getBytes(StandardCharsets.UTF_8);
        @SuppressWarnings("unchecked")
        HttpResponse<byte[]> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn(expectedPdf);
        when(gotenbergConfig.getHost()).thenReturn("gotenberg");
        when(gotenbergConfig.getPort()).thenReturn("3000");
        when(pdfLogoService.resolveDataUrl(logoAssetKey)).thenReturn(Optional.of(logoDataUrl));
        when(httpService.postMultipart(any(), any())).thenReturn(response);

        var paymentRequest = new XBezahldienstePaymentRequest();
        paymentRequest.setGrosAmount(BigDecimal.TEN);
        var paymentInformation = new XBezahldienstePaymentInformation();
        paymentInformation.setTransactionId("transaction-1");
        paymentInformation.setTransactionTimestamp("2026-09-14T10:00:00Z");
        paymentInformation.setPaymentMethod(XBezahldienstPaymentMethod.CREDITCARD);
        var transaction = new PaymentTransactionEntity()
                .setPaymentRequest(paymentRequest)
                .setPaymentInformation(paymentInformation);
        var department = new VDepartmentShadowedEntity()
                .setName("Example Department")
                .setPostalAddress("Example Street 1");

        var result = pdfService.generatePaymentConfirmation(
                transaction,
                "CASE-1",
                logoAssetKey,
                department
        );

        assertArrayEquals(expectedPdf, result);
        verify(pdfLogoService).resolveDataUrl(logoAssetKey);

        var multipartCaptor = ArgumentCaptor.forClass(MultipartUtils.MultipartBodyPublisher.class);
        verify(httpService).postMultipart(any(), multipartCaptor.capture());
        @SuppressWarnings("unchecked")
        var parts = (MultiValueMap<String, Object>) multipartCaptor.getValue().build();
        var indexHtml = parts.get("files")
                .stream()
                .filter(ByteArrayResource.class::isInstance)
                .map(ByteArrayResource.class::cast)
                .filter(part -> "index.html".equals(part.getFilename()))
                .findFirst()
                .map(part -> new String(part.getByteArray(), StandardCharsets.UTF_8))
                .orElseThrow();

        assertTrue(indexHtml.contains("src=\"" + logoDataUrl + "\""));
        assertTrue(indexHtml.contains("Datum der Zahlung"));
        assertFalse(indexHtml.contains("Rechnungsdatum"));
        assertTrue(indexHtml.contains("Kreditkarte"));
        var footerHtml = parts.get("files").stream()
                .filter(ByteArrayResource.class::isInstance).map(ByteArrayResource.class::cast)
                .filter(part -> "footer.html".equals(part.getFilename()))
                .findFirst().map(part -> new String(part.getByteArray(), StandardCharsets.UTF_8)).orElseThrow();
        assertTrue(footerHtml.contains("pageNumber"));
        assertTrue(footerHtml.contains("totalPages"));
        assertFalse(footerHtml.contains("Example Street"));
        assertFalse(indexHtml.contains("/api/public/assets/"));
    }

    @Test
    void generatePrintableForm_RendersTheSelectedCustomTemplate() throws Exception {
        var pdfTemplateKey = UUID.randomUUID();
        when(pdfTemplateAssetService.loadTemplateContent(pdfTemplateKey)).thenReturn(Optional.of("""
                <html>
                    <head><style th:replace="~{./form-parts/style.html}"></style></head>
                    <body><h1 data-custom-template th:text="${form.publicTitle}">Titel</h1></body>
                </html>
                """));
        mockPrintableFormDependencies();

        pdfService.generatePrintableForm(
                createPrintableForm(pdfTemplateKey),
                new ThemeEntity(),
                new VDepartmentShadowedEntity().setName("Example Department"),
                null,
                null
        );

        var indexHtml = captureSubmittedHtml("index.html");
        assertTrue(indexHtml.contains("<h1 data-custom-template>Antrag auf Beispielleistung</h1>"));
        // The bundled fragments remain available to custom templates that are based on the bundled form template.
        assertFalse(indexHtml.contains("<style></style>"));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"<p th:text=\"${\">Nicht auswertbar</p>"})
    void generatePrintableForm_UsesTheBundledTemplateWithoutUsableCustomTemplate(String customTemplate) throws Exception {
        var pdfTemplateKey = UUID.randomUUID();
        when(pdfTemplateAssetService.loadTemplateContent(pdfTemplateKey)).thenReturn(Optional.ofNullable(customTemplate));
        mockPrintableFormDependencies();

        pdfService.generatePrintableForm(
                createPrintableForm(pdfTemplateKey),
                new ThemeEntity(),
                new VDepartmentShadowedEntity().setName("Example Department"),
                null,
                null
        );

        var indexHtml = captureSubmittedHtml("index.html");
        assertTrue(indexHtml.contains("<title>Antrag auf Beispielleistung</title>"));
        assertFalse(indexHtml.contains("Nicht auswertbar"));
        // Keep a single <style> block so Chromium loads the regular font instead of rendering normal text in bold.
        assertEquals(1, indexHtml.split("<style\\b", -1).length - 1);
        assertEquals(1, indexHtml.split("</style>", -1).length - 1);
    }

    @Test
    void generatePrintableForm_RendersThePublicAssetAndOmitsTheRemoteImage() throws Exception {
        mockPrintableFormDependencies();
        var form = createPrintableForm(null);
        var step = new GenericStepElement();
        step.setId("step");

        var assetPath = "/api/public/assets/07fa75a1-e1ef-4f94-9f75-7681b899866c/";
        var asset = new ImageContentElement().setSrc(assetPath).setAlt("Prosuna-Bild");
        asset.setId("asset");
        step.addChild(asset);

        var legacy = new ImageContentElement()
                .setSrc("/api/public/assets/1/files/Logo {neu}.png")
                .setAlt("Bestandsbild");
        legacy.setId("legacy");
        step.addChild(legacy);

        var remote = new ImageContentElement().setSrc("https://media.example/image.png").setAlt("Externes Bild");
        remote.setId("remote");
        step.addChild(remote);
        form.getRootElement().addChild(step);

        pdfService.generatePrintableForm(form, new ThemeEntity(),
                new VDepartmentShadowedEntity().setName("Example Department"), null, null);

        var indexHtml = captureSubmittedHtml("index.html");
        assertTrue(indexHtml.contains("src=\"https://prosuna.example" + assetPath + "\""));
        assertTrue(indexHtml.contains("alt=\"Prosuna-Bild\""));
        assertTrue(indexHtml.contains("src=\"https://prosuna.example/api/public/assets/1/files/Logo%20%7Bneu%7D.png\""));
        assertTrue(indexHtml.contains("alt=\"Bestandsbild\""));
        assertFalse(indexHtml.contains("https://media.example/image.png"));
        assertFalse(indexHtml.contains("Externes Bild"));
    }

    @Test
    void generatePrintableForm_LeavesTheCaseNumberOutOfTheFooter() throws Exception {
        mockPrintableFormDependencies();

        pdfService.generatePrintableForm(createPrintableForm(null), new ThemeEntity(),
                new VDepartmentShadowedEntity().setName("Example Department"), null, null);

        assertFalse(captureSubmittedHtml("footer.html").contains("Vorgangskennung"));
    }

    @Test
    void renderCustomerSummary_RendersTheCaseNumberInTheFooterWithACustomTemplate() throws Exception {
        mockPrintableFormDependencies();
        var templateKey = UUID.randomUUID();
        when(pdfTemplateAssetService.loadTemplateContent(templateKey))
                .thenReturn(Optional.of("<html><body>Eigene Vorlage</body></html>"));
        var form = new FormLayoutElement().setPublicTitle("Citizen Form").setPdfTemplateKey(templateKey);
        var version = new ProcessVersionEntity().setProcessId(42).setProcessVersion(7);
        var node = new ProcessNodeEntity().setProcessId(42).setProcessVersion(7).setName("Form");
        var instance = new ProcessInstanceEntity().setInitialProcessVersion(7)
                .setStarted(Instant.parse("2026-01-02T10:00:00Z"))
                .setCaseNumber("2026-A&0042").setAccessKey("instance-access-key");
        var config = new FormTriggerConfigV1();
        config.formSlug = "citizen-form";
        when(processVersionRepository.findById(ProcessVersionEntityId.of(42, 7))).thenReturn(Optional.of(version));
        when(processRepository.findById(42)).thenReturn(Optional.of(new ProcessEntity().setDepartmentId(20)));
        when(themeService.resolveFormTheme(version, form, 20)).thenReturn(new ThemeEntity());
        when(vDepartmentShadowedRepository.findById(20))
                .thenReturn(Optional.of(new VDepartmentShadowedEntity().setName("Example Department")));

        var html = pdfService.renderCustomerSummary(form, new AuthoredElementValues(), FormPdfScope.Customer, instance, config, node);

        assertTrue(html.content().contains("Eigene Vorlage"));
        var footerHtml = html.footer();
        assertTrue(footerHtml.contains(">Vorgangskennung: 2026-A&amp;0042</span>"));
        assertFalse(footerHtml.contains("instance-access-key"));
    }

    /** The script of a disabled field ran for the submission. Running it again could change data for an ended task. */
    @Test
    void renderCustomerSummary_ShowsTheSubmittedValuesWithoutRunningTheirScriptsAgain() throws Exception {
        mockPrintableFormDependencies();
        when(pdfTemplateAssetService.loadTemplateContent(any())).thenReturn(Optional.empty());
        var service = new ElementDerivationService(new JavascriptEngineFactoryService(List.of()), new NoCodeEvaluationService(List.of()),
                new ElementDataTransformService(), new CodeListElementOptionsService(null, null),
                new AuthoredInputValueService(JsonMapperTestUtils.createMapper()), new InputVariableResolver(),
                new AssetSelectionValidationService(mock(AssetRepository.class)));
        when(elementDerivationService.derive(any(), any(), any())).thenAnswer(call ->
                service.derive(call.getArgument(0), call.getArgument(1), call.getArgument(2)));
        var field = new TextInputElement();
        field.setId("reference");
        field.setLabel("Kennung");
        field.setDisabled(true);
        field.setValue(new ElementValueFunctions().setJavascriptCode(new JavascriptCode().setCode("'Neue Kennung'")));
        var step = new GenericStepElement();
        step.setId("step");
        step.setTitle("Angaben");
        step.setChildren(new LinkedList<>(List.of(field)));
        var form = new FormLayoutElement().setPublicTitle("Citizen Form");
        form.setId("root");
        form.setChildren(new LinkedList<BaseStepElement>(List.of(step)));
        var submission = new AuthoredElementValues();
        submission.putLiteral("reference", "Kennung der Übermittlung");
        var version = new ProcessVersionEntity().setProcessId(42).setProcessVersion(7);
        var instance = new ProcessInstanceEntity().setInitialProcessVersion(7).setStarted(Instant.now()).setCaseNumber("2026-0042");
        when(processVersionRepository.findById(ProcessVersionEntityId.of(42, 7))).thenReturn(Optional.of(version));
        when(processRepository.findById(42)).thenReturn(Optional.of(new ProcessEntity().setDepartmentId(20)));
        when(themeService.resolveFormTheme(version, form, 20)).thenReturn(new ThemeEntity());
        when(vDepartmentShadowedRepository.findById(20))
                .thenReturn(Optional.of(new VDepartmentShadowedEntity().setName("Example Department")));

        var html = pdfService.renderCustomerSummary(form, submission, FormPdfScope.Customer, instance, new FormTriggerConfigV1(),
                new ProcessNodeEntity().setProcessId(42).setProcessVersion(7).setName("Form"));

        assertTrue(html.content().contains("Kennung der Übermittlung"), html.content());
        assertFalse(html.content().contains("Neue Kennung"), html.content());
        verifyNoInteractions(httpService);
    }

    @Test
    void renderCustomerSummary_UsesTheProcessNodesExactVersionForThemeResolution() throws Exception {
        var form = new FormLayoutElement().setPublicTitle("Citizen Form");
        var processVersion = new ProcessVersionEntity()
                .setProcessId(42)
                .setProcessVersion(7)
                .setThemeId(11);
        var processNode = new ProcessNodeEntity()
                .setProcessId(42)
                .setProcessVersion(7)
                .setName("Form");
        var processInstance = new ProcessInstanceEntity()
                .setProcessId(42)
                .setInitialProcessVersion(7)
                .setCaseNumber("2026-0042")
                .setStarted(Instant.now());
        var config = new FormTriggerConfigV1();
        config.formSlug = "citizen-form";
        var expected = new IllegalStateException("Stop after resolving the theme.");

        when(elementDerivationService.derive(any(), any(), any())).thenReturn(DerivedRuntimeElementData.empty());
        when(processVersionRepository.findById(ProcessVersionEntityId.of(42, 7)))
                .thenReturn(Optional.of(processVersion));
        when(processRepository.findById(42)).thenReturn(Optional.of(
                new ProcessEntity().setId(42).setDepartmentId(20)
        ));
        when(themeService.resolveFormTheme(processVersion, form, 20)).thenThrow(expected);

        var result = assertThrows(IllegalStateException.class, () -> pdfService.renderCustomerSummary(
                form,
                new AuthoredElementValues(),
                FormPdfScope.Customer,
                processInstance,
                config,
                processNode
        ));

        assertSame(expected, result);
        verify(processVersionRepository).findById(ProcessVersionEntityId.of(42, 7));
        verify(themeService).resolveFormTheme(processVersion, form, 20);
    }

    @Test
    void injectBaseUrlIntoHTML_InsertsBaseTagIntoHead() throws Exception {
        var html = "<html><head><title>PDF</title></head><body><img src=\"/assets/logo.png\"/></body></html>";

        assertEquals(
                "<html><head><base href=\"https://prosuna.example/\"/><title>PDF</title></head><body><img src=\"/assets/logo.png\"/></body></html>",
                invokeInjectBaseUrlIntoHTML(html)
        );
    }

    @Test
    void injectBaseUrlIntoHTML_ReplacesExistingBaseTag() throws Exception {
        var html = "<html><head><base href=\"https://old.example/\"><title>PDF</title></head><body></body></html>";

        assertEquals(
                "<html><head><base href=\"https://prosuna.example/\"/><title>PDF</title></head><body></body></html>",
                invokeInjectBaseUrlIntoHTML(html)
        );
    }

    @Test
    void injectBaseUrlIntoHTML_ReturnsOriginalHtmlWhenHeadIsMissing() throws Exception {
        var html = "<div><img src=\"/assets/logo.png\"/></div>";

        assertEquals(html, invokeInjectBaseUrlIntoHTML(html));
    }

    @Test
    void injectBaseUrlIntoHTML_ReturnsNullForNullHtml() throws Exception {
        assertNull(invokeInjectBaseUrlIntoHTML(null));
    }

    @Test
    void resolvePdfDepartment_UsesFormDepartmentFirst() throws Exception {
        var formDepartment = new VDepartmentShadowedEntity().setId(10);
        var form = new FormLayoutElement().setManagingDepartmentId(10);

        when(vDepartmentShadowedRepository.findById(10)).thenReturn(Optional.of(formDepartment));

        assertSame(formDepartment, invokeResolvePdfDepartment(form, 42));
        verify(processRepository, never()).findById(anyInt());
    }

    @Test
    void resolvePdfDepartment_FallsBackToOwningProcessDepartment() throws Exception {
        var processDepartment = new VDepartmentShadowedEntity().setId(20);
        var process = new ProcessEntity()
                .setId(42)
                .setDepartmentId(20);
        var form = new FormLayoutElement();

        when(processRepository.findById(42)).thenReturn(Optional.of(process));
        when(vDepartmentShadowedRepository.findById(20)).thenReturn(Optional.of(processDepartment));

        assertSame(processDepartment, invokeResolvePdfDepartment(form, 42));
    }

    private String invokeInjectBaseUrlIntoHTML(String html) throws Exception {
        return (String) injectBaseUrlIntoHTMLMethod.invoke(pdfService, new Object[]{html});
    }

    private VDepartmentShadowedEntity invokeResolvePdfDepartment(FormLayoutElement form,
                                                                 Integer processId) throws Exception {
        return (VDepartmentShadowedEntity) resolvePdfDepartmentMethod.invoke(pdfService, form, processId);
    }

    private void mockPrintableFormDependencies() throws Exception {
        @SuppressWarnings("unchecked")
        HttpResponse<byte[]> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn("%PDF".getBytes(StandardCharsets.UTF_8));
        when(gotenbergConfig.getHost()).thenReturn("gotenberg");
        when(gotenbergConfig.getPort()).thenReturn("3000");
        when(httpService.postMultipart(any(), any())).thenReturn(response);
        when(elementDerivationService.derive(any(), any(), any())).thenReturn(DerivedRuntimeElementData.empty());
        when(systemConfigService.retrieve(ProviderNameSystemConfigDefinition.KEY))
                .thenReturn(new SystemConfigEntity().setValue("Example Provider"));
    }

    private static PrintableFormPdfData createPrintableForm(UUID pdfTemplateKey) {
        return new PrintableFormPdfData()
                .setPublicTitle("Antrag auf Beispielleistung")
                .setRootElement(new FormLayoutElement().setPublicTitle("Antrag auf Beispielleistung"))
                .setPdfTemplateKey(pdfTemplateKey);
    }

    private String captureSubmittedHtml(String filename) throws Exception {
        var multipartCaptor = ArgumentCaptor.forClass(MultipartUtils.MultipartBodyPublisher.class);
        verify(httpService).postMultipart(any(), multipartCaptor.capture());
        @SuppressWarnings("unchecked")
        var parts = (MultiValueMap<String, Object>) multipartCaptor.getValue().build();
        return parts.get("files")
                .stream()
                .filter(ByteArrayResource.class::isInstance)
                .map(ByteArrayResource.class::cast)
                .filter(part -> filename.equals(part.getFilename()))
                .findFirst()
                .map(part -> new String(part.getByteArray(), StandardCharsets.UTF_8))
                .orElseThrow();
    }
}
