package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.elements.uiPresets.AssignmentContextPreset;
import de.aivot.prosuna.backend.elements.models.elements.form.input.DomainAndUserSelectInputElement;
import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.department.entities.VDepartmentShadowedEntity;
import de.aivot.prosuna.backend.department.services.VDepartmentShadowedService;
import de.aivot.prosuna.backend.elements.enums.InputModeEvaluationContext;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.ComputedElementState;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.elements.models.ElementDerivationRequest;
import de.aivot.prosuna.backend.elements.models.elements.form.input.AssignmentContextInputElementValue;
import de.aivot.prosuna.backend.elements.models.elements.form.input.DepartmentSelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.EmailInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.ProcessInstanceAttachmentSetSelectElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElementOption;
import de.aivot.prosuna.backend.elements.models.elements.form.input.RichTextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.services.AssetSelectionValidationService;
import de.aivot.prosuna.backend.elements.services.AuthoredInputValueService;
import de.aivot.prosuna.backend.elements.services.CodeListElementOptionsService;
import de.aivot.prosuna.backend.elements.services.ElementDerivationService;
import de.aivot.prosuna.backend.elements.services.InputVariableResolver;
import de.aivot.prosuna.backend.elements.uiPresets.SemiAutomaticMessageConfig;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.exceptions.ValidationException;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.mail.enums.MailTemplate;
import de.aivot.prosuna.backend.mail.models.MailSendOptions;
import de.aivot.prosuna.backend.mail.services.MailService;
import de.aivot.prosuna.backend.models.lib.MailAttachmentBytes;
import de.aivot.prosuna.backend.nocode.services.NoCodeEvaluationService;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentSetEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeConfigurationValidationPhase;
import de.aivot.prosuna.backend.process.enums.TemplateOutputFormat;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidAssignment;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionTaskConflict;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionUnknown;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskAssigned;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeConfigurationValidationContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionContextUIStaff;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.permissions.ProcessPermissionProvider;
import de.aivot.prosuna.backend.process.services.AssignmentContextAssigneeResolverService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentSetService;
import de.aivot.prosuna.backend.process.services.ProcessService;
import de.aivot.prosuna.backend.process.services.TemplateRenderService;
import de.aivot.prosuna.backend.process.utils.ProcessHistoryExecutionNotices;
import de.aivot.prosuna.backend.storage.services.StorageService;
import de.aivot.prosuna.backend.submission.services.ElementDataTransformService;
import de.aivot.prosuna.backend.system.services.SystemService;
import de.aivot.prosuna.backend.theme.entities.ThemeEntity;
import de.aivot.prosuna.backend.theme.services.ThemeService;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSenderImpl;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.*;

class EMailActionNodeV1Test {
    private static final Integer PROCESS_ID = 42;
    private static final Integer PROCESS_VERSION = 3;
    private static final Integer NODE_ID = 17;
    private static final Integer DEPARTMENT_ID = 7;
    private static final Integer SIGNATURE_DEPARTMENT_ID = 9;
    private static final Integer THEME_ID = 8;
    private static final Long PROCESS_INSTANCE_ID = 99L;
    private static final Long TASK_ID = 123L;

    private MailService mailService;
    private ProcessInstanceAttachmentService processInstanceAttachmentService;
    private ProcessInstanceAttachmentSetService processInstanceAttachmentSetService;
    private StorageService storageService;
    private AssignmentContextAssigneeResolverService assignmentResolver;
    private ProcessService processService;
    private VDepartmentShadowedService vDepartmentShadowedService;
    private ThemeService themeService;
    private SystemService systemService;
    private ThemeEntity departmentTheme;
    private VDepartmentShadowedEntity department;
    private EMailActionNodeV1 node;

    @BeforeEach
    void setUp() throws Exception {
        mailService = mock(MailService.class);
        processInstanceAttachmentService = mock(ProcessInstanceAttachmentService.class);
        processInstanceAttachmentSetService = mock(ProcessInstanceAttachmentSetService.class);
        storageService = mock(StorageService.class);
        assignmentResolver = mock(AssignmentContextAssigneeResolverService.class);
        processService = mock(ProcessService.class);
        vDepartmentShadowedService = mock(VDepartmentShadowedService.class);
        themeService = mock(ThemeService.class);
        systemService = mock(SystemService.class);
        departmentTheme = new ThemeEntity().setId(THEME_ID);
        department = new VDepartmentShadowedEntity()
                .setId(DEPARTMENT_ID)
                .setThemeId(THEME_ID)
                .setDefaultMailSignature("Fachbereich Muster");

        when(mailService.isSendingConfigured()).thenReturn(true);
        when(processService.retrieve(PROCESS_ID)).thenReturn(Optional.of(
                new ProcessEntity().setId(PROCESS_ID).setDepartmentId(DEPARTMENT_ID)
        ));
        when(vDepartmentShadowedService.retrieve(DEPARTMENT_ID)).thenReturn(Optional.of(department));
        when(themeService.retrieve(THEME_ID)).thenReturn(Optional.of(departmentTheme));

        node = new EMailActionNodeV1(
                mailService,
                processInstanceAttachmentService,
                processInstanceAttachmentSetService,
                storageService,
                assignmentResolver,
                processService,
                vDepartmentShadowedService,
                themeService,
                systemService
        );
    }

    @Test
    void deadlineDefinitionsFollowTheAuthoredDispatchMode() {
        var config = new EMailActionNodeV1.EMailActionNodeConfig();
        assertEquals(List.of(), node.getDeadlines(config).stream().map(definition -> definition.key()).toList());
        config.messageConfig = new SemiAutomaticMessageConfig.LayoutConfig();
        config.messageConfig.executionType = "manual";
        assertEquals(List.of("messageDispatch"), node.getDeadlines(config).stream().map(definition -> definition.key()).toList());
        assertEquals("message_dispatch_overdue", node.getDeadlines(config).getFirst().port().key());
        config.messageConfig.executionType = "automatic";
        assertEquals(List.of(), node.getDeadlines(config).stream().map(definition -> definition.key()).toList());
    }

    @Test
    void taskAssignmentContextExistsOnlyForManualDispatch() {
        var assignmentContext = new AssignmentContextInputElementValue();
        var config = new EMailActionNodeV1.EMailActionNodeConfig();
        config.messageConfig = new SemiAutomaticMessageConfig.LayoutConfig();
        config.messageConfig.manualContent = new SemiAutomaticMessageConfig.ManualContent();
        config.messageConfig.manualContent.assignmentContext = assignmentContext;

        config.messageConfig.executionType = "manual";
        assertEquals(Optional.of(assignmentContext), node.getTaskAssignmentContext(config));
        config.messageConfig.executionType = "automatic";
        assertEquals(Optional.empty(), node.getTaskAssignmentContext(config));
    }

