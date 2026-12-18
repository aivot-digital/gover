package de.aivot.prosuna.backend.process.filters;

import de.aivot.prosuna.backend.lib.models.Filter;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentEntity;
import de.aivot.prosuna.backend.utils.specification.SpecificationBuilder;
import jakarta.annotation.Nonnull;
import org.springframework.data.jpa.domain.Specification;

import java.util.List;

public class ProcessInstanceAttachmentFilter implements Filter<ProcessInstanceAttachmentEntity> {
    private Long processInstanceId;
    private List<Long> processInstanceIds;
    private Long processInstanceTaskId;
    private String fileName;
    private String group;
    private String mimeType;
    private String uploadedByUserId;
    /** Lists the retained earlier versions of attachments instead of the current attachments. */
    private Boolean replaced;

    public static ProcessInstanceAttachmentFilter create() {
        return new ProcessInstanceAttachmentFilter();
    }

    @Nonnull
    @Override
    public Specification<ProcessInstanceAttachmentEntity> build() {
        var builder = SpecificationBuilder
                .create(ProcessInstanceAttachmentEntity.class)
                .withEquals("processInstanceId", processInstanceId)
                .withInList("processInstanceId", processInstanceIds)
                .withEquals("processInstanceTaskId", processInstanceTaskId)
                .withContains("fileName", fileName)
                .withEquals("group", group)
                .withEquals("mimeType", mimeType)
                .withEquals("uploadedByUserId", uploadedByUserId);

        // Attachments removed from an upload field are deleted when their task ends, unless they are retained.
        return Boolean.TRUE.equals(replaced)
                ? builder.withNotNull("removedAt").withEquals("retained", true).build()
                : builder.withNull("removedAt").build();
    }

    public Long getProcessInstanceId() {
        return processInstanceId;
    }

    public ProcessInstanceAttachmentFilter setProcessInstanceId(Long processInstanceId) {
        this.processInstanceId = processInstanceId;
        return this;
    }

    public List<Long> getProcessInstanceIds() {
        return processInstanceIds;
    }

    public ProcessInstanceAttachmentFilter setProcessInstanceIds(List<Long> processInstanceIds) {
        this.processInstanceIds = processInstanceIds;
        return this;
    }

    public Long getProcessInstanceTaskId() {
        return processInstanceTaskId;
    }

    public ProcessInstanceAttachmentFilter setProcessInstanceTaskId(Long processInstanceTaskId) {
        this.processInstanceTaskId = processInstanceTaskId;
        return this;
    }

    public String getFileName() {
        return fileName;
    }

    public ProcessInstanceAttachmentFilter setFileName(String fileName) {
        this.fileName = fileName;
        return this;
    }

    public String getGroup() {
        return group;
    }

    public ProcessInstanceAttachmentFilter setGroup(String group) {
        this.group = group;
        return this;
    }

    public String getMimeType() {
        return mimeType;
    }

    public ProcessInstanceAttachmentFilter setMimeType(String mimeType) {
        this.mimeType = mimeType;
        return this;
    }

    public String getUploadedByUserId() {
        return uploadedByUserId;
    }

    public ProcessInstanceAttachmentFilter setUploadedByUserId(String uploadedByUserId) {
        this.uploadedByUserId = uploadedByUserId;
        return this;
    }

    public Boolean getReplaced() {
        return replaced;
    }

    public ProcessInstanceAttachmentFilter setReplaced(Boolean replaced) {
        this.replaced = replaced;
        return this;
    }
}
