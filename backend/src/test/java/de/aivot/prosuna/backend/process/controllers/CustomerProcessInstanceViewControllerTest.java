package de.aivot.prosuna.backend.process.controllers;

import de.aivot.prosuna.backend.asset.services.AssetService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.payment.services.PaymentTaskAttemptService;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntityId;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.enums.ProcessVersionStatus;
import de.aivot.prosuna.backend.process.filters.ProcessInstanceTaskFilter;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceTaskService;
import de.aivot.prosuna.backend.process.services.ProcessService;
import de.aivot.prosuna.backend.process.services.ProcessSubmissionBindingService;
import de.aivot.prosuna.backend.process.services.ProcessVersionService;
import de.aivot.prosuna.backend.process.services.ProcessTaskPaymentService;
import de.aivot.prosuna.backend.theme.entities.ThemeEntity;
import de.aivot.prosuna.backend.theme.services.ThemeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CustomerProcessInstanceViewControllerTest {
    private static final String INSTANCE_ACCESS_KEY = "instance-access-key";
    private static final String SUBMISSION_SECRET = "submission-secret";

    private ProcessInstanceEntity instance;
    private ProcessVersionEntity processVersion;
    private ProcessEntity process;
    private UUID logoKey;
    private UUID faviconKey;
    private ProcessInstanceTaskService processInstanceTaskService;
    private ProcessSubmissionBindingService processSubmissionBindingService;
    private ProcessInstanceService processInstanceService;
    private ThemeService themeService;
    private CustomerProcessInstanceViewController controller;
    private final ProcessTaskPaymentService payments = mock(ProcessTaskPaymentService.class);
    private final PaymentTaskAttemptService paymentAttempts = mock(PaymentTaskAttemptService.class);
    private final ProcessInstanceAttachmentService attachments = mock(ProcessInstanceAttachmentService.class);

    @BeforeEach
    void setUp() throws ResponseException {
        instance = new ProcessInstanceEntity()
                .setId(42L)
                .setCaseNumber("CASE-1")
                .setAccessKey(INSTANCE_ACCESS_KEY)
                .setProcessId(7)
                .setInitialProcessVersion(3)
                .setStatus(ProcessInstanceStatus.Running);

        processVersion = new ProcessVersionEntity()
                .setProcessId(instance.getProcessId())
                .setProcessVersion(instance.getInitialProcessVersion())
                .setStatus(ProcessVersionStatus.Published)
                .setPublicTitle("Public title")
                .setAccessibilityDepartmentId(11)
                .setPrivacyDepartmentId(12)
                .setImprintDepartmentId(13);
        process = new ProcessEntity()
                .setId(instance.getProcessId())
                .setDepartmentId(20);
        logoKey = UUID.randomUUID();
        faviconKey = UUID.randomUUID();
        var resolvedTheme = new ThemeEntity(
                1,
                "Resolved theme",
                "#111111",
                "#222222",
                null,
                null,
                logoKey,
                null,
                faviconKey
        );

        processInstanceService = mock(ProcessInstanceService.class);
        when(processInstanceService.retrieveByAccessKey(INSTANCE_ACCESS_KEY))
                .thenReturn(Optional.of(instance));

        var processVersionService = mock(ProcessVersionService.class);
        when(processVersionService.retrieve(ProcessVersionEntityId.of(instance.getProcessId(), instance.getInitialProcessVersion())))
                .thenReturn(Optional.of(processVersion));

        processInstanceTaskService = mock(ProcessInstanceTaskService.class);
        processSubmissionBindingService = mock(ProcessSubmissionBindingService.class);
        var processService = mock(ProcessService.class);
        when(processService.retrieve(instance.getProcessId())).thenReturn(Optional.of(process));
        themeService = mock(ThemeService.class);
        when(themeService.resolveProcessTheme(processVersion, process.getDepartmentId())).thenReturn(resolvedTheme);
        var assetService = mock(AssetService.class);
        when(assetService.createUrl(logoKey)).thenReturn("https://assets.example/logo");
        when(assetService.createUrl(faviconKey)).thenReturn("https://assets.example/favicon");

        controller = new CustomerProcessInstanceViewController(
                processInstanceService,
                processInstanceTaskService,
                processVersionService,
                processService,
                themeService,
                assetService,
                processSubmissionBindingService, payments, paymentAttempts, attachments
        );
    }

    @Test
    void retrieveShouldSupportNonUuidProcessAccessKeys() throws ResponseException {
        var task = createTask(9L, "task-access-key");
        when(processInstanceTaskService.retrieveByProcessInstanceIdAndAccessKey(instance.getId(), "task-access-key"))
                .thenReturn(Optional.of(task));

        var response = controller.retrieve(INSTANCE_ACCESS_KEY, "task-access-key", null);

        assertEquals(processVersion.getPublicTitle(), response.title());
        assertEquals(ProcessInstanceStatus.Running, response.status());
        assertEquals("task-access-key", response.tasks().getFirst().accessKey());
        assertEquals(processVersion.getAccessibilityDepartmentId(), response.accessibilityDepartmentId());
        assertEquals(processVersion.getPrivacyDepartmentId(), response.privacyDepartmentId());
        assertEquals(processVersion.getImprintDepartmentId(), response.imprintDepartmentId());
        assertEquals("#111111", response.theme().primaryColor());
        assertEquals("https://assets.example/logo", response.theme().logoUrl());
        assertEquals("https://assets.example/logo", response.theme().logoUrlDark());
        assertEquals("https://assets.example/favicon", response.theme().faviconUrl());
        verify(themeService).resolveProcessTheme(processVersion, process.getDepartmentId());
        verify(processInstanceService).retrieveByAccessKey(INSTANCE_ACCESS_KEY);
    }

    @Test
    void retrieveShouldNotListTasksForTheInstanceAccessKeyAlone() throws ResponseException {
        var response = controller.retrieve(INSTANCE_ACCESS_KEY, null, null);

        assertTrue(response.tasks().isEmpty());
        verify(processInstanceTaskService, never()).list(any(Pageable.class), any(ProcessInstanceTaskFilter.class));
        verify(processInstanceTaskService, never()).retrieveByProcessInstanceIdAndAccessKey(anyLong(), anyString());
    }

    @Test
    void retrieveShouldOnlyListTheTaskOfThePresentedTaskAccessKey() throws ResponseException {
        var task = createTask(10L, "own-task-access-key");
        when(processInstanceTaskService.retrieveByProcessInstanceIdAndAccessKey(instance.getId(), "own-task-access-key"))
                .thenReturn(Optional.of(task));

        var response = controller.retrieve(INSTANCE_ACCESS_KEY, "own-task-access-key", null);

        assertEquals(1, response.tasks().size());
        assertEquals("own-task-access-key", response.tasks().getFirst().accessKey());
        verify(processInstanceTaskService, never()).list(any(Pageable.class), any(ProcessInstanceTaskFilter.class));
    }

    @Test
    void retrieveShouldIgnoreTaskAccessKeysOfOtherInstances() throws ResponseException {
        when(processInstanceTaskService.retrieveByProcessInstanceIdAndAccessKey(instance.getId(), "foreign-task-access-key"))
                .thenReturn(Optional.empty());

        var response = controller.retrieve(INSTANCE_ACCESS_KEY, "foreign-task-access-key", null);

        assertTrue(response.tasks().isEmpty());
    }

    @Test
    void retrieveShouldListTheFirstTaskForTheSubmittingBrowser() throws ResponseException {
        var firstTask = createTask(1L, "first-task-access-key");
        when(processSubmissionBindingService.isBound(SUBMISSION_SECRET, instance.getId())).thenReturn(true);
        when(processInstanceTaskService.list(any(Pageable.class), any(ProcessInstanceTaskFilter.class)))
                .thenReturn(new PageImpl<>(List.of(firstTask)));

        var response = controller.retrieve(INSTANCE_ACCESS_KEY, null, SUBMISSION_SECRET);

        assertEquals(1, response.tasks().size());
        assertEquals("first-task-access-key", response.tasks().getFirst().accessKey());
        verify(processInstanceTaskService).list(
                argThat((Pageable pageable) -> pageable.getPageSize() == 1 &&
                        pageable.getPageNumber() == 0 &&
                        Sort.by(Sort.Direction.ASC, "started").equals(pageable.getSort())),
                argThat((ProcessInstanceTaskFilter filter) -> instance.getId().equals(filter.getProcessInstanceId()))
        );
    }

    @Test
    void retrieveShouldListTheLatestAttemptOfTheFirstTaskForTheSubmittingBrowser() throws ResponseException {
        mockAttemptsOfTheFirstTask();

        assertEquals(List.of("third"), accessKeys(controller.retrieve(INSTANCE_ACCESS_KEY, null, SUBMISSION_SECRET)));
        // Links that participants have already received keep showing the attempt they were created for.
        assertEquals(List.of("third", "first"), accessKeys(controller.retrieve(INSTANCE_ACCESS_KEY, "first", SUBMISSION_SECRET)));
        assertEquals(List.of("first"), accessKeys(controller.retrieve(INSTANCE_ACCESS_KEY, "first", null)));
        assertEquals(List.of(), accessKeys(controller.retrieve(INSTANCE_ACCESS_KEY, null, null)));
    }

    @Test
    void retrieveShouldKeepThePaymentConfirmationOfAnEarlierAttemptOfTheFirstTask() throws ResponseException {
        var paid = mockAttemptsOfTheFirstTask();
        when(payments.hasPaymentConfirmation(instance, paid)).thenReturn(true);

        var response = controller.retrieve(INSTANCE_ACCESS_KEY, null, SUBMISSION_SECRET);

        assertEquals(List.of("third", "first"), accessKeys(response));
        assertFalse(response.tasks().getFirst().paymentConfirmationAvailable());
        assertTrue(response.tasks().getLast().paymentConfirmationAvailable());
        assertEquals(List.of("third", "first"), accessKeys(controller.retrieve(INSTANCE_ACCESS_KEY, "first", SUBMISSION_SECRET)));
    }

    /** A later element or another browser only gets the task of its own link, so it learns nothing about the paid attempt. */
    @ParameterizedTest
    @CsvSource({"AwaitingPayment,true,true", "AwaitingPayment,false,false", "Executing,true,false", "Completed,true,false"})
    void retrieveShouldReportAnEarlierPaymentWithoutTheSubmittingBrowser(ProcessTaskStatus status, boolean earlierPaid, boolean reported) throws ResponseException {
        var current = createTask(10L, "current").setStatus(status).setRestartForTaskId(9L).setPreviousProcessNodeId(5);
        when(processInstanceTaskService.retrieveByProcessInstanceIdAndAccessKey(instance.getId(), "current")).thenReturn(Optional.of(current));
        when(paymentAttempts.isPaidByEarlierAttempt(current)).thenReturn(earlierPaid);

        var tasks = controller.retrieve(INSTANCE_ACCESS_KEY, "current", null).tasks();

        assertEquals(1, tasks.size());
        assertEquals("current", tasks.getFirst().accessKey());
        assertEquals(reported, tasks.getFirst().paymentReconciliationRequired());
        assertFalse(tasks.getFirst().paymentConfirmationAvailable());
    }

    private ProcessInstanceTaskEntity mockAttemptsOfTheFirstTask() throws ResponseException {
        var first = createTask(1L, "first").setStatus(ProcessTaskStatus.Restarted);
        when(processSubmissionBindingService.isBound(SUBMISSION_SECRET, instance.getId())).thenReturn(true);
        when(processInstanceTaskService.list(any(Pageable.class), any(ProcessInstanceTaskFilter.class)))
                .thenReturn(new PageImpl<>(List.of(first)));
        when(processInstanceTaskService.retrieveNextAttempt(1L))
                .thenReturn(Optional.of(createTask(2L, "second").setStatus(ProcessTaskStatus.Restarted)));
        when(processInstanceTaskService.retrieveNextAttempt(2L)).thenReturn(Optional.of(createTask(3L, "third")));
        when(processInstanceTaskService.retrieveByProcessInstanceIdAndAccessKey(instance.getId(), "first")).thenReturn(Optional.of(first));
        return first;
    }

    private static List<String> accessKeys(CustomerProcessInstanceViewController.ProcessInstanceStatusResponse response) {
        return response.tasks().stream()
                .map(CustomerProcessInstanceViewController.ProcessInstanceTaskStatusResponse::accessKey)
                .toList();
    }

    @Test
    void retrieveShouldNotListTheFirstTaskForUnboundSubmissionSecrets() throws ResponseException {
        when(processSubmissionBindingService.isBound("other-secret", instance.getId())).thenReturn(false);

        var response = controller.retrieve(INSTANCE_ACCESS_KEY, null, "other-secret");

        assertTrue(response.tasks().isEmpty());
        verify(processInstanceTaskService, never()).list(any(Pageable.class), any(ProcessInstanceTaskFilter.class));
    }

    @Test
    void retrieveShouldListTheFirstTaskOnceIfItIsAlsoThePresentedTask() throws ResponseException {
        var firstTask = createTask(1L, "first-task-access-key");
        when(processSubmissionBindingService.isBound(SUBMISSION_SECRET, instance.getId())).thenReturn(true);
        when(processInstanceTaskService.list(any(Pageable.class), any(ProcessInstanceTaskFilter.class)))
                .thenReturn(new PageImpl<>(List.of(firstTask)));
        when(processInstanceTaskService.retrieveByProcessInstanceIdAndAccessKey(instance.getId(), "first-task-access-key"))
                .thenReturn(Optional.of(createTask(1L, "first-task-access-key")));

        var response = controller.retrieve(INSTANCE_ACCESS_KEY, "first-task-access-key", SUBMISSION_SECRET);

        assertEquals(1, response.tasks().size());
    }

    private ProcessInstanceTaskEntity createTask(Long id, String accessKey) {
        var now = Instant.now();
        return new ProcessInstanceTaskEntity(
                id,
                accessKey,
                instance.getId(),
                instance.getProcessId(),
                instance.getInitialProcessVersion(),
                11,
                null,
                null,
                null,
                ProcessTaskStatus.Completed,
                null,
                now,
                now,
                now,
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
    }

    /** A failed attempt no longer has its copy, and participants must not be offered a download that fails. */
    @ParameterizedTest
    @CsvSource({"true,false,true", "false,false,false", "true,true,false"})
    void submissionCopyIsAdvertisedWhileTheFirstTaskHasIt(boolean stored, boolean followUpTask, boolean advertised) throws Exception {
        var task = createTask(9L, "own");
        if (followUpTask) task.setPreviousProcessNodeId(10);
        when(processInstanceTaskService.retrieveByProcessInstanceIdAndAccessKey(42L, "own")).thenReturn(Optional.of(task));
        when(attachments.hasAvailableAttachmentsOfTask(9L)).thenReturn(stored);

        assertEquals(advertised, controller.retrieve(INSTANCE_ACCESS_KEY, "own", null).tasks().getFirst().submissionCopyAvailable());
    }

    @Test
    void blockedPaymentConfirmationIsAdvertisedOnlyForTheVisibleTask() throws Exception {
        instance.setStatus(ProcessInstanceStatus.Aborted);
        var own = createTask(9L, "own").setStatus(ProcessTaskStatus.Aborted);
        when(processInstanceTaskService.retrieveByProcessInstanceIdAndAccessKey(42L, "own")).thenReturn(Optional.of(own));
        when(payments.hasPaymentConfirmation(instance, own)).thenReturn(true);
        assertTrue(controller.retrieve(INSTANCE_ACCESS_KEY, "other", null).tasks().isEmpty());
        assertTrue(controller.retrieve(INSTANCE_ACCESS_KEY, "own", null).tasks().getFirst().paymentConfirmationAvailable());
        verify(payments).hasPaymentConfirmation(instance, own);
    }
}
