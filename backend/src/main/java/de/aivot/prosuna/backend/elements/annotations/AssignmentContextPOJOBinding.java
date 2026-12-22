package de.aivot.prosuna.backend.elements.annotations;

import de.aivot.prosuna.backend.elements.enums.AssignmentPurpose;
import jakarta.annotation.Nonnull;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Binds a required Personenkreis and its fixed preferences to one nullable AssignmentContextInputElementValue.
 * Pass the node layout context to ElementPOJOMapper.createFromPOJO so the picker can restrict suggestions.
 * The field is null for a hidden group or a selection deferred until runtime.
 * <pre>
 * @AssignmentContextPOJOBinding(id = "assignment_context")
 * @Nullable
 * public AssignmentContextInputElementValue assignmentContext;
 * </pre>
 * Staff tasks expose the mapped value via ProcessNodeDefinition.getTaskAssignmentContext. Use
 * AssignmentContextPreset.removeForExport for all groups containing local references.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.FIELD)
public @interface AssignmentContextPOJOBinding {
    @Nonnull
    String id();

    @Nonnull
    AssignmentPurpose purpose() default AssignmentPurpose.StaffTask;
}