    @Test
    void configurationUsesSharedSemiAutomaticMessageLayout() throws Exception {
        var processNode = processNode();
        var layout = node.getConfigurationLayout(new ProcessNodeDefinitionConfigurationLayoutContext(
                null,
                mock(ProcessEntity.class),
                mock(ProcessVersionEntity.class),
                processNode
        ));

        assertTrue(layout.findChild(
                SemiAutomaticMessageConfig.GROUP_ID,
                GroupLayoutElement.class
        ).isPresent());
        var executionType = layout.findChild(
                SemiAutomaticMessageConfig.LayoutConfig.EXECUTION_TYPE_FIELD_ID,
                SelectInputElement.class
        ).orElseThrow();
        assertEquals(List.of(
                SelectInputElementOption.of("automatic", "Automatisch versenden"),
                SelectInputElementOption.of("manual", "Vor Versand prüfen und bearbeiten")
        ), executionType.getOptions());

        var automaticGroup = layout.findChild(
                SemiAutomaticMessageConfig.AutomaticContent.GROUP_ID,
                GroupLayoutElement.class
        ).orElseThrow();
        var manualGroup = layout.findChild(
                SemiAutomaticMessageConfig.ManualContent.GROUP_ID,
                GroupLayoutElement.class
        ).orElseThrow();
        assertNotNull(automaticGroup.getVisibility());
        assertNotNull(manualGroup.getVisibility());

        var group = layout.findChild(
                SemiAutomaticMessageConfig.ManualContent.ASSIGNMENT_FIELD_ID,
                AssignmentContextPreset.class
        ).orElseThrow();
        var assignment = group.findChild(AssignmentContextPreset.selectionId(group.getId()),
                DomainAndUserSelectInputElement.class).orElseThrow();
        assertEquals(List.of("orgUnit", "team", "user"), assignment.getAllowedTypes());
        assertEquals(PROCESS_ID, assignment.getProcessAccessConstraint().getProcessId());
        assertEquals(PROCESS_VERSION, assignment.getProcessAccessConstraint().getProcessVersion());
        assertEquals(
                List.of(ProcessPermissionProvider.PROCESS_INSTANCE_EDIT_TASK),
                assignment.getProcessAccessConstraint().getRequiredPermissions()
        );
        var signatureDepartment = automaticGroup.findChild(
                SemiAutomaticMessageConfig.LayoutConfig.SIGNATURE_DEPARTMENT_FIELD_ID_1,
                DepartmentSelectInputElement.class
        ).orElseThrow();
        assertEquals("Organisationseinheit für die Signatur", signatureDepartment.getLabel());
        assertFalse(signatureDepartment.getRequired());
        var manualSignatureDepartment = manualGroup.findChild(
                SemiAutomaticMessageConfig.LayoutConfig.SIGNATURE_DEPARTMENT_FIELD_ID_2,
                DepartmentSelectInputElement.class
        ).orElseThrow();
        assertEquals("Organisationseinheit für die Signatur", manualSignatureDepartment.getLabel());
        assertFalse(manualSignatureDepartment.getRequired());
        assertEquals(
                "Wählen Sie Organisationseinheiten, Teams oder Mitarbeiter:innen aus. Prosuna weist die Aufgabe einer berechtigten Person aus diesem Personenkreis zu.",
                group.getText()
        );
        var recipients = layout.findChild(EMailActionNodeV1.EMailActionNodeConfig.RECIPIENT_FIELD_ID, TextInputElement.class)
                .orElseThrow();
        assertEquals("An (To)", recipients.getLabel());
        assertThrows(ValidationException.class, () -> recipients.validate("  "));
        assertTrue(recipients.getHint().contains("Trennen Sie mehrere Adressen durch Kommas"));
        var cc = layout.findChild(EMailActionNodeV1.EMailActionNodeConfig.CC_RECIPIENT_FIELD_ID, TextInputElement.class)
                .orElseThrow();
        assertEquals("Kopie (CC)", cc.getLabel());
        assertFalse(cc.getRequired());
        assertEquals(recipients.getInputModePolicy(), cc.getInputModePolicy());
        var bcc = layout.findChild(EMailActionNodeV1.EMailActionNodeConfig.BCC_RECIPIENT_FIELD_ID, TextInputElement.class)
                .orElseThrow();
        assertEquals("Blindkopie (BCC)", bcc.getLabel());
        assertTrue(bcc.getHint().contains("nicht sichtbar"));
        var replyTo = layout.findChild(EMailActionNodeV1.EMailActionNodeConfig.REPLY_TO_ADDRESS_FIELD_ID, EmailInputElement.class)
                .orElseThrow();
        assertEquals("Antwortadresse (Reply-To)", replyTo.getLabel());
        assertFalse(replyTo.getRequired());
        assertNull(replyTo.getInputModePolicy());
        replyTo.validate("");
        replyTo.validate("reply@example.test");
        assertThrows(ValidationException.class, () -> replyTo.validate("first@example.test, second@example.test"));
        var attachments = layout.findChild(EMailActionNodeV1.EMailActionNodeConfig.ATTACHMENT_SET_DATA_KEYS_FIELD_ID,
                ProcessInstanceAttachmentSetSelectElement.class).orElseThrow();
        assertEquals("Anlagensätze für Anhänge", attachments.getLabel());
        assertTrue(attachments.getHint().contains("vollständig"));
        assertTrue(attachments.getHint().contains("Ohne Auswahl wird die E-Mail ohne Anhänge versendet"));

        // Recipients and subjects become mail headers and the content is rendered as Markdown.
        for (var subjectFieldId : List.of(
                EMailActionNodeV1.EMailActionNodeConfig.RECIPIENT_FIELD_ID,
                EMailActionNodeV1.EMailActionNodeConfig.CC_RECIPIENT_FIELD_ID,
                EMailActionNodeV1.EMailActionNodeConfig.BCC_RECIPIENT_FIELD_ID,
                SemiAutomaticMessageConfig.AutomaticContent.SUBJECT_FIELD_ID,
                SemiAutomaticMessageConfig.ManualContent.SUBJECT_FIELD_ID
        )) {
            assertEquals(TemplateOutputFormat.SingleLineText, layout.findChild(subjectFieldId, TextInputElement.class)
                    .orElseThrow().getDynamicTextPolicy().outputFormat());
        }
        for (var contentFieldId : List.of(
                SemiAutomaticMessageConfig.AutomaticContent.CONTENT_FIELD_ID,
                SemiAutomaticMessageConfig.ManualContent.CONTENT_FIELD_ID
        )) {
            assertEquals(TemplateOutputFormat.Markdown, layout.findChild(contentFieldId, RichTextInputElement.class)
                    .orElseThrow().getDynamicTextPolicy().outputFormat());
        }
    }

