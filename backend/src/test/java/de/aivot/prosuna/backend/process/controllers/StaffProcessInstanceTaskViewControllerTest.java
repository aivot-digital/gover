package de.aivot.prosuna.backend.process.controllers;

import static de.aivot.prosuna.backend.process.ProcessTaskExecutionTestSupport.passthrough;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.core.converters.JsonObjectConverter;
import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.dataObject.entities.DataObjectItemEntity;
import de.aivot.prosuna.backend.dataObject.entities.DataObjectItemEntityId;
import de.aivot.prosuna.backend.dataObject.entities.DataObjectSchemaEntity;
import de.aivot.prosuna.backend.dataObject.services.DataObjectItemService;
import de.aivot.prosuna.backend.dataObject.services.DataObjectSchemaService;
import de.aivot.prosuna.backend.department.entities.VDepartmentShadowedEntity;
import de.aivot.prosuna.backend.department.services.VDepartmentShadowedService;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.ComputedElementState;
import de.aivot.prosuna.backend.elements.models.ComputedElementStates;
import de.aivot.prosuna.backend.elements.models.ComputedElementSubState;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.elements.models.ElementDerivationOptions;
import de.aivot.prosuna.backend.elements.models.ElementDerivationRequest;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import de.aivot.prosuna.backend.elements.models.elements.ElementOverrideFunctions;
import de.aivot.prosuna.backend.elements.models.elements.ElementVisibilityFunctions;
import de.aivot.prosuna.backend.elements.models.elements.form.content.LinkButtonContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.FileUploadInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.FileUploadInputElementItem;
import de.aivot.prosuna.backend.elements.models.elements.form.input.PaymentConfigElementValue;
import de.aivot.prosuna.backend.elements.models.elements.form.input.PaymentConfigElementValueItem;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.elements.models.input.LowCodeAuthoredInputValue;
import de.aivot.prosuna.backend.elements.services.AssetSelectionValidationService;
import de.aivot.prosuna.backend.elements.services.AuthoredInputValueService;
import de.aivot.prosuna.backend.elements.services.CodeListElementOptionsService;
import de.aivot.prosuna.backend.elements.services.ElementDerivationLogger;
import de.aivot.prosuna.backend.elements.services.ElementDerivationService;
import de.aivot.prosuna.backend.elements.services.InputVariableResolver;
import de.aivot.prosuna.backend.enums.XBezahldienstStatus;
import de.aivot.prosuna.backend.identity.enums.IdentityType;
import de.aivot.prosuna.backend.identity.models.IdentityData;
import de.aivot.prosuna.backend.identity.models.IdentityDataMap;
import de.aivot.prosuna.backend.javascript.exceptions.ScriptChangeRejectedException;
import de.aivot.prosuna.backend.javascript.models.JavascriptCode;
import de.aivot.prosuna.backend.javascript.providers.JavascriptFunctionProvider;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.lib.models.LockVersioned;
import de.aivot.prosuna.backend.mail.services.MailService;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.nocode.models.NoCodeExpression;
import de.aivot.prosuna.backend.nocode.models.NoCodeProcessDataReference;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import de.aivot.prosuna.backend.nocode.services.NoCodeEvaluationService;
import de.aivot.prosuna.backend.payment.entities.PaymentProviderEntity;
import de.aivot.prosuna.backend.payment.entities.PaymentTransactionEntity;
import de.aivot.prosuna.backend.payment.models.PaymentPayload;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentInformation;
import de.aivot.prosuna.backend.payment.repositories.PaymentProviderRepository;
import de.aivot.prosuna.backend.payment.services.PaymentTransactionService;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.plugins.core.v1.javascript.DataObjectJavascriptV1;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.EMailActionNodeV1;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.PaymentRequestActionNodeV1;
import de.aivot.prosuna.backend.plugins.core.v1.operators.CommonOperatorsV1;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEventEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionType;
import de.aivot.prosuna.backend.process.enums.ProcessNodeType;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.enums.ProcessVersionStatus;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionLogLevel;
import de.aivot.prosuna.backend.process.models.*;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionTaskInvalidated;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionUnknown;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidAssignment;
import de.aivot.prosuna.backend.process.exceptions.ManualAssignmentRecipientUnavailableException;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResult;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultInstanceCompleted;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskUpdated;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionContextUIStaff;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceAttachmentSetRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceHistoryEventRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceTaskRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessNodeRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessVersionRepository;
import de.aivot.prosuna.backend.process.services.ProcessDataService;
import de.aivot.prosuna.backend.process.services.CaseNumberGeneratorService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceTaskService;
import de.aivot.prosuna.backend.process.services.ProcessNodeDefinitionService;
import de.aivot.prosuna.backend.process.services.ProcessNodeExecutionLoggerFactory;
import de.aivot.prosuna.backend.process.services.ProcessNodePortResolver;
import de.aivot.prosuna.backend.process.services.ProcessNodeService;
import de.aivot.prosuna.backend.process.services.ProcessService;
import de.aivot.prosuna.backend.process.services.ProcessTaskExecutionService;
import de.aivot.prosuna.backend.process.services.FileUploadMultipartInputService;
import de.aivot.prosuna.backend.process.workers.ProcessNodeExecutionResultHandler;
import de.aivot.prosuna.backend.process.workers.ProcessWorker;
import de.aivot.prosuna.backend.submission.services.ElementDataTransformService;
import de.aivot.prosuna.backend.system.services.SystemService;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.user.services.UserService;
import jakarta.annotation.Nonnull;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.transaction.PlatformTransactionManager;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class StaffProcessInstanceTaskViewControllerTest {
    @ParameterizedTest
    @ValueSource(strings = {"retrieve", "autoSave", "event", "derive"})
    void rejectsUnauthorizedStaffViewOperationsBeforeLoadingRuntimeData(String operation) throws ResponseException {
        var jwt = mock(Jwt.class);
        var userService = mock(UserService.class);
        when(userService.fromJWT(jwt)).thenReturn(Optional.of(new UserEntity().setId("actor")));
        var taskService = mock(ProcessInstanceTaskService.class);
        when(taskService.retrieveForStaffView("actor", 17L, 23L)).thenThrow(ResponseException.forbidden());
        var instanceService = mock(ProcessInstanceService.class);
        var definitions = mock(ProcessNodeDefinitionService.class);
        var nodes = mock(ProcessNodeService.class);
        var handler = mock(ProcessNodeExecutionResultHandler.class);
        var logger = mock(ProcessNodeExecutionLoggerFactory.class);
        var derivation = mock(ElementDerivationService.class);
        var inputs = mock(FileUploadMultipartInputService.class);
        var data = mock(ProcessDataService.class);
        var controller = new StaffProcessInstanceTaskViewController(instanceService, taskService, definitions, nodes,
                handler, userService, logger, derivation, inputs, data, passthrough(), mock(ProcessWorker.class));

        var error = assertThrows(ResponseException.class, () -> {
            switch (operation) {
                case "retrieve" -> controller.retrieve(jwt, 17L, 23L);
                case "autoSave" -> controller.update(jwt, 17L, 23L, "{}", null, null, null, null);
                case "event" -> controller.update(jwt, 17L, 23L, "{}", null, null, "complete", null);
                case "derive" -> controller.derive(jwt, 17L, 23L, new AuthoredElementValues(), null);
                default -> throw new AssertionError(operation);
            }
        });

        assertEquals(HttpStatus.FORBIDDEN, error.getStatus());
        verify(taskService).retrieveForStaffView("actor", 17L, 23L);
        verifyNoInteractions(instanceService, definitions, nodes, handler, logger, derivation, inputs, data);
    }

    /** The view derives the configuration on every request, so a script would change its data each time. */
    @ParameterizedTest
    @ValueSource(strings = {"retrieve", "autoSave", "send", "derive"})
    void scriptsOfAnAssignedMailReviewOnlyReadData(String operation) throws Exception {
        var items = mock(DataObjectItemService.class);
        var schemas = mock(DataObjectSchemaService.class);
        when(schemas.retrieve("standorte")).thenReturn(Optional.of(new DataObjectSchemaEntity().setKey("standorte")));
        when(items.retrieve(any(DataObjectItemEntityId.class))).thenReturn(Optional.of(
                new DataObjectItemEntity().setSchemaKey("standorte").setId("a").setData(Map.of("mail", "erika@example.test"))));
        var mails = mock(MailService.class);
        when(mails.isSendingConfigured()).thenReturn(true);
        var recipient = new AtomicReference<>("_data_objects_v1.retrieve('standorte', 'a').mail");
        var review = mailReview(mails, new DataObjectJavascriptV1(schemas, items), recipient);
        ThrowingCallable request = () -> {
            switch (operation) {
                case "retrieve" -> review.controller().retrieve(review.jwt(), 42L, 9L);
                case "autoSave" -> review.controller().update(review.jwt(), 42L, 9L, "{}", null, null, null, null);
                case "send" -> review.controller().update(review.jwt(), 42L, 9L, """
                        {"subject": {"type": "Literal", "value": "Bescheid"}, "body": {"type": "Literal", "value": "Guten Tag"}}
                        """, null, null, "send", null);
                default -> review.controller().derive(review.jwt(), 42L, 9L, new AuthoredElementValues(), null);
            }
        };

        // Reading is still possible.
        request.call();
        verify(mails, times(operation.equals("send") ? 1 : 0)).sendMail(any(), eq("erika@example.test"), any(), any(), any(), any(), any(), any(), any(), any());

        clearInvocations(mails);
        recipient.set("_data_objects_v1.update('standorte', 'a', {}); 'erika@example.test'");
        var error = assertThrows(ResponseException.class, request::call);

        assertEquals("Die dynamische Konfiguration des Prozesselements konnte nicht aufgelöst werden. " + ScriptChangeRejectedException.MESSAGE, error.getTitle());
        verify(items, never()).update(any(), any());
        verify(mails, never()).sendMail(any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    /** The script waits for the assignee, so it does not run before staff open the task or the payment is confirmed. */
    @ParameterizedTest
    @ValueSource(strings = {"retrieve", "autoSave", "send", "derive", "resume"})
    void scriptsOfAPaymentOnlyReadDataAfterItsStart(String operation) throws Exception {
        var items = mock(DataObjectItemService.class);
        var schemas = mock(DataObjectSchemaService.class);
        when(schemas.retrieve("standorte")).thenReturn(Optional.of(new DataObjectSchemaEntity().setKey("standorte")));
        when(items.retrieve(any(DataObjectItemEntityId.class))).thenReturn(Optional.of(
                new DataObjectItemEntity().setSchemaKey("standorte").setId("a").setData(Map.of("name", "Rathaus"))));
        var subject = new AtomicReference<>("'Zahlung ' + _data_objects_v1.retrieve('standorte', 'a').name");
        var review = paymentReview(new DataObjectJavascriptV1(schemas, items), subject);
        ThrowingCallable request = () -> {
            switch (operation) {
                case "retrieve" -> review.controller().retrieve(review.jwt(), 42L, 9L);
                case "autoSave" -> review.controller().update(review.jwt(), 42L, 9L, "{}", null, null, null, null);
                case "send" -> review.controller().update(review.jwt(), 42L, 9L, """
                        {"subject": {"type": "Literal", "value": "Zahlung"}, "body": {"type": "Literal", "value": "Guten Tag"}}
                        """, null, null, "send", null);
                case "derive" -> review.controller().derive(review.jwt(), 42L, 9L, new AuthoredElementValues(), null);
                default -> {
                    review.task().setStatus(ProcessTaskStatus.AwaitingPayment);
                    review.worker().resumeLocked(42L, 9L);
                }
            }
        };

        // Reading is still possible.
        request.call();
        verify(items).retrieve(any(DataObjectItemEntityId.class));
        verify(review.handler(), times(List.of("autoSave", "send", "resume").contains(operation) ? 1 : 0))
                .handleResult(any(), any(), any(), any(), any(), any(), any(), any(), any());

        clearInvocations(review.handler());
        subject.set("if ($$.taskMetadata.zahlung[0].assignedUserId) _data_objects_v1.update('standorte', 'a', {}); 'Zahlung'");
        if (operation.equals("resume")) {
            request.call();
            assertEquals(ProcessTaskStatus.Failed, review.task().getStatus());
            assertEquals("Die dynamische Konfiguration des Prozesselements „Zahlung“ konnte nicht aufgelöst werden. " + ScriptChangeRejectedException.MESSAGE,
                    review.failure().get());
        } else {
            var error = assertThrows(ResponseException.class, request::call);
            assertEquals("Die dynamische Konfiguration des Prozesselements konnte nicht aufgelöst werden. " + ScriptChangeRejectedException.MESSAGE, error.getTitle());
        }

        verify(items, never()).update(any(), any());
        verifyNoInteractions(review.handler());
    }

    @FunctionalInterface
    private interface ThrowingCallable {
        void call() throws Exception;
    }

    private record StaffReview(Jwt jwt, StaffProcessInstanceTaskViewController controller, ProcessWorker worker, ProcessNodeExecutionResultHandler handler,
                               ProcessInstanceTaskEntity task, AtomicReference<String> failure) {
    }

    /** The recipient comes from a script. */
    private static StaffReview mailReview(MailService mails, JavascriptFunctionProvider functions, AtomicReference<String> recipient) throws Exception {
        var processes = mock(ProcessService.class);
        when(processes.retrieve(7)).thenReturn(Optional.of(new ProcessEntity().setId(7).setDepartmentId(1)));
        var departments = mock(VDepartmentShadowedService.class);
        when(departments.retrieve(1)).thenReturn(Optional.of(new VDepartmentShadowedEntity().setId(1)));
        var element = new EMailActionNodeV1(mails, null, null, null, null, processes, departments, null, mock(SystemService.class));
        return staffReview(element, "E-Mail", functions, Map.of(), () -> {
            var configuration = new AuthoredElementValues()
                    .putLiteral("execution_type", "manual")
                    .putLiteral("manual_subject", "Bescheid")
                    .putLiteral("manual_content", "Guten Tag")
                    .putLiteral("manual_assignment_selection", List.of(Map.of("type", "user", "id", "user-1")));
            configuration.put("to", new LowCodeAuthoredInputValue(recipient.get()));
            return configuration;
        });
    }

    /** The subject comes from a script. */
    private static StaffReview paymentReview(JavascriptFunctionProvider functions, AtomicReference<String> subject) throws Exception {
        var providerKey = UUID.randomUUID();
        var providers = mock(PaymentProviderRepository.class);
        when(providers.findById(providerKey)).thenReturn(Optional.of(new PaymentProviderEntity().setKey(providerKey)));
        var payments = mock(PaymentTransactionService.class);
        var information = new XBezahldienstePaymentInformation();
        information.setStatus(XBezahldienstStatus.PAYED);
        when(payments.retrieve("zahlung-1")).thenReturn(Optional.of(new PaymentTransactionEntity().setKey("zahlung-1").setPaymentInformation(information)));
        var element = new PaymentRequestActionNodeV1(null, payments, providers, null, null, new ProsunaConfig(),
                JsonMapperTestUtils.createMapper(), null, mock(VDepartmentShadowedService.class), null);
        var item = new PaymentConfigElementValueItem(PaymentConfigElementValueItem.IdType.AutoGeneratedUUID, null, "Gebühr", "Position",
                PaymentConfigElementValueItem.CostType.FixedCosts, BigDecimal.TEN, null, null, null,
                PaymentConfigElementValueItem.QuantityType.FixedQuantity, 1L, null, null, null, BigDecimal.ZERO, null);
        var payload = new PaymentPayload().setPurpose("Gebühr").setTotal(BigDecimal.TEN).setPaymentItems(List.of());
        return staffReview(element, "Zahlung", functions, Map.of("paymentPayload", payload, "paymentTransaction", "zahlung-1"), () -> {
            var configuration = new AuthoredElementValues()
                    .putLiteral("recipientIdentityId", "antragsteller")
                    .putLiteral("payment", new PaymentConfigElementValue(providerKey, "Zahlung", "Gebühr", false, null, List.of(item), null, null))
                    .putLiteral("execution_type", "manual")
                    .putLiteral("manual_content", "Guten Tag")
                    .putLiteral("manual_assignment_selection", List.of(Map.of("type", "user", "id", "user-1")));
            configuration.put("manual_subject", new LowCodeAuthoredInputValue(subject.get()));
            return configuration;
        });
    }

    /** Evaluates the configuration of the real element with the real services, both for staff and for a resumed task. */
    private static StaffReview staffReview(ProcessNodeDefinition<?> element, String name, JavascriptFunctionProvider functions,
                                           Map<String, Object> runtimeData, Supplier<AuthoredElementValues> configuration) throws Exception {
        var node = new ProcessNodeEntity().setId(11).setProcessId(7).setProcessVersion(1).setName(name)
                .setProcessNodeDefinitionKey(element.getKey()).setProcessNodeDefinitionVersion(element.getMajorVersion());
        var nodes = mock(ProcessNodeRepository.class);
        when(nodes.findById(11)).thenAnswer(call -> Optional.of(node.setConfiguration(configuration.get())));
        var processRows = mock(ProcessRepository.class);
        when(processRows.findById(7)).thenReturn(Optional.of(new ProcessEntity().setId(7)));
        var versions = mock(ProcessVersionRepository.class);
        when(versions.findById(any())).thenReturn(Optional.of(new ProcessVersionEntity()));
        var derivation = new ElementDerivationService(new JavascriptEngineFactoryService(List.of(functions)), new NoCodeEvaluationService(List.of(new CommonOperatorsV1(null, null, null))),
                new ElementDataTransformService(), new CodeListElementOptionsService(null, null),
                new AuthoredInputValueService(JsonMapperTestUtils.createMapper()), new InputVariableResolver(), mock(AssetSelectionValidationService.class));
        var definitions = new ProcessNodeDefinitionService(List.of(element));
        var nodeService = new ProcessNodeService(nodes, definitions, derivation, mock(UserService.class), processRows, versions, null,
                new ProsunaConfig(), null, null,
                new ProcessNodePortResolver(jakarta.validation.Validation.buildDefaultValidatorFactory().getValidator()), null, null);

        var jwt = mock(Jwt.class);
        var users = mock(UserService.class);
        when(users.fromJWT(jwt)).thenReturn(Optional.of(new UserEntity().setId("user-1")));
        var task = new ProcessInstanceTaskEntity().setId(9L).setProcessInstanceId(42L).setProcessNodeId(11).setAssignedUserId("user-1")
                .setStatus(ProcessTaskStatus.AwaitingStaff).setRuntimeData(runtimeData).setNodeData(Map.of()).setProcessData(Map.of());
        var tasks = mock(ProcessInstanceTaskService.class);
        when(tasks.retrieveForStaffView("user-1", 42L, 9L)).thenReturn(task);
        var identities = new IdentityDataMap();
        identities.put("antragsteller", new IdentityData(null, "antragsteller", IdentityType.Email, null, null, null, "erika@example.test", Map.of(), null, Map.of(), null));
        var instance = new ProcessInstanceEntity().setId(42L).setProcessId(7).setStatus(ProcessInstanceStatus.Running).setIdentities(identities);
        var instances = mock(ProcessInstanceService.class);
        when(instances.retrieve(42L)).thenReturn(Optional.of(instance));
        var executionData = new ProcessExecutionData();
        executionData.put("$$", Map.of("taskMetadata", Map.of("zahlung", List.of(Map.of("assignedUserId", "user-1")))));
        var data = mock(ProcessDataService.class);
        when(data.foldProcessInstanceData(any(), any(), any())).thenReturn(executionData);
        var handler = mock(ProcessNodeExecutionResultHandler.class);
        var instanceRows = mock(ProcessInstanceRepository.class);
        when(instanceRows.findById(42L)).thenReturn(Optional.of(instance));
        var taskRows = mock(ProcessInstanceTaskRepository.class);
        when(taskRows.findById(9L)).thenReturn(Optional.of(task));
        var failure = new AtomicReference<String>();
        var history = mock(ProcessInstanceHistoryEventRepository.class);
        when(history.save(any())).thenAnswer(call -> {
            var event = call.<ProcessInstanceEventEntity>getArgument(0);
            if (event.getLevel() == ProcessNodeExecutionLogLevel.Error) failure.set(event.getMessage());
            return event;
        });
        var worker = spy(new ProcessWorker(instanceRows, nodes, definitions, taskRows, handler, data, new ProcessNodeExecutionLoggerFactory(history, null),
                nodeService, passthrough(), mock(ProcessInstanceAttachmentService.class)));
        // The request to the payment provider follows after the derivation.
        doReturn((ProcessTaskExecutionService.Operation<Void>) () -> null).when(worker).prepareStaffCall(any(), any(), any(), any());
        return new StaffReview(jwt, new StaffProcessInstanceTaskViewController(instances, tasks, definitions, nodeService,
                handler, users, new TestProcessNodeExecutionLoggerFactory(), derivation,
                new PassthroughTaskViewMultipartInputService(), data, passthrough(), worker), worker, handler, task, failure);
    }

    @Test
    void retrieve_AfterAutoSaveReloadPreservesClearedStaffTaskValue() throws ResponseException {
        var user = new UserEntity()
                .setId("user-1")
                .setFirstName("Ada")
                .setLastName("Lovelace");
        var now = Instant.now();

        var jwt = new Jwt(
                "token-value",
                Instant.now(),
                Instant.now().plusSeconds(60),
                Map.of("alg", "none"),
                Map.of("sub", user.getId())
        );

        var process = new ProcessEntity(
                7,
                "Test Process",
                11,
                UUID.randomUUID(),
                1,
                1,
                1,
                now,
                now
        );

        var version = new ProcessVersionEntity(
                process.getId(),
                1,
                ProcessVersionStatus.Published,
                "Test Process",
                null,
                now,
                now,
                now,
                null
        );

        var instance = new ProcessInstanceEntity(
                42L,
                null,
                UUID.randomUUID().toString(),
                process.getId(),
                version.getProcessVersion(),
                ProcessInstanceStatus.Running,
                null,
                null,
                List.of(),
                new IdentityDataMap(),
                now,
                now,
                null,
                null,
                Map.of(),
                11,
                null,
                null
        );

        var task = new ProcessInstanceTaskEntity(
                9L,
                UUID.randomUUID().toString(),
                instance.getId(),
                process.getId(),
                version.getProcessVersion(),
                11,
                null,
                null,
                null,
                ProcessTaskStatus.Running,
                null,
                now,
                now,
                null,
                null,
                Map.of("keep", "value"),
                Map.of(),
                Map.of(),
                Map.of(),
                null,
                null,
                null,
                null,
                null,
                null
        );

        var provider = new AutoSaveStaffProcessNodeDefinition();
        var node = new ProcessNodeEntity()
                .setId(11)
                .setProcessId(process.getId())
                .setProcessVersion(version.getProcessVersion())
                .setName("Staff node")
                .setDataKey("staffNode")
                .setProcessNodeDefinitionKey(provider.getKey())
                .setProcessNodeDefinitionVersion(provider.getMajorVersion())
                .setConfiguration(new AuthoredElementValues())
                .setOutputMappings(Map.of());

        var elementDerivationService = new TestElementDerivationService();
        var controller = new StaffProcessInstanceTaskViewController(
                new TestProcessInstanceService(instance),
                new TestProcessInstanceTaskService(task),
                new ProcessNodeDefinitionService(List.of(provider)),
                new TestProcessNodeService(node),
                new ApplyingProcessNodeExecutionResultHandler(),
                new TestUserService(user),
                new TestProcessNodeExecutionLoggerFactory(),
                elementDerivationService,
                new PassthroughTaskViewMultipartInputService(),
                new TestProcessDataService(),
                passthrough(),
                mock(ProcessWorker.class)
        );

        controller.derive(
                jwt,
                instance.getId(),
                task.getId(),
                new AuthoredElementValues(),
                List.of(ElementDerivationOptions.ALL_ELEMENTS)
        );
        assertEquals(
                List.of(ElementDerivationOptions.ALL_ELEMENTS),
                elementDerivationService.lastRequest.derivationOptions().getSkipErrorsForElementIds()
        );

        var initialResponse = controller.retrieve(jwt, instance.getId(), task.getId());
        assertEquals("initial", initialResponse.data().getLiteral("defaultField"));

        var updatedResponse = controller.update(
                jwt,
                instance.getId(),
                task.getId(),
                "{\"defaultField\":{\"type\":\"Literal\",\"value\":null}}",
                null,
                null,
                null,
                null
        );

        assertTrue(updatedResponse.data().containsKey("defaultField"));
        assertNull(updatedResponse.data().getLiteral("defaultField"));

        var savedDraft = assertInstanceOf(
                AuthoredElementValues.class,
                task.getRuntimeData().get(ProcessNodeDefinition.STAFF_TASK_VIEW_DATA_RUNTIME_KEY)
        );
        assertTrue(savedDraft.containsKey("defaultField"));
        assertNull(savedDraft.getLiteral("defaultField"));

        var converter = new JsonObjectConverter(JsonMapperTestUtils.createMapper());
        task.setRuntimeData(converter.convertToEntityAttribute(converter.convertToDatabaseColumn(task.getRuntimeData())));

        var reloadedResponse = controller.retrieve(jwt, instance.getId(), task.getId());
        assertTrue(reloadedResponse.data().containsKey("defaultField"));
        assertNull(reloadedResponse.data().getLiteral("defaultField"));
    }

    @Test
    void deriveAndUpdate_LetTheProviderLockElementsDependingOnTheInputs() throws Exception {
        var provider = new EventValidatedStaffProcessNodeDefinition();
        var elementDerivationService = new TestElementDerivationService();
        var fixture = createFixture(provider, elementDerivationService);

        fixture.controller().derive(fixture.jwt(), fixture.instance().getId(), fixture.task().getId(),
                new AuthoredElementValues().putLiteral("derived", ""), null);
        assertEquals(Set.of("derived"), elementDerivationService.lastRequest.derivationOptions().getLockedElementIds());

        fixture.controller().update(fixture.jwt(), fixture.instance().getId(), fixture.task().getId(),
                "{\"submitted\":{\"type\":\"Literal\",\"value\":\"\"}}", null, null, "complete", null);
        assertEquals(Set.of("submitted"), elementDerivationService.lastRequest.derivationOptions().getLockedElementIds());
    }

    @Test
    void update_LetsTheProviderAcceptInvalidInputsForAnEvent() throws Exception {
        var provider = new EventValidatedStaffProcessNodeDefinition();
        provider.acceptsInvalidInputs = true;
        var elementDerivationService = new TestElementDerivationService();
        elementDerivationService.result = new DerivedRuntimeElementData()
                .putError("requiredField", "Dieses Feld ist ein Pflichtfeld und darf nicht leer sein.");
        var fixture = createFixture(provider, elementDerivationService);

        fixture.controller().update(
                fixture.jwt(),
                fixture.instance().getId(),
                fixture.task().getId(),
                "{\"requiredField\":{\"type\":\"Literal\",\"value\":\"\"}}",
                null,
                null,
                "complete",
                null
        );

        assertTrue(provider.eventInvoked);
    }

    @Test
    void update_WithKnownEventAndInvalidInputsRejectsBeforeDispatch() {
        var provider = new EventValidatedStaffProcessNodeDefinition();
        var elementDerivationService = new TestElementDerivationService();
        elementDerivationService.result = new DerivedRuntimeElementData()
                .putError("requiredField", "Dieses Feld ist ein Pflichtfeld und darf nicht leer sein.");
        var fixture = createFixture(provider, elementDerivationService);

        var ex = assertThrows(
                ResponseException.class,
                () -> fixture.controller().update(
                        fixture.jwt(),
                        fixture.instance().getId(),
                        fixture.task().getId(),
                        "{\"requiredField\":{\"type\":\"Literal\",\"value\":\"\"}}",
                        null,
                        null,
                        "complete",
                        null
                )
        );

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
        var details = assertInstanceOf(DerivedRuntimeElementData.class, ex.getDetails());
        assertEquals(
                "Dieses Feld ist ein Pflichtfeld und darf nicht leer sein.",
                details.getElementStates().get("requiredField").getError()
        );
        assertEquals("staff-root", elementDerivationService.lastRequest.element().getId());
        assertEquals("", elementDerivationService.lastRequest.authoredElementValues().getLiteral("requiredField"));
        assertFalse(provider.eventInvoked);
        assertFalse(fixture.task().getRuntimeData().containsKey(ProcessNodeDefinition.STAFF_TASK_VIEW_DATA_RUNTIME_KEY));
        assertNull(fixture.fileUploadMultipartInputService().receivedElementStates);
    }

    @Test
    void update_RejectsUnmatchedRowsBeforeStoringFiles() throws ResponseException {
        var provider = new EventValidatedStaffProcessNodeDefinition();
        provider.prefilledValues = new AuthoredElementValues().putLiteral("list", List.of(
                new ReplicatingContainerLayoutElementValue().setId("first").setValues(new AuthoredElementValues()),
                new ReplicatingContainerLayoutElementValue().setId("second").setValues(new AuthoredElementValues())));
        var elementDerivationService = new TestElementDerivationService();
        var fixture = createFixture(provider, elementDerivationService);
        var row = "{\"id\":\"3f0c1b52-7f0e-4a53-9a53-0d6a1f0f7a01\",\"values\":{}}";
        var inputs = "{\"list\":{\"type\":\"Literal\",\"value\":[" + row + "]}}";

        var exception = assertThrows(ResponseException.class, () -> fixture.controller().update(
                fixture.jwt(), fixture.instance().getId(), fixture.task().getId(), inputs, null, null, "complete", null));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        var details = assertInstanceOf(DerivedRuntimeElementData.class, exception.getDetails());
        assertTrue(details.getElementStates().get("list").getError().startsWith("Die Datensätze konnten nicht zugeordnet werden."));
        assertFalse(provider.eventInvoked);
        assertFalse(fixture.fileUploadMultipartInputService().validatedFiles);

        // The page offers to reload it for this kind of conflict, and the saved draft stays as it was.
        var conflict = assertThrows(ResponseException.class, () -> fixture.controller().update(
                fixture.jwt(), fixture.instance().getId(), fixture.task().getId(), inputs, null, null, null, null));
        assertEquals(HttpStatus.CONFLICT, conflict.getStatus());
        assertEquals(LockVersioned.CONFLICT_DETAILS, conflict.getDetails());
        assertFalse(fixture.fileUploadMultipartInputService().validatedFiles);
        assertFalse(fixture.task().getRuntimeData().containsKey(ProcessNodeDefinition.STAFF_TASK_VIEW_DATA_RUNTIME_KEY));

        // As long as no row was removed, the rows still match and the draft is saved, also with invalid inputs.
        fixture.controller().update(fixture.jwt(), fixture.instance().getId(), fixture.task().getId(),
                inputs.replace(row, row + "," + row.replace("7a01", "7a02")), null, null, null, null);
        var draft = assertInstanceOf(AuthoredElementValues.class, fixture.task().getRuntimeData().get(ProcessNodeDefinition.STAFF_TASK_VIEW_DATA_RUNTIME_KEY));
        assertEquals(List.of("first", "second"), ReplicatingContainerLayoutElement._formatValue(draft.getLiteral("list")).stream()
                .map(ReplicatingContainerLayoutElementValue::getId).toList());
    }

    @Test
    void update_ReportsAnUnmatchedNestedListInTheRowOfThePage() {
        var provider = new EventValidatedStaffProcessNodeDefinition();
        provider.nestedList = new ReplicatingContainerLayoutElement();
        provider.nestedList.setId("nested");
        provider.prefilledValues = new AuthoredElementValues().putLiteral("list", List.of(
                new ReplicatingContainerLayoutElementValue().setId("first").setValues(new AuthoredElementValues()),
                new ReplicatingContainerLayoutElementValue().setId("second").setValues(new AuthoredElementValues().putLiteral("nested", List.of(
                        new ReplicatingContainerLayoutElementValue().setId("second-1").setValues(new AuthoredElementValues()),
                        new ReplicatingContainerLayoutElementValue().setId("second-2").setValues(new AuthoredElementValues()))))));
        var elementDerivationService = new TestElementDerivationService();
        var rows = new ComputedElementState().setSubStates(List.of(
                ComputedElementSubState.of("3f0c1b52-7f0e-4a53-9a53-0d6a1f0f7a01", new ComputedElementStates()),
                ComputedElementSubState.of("3f0c1b52-7f0e-4a53-9a53-0d6a1f0f7a02", new ComputedElementStates())));
        elementDerivationService.result.getElementStates().put("list", rows);
        var fixture = createFixture(provider, elementDerivationService);

        var exception = assertThrows(ResponseException.class, () -> fixture.controller().update(
                fixture.jwt(), fixture.instance().getId(), fixture.task().getId(), """
                        {"list": {"type": "Literal", "value": [
                            {"id": "3f0c1b52-7f0e-4a53-9a53-0d6a1f0f7a01", "values": {}},
                            {"id": "3f0c1b52-7f0e-4a53-9a53-0d6a1f0f7a02", "values": {"nested": {"type": "Literal", "value": [
                                {"id": "3f0c1b52-7f0e-4a53-9a53-0d6a1f0f7a03", "values": {}}]}}}]}}""", null, null, "complete", null));

        assertInstanceOf(DerivedRuntimeElementData.class, exception.getDetails());
        assertNull(rows.getError());
        assertTrue(rows.getSubStates().getFirst().getStates().isEmpty());
        assertTrue(rows.getSubStates().getLast().getStates().get("nested").getError().startsWith("Die Datensätze konnten nicht zugeordnet werden."));
        // The page only finds the row by the ID that it sent.
        var derivedRows = ReplicatingContainerLayoutElement._formatValue(elementDerivationService.lastRequest.authoredElementValues().getLiteral("list"));
        assertEquals("3f0c1b52-7f0e-4a53-9a53-0d6a1f0f7a02", derivedRows.getLast().getId());
        assertFalse(provider.eventInvoked);
    }

    @Test
    void everyDerivationReadsThePrefilledValues() throws ResponseException {
        var provider = new EventValidatedStaffProcessNodeDefinition();
        provider.prefilledValues = new AuthoredElementValues().putLiteral("list", List.of(
                new ReplicatingContainerLayoutElementValue().setId("first").setValues(new AuthoredElementValues())));
        var elementDerivationService = new TestElementDerivationService();
        var fixture = createFixture(provider, elementDerivationService);

        fixture.controller().update(fixture.jwt(), fixture.instance().getId(), fixture.task().getId(),
                "{\"list\":{\"type\":\"Literal\",\"value\":[{\"id\":\"first\",\"values\":{}}]}}", null, null, "complete", null);
        fixture.controller().derive(fixture.jwt(), fixture.instance().getId(), fixture.task().getId(), new AuthoredElementValues(), null);

        assertTrue(provider.eventInvoked);
        // Before and after the files are stored, for the removable attachments of the dynamic list, and for the preview.
        assertEquals(4, elementDerivationService.requests.size());
        elementDerivationService.requests.forEach(request ->
                assertSame(provider.prefilledValues, request.derivationOptions().getPrefilledValues()));
    }

    @Test
    void update_ValidatesAnEventAgainWithTheNamesOfTheStoredFiles() {
        var provider = new EventValidatedStaffProcessNodeDefinition();
        var elementDerivationService = new TestElementDerivationService();
        var fixture = createFixture(provider, elementDerivationService);
        var storedInputs = new AuthoredElementValues().putLiteral("upload", "Beleg.pdf");
        fixture.fileUploadMultipartInputService().normalizedInputs = storedInputs;
        // The stored name makes a required field visible.
        elementDerivationService.results.put(storedInputs, new DerivedRuntimeElementData()
                .putError("requiredField", "Dieses Feld ist ein Pflichtfeld und darf nicht leer sein."));

        var error = assertThrows(ResponseException.class, () -> fixture.controller().update(
                fixture.jwt(), fixture.instance().getId(), fixture.task().getId(),
                "{\"upload\":{\"type\":\"Literal\",\"value\":\"scan.pdf\"}}", null, null, "complete", null));

        assertEquals(Set.of("requiredField"), assertInstanceOf(DerivedRuntimeElementData.class, error.getDetails()).getElementStates().keySet());
        assertFalse(provider.eventInvoked);
    }

    @Test
    void update_RejectsAnEventWithFilesThatWereNotStoredButSavesTheDraft() throws Exception {
        var provider = new EventValidatedStaffProcessNodeDefinition();
        provider.acceptsInvalidInputs = true;
        var elementDerivationService = new TestElementDerivationService();
        elementDerivationService.result.getEffectiveValues().put("proof", List.of(new FileUploadInputElementItem().setName("scan.pdf").setUri("blob:scan")));
        elementDerivationService.result.getElementStates().put("proof", new ComputedElementState().setAuthoredValueAdopted(true));
        var fixture = createFixture(provider, elementDerivationService);

        fixture.controller().update(fixture.jwt(), fixture.instance().getId(), fixture.task().getId(), "{}", null, null, null, null);
        var error = assertThrows(ResponseException.class, () -> fixture.controller().update(
                fixture.jwt(), fixture.instance().getId(), fixture.task().getId(), "{}", null, null, "complete", null));

        assertEquals(HttpStatus.BAD_REQUEST, error.getStatus());
        assertFalse(provider.eventInvoked);
    }

    @Test
    void update_GroupsUploadsByTheTrustedRowsOnlyIfReplacedFilesAreRetired() throws ResponseException {
        for (var retiresReplacedFiles : List.of(true, false)) {
            var provider = new EventValidatedStaffProcessNodeDefinition();
            provider.retiresReplacedFiles = retiresReplacedFiles;
            var fixture = createFixture(provider, new TestElementDerivationService());

            fixture.controller().update(fixture.jwt(), fixture.instance().getId(), fixture.task().getId(), "{}", null, null, null, null);

            assertSame(retiresReplacedFiles ? provider.trustedData : null, fixture.fileUploadMultipartInputService().receivedTrustedData);
        }
    }

    @Test
    void update_AutoSaveWithInvalidInputsPersistsDraftWithoutValidation() throws ResponseException {
        var provider = new EventValidatedStaffProcessNodeDefinition();
        var elementDerivationService = new TestElementDerivationService();
        elementDerivationService.result = new DerivedRuntimeElementData()
                .putError("requiredField", "Dieses Feld ist ein Pflichtfeld und darf nicht leer sein.");
        var fixture = createFixture(provider, elementDerivationService);

        var response = fixture.controller().update(
                fixture.jwt(),
                fixture.instance().getId(),
                fixture.task().getId(),
                "{\"requiredField\":{\"type\":\"Literal\",\"value\":\"\"}}",
                null,
                null,
                null,
                null
        );

        assertEquals("", response.data().getLiteral("requiredField"));
        assertFalse(provider.eventInvoked);
        // The derivation only decides which upload fields store their files; its errors do not block the draft.
        assertEquals("", elementDerivationService.lastRequest.authoredElementValues().getLiteral("requiredField"));
        assertSame(elementDerivationService.result.getElementStates(), fixture.fileUploadMultipartInputService().receivedElementStates);
        // Uploaded files pass the file type, virus and size checks before they are stored.
        assertTrue(fixture.fileUploadMultipartInputService().storedValidatedFiles);
        var savedDraft = assertInstanceOf(AuthoredElementValues.class,
                fixture.task().getRuntimeData().get(ProcessNodeDefinition.STAFF_TASK_VIEW_DATA_RUNTIME_KEY));
        assertEquals("", savedDraft.getLiteral("requiredField"));
        assertEquals(2, provider.taskViewInvocationCount);
    }

    @Test
    void update_WithUnknownEventIsRejectedAndDoesNotAutoSave() {
        var provider = new EventValidatedStaffProcessNodeDefinition();
        var elementDerivationService = new TestElementDerivationService();
        var fixture = createFixture(provider, elementDerivationService);

        var ex = assertThrows(
                ResponseException.class,
                () -> fixture.controller().update(
                        fixture.jwt(),
                        fixture.instance().getId(),
                        fixture.task().getId(),
                        "{\"requiredField\":{\"type\":\"Literal\",\"value\":\"value\"}}",
                        null,
                        null,
                        "unknown",
                        null
                )
        );

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
        assertEquals("Ungültige Aktion: unknown", ex.getMessage());
        assertFalse(provider.eventInvoked);
        assertNull(elementDerivationService.lastRequest);
        assertFalse(fixture.task().getRuntimeData().containsKey(ProcessNodeDefinition.STAFF_TASK_VIEW_DATA_RUNTIME_KEY));
        assertEquals(1, provider.taskViewInvocationCount);
    }

    @Test
    void update_WithInlineStaffTaskEventIsAccepted() throws ResponseException {
        var provider = new InlineStaffTaskProcessNodeDefinition(null);
        var elementDerivationService = new TestElementDerivationService();
        var fixture = createFixture(provider, elementDerivationService);

        var response = fixture.controller().update(
                fixture.jwt(),
                fixture.instance().getId(),
                fixture.task().getId(),
                "{}",
                null,
                null,
                "inline-complete",
                null
        );

        assertEquals("inline-complete", provider.eventInvokedWith);
        assertEquals("inline-complete", fixture.task().getRuntimeData().get("event"));
        assertEquals("staff-root", assertInstanceOf(BaseElement.class, response.layout()).getId());
        assertEquals("staff-root", elementDerivationService.lastRequest.element().getId());
    }

    @Test
    void retrieveAndUpdateResponsesNameTheStoredUploadsOfTheTaskThatItsUploadFieldsMayRemove() throws ResponseException {
        var fixture = createFixture(new InlineStaffTaskProcessNodeDefinition(null), new TestElementDerivationService());
        var upload = UUID.fromString("00000000-0000-0000-0000-000000000001");
        fixture.fileUploadMultipartInputService().removableAttachmentKeys = List.of(upload);

        var retrieved = fixture.controller().retrieve(fixture.jwt(), fixture.instance().getId(), fixture.task().getId());
        var updated = fixture.controller().update(fixture.jwt(), fixture.instance().getId(), fixture.task().getId(),
                "{}", null, null, null, null);

        assertEquals(List.of(upload), retrieved.removableAttachmentKeys());
        assertEquals(List.of(upload), updated.removableAttachmentKeys());
        assertEquals(fixture.task().getId(), fixture.fileUploadMultipartInputService().removableAttachmentsTaskId);
    }

    @Test
    void editableUploadFieldsMayRemoveFilesOfEarlierTasksOnlyIfReplacedFilesAreRetired() throws ResponseException {
        var own = UUID.fromString("00000000-0000-0000-0000-000000000001");
        var earlier = UUID.fromString("00000000-0000-0000-0000-000000000002");
        var locked = UUID.fromString("00000000-0000-0000-0000-000000000003");
        for (var retiresReplacedFiles : List.of(true, false)) {
            var provider = new EventValidatedStaffProcessNodeDefinition();
            provider.retiresReplacedFiles = retiresReplacedFiles;
            provider.uploads = List.of(upload("evidence", false), upload("lockedEvidence", true));
            provider.data.putLiteral("evidence", List.of(Map.of("name", "antrag.pdf", "uri", FileUploadMultipartInputService.buildAttachmentUri(earlier))))
                    .putLiteral("lockedEvidence", List.of(Map.of("name", "bescheid.pdf", "uri", FileUploadMultipartInputService.buildAttachmentUri(locked))));
            var fixture = createFixture(provider, new TestElementDerivationService());
            fixture.fileUploadMultipartInputService().removableAttachmentKeys = List.of(own);

            var retrieved = fixture.controller().retrieve(fixture.jwt(), fixture.instance().getId(), fixture.task().getId());
            var updated = fixture.controller().update(fixture.jwt(), fixture.instance().getId(), fixture.task().getId(), "{}", null, null, null, null);

            var expected = retiresReplacedFiles ? Set.of(own, earlier) : Set.of(own);
            assertEquals(expected, Set.copyOf(retrieved.removableAttachmentKeys()));
            assertEquals(expected, Set.copyOf(updated.removableAttachmentKeys()));
        }
    }

    private static FileUploadInputElement upload(String id, boolean disabled) {
        var upload = new FileUploadInputElement();
        upload.setId(id);
        upload.setDisabled(disabled);
        return upload;
    }

    @Test
    void retrieveAndEventResponsesResolveProcessDataReferencesToTheInputsWritingThem() throws ResponseException {
        var fixture = createFixture(new InlineStaffTaskProcessNodeDefinition(null), new TestElementDerivationService());

        var retrieved = fixture.controller().retrieve(fixture.jwt(), fixture.instance().getId(), fixture.task().getId());
        var updated = fixture.controller().update(
                fixture.jwt(),
                fixture.instance().getId(),
                fixture.task().getId(),
                "{}",
                null,
                null,
                "inline-complete",
                null
        );

        assertEquals(List.of("brand"), visibilityReferencesOf(retrieved, "audiOnly"));
        assertEquals(List.of("brand"), visibilityReferencesOf(updated, "audiOnly"));
    }

    @Test
    void update_WithHrefLinkButtonStaffTaskEventIsRejected() {
        var provider = new InlineStaffTaskProcessNodeDefinition("https://example.org");
        var elementDerivationService = new TestElementDerivationService();
        var fixture = createFixture(provider, elementDerivationService);

        var ex = assertThrows(
                ResponseException.class,
                () -> fixture.controller().update(
                        fixture.jwt(),
                        fixture.instance().getId(),
                        fixture.task().getId(),
                        "{}",
                        null,
                        null,
                        "inline-complete",
                        null
                )
        );

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
        assertNull(provider.eventInvokedWith);
        assertNull(elementDerivationService.lastRequest);
    }

    @Test
    void updateSettlesTheUploadsWhenAnEventCompletesTheTask() throws Exception {
        var result = ProcessNodeExecutionResultTaskCompleted.of("done");
        var fixture = createFixture(new InlineStaffTaskProcessNodeDefinition(null, result), new TestElementDerivationService(),
                mock(ProcessNodeExecutionResultHandler.class));

        // A draft can be restored, so saving it settles nothing.
        fixture.controller().update(fixture.jwt(), fixture.instance().getId(), fixture.task().getId(), "{}", null, null, null, null);
        assertEquals(List.of(), fixture.fileUploadMultipartInputService().settledResults);
        fixture.controller().update(fixture.jwt(), fixture.instance().getId(), fixture.task().getId(), "{}", null, null, "inline-complete", null);

        assertEquals(List.of(result), fixture.fileUploadMultipartInputService().settledResults);
    }

    @Test
    void derive_ReturnsTheInputsThatTheProviderReplaced() throws Exception {
        var provider = new EventValidatedStaffProcessNodeDefinition();
        var fixture = createFixture(provider, new TestElementDerivationService());
        var rows = List.of(Map.of("id", "row-1", "values", Map.of()));
        var inputs = new AuthoredElementValues().putLiteral("file", "A-1").putLiteral("obsolete", "x").putLiteral("same", "y").putLiteral("rows", rows);
        assertNull(fixture.controller().derive(fixture.jwt(), fixture.instance().getId(), fixture.task().getId(), inputs.clone(), null).getReplacedInputs());

        // Reading rows can turn them into objects without changing them.
        provider.replacedInputs.putLiteral("file", "B-2").putLiteral("same", "y").putLiteral("rows", ReplicatingContainerLayoutElement._formatValue(rows));
        var derived = fixture.controller().derive(fixture.jwt(), fixture.instance().getId(), fixture.task().getId(), inputs, null);

        var mapper = JsonMapperTestUtils.createMapper();
        assertEquals(mapper.readTree("""
                {"file": {"type": "Literal", "value": "B-2"}, "obsolete": null}"""), mapper.valueToTree(derived).get("replacedInputs"));
        assertFalse(mapper.valueToTree(new DerivedRuntimeElementData()).has("replacedInputs"));

        // An event that is rejected tells the form the same.
        provider.rejection = ResponseException.badRequest("Prüfen Sie die Angaben.");
        var error = assertThrows(ResponseException.class, () -> fixture.controller().update(fixture.jwt(), fixture.instance().getId(), fixture.task().getId(),
                "{\"obsolete\": {\"type\": \"Literal\", \"value\": \"x\"}}", null, null, "complete", null));
        assertEquals("Prüfen Sie die Angaben.", error.getTitle());
        assertEquals(Set.of("file", "obsolete", "same", "rows"), assertInstanceOf(DerivedRuntimeElementData.class, error.getDetails()).getReplacedInputs().keySet());
    }

    @Test
    void update_ReturnsTheRowIdsThatItAdoptedWithARejectedEvent() throws Exception {
        var provider = new EventValidatedStaffProcessNodeDefinition();
        provider.prefilledValues = new AuthoredElementValues().putLiteral("list", List.of(
                new ReplicatingContainerLayoutElementValue().setId("first").setValues(new AuthoredElementValues())));
        provider.rejection = ResponseException.badRequest(new DerivedRuntimeElementData());
        var fixture = createFixture(provider, new TestElementDerivationService());

        var error = assertThrows(ResponseException.class, () -> fixture.controller().update(fixture.jwt(), fixture.instance().getId(), fixture.task().getId(),
                "{\"list\":{\"type\":\"Literal\",\"value\":[{\"id\":\"3f0c1b52-7f0e-4a53-9a53-0d6a1f0f7a01\",\"values\":{}}]}}", null, null, "complete", null));

        // The errors in the rows have these IDs, so the page only finds them after it took over the rows.
        assertEquals(JsonMapperTestUtils.createMapper().readTree("""
                {"list": {"type": "Literal", "value": [{"id": "first", "values": {}}]}}"""),
                JsonMapperTestUtils.createMapper().valueToTree(error.getDetails()).get("replacedInputs"));
    }

    @Test
    void completionForwardsTheConfigurationUsedByTheStaffEvent() throws Exception {
        var result = new ProcessNodeExecutionResultInstanceCompleted();
        var provider = new InlineStaffTaskProcessNodeDefinition(null, result);
        var handler = mock(ProcessNodeExecutionResultHandler.class);
        var fixture = createFixture(provider, new TestElementDerivationService(), handler);

        fixture.controller().update(fixture.jwt(), fixture.instance().getId(), fixture.task().getId(),
                "{}", null, null, "inline-complete", null);

        org.junit.jupiter.api.Assertions.assertNotNull(provider.configurationUsedForEvent);
        verify(handler).handleResult(any(), any(), same(provider), same(provider.configurationUsedForEvent),
                any(), same(fixture.instance()), same(fixture.task()), isNull(), same(result));
    }

    @Test
    void invalidatedStaffActionReportsTheConflictAndRecordsTheFailedAttempt() {
        var provider = new InlineStaffTaskProcessNodeDefinition(null);
        var failure = new ProcessNodeExecutionExceptionTaskInvalidated("Ein Dokument wurde geändert.", "Datei geändert");
        provider.eventFailure = failure;
        var handler = mock(ProcessNodeExecutionResultHandler.class);
        var execution = passthrough();
        var logger = mock(ProcessNodeExecutionLogger.class);
        var loggers = mock(ProcessNodeExecutionLoggerFactory.class);
        when(loggers.createForStaffTask(any(), any(), any())).thenReturn(logger);
        var fixture = createFixture(provider, new TestElementDerivationService(), handler, execution, loggers);

        var response = assertThrows(ResponseException.class, () -> fixture.controller().update(fixture.jwt(),
                fixture.instance().getId(), fixture.task().getId(), "{}", null, null, "inline-complete", null));

        assertEquals(HttpStatus.CONFLICT, response.getStatus());
        assertEquals(failure.getMessage(), response.getTitle());
        verify(execution).failInvalidatedTask(same(fixture.task()), same(logger), same(failure));
        verifyNoInteractions(handler);
    }

    @Test
    void update_RecordsHandlerFailureAfterTheExecutionTransactionRolledBack() throws Exception {
        var provider = new InlineStaffTaskProcessNodeDefinition(null, new ProcessNodeExecutionResultInstanceCompleted());
        var handler = mock(ProcessNodeExecutionResultHandler.class);
        var failure = new ProcessNodeExecutionExceptionUnknown("Das Ergebnis konnte nicht verarbeitet werden.");
        doThrow(failure).when(handler).handleResult(any(), any(), any(), any(), any(), any(), any(), any(), any());
        var logger = mock(ProcessNodeExecutionLogger.class);
        var loggerFactory = mock(ProcessNodeExecutionLoggerFactory.class);
        when(loggerFactory.createForStaffTask(any(), any(), any())).thenReturn(logger);
        var loggedInsideTransaction = new AtomicBoolean();
        var execution = mock(ProcessTaskExecutionService.class, invocation -> {
            ((ProcessTaskExecutionService.Authorization) invocation.getArgument(2)).run();
            try {
                return ((ProcessTaskExecutionService.Operation<?>) invocation.getArgument(3)).run();
            } catch (ResponseException exception) {
                // Events written inside the execution transaction are discarded by its rollback.
                loggedInsideTransaction.set(mockingDetails(logger).getInvocations().stream()
                        .anyMatch(call -> call.getMethod().getName().equals("logException")));
                throw exception;
            }
        });
        var fixture = createFixture(provider, new TestElementDerivationService(), handler, execution, loggerFactory);

        var exception = assertThrows(ResponseException.class, () -> fixture.controller().update(fixture.jwt(),
                fixture.instance().getId(), fixture.task().getId(), "{}", null, null, "inline-complete", null));

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, exception.getStatus());
        assertFalse(loggedInsideTransaction.get());
        verify(logger).logException(failure);
    }

    @Test
    void recipientRevokedAtPersistenceReturnsTheRecoverableAssignmentError() throws Exception {
        var provider = new InlineStaffTaskProcessNodeDefinition(null, new ProcessNodeExecutionResultInstanceCompleted());
        var handler = mock(ProcessNodeExecutionResultHandler.class);
        var unavailable = new ManualAssignmentRecipientUnavailableException("withdrawn");
        doThrow(new ProcessNodeExecutionExceptionInvalidAssignment(unavailable, "Zuweisung fehlgeschlagen"))
                .when(handler).handleResult(any(), any(), any(), any(), any(), any(), any(), any(), any());
        var fixture = createFixture(provider, new TestElementDerivationService(), handler);

        var response = assertThrows(ResponseException.class, () -> fixture.controller().update(fixture.jwt(),
                fixture.instance().getId(), fixture.task().getId(), "{}", null, null, "inline-complete", null));
        assertSame(unavailable, response);
    }

    private static List<String> visibilityReferencesOf(StaffProcessInstanceTaskViewController.TaskViewResponse response,
                                                       String elementId) {
        var element = response.layout().findChild(elementId).orElseThrow();
        return List.copyOf(element.getVisibility().getReferencedIds());
    }

    private static StaffTaskControllerFixture createFixture(ProcessNodeDefinition<AuthoredElementValues> provider,
                                                            TestElementDerivationService elementDerivationService) {
        return createFixture(provider, elementDerivationService, new ApplyingProcessNodeExecutionResultHandler());
    }

    private static StaffTaskControllerFixture createFixture(ProcessNodeDefinition<AuthoredElementValues> provider,
                                                            TestElementDerivationService elementDerivationService,
                                                            ProcessNodeExecutionResultHandler resultHandler) {
        return createFixture(provider, elementDerivationService, resultHandler, passthrough(),
                new TestProcessNodeExecutionLoggerFactory());
    }

    private static StaffTaskControllerFixture createFixture(ProcessNodeDefinition<AuthoredElementValues> provider,
                                                            TestElementDerivationService elementDerivationService,
                                                            ProcessNodeExecutionResultHandler resultHandler,
                                                            ProcessTaskExecutionService execution,
                                                            ProcessNodeExecutionLoggerFactory loggerFactory) {
        var user = new UserEntity()
                .setId("user-1")
                .setFirstName("Ada")
                .setLastName("Lovelace");
        var now = Instant.now();

        var jwt = new Jwt(
                "token-value",
                Instant.now(),
                Instant.now().plusSeconds(60),
                Map.of("alg", "none"),
                Map.of("sub", user.getId())
        );

        var process = new ProcessEntity(
                7,
                "Test Process",
                11,
                UUID.randomUUID(),
                1,
                1,
                1,
                now,
                now
        );

        var version = new ProcessVersionEntity(
                process.getId(),
                1,
                ProcessVersionStatus.Published,
                "Test Process",
                null,
                now,
                now,
                now,
                null
        );

        var instance = new ProcessInstanceEntity(
                42L,
                null,
                UUID.randomUUID().toString(),
                process.getId(),
                version.getProcessVersion(),
                ProcessInstanceStatus.Running,
                null,
                null,
                List.of(),
                new IdentityDataMap(),
                now,
                now,
                null,
                null,
                Map.of(),
                11,
                null,
                null
        );

        var task = new ProcessInstanceTaskEntity(
                9L,
                UUID.randomUUID().toString(),
                instance.getId(),
                process.getId(),
                version.getProcessVersion(),
                11,
                null,
                null,
                null,
                ProcessTaskStatus.Running,
                null,
                now,
                now,
                null,
                null,
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                null,
                null,
                null,
                null,
                null,
                null
        );

        var node = new ProcessNodeEntity()
                .setId(11)
                .setProcessId(process.getId())
                .setProcessVersion(version.getProcessVersion())
                .setName("Staff node")
                .setDataKey("staffNode")
                .setProcessNodeDefinitionKey(provider.getKey())
                .setProcessNodeDefinitionVersion(provider.getMajorVersion())
                .setConfiguration(new AuthoredElementValues())
                .setOutputMappings(Map.of());

        var fileUploadMultipartInputService = new PassthroughTaskViewMultipartInputService();
        var controller = new StaffProcessInstanceTaskViewController(
                new TestProcessInstanceService(instance),
                new TestProcessInstanceTaskService(task),
                new ProcessNodeDefinitionService(List.of(provider)),
                new TestProcessNodeService(node),
                resultHandler,
                new TestUserService(user),
                loggerFactory,
                elementDerivationService,
                fileUploadMultipartInputService,
                new TestProcessDataService(),
                execution,
                mock(ProcessWorker.class)
        );

        return new StaffTaskControllerFixture(jwt, instance, task, controller, fileUploadMultipartInputService);
    }

    private record StaffTaskControllerFixture(
            Jwt jwt,
            ProcessInstanceEntity instance,
            ProcessInstanceTaskEntity task,
            StaffProcessInstanceTaskViewController controller,
            PassthroughTaskViewMultipartInputService fileUploadMultipartInputService
    ) {
    }

    private static final class TestProcessInstanceService extends ProcessInstanceService {
        private final ProcessInstanceEntity instance;

        private TestProcessInstanceService(ProcessInstanceEntity instance) {
            super(null, null, mock(ProcessInstanceAttachmentSetRepository.class), null, null, mock(CaseNumberGeneratorService.class), mock(PlatformTransactionManager.class));
            this.instance = instance;
        }

        @Override
        public Optional<ProcessInstanceEntity> retrieve(@Nonnull Long id) {
            return Optional.of(instance);
        }
    }

    private static final class TestProcessInstanceTaskService extends ProcessInstanceTaskService {
        private final ProcessInstanceTaskEntity task;

        private TestProcessInstanceTaskService(ProcessInstanceTaskEntity task) {
            super(null, mock(PermissionService.class));
            this.task = task;
        }

        @Override
        public Optional<ProcessInstanceTaskEntity> retrieve(@Nonnull Long id) {
            return Optional.of(task);
        }

        @Override
        public Optional<ProcessInstanceTaskEntity> retrieve(@Nonnull Specification<ProcessInstanceTaskEntity> specification) {
            return Optional.of(task);
        }
    }

    private static final class TestProcessNodeService extends ProcessNodeService {
        private final ProcessNodeEntity node;

        private TestProcessNodeService(ProcessNodeEntity node) {
            super(null, null, null, null, null, null, null, new ProsunaConfig(), null, null, null, null, null);
            this.node = node;
        }

        @Override
        public Optional<ProcessNodeEntity> retrieve(@Nonnull Integer id) {
            return Optional.of(node);
        }

        @Override
        @SuppressWarnings("unchecked")
        public <NodeConfig> ProcessConfigurationDetails<NodeConfig> deriveRuntimeConfiguration(
                @Nonnull ProcessNodeEntity entity,
                @Nonnull ProcessNodeDefinition<NodeConfig> provider,
                UserEntity user,
                @Nonnull Boolean skipErrors,
                @Nonnull ProcessExecutionData processExecutionData,
                ProcessInstanceTaskEntity task
        ) {
            assertFalse(skipErrors, "Task views must validate their resolved runtime configuration.");
            return new ProcessConfigurationDetails<>(
                    (NodeConfig) node.getConfiguration(),
                    new DerivedRuntimeElementData(new EffectiveElementValues(), new ComputedElementStates())
            );
        }
    }

    private static final class ApplyingProcessNodeExecutionResultHandler extends ProcessNodeExecutionResultHandler {
        private ApplyingProcessNodeExecutionResultHandler() {
            super(null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
        }

        @Override
        public <NodeConfig> void handleResult(ProcessNodeExecutionLogger logger,
                                 UserEntity triggeringUser,
                                 ProcessNodeDefinition<NodeConfig> provider,
                                 NodeConfig configurationOfExecutingNode,
                                 ProcessNodeEntity currentNode,
                                 ProcessInstanceEntity processInstance,
                                 ProcessInstanceTaskEntity processInstanceTask,
                                 ProcessInstanceTaskEntity previousTask,
                                 ProcessNodeExecutionResult executionResult) {
            var updatedTask = (ProcessNodeExecutionResultTaskUpdated) executionResult;
            processInstanceTask.setRuntimeData(updatedTask.getRuntimeData());
            processInstanceTask.setNodeData(updatedTask.getNodeData());
            processInstanceTask.setProcessData(updatedTask.getProcessData());
        }
    }

    private static final class TestUserService extends UserService {
        private final UserEntity user;

        private TestUserService(UserEntity user) {
            super(null, null, null, null, null);
            this.user = user;
        }

        @Override
        public Optional<UserEntity> fromJWT(Jwt jwt) {
            return Optional.of(user);
        }
    }

    private static final class TestProcessNodeExecutionLoggerFactory extends ProcessNodeExecutionLoggerFactory {
        private TestProcessNodeExecutionLoggerFactory() {
            super(null, null);
        }

        @Override
        public ProcessNodeExecutionLogger create(Long processInstanceId,
                                                 Long processInstanceTaskId,
                                                 String userId,
                                                 String identityId) {
            return new NoOpProcessNodeExecutionLogger(processInstanceId, processInstanceTaskId, userId, identityId);
        }

        @Override
        public ProcessNodeExecutionLogger createForStaffTask(Long processInstanceId,
                                                             ProcessInstanceTaskEntity task,
                                                             String userId) {
            return create(processInstanceId, task.getId(), userId, null);
        }
    }

    private static final class NoOpProcessNodeExecutionLogger extends ProcessNodeExecutionLogger {
        private final Long processInstanceId;
        private final String userId;
        private final String identityId;

        private NoOpProcessNodeExecutionLogger(Long processInstanceId,
                                               Long processInstanceTaskId,
                                               String userId,
                                               String identityId) {
            super(processInstanceId, processInstanceTaskId, userId, identityId, null);
            this.processInstanceId = processInstanceId;
            this.userId = userId;
            this.identityId = identityId;
        }

        @Override
        public ProcessNodeExecutionLogger withTaskId(Long taskId) {
            return new NoOpProcessNodeExecutionLogger(processInstanceId, taskId, userId, identityId);
        }

        @Override
        public void logf(ProcessNodeExecutionLogLevel level,
                         Boolean isTechnical,
                         Boolean isAuditable,
                         String title,
                         String format,
                         Object... args) {
        }

        @Override
        public void logException(ProcessNodeExecutionException exception) {
        }

        @Override
        public void logException(Exception exception) {
        }
    }

    private static final class TestElementDerivationService extends ElementDerivationService {
        private ElementDerivationRequest lastRequest;
        private final List<ElementDerivationRequest> requests = new ArrayList<>();
        private DerivedRuntimeElementData result = new DerivedRuntimeElementData(new EffectiveElementValues(), new ComputedElementStates());
        private final Map<AuthoredElementValues, DerivedRuntimeElementData> results = new HashMap<>();

        private TestElementDerivationService() {
            super(null, null, null, null, null, null, null);
        }

        @Override
        public DerivedRuntimeElementData derive(ElementDerivationRequest request) {
            lastRequest = request;
            requests.add(request);
            return results.getOrDefault(request.authoredElementValues(), result);
        }

        @Override
        public DerivedRuntimeElementData derive(ElementDerivationRequest request,
                                                IdentityDataMap identities,
                                                ElementDerivationLogger logger) {
            return new DerivedRuntimeElementData(new EffectiveElementValues(), new ComputedElementStates());
        }
    }

    private static final class PassthroughTaskViewMultipartInputService extends FileUploadMultipartInputService {
        private boolean validatedFiles;
        private boolean storedValidatedFiles;
        private ComputedElementStates receivedElementStates;
        private AuthoredElementValues receivedTrustedData;
        private AuthoredElementValues normalizedInputs;
        private final List<ProcessNodeExecutionResultTaskCompleted> settledResults = new java.util.ArrayList<>();
        private List<UUID> removableAttachmentKeys = List.of();
        private Long removableAttachmentsTaskId;

        private PassthroughTaskViewMultipartInputService() {
            super(null, null, null);
        }

        @Override
        public void validateFiles(MultipartFile[] files) {
            validatedFiles = true;
        }

        @Override
        public NormalizationResult normalizeInputs(BaseElement layout,
                                                   AuthoredElementValues inputs,
                                                   ComputedElementStates elementStates,
                                                   MultipartFile[] files,
                                                   List<String> fileUris,
                                                   Long processInstanceId,
                                                   Long processInstanceTaskId,
                                                   String uploadedByUserId,
                                                   AuthoredElementValues trustedData) {
            storedValidatedFiles = validatedFiles;
            receivedElementStates = elementStates;
            receivedTrustedData = trustedData;
            return new NormalizationResult(normalizedInputs == null ? inputs : normalizedInputs, List.of());
        }

        @Override
        public void settleUploads(BaseElement layout,
                                  AuthoredElementValues inputs,
                                  DerivedRuntimeElementData derived,
                                  ProcessNodeExecutionResultTaskCompleted result,
                                  Long processInstanceId,
                                  Long processInstanceTaskId) {
            assertEquals(List.of(42L, 9L), List.of(processInstanceId, processInstanceTaskId));
            settledResults.add(result);
        }

        @Override
        public List<UUID> findRemovableAttachmentKeys(BaseElement layout,
                                                      Long processInstanceId,
                                                      Long processInstanceTaskId) {
            removableAttachmentsTaskId = processInstanceTaskId;
            return removableAttachmentKeys;
        }
    }

    private static final class TestProcessDataService extends ProcessDataService {
        private TestProcessDataService() {
            super(null, null, null, null, JsonMapperTestUtils.createMapper());
        }

        @Override
        public ProcessExecutionData foldProcessInstanceData(@Nonnull ProcessInstanceEntity instance,
                                                            Integer previousNodeId,
                                                            @Nonnull ProcessInstanceTaskEntity currentTask) {
            return new ProcessExecutionData();
        }
    }

    private static final class EventValidatedStaffProcessNodeDefinition implements ProcessNodeDefinition<AuthoredElementValues> {
        private int taskViewInvocationCount;
        private boolean eventInvoked;
        private boolean acceptsInvalidInputs;
        private ResponseException rejection;
        private boolean retiresReplacedFiles;
        private AuthoredElementValues prefilledValues;
        private ReplicatingContainerLayoutElement nestedList;
        private List<FileUploadInputElement> uploads = List.of();
        private final AuthoredElementValues data = new AuthoredElementValues();
        private final AuthoredElementValues trustedData = new AuthoredElementValues();
        private final AuthoredElementValues replacedInputs = new AuthoredElementValues();

        @Override
        public void prepareStaffTaskViewDerivation(@Nonnull ProcessNodeExecutionContextUIStaff<AuthoredElementValues> context,
                                                   @Nonnull AuthoredElementValues inputs,
                                                   @Nonnull ElementDerivationOptions options) {
            options.setLockedElementIds(inputs.keySet()).setTrustedAuthoredValues(trustedData);
            if (!replacedInputs.isEmpty()) {
                inputs.remove("obsolete");
                inputs.putAll(replacedInputs);
            }
        }

        @Override
        public boolean retiresReplacedFiles() {
            return retiresReplacedFiles;
        }

        @Override
        public void validateStaffTaskViewEvent(@Nonnull ProcessNodeExecutionContextUIStaff<AuthoredElementValues> context,
                                               @Nonnull AuthoredElementValues update,
                                               @Nonnull DerivedRuntimeElementData derived,
                                               @Nonnull String event) throws ResponseException {
            if (rejection != null) {
                throw rejection;
            }
            if (!acceptsInvalidInputs) {
                ProcessNodeDefinition.super.validateStaffTaskViewEvent(context, update, derived, event);
            }
        }

        @Override
        public String getParentPluginKey() {
            return "test";
        }

        @Override
        public String getComponentKey() {
            return "staff-event-validation";
        }

        @Override
        public String getComponentVersion() {
            return "1.0.0";
        }

        @Override
        public String getName() {
            return "Staff event validation";
        }

        @Override
        public String getAbstract() {
            return "Staff task event validation test provider";
        }

        @Override
        public String getDescription() {
            return "Staff task event validation test provider";
        }

        @Nonnull
        @Override
        public ProcessNodeType getType() {
            return ProcessNodeType.Action;
        }

        @Nonnull
        @Override
        public ProcessNodeExecutionType[] getExecutionTypes() {
            return new ProcessNodeExecutionType[]{ProcessNodeExecutionType.Manual};
        }

        @Nonnull
        @Override
        public List<ProcessNodePort> getPorts(@Nonnull AuthoredElementValues configuration) {
            return List.of();
        }

        @Override
        public ProcessNodeExecutionResult init(@Nonnull ProcessNodeExecutionInitContext<AuthoredElementValues> context) {
            throw new UnsupportedOperationException("Not used in this test");
        }

        @Nonnull
        @Override
        public ProcessNodeStaffView getStaffTaskView(@Nonnull ProcessNodeExecutionContextUIStaff<AuthoredElementValues> context) {
            taskViewInvocationCount++;
            var requiredField = new TextInputElement();
            requiredField.setId("requiredField");
            requiredField.setLabel("Required field");
            requiredField.setRequired(true);

            var layout = new GroupLayoutElement();
            layout.setId("staff-root");
            layout.addChild(requiredField);
            uploads.forEach(layout::addChild);
            if (prefilledValues != null) {
                var list = new ReplicatingContainerLayoutElement();
                list.setId("list");
                list.setOverride(new ElementOverrideFunctions().setJavascriptCode(JavascriptCode.of("element")));
                if (nestedList != null) {
                    list.addChild(nestedList);
                }
                layout.addChild(list);
                return ProcessNodeStaffView.ofPrefilled(context, layout, List.of(new TaskViewEvent("Complete", "complete")), prefilledValues);
            }
            return ProcessNodeStaffView.of(
                    context,
                    layout,
                    List.of(new TaskViewEvent("Complete", "complete")),
                    data
            );
        }

        @Nonnull
        @Override
        public Optional<ProcessNodeExecutionResult> onEventFromStaffTaskView(@Nonnull ProcessNodeExecutionContextUIStaff<AuthoredElementValues> context,
                                                                             @Nonnull AuthoredElementValues update,
                                                                             @Nonnull String event) {
            eventInvoked = true;
            return new ProcessNodeExecutionResultTaskUpdated()
                    .setRuntimeData(Map.of("event", event))
                    .setNodeData(Map.of())
                    .setProcessData(context.getThisTask().getProcessData())
                    .asOptional();
        }

        @Nonnull
        @Override
        public Class<AuthoredElementValues> getNodeConfigurationClass() {
            return AuthoredElementValues.class;
        }
    }

    private static final class InlineStaffTaskProcessNodeDefinition implements ProcessNodeDefinition<AuthoredElementValues> {
        private final String href;
        private final ProcessNodeExecutionResult eventResult;
        private ProcessNodeExecutionException eventFailure;
        private String eventInvokedWith;
        private AuthoredElementValues configurationUsedForEvent;

        private InlineStaffTaskProcessNodeDefinition(String href) {
            this(href, null);
        }

        private InlineStaffTaskProcessNodeDefinition(String href, ProcessNodeExecutionResult eventResult) {
            this.href = href;
            this.eventResult = eventResult;
        }

        @Override
        public String getParentPluginKey() {
            return "test";
        }

        @Override
        public String getComponentKey() {
            return "staff-inline-event";
        }

        @Override
        public String getComponentVersion() {
            return "1.0.0";
        }

        @Override
        public String getName() {
            return "Staff inline event";
        }

        @Override
        public String getAbstract() {
            return "Staff inline task event test provider";
        }

        @Override
        public String getDescription() {
            return "Staff inline task event test provider";
        }

        @Nonnull
        @Override
        public ProcessNodeType getType() {
            return ProcessNodeType.Action;
        }

        @Nonnull
        @Override
        public ProcessNodeExecutionType[] getExecutionTypes() {
            return new ProcessNodeExecutionType[]{ProcessNodeExecutionType.Manual};
        }

        @Nonnull
        @Override
        public List<ProcessNodePort> getPorts(@Nonnull AuthoredElementValues configuration) {
            return List.of();
        }

        @Override
        public ProcessNodeExecutionResult init(@Nonnull ProcessNodeExecutionInitContext<AuthoredElementValues> context) {
            throw new UnsupportedOperationException("Not used in this test");
        }

        @Nonnull
        @Override
        public ProcessNodeStaffView getStaffTaskView(@Nonnull ProcessNodeExecutionContextUIStaff<AuthoredElementValues> context) {
            var linkButton = new LinkButtonContentElement()
                    .setLabel("Complete inline")
                    .setHref(href)
                    .setStaffTaskEvent("inline-complete");
            linkButton.setId("inline-button");

            var brandField = new TextInputElement();
            brandField.setId("brand");
            brandField.setDestinationKey("vehicle.brand");

            var audiField = new TextInputElement();
            audiField.setId("audiOnly");
            audiField.setVisibility(ElementVisibilityFunctions.of(NoCodeExpression.of(
                    "equals",
                    new NoCodeProcessDataReference("vehicle.brand"),
                    NoCodeStaticValue.of("Audi")
            )));

            var layout = new GroupLayoutElement();
            layout.setId("staff-root");
            layout.setChildren(List.of(linkButton, brandField, audiField));
            return ProcessNodeStaffView.of(context, layout, List.of(), new AuthoredElementValues());
        }

        @Nonnull
        @Override
        public Optional<ProcessNodeExecutionResult> onEventFromStaffTaskView(@Nonnull ProcessNodeExecutionContextUIStaff<AuthoredElementValues> context,
                                                                             @Nonnull AuthoredElementValues update,
                                                                             @Nonnull String event) throws ProcessNodeExecutionException {
            eventInvokedWith = event;
            configurationUsedForEvent = context.getConfigurationOfExecutingNode();
            if (eventFailure != null) {
                throw eventFailure;
            }
            if (eventResult != null) {
                return eventResult.asOptional();
            }
            return new ProcessNodeExecutionResultTaskUpdated()
                    .setRuntimeData(Map.of("event", event))
                    .setNodeData(Map.of())
                    .setProcessData(context.getThisTask().getProcessData())
                    .asOptional();
        }

        @Nonnull
        @Override
        public Class<AuthoredElementValues> getNodeConfigurationClass() {
            return AuthoredElementValues.class;
        }
    }

    private static final class AutoSaveStaffProcessNodeDefinition implements ProcessNodeDefinition<AuthoredElementValues> {
        @Override
        public String getParentPluginKey() {
            return "test";
        }

        @Override
        public String getComponentKey() {
            return "staff-autosave";
        }

        @Override
        public String getComponentVersion() {
            return "1.0.0";
        }

        @Override
        public String getName() {
            return "Staff autosave";
        }

        @Override
        public String getAbstract() {
            return "Staff task test provider";
        }

        @Override
        public String getDescription() {
            return "Staff task test provider";
        }

        @Nonnull
        @Override
        public ProcessNodeType getType() {
            return ProcessNodeType.Action;
        }

        @Nonnull
        @Override
        public ProcessNodeExecutionType[] getExecutionTypes() {
            return new ProcessNodeExecutionType[]{ProcessNodeExecutionType.Manual};
        }

        @Nonnull
        @Override
        public List<ProcessNodePort> getPorts(@Nonnull AuthoredElementValues configuration) {
            return List.of();
        }

        @Override
        public ProcessNodeExecutionResult init(@Nonnull ProcessNodeExecutionInitContext<AuthoredElementValues> context) {
            throw new UnsupportedOperationException("Not used in this test");
        }

        @Nonnull
        @Override
        public ProcessNodeStaffView getStaffTaskView(@Nonnull ProcessNodeExecutionContextUIStaff<AuthoredElementValues> context) {
            var layout = new GroupLayoutElement();
            layout.setId("staff-root");
            var initialData = new AuthoredElementValues();
            initialData.putLiteral("defaultField", "initial");
            return ProcessNodeStaffView.of(context, layout, List.of(), initialData);
        }

        @Nonnull
        @Override
        public Class<AuthoredElementValues> getNodeConfigurationClass() {
            return AuthoredElementValues.class;
        }
    }
}
