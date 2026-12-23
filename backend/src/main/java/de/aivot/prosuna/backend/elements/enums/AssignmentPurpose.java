package de.aivot.prosuna.backend.elements.enums;

import jakarta.annotation.Nonnull;

import java.util.List;

import static de.aivot.prosuna.backend.process.permissions.ProcessInstancePermissionProvider.*;

public enum AssignmentPurpose {
    StaffTask(List.of(PROCESS_INSTANCE_EDIT_TASK), true),
    Approval(List.of(PROCESS_INSTANCE_EDIT_TASK, PROCESS_INSTANCE_READ), true),
    ProcessInstance(List.of(PROCESS_INSTANCE_READ), false),
    ProcessInstanceAssignmentTask(List.of(PROCESS_INSTANCE_READ, PROCESS_INSTANCE_EDIT_TASK, PROCESS_INSTANCE_REASSIGN), false);

    private final List<String> permissions;
    private final boolean taskPreferences;

    AssignmentPurpose(@Nonnull List<String> permissions, boolean taskPreferences) {
        this.permissions = permissions;
        this.taskPreferences = taskPreferences;
    }

    @Nonnull
    public List<String> requiredPermissions() {
        return permissions;
    }

    public boolean supportsTaskPreferences() {
        return taskPreferences;
    }
}