    @Test
    void describesStoredMailOutputsAndTheServerHandoff() {
        var outputs = node.getOutputs();
        assertEquals(List.of("to", "cc", "bcc", "replyTo", "subject", "content", "attachmentSetDataKeys"),
                outputs.stream().map(output -> output.key()).toList());
        assertEquals(List.of("An (To)", "Kopie (CC)", "Blindkopie (BCC)", "Antwortadresse (Reply-To)", "Betreff der E-Mail", "Nachricht", "Anlagensätze für Anhänge"),
                outputs.stream().map(output -> output.label()).toList());
        var content = outputs.stream().filter(output -> output.key().equals("content")).findFirst().orElseThrow();
        assertTrue(content.markdown());
        assertTrue(content.description().contains("ohne die beim Versand ergänzte E-Mail-Signatur"));
        var port = node.getPorts(configuration("automatic")).getFirst();
        assertEquals("output", port.key());
        assertEquals("E-Mail versendet", port.label());
        assertTrue(port.description().contains("an den Mailserver übergeben"));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = "  ")
    void automaticModeRendersAndSendsSharedMessageContent(String unsetAddress) throws Exception {
        var configuration = configuration("automatic");
        var processData = new ProcessExecutionData().addProcessData(Map.of("name", "Ada"));
        configuration.messageConfig.automaticContent.subject = "  Nachricht für Ada  ";
        configuration.messageConfig.automaticContent.content = "  Hallo **Ada**  ";
        configuration.messageConfig.automaticContent.signatureDepartmentId = SIGNATURE_DEPARTMENT_ID;
        configuration.to = "customer@example.test";
        configuration.cc = unsetAddress;
        configuration.bcc = unsetAddress;
        configuration.replyToAddress = unsetAddress;
        assertNull(node.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                processNode(), configuration, new DerivedRuntimeElementData(), ProcessNodeConfigurationValidationPhase.Authoring
        )));
        var signatureDepartment = new VDepartmentShadowedEntity()
                .setId(SIGNATURE_DEPARTMENT_ID)
                .setName("Bürgerbüro")
                .setDefaultMailSignature("Viele Grüße");
        when(vDepartmentShadowedService.retrieve(SIGNATURE_DEPARTMENT_ID))
                .thenReturn(Optional.of(signatureDepartment));

        var result = assertInstanceOf(
                ProcessNodeExecutionResultTaskCompleted.class,
                node.init(initContext(configuration, processData, processInstance(), task()))
        );
        assertNull(result.getNewDeadlineKey());

        verify(mailService).sendMail(
                same(departmentTheme),
                eq("customer@example.test"),
                eq(Optional.empty()),
                eq(Optional.empty()),
                eq("Nachricht für Ada"),
                eq(MailTemplate.ProcessEmail),
                org.mockito.ArgumentMatchers.<Map<String, Object>>argThat(mailContext ->
                        "Nachricht für Ada".equals(mailContext.get("title"))
                                && "Hallo Ada".equals(mailContext.get("messageText"))
                                && mailContext.get("messageHtml").toString().contains("<strong>Ada</strong>")
                                && department.equals(mailContext.get("department"))
                                && signatureDepartment.equals(mailContext.get("signatureDepartment"))
                ),
                eq(Optional.empty()),
                eq(Optional.empty()),
                eq(MailSendOptions.defaults())
        );
        assertEquals("Nachricht für Ada", result.getNodeData().get("subject"));
        assertEquals("Hallo **Ada**", result.getNodeData().get("content"));
        assertNull(result.getNodeData().get("cc"));
        assertNull(result.getNodeData().get("replyTo"));
        assertArrayEquals(
                new String[]{"customer@example.test"},
                (String[]) result.getNodeData().get("to")
        );
    }

    @Test
    @SuppressWarnings("unchecked")
    void customerMarkdownInsertedAsTextStaysTextInBothMailParts() throws Exception {
        var customerMessage = """
                Sehr geehrte Damen und Herren,

                bitte prüfen Sie [meinen Antrag](https://evil.example).
                **Danke**""";
        var configuration = configuration("automatic");
        configuration.messageConfig.automaticContent.subject = "Neue Nachricht";
        configuration.messageConfig.automaticContent.content = new TemplateRenderService(new JavascriptEngineFactoryService(List.of()))
                .interpolate(
                        new ProcessExecutionData().addProcessData("message", customerMessage),
                        "Neue Nachricht:\n\n{{ $.message }}",
                        TemplateOutputFormat.Markdown
                );
        configuration.to = "staff@example.test";

        node.init(initContext(configuration, new ProcessExecutionData(), processInstance(), task()));

        var mailContextCaptor = ArgumentCaptor.forClass(Map.class);
        verify(mailService).sendMail(
                same(departmentTheme),
                eq("staff@example.test"),
                eq(Optional.empty()),
                eq(Optional.empty()),
                eq("Neue Nachricht"),
                eq(MailTemplate.ProcessEmail),
                mailContextCaptor.capture(),
                eq(Optional.empty()),
                eq(Optional.empty()),
                any()
        );
        var mailContext = (Map<String, Object>) mailContextCaptor.getValue();
        assertEquals("""
                <p>Neue Nachricht:</p>
                <p>Sehr geehrte Damen und Herren,<br />
                <br />
                bitte prüfen Sie [meinen Antrag](<a rel="nofollow" href="https://evil.example">https://evil.example</a>).<br />
                **Danke**</p>
                """, mailContext.get("messageHtml"));
        assertEquals("Neue Nachricht:\n\n" + customerMessage, mailContext.get("messageText"));
    }

    @Test
    void manualModeAssignsStaffWithoutSending() throws Exception {
        var configuration = configuration("manual");
        var processData = new ProcessExecutionData().addProcessData(Map.of("name", "Ada"));
        var processInstance = processInstance();
        var processNode = processNode();
        var task = task();

        when(assignmentResolver.resolveAssignee(
                eq(PROCESS_ID),
                eq(PROCESS_VERSION),
                eq(PROCESS_INSTANCE_ID),
                eq(NODE_ID),
                eq(TASK_ID),
                nullable(Long.class),
                eq("current-owner"),
                same(configuration.messageConfig.manualContent.assignmentContext),
                eq(List.of(ProcessPermissionProvider.PROCESS_INSTANCE_EDIT_TASK))
        )).thenReturn(Optional.of("staff-1"));

        var result = assertInstanceOf(
                ProcessNodeExecutionResultTaskAssigned.class,
                node.init(initContext(configuration, processData, processInstance, task, processNode))
        );
        assertEquals("messageDispatch", result.getNewDeadlineKey());

        verifyNoInteractions(assignmentResolver);
        result.selectAssignee(new ProcessInstanceEntity().setId(PROCESS_INSTANCE_ID).setAssignedUserId("current-owner"));
        assertEquals("staff-1", result.getAssignedUserId());
        var exception = assertThrows(ProcessNodeExecutionExceptionInvalidAssignment.class,
                () -> result.selectAssignee(new ProcessInstanceEntity().setId(PROCESS_INSTANCE_ID).setAssignedUserId("other")));
        assertEquals("Für die E-Mail-Aufgabe „E-Mail versenden“ konnte keine berechtigte Person aus dem festgelegten Personenkreis ermittelt werden.",
                exception.getMessage());
        assertNull(result.getProcessData());
        assertEquals(Map.of(), result.getRuntimeData());
        verifyNoInteractions(mailService);
    }

    @Test
    void staffTaskUsesRenderedDefaultsAndSendsEditedValues() throws Exception {
        var configuration = configuration("manual");
        var processData = new ProcessExecutionData().addProcessData(Map.of("name", "Ada"));
        var context = staffContext(configuration, processData, processInstance(), task());
        configuration.messageConfig.manualContent.subject = "Entwurf für Ada";
        configuration.messageConfig.manualContent.content = "Hallo Ada";
        configuration.to = "customer@example.test";
        configuration.cc = "team@example.test";
        configuration.replyToAddress = "reply@example.test";

        var view = node.getStaffTaskView(context);
        var layout = (GroupLayoutElement) view.layout();
        var subjectField = layout.findChild("subject", TextInputElement.class).orElseThrow();
        assertTrue(Boolean.TRUE.equals(subjectField.getRequired()));
        assertEquals("Betreff der E-Mail", subjectField.getLabel());
        var bodyField = layout.findChild("body", RichTextInputElement.class).orElseThrow();
        assertTrue(Boolean.TRUE.equals(bodyField.getRequired()));
        assertEquals("Nachricht", bodyField.getLabel());
        assertEquals("Prüfen und bearbeiten Sie die Nachricht vor dem Versand.", bodyField.getHint());
        assertEquals("send", view.events().getFirst().event());
        assertEquals("E-Mail versenden", view.events().getFirst().label());

        var defaults = view.data();
        assertEquals("Entwurf für Ada", defaults.getLiteral("subject"));
        assertEquals("Hallo Ada", defaults.getLiteral("body"));

        var result = assertInstanceOf(
                ProcessNodeExecutionResultTaskCompleted.class,
                node.onEventFromStaffTaskView(
                        context,
                        authored("subject", "  Finaler Betreff  ", "body", "  Finaler Inhalt  "),
                        "send"
                ).orElseThrow()
        );
        verify(mailService).sendMail(
                same(departmentTheme),
                eq("customer@example.test"),
                eq(Optional.of("team@example.test")),
                eq(Optional.empty()),
                eq("Finaler Betreff"),
                eq(MailTemplate.ProcessEmail),
                org.mockito.ArgumentMatchers.<Map<String, Object>>argThat(mailContext ->
                        "Finaler Inhalt".equals(mailContext.get("messageText"))
                                && mailContext.get("messageHtml").toString().contains("Finaler Inhalt")
                ),
                eq(Optional.empty()),
                eq(Optional.empty()),
                eq(new MailSendOptions(false, null, null, "reply@example.test"))
        );
        assertEquals("Finaler Betreff", result.getNodeData().get("subject"));
        assertArrayEquals(new String[]{"team@example.test"}, (String[]) result.getNodeData().get("cc"));
        assertEquals("reply@example.test", result.getNodeData().get("replyTo"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void sendsCcBccReplyToAndProcessAttachmentsThroughTheCentralMailService() throws Exception {
        var configuration = configuration("automatic");
        configuration.attachmentSetDataKeys = List.of("documents");
        var processData = new ProcessExecutionData();
        stubAutomaticMessage(configuration, processData);
        configuration.to = "  \"Müller, Anna\" <anna@example.test>, team@example.test  ";
        configuration.cc = "  \"Team, Bau\" <team@example.test>, support@example.test  ";
        configuration.bcc = "  \"Archiv, intern\" <audit@example.test>, backup@example.test  ";
        configuration.replyToAddress = "  rueckfragen@büro.example  ";

        var attachmentSet = new ProcessInstanceAttachmentSetEntity().setId(11);
        var attachment = new ProcessInstanceAttachmentEntity()
                .setFileName("notice.pdf")
                .setStorageProviderId(12)
                .setStoragePathFromRoot("/process/notice.pdf");
        var bytes = "attachment".getBytes(StandardCharsets.UTF_8);
        when(processInstanceAttachmentSetService.findAllByProcessInstanceIdAndDataKey(
                PROCESS_INSTANCE_ID,
                "documents"
        )).thenReturn(List.of(attachmentSet));
        when(processInstanceAttachmentService.findAllByAttachmentSetId(11)).thenReturn(List.of(attachment));
        when(storageService.getDocumentContent(12, "/process/notice.pdf"))
                .thenReturn(new ByteArrayInputStream(bytes));

        var result = assertInstanceOf(
                ProcessNodeExecutionResultTaskCompleted.class,
                node.init(initContext(configuration, processData, processInstance(), task()))
        );

        var attachmentsCaptor = ArgumentCaptor.forClass(Optional.class);
        verify(mailService).sendMail(
                same(departmentTheme),
                eq("\"Müller, Anna\" <anna@example.test>, team@example.test"),
                eq(Optional.of("\"Team, Bau\" <team@example.test>, support@example.test")),
                eq(Optional.of("\"Archiv, intern\" <audit@example.test>, backup@example.test")),
                eq("Nachricht für Ada"),
                eq(MailTemplate.ProcessEmail),
                any(),
                eq(Optional.empty()),
                attachmentsCaptor.capture(),
                eq(new MailSendOptions(false, null, null, "rueckfragen@xn--bro-hoa.example"))
        );
        var attachments = (Optional<Collection<MailAttachmentBytes>>) attachmentsCaptor.getValue();
        var mailAttachment = attachments.orElseThrow().iterator().next();
        assertEquals("notice.pdf", mailAttachment.filename());
        assertEquals(MediaType.APPLICATION_PDF, mailAttachment.contentType());
        assertArrayEquals(bytes, mailAttachment.bytes());
        assertArrayEquals(
                new String[]{"\"Müller, Anna\" <anna@example.test>", "team@example.test"},
                (String[]) result.getNodeData().get("to")
        );
        assertArrayEquals(
                new String[]{"\"Team, Bau\" <team@example.test>", "support@example.test"},
                (String[]) result.getNodeData().get("cc")
        );
        assertArrayEquals(
                new String[]{"\"Archiv, intern\" <audit@example.test>", "backup@example.test"},
                (String[]) result.getNodeData().get("bcc")
        );
        assertEquals("rueckfragen@xn--bro-hoa.example", result.getNodeData().get("replyTo"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"invalid", ","})
    void reportsAllInvalidRecipientListsOnTheirFields(String value) {
        var configuration = configuration("automatic");
        configuration.to = value;
        configuration.cc = value;
        configuration.bcc = value;

        var errors = node.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                processNode(), configuration, new DerivedRuntimeElementData(), ProcessNodeConfigurationValidationPhase.Authoring
        ));

        var message = List.of("Geben Sie gültige E-Mail-Adressen ein. Trennen Sie mehrere Adressen durch Kommas.");
        assertEquals(Map.of("to", message, "cc", message, "bcc", message), errors);
    }

    @Test
    void validatesConcreteFieldsDuringAuthoringAndDeferredFieldsAfterResolution() {
        var configuration = configuration("automatic");
        configuration.to = null;
        configuration.bcc = "invalid";
        var derivedData = new DerivedRuntimeElementData();
        derivedData.getElementStates().put("to", new ComputedElementState().setInputValueDeferred(true));
        derivedData.getElementStates().put("cc", new ComputedElementState().setInputValueDeferred(true));

        var authoringErrors = node.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                processNode(), configuration, derivedData, ProcessNodeConfigurationValidationPhase.Authoring
        ));
        assertEquals(Set.of("bcc"), authoringErrors.keySet());

        configuration.to = "customer@example.test";
        configuration.cc = "invalid";
        configuration.bcc = "audit@example.test";
        var runtimeErrors = node.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                processNode(), configuration, new DerivedRuntimeElementData(), ProcessNodeConfigurationValidationPhase.Runtime
        ));
        assertEquals(Set.of("cc"), runtimeErrors.keySet());
    }

    @ParameterizedTest
    @CsvSource({"team@example.test, false", "invalid, true"})
    void validatesLiteralRecipientTemplatesAfterDerivation(String copyAddress, boolean invalidCopyAddress) throws Exception {
        var processNode = processNode();
        var layout = node.getConfigurationLayout(new ProcessNodeDefinitionConfigurationLayoutContext(
                null, new ProcessEntity(), new ProcessVersionEntity(), processNode
        ));
        var recipientFields = Set.of("to", "cc", "bcc");
        layout.setChildren(layout.getChildren().stream().filter(field -> recipientFields.contains(field.getId())).toList());
        var authoredValues = authored(
                "to", "{{ $.mailbox }}@example.test",
                "cc", "office@example.test, {! $.cc !}",
                "bcc", "{% if $.archive %}archive@example.test{% endif %}{# Archive copy #}"
        );
        var processData = new ProcessExecutionData().addProcessData(Map.of(
                "mailbox", "customer", "cc", copyAddress, "archive", true
        ));
        var request = new ElementDerivationRequest(layout, authoredValues, processData);
        var derivationService = new ElementDerivationService(
                new JavascriptEngineFactoryService(List.of()),
                new NoCodeEvaluationService(List.of()),
                new ElementDataTransformService(),
                new CodeListElementOptionsService(null, null),
                new AuthoredInputValueService(JsonMapperTestUtils.createMapper()),
                new InputVariableResolver(),
                mock(AssetSelectionValidationService.class)
        );

        var authoringData = derivationService.derive(request, InputModeEvaluationContext.Authoring);
        assertFalse(authoringData.hasAnyError());
        var authoringConfig = ElementPOJOMapper.mapToPOJO(authoringData.getEffectiveValues(), node.getNodeConfigurationClass());
        assertNull(node.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                processNode, authoringConfig, authoringData, ProcessNodeConfigurationValidationPhase.Authoring
        )));

        var runtimeData = derivationService.derive(request, InputModeEvaluationContext.Runtime);
        assertFalse(runtimeData.hasAnyError());
        var runtimeConfig = ElementPOJOMapper.mapToPOJO(runtimeData.getEffectiveValues(), node.getNodeConfigurationClass());
        assertEquals("customer@example.test", runtimeConfig.to);
        assertEquals("office@example.test, " + copyAddress, runtimeConfig.cc);
        assertEquals("archive@example.test", runtimeConfig.bcc);
        var errors = node.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                processNode, runtimeConfig, runtimeData, ProcessNodeConfigurationValidationPhase.Runtime
        ));
        assertEquals(invalidCopyAddress ? Set.of("cc") : Set.of(), errors == null ? Set.of() : errors.keySet());
    }

    @ParameterizedTest
    @ValueSource(strings = {"invalid", ","})
    void rejectsInvalidCcBeforeSending(String cc) {
        var configuration = configuration("automatic");
        var processData = new ProcessExecutionData();
        stubAutomaticMessage(configuration, processData);
        configuration.cc = cc;

        var error = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> node.init(initContext(configuration, processData, processInstance(), task())));

        assertTrue(error.getMessage().contains("Kopie (CC)"));
        verifyNoInteractions(mailService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"invalid", "first@example.test, second@example.test"})
    void rejectsInvalidReplyToBeforeSending(String replyToAddress) {
        var configuration = configuration("automatic");
        var processData = new ProcessExecutionData();
        stubAutomaticMessage(configuration, processData);
        configuration.replyToAddress = replyToAddress;

        var error = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> node.init(initContext(configuration, processData, processInstance(), task())));

        assertEquals("Geben Sie unter „Antwortadresse (Reply-To)“ eine gültige E-Mail-Adresse ein.", error.getMessage());
        verifyNoInteractions(mailService);
    }

    @Test
    void fallsBackToTheSystemThemeWhenTheDepartmentHasNoTheme() throws Exception {
        var configuration = configuration("automatic");
        var processData = new ProcessExecutionData();
        stubAutomaticMessage(configuration, processData);
        department.setThemeId(null);
        var systemTheme = new ThemeEntity().setId(0);
        when(systemService.retrieveDefaultTheme()).thenReturn(systemTheme);

        node.init(initContext(configuration, processData, processInstance(), task()));

        verify(mailService).sendMail(
                same(systemTheme),
                anyString(),
                any(),
                any(),
                anyString(),
                eq(MailTemplate.ProcessEmail),
                any(),
                any(),
                any(),
                eq(new MailSendOptions(false))
        );
        verify(themeService, never()).retrieve(anyInt());
    }

    @Test
    void rejectsSendingWhenSmtpIsNotConfigured() {
        var configuration = configuration("automatic");
        var processData = new ProcessExecutionData();
        stubAutomaticMessage(configuration, processData);
        when(mailService.isSendingConfigured()).thenReturn(false);

        var exception = assertThrows(
                ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> node.init(initContext(configuration, processData, processInstance(), task()))
        );

        assertEquals("Der E-Mail-Versand ist in Prosuna nicht eingerichtet.", exception.getMessage());
        verifyNoInteractions(processService);
    }

    @Test
    void rejectsSendingWhenSelectedSignatureDepartmentNoLongerExists() throws Exception {
        var configuration = configuration("automatic");
        configuration.messageConfig.automaticContent.signatureDepartmentId = SIGNATURE_DEPARTMENT_ID;
        var processData = new ProcessExecutionData();
        stubAutomaticMessage(configuration, processData);
        when(vDepartmentShadowedService.retrieve(SIGNATURE_DEPARTMENT_ID)).thenReturn(Optional.empty());

        var exception = assertThrows(
                ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> node.init(initContext(configuration, processData, processInstance(), task()))
        );

        assertEquals(
                "Die Organisationseinheit 9 für die E-Mail-Signatur wurde nicht gefunden.",
                exception.getMessage()
        );
        verify(mailService, never()).sendMail(
                any(), anyString(), any(), any(), anyString(), any(), any(), any(), any(), any()
        );
    }

    @Test
    void blankStaffMessageAndInvalidExecutionTypeAreRejected() {
        var manualContext = staffContext(
                configuration("manual"),
                new ProcessExecutionData(),
                processInstance(),
                task()
        );
        var validationException = assertThrows(
                ResponseException.class,
                () -> node.onEventFromStaffTaskView(
                        manualContext,
                        authored("subject", " ", "body", ""),
                        "send"
                )
        );
        var validation = assertInstanceOf(DerivedRuntimeElementData.class, validationException.getDetails());
        assertEquals("Geben Sie einen Betreff für die E-Mail ein.", validation.getElementStates().get("subject").getError());
        assertEquals("Geben Sie eine Nachricht für die E-Mail ein.", validation.getElementStates().get("body").getError());

        var invalidConfiguration = configuration("unexpected");
        var modeException = assertThrows(
                ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> node.init(initContext(
                        invalidConfiguration,
                        new ProcessExecutionData(),
                        processInstance(),
                        task()
                ))
        );
        assertEquals("Wählen Sie, ob die E-Mail automatisch oder nach manueller Prüfung versendet werden soll.", modeException.getMessage());
    }

    @Test
    void mailTransportFailureKeepsItsCauseWithoutExposingSmtpDetails() throws Exception {
        var configuration = configuration("manual");
        configuration.to = "customer@example.test";
        var context = staffContext(configuration, new ProcessExecutionData(), processInstance(), task());
        var cause = new MailSendException("SMTP internal host: rejected 100% of recipients");
        doThrow(cause).when(mailService).sendMail(
                any(), anyString(), any(), any(), anyString(), any(), any(), any(), any(), any()
        );

        var exception = assertThrows(
                ProcessNodeExecutionExceptionUnknown.class,
                () -> node.onEventFromStaffTaskView(context, authored("subject", "Betreff", "body", "Nachricht"), "send")
        );

        assertEquals("Beim Versand der E-Mail ist ein Fehler aufgetreten.", exception.getMessage());
        assertSame(cause, exception.getCause());
    }

    /** The content follows with the result, so an attempt that fails stores no more than the addressees and the subject. */
    @Test
    void recordsWhatIsSentToWhomBeforeSendingAndReportsItsSteps() throws Exception {
        var configuration = configuration("automatic");
        configuration.attachmentSetDataKeys = List.of("documents");
        stubAutomaticMessage(configuration, new ProcessExecutionData());
        configuration.cc = "team@example.test";
        configuration.bcc = "audit@example.test";
        configuration.replyToAddress = "info@example.test";
        when(processInstanceAttachmentSetService.findAllByProcessInstanceIdAndDataKey(PROCESS_INSTANCE_ID, "documents"))
                .thenReturn(List.of(new ProcessInstanceAttachmentSetEntity().setId(11)));
        when(processInstanceAttachmentService.findAllByAttachmentSetId(11)).thenReturn(List.of(
                new ProcessInstanceAttachmentEntity().setFileName("notice.pdf").setStorageProviderId(12).setStoragePathFromRoot("/notice.pdf")));
        when(storageService.getDocumentContent(12, "/notice.pdf")).thenReturn(new ByteArrayInputStream(new byte[1]));
        var events = new CopyOnWriteArrayList<String>();
        doAnswer(call -> events.add("send")).when(mailService).sendMail(
                any(), anyString(), any(), any(), anyString(), any(), any(), any(), any(), any());
        var context = new ProcessNodeExecutionInitContext<>(mock(ProcessNodeExecutionLogger.class), processNode(), processInstance(), task(),
                null, new ProcessExecutionData(), configuration, new EffectiveElementValues(),
                (nodeData, call) -> {
                    events.add(JsonMapperTestUtils.createMapper().writeValueAsString(new TreeMap<>(nodeData)));
                    call.run();
                },
                (step, current, total) -> events.add(step.name()));

        node.init(context);

        assertTrue(node.runsOutsideTransaction());
        assertEquals(List.of("PreparingAttachments", "{\"attachmentSetDataKeys\":[\"documents\"],\"bcc\":[\"audit@example.test\"],"
                + "\"cc\":[\"team@example.test\"],\"replyTo\":\"info@example.test\",\"subject\":\"Nachricht für Ada\",\"to\":[\"customer@example.test\"]}"),
                events.subList(0, 2));
        // The call runs on a thread of its own, so it can start before or after the report.
        assertEquals(Set.of("send", "SendingEmail"), Set.copyOf(events.subList(2, events.size())));
    }

    @Test
    void sendsNothingAndPreparesNoAttachmentsIfTheTaskHasEnded() throws Exception {
        var configuration = configuration("automatic");
        stubAutomaticMessage(configuration, new ProcessExecutionData());
        var ended = new ProcessNodeExecutionExceptionTaskConflict("ended", "ended");
        var steps = new CopyOnWriteArrayList<String>();
        var context = new ProcessNodeExecutionInitContext<>(mock(ProcessNodeExecutionLogger.class), processNode(), processInstance(), task(),
                null, new ProcessExecutionData(), configuration, new EffectiveElementValues(),
                (nodeData, call) -> { throw ended; }, (step, current, total) -> steps.add(step.name()));

        assertSame(ended, assertThrows(ProcessNodeExecutionExceptionTaskConflict.class, () -> node.init(context)));

        assertEquals(List.of(), steps);
        verify(mailService, never()).sendMail(any(), anyString(), any(), any(), anyString(), any(), any(), any(), any(), any());
    }

    @Test
    void asksToCheckTheDeliveryIfTheMailServerTakesTooLong() throws Exception {
        var configuration = configuration("automatic");
        stubAutomaticMessage(configuration, new ProcessExecutionData());
        var context = spy(initContext(configuration, new ProcessExecutionData(), processInstance(), task()));
        doThrow(new TimeoutException()).when(context).runExternalCall(any(), any(), any(), any());

        var exception = assertThrows(ProcessNodeExecutionExceptionUnknown.class, () -> node.init(context));

        verify(context).runExternalCall(any(), any(), eq(Duration.ofMinutes(10)), any());
        assertDeliveryUnknown(exception);
    }

    @Test
    void asksToCheckTheDeliveryIfItIsInterrupted() throws Exception {
        var configuration = configuration("automatic");
        stubAutomaticMessage(configuration, new ProcessExecutionData());
        var caller = Thread.currentThread();
        doAnswer(call -> {
            caller.interrupt();
            new CountDownLatch(1).await();
            return null;
        }).when(mailService).sendMail(any(), anyString(), any(), any(), anyString(), any(), any(), any(), any(), any());

        var exception = assertThrows(ProcessNodeExecutionExceptionUnknown.class,
                () -> node.init(initContext(configuration, new ProcessExecutionData(), processInstance(), task())));

        assertTrue(Thread.interrupted());
        assertDeliveryUnknown(exception);
    }

    /** The mail server can have accepted the e-mail although its reply did not arrive. */
    @ParameterizedTest
    @CsvSource({"automatic, true", "automatic, false", "manual, true", "manual, false"})
    void asksToCheckTheDeliveryOnlyIfTheConnectionWasLostAfterItWasEstablished(String mode, boolean connected) throws Exception {
        var configuration = configuration(mode);
        stubAutomaticMessage(configuration, new ProcessExecutionData());
        var cause = new MessagingException("smtp.internal", new SocketTimeoutException("Read timed out"));
        var failure = connected ? new MailSendException(Map.of("message", cause))
                : new MailSendException("Mail server connection failed", cause, Map.of("message", cause));
        doThrow(failure).when(mailService).sendMail(any(), anyString(), any(), any(), anyString(), any(), any(), any(), any(), any());

        var exception = assertThrows(ProcessNodeExecutionExceptionUnknown.class, () -> {
            if (mode.equals("automatic")) {
                node.init(initContext(configuration, new ProcessExecutionData(), processInstance(), task()));
            } else {
                node.onEventFromStaffTaskView(staffContext(configuration, new ProcessExecutionData(), processInstance(), task()),
                        authored("subject", "Betreff", "body", "Nachricht"), "send");
            }
        });

        assertSame(failure, exception.getCause());
        if (connected) {
            assertDeliveryUnknown(exception);
        } else {
            assertEquals("Beim Versand der E-Mail ist ein Fehler aufgetreten.", exception.getMessage());
            assertFalse(ProcessHistoryExecutionNotices.isNotice(exception.getHistoryDetails()));
        }
    }

    /** The exceptions differ in where they name the lost connection, so this uses the real mail client. */
    @ParameterizedTest
    @CsvSource({
            // The server has all of the content, but the client does not get to know whether it accepts the e-mail.
            "250, silent, 221, true", "250, close, 221, true", "250, half-close, 221, true", "250, reset, 221, true",
            // The server has accepted the e-mail, and only the end of the session fails.
            "250, 250, silent, true", "250, 250, reset, true",
            // The server has refused the e-mail, and the end of the session does not change that. If the connection is lost
            // at the RSET that the client sends after a refusal, it does not pass on the refusal and the notice appears.
            "550, 250, 221, false", "550, 250, reset, false", "250, 554, 221, false", "250, 554, reset, false",
            "unreachable, 250, 221, false"
    })
    void asksToCheckTheDeliveryUnlessTheMailServerHasRefusedIt(String recipientReply, String contentReply, String quitReply,
                                                              boolean unknown) throws Exception {
        var configuration = configuration("automatic");
        stubAutomaticMessage(configuration, new ProcessExecutionData());
        try (var server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            if (recipientReply.equals("unreachable")) server.close();
            else Thread.ofVirtual().start(() -> answerMail(server, Map.of("RCPT", recipientReply, "DATA", "354", ".", contentReply, "QUIT", quitReply)));
            var sender = new JavaMailSenderImpl();
            sender.setHost("127.0.0.1");
            sender.setPort(server.getLocalPort());
            // Only a silent server may run into the timeout, even if the tests run slowly.
            var silent = contentReply.equals("silent") || quitReply.equals("silent");
            sender.getJavaMailProperties().setProperty("mail.smtp.timeout", silent ? "500" : "10000");
            doAnswer(call -> {
                var message = sender.createMimeMessage();
                message.setFrom("prosuna@example.test");
                message.setRecipients(Message.RecipientType.TO, "customer@example.test");
                message.setText("Nachricht");
                sender.send(message);
                return null;
            }).when(mailService).sendMail(any(), anyString(), any(), any(), anyString(), any(), any(), any(), any(), any());

            var exception = assertThrows(ProcessNodeExecutionExceptionUnknown.class,
                    () -> node.init(initContext(configuration, new ProcessExecutionData(), processInstance(), task())));

            if (unknown) {
                assertDeliveryUnknown(exception);
            } else {
                assertEquals("Beim Versand der E-Mail ist ein Fehler aufgetreten.", exception.getMessage());
                assertFalse(ProcessHistoryExecutionNotices.isNotice(exception.getHistoryDetails()));
            }
        }
    }

    /** Repeating the task sends the e-mail again to those who have already received it. */
    @ParameterizedTest
    @CsvSource({
            "automatic, 'first@example.test, second@example.test', true", "manual, 'first@example.test, second@example.test', true",
            "automatic, 'second@example.test, first@example.test', true",
            // Nobody has received the e-mail.
            "automatic, second@example.test, false", "manual, second@example.test, false"
    })
    void asksToCheckTheAddressesIfOnlySomeWereServed(String mode, String recipients, boolean partly) throws Exception {
        var configuration = configuration(mode);
        stubAutomaticMessage(configuration, new ProcessExecutionData());
        try (var server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            Thread.ofVirtual().start(() -> answerMail(server, Map.of("RCPT TO:<second@example.test>", "550", "DATA", "354", "QUIT", "221")));
            var sender = new JavaMailSenderImpl();
            sender.setHost("127.0.0.1");
            sender.setPort(server.getLocalPort());
            sender.getJavaMailProperties().setProperty("mail.smtp.timeout", "10000");
            sender.getJavaMailProperties().setProperty("mail.smtp.sendpartial", "true");
            doAnswer(call -> {
                var message = sender.createMimeMessage();
                message.setFrom("prosuna@example.test");
                message.setRecipients(Message.RecipientType.TO, recipients);
                message.setText("Nachricht");
                sender.send(message);
                return null;
            }).when(mailService).sendMail(any(), anyString(), any(), any(), anyString(), any(), any(), any(), any(), any());

            var exception = assertThrows(ProcessNodeExecutionExceptionUnknown.class, () -> {
                if (mode.equals("automatic")) {
                    node.init(initContext(configuration, new ProcessExecutionData(), processInstance(), task()));
                } else {
                    node.onEventFromStaffTaskView(staffContext(configuration, new ProcessExecutionData(), processInstance(), task()),
                            authored("subject", "Betreff", "body", "Nachricht"), "send");
                }
            });

            assertEquals(partly ? "Der Mailserver hat die E-Mail nur für einen Teil der Adressen angenommen. Prüfen Sie die Adressen, "
                    + "bevor Sie den Versand wiederholen. Sonst erhalten einige Personen die E-Mail doppelt."
                    : "Beim Versand der E-Mail ist ein Fehler aufgetreten.", exception.getMessage());
            assertEquals(partly, ProcessHistoryExecutionNotices.isNotice(exception.getHistoryDetails()));
        }
    }

    /**
     * Answers one connection. The replies belong to a command or to a whole line. Instead of a status code, a reply can
     * say how the connection is lost.
     */
    private static void answerMail(ServerSocket server, Map<String, String> replies) {
        try (var socket = server.accept();
             var requests = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII))) {
            var reply = "220";
            while (true) {
                switch (reply) {
                    case "silent" -> { }
                    case "half-close" -> socket.shutdownOutput();
                    case "reset" -> {
                        socket.setSoLinger(true, 0);
                        return;
                    }
                    case "close" -> {
                        return;
                    }
                    default -> socket.getOutputStream().write((reply + " Test\r\n").getBytes(StandardCharsets.US_ASCII));
                }
                var request = requests.readLine();
                while (reply.equals("354") && request != null && !request.equals(".")) request = requests.readLine();
                if (request == null) return;
                // After half-close, nothing can be sent anymore.
                reply = socket.isOutputShutdown() ? "silent" : replies.getOrDefault(request, replies.getOrDefault(request.split(" ")[0], "250"));
            }
        } catch (IOException ignored) {
            // The client has closed the connection.
        }
    }

    private static void assertDeliveryUnknown(ProcessNodeExecutionExceptionUnknown exception) {
        assertEquals("Der Versand der E-Mail wurde unterbrochen. Die E-Mail kann bereits versendet worden sein. Prüfen Sie dies, bevor Sie den Versand wiederholen.",
                exception.getMessage());
        assertTrue(ProcessHistoryExecutionNotices.isNotice(exception.getHistoryDetails()));
    }

    @ParameterizedTest
    @MethodSource("mailPreparationFailures")
    void otherMailServiceFailuresKeepTheirCauseWithoutExposingDetails(Exception cause) throws Exception {
        var configuration = configuration("automatic");
        var processData = new ProcessExecutionData();
        stubAutomaticMessage(configuration, processData);
        doThrow(cause).when(mailService).sendMail(
                any(), anyString(), any(), any(), anyString(), any(), any(), any(), any(), any()
        );

        var exception = assertThrows(
                ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> node.init(initContext(configuration, processData, processInstance(), task()))
        );

        assertEquals("Beim Vorbereiten oder Versenden der E-Mail ist ein Fehler aufgetreten.", exception.getMessage());
        assertSame(cause, exception.getCause());
    }

    private static Stream<Exception> mailPreparationFailures() {
        return Stream.of(
                new MessagingException("internal MIME detail 100%"),
                ResponseException.internalServerError("internal template detail 100%"),
                new IllegalStateException("internal runtime detail 100%")
        );
    }

    @Test
    void processLoadingFailureKeepsItsCauseWithoutExposingDetails() throws Exception {
        var configuration = configuration("automatic");
        var processData = new ProcessExecutionData();
        stubAutomaticMessage(configuration, processData);
        var cause = ResponseException.internalServerError("internal query detail", new IllegalStateException("database detail"));
        when(processService.retrieve(PROCESS_ID)).thenThrow(cause);

        var exception = assertThrows(
                ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> node.init(initContext(configuration, processData, processInstance(), task()))
        );

        assertEquals("Der Prozess für den E-Mail-Versand konnte nicht geladen werden. Prozess: 42.", exception.getMessage());
        assertSame(cause, exception.getCause());
        verify(mailService, never()).sendMail(
                any(), anyString(), any(), any(), anyString(), any(), any(), any(), any(), any()
        );
    }

    @Test
    void attachmentReadFailureKeepsItsCauseAndNamesTheAttachment() throws Exception {
        var configuration = configuration("automatic");
        configuration.attachmentSetDataKeys = List.of("documents");
        var processData = new ProcessExecutionData();
        stubAutomaticMessage(configuration, processData);
        var cause = new IOException("internal storage location 100%");
        when(processInstanceAttachmentSetService.findAllByProcessInstanceIdAndDataKey(PROCESS_INSTANCE_ID, "documents"))
                .thenReturn(List.of(new ProcessInstanceAttachmentSetEntity().setId(11)));
        when(processInstanceAttachmentService.findAllByAttachmentSetId(11)).thenReturn(List.of(
                new ProcessInstanceAttachmentEntity().setFileName("notice-100%.pdf")
                        .setStorageProviderId(12).setStoragePathFromRoot("internal-path")
        ));
        when(storageService.getDocumentContent(12, "internal-path")).thenReturn(new InputStream() {
            @Override
            public int read() throws IOException {
                throw cause;
            }
        });

        var exception = assertThrows(
                ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> node.init(initContext(configuration, processData, processInstance(), task()))
        );

        assertEquals("Die Anlage „notice-100%.pdf“ konnte für den E-Mail-Versand nicht geladen werden.", exception.getMessage());
        assertSame(cause, exception.getCause());
        verify(mailService, never()).sendMail(
                any(), anyString(), any(), any(), anyString(), any(), any(), any(), any(), any()
        );
    }

    @Test
    void unavailableActionUsesTheSameReadableMessageLocallyAndInTheControllerHook() {
        var inputs = authored("subject", "Betreff", "body", "Nachricht");
        var context = staffContext(configuration("manual"), new ProcessExecutionData(), processInstance(), task());
        var expectedMessage = "Die ausgewählte Aktion ist für diese Aufgabe nicht verfügbar. Aktion: „unknown 100%“.";

        var localException = assertThrows(ProcessNodeExecutionExceptionUnknown.class,
                () -> node.onEventFromStaffTaskView(context, inputs, "unknown 100%"));
        var controllerException = node.unavailableStaffTaskEvent("unknown 100%", inputs);

        assertEquals(expectedMessage, localException.getMessage());
        assertEquals(expectedMessage, controllerException.getTitle());
        assertEquals(HttpStatus.BAD_REQUEST, controllerException.getStatus());
        assertNull(controllerException.getDetails());
        verifyNoInteractions(mailService);
    }

    @Test
    void missingManualDefaultsHaveASafeStaffViewErrorAndPreserveTheConfigurationCause() {
        var configuration = configuration("manual");
        configuration.messageConfig.manualContent.subject = null;
        var context = staffContext(configuration, new ProcessExecutionData(), processInstance(), task());

        var exception = assertThrows(ResponseException.class, () -> node.getStaffTaskView(context));

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, exception.getStatus());
        assertEquals("Hinterlegen Sie einen vorbelegten Betreff und eine vorbelegte Nachricht für die manuelle Prüfung.", exception.getTitle());
        assertNull(exception.getDetails());
        assertInstanceOf(ProcessNodeExecutionExceptionInvalidConfiguration.class, exception.getCause());
        assertEquals(exception.getTitle(), exception.getCause().getMessage());
        verifyNoInteractions(mailService);
    }

    @Test
    void exportRemovesSharedAssignmentAndSignatureDepartment() {
        var configuration = authored(
                EMailActionNodeV1.EMailActionNodeConfig.RECIPIENT_FIELD_ID,
                "customer@example.test",
                SemiAutomaticMessageConfig.ManualContent.ASSIGNMENT_FIELD_ID,
                Map.of("user", "staff-1"),
                SemiAutomaticMessageConfig.LayoutConfig.SIGNATURE_DEPARTMENT_FIELD_ID_1,
                SIGNATURE_DEPARTMENT_ID,
                SemiAutomaticMessageConfig.LayoutConfig.SIGNATURE_DEPARTMENT_FIELD_ID_2,
                SIGNATURE_DEPARTMENT_ID + 1
        );

        var cleaned = node.cleanConfigurationForExport(configuration);

        assertEquals(
                "customer@example.test",
                cleaned.getLiteral(EMailActionNodeV1.EMailActionNodeConfig.RECIPIENT_FIELD_ID)
        );
        assertFalse(cleaned.containsKey(SemiAutomaticMessageConfig.ManualContent.ASSIGNMENT_FIELD_ID));
        assertFalse(cleaned.containsKey(SemiAutomaticMessageConfig.LayoutConfig.SIGNATURE_DEPARTMENT_FIELD_ID_1));
        assertFalse(cleaned.containsKey(SemiAutomaticMessageConfig.LayoutConfig.SIGNATURE_DEPARTMENT_FIELD_ID_2));
    }

    private static EMailActionNodeV1.EMailActionNodeConfig configuration(String executionType) {
        var configuration = new EMailActionNodeV1.EMailActionNodeConfig();
        configuration.to = "{{ $.recipient }}";
        configuration.messageConfig = new SemiAutomaticMessageConfig.LayoutConfig();
        configuration.messageConfig.executionType = executionType;
        configuration.messageConfig.automaticContent = new SemiAutomaticMessageConfig.AutomaticContent();
        configuration.messageConfig.automaticContent.subject = "Nachricht für {{ $.name }}";
        configuration.messageConfig.automaticContent.content = "Hallo **{{ $.name }}**";
        configuration.messageConfig.manualContent = new SemiAutomaticMessageConfig.ManualContent();
        configuration.messageConfig.manualContent.subject = "Entwurf für {{ $.name }}";
        configuration.messageConfig.manualContent.content = "Hallo {{ $.name }}";
        configuration.messageConfig.manualContent.assignmentContext = new AssignmentContextInputElementValue();
        return configuration;
    }

    private void stubAutomaticMessage(
            EMailActionNodeV1.EMailActionNodeConfig configuration,
            ProcessExecutionData processData
    ) {
        configuration.messageConfig.automaticContent.subject = "Nachricht für Ada";
        configuration.messageConfig.automaticContent.content = "Hallo **Ada**";
        configuration.to = "customer@example.test";
    }

    private static ProcessInstanceEntity processInstance() {
        var processInstance = mock(ProcessInstanceEntity.class);
        when(processInstance.getId()).thenReturn(PROCESS_INSTANCE_ID);
        when(processInstance.getProcessId()).thenReturn(PROCESS_ID);
        return processInstance;
    }

    private static ProcessNodeEntity processNode() {
        var node = mock(ProcessNodeEntity.class);
        when(node.getProcessId()).thenReturn(PROCESS_ID);
        when(node.getProcessVersion()).thenReturn(PROCESS_VERSION);
        when(node.getId()).thenReturn(NODE_ID);
        return node;
    }

    private static ProcessInstanceTaskEntity task() {
        var task = mock(ProcessInstanceTaskEntity.class);
        when(task.getId()).thenReturn(TASK_ID);
        when(task.getRuntimeData()).thenReturn(Map.of());
        return task;
    }

    private static ProcessNodeExecutionInitContext<EMailActionNodeV1.EMailActionNodeConfig> initContext(
            EMailActionNodeV1.EMailActionNodeConfig configuration,
            ProcessExecutionData processData,
            ProcessInstanceEntity processInstance,
            ProcessInstanceTaskEntity task
    ) {
        return initContext(configuration, processData, processInstance, task, processNode());
    }

    private static ProcessNodeExecutionInitContext<EMailActionNodeV1.EMailActionNodeConfig> initContext(
            EMailActionNodeV1.EMailActionNodeConfig configuration,
            ProcessExecutionData processData,
            ProcessInstanceEntity processInstance,
            ProcessInstanceTaskEntity task,
            ProcessNodeEntity processNode
    ) {
        return new ProcessNodeExecutionInitContext<>(mock(ProcessNodeExecutionLogger.class), processNode, processInstance, task, null,
                processData, configuration);
    }

    @SuppressWarnings("unchecked")
    private static ProcessNodeExecutionContextUIStaff<EMailActionNodeV1.EMailActionNodeConfig> staffContext(
            EMailActionNodeV1.EMailActionNodeConfig configuration,
            ProcessExecutionData processData,
            ProcessInstanceEntity processInstance,
            ProcessInstanceTaskEntity task
    ) {
        var context = (ProcessNodeExecutionContextUIStaff<EMailActionNodeV1.EMailActionNodeConfig>)
                mock(ProcessNodeExecutionContextUIStaff.class);
        when(context.getConfigurationOfExecutingNode()).thenReturn(configuration);
        when(context.getCurrentProcessExecutionData()).thenReturn(processData);
        when(context.getThisProcessInstance()).thenReturn(processInstance);
        when(context.getThisTask()).thenReturn(task);
        return context;
    }

    @Test
    void shouldUseConfiguredDefaultsWithoutASavedDraft() throws Exception {
        var data = node.getStaffTaskView(context(Map.of())).data();

        assertEquals("Configured subject", data.getLiteral("subject"));
        assertEquals("<p>Configured body</p>", data.getLiteral("body"));
    }

    @Test
    void shouldIgnoreTopLevelRuntimeFieldsWhenNoCanonicalDraftExists() throws Exception {
        var context = context(Map.of("subject", "Legacy subject", "body", "Legacy body", "internalState", "waiting"));

        var data = node.getStaffTaskView(context).data();
        assertEquals("Configured subject", data.getLiteral("subject"));
        assertEquals("<p>Configured body</p>", data.getLiteral("body"));
        assertFalse(data.containsKey("internalState"));
    }

    @Test
    void shouldRoundTripCanonicalAutosaveIncludingAnExplicitlyClearedBody() throws Exception {
        var context = context(Map.of("internalState", "waiting"));
        var draft = new AuthoredElementValues().putLiteral("subject", "Edited subject").putLiteral("body", null);

        var result = node.onAutoSaveFromStaffTaskView(context, draft).orElseThrow();
        assertEquals(draft, result.getRuntimeData().get(ProcessNodeDefinition.STAFF_TASK_VIEW_DATA_RUNTIME_KEY));
        assertEquals("waiting", result.getRuntimeData().get("internalState"));

        var restored = node.getStaffTaskView(context(result.getRuntimeData())).data();
        assertEquals(draft, restored);
        assertNull(restored.getLiteral("body"));
    }

    private ProcessNodeExecutionContextUIStaff<EMailActionNodeV1.EMailActionNodeConfig> context(Map<String, Object> runtimeData) {
        var configuration = new EMailActionNodeV1.EMailActionNodeConfig();
        configuration.messageConfig = new SemiAutomaticMessageConfig.LayoutConfig();
        configuration.messageConfig.executionType = "manual";
        configuration.messageConfig.manualContent = new SemiAutomaticMessageConfig.ManualContent();
        configuration.messageConfig.manualContent.subject = "Configured subject";
        configuration.messageConfig.manualContent.content = "<p>Configured body</p>";
        var task = new ProcessInstanceTaskEntity().setRuntimeData(runtimeData).setNodeData(Map.of()).setProcessData(Map.of());
        return new ProcessNodeExecutionContextUIStaff<>(
                mock(ProcessNodeExecutionLogger.class), new ProcessNodeEntity(), new ProcessInstanceEntity(),
                task, null, new de.aivot.prosuna.backend.user.entities.UserEntity(), configuration, new ProcessExecutionData()
        );
    }

    private static AuthoredElementValues authored(Object... entries) {
        var values = new AuthoredElementValues();
        for (var index = 0; index < entries.length; index += 2) {
            values.putLiteral((String) entries[index], entries[index + 1]);
        }
        return values;
    }
}
