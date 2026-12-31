package de.aivot.prosuna.backend.process.workers;

import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.payment.models.PaymentTaskRuntimeDataKeys;
import de.aivot.prosuna.backend.payment.repositories.PaymentTransactionRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceHistoryEventRepository;
import de.aivot.prosuna.backend.user.services.UserDeputyService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentService;
import de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import de.aivot.prosuna.backend.communication.exceptions.CommunicationException;
import de.aivot.prosuna.backend.communication.models.CommunicationMessage;
import de.aivot.prosuna.backend.communication.models.CommunicationMessageAttachment;
import de.aivot.prosuna.backend.communication.models.CommunicationMessageCallToAction;
import de.aivot.prosuna.backend.communication.services.CommunicationService;
import de.aivot.prosuna.backend.department.entities.DepartmentEntity;
import de.aivot.prosuna.backend.department.entities.VDepartmentShadowedEntity;
import de.aivot.prosuna.backend.department.services.DepartmentService;
import de.aivot.prosuna.backend.department.services.VDepartmentShadowedService;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.elements.form.input.AssignmentContextInputElementValue;
import de.aivot.prosuna.backend.elements.models.elements.form.input.DomainAndUserSelectInputElementValue;
import de.aivot.prosuna.backend.elements.models.input.LowCodeAuthoredInputValue;
import de.aivot.prosuna.backend.process.models.TaskAssignmentSelection;
import de.aivot.prosuna.backend.identity.enums.IdentityType;
import de.aivot.prosuna.backend.identity.models.IdentityData;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.mail.enums.MailTemplate;
import de.aivot.prosuna.backend.mail.services.MailService;
import de.aivot.prosuna.backend.mail.services.ProcessTaskMailService;
import de.aivot.prosuna.backend.process.services.ProcessAssignmentService;
import de.aivot.prosuna.backend.identity.models.IdentityDataMap;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEventEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntityId;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionLogLevel;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionType;
import de.aivot.prosuna.backend.process.enums.ProcessNodeType;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.enums.ProcessRetentionTimeUnit;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionBrokenImplementation;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidAssignment;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionMissingValue;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionUnknown;
import de.aivot.prosuna.backend.process.models.ProcessNodeCustomerReceipt;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import de.aivot.prosuna.backend.process.models.ProcessNodeOutput;
import de.aivot.prosuna.backend.process.models.ProcessTaskHandoffInvitation;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResult;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultCommunicationRequest;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultExternalCall;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultInstanceAssigned;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultInstanceCompleted;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultNoop;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultPaymentRequested;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskAssigned;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskAssignedCustomer;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskUpdated;
import de.aivot.prosuna.backend.process.models.ProcessNodePort;
import de.aivot.prosuna.backend.process.repositories.ProcessEdgeRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceTaskRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessVersionRepository;
import de.aivot.prosuna.backend.process.services.ProcessService;
import de.aivot.prosuna.backend.process.services.ProcessWorkRequestService;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.user.services.UserService;
import de.aivot.prosuna.backend.utils.MapUtils;
import jakarta.annotation.Nonnull;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class ProcessNodeExecutionResultHandlerTest {
    @Test
    void missingResultRecordsOneEventWithProviderDetails() {
        var handler = createHandler(new ArrayList<>(), Map.of(), new RecordingProcessTaskMailService());
        var repository = mock(ProcessInstanceHistoryEventRepository.class);
        var logger = new ProcessNodeExecutionLogger(42L, 9L, null, null, repository);

        var exception = assertThrows(ProcessNodeExecutionExceptionBrokenImplementation.class, () -> handler.handleResult(
                logger, null, new TestProcessNodeDefinition("Interner Anbieter"), new AuthoredElementValues(),
                processNode("Prüfung zu 100 %"), processInstance(), processInstanceTask(null), null, null));
        assertTrue(exception.getMessage().contains("test.task"));
        assertFalse(exception.getMessage().contains("Prüfung zu 100 %"));
        logger.logException(exception);

        var event = ArgumentCaptor.forClass(ProcessInstanceEventEntity.class);
        verify(repository).save(event.capture());
        assertEquals("Leeres Ergebnis", event.getValue().getTitle());
        assertEquals("Das Prozesselement „Prüfung zu 100 %“ hat kein verwertbares Ergebnis geliefert. "
                + "Bitte wenden Sie sich an den technischen Support.", event.getValue().getMessage());
        assertEquals(Map.of("providerName", "Interner Anbieter"), event.getValue().getDetails());
        assertEquals(ProcessNodeExecutionLogLevel.Error, event.getValue().getLevel());
        assertTrue(event.getValue().getTechnical());
        assertTrue(event.getValue().getAudit());
    }

    @ParameterizedTest
    @MethodSource("executionErrors")
    void executionErrorsPersistDiagnosticsSeparatelyFromTheMessage(
            ProcessNodeExecutionResult result,
            Class<? extends ProcessNodeExecutionException> exceptionType,
            String expectedMessage,
            String detailKey,
            String detailValue,
            String previousAssignedUserId
    ) throws ResponseException {
        var users = mock(UserService.class);
        when(users.retrieve("invalid-account")).thenThrow(ResponseException.badRequest("Ungültiges Konto."));
        var handler = createHandler(new ArrayList<>(), users, new RecordingProcessTaskMailService(),
                null, new ArrayList<>(), null, null, null, null, mock(ProcessWorkRequestService.class));
        var repository = mock(ProcessInstanceHistoryEventRepository.class);
        var logger = new ProcessNodeExecutionLogger(42L, 9L, null, "triggering-identity", repository);

        var exception = assertThrows(exceptionType, () -> handler.handleResult(
                logger, null, new TestProcessNodeDefinition("Interner Anbieter"), new AuthoredElementValues(),
                processNode("Prüfung"), processInstance(), processInstanceTask(previousAssignedUserId), null, result));
        assertTrue(exception.getMessage().contains("test.task"), exception::getMessage);
        assertFalse(exception.getMessage().contains("Prüfung"));
        if ("resultClass".equals(detailKey)) {
            assertTrue(exception.getMessage().contains(detailValue));
        } else {
            assertFalse(exception.getMessage().contains(detailValue));
        }
        verifyNoInteractions(repository);
        logger.logException(exception);

        var event = ArgumentCaptor.forClass(ProcessInstanceEventEntity.class);
        verify(repository).save(event.capture());
        assertEquals(expectedMessage + " Bitte wenden Sie sich an den technischen Support.", event.getValue().getMessage());
        assertEquals("Interner Anbieter", event.getValue().getDetails().get("providerName"));
        assertEquals(detailValue, event.getValue().getDetails().get(detailKey));
        assertEquals("triggering-identity", event.getValue().getDetails().get("identityId"));
        assertEquals(exceptionType.getName(), event.getValue().getDetails().get("exceptionType"));
        assertEquals(ProcessNodeExecutionLogLevel.Error, event.getValue().getLevel());
        assertTrue(event.getValue().getTechnical());
        assertTrue(event.getValue().getAudit());
    }

    private static Stream<Arguments> executionErrors() {
        var unknownResult = new ProcessNodeExecutionResult() {};
        var taskAssignmentMessage = "Die Aufgabe für das Prozesselement „Prüfung“ konnte nicht zugewiesen werden.";
        var clearAssignmentMessage = "Die Aufgabenzuweisung für das Prozesselement „Prüfung“ konnte nicht aufgehoben werden.";
        return Stream.of(
                Arguments.of(unknownResult, ProcessNodeExecutionExceptionBrokenImplementation.class,
                        "Das Prozesselement „Prüfung“ hat kein verwertbares Ergebnis geliefert.",
                        "resultClass", unknownResult.getClass().getName(), null),
                Arguments.of(ProcessNodeExecutionResultTaskAssigned.of("unknown-account"), ProcessNodeExecutionExceptionInvalidAssignment.class,
                        taskAssignmentMessage, "assignedUserId", "unknown-account", null),
                Arguments.of(ProcessNodeExecutionResultTaskAssigned.of("invalid-account"), ProcessNodeExecutionExceptionInvalidAssignment.class,
                        taskAssignmentMessage, "assignedUserId", "invalid-account", null),
                Arguments.of(ProcessNodeExecutionResultInstanceAssigned.assign("invalid-account"), ProcessNodeExecutionExceptionInvalidAssignment.class,
                        "Die Zuweisung des Vorgangs konnte im Prozesselement „Prüfung“ nicht verarbeitet werden.",
                        "userId", "invalid-account", null),
                Arguments.of(new ProcessNodeExecutionResultNoop().setClearCurrentlyAssignedUser(true), ProcessNodeExecutionExceptionInvalidAssignment.class,
                        clearAssignmentMessage, "userId", "invalid-account", "invalid-account"),
                Arguments.of(new ProcessNodeExecutionResultNoop().setClearCurrentlyAssignedUser(true), ProcessNodeExecutionExceptionInvalidAssignment.class,
                        clearAssignmentMessage, "userId", "unknown-account", "unknown-account"),
                Arguments.of(ProcessNodeExecutionResultTaskAssignedCustomer.of("unknown-identity"), ProcessNodeExecutionExceptionInvalidAssignment.class,
                        taskAssignmentMessage, "assignedIdentityId", "unknown-identity", null)
        );
    }

    @ParameterizedTest
    @EnumSource(value = ProcessTaskStatus.class, names = {"Running", "AwaitingStaff", "InProgress"})
    void staffUpdatesPersistTheTimestampOfEachSave(ProcessTaskStatus initialStatus) throws Exception {
        var savedTimestamps = new ArrayList<Instant>();
        // Capture timestamp snapshots without relying on mocked JDK collection internals.
        var savedTasks = new ArrayList<ProcessInstanceTaskEntity>() {
            @Override
            public boolean add(ProcessInstanceTaskEntity savedTask) {
                savedTimestamps.add(savedTask.getUpdated());
                return super.add(savedTask);
            }
        };
        var handler = createHandler(savedTasks, Map.of(), new RecordingProcessTaskMailService());
        var instance = processInstance();
        var task = processInstanceTask("staff")
                .setStatus(initialStatus)
                .setUpdated(Instant.parse("2026-10-07T06:20:00Z"));
        var node = processNode("Prüfung");
        var provider = new TestProcessNodeDefinition("Prüfung");
        var result = new ProcessNodeExecutionResultTaskUpdated();
        var logger = new RecordingProcessNodeExecutionLogger();
        var staff = user("staff", "Staff User");
        var beforeFirstSave = Instant.now();
        handler.handleResult(logger, staff, provider, new AuthoredElementValues(), node, instance, task, null, result);
        var afterFirstSave = Instant.now();
        assertEquals(ProcessTaskStatus.InProgress, task.getStatus());

        var beforeSecondSave = Instant.now();
        handler.handleResult(logger, staff, provider, new AuthoredElementValues(), node, instance, task, null, result);
        var afterSecondSave = Instant.now();

        assertEquals(2, savedTimestamps.size());
        assertFalse(savedTimestamps.get(0).isBefore(beforeFirstSave));
        assertFalse(savedTimestamps.get(0).isAfter(afterFirstSave));
        assertFalse(savedTimestamps.get(1).isBefore(beforeSecondSave));
        assertFalse(savedTimestamps.get(1).isAfter(afterSecondSave));
    }

    @Test
    void automaticUpdateKeepsAwaitingStaffUntilSuccessfulStaffUpdate() throws Exception {
        var savedTasks = new ArrayList<ProcessInstanceTaskEntity>();
        var handler = createHandler(savedTasks, Map.of(), new RecordingProcessTaskMailService(), null, new ArrayList<>());
        var instance = processInstance();
        var task = processInstanceTask("staff").setStatus(ProcessTaskStatus.AwaitingStaff);
        var node = processNode("Prüfung");
        var provider = new TestProcessNodeDefinition("Prüfung");
        var result = new ProcessNodeExecutionResultTaskUpdated();
        var logger = new RecordingProcessNodeExecutionLogger();

        handler.handleResult(logger, null, provider, new AuthoredElementValues(), node, instance, task, null, result);
        assertEquals(ProcessTaskStatus.AwaitingStaff, task.getStatus());

        handler.handleResult(logger, user("staff", "Staff User"), provider, new AuthoredElementValues(), node, instance, task, null, result);
        assertEquals(ProcessTaskStatus.InProgress, task.getStatus());
        assertEquals(2, savedTasks.size());
    }

    @Test
    void staffUpdateMarksTaskInProgressAndKeepsInstanceRunningAcrossLaterUpdates() throws Exception {
        var savedTasks = new ArrayList<ProcessInstanceTaskEntity>();
        var savedInstances = new ArrayList<ProcessInstanceEntity>();
        var handler = createHandler(savedTasks, Map.of(), new RecordingProcessTaskMailService(), null, savedInstances);
        var instance = processInstance();
        var task = processInstanceTask("staff");
        var node = processNode("Prüfung");
        var provider = new TestProcessNodeDefinition("Prüfung");
        var result = new ProcessNodeExecutionResultTaskUpdated();
        var logger = new RecordingProcessNodeExecutionLogger();

        handler.handleResult(logger, user("staff", "Staff User"), provider, new AuthoredElementValues(), node, instance, task, null, result);
        assertEquals(ProcessTaskStatus.InProgress, task.getStatus());
        assertEquals(ProcessInstanceStatus.Running, instance.getStatus());
        assertEquals(1, savedTasks.size());
        assertTrue(savedInstances.isEmpty());

        handler.handleResult(logger, user("staff", "Staff User"), provider, new AuthoredElementValues(), node, instance, task, null, result);
        handler.handleResult(logger, null, provider, new AuthoredElementValues(), node, instance, task, null, result);
        assertEquals(ProcessTaskStatus.InProgress, task.getStatus());
        assertEquals(ProcessInstanceStatus.Running, instance.getStatus());
        assertTrue(savedInstances.isEmpty());

        var nextTask = processInstanceTask(null);
        handler.handleResult(logger, null, provider, new AuthoredElementValues(), node, instance, nextTask, task, new ProcessNodeExecutionResultNoop());
        assertEquals(ProcessTaskStatus.Running, nextTask.getStatus());
        assertEquals(ProcessInstanceStatus.Running, instance.getStatus());
        assertTrue(savedInstances.isEmpty());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void handleResult_InvitesCustomerWithoutCreatingAnIdentity(boolean withSignatureDepartment) throws Exception {
        var communicationService = mock(CommunicationService.class);
        var sendResult = Map.<String, Object>of("fallback", true, "recipient", "invitee@example.test");
        when(communicationService.sendMessageToEmail(eq("invitee@example.test"), any(CommunicationMessage.class)))
                .thenReturn(sendResult);
        var savedTasks = new ArrayList<ProcessInstanceTaskEntity>();
        var savedInstances = new ArrayList<ProcessInstanceEntity>();
        var selectedDepartment = new DepartmentEntity().setId(23).setName("Bürgerbüro");
        var signatureDepartment = withSignatureDepartment
                ? new VDepartmentShadowedEntity().setId(23).setName("Bürgerbüro")
                : null;
        var owningDepartment = department();
        var expectedSendingDepartment = withSignatureDepartment ? selectedDepartment : owningDepartment;
        var handler = createHandler(savedTasks, Map.of(), new RecordingProcessTaskMailService(), communicationService,
                savedInstances, new TestProcessService(Optional.of(process())),
                new TestDepartmentService(owningDepartment, selectedDepartment));
        var instance = processInstance().setCaseNumber("INVITATION-42").setStatus(ProcessInstanceStatus.Failed);
        var task = processInstanceTask(null);
        var logger = new RecordingProcessNodeExecutionLogger();
        var message = new CommunicationMessage.Builder()
                .subject("Daten ergänzen")
                .body("Bitte ergänzen")
                .markdownBody("Bitte ergänzen")
                .signatureDepartment(signatureDepartment)
                .referenceId("stale-reference")
                .build();

        handler.handleResult(
                logger, null, new TestProcessNodeDefinition("Formularanforderung"),
                new AuthoredElementValues(),
                processNode("Formularanforderung"), instance, task, null,
                ProcessNodeExecutionResultTaskAssignedCustomer.withoutIdentity()
                        .setCommunicationRequest(ProcessNodeExecutionResultCommunicationRequest.toEmail(
                                "invitee@example.test",
                                message
                        ))
        );

        var messageCaptor = ArgumentCaptor.forClass(CommunicationMessage.class);
        verify(communicationService).sendMessageToEmail(eq("invitee@example.test"), messageCaptor.capture());
        assertEquals(instance.getCaseNumber(), messageCaptor.getValue().referenceId());
        assertSame(expectedSendingDepartment, messageCaptor.getValue().sendingDepartment());
        assertSame(signatureDepartment, messageCaptor.getValue().signatureDepartment());
        assertEquals("stale-reference", message.referenceId());
        assertNull(message.sendingDepartment());
        assertEquals(ProcessTaskStatus.AwaitingCustomer, task.getStatus());
        assertNull(task.getAssignedCustomerIdentityId());
        assertTrue(instance.getIdentities().isEmpty());
        assertEquals(sendResult, task.getNodeData().get("communicationResult"));
        var receipt = ExecutionSummaryMarkdown.map(task.getRuntimeData().get(ExecutionSummaryMarkdown.RUNTIME_KEY));
        assertInstanceOf(java.time.Instant.class, receipt.get(ExecutionSummaryMarkdown.SENT_AT));
        assertEquals(List.of(task), savedTasks);
        assertEquals(ProcessInstanceStatus.Running, instance.getStatus());
        assertEquals(List.of(instance), savedInstances);
        var event = logger.events.stream().filter(candidate -> candidate.title().equals("Nachricht versendet"))
                .findFirst().orElseThrow();
        assertTrue(event.historyRelevant());
        assertFalse(event.technical());
        assertTrue(event.auditable());
        assertEquals("invitee@example.test", event.details().get("recipientEmailAddress"));
        assertFalse(event.details().containsKey("recipientIdentity"));
        var messageDetails = (Map<?, ?>) event.details().get("message");
        assertEquals(instance.getCaseNumber(), messageDetails.get("referenceId"));
        assertEquals(Map.of("id", expectedSendingDepartment.getId(), "name", expectedSendingDepartment.getName()),
                messageDetails.get("sendingDepartment"));
        assertEquals(withSignatureDepartment ? Map.of("id", 23, "name", "Bürgerbüro") : null,
                messageDetails.get("signatureDepartment"));
        var assignmentEvent = logger.events.stream()
                .filter(candidate -> candidate.title().equals("Aufgabe per E-Mail zugewiesen"))
                .findFirst().orElseThrow();
        assertTrue(assignmentEvent.historyRelevant());
        assertTrue(assignmentEvent.technical());
        assertTrue(assignmentEvent.auditable());
    }

    @Test
    void handleResult_FailedDirectEmailDoesNotAssignCustomerTask() throws Exception {
        var communicationService = mock(CommunicationService.class);
        when(communicationService.sendMessageToEmail(eq("invitee@example.test"), any(CommunicationMessage.class)))
                .thenThrow(new CommunicationException("Versand fehlgeschlagen"));
        var savedTasks = new ArrayList<ProcessInstanceTaskEntity>();
        var savedInstances = new ArrayList<ProcessInstanceEntity>();
        var handler = createHandler(savedTasks, Map.of(), new RecordingProcessTaskMailService(), communicationService, savedInstances);
        var instance = processInstance().setStatus(ProcessInstanceStatus.Failed);
        var task = processInstanceTask(null);
        var logger = new RecordingProcessNodeExecutionLogger();

        var failure = assertThrows(ProcessNodeExecutionExceptionUnknown.class, () -> handler.handleResult(
                logger, null,
                new TestProcessNodeDefinition("Formularanforderung"), new AuthoredElementValues(), processNode("Formularanforderung"),
                instance, task, null,
                ProcessNodeExecutionResultTaskAssignedCustomer.withoutIdentity()
                        .setCommunicationRequest(ProcessNodeExecutionResultCommunicationRequest.toEmail(
                                "invitee@example.test",
                                new CommunicationMessage.Builder()
                                        .subject("Daten ergänzen")
                                        .body("Bitte ergänzen")
                                        .markdownBody("Bitte ergänzen")
                                        .build()
                        ))
        ));

        assertEquals(ProcessTaskStatus.Failed, task.getStatus());
        assertFalse(task.getRuntimeData().containsKey(ExecutionSummaryMarkdown.RUNTIME_KEY));
        assertNull(task.getAssignedCustomerIdentityId());
        assertEquals(List.of(task), savedTasks);
        assertEquals(ProcessInstanceStatus.Failed, instance.getStatus());
        // Callers report the exception to Sentry, only the process history may name the address.
        assertFalse(failure.getMessage().contains("invitee@example.test"));
        assertTrue(failure.getHistoryMessage().contains("invitee@example.test"));
        assertTrue(savedInstances.isEmpty());
        assertTrue(logger.events.isEmpty());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void customerAssignmentIsHistoryRelevantForAutomaticAndStaffHandoffs(boolean byStaff) throws Exception {
        var identity = identity("applicant");
        var task = processInstanceTask(null);
        var logger = new RecordingProcessNodeExecutionLogger();
        var handler = createHandler(new ArrayList<>(), Map.of(), new RecordingProcessTaskMailService());

        handler.handleResult(logger, byStaff ? user("staff", "Ada Beispiel") : null,
                new TestProcessNodeDefinition("Angaben anfordern"), new AuthoredElementValues(),
                processNode("Angaben anfordern"), processInstance(identity), task, null,
                ProcessNodeExecutionResultTaskAssignedCustomer.of(identity.identityId()));

        assertEquals(ProcessTaskStatus.AwaitingCustomer, task.getStatus());
        assertEquals(identity.identityId(), task.getAssignedCustomerIdentityId());
        assertEquals(1, logger.events.size());
        var event = logger.events.getFirst();
        assertTrue(event.historyRelevant());
        assertEquals(!byStaff, event.technical());
        assertTrue(event.auditable());
        assertEquals(byStaff ? "Aufgabe neu zugewiesen" : "Aufgabe „Angaben anfordern“ automatisch zugewiesen",
                event.title());
    }

    @Test
    void customerHandoffStoresTheNewAssignmentAndQueuesAnInvitationForItsKey() throws Exception {
        var recipient = identity("next");
        var instance = processInstance(identity("previous"), recipient);
        var deadline = java.time.Instant.parse("2026-12-10T12:00:00Z");
        var draftKey = ProcessNodeDefinition.CUSTOMER_TASK_VIEW_DATA_RUNTIME_KEY;
        var draft = Map.<String, Object>of(draftKey, "private draft");
        var task = waitingCustomerTask().setDeadline(deadline).setDeadlineKey("response").setRuntimeData(draft);
        var logger = new RecordingProcessNodeExecutionLogger();
        var communication = mock(CommunicationService.class);
        when(communication.sendMessage(eq(recipient), any(CommunicationMessage.class))).thenReturn(Map.of("sent", true));
        var attachments = mock(ProcessInstanceAttachmentService.class);
        var workRequests = mock(ProcessWorkRequestService.class);
        var handler = createHandler(new ArrayList<>(), new TestUserService(Map.of()), new RecordingProcessTaskMailService(), communication,
                new ArrayList<>(), new TestProcessService(Optional.of(process())), new TestDepartmentService(department()),
                mock(ProcessVersionRepository.class), attachments, workRequests);
        var assignment = handoffTo(recipient.identityId());
        assignment.setRuntimeData(draft);

        handler.handleResult(logger, null, new TestProcessNodeDefinition("Aufgabe anfordern"), new AuthoredElementValues(),
                processNode("Aufgabe anfordern"), instance, task, null, assignment);

        var pending = ArgumentCaptor.forClass(ProcessTaskHandoffInvitation.class);
        verify(attachments).hasAttachmentsOfTask(task.getId());
        verify(workRequests).enqueueHandoffInvitation(eq(instance.getId()), eq(task.getId()), pending.capture());
        verifyNoInteractions(communication);
        assertFalse("previous-access".equals(task.getAccessKey()));
        assertTrue(pending.getValue().matches(task));
        assertEquals("next", task.getAssignedCustomerIdentityId());
        assertEquals(ProcessTaskStatus.AwaitingCustomer, task.getStatus());
        assertEquals(deadline, task.getDeadline());
        assertEquals("response", task.getDeadlineKey());
        assertFalse(task.getRuntimeData().containsKey(draftKey));
        var handoff = logger.events.stream().filter(event -> event.title().equals("Aufgabe weitergegeben")).findFirst().orElseThrow();
        assertTrue(handoff.historyRelevant());
        assertTrue(handoff.auditable());
        assertEquals("previous", handoff.details().get("previousIdentityId"));
        assertEquals("next", handoff.details().get("assignedIdentityId"));
        assertFalse(handoff.details().containsValue(task.getAccessKey()));

        handler.deliverHandoffInvitation(logger, instance, task, pending.getValue());
        var sent = ArgumentCaptor.forClass(CommunicationMessage.class);
        verify(communication).sendMessage(eq(recipient), sent.capture());
        assertEquals("https://example.test/process/" + instance.getAccessKey() + "/tasks/" + task.getAccessKey(),
                sent.getValue().callToActions().getFirst().link());
        assertEquals("Aufgabe öffnen", sent.getValue().callToActions().getFirst().title());
        assertEquals(Map.of("sent", true), task.getNodeData().get("communicationResult"));

        applyCustomerAssignment(handler, instance, task, new ProcessNodeExecutionResultTaskUpdated()
                .setRuntimeData(Map.of(draftKey, "new draft")));
        assertEquals(ProcessTaskStatus.AwaitingCustomer, task.getStatus());
        assertEquals("new draft", task.getRuntimeData().get(draftKey));
        verifyNoMoreInteractions(attachments);
    }

    @Test
    void customerAutosaveKeepsAnOutstandingPaymentPending() throws Exception {
        var task = waitingCustomerTask().setStatus(ProcessTaskStatus.AwaitingPayment);
        var handler = createHandler(new ArrayList<>(), Map.of(), new RecordingProcessTaskMailService(), mock(CommunicationService.class));

        applyCustomerAssignment(handler, processInstance(), task, new ProcessNodeExecutionResultTaskUpdated());

        assertEquals(ProcessTaskStatus.AwaitingPayment, task.getStatus());
    }

    @Test
    void initialCustomerInvitationUsesTheExistingTaskKey() throws Exception {
        var recipient = identity("first");
        var instance = processInstance(recipient);
        var task = processInstanceTask(null).setAccessKey("initial-access");
        var communication = mock(CommunicationService.class);
        var handler = createHandler(new ArrayList<>(), Map.of(), new RecordingProcessTaskMailService(), communication);

        applyCustomerAssignment(handler, instance, task,
                ProcessNodeExecutionResultTaskAssignedCustomer.invite(
                        new ProcessNodeExecutionResultCommunicationRequest(recipient.identityId(), invitationMessage()), "Aufgabe öffnen"));

        var sent = ArgumentCaptor.forClass(CommunicationMessage.class);
        verify(communication).sendMessage(eq(recipient), sent.capture());
        assertEquals("https://example.test/process/" + instance.getAccessKey() + "/tasks/initial-access",
                sent.getValue().callToActions().getFirst().link());
        assertEquals("first", task.getAssignedCustomerIdentityId());
        assertEquals("initial-access", task.getAccessKey());
    }

    @Test
    void staffTriggeredInvitationRecordsWhoSentItAndHowTheAssignmentWasMade() throws Exception {
        var recipient = identity("first").withTitle("Antragstellende Person");
        var instance = processInstance(recipient);
        var task = processInstanceTask(null).setAccessKey("initial-access");
        var communication = mock(CommunicationService.class);
        var logger = new RecordingProcessNodeExecutionLogger();
        var staff = new UserEntity().setId("staff").setFullName("Ada Beispiel");
        var handler = createHandler(new ArrayList<>(), Map.of(), new RecordingProcessTaskMailService(), communication);

        handler.handleResult(logger, staff, new TestProcessNodeDefinition("Signatur anfordern"), new AuthoredElementValues(),
                processNode("Signatur anfordern"), instance, task, null,
                ProcessNodeExecutionResultTaskAssignedCustomer.invite(
                        new ProcessNodeExecutionResultCommunicationRequest(recipient.identityId(), invitationMessage()), "Aufgabe öffnen"));

        var assignment = logger.events.getLast();
        assertEquals("Aufgabe neu zugewiesen", assignment.title());
        assertEquals("„Ada Beispiel“ hat den Versand der Einladung ausgelöst. "
                + "Prosuna hat die Aufgabe der Identität „Antragstellende Person“ zugewiesen.", assignment.message());
        assertTrue(assignment.auditable());
        assertEquals("first", task.getAssignedCustomerIdentityId());
    }

    @Test
    void failedHandoffDeliveryCanRetryWithTheSameKeyAndPreserveSubmittedData() throws Exception {
        var recipient = identity("next");
        var instance = processInstance(recipient);
        var task = waitingCustomerTask().setNodeData(Map.of("result", "previous"));
        var communication = mock(CommunicationService.class);
        when(communication.sendMessage(eq(recipient), any(CommunicationMessage.class)))
                .thenThrow(new CommunicationException("Versand fehlgeschlagen"))
                .thenReturn(Map.of());
        var saved = new ArrayList<ProcessInstanceTaskEntity>();
        var workRequests = mock(ProcessWorkRequestService.class);
        var handler = createHandler(saved, new TestUserService(Map.of()), new RecordingProcessTaskMailService(), communication,
                new ArrayList<>(), new TestProcessService(Optional.of(process())), new TestDepartmentService(department()),
                mock(ProcessVersionRepository.class), mock(ProcessInstanceAttachmentService.class), workRequests);
        var invitation = handoffTo(recipient.identityId());
        invitation.setNodeData(Map.of("result", "new"));
        applyCustomerAssignment(handler, instance, task, invitation);
        var pending = ArgumentCaptor.forClass(ProcessTaskHandoffInvitation.class);
        verify(workRequests).enqueueHandoffInvitation(eq(instance.getId()), eq(task.getId()), pending.capture());
        var key = task.getAccessKey();
        var logger = new RecordingProcessNodeExecutionLogger();

        assertEquals(HandoffInvitationFailure.DeliveryFailed,
                handler.deliverHandoffInvitation(logger, instance, task, pending.getValue()));

        assertEquals(key, task.getAccessKey());
        assertEquals("next", task.getAssignedCustomerIdentityId());
        assertEquals(ProcessTaskStatus.AwaitingCustomer, task.getStatus());
        assertEquals(Map.of("result", "new"), task.getNodeData());
        assertTrue(logger.events.isEmpty());

        assertNull(handler.deliverHandoffInvitation(logger, instance, task, pending.getValue()));
        var sent = ArgumentCaptor.forClass(CommunicationMessage.class);
        verify(communication, times(2)).sendMessage(eq(recipient), sent.capture());
        assertEquals(sent.getAllValues().getFirst().callToActions(), sent.getValue().callToActions());
        assertEquals("new", task.getNodeData().get("result"));
    }

    @Test
    void reportsMissingInvitationRecipientOrSendingDepartmentBeforeDispatch() {
        var recipient = identity("next");
        var communication = mock(CommunicationService.class);
        var handler = createHandler(new ArrayList<>(), Map.of(), new RecordingProcessTaskMailService(), communication);
        var task = waitingCustomerTask().setAssignedCustomerIdentityId(recipient.identityId());
        var invitation = new ProcessTaskHandoffInvitation(recipient.identityId(), null, task.getAccessKey(), "Aufgabe öffnen",
                "communicationResult", "Einladung", "Text", "Text", List.of(), Instant.EPOCH, List.of(),
                null, -1, null, null);
        var logger = new RecordingProcessNodeExecutionLogger();

        assertEquals(HandoffInvitationFailure.RecipientMissing,
                handler.deliverHandoffInvitation(logger, processInstance(), task, invitation));
        assertEquals(HandoffInvitationFailure.SendingDepartmentMissing,
                handler.deliverHandoffInvitation(logger, processInstance(recipient), task, invitation));

        verifyNoInteractions(communication);
        assertTrue(logger.events.isEmpty());
    }

    @Test
    void reportsMissingConfiguredSignatureDepartmentBeforeDispatch() {
        var recipient = identity("next");
        var communication = mock(CommunicationService.class);
        var handler = createHandler(new ArrayList<>(), Map.of(), new RecordingProcessTaskMailService(), communication);
        var submittedData = Map.<String, Object>of("result", "signed");
        var task = waitingCustomerTask().setAssignedCustomerIdentityId(recipient.identityId()).setNodeData(submittedData);
        var invitation = new ProcessTaskHandoffInvitation(recipient.identityId(), null, task.getAccessKey(), "Aufgabe öffnen",
                "communicationResult", "Einladung", "Text", "Text", List.of(), Instant.EPOCH, List.of(),
                null, 23, 23, null);

        assertEquals(HandoffInvitationFailure.SignatureDepartmentMissing, handler.deliverHandoffInvitation(
                new RecordingProcessNodeExecutionLogger(), processInstance(recipient), task, invitation));
        assertEquals(submittedData, task.getNodeData());
        assertEquals(recipient.identityId(), task.getAssignedCustomerIdentityId());
        verifyNoInteractions(communication);
    }

    @Test
    void rejectsHandoffOfATaskWithItsOwnAttachmentsBeforeDispatch() {
        var task = waitingCustomerTask();
        var communication = mock(CommunicationService.class);
        var attachments = mock(ProcessInstanceAttachmentService.class);
        when(attachments.hasAttachmentsOfTask(task.getId())).thenReturn(true);
        var saved = new ArrayList<ProcessInstanceTaskEntity>();
        var handler = createHandler(saved, Map.of(), new RecordingProcessTaskMailService(), communication,
                new ArrayList<>(), new TestProcessService(Optional.of(process())), new TestDepartmentService(department()),
                mock(ProcessVersionRepository.class), attachments);

        assertThrows(ProcessNodeExecutionExceptionInvalidAssignment.class,
                () -> applyCustomerAssignment(handler, processInstance(identity("next")), task, handoffTo("next")));

        verifyNoInteractions(communication);
        assertTrue(saved.isEmpty());
        assertEquals("previous-access", task.getAccessKey());
        assertEquals("previous", task.getAssignedCustomerIdentityId());
    }

    @Test
    void rejectsReplacingTheActiveRecipientWithoutAValidHandoffBeforeDispatch() {
        var previous = identity("previous");
        var next = identity("next");
        var instance = processInstance(previous, next);
        var task = waitingCustomerTask();
        var communication = mock(CommunicationService.class);
        var handler = createHandler(new ArrayList<>(), Map.of(), new RecordingProcessTaskMailService(), communication);
        var wrongRecipient = handoffTo("next");
        wrongRecipient.setCommunicationRequest(new ProcessNodeExecutionResultCommunicationRequest("previous", invitationMessage()));

        for (var invalid : List.of(
                ProcessNodeExecutionResultTaskAssignedCustomer.invite(
                        new ProcessNodeExecutionResultCommunicationRequest("next", invitationMessage()), "Aufgabe öffnen"),
                handoffTo("previous"),
                handoffTo("missing"),
                wrongRecipient
        )) {
            assertThrows(ProcessNodeExecutionExceptionInvalidAssignment.class, () -> applyCustomerAssignment(handler, instance, task, invalid));
        }
        var premature = handoffTo("next");
        assertThrows(ProcessNodeExecutionExceptionInvalidAssignment.class,
                () -> applyCustomerAssignment(handler, instance, processInstanceTask(null), premature));
        verifyNoInteractions(communication);
        assertEquals("previous-access", task.getAccessKey());
        assertEquals("previous", task.getAssignedCustomerIdentityId());
    }

    private static ProcessInstanceTaskEntity waitingCustomerTask() {
        return processInstanceTask(null).setId(9L).setAccessKey("previous-access").setAssignedCustomerIdentityId("previous")
                .setStatus(ProcessTaskStatus.AwaitingCustomer);
    }

    private static CommunicationMessage invitationMessage() {
        return new CommunicationMessage.Builder().subject("Aufgabe bearbeiten").body("Bitte prüfen").markdownBody("Bitte prüfen").build();
    }

    private static ProcessNodeExecutionResultTaskAssignedCustomer handoffTo(String recipientId) {
        return ProcessNodeExecutionResultTaskAssignedCustomer.handOffTo(
                new ProcessNodeExecutionResultCommunicationRequest(recipientId, invitationMessage()), "Aufgabe öffnen",
                new ProcessNodeCustomerReceipt("Prüfung erfasst", "Ihre Prüfung wurde gespeichert."));
    }

    private static void applyCustomerAssignment(ProcessNodeExecutionResultHandler handler, ProcessInstanceEntity instance,
                                                ProcessInstanceTaskEntity task, ProcessNodeExecutionResult result) throws ProcessNodeExecutionException {
        handler.handleResult(new RecordingProcessNodeExecutionLogger(), null,
                new TestProcessNodeDefinition("Aufgabe anfordern"), new AuthoredElementValues(),
                processNode("Aufgabe anfordern"), instance, task, null, result);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"missing"})
    void invalidCustomerAssignmentDoesNotCreateHistoryEvents(String recipientIdentityId) {
        var task = processInstanceTask(null);
        var logger = new RecordingProcessNodeExecutionLogger();
        var handler = createHandler(new ArrayList<>(), Map.of(), new RecordingProcessTaskMailService());
        var result = recipientIdentityId == null
                ? ProcessNodeExecutionResultTaskAssignedCustomer.withoutIdentity()
                : ProcessNodeExecutionResultTaskAssignedCustomer.of(recipientIdentityId);

        assertThrows(ProcessNodeExecutionExceptionInvalidAssignment.class, () -> handler.handleResult(
                logger, null, new TestProcessNodeDefinition("Angaben anfordern"), new AuthoredElementValues(),
                processNode("Angaben anfordern"), processInstance(), task, null, result));

        assertEquals(ProcessTaskStatus.Running, task.getStatus());
        assertNull(task.getAssignedCustomerIdentityId());
        assertTrue(logger.events.isEmpty());
    }

    @Test
    void handleResult_NoopRestoresFailedInstance() throws Exception {
        var savedInstances = new ArrayList<ProcessInstanceEntity>();
        var savedTasks = new ArrayList<ProcessInstanceTaskEntity>();
        var handler = createHandler(savedTasks, Map.of(), new RecordingProcessTaskMailService(), null, savedInstances);
        var instance = processInstance().setStatus(ProcessInstanceStatus.Failed);
        var task = processInstanceTask(null);

        handler.handleResult(
                new RecordingProcessNodeExecutionLogger(), null,
                new TestProcessNodeDefinition("Zahlung"), new AuthoredElementValues(), processNode("Zahlung"),
                instance, task, null, new ProcessNodeExecutionResultNoop()
        );

        assertEquals(ProcessInstanceStatus.Running, instance.getStatus());
        assertEquals(List.of(instance), savedInstances);
        assertTrue(savedTasks.isEmpty());
        assertEquals(ProcessTaskStatus.Running, task.getStatus());
    }

    @ParameterizedTest
    @EnumSource(value = ProcessInstanceStatus.class, names = {"Completed", "Aborted", "Locked"})
    void handleResult_IgnoresLateCustomerAssignment(ProcessInstanceStatus status) throws Exception {
        var communicationService = mock(CommunicationService.class);
        var savedInstances = new ArrayList<ProcessInstanceEntity>();
        var savedTasks = new ArrayList<ProcessInstanceTaskEntity>();
        var handler = createHandler(savedTasks, Map.of(), new RecordingProcessTaskMailService(), communicationService, savedInstances);
        var instance = processInstance().setStatus(status);
        var task = processInstanceTask(null);

        handler.handleResult(
                new RecordingProcessNodeExecutionLogger(), null,
                new TestProcessNodeDefinition("Formularanforderung"), new AuthoredElementValues(), processNode("Formularanforderung"),
                instance, task, null,
                ProcessNodeExecutionResultTaskAssignedCustomer.withoutIdentity()
                        .setCommunicationRequest(ProcessNodeExecutionResultCommunicationRequest.toEmail(
                                "invitee@example.test",
                                new CommunicationMessage.Builder()
                                        .subject("Daten ergänzen")
                                        .body("Bitte ergänzen")
                                        .markdownBody("Bitte ergänzen")
                                        .build()
                        ))
        );

        assertEquals(status, instance.getStatus());
        assertEquals(ProcessTaskStatus.Running, task.getStatus());
        assertTrue(savedInstances.isEmpty());
        assertTrue(savedTasks.isEmpty());
        verifyNoInteractions(communicationService);
    }

    @Test
    void handleResultWithAdditionalIdentities_PersistsIdentityOnInstanceCompletion() throws Exception {
        var savedTasks = new ArrayList<ProcessInstanceTaskEntity>();
        var savedInstances = new ArrayList<ProcessInstanceEntity>();
        var handler = createHandler(
                savedTasks,
                Map.of(),
                new RecordingProcessTaskMailService(),
                null,
                savedInstances
        );
        var processInstance = processInstance();
        var task = processInstanceTask(null).setStatus(ProcessTaskStatus.InProgress);
        var newIdentity = identity("representative");

        handler.handleResultWithAdditionalIdentities(
                new RecordingProcessNodeExecutionLogger(),
                null,
                new TestProcessNodeDefinition("Complete process"),
                new AuthoredElementValues(),
                processNode("Complete process"),
                processInstance,
                task,
                null,
                new ProcessNodeExecutionResultInstanceCompleted(),
                Map.of(newIdentity.identityId(), newIdentity)
        );

        assertEquals(newIdentity, processInstance.getIdentities().get(newIdentity.identityId()));
        assertEquals(ProcessInstanceStatus.Completed, processInstance.getStatus());
        assertEquals(ProcessTaskStatus.Completed, task.getStatus());
        assertEquals(processInstance, savedInstances.getLast());
        assertEquals(List.of(task), savedTasks);
    }

    @Test
    void handleResult_UsesRetentionFromTerminatingNodeVersion() throws Exception {
        var savedTasks = new ArrayList<ProcessInstanceTaskEntity>();
        var savedInstances = new ArrayList<ProcessInstanceEntity>();
        var versions = mock(ProcessVersionRepository.class);
        when(versions.findById(ProcessVersionEntityId.of(7, 2))).thenReturn(Optional.of(new ProcessVersionEntity()
                .setProcessId(7).setProcessVersion(2)
                .setRetentionTimeValue(1).setRetentionTimeUnit(ProcessRetentionTimeUnit.Weeks)));
        var handler = createCompletionHandler(savedTasks, savedInstances, versions);
        var instance = processInstance();
        var logger = new RecordingProcessNodeExecutionLogger();

        handler.handleResult(logger, null,
                new TestProcessNodeDefinition("Complete process"),
                new AuthoredElementValues(),
                processNode("Abschluss nach der Entscheidung").setProcessVersion(2), instance,
                processInstanceTask(null), null, new ProcessNodeExecutionResultInstanceCompleted());

        assertEquals(ProcessInstanceStatus.Completed, instance.getStatus());
        assertTrue(instance.getKeepUntil().isAfter(Instant.now().plusSeconds(6 * 24 * 60 * 60)));
        verify(versions).findById(ProcessVersionEntityId.of(7, 2));
        assertEquals(List.of(new RecordedLogEvent(ProcessNodeExecutionLogLevel.Info, true, true, false,
                "Vorgang abgeschlossen",
                "Der Vorgang wurde abgeschlossen. Abschließendes Prozesselement: „Abschluss nach der Entscheidung“.",
                Map.of())), logger.events);
    }

    @Test
    void handleResult_MissingTerminatingNodeVersionExplainsWhyCompletionFailed() {
        var savedTasks = new ArrayList<ProcessInstanceTaskEntity>();
        var savedInstances = new ArrayList<ProcessInstanceEntity>();
        var versions = mock(ProcessVersionRepository.class);
        when(versions.findById(ProcessVersionEntityId.of(7, 2))).thenReturn(Optional.empty());
        var handler = createCompletionHandler(savedTasks, savedInstances, versions);
        var instance = processInstance();
        var task = processInstanceTask(null);
        var logger = new RecordingProcessNodeExecutionLogger();

        var error = assertThrows(ProcessNodeExecutionExceptionBrokenImplementation.class, () -> handler.handleResult(
                logger, null, new TestProcessNodeDefinition("Complete process"), new AuthoredElementValues(),
                processNode("Complete process").setProcessVersion(2), instance, task, null,
                new ProcessNodeExecutionResultInstanceCompleted()));

        assertEquals("Der Vorgang konnte nicht abgeschlossen werden, weil die Prozessversion 2 des abschließenden Prozesselements nicht gefunden wurde.",
                error.getMessage());
        assertEquals(ProcessInstanceStatus.Running, instance.getStatus());
        assertEquals(ProcessTaskStatus.Running, task.getStatus());
        assertNull(instance.getFinished());
        assertNull(instance.getKeepUntil());
        assertNull(task.getFinished());
        assertTrue(savedTasks.isEmpty());
        assertTrue(savedInstances.isEmpty());
        assertTrue(logger.events.isEmpty());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void handleResult_IncompleteVersionRetentionExplainsWhichSettingsToCheck(boolean missingUnit) {
        var savedTasks = new ArrayList<ProcessInstanceTaskEntity>();
        var savedInstances = new ArrayList<ProcessInstanceEntity>();
        var versions = mock(ProcessVersionRepository.class);
        when(versions.findById(ProcessVersionEntityId.of(7, 2))).thenReturn(Optional.of(new ProcessVersionEntity()
                .setProcessId(7).setProcessVersion(2)
                .setRetentionTimeValue(missingUnit ? 1 : null)
                .setRetentionTimeUnit(missingUnit ? null : ProcessRetentionTimeUnit.Days)));
        var handler = createCompletionHandler(savedTasks, savedInstances, versions);
        var instance = processInstance();
        var task = processInstanceTask(null);
        var logger = new RecordingProcessNodeExecutionLogger();

        var error = assertThrows(ProcessNodeExecutionExceptionBrokenImplementation.class, () -> handler.handleResult(
                logger, null, new TestProcessNodeDefinition("Complete process"), new AuthoredElementValues(),
                processNode("Complete process").setProcessVersion(2), instance, task, null,
                new ProcessNodeExecutionResultInstanceCompleted()));

        assertEquals("Die Aufbewahrungsfrist der Prozessversion 2 ist unvollständig. Prüfen Sie die Fristeinstellungen dieser Prozessversion.",
                error.getMessage());
        assertEquals(ProcessInstanceStatus.Running, instance.getStatus());
        assertEquals(ProcessTaskStatus.Running, task.getStatus());
        assertNull(instance.getFinished());
        assertNull(instance.getKeepUntil());
        assertNull(task.getFinished());
        assertTrue(savedTasks.isEmpty());
        assertTrue(savedInstances.isEmpty());
        assertTrue(logger.events.isEmpty());
    }

    @Test
    void handleResult_DeletesTheRemovedUploadsOfTheCompletedTask() throws Exception {
        var versions = mock(ProcessVersionRepository.class);
        when(versions.findById(any())).thenReturn(Optional.of(new ProcessVersionEntity().setProcessId(7).setProcessVersion(1)));
        var attachmentService = mock(ProcessInstanceAttachmentService.class);
        var handler = createCompletionHandler(new ArrayList<>(), new ArrayList<>(), versions, attachmentService);
        var task = processInstanceTask(null);
        var user = new UserEntity().setId("staff-user");

        handler.handleResult(new RecordingProcessNodeExecutionLogger(), user,
                new TestProcessNodeDefinition("Complete process"), new AuthoredElementValues(), processNode("Complete process"),
                processInstance(), task, null, new ProcessNodeExecutionResultInstanceCompleted());

        verify(attachmentService).deleteRemovedUploadsOfTask(task, "staff-user");
    }

    @Test
    void handleResult_PrefersExplicitRetentionDateAndAllowsUnconfiguredDraft() throws Exception {
        var versions = mock(ProcessVersionRepository.class);
        when(versions.findById(ProcessVersionEntityId.of(7, 1))).thenReturn(Optional.of(new ProcessVersionEntity()
                .setProcessId(7).setProcessVersion(1)));
        var handler = createCompletionHandler(new ArrayList<>(), new ArrayList<>(), versions);
        var explicitDate = Instant.parse("2028-06-01T00:00:00Z");
        var instanceWithOverride = processInstance();

        handler.handleResult(new RecordingProcessNodeExecutionLogger(), null,
                new TestProcessNodeDefinition("Complete process"), new AuthoredElementValues(), processNode("Complete process"),
                instanceWithOverride, processInstanceTask(null), null,
                new ProcessNodeExecutionResultInstanceCompleted().setRetentionDate(explicitDate));
        assertEquals(explicitDate, instanceWithOverride.getKeepUntil());
        verifyNoInteractions(versions);

        var draftInstance = processInstance();
        handler.handleResult(new RecordingProcessNodeExecutionLogger(), null,
                new TestProcessNodeDefinition("Complete process"), new AuthoredElementValues(), processNode("Complete process"),
                draftInstance, processInstanceTask(null), null, new ProcessNodeExecutionResultInstanceCompleted());
        assertEquals(ProcessInstanceStatus.Completed, draftInstance.getStatus());
        assertNull(draftInstance.getKeepUntil());
    }

    @Test
    void handleResultWithAdditionalIdentities_StoresTheIdentityWhileTheTaskStaysOpen() throws Exception {
        var savedInstances = new ArrayList<ProcessInstanceEntity>();
        var handler = createHandler(new ArrayList<>(), Map.of(), new RecordingProcessTaskMailService(), null, savedInstances);
        var processInstance = processInstance();
        var task = processInstanceTask(null).setStatus(ProcessTaskStatus.AwaitingPayment);
        var newIdentity = identity("representative");

        applyCustomerAction(handler, processInstance, task, new ProcessNodeExecutionResultTaskUpdated(), newIdentity);

        assertEquals(newIdentity, processInstance.getIdentities().get("representative"));
        assertEquals(List.of(processInstance), savedInstances);
        assertEquals("representative", task.getAssignedCustomerIdentityId());
        assertEquals(ProcessTaskStatus.AwaitingPayment, task.getStatus());

        // The identity belongs to the participant who gave it first; nobody may replace it with a later action.
        var other = identity("representative").withTitle("Andere Person");
        assertThrows(ProcessNodeExecutionException.class, () -> applyCustomerAction(
                handler, processInstance, task, new ProcessNodeExecutionResultTaskUpdated(), other));
        assertEquals(newIdentity, processInstance.getIdentities().get("representative"));
    }

    @Test
    void handoffBetweenNewRecipientsStoresTheFirstIdentityAndInvitesTheNextPersonByEmail() throws Exception {
        var instance = processInstance();
        var task = waitingCustomerTask().setAssignedCustomerIdentityId(null);
        var logger = new RecordingProcessNodeExecutionLogger();
        var communication = mock(CommunicationService.class);
        when(communication.sendMessageToEmail(eq("next@example.test"), any(CommunicationMessage.class))).thenReturn(Map.of("sent", true));
        var workRequests = mock(ProcessWorkRequestService.class);
        var handler = createHandler(new ArrayList<>(), new TestUserService(Map.of()), new RecordingProcessTaskMailService(), communication,
                new ArrayList<>(), new TestProcessService(Optional.of(process())), new TestDepartmentService(department()),
                mock(ProcessVersionRepository.class), mock(ProcessInstanceAttachmentService.class), workRequests);
        var signer = identity("first_signer");

        handler.handleResultWithAdditionalIdentities(logger, null, new TestProcessNodeDefinition("Signatur anfordern"),
                new AuthoredElementValues(), processNode("Signatur anfordern"), instance, task, null,
                ProcessNodeExecutionResultTaskAssignedCustomer.handOffTo(
                        ProcessNodeExecutionResultCommunicationRequest.toEmail("next@example.test", invitationMessage()), "Aufgabe öffnen",
                        new ProcessNodeCustomerReceipt("Prüfung erfasst", "Ihre Prüfung wurde gespeichert.")),
                Map.of(signer.identityId(), signer));

        assertEquals(signer, instance.getIdentities().get("first_signer"));
        // The next person has no identity yet, so the task must not stay with the previous one.
        assertNull(task.getAssignedCustomerIdentityId());
        assertEquals(ProcessTaskStatus.AwaitingCustomer, task.getStatus());
        assertFalse("previous-access".equals(task.getAccessKey()));
        var pending = ArgumentCaptor.forClass(ProcessTaskHandoffInvitation.class);
        verify(workRequests).enqueueHandoffInvitation(eq(instance.getId()), eq(task.getId()), pending.capture());
        assertTrue(pending.getValue().matches(task));
        assertFalse(pending.getValue().matches(waitingCustomerTask().setAccessKey(task.getAccessKey())));
        var handoff = logger.events.stream().filter(event -> event.title().equals("Aufgabe weitergegeben")).findFirst().orElseThrow();
        assertEquals("Die Aufgabe wurde an die E-Mail-Adresse „next@example.test“ weitergegeben.", handoff.message());
        assertEquals("first_signer", handoff.details().get("previousIdentityId"));

        assertNull(handler.deliverHandoffInvitation(logger, instance, task, pending.getValue()));
        var sent = ArgumentCaptor.forClass(CommunicationMessage.class);
        verify(communication).sendMessageToEmail(eq("next@example.test"), sent.capture());
        verify(communication, never()).sendMessage(any(), any());
        assertEquals("https://example.test/process/" + instance.getAccessKey() + "/tasks/" + task.getAccessKey(),
                sent.getValue().callToActions().getFirst().link());
        assertEquals(Map.of("sent", true), task.getNodeData().get("communicationResult"));
    }

    private static void applyCustomerAction(ProcessNodeExecutionResultHandler handler, ProcessInstanceEntity instance,
                                            ProcessInstanceTaskEntity task, ProcessNodeExecutionResult result,
                                            IdentityData newIdentity) throws ProcessNodeExecutionException {
        handler.handleResultWithAdditionalIdentities(new RecordingProcessNodeExecutionLogger(), null,
                new TestProcessNodeDefinition("Zahlung anfordern"), new AuthoredElementValues(), processNode("Zahlung anfordern"),
                instance, task, null, result, Map.of(newIdentity.identityId(), newIdentity));
    }

    @ParameterizedTest
    @CsvSource({"' Antragstellende ', Antragstellende", ", applicant", "'', applicant", "'   ', applicant"})
    void handleResult_DispatchesCommunicationAndMapsProviderResultBeforeOutputs(String title, String expected) throws Exception {
        var communicationService = mock(CommunicationService.class);
        var identity = providerIdentity("applicant").withTitle(title);
        var originalUser = user("stale-user", "Stale User");
        var originalDepartment = new DepartmentEntity().setId(99).setName("Stale Department");
        var message = new CommunicationMessage.Builder()
                .subject("Subject")
                .body("Body")
                .markdownBody("Body")
                .callToActions(List.of(new CommunicationMessageCallToAction("Open", "https://example.test/task")))
                .timestamp(Instant.parse("2026-01-01T12:00:00Z"))
                .attachments(List.of(mock(CommunicationMessageAttachment.class)))
                .sendingUser(originalUser)
                .sendingDepartment(originalDepartment)
                .signatureDepartment(new VDepartmentShadowedEntity()
                        .setId(23)
                        .setName("Bürgerbüro")
                        .setDefaultMailSignature("Viele Grüße"))
                .referenceId("reference-1")
                .build();
        var sendResult = Map.<String, Object>of(
                "submissionId", "submission-1",
                "status", "SUBMITTED"
        );
        when(communicationService.sendMessage(same(identity), any(CommunicationMessage.class))).thenReturn(sendResult);

        var savedTasks = new ArrayList<ProcessInstanceTaskEntity>();
        var selectedDepartment = new DepartmentEntity().setId(23).setName("Bürgerbüro");
        var handler = createHandler(
                savedTasks,
                Map.of(),
                new RecordingProcessTaskMailService(),
                communicationService,
                new ArrayList<>(),
                new TestProcessService(Optional.of(process())),
                new TestDepartmentService(department(), selectedDepartment)
        );
        var task = processInstanceTask(null);
        var logger = new RecordingProcessNodeExecutionLogger();
        var processInstance = processInstance(identity);

        handler.handleResult(
                logger,
                null,
                new TestProcessNodeDefinition("Fallback task", List.of(
                        new ProcessNodeOutput("sendResult", "Send result", "Provider result", "Record<string, unknown>")
                )),
                new AuthoredElementValues(),
                processNode("Nachricht", Map.of("sendResult", "delivery")),
                processInstance,
                task,
                null,
                new ProcessNodeExecutionResultTaskUpdated()
                        .setNodeData(Map.of("existing", true))
                        .setProcessData(Map.of())
                        .setCommunicationRequest(new ProcessNodeExecutionResultCommunicationRequest(
                                identity.identityId(),
                                message,
                                "sendResult"
                        ))
        );

        var messageCaptor = ArgumentCaptor.forClass(CommunicationMessage.class);
        verify(communicationService).sendMessage(same(identity), messageCaptor.capture());
        var sentMessage = messageCaptor.getValue();
        assertEquals(message.subject(), sentMessage.subject());
        assertEquals(message.body(), sentMessage.body());
        assertEquals(message.markdownBody(), sentMessage.markdownBody());
        assertEquals(message.callToActions(), sentMessage.callToActions());
        assertEquals(message.timestamp(), sentMessage.timestamp());
        assertEquals(message.attachments(), sentMessage.attachments());
        assertEquals(processInstance.getCaseNumber(), sentMessage.referenceId());
        assertNull(sentMessage.sendingUser());
        assertSame(selectedDepartment, sentMessage.sendingDepartment());
        assertEquals(23, sentMessage.signatureDepartment().getId());
        assertSame(message.signatureDepartment(), sentMessage.signatureDepartment());
        assertSame(originalUser, message.sendingUser());
        assertSame(originalDepartment, message.sendingDepartment());
        assertEquals("reference-1", message.referenceId());
        assertEquals("stale-user", originalUser.getId());
        assertEquals(99, originalDepartment.getId());
        assertEquals("Stale Department", originalDepartment.getName());
        assertEquals(sendResult, task.getNodeData().get("sendResult"));
        assertEquals(Map.of("delivery", sendResult), task.getProcessData());
        assertEquals(ProcessTaskStatus.Running, task.getStatus());
        assertEquals(1, savedTasks.size());

        var event = logger.events.stream()
                .filter(candidate -> candidate.title().equals("Nachricht versendet"))
                .findFirst()
                .orElseThrow();
        assertEquals(ProcessNodeExecutionLogLevel.Info, event.level());
        assertFalse(event.technical());
        assertEquals(true, event.auditable());
        assertTrue(event.historyRelevant());
        assertEquals(
                "Die Nachricht mit dem Betreff „Subject“ wurde an die Identität „" + expected + "“ versendet.",
                event.message()
        );

        assertEquals(Map.of(
                "id", processInstance.getId(),
                "caseNumber", processInstance.getCaseNumber(),
                "processId", processInstance.getProcessId(),
                "initialProcessVersion", processInstance.getInitialProcessVersion()
        ), event.details().get("processInstance"));

        @SuppressWarnings("unchecked")
        var identityDetails = (Map<String, Object>) event.details().get("recipientIdentity");
        assertEquals(identity.identityId(), identityDetails.get("identityId"));
        assertEquals(identity.type(), identityDetails.get("type"));
        assertEquals(identity.providerKey(), identityDetails.get("providerKey"));
        assertEquals(identity.metadataIdentifier(), identityDetails.get("metadataIdentifier"));
        assertEquals(identity.emailAddress(), identityDetails.get("emailAddress"));
        assertEquals(identity.communicationProviderBindingId(), identityDetails.get("communicationProviderBindingId"));
        assertFalse(identityDetails.containsKey("sessionId"));
        assertFalse(identityDetails.containsKey("attributes"));
        assertFalse(identityDetails.containsKey("communicationProviderData"));

        @SuppressWarnings("unchecked")
        var messageDetails = (Map<String, Object>) event.details().get("message");
        assertEquals("Subject", messageDetails.get("subject"));
        assertEquals("Body", messageDetails.get("body"));
        assertEquals("Body", messageDetails.get("markdownBody"));
        assertEquals(processInstance.getCaseNumber(), messageDetails.get("referenceId"));
        assertNull(messageDetails.get("sendingUser"));
        assertEquals(
                Map.of("id", 23, "name", "Bürgerbüro"),
                messageDetails.get("sendingDepartment")
        );
        assertEquals(
                Map.of("id", 23, "name", "Bürgerbüro"),
                messageDetails.get("signatureDepartment")
        );
        assertEquals(sendResult, event.details().get("sendResult"));
    }

    /** Without staff, nobody would run the call after the commit, and the task would stay in execution. */
    @Test
    void handleResult_RejectsAnExternalCallThatNobodyTriggered() {
        var savedTasks = new ArrayList<ProcessInstanceTaskEntity>();
        var handler = createHandler(savedTasks, Map.of(), new RecordingProcessTaskMailService());
        var task = processInstanceTask(null);

        var error = assertThrows(ProcessNodeExecutionExceptionBrokenImplementation.class, () -> handler.handleResult(
                new RecordingProcessNodeExecutionLogger(), null, new TestProcessNodeDefinition("Payment"), new AuthoredElementValues(),
                processNode("Payment"), processInstance(), task, null,
                new ProcessNodeExecutionResultExternalCall(context -> null)));

        assertTrue(error.getMessage().contains("nur nach einer Aktion von Mitarbeitenden"), error.getMessage());
        assertEquals(ProcessTaskStatus.Running, task.getStatus());
        assertTrue(savedTasks.isEmpty());
    }

    @Test
    void handleResult_AppliesPaymentRequestedOnlyAfterCommunicationSucceeds() throws Exception {
        var communicationService = mock(CommunicationService.class);
        var identity = identity("applicant");
        var message = new CommunicationMessage.Builder()
                .subject("Payment")
                .body("Please pay")
                .markdownBody("Please pay")
                .build();
        when(communicationService.sendMessage(same(identity), any(CommunicationMessage.class))).thenReturn(Map.of());
        when(communicationService.describeDeliveryChannel(identity)).thenReturn("Servicekonto");
        var triggeringUser = user("user-1", "Trigger User");

        var savedTasks = new ArrayList<ProcessInstanceTaskEntity>();
        var handler = createHandler(
                savedTasks,
                Map.of(),
                new RecordingProcessTaskMailService(),
                communicationService
        );
        var task = processInstanceTask(null);
        var logger = new RecordingProcessNodeExecutionLogger();

        handler.handleResult(
                logger,
                triggeringUser,
                new TestProcessNodeDefinition("Payment"),
                new AuthoredElementValues(),
                processNode("Payment"),
                processInstance(identity),
                task,
                null,
                new ProcessNodeExecutionResultPaymentRequested("transaction-1", "Provider")
                        .setRuntimeData(Map.of("transactionKey", "transaction-1", PaymentTaskRuntimeDataKeys.PAYMENT_REQUEST_ID, "request-1"))
                        .setCommunicationRequest(new ProcessNodeExecutionResultCommunicationRequest(
                                identity.identityId(),
                                message,
                                null
                        ))
        );

        var messageCaptor = ArgumentCaptor.forClass(CommunicationMessage.class);
        verify(communicationService).sendMessage(same(identity), messageCaptor.capture());
        assertSame(triggeringUser, messageCaptor.getValue().sendingUser());
        assertEquals(17, messageCaptor.getValue().sendingDepartment().getId());
        assertNull(messageCaptor.getValue().signatureDepartment());
        assertEquals("CASE-42", messageCaptor.getValue().referenceId());
        assertNull(message.referenceId());
        assertEquals(ProcessTaskStatus.AwaitingPayment, task.getStatus());
        assertEquals("transaction-1", task.getRuntimeData().get("transactionKey"));
        var receipt = ExecutionSummaryMarkdown.map(task.getRuntimeData().get(ExecutionSummaryMarkdown.RUNTIME_KEY));
        assertInstanceOf(java.time.Instant.class, receipt.get(ExecutionSummaryMarkdown.SENT_AT));
        assertEquals("Servicekonto", receipt.get(ExecutionSummaryMarkdown.DELIVERY_CHANNEL));
        assertEquals(1, savedTasks.size());
        assertEquals(1, logger.events.stream()
                .filter(event -> event.title().equals("Nachricht versendet"))
                .count());

        var communicationEvent = logger.events.stream()
                .filter(event -> event.title().equals("Nachricht versendet"))
                .findFirst()
                .orElseThrow();
        @SuppressWarnings("unchecked")
        var messageDetails = (Map<String, Object>) communicationEvent.details().get("message");
        assertEquals("CASE-42", messageDetails.get("referenceId"));
        assertNull(messageDetails.get("signatureDepartment"));
        assertEquals(Map.of("id", "user-1", "name", "Trigger User"), messageDetails.get("sendingUser"));
        assertEquals(
                Map.of("id", 17, "name", "Fachbereich Leistungen"),
                messageDetails.get("sendingDepartment")
        );
        var waitingEvents = logger.events.stream()
                .filter(event -> event.title().equals("Zahlung angefordert"))
                .toList();
        assertEquals(1, waitingEvents.size());
        var waitingEvent = waitingEvents.getFirst();
        assertEquals(ProcessNodeExecutionLogLevel.Info, waitingEvent.level());
        assertFalse(waitingEvent.technical());
        assertTrue(waitingEvent.auditable());
        assertTrue(waitingEvent.historyRelevant());
        assertEquals("Die Zahlung mit der Request-ID „request-1“ wurde beim Zahlungsanbieter „Provider“ bereitgestellt. Die Aufgabe wartet auf die Zahlungsbestätigung.",
                waitingEvent.message());
        assertEquals(Map.of("transactionKey", "transaction-1"), waitingEvent.details());
        assertTrue(logger.events.indexOf(communicationEvent) < logger.events.indexOf(waitingEvent));
    }

    @Test
    void handleResult_RecordsPaymentWaitInHistoryWithoutClaimingANotificationWasSent() throws Exception {
        var savedTasks = new ArrayList<ProcessInstanceTaskEntity>();
        var handler = createHandler(savedTasks, Map.of(), new RecordingProcessTaskMailService());
        var task = processInstanceTask(null);
        var logger = new RecordingProcessNodeExecutionLogger();

        handler.handleResult(logger, null, new TestProcessNodeDefinition("Formular"), new AuthoredElementValues(),
                processNode("Formular"), processInstance(), task, null,
                new ProcessNodeExecutionResultPaymentRequested("transaction-1", "Provider 50 %")
                        .setRuntimeData(Map.of(PaymentTaskRuntimeDataKeys.PAYMENT_REQUEST_ID, "request-1")));

        assertEquals(ProcessTaskStatus.AwaitingPayment, task.getStatus());
        var waitingEvent = logger.events.stream()
                .filter(event -> event.title().equals("Zahlung angefordert"))
                .findFirst().orElseThrow();
        assertEquals("Die Zahlung mit der Request-ID „request-1“ wurde beim Zahlungsanbieter „Provider 50 %“ bereitgestellt. Die Aufgabe wartet auf die Zahlungsbestätigung.",
                waitingEvent.message());
        assertTrue(waitingEvent.historyRelevant());
        assertFalse(waitingEvent.technical());
        assertTrue(waitingEvent.auditable());
        assertTrue(logger.events.stream().noneMatch(event -> event.title().equals("Nachricht versendet")));
    }

    @ParameterizedTest
    @CsvSource({"' Antragstellende ', Antragstellende", ", applicant", "'', applicant", "'   ', applicant"})
    void handleResult_MarksTaskFailedWhenCommunicationFails(String title, String expected) throws Exception {
        var communicationService = mock(CommunicationService.class);
        var identity = identity("applicant").withTitle(title);
        var message = new CommunicationMessage.Builder()
                .subject("Subject")
                .body("Body")
                .markdownBody("Body")
                .build();
        var cause = new CommunicationException("Die Anmeldung am SMTP-Server ist fehlgeschlagen.",
                new IllegalStateException("private transport diagnostic"));
        when(communicationService.sendMessage(same(identity), any(CommunicationMessage.class)))
                .thenThrow(cause);

        var savedTasks = new ArrayList<ProcessInstanceTaskEntity>();
        var handler = createHandler(
                savedTasks,
                Map.of(),
                new RecordingProcessTaskMailService(),
                communicationService
        );
        var task = processInstanceTask("assigned-user");
        var logger = new RecordingProcessNodeExecutionLogger();

        var error = assertThrows(ProcessNodeExecutionExceptionUnknown.class, () -> handler.handleResult(
                logger,
                null,
                new TestProcessNodeDefinition("Fallback task"),
                new AuthoredElementValues(),
                processNode("Nachricht"),
                processInstance(identity),
                task,
                null,
                new ProcessNodeExecutionResultTaskUpdated()
                        .setCommunicationRequest(new ProcessNodeExecutionResultCommunicationRequest(
                                identity.identityId(),
                                message,
                                null
                        ))
        ));

        // Callers report the exception to Sentry, only the process history may name the identity.
        assertEquals("Beim Versand der Nachricht an eine Identität ist ein Fehler aufgetreten.", error.getMessage());
        assertEquals("Beim Versand der Nachricht an die Identität „" + expected + "“ ist ein Fehler aufgetreten.",
                error.getHistoryMessage());
        assertSame(cause, error.getCause());
        var history = mock(ProcessInstanceHistoryEventRepository.class);
        new ProcessNodeExecutionLogger(42L, 9L, null, null, history).logException(error);
        verify(history).save(argThat(event -> event.getTechnical() && error.getHistoryMessage().equals(event.getMessage())
                && cause.getMessage().equals(event.getDetails().get("causeMessage"))));
        assertEquals("assigned-user", task.getAssignedUserId());
        assertEquals(Map.of("meta", true), task.getNodeData());
        assertEquals(Map.of("data", true), task.getProcessData());
        assertEquals(ProcessTaskStatus.Failed, task.getStatus());
        assertNotNull(task.getFinished());
        assertEquals(1, savedTasks.size());
        assertEquals(0, logger.events.stream()
                .filter(event -> event.title().equals("Nachricht versendet"))
                .count());
    }

    @Test
    void handleResult_MarksTaskFailedWhenCommunicationIdentityIsMissing() {
        var communicationService = mock(CommunicationService.class);
        var savedTasks = new ArrayList<ProcessInstanceTaskEntity>();
        var handler = createHandler(
                savedTasks,
                Map.of(),
                new RecordingProcessTaskMailService(),
                communicationService
        );
        var task = processInstanceTask(null);
        var logger = new RecordingProcessNodeExecutionLogger();

        assertThrows(ProcessNodeExecutionExceptionMissingValue.class, () -> handler.handleResult(
                logger,
                null,
                new TestProcessNodeDefinition("Fallback task"),
                new AuthoredElementValues(),
                processNode("Nachricht"),
                processInstance(),
                task,
                null,
                new ProcessNodeExecutionResultTaskUpdated()
                        .setCommunicationRequest(new ProcessNodeExecutionResultCommunicationRequest(
                                "missing",
                                new CommunicationMessage.Builder()
                                        .subject("Subject")
                                        .body("Body")
                                        .markdownBody("Body")
                                        .build(),
                                null
                        ))
        ));

        verifyNoInteractions(communicationService);
        assertEquals(ProcessTaskStatus.Failed, task.getStatus());
        assertNotNull(task.getFinished());
        assertEquals(1, savedTasks.size());
        assertEquals(0, logger.events.stream()
                .filter(event -> event.title().equals("Nachricht versendet"))
                .count());
    }

    @Test
    void handleResult_MarksTaskFailedWhenOwningProcessIsMissing() {
        var communicationService = mock(CommunicationService.class);
        var identity = identity("applicant");
        var savedTasks = new ArrayList<ProcessInstanceTaskEntity>();
        var handler = createHandler(
                savedTasks,
                Map.of(),
                new RecordingProcessTaskMailService(),
                communicationService,
                new ArrayList<>(),
                new TestProcessService(Optional.empty()),
                new TestDepartmentService(department())
        );
        var task = processInstanceTask(null);

        assertThrows(ProcessNodeExecutionExceptionMissingValue.class, () -> handler.handleResult(
                new RecordingProcessNodeExecutionLogger(),
                null,
                new TestProcessNodeDefinition("Fallback task"),
                new AuthoredElementValues(),
                processNode("Nachricht"),
                processInstance(identity),
                task,
                null,
                new ProcessNodeExecutionResultTaskUpdated()
                        .setCommunicationRequest(new ProcessNodeExecutionResultCommunicationRequest(
                                identity.identityId(),
                                new CommunicationMessage.Builder()
                                        .subject("Subject")
                                        .body("Body")
                                        .markdownBody("Body")
                                        .build(),
                                null
                        ))
        ));

        verifyNoInteractions(communicationService);
        assertEquals(ProcessTaskStatus.Failed, task.getStatus());
        assertNotNull(task.getFinished());
        assertEquals(1, savedTasks.size());
    }

    @Test
    void handleResult_ProcessLoadFailureKeepsItsCauseWithoutExposingInternalDetails() throws Exception {
        var communicationService = mock(CommunicationService.class);
        var processService = mock(ProcessService.class);
        var cause = ResponseException.internalServerError("Internal process details");
        when(processService.retrieve(7)).thenThrow(cause);
        var identity = identity("applicant");
        var savedTasks = new ArrayList<ProcessInstanceTaskEntity>();
        var handler = createHandler(
                savedTasks,
                Map.of(),
                new RecordingProcessTaskMailService(),
                communicationService,
                new ArrayList<>(),
                processService,
                new TestDepartmentService(department())
        );
        var task = processInstanceTask("assigned-user");
        var logger = new RecordingProcessNodeExecutionLogger();

        var error = assertThrows(ProcessNodeExecutionExceptionUnknown.class, () -> handler.handleResult(
                logger,
                null,
                new TestProcessNodeDefinition("Fallback task"),
                new AuthoredElementValues(),
                processNode("Nachricht"),
                processInstance(identity),
                task,
                null,
                new ProcessNodeExecutionResultTaskUpdated()
                        .setCommunicationRequest(new ProcessNodeExecutionResultCommunicationRequest(
                                identity.identityId(),
                                new CommunicationMessage.Builder()
                                        .subject("Subject")
                                        .body("Body")
                                        .markdownBody("Body")
                                        .build(),
                                null
                        ))
        ));

        assertEquals("Der Prozess 7 des Vorgangs konnte nicht geladen werden.", error.getMessage());
        assertSame(cause, error.getCause());
        verifyNoInteractions(communicationService);
        assertEquals("assigned-user", task.getAssignedUserId());
        assertEquals(ProcessTaskStatus.Failed, task.getStatus());
        assertNotNull(task.getFinished());
        assertEquals(1, savedTasks.size());
        assertEquals(0, logger.events.stream()
                .filter(event -> event.title().equals("Nachricht versendet"))
                .count());
    }

    @Test
    void handleResult_MarksTaskFailedWhenOwningDepartmentIsMissing() {
        var communicationService = mock(CommunicationService.class);
        var identity = identity("applicant");
        var savedTasks = new ArrayList<ProcessInstanceTaskEntity>();
        var handler = createHandler(
                savedTasks,
                Map.of(),
                new RecordingProcessTaskMailService(),
                communicationService,
                new ArrayList<>(),
                new TestProcessService(Optional.of(process())),
                new TestDepartmentService()
        );
        var task = processInstanceTask(null);

        assertThrows(ProcessNodeExecutionExceptionMissingValue.class, () -> handler.handleResult(
                new RecordingProcessNodeExecutionLogger(),
                null,
                new TestProcessNodeDefinition("Fallback task"),
                new AuthoredElementValues(),
                processNode("Nachricht"),
                processInstance(identity),
                task,
                null,
                new ProcessNodeExecutionResultTaskUpdated()
                        .setCommunicationRequest(new ProcessNodeExecutionResultCommunicationRequest(
                                identity.identityId(),
                                new CommunicationMessage.Builder()
                                        .subject("Subject")
                                        .body("Body")
                                        .markdownBody("Body")
                                        .build(),
                                null
                        ))
        ));

        verifyNoInteractions(communicationService);
        assertEquals(ProcessTaskStatus.Failed, task.getStatus());
        assertNotNull(task.getFinished());
        assertEquals(1, savedTasks.size());
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(ints = 23)
    void handleResult_MarksTaskFailedWhenSelectedSignatureDepartmentIsMissing(Integer departmentId) {
        var communicationService = mock(CommunicationService.class);
        var identity = identity("applicant");
        var savedTasks = new ArrayList<ProcessInstanceTaskEntity>();
        var handler = createHandler(savedTasks, Map.of(), new RecordingProcessTaskMailService(), communicationService);
        var task = processInstanceTask(null);
        var logger = new RecordingProcessNodeExecutionLogger();
        var message = new CommunicationMessage.Builder()
                .subject("Subject")
                .body("Body")
                .markdownBody("Body")
                .signatureDepartment(new VDepartmentShadowedEntity().setId(departmentId).setName("Bürgerbüro"))
                .build();

        var exception = assertThrows(ProcessNodeExecutionExceptionMissingValue.class, () -> handler.handleResult(
                logger,
                null,
                new TestProcessNodeDefinition("Nachricht"),
                new AuthoredElementValues(),
                processNode("Nachricht"),
                processInstance(identity),
                task,
                null,
                new ProcessNodeExecutionResultTaskUpdated()
                        .setCommunicationRequest(new ProcessNodeExecutionResultCommunicationRequest(identity.identityId(), message))
        ));

        assertEquals("Die ausgewählte Organisationseinheit für die E-Mail-Signatur ist nicht vorhanden.", exception.getMessage());
        verifyNoInteractions(communicationService);
        assertEquals(ProcessTaskStatus.Failed, task.getStatus());
        assertNotNull(task.getFinished());
        assertEquals(List.of(task), savedTasks);
        assertEquals(0, logger.events.stream()
                .filter(event -> event.title().equals("Nachricht versendet"))
                .count());
    }

    @Test
    void handleResult_AppliesOutputMappingsWithExplicitArrayIndices() throws ProcessNodeExecutionException {
        var savedTasks = new ArrayList<ProcessInstanceTaskEntity>();
        var handler = createHandler(savedTasks, Map.of(), new RecordingProcessTaskMailService());
        var task = processInstanceTask(null);

        handler.handleResult(
                new RecordingProcessNodeExecutionLogger(),
                null,
                new TestProcessNodeDefinition("Fallback task", List.of(
                        new ProcessNodeOutput("result", "Result", "Mapped result", "string")
                )),
                new AuthoredElementValues(),
                processNode("Pruefung", Map.of("result", "items[0].status")),
                processInstance(),
                task,
                null,
                new ProcessNodeExecutionResultTaskUpdated()
                        .setNodeData(Map.of("result", "done"))
                        .setProcessData(Map.of())
        );

        assertEquals(1, savedTasks.size());
        assertEquals(
                Map.of(
                        "items", List.of(
                                Map.of("status", "done")
                        )
                ),
                task.getProcessData()
        );
    }

    @Test
    void handleResult_AppliesOutputMappingsAcrossExistingWildcardBindings() throws ProcessNodeExecutionException {
        var savedTasks = new ArrayList<ProcessInstanceTaskEntity>();
        var handler = createHandler(savedTasks, Map.of(), new RecordingProcessTaskMailService());
        var task = processInstanceTask(null);

        handler.handleResult(
                new RecordingProcessNodeExecutionLogger(),
                null,
                new TestProcessNodeDefinition("Fallback task", List.of(
                        new ProcessNodeOutput("result", "Result", "Mapped result", "string")
                )),
                new AuthoredElementValues(),
                processNode("Pruefung", Map.of("result", "items[*].status")),
                processInstance(),
                task,
                null,
                new ProcessNodeExecutionResultTaskUpdated()
                        .setNodeData(Map.of("result", "done"))
                        .setProcessData(Map.of(
                                "items", List.of(
                                        Map.of("id", 1),
                                        Map.of("id", 2)
                                )
                        ))
        );

        assertEquals(1, savedTasks.size());
        assertEquals(
                Map.of(
                        "items", List.of(
                                Map.of("id", 1, "status", "done"),
                                Map.of("id", 2, "status", "done")
                        )
                ),
                task.getProcessData()
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {"result", "integration.result", "rows[0].result", "rows[*].result"})
    void outputMappingsKeepTheProcessDataOfEarlierTasksAndTheInitialPayload(String target) throws Exception {
        var handler = createHandler(new ArrayList<>(), Map.of(), new RecordingProcessTaskMailService());
        var instance = processInstance();
        // The copy uses the mutable containers that persisted JSON is read into.
        instance.setInitialPayload(MapUtils.deepCopy(processDataWithResult("Start")));

        var first = mapResult(handler, instance, null, target, "A");
        var second = mapResult(handler, instance, first, target, "B");
        assertMappedResult("Start", instance.getInitialPayload(), target);
        assertMappedResult("A", first.getProcessData(), target);
        assertMappedResult("B", second.getProcessData(), target);

        var repeated = mapResult(handler, instance, first, target, "C");
        assertMappedResult("A", first.getProcessData(), target);
        assertMappedResult("B", second.getProcessData(), target);
        assertMappedResult("C", repeated.getProcessData(), target);
    }

    @Test
    void outputMappingsIntoAnotherMappedOutputKeepTheNodeData() throws Exception {
        var handler = createHandler(new ArrayList<>(), Map.of(), new RecordingProcessTaskMailService());
        var task = processInstanceTask(null);

        handler.handleResult(new RecordingProcessNodeExecutionLogger(), null,
                new TestProcessNodeDefinition("Request", List.of(
                        new ProcessNodeOutput("response", "Response", "Structured response", "unknown"),
                        new ProcessNodeOutput("text", "Text", "Response text", "string"))),
                new AuthoredElementValues(),
                processNode("Request", Map.of("response", "integration", "text", "integration.text")),
                processInstance(), task, null,
                new ProcessNodeExecutionResultTaskUpdated().setNodeData(
                        MapUtils.deepCopy(Map.of("response", Map.of("value", "A"), "text", "raw"))));

        assertEquals(Map.of("integration", Map.of("value", "A", "text", "raw")), task.getProcessData());
        assertEquals(Map.of("response", Map.of("value", "A"), "text", "raw"), task.getNodeData());
    }

    @Test
    void outputMappingsWithWildcardsWriteAnIndependentValueIntoEachRow() throws Exception {
        var handler = createHandler(new ArrayList<>(), Map.of(), new RecordingProcessTaskMailService());
        var instance = processInstance();
        instance.setInitialPayload(MapUtils.deepCopy(Map.of("rows", List.of(Map.of("result", "Start"), Map.of("result", "Start")))));
        var task = processInstanceTask(null);

        handler.handleResult(new RecordingProcessNodeExecutionLogger(), null,
                new TestProcessNodeDefinition("Request", List.of(
                        new ProcessNodeOutput("response", "Response", "Structured response", "unknown"),
                        new ProcessNodeOutput("text", "Text", "Response text", "string"))),
                new AuthoredElementValues(),
                processNode("Request", Map.of("response", "rows[*].result", "text", "rows[0].result.text")),
                instance, task, null,
                new ProcessNodeExecutionResultTaskUpdated().setNodeData(
                        Map.of("response", Map.of("value", "A"), "text", "raw")));

        assertEquals(Map.of("rows", List.of(
                Map.of("result", Map.of("value", "A", "text", "raw")),
                Map.of("result", Map.of("value", "A")))), task.getProcessData());
    }

    private static ProcessInstanceTaskEntity mapResult(ProcessNodeExecutionResultHandler handler,
                                                       ProcessInstanceEntity instance,
                                                       ProcessInstanceTaskEntity previousTask,
                                                       String target,
                                                       String value) throws Exception {
        var task = processInstanceTask(null);
        handler.handleResult(new RecordingProcessNodeExecutionLogger(), null,
                new TestProcessNodeDefinition("Request", List.of(
                        new ProcessNodeOutput("result", "Result", "Mapped result", "string"))),
                new AuthoredElementValues(), processNode("Request", Map.of("result", target)),
                instance, task, previousTask,
                new ProcessNodeExecutionResultTaskUpdated().setNodeData(Map.of("result", value)));
        return task;
    }

    private static void assertMappedResult(String expected, Map<String, Object> processData, String target) {
        var start = processDataWithResult("Start");
        var changed = processDataWithResult(expected);
        var root = target.split("[.\\[]")[0];
        for (var key : start.keySet()) {
            assertEquals((key.equals(root) ? changed : start).get(key), processData.get(key), key);
        }
    }

    private static Map<String, Object> processDataWithResult(String value) {
        return Map.of("result", value,
                "integration", Map.of("result", value, "kept", true),
                "rows", List.of(Map.of("result", value, "kept", true)));
    }

    @Test
    void staffAssignmentKeepsTheResolvedSelectionAcrossSubsequentResults() throws Exception {
        var assigned = user("user-2", "Assigned User");
        var savedTasks = new ArrayList<ProcessInstanceTaskEntity>();
        var handler = createHandler(savedTasks, Map.of(assigned.getId(), assigned), new RecordingProcessTaskMailService());
        var task = processInstanceTask(null);
        var instance = processInstance();
        var currentNode = processNode("Prüfung");
        var configuration = new AuthoredElementValues();
        currentNode.getConfiguration().put("group_selection", new LowCodeAuthoredInputValue("$.selection"));
        var provider = new TestProcessNodeDefinition("Prüfung");
        var selection = List.of(new DomainAndUserSelectInputElementValue("team", "3"));
        var assignment = new AssignmentContextInputElementValue()
                .setSelectionFieldId("group_selection")
                .setDomainAndUserSelection(selection);
        configuration.putLiteral("taskAssignment", assignment);
        handler.handleResult(new RecordingProcessNodeExecutionLogger(), null, provider, configuration, currentNode,
                instance, task, null, ProcessNodeExecutionResultTaskAssigned.of(assigned.getId()));
        assertEquals(selection, TaskAssignmentSelection.read(savedTasks.getFirst()).orElseThrow().getDomainAndUserSelection());

        configuration.remove("taskAssignment");
        handler.handleResult(new RecordingProcessNodeExecutionLogger(), null, provider, configuration, currentNode,
                instance, task, null, ProcessNodeExecutionResultTaskAssigned.of(assigned.getId()));
        assertEquals(selection, TaskAssignmentSelection.read(task).orElseThrow().getDomainAndUserSelection());
    }

    @Test
    void handleResult_SendsAssignmentMail_ForNewAssignmentToOtherUser() throws ProcessNodeExecutionException {
        var triggeringUser = user("user-1", "Trigger User");
        var assignedUser = user("user-2", "Assigned User");
        var mailService = new RecordingProcessTaskMailService();
        var savedTasks = new ArrayList<ProcessInstanceTaskEntity>();
        var handler = createHandler(savedTasks, Map.of(
                triggeringUser.getId(), triggeringUser,
                assignedUser.getId(), assignedUser
        ), mailService);

        var logger = new RecordingProcessNodeExecutionLogger();
        var processInstance = processInstance();
        var processInstanceTask = processInstanceTask(null);
        var currentNode = processNode("Prüfung");
        var provider = new TestProcessNodeDefinition("Fallback task");

        handler.handleResult(
                logger,
                triggeringUser,
                provider,
                new AuthoredElementValues(),
                currentNode,
                processInstance,
                processInstanceTask,
                null,
                ProcessNodeExecutionResultTaskAssigned.of(assignedUser.getId())
        );

        assertEquals(1, savedTasks.size());
        assertEquals(assignedUser.getId(), processInstanceTask.getAssignedUserId());
        assertEquals(1, mailService.sendCount);
        assertEquals(assignedUser.getId(), mailService.lastAssignedUserId);
        assertFalse(mailService.lastReassignment);
        assertEquals(0, logger.exceptionCount);
    }

    @Test
    void handleResult_NotifiesOnlyTheDeputies_ForSelfAssignment() throws Exception {
        var assignee = user("user-1", "Philipp Schröder");
        var deputy = user("user-2", "Daniel Müller");
        var mailService = mock(MailService.class);
        var handler = createHandler(new ArrayList<>(), Map.of(assignee.getId(), assignee),
                taskMailServiceWithDeputies(mailService, Map.of(assignee.getId(), List.of(deputy))), null, new ArrayList<>(),
                new TestProcessService(Optional.of(process())), new TestDepartmentService(department()));
        var logger = new RecordingProcessNodeExecutionLogger();

        handler.handleResult(logger, assignee, new TestProcessNodeDefinition("Fallback task"),
                new AuthoredElementValues(), processNode("Prüfung"), processInstance(), processInstanceTask(null), null,
                ProcessNodeExecutionResultTaskAssigned.of(assignee.getId()));

        verify(mailService, never()).sendMailToUser(any(), eq(assignee.getId()), any(), any(), any());
        verify(mailService).sendMailToUser(any(), eq(deputy), eq("[Prosuna] In Vertretung: Aufgabe zugewiesen"),
                eq(MailTemplate.ProcessTaskAssigned), any());
        assertEquals(0, logger.exceptionCount);
    }

    @Test
    void handleResult_DoesNotSendAssignmentMail_ForUnchangedAssignee() throws ProcessNodeExecutionException {
        var triggeringUser = user("user-1", "Trigger User");
        var assignedUser = user("user-2", "Assigned User");
        var mailService = new RecordingProcessTaskMailService();
        var savedTasks = new ArrayList<ProcessInstanceTaskEntity>();
        var savedInstances = new ArrayList<ProcessInstanceEntity>();
        var handler = createHandler(savedTasks, Map.of(
                triggeringUser.getId(), triggeringUser,
                assignedUser.getId(), assignedUser
        ), mailService, null, savedInstances);
        var instance = processInstance().setStatus(ProcessInstanceStatus.Failed);
        var logger = new RecordingProcessNodeExecutionLogger();

        handler.handleResult(
                logger,
                triggeringUser,
                new TestProcessNodeDefinition("Fallback task"),
                new AuthoredElementValues(),
                processNode("Prüfung"),
                instance,
                processInstanceTask(assignedUser.getId()),
                null,
                ProcessNodeExecutionResultTaskAssigned.of(assignedUser.getId())
        );

        assertEquals(0, mailService.sendCount);
        assertEquals(0, mailService.unassignedSendCount);
        assertEquals(1, savedTasks.size());
        assertEquals("Zuweisung zur Aufgabe unverändert", logger.events.getLast().title());
        assertEquals(ProcessInstanceStatus.Running, instance.getStatus());
        assertEquals(List.of(instance), savedInstances);
    }

    @Test
    void handleResult_NotifiesTheUnchangedAssigneeWhenAParticipantReturnsTheTask() throws ProcessNodeExecutionException {
        var assignedUser = user("user-2", "Assigned User");
        var mailService = new RecordingProcessTaskMailService();
        var handler = createHandler(new ArrayList<>(), Map.of(assignedUser.getId(), assignedUser), mailService);

        handler.handleResult(
                new RecordingProcessNodeExecutionLogger(),
                null,
                new TestProcessNodeDefinition("Fallback task"),
                new AuthoredElementValues(),
                processNode("Prüfung"),
                processInstance(),
                processInstanceTask(assignedUser.getId()).setStatus(ProcessTaskStatus.AwaitingCustomer),
                null,
                ProcessNodeExecutionResultTaskAssigned.of(assignedUser.getId())
        );

        assertEquals(1, mailService.sendCount);
        assertEquals(assignedUser.getId(), mailService.lastAssignedUserId);
        assertFalse(mailService.lastReassignment);
        assertEquals(0, mailService.unassignedSendCount);
    }

    @Test
    void handleResult_NotifiesBothRecipientsOnTaskReassignment() throws ProcessNodeExecutionException {
        var triggeringUser = user("user-1", "Trigger User");
        var previousUser = user("user-2", "Previous User");
        var assignedUser = user("user-3", "Assigned User");
        var mailService = new RecordingProcessTaskMailService();
        var handler = createHandler(new ArrayList<>(), Map.of(
                triggeringUser.getId(), triggeringUser,
                previousUser.getId(), previousUser,
                assignedUser.getId(), assignedUser
        ), mailService);
        var logger = new RecordingProcessNodeExecutionLogger();
        var task = processInstanceTask(previousUser.getId());

        handler.handleResult(logger, triggeringUser, new TestProcessNodeDefinition("Fallback task"),
                new AuthoredElementValues(),
                processNode("Prüfung"), processInstance(), task, null,
                ProcessNodeExecutionResultTaskAssigned.of(assignedUser.getId()));

        assertEquals(assignedUser.getId(), task.getAssignedUserId());
        assertEquals("Aufgabe neu zugewiesen", logger.events.getLast().title());
        assertTrue(logger.events.getLast().message().contains("Previous User"));
        assertTrue(logger.events.getLast().message().contains("Assigned User"));
        assertEquals(1, mailService.sendCount);
        assertTrue(mailService.lastReassignment);
        assertEquals(assignedUser.getId(), mailService.lastAssignedUserId);
        assertEquals(1, mailService.unassignedSendCount);
        assertEquals(previousUser.getId(), mailService.lastUnassignedUserId);
    }

    @Test
    void handleResult_NotifiesTheDeputiesButNotTheTriggeringUser_WhenTheyReassignTheirOwnTask() throws Exception {
        var previousUser = user("user-1", "Philipp Schröder");
        var deputy = user("user-2", "Daniel Müller");
        var assignedUser = user("user-3", "Assigned User");
        var mailService = mock(MailService.class);
        var handler = createHandler(new ArrayList<>(), Map.of(
                        previousUser.getId(), previousUser,
                        assignedUser.getId(), assignedUser
                ), taskMailServiceWithDeputies(mailService, Map.of(previousUser.getId(), List.of(deputy))), null,
                new ArrayList<>(), new TestProcessService(Optional.of(process())), new TestDepartmentService(department()));
        var logger = new RecordingProcessNodeExecutionLogger();

        handler.handleResult(logger, previousUser,
                new TestProcessNodeDefinition("Fallback task"), new AuthoredElementValues(), processNode("Prüfung"),
                processInstance(), processInstanceTask(previousUser.getId()), null,
                ProcessNodeExecutionResultTaskAssigned.of(assignedUser.getId()));

        verify(mailService).sendMailToUser(any(), eq(assignedUser.getId()), eq("[Prosuna] Ihnen wurde eine Aufgabe neu zugewiesen"),
                eq(MailTemplate.ProcessTaskAssigned), any());
        verify(mailService, never()).sendMailToUser(any(), eq(previousUser.getId()), any(), any(), any());
        verify(mailService).sendMailToUser(any(), eq(deputy), eq("[Prosuna] In Vertretung: Zuweisung zur Aufgabe aufgehoben"),
                eq(MailTemplate.ProcessTaskUnassigned), any());
        assertEquals(0, logger.exceptionCount);
    }

    @Test
    void handleResult_StillNotifiesFormerRecipientWhenNewRecipientTriggeredReassignment() throws ProcessNodeExecutionException {
        var previousUser = user("user-1", "Previous User");
        var assignedUser = user("user-2", "Assigned User");
        var mailService = new RecordingProcessTaskMailService();
        var handler = createHandler(new ArrayList<>(), Map.of(
                previousUser.getId(), previousUser,
                assignedUser.getId(), assignedUser
        ), mailService);

        handler.handleResult(new RecordingProcessNodeExecutionLogger(), assignedUser,
                new TestProcessNodeDefinition("Fallback task"), new AuthoredElementValues(), processNode("Prüfung"),
                processInstance(), processInstanceTask(previousUser.getId()), null,
                ProcessNodeExecutionResultTaskAssigned.of(assignedUser.getId()));

        // The mail service skips the triggering new assignee itself.
        assertEquals(1, mailService.sendCount);
        assertEquals(1, mailService.unassignedSendCount);
        assertEquals(previousUser.getId(), mailService.lastUnassignedUserId);
    }

    @Test
    void handleResult_KeepsTaskReassignmentWhenPreviousUserIsMissing() throws ProcessNodeExecutionException {
        var assignedUser = user("user-2", "Assigned User");
        var mailService = new RecordingProcessTaskMailService();
        var handler = createHandler(new ArrayList<>(), Map.of(assignedUser.getId(), assignedUser), mailService);
        var logger = new RecordingProcessNodeExecutionLogger();
        var task = processInstanceTask("deleted-user");

        handler.handleResult(logger, null, new TestProcessNodeDefinition("Fallback task"),
                new AuthoredElementValues(),
                processNode("Prüfung"), processInstance(), task, null,
                ProcessNodeExecutionResultTaskAssigned.of(assignedUser.getId()));

        assertEquals(assignedUser.getId(), task.getAssignedUserId());
        assertEquals(1, mailService.sendCount);
        assertEquals(0, mailService.unassignedSendCount);
        assertEquals("Bisherige Aufgabenzuweisung nicht auflösbar", logger.events.getFirst().title());
        assertEquals("Aufgabe neu zugewiesen", logger.events.getLast().title());
    }

    @Test
    void handleResult_KeepsTaskReassignmentWhenRemovalMailFails() throws Exception {
        var previousUser = user("user-1", "Previous User");
        var assignedUser = user("user-2", "Assigned User");
        var mailService = new RecordingProcessTaskMailService();
        mailService.throwOnUnassigned = true;
        var handler = createHandler(new ArrayList<>(), Map.of(
                previousUser.getId(), previousUser,
                assignedUser.getId(), assignedUser
        ), mailService);
        var logger = new RecordingProcessNodeExecutionLogger();
        var task = processInstanceTask(previousUser.getId());

        handler.handleResult(logger, null, new TestProcessNodeDefinition("Fallback task"),
                new AuthoredElementValues(),
                processNode("Prüfung"), processInstance(), task, null,
                ProcessNodeExecutionResultTaskAssigned.of(assignedUser.getId()));

        assertEquals(assignedUser.getId(), task.getAssignedUserId());
        assertEquals(1, mailService.sendCount);
        assertEquals(1, mailService.unassignedSendCount);
        assertNamedOnlyInTheHistory(logger.awaitException(), "Previous User");
        assertEquals(1, logger.exceptionCount);
    }

    @Test
    void handleResult_DoesNotFail_WhenAssignmentMailFails() throws Exception {
        var triggeringUser = user("user-1", "Trigger User");
        var assignedUser = user("user-2", "Assigned User");
        var mailService = new RecordingProcessTaskMailService();
        mailService.throwOnSend = true;

        var savedTasks = new ArrayList<ProcessInstanceTaskEntity>();
        var handler = createHandler(savedTasks, Map.of(
                triggeringUser.getId(), triggeringUser,
                assignedUser.getId(), assignedUser
        ), mailService);
        var logger = new RecordingProcessNodeExecutionLogger();
        var task = processInstanceTask(null);

        assertDoesNotThrow(() -> handler.handleResult(
                logger,
                triggeringUser,
                new TestProcessNodeDefinition("Fallback task"),
                new AuthoredElementValues(),
                processNode("Prüfung"),
                processInstance(),
                task,
                null,
                ProcessNodeExecutionResultTaskAssigned.of(assignedUser.getId())
        ));

        assertEquals(1, savedTasks.size());
        assertEquals(assignedUser.getId(), task.getAssignedUserId());
        assertEquals(1, mailService.sendCount);
        assertNamedOnlyInTheHistory(logger.awaitException(), "Assigned User");
        assertEquals(1, logger.exceptionCount);
    }

    private static void assertNamedOnlyInTheHistory(ProcessNodeExecutionException exception, String name) {
        assertFalse(exception.getMessage().contains(name));
        assertTrue(exception.getHistoryMessage().contains(name));
    }

    private static ProcessNodeExecutionResultHandler createHandler(List<ProcessInstanceTaskEntity> savedTasks,
                                                                   Map<String, UserEntity> users,
                                                                   RecordingProcessTaskMailService mailService) {
        return createHandler(savedTasks, users, mailService, null);
    }

    private static ProcessNodeExecutionResultHandler createHandler(List<ProcessInstanceTaskEntity> savedTasks,
                                                                   Map<String, UserEntity> users,
                                                                   RecordingProcessTaskMailService mailService,
                                                                   CommunicationService communicationService) {
        return createHandler(savedTasks, users, mailService, communicationService, new ArrayList<>());
    }

    private static ProcessNodeExecutionResultHandler createHandler(List<ProcessInstanceTaskEntity> savedTasks,
                                                                   Map<String, UserEntity> users,
                                                                   RecordingProcessTaskMailService mailService,
                                                                   CommunicationService communicationService,
                                                                   List<ProcessInstanceEntity> savedInstances) {
        return createHandler(
                savedTasks,
                users,
                mailService,
                communicationService,
                savedInstances,
                new TestProcessService(Optional.of(process())),
                new TestDepartmentService(department())
        );
    }

    private static ProcessNodeExecutionResultHandler createHandler(List<ProcessInstanceTaskEntity> savedTasks,
                                                                   Map<String, UserEntity> users,
                                                                   ProcessTaskMailService mailService,
                                                                   CommunicationService communicationService,
                                                                   List<ProcessInstanceEntity> savedInstances,
                                                                   ProcessService processService,
                                                                   DepartmentService departmentService) {
        var versions = mock(ProcessVersionRepository.class);
        when(versions.findById(any())).thenReturn(Optional.of(new ProcessVersionEntity().setProcessId(7).setProcessVersion(1)));
        return createHandler(savedTasks, users, mailService, communicationService, savedInstances,
                processService, departmentService, versions, mock(ProcessInstanceAttachmentService.class));
    }

    private static ProcessNodeExecutionResultHandler createCompletionHandler(List<ProcessInstanceTaskEntity> savedTasks,
                                                                              List<ProcessInstanceEntity> savedInstances,
                                                                              ProcessVersionRepository versions) {
        return createCompletionHandler(savedTasks, savedInstances, versions, mock(ProcessInstanceAttachmentService.class));
    }

    private static ProcessNodeExecutionResultHandler createCompletionHandler(List<ProcessInstanceTaskEntity> savedTasks,
                                                                              List<ProcessInstanceEntity> savedInstances,
                                                                              ProcessVersionRepository versions,
                                                                              ProcessInstanceAttachmentService attachmentService) {
        return createHandler(savedTasks, Map.of(), new RecordingProcessTaskMailService(), null, savedInstances,
                new TestProcessService(Optional.of(process())),
                new TestDepartmentService(department()), versions, attachmentService);
    }

    private static ProcessNodeExecutionResultHandler createHandler(List<ProcessInstanceTaskEntity> savedTasks,
                                                                   Map<String, UserEntity> users,
                                                                   ProcessTaskMailService mailService,
                                                                   CommunicationService communicationService,
                                                                   List<ProcessInstanceEntity> savedInstances,
                                                                   ProcessService processService,
                                                                   DepartmentService departmentService,
                                                                   ProcessVersionRepository versions,
                                                                   ProcessInstanceAttachmentService attachmentService) {
        return createHandler(savedTasks, new TestUserService(users), mailService, communicationService, savedInstances,
                processService, departmentService, versions, attachmentService, mock(ProcessWorkRequestService.class));
    }

    private static ProcessNodeExecutionResultHandler createHandler(List<ProcessInstanceTaskEntity> savedTasks,
                                                                   UserService userService,
                                                                   ProcessTaskMailService mailService,
                                                                   CommunicationService communicationService,
                                                                   List<ProcessInstanceEntity> savedInstances,
                                                                   ProcessService processService,
                                                                   DepartmentService departmentService,
                                                                   ProcessVersionRepository versions,
                                                                   ProcessInstanceAttachmentService attachmentService,
                                                                   ProcessWorkRequestService workRequests) {
        var assignments = mock(ProcessAssignmentService.class);
        try {
            doAnswer(invocation -> {
                ProcessInstanceTaskEntity task = invocation.getArgument(0);
                task.setAssignedUserId(invocation.getArgument(1));
                savedTasks.add(task);
                return null;
            }).when(assignments).saveRuntimeAssignment(any(), anyString());
        } catch (ResponseException exception) {
            throw new AssertionError(exception);
        }
        var prosunaConfig = new ProsunaConfig();
        prosunaConfig.setProsunaHostname("https://example.test");
        return new ProcessNodeExecutionResultHandler(assignments,
                workRequests,
                communicationService,
                createInstanceRepository(savedInstances),
                versions,
                createTaskRepository(savedTasks),
                proxy(ProcessEdgeRepository.class),
                userService,
                mailService,
                null,
                null,
                processService,
                departmentService,
                null,
                null,
                null,
                attachmentService,
                mock(UserDeputyService.class),
                prosunaConfig,
                mock(VDepartmentShadowedService.class),
                mock(PaymentTransactionRepository.class)
        );
    }

    private static ProcessTaskMailService taskMailServiceWithDeputies(MailService mailService,
                                                                      Map<String, List<UserEntity>> activeDeputies) throws Exception {
        var processService = mock(ProcessService.class);
        when(processService.retrieve(process().getId())).thenReturn(Optional.of(process()));
        var departmentService = mock(DepartmentService.class);
        when(departmentService.retrieve(department().getId())).thenReturn(Optional.of(department()));
        var deputyService = mock(UserDeputyService.class);
        activeDeputies.forEach((userId, deputies) ->
                when(deputyService.findActiveDeputies(Set.of(userId))).thenReturn(Map.of(userId, deputies)));
        return new ProcessTaskMailService(mailService, processService, departmentService, deputyService);
    }

    private static ProcessInstanceRepository createInstanceRepository(
            List<ProcessInstanceEntity> savedInstances
    ) {
        return ProcessNodeExecutionResultHandlerTest.<ProcessInstanceRepository>proxy(
                ProcessInstanceRepository.class,
                (methodName, args) -> switch (methodName) {
                    case "save" -> {
                        var entity = (ProcessInstanceEntity) args[0];
                        savedInstances.add(entity);
                        yield entity;
                    }
                    default -> null;
                }
        );
    }

    private static ProcessInstanceTaskRepository createTaskRepository(List<ProcessInstanceTaskEntity> savedTasks) {
        return ProcessNodeExecutionResultHandlerTest.<ProcessInstanceTaskRepository>proxy(ProcessInstanceTaskRepository.class, (methodName, args) -> switch (methodName) {
            case "save" -> {
                var entity = (ProcessInstanceTaskEntity) args[0];
                if (entity.getId() == null) {
                    entity.setId(100L + savedTasks.size());
                }
                savedTasks.add(entity);
                yield entity;
            }
            default -> null;
        });
    }

    private static ProcessInstanceEntity processInstance() {
        return processInstance(new IdentityData[0]);
    }

    private static ProcessInstanceEntity processInstance(IdentityData... identities) {
        var identityDataMap = new IdentityDataMap();
        for (var identity : identities) {
            identityDataMap.put(identity.identityId(), identity);
        }

        return new ProcessInstanceEntity(
                42L,
                "CASE-42",
                UUID.randomUUID().toString(),
                7,
                1,
                ProcessInstanceStatus.Running,
                null,
                null,
                List.of("AZ-123"),
                identityDataMap,
                Instant.now(),
                Instant.now(),
                null,
                null,
                Map.of(),
                11,
                null,
                null
        );
    }

    private static ProcessEntity process() {
        return new ProcessEntity()
                .setId(7)
                .setDepartmentId(17);
    }

    private static DepartmentEntity department() {
        return new DepartmentEntity()
                .setId(17)
                .setName("Fachbereich Leistungen");
    }

    private static IdentityData identity(String identityId) {
        return new IdentityData(
                "session",
                identityId,
                IdentityType.Email,
                null,
                null,
                null,
                identityId + "@example.com",
                Map.of(),
                null,
                Map.of()
        );
    }

    private static IdentityData providerIdentity(String identityId) {
        return new IdentityData(
                "session",
                identityId,
                IdentityType.IdentityProvider,
                UUID.fromString("00000000-0000-0000-0000-000000000001"),
                "bund-id",
                "provider-user-123",
                null,
                Map.of("name", "Sensitive Applicant"),
                23,
                Map.of("token", "sensitive")
        );
    }

    private static ProcessInstanceTaskEntity processInstanceTask(String assignedUserId) {
        return new ProcessInstanceTaskEntity(
                null,
                UUID.randomUUID().toString(),
                42L,
                7,
                1,
                11,
                null,
                null,
                null,
                ProcessTaskStatus.Running,
                null,
                Instant.now(),
                Instant.now(),
                null,
                null,
                Map.of("existing", true),
                Map.of("meta", true),
                Map.of("data", true),
                Map.of(),
                assignedUserId,
                null,
                null,
                null,
                null,
                null
        );
    }

    private static ProcessNodeEntity processNode(String name) {
        return processNode(name, Map.of());
    }

    private static ProcessNodeEntity processNode(String name, Map<String, String> outputMappings) {
        return new ProcessNodeEntity()
                .setId(11)
                .setProcessId(7)
                .setProcessVersion(1)
                .setName(name)
                .setDataKey("taskNode")
                .setProcessNodeDefinitionKey("test/task")
                .setProcessNodeDefinitionVersion(1)
                .setConfiguration(new AuthoredElementValues())
                .setOutputMappings(outputMappings);
    }

    private static UserEntity user(String id, String fullName) {
        return new UserEntity()
                .setId(id)
                .setEmail(id + "@example.com")
                .setFirstName(fullName)
                .setLastName(fullName)
                .setFullName(fullName)
                .setEnabled(true)
                .setVerified(true)
                .setDeletedInIdp(false);
    }

    private interface ProxyHandler {
        Object invoke(String methodName, Object[] args);
    }

    private static <T> T proxy(Class<T> type) {
        return proxy(type, (methodName, args) -> null);
    }

    private static <T> T proxy(Class<T> type, ProxyHandler handler) {
        return type.cast(Proxy.newProxyInstance(
                type.getClassLoader(),
                new Class<?>[]{type},
                (proxy, method, args) -> {
                    if (method.getDeclaringClass() == Object.class) {
                        return switch (method.getName()) {
                            case "toString" -> type.getSimpleName() + "Proxy";
                            case "hashCode" -> System.identityHashCode(proxy);
                            case "equals" -> proxy == args[0];
                            default -> null;
                        };
                    }

                    return handler.invoke(method.getName(), args);
                }
        ));
    }

    private static final class TestUserService extends UserService {
        private final Map<String, UserEntity> users;

        private TestUserService(Map<String, UserEntity> users) {
            super(null, null, null, null, null);
            this.users = users;
        }

        @Override
        public Optional<UserEntity> retrieve(String id) throws ResponseException {
            return Optional.ofNullable(users.get(id));
        }
    }

    private static final class TestProcessService extends ProcessService {
        private final Optional<ProcessEntity> process;

        private TestProcessService(Optional<ProcessEntity> process) {
            super(null, null, null, mock(PlatformTransactionManager.class), null, null, mock(AuditService.class));
            this.process = process;
        }

        @Override
        public Optional<ProcessEntity> retrieve(Integer id) throws ResponseException {
            return process;
        }
    }

    private static final class TestDepartmentService extends DepartmentService {
        private final Map<Integer, DepartmentEntity> departments = new HashMap<>();

        private TestDepartmentService(DepartmentEntity... departments) {
            super(null, null, null, null, null);
            for (var department : departments) {
                this.departments.put(department.getId(), department);
            }
        }

        @Override
        public Optional<DepartmentEntity> retrieve(Integer id) {
            return Optional.ofNullable(departments.get(id));
        }
    }

    private static final class RecordingProcessTaskMailService extends ProcessTaskMailService {
        private int sendCount;
        private int unassignedSendCount;
        private boolean lastReassignment;
        private String lastAssignedUserId;
        private String lastUnassignedUserId;
        private boolean throwOnSend;
        private boolean throwOnUnassigned;

        private RecordingProcessTaskMailService() {
            super(null, null, null, null);
        }

        @Override
        public void sendAssigned(UserEntity triggeringUser,
                                 UserEntity assignedUser,
                                 ProcessInstanceEntity processInstance,
                                 ProcessInstanceTaskEntity processInstanceTask,
                                 ProcessNodeEntity currentNode,
                                 ProcessNodeDefinition provider,
                                 boolean isReassignment) {
            sendCount++;
            lastAssignedUserId = assignedUser.getId();
            lastReassignment = isReassignment;

            if (throwOnSend) {
                throw new RuntimeException("mail send failed");
            }
        }

        @Override
        public void sendUnassigned(UserEntity triggeringUser,
                                   UserEntity previouslyAssignedUser,
                                   ProcessInstanceEntity processInstance,
                                   ProcessInstanceTaskEntity processInstanceTask,
                                   ProcessNodeEntity currentNode,
                                   ProcessNodeDefinition provider) {
            unassignedSendCount++;
            lastUnassignedUserId = previouslyAssignedUser.getId();
            if (throwOnUnassigned) {
                throw new RuntimeException("mail send failed");
            }
        }
    }

    private static final class RecordingProcessNodeExecutionLogger extends ProcessNodeExecutionLogger {
        private int exceptionCount;
        private final BlockingQueue<ProcessNodeExecutionException> exceptions = new LinkedBlockingQueue<>();
        private final List<RecordedLogEvent> events = new ArrayList<>();

        private RecordingProcessNodeExecutionLogger() {
            super(42L, 9L, null, null, null);
        }

        /** Another thread records a failed mail. */
        private ProcessNodeExecutionException awaitException() throws InterruptedException {
            var exception = exceptions.poll(5, TimeUnit.SECONDS);
            assertNotNull(exception);
            return exception;
        }

        @Override
        public void logf(ProcessNodeExecutionLogLevel level,
                         Boolean isTechnical,
                         Boolean isAuditable,
                         String title,
                         String format,
                         Object... args) {
            events.add(new RecordedLogEvent(
                    level,
                    isTechnical,
                    isAuditable,
                    false,
                    title,
                    String.format(format, args),
                    Map.of()
            ));
        }

        @Override
        public void logf(ProcessNodeExecutionLogLevel level,
                         Boolean isTechnical,
                         Boolean isAuditable,
                         String title,
                         Map<String, Object> details,
                         String format,
                         Object... args) {
            events.add(new RecordedLogEvent(
                    level,
                    isTechnical,
                    isAuditable,
                    false,
                    title,
                    String.format(format, args),
                    details
            ));
        }

        @Override
        public void logf(ProcessNodeExecutionLogLevel level,
                         Boolean isTechnical,
                         Boolean isAuditable,
                         Boolean isHistoryRelevant,
                         String concernedUserId,
                         String concernedIdentityId,
                         String concernedIdentityTitle,
                         String title,
                         Map<String, Object> details,
                         String format,
                         Object... args) {
            events.add(new RecordedLogEvent(
                    level,
                    isTechnical,
                    isAuditable,
                    isHistoryRelevant,
                    title,
                    String.format(format, args),
                    details
            ));
        }

        @Override
        public void logException(ProcessNodeExecutionException exception) {
            exceptionCount++;
            exceptions.add(exception);
        }

        @Override
        public void logException(Exception exception) {
            exceptionCount++;
        }
    }

    private record RecordedLogEvent(
            ProcessNodeExecutionLogLevel level,
            boolean technical,
            boolean auditable,
            boolean historyRelevant,
            String title,
            String message,
            Map<String, Object> details
    ) {
    }

    private static final class TestProcessNodeDefinition implements ProcessNodeDefinition<AuthoredElementValues> {
        private final String name;
        private final List<ProcessNodeOutput> outputs;

        private TestProcessNodeDefinition(String name) {
            this(name, List.of());
        }

        private TestProcessNodeDefinition(String name, List<ProcessNodeOutput> outputs) {
            this.name = name;
            this.outputs = outputs;
        }

        @Override
        public String getParentPluginKey() {
            return "test";
        }

        @Override
        public String getComponentKey() {
            return "task";
        }

        @Override
        public String getComponentVersion() {
            return "1.0.0";
        }

        @Override
        public String getName() {
            return name;
        }

        @Override
        public String getAbstract() {
            return "Test provider";
        }

        @Override
        public String getDescription() {
            return "Test provider";
        }

        @Nonnull
        @Override
        public ProcessNodeType getType() {
            return ProcessNodeType.Action;
        }

        @Nonnull
        @Override
        public ProcessNodeExecutionType[] getExecutionTypes() {
            return new ProcessNodeExecutionType[]{ProcessNodeExecutionType.Automatic};
        }

        @Nonnull
        @Override
        public List<ProcessNodePort> getPorts(@Nonnull AuthoredElementValues configuration) {
            return List.of();
        }

        @Nonnull
        @Override
        public List<ProcessNodeOutput> getOutputs() {
            return outputs;
        }

        @Override
        public ProcessNodeExecutionResult init(@Nonnull ProcessNodeExecutionInitContext<AuthoredElementValues> context) {
            throw new UnsupportedOperationException("Not used in this test");
        }

        @Nonnull
        @Override
        public Optional<AssignmentContextInputElementValue> getTaskAssignmentContext(@Nonnull AuthoredElementValues configuration) {
            return Optional.ofNullable((AssignmentContextInputElementValue) configuration.getLiteral("taskAssignment"));
        }

        @Nonnull
        @Override
        public Class<AuthoredElementValues> getNodeConfigurationClass() {
            return AuthoredElementValues.class;
        }
    }
}
