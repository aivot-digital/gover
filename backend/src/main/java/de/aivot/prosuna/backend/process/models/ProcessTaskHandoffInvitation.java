package de.aivot.prosuna.backend.process.models;

import de.aivot.prosuna.backend.communication.models.ByteArrayCommunicationMessageAttachment;
import de.aivot.prosuna.backend.communication.models.CommunicationMessage;
import de.aivot.prosuna.backend.communication.models.CommunicationMessageCallToAction;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Snapshot of the invitation and the assignment it belongs to. */
public record ProcessTaskHandoffInvitation(
        @Nonnull String recipientIdentityId,
        @Nonnull String accessKey,
        @Nonnull String taskLinkLabel,
        @Nonnull String nodeDataOutputKey,
        @Nonnull String subject,
        @Nonnull String body,
        @Nonnull String markdownBody,
        @Nonnull List<CommunicationMessageCallToAction> callToActions,
        @Nonnull Instant timestamp,
        @Nonnull List<Attachment> attachments,
        @Nullable String sendingUserId,
        @Nonnull Integer sendingDepartmentId,
        @Nullable Integer signatureDepartmentId,
        @Nullable String referenceId
) {
    @Nonnull
    public static ProcessTaskHandoffInvitation of(@Nonnull String recipientIdentityId, @Nonnull String accessKey,
                                                  @Nonnull String taskLinkLabel, @Nonnull String nodeDataOutputKey,
                                                  @Nonnull CommunicationMessage message) throws IOException {
        var attachments = new ArrayList<Attachment>();
        for (var attachment : message.attachments()) {
            if (attachment == null) continue;
            try (var content = attachment.getContent()) {
                if (content == null) continue;
                attachments.add(new Attachment(Objects.requireNonNullElse(attachment.getName(), ""),
                        attachment.getContentType(), content.readAllBytes()));
            }
        }
        return new ProcessTaskHandoffInvitation(recipientIdentityId, accessKey, taskLinkLabel, nodeDataOutputKey,
                message.subject(), message.body(), message.markdownBody(), List.copyOf(message.callToActions()),
                message.timestamp(), List.copyOf(attachments), message.sendingUser() == null ? null : message.sendingUser().getId(),
                message.sendingDepartment().getId(), message.signatureDepartment() == null ? null : message.signatureDepartment().getId(),
                message.referenceId());
    }

    public boolean matches(@Nonnull ProcessInstanceTaskEntity task) {
        return task.getStatus() == ProcessTaskStatus.AwaitingCustomer
                && recipientIdentityId.equals(task.getAssignedCustomerIdentityId())
                && accessKey.equals(task.getAccessKey());
    }

    public record Attachment(@Nonnull String name, @Nullable String contentType, @Nonnull byte[] bytes) {
        @Nonnull
        public ByteArrayCommunicationMessageAttachment toMessageAttachment() {
            return new ByteArrayCommunicationMessageAttachment(name, contentType, bytes);
        }
    }
}
