package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.elements.enums.InputVariableSource;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.input.InputVariableReference;
import de.aivot.prosuna.backend.elements.services.InputVariableResolver;
import de.aivot.prosuna.backend.identity.models.IdentityData;
import de.aivot.prosuna.backend.identity.models.IdentityDataMap;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentSetEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.models.ProcessSystemDataFields;

import java.util.stream.Collectors;

import de.aivot.prosuna.backend.process.repositories.ProcessInstanceAttachmentRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceAttachmentSetRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceTaskRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessNodeRepository;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ProcessDataServiceTest {
    @Test
    void downstreamNodesCanResolveExpiredPhaseWithoutChangingProcessData() {
        var instance = new ProcessInstanceEntity(
                42L, "CASE-42", "access-key", 7, 1, ProcessInstanceStatus.Running,
                null, null, List.of(), new IdentityDataMap(), Instant.now(), Instant.now(),
                null, null, Map.of(), 11, null, null);
        var node = new ProcessNodeEntity().setId(11).setProcessId(7).setDataKey("request");
        var deadlineData = new de.aivot.prosuna.backend.process.models.ProcessTaskDeadlineExceededData(
                "customer", "Kundenbearbeitung", Instant.EPOCH, Instant.EPOCH.plusSeconds(30)).toMap();
        var expiredTask = new ProcessInstanceTaskEntity().setId(20L).setProcessNodeId(11)
                .setStatus(de.aivot.prosuna.backend.process.enums.ProcessTaskStatus.DeadlineExceeded)
                .setNodeData(Map.of("_deadlineExceeded", deadlineData)).setProcessData(Map.of("existing", true));
        var nodes = mock(ProcessNodeRepository.class);
        when(nodes.findAllByProcessId(7)).thenReturn(List.of(node));
        when(nodes.findById(11)).thenReturn(Optional.of(node));
        var tasks = mock(ProcessInstanceTaskRepository.class);
        when(tasks.getLatestTasksByProcessInstanceId(42L)).thenReturn(List.of(expiredTask));

        var data = new ProcessDataService(tasks, nodes, mock(ProcessInstanceAttachmentRepository.class),
                mock(ProcessInstanceAttachmentSetRepository.class), JsonMapperTestUtils.createMapper())
                .foldProcessInstanceData(instance, 11, new ProcessInstanceTaskEntity().setId(21L));

        var result = new InputVariableResolver().resolve(new InputVariableReference(InputVariableSource.ElementData,
                "_deadlineExceeded.deadlineKey", "request"), data);
        assertEquals(new InputVariableResolver.Resolution(true, "customer"), result);
        assertEquals(Map.of("existing", true), data.get("$"));
        assertEquals(ProcessSystemDataFields.PROTECTED.stream().map(ProcessSystemDataFields.Field::path).collect(Collectors.toSet()),
                data.getProcessMetadata().keySet());
        var taskMetadata = (Map<?, ?>) data.getProcessMetadata().get("taskMetadata");
        assertEquals(ProcessSystemDataFields.ELEMENT_METADATA.stream().map(ProcessSystemDataFields.Field::path).collect(Collectors.toSet()),
                ((Map<?, ?>) taskMetadata.get("request")).keySet());
    }

    @Test
    void foldProcessInstanceData_ContinuesFromThePredecessorTaskInADirectSelfLoop() {
        var instance = new ProcessInstanceEntity(
                42L, "CASE-42", "access-key", 7, 1, ProcessInstanceStatus.Running,
                null, null, List.of(), new IdentityDataMap(), Instant.now(), Instant.now(),
                null, null, Map.of(), 11, null, null);
        var node = new ProcessNodeEntity().setId(11).setProcessId(7).setDataKey("loop");
        var predecessor = new ProcessInstanceTaskEntity().setId(20L).setProcessNodeId(11)
                .setStatus(de.aivot.prosuna.backend.process.enums.ProcessTaskStatus.Completed)
                .setNodeData(Map.of()).setProcessData(Map.of("existing", true));
        // The worker has already saved the new attempt of the same node, so it is the latest task of that node.
        var currentAttempt = new ProcessInstanceTaskEntity().setId(21L).setProcessNodeId(11)
                .setPreviousProcessInstanceTaskId(20L).setPreviousProcessNodeId(11)
                .setStatus(de.aivot.prosuna.backend.process.enums.ProcessTaskStatus.Running)
                .setNodeData(Map.of()).setProcessData(Map.of());
        var nodes = mock(ProcessNodeRepository.class);
        when(nodes.findAllByProcessId(7)).thenReturn(List.of(node));
        when(nodes.findById(11)).thenReturn(Optional.of(node));
        var tasks = mock(ProcessInstanceTaskRepository.class);
        when(tasks.getLatestTasksByProcessInstanceId(42L)).thenReturn(List.of(currentAttempt));
        when(tasks.findById(20L)).thenReturn(Optional.of(predecessor));

        var data = new ProcessDataService(tasks, nodes, mock(ProcessInstanceAttachmentRepository.class),
                mock(ProcessInstanceAttachmentSetRepository.class), JsonMapperTestUtils.createMapper())
                .foldProcessInstanceData(instance, 11, currentAttempt);

        assertEquals(Map.of("existing", true), data.get("$"));
    }

    @Test
    void foldProcessInstanceData_IncludesAttachmentSetsWithContainedAttachments() {
        var instance = new ProcessInstanceEntity(
                42L,
                "CASE-42",
                UUID.randomUUID().toString(),
                7,
                1,
                ProcessInstanceStatus.Running,
                null,
                null,
                List.of(),
                new IdentityDataMap(),
                Instant.now(),
                Instant.now(),
                null,
                null,
                Map.of("initial", "payload"),
                11,
                null,
                null
        );
        var initialNode = new ProcessNodeEntity(
                11,
                7,
                1,
                "Start",
                null,
                "start",
                "test/start",
                1,
                new AuthoredElementValues(),
                Map.of(),
                Map.of(),
                null,
                null,
                false
        );
        var attachmentSet = new ProcessInstanceAttachmentSetEntity(
                1,
                "Dokumente",
                "documents",
                42L,
                null
        );
        var taskAttachmentSet = new ProcessInstanceAttachmentSetEntity(
                2,
                "Weitere Dokumente",
                "documents",
                42L,
                99L
        );
        var firstAttachment = new ProcessInstanceAttachmentEntity(
                UUID.randomUUID(),
                "first.pdf",
                "uploaded-first.pdf",
                "person-1",
                1,
                1,
                42L,
                null,
                5,
                "/attachments/first.pdf",
                null,
                null
        );
        var thirdAttachment = new ProcessInstanceAttachmentEntity(
                UUID.randomUUID(),
                "third.pdf",
                "uploaded-third.pdf",
                "person-2",
                3,
                2,
                42L,
                99L,
                5,
                "/attachments/third.pdf",
                null,
                null
        );
        var secondAttachment = new ProcessInstanceAttachmentEntity(
                UUID.randomUUID(),
                "second.pdf",
                "uploaded-second.pdf",
                null,
                2,
                1,
                42L,
                null,
                5,
                "/attachments/second.pdf",
                null,
                null
        );

        var taskRepository = mock(ProcessInstanceTaskRepository.class);
        when(taskRepository.getLatestTasksByProcessInstanceId(42L)).thenReturn(List.of());

        var nodeRepository = mock(ProcessNodeRepository.class);
        when(nodeRepository.findAllByProcessId(7)).thenReturn(List.of(initialNode));
        when(nodeRepository.findById(11)).thenReturn(Optional.of(initialNode));

        var attachmentRepository = mock(ProcessInstanceAttachmentRepository.class);
        when(attachmentRepository.findAllByProcessInstanceId(42L)).thenReturn(List.of(secondAttachment, thirdAttachment, firstAttachment));

        var attachmentSetRepository = mock(ProcessInstanceAttachmentSetRepository.class);
        when(attachmentSetRepository.findAllByProcessInstanceId(42L)).thenReturn(List.of(attachmentSet, taskAttachmentSet));

        var currentTask = new ProcessInstanceTaskEntity().setId(99L);

        var data = new ProcessDataService(
                taskRepository,
                nodeRepository,
                attachmentRepository,
                attachmentSetRepository,
                JsonMapperTestUtils.createMapper()
        ).foldProcessInstanceData(instance, null, currentTask);

        var metadata = data.getProcessMetadata();
        assertFalse(metadata.containsKey("attachments"));
        assertEquals(42L, metadata.get("processInstanceId"));
        assertEquals(99L, metadata.get("currentTaskId"));

        @SuppressWarnings("unchecked")
        var attachmentSets = (Map<String, Object>) metadata.get("attachmentSets");
        @SuppressWarnings("unchecked")
        var documentsSet = (Map<String, Object>) attachmentSets.get("documents");
        assertEquals("Dokumente", documentsSet.get("name"));
        assertEquals("documents", documentsSet.get("dataKey"));

        @SuppressWarnings("unchecked")
        var attachments = (List<Map<String, Object>>) documentsSet.get("attachments");
        assertEquals(3, attachments.size());
        assertEquals("first.pdf", attachments.get(0).get("filename"));
        assertEquals("uploaded-first.pdf", attachments.get(0).get("originalFilename"));
        assertEquals("person-1", attachments.get(0).get("group"));
        assertNull(attachments.get(1).get("group"));
        assertEquals("/attachments/second.pdf", attachments.get(1).get("storagePathFromRoot"));
        assertEquals("third.pdf", attachments.get(2).get("filename"));
        assertEquals("uploaded-third.pdf", attachments.get(2).get("originalFilename"));
        assertEquals("person-2", attachments.get(2).get("group"));

        @SuppressWarnings("unchecked")
        var sets = (List<Map<String, Object>>) documentsSet.get("sets");
        assertEquals(2, sets.size());
        assertEquals(99L, sets.get(1).get("processInstanceTaskId"));

        @SuppressWarnings("unchecked")
        var firstSetAttachments = (List<Map<String, Object>>) sets.getFirst().get("attachments");
        assertEquals("first.pdf", firstSetAttachments.get(0).get("filename"));
        assertEquals("uploaded-first.pdf", firstSetAttachments.get(0).get("originalFilename"));
        assertEquals("person-1", firstSetAttachments.get(0).get("group"));
        assertEquals("second.pdf", firstSetAttachments.get(1).get("filename"));
    }

    /** The storage provider may refuse to delete the file of a failed attempt, so its set can remain for a while. */
    @Test
    void foldProcessInstanceData_LeavesOutSetsWhoseLastAttachmentIsBeingDeleted() {
        var instance = new ProcessInstanceEntity(
                42L, "CASE-42", "access-key", 7, 1, ProcessInstanceStatus.Running,
                null, null, List.of(), new IdentityDataMap(), Instant.now(), Instant.now(),
                null, null, Map.of(), 11, null, null);
        var node = new ProcessNodeEntity().setId(11).setProcessId(7).setDataKey("start");
        var nodes = mock(ProcessNodeRepository.class);
        when(nodes.findById(11)).thenReturn(Optional.of(node));
        var attachments = mock(ProcessInstanceAttachmentRepository.class);
        when(attachments.findAllByProcessInstanceId(42L)).thenReturn(List.of(
                attachment(1, "failed.pdf").setRemovedAt(Instant.EPOCH).setDeletionDueAt(Instant.EPOCH),
                // An upload field of an open task can still refer to this file again.
                attachment(3, "removed.pdf").setRemovedAt(Instant.EPOCH),
                attachment(4, "deleted.pdf").setRemovedAt(Instant.EPOCH).setDeletionDueAt(Instant.EPOCH),
                attachment(4, "current.pdf")));
        var sets = mock(ProcessInstanceAttachmentSetRepository.class);
        when(sets.findAllByProcessInstanceId(42L)).thenReturn(IntStream.rangeClosed(1, 4)
                .mapToObj(id -> new ProcessInstanceAttachmentSetEntity(id, "Antwort", "answer", 42L, null)).toList());

        var data = new ProcessDataService(mock(ProcessInstanceTaskRepository.class), nodes, attachments, sets, JsonMapperTestUtils.createMapper())
                .foldProcessInstanceData(instance, null, new ProcessInstanceTaskEntity().setId(99L));

        var answer = (Map<?, ?>) ((Map<?, ?>) data.getProcessMetadata().get("attachmentSets")).get("answer");
        assertEquals(List.of(2, 3, 4), ((List<?>) answer.get("sets")).stream().map(set -> ((Map<?, ?>) set).get("id")).toList());
        assertEquals(List.of("current.pdf"), ((List<?>) answer.get("attachments")).stream().map(file -> ((Map<?, ?>) file).get("filename")).toList());
    }

    private static ProcessInstanceAttachmentEntity attachment(int setId, String fileName) {
        return new ProcessInstanceAttachmentEntity(UUID.randomUUID(), fileName, fileName, null, 1, setId, 42L, null, 5, "/" + fileName, null, null);
    }

    @Test
    void foldProcessInstanceData_NormalizesIdentitiesForNestedVariableResolution() {
        var providerKey = UUID.randomUUID();
        var attributes = new HashMap<String, String>();
        attributes.put("vorname", "Ada");
        attributes.put("zusatz", null);
        var identity = new IdentityData("session", "identity", de.aivot.prosuna.backend.identity.enums.IdentityType.IdentityProvider, providerKey, "metadata", "provider-user-1", null, attributes, null, Map.of());
        var identities = new IdentityDataMap();
        identities.put("antragsteller", identity);
        var instance = new ProcessInstanceEntity(
                42L, "CASE-42", "access-key", 7, 1, ProcessInstanceStatus.Running,
                null, null, List.of(), identities, Instant.now(), Instant.now(),
                null, null, Map.of(), 11, null, null
        );
        var initialNode = new ProcessNodeEntity(
                11, 7, 1, "Start", null, "start", "test/start", 1,
                new AuthoredElementValues(), Map.of(), Map.of(), null, null, false
        );
        var nodeRepository = mock(ProcessNodeRepository.class);
        when(nodeRepository.findAllByProcessId(7)).thenReturn(List.of(initialNode));
        when(nodeRepository.findById(11)).thenReturn(Optional.of(initialNode));

        var data = new ProcessDataService(
                mock(ProcessInstanceTaskRepository.class), nodeRepository,
                mock(ProcessInstanceAttachmentRepository.class),
                mock(ProcessInstanceAttachmentSetRepository.class), JsonMapperTestUtils.createMapper()
        ).foldProcessInstanceData(instance, null, new ProcessInstanceTaskEntity().setId(99L));

        var resolver = new InputVariableResolver();
        assertEquals(new InputVariableResolver.Resolution(true, "Ada"), resolver.resolve(
                new InputVariableReference(InputVariableSource.ProtectedProcessData,
                        "identities.antragsteller.attributes.vorname", null), data));
        assertEquals(new InputVariableResolver.Resolution(true, providerKey.toString()), resolver.resolve(
                new InputVariableReference(InputVariableSource.ProtectedProcessData,
                        "identities.antragsteller.providerKey", null), data));
        assertEquals(new InputVariableResolver.Resolution(true, null), resolver.resolve(
                new InputVariableReference(InputVariableSource.ProtectedProcessData,
                        "identities.antragsteller.attributes.zusatz", null), data));
        assertEquals(new InputVariableResolver.Resolution(false, null), resolver.resolve(
                new InputVariableReference(InputVariableSource.ProtectedProcessData,
                        "identities.antragsteller.attributes.missing", null), data));
        assertSame(identity, instance.getIdentities().get("antragsteller"));
    }
}
