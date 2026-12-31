package de.aivot.prosuna.backend.elements.models.elements.layout;

import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseInputElement;
import de.aivot.prosuna.backend.elements.models.elements.LayoutElement;
import de.aivot.prosuna.backend.enums.ElementType;
import de.aivot.prosuna.backend.exceptions.ValidationException;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.LinkedList;
import java.util.List;
import java.util.Objects;

/**
 * Frames the elements that somebody reviews and takes the review status as its value, for example whether a value is
 * correct. Its children are ordinary elements with their own values.
 * <p>
 * Only process nodes create this element. Authors cannot add it to forms, so it has no editor.
 */
public class ReviewFrameLayoutElement extends BaseInputElement<String> implements LayoutElement<BaseFormElement> {
    @Nullable
    private List<ReviewFrameStatus> options;

    /** The status while no option is selected. */
    @Nullable
    private ReviewFrameStatus pending;

    /** Shows the label of the status next to its icon, for devices without tooltips. */
    @Nullable
    private Boolean showStatusLabel;

    /** General guidance for handling this field. */
    @Nullable
    private String instruction;

    /** A field-specific request, separate from the general instructions for the field type. */
    @Nullable
    private String request;

    /** The participant's comment on this field at the last handover, shown to staff. */
    @Nullable
    private String participantComment;

    @Nullable
    private List<ReviewFrameHistoryEntry> history;

    /** Optional Markdown for frames without structured history. */
    @Nullable
    private String details;

    @Nullable
    private String detailsTitle;

    @Nonnull
    private List<BaseFormElement> children = new LinkedList<>();

    public ReviewFrameLayoutElement() {
        super(ElementType.ReviewFrame);
    }

    @Nullable
    @Override
    public String formatValue(@Nullable Object value) {
        return value == null ? null : value.toString();
    }

    @Override
    public void performValidation(@Nullable String value) throws ValidationException {
        if (options == null || options.stream().noneMatch(option -> Objects.equals(option.value(), value))) {
            throw new ValidationException(this, "Ungültige Auswahl: " + value);
        }
    }

    // region Hash & Equals

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        if (!super.equals(o)) return false;
        ReviewFrameLayoutElement that = (ReviewFrameLayoutElement) o;
        return Objects.equals(options, that.options)
                && Objects.equals(pending, that.pending)
                && Objects.equals(showStatusLabel, that.showStatusLabel)
                && Objects.equals(instruction, that.instruction)
                && Objects.equals(request, that.request)
                && Objects.equals(participantComment, that.participantComment)
                && Objects.equals(history, that.history)
                && Objects.equals(details, that.details)
                && Objects.equals(detailsTitle, that.detailsTitle)
                && Objects.equals(children, that.children);
    }

    @Override
    public int hashCode() {
        return Objects.hash(super.hashCode(), options, pending, showStatusLabel, instruction, request, participantComment, history, details, detailsTitle, children);
    }

    // endregion

    // region Getters & Setters

    @Nullable
    public List<ReviewFrameStatus> getOptions() {
        return options;
    }

    @Nonnull
    public ReviewFrameLayoutElement setOptions(@Nullable List<ReviewFrameStatus> options) {
        this.options = options;
        return this;
    }

    @Nullable
    public ReviewFrameStatus getPending() {
        return pending;
    }

    @Nonnull
    public ReviewFrameLayoutElement setPending(@Nullable ReviewFrameStatus pending) {
        this.pending = pending;
        return this;
    }

    @Nullable
    public Boolean getShowStatusLabel() {
        return showStatusLabel;
    }

    @Nonnull
    public ReviewFrameLayoutElement setShowStatusLabel(@Nullable Boolean showStatusLabel) {
        this.showStatusLabel = showStatusLabel;
        return this;
    }

    @Nullable
    public String getInstruction() {
        return instruction;
    }

    @Nonnull
    public ReviewFrameLayoutElement setInstruction(@Nullable String instruction) {
        this.instruction = instruction;
        return this;
    }

    @Nullable
    public String getRequest() {
        return request;
    }

    @Nonnull
    public ReviewFrameLayoutElement setRequest(@Nullable String request) {
        this.request = request;
        return this;
    }

    @Nullable
    public String getParticipantComment() {
        return participantComment;
    }

    @Nonnull
    public ReviewFrameLayoutElement setParticipantComment(@Nullable String participantComment) {
        this.participantComment = participantComment;
        return this;
    }

    @Nullable
    public List<ReviewFrameHistoryEntry> getHistory() {
        return history;
    }

    @Nonnull
    public ReviewFrameLayoutElement setHistory(@Nullable List<ReviewFrameHistoryEntry> history) {
        this.history = history;
        return this;
    }

    @Nullable
    public String getDetails() {
        return details;
    }

    @Nonnull
    public ReviewFrameLayoutElement setDetails(@Nullable String details) {
        this.details = details;
        return this;
    }

    @Nullable
    public String getDetailsTitle() {
        return detailsTitle;
    }

    @Nonnull
    public ReviewFrameLayoutElement setDetailsTitle(@Nullable String detailsTitle) {
        this.detailsTitle = detailsTitle;
        return this;
    }

    @Nonnull
    @Override
    public List<BaseFormElement> getChildren() {
        return children;
    }

    @Nonnull
    @Override
    public ReviewFrameLayoutElement setChildren(@Nullable List<BaseFormElement> children) {
        this.children = children == null ? new LinkedList<>() : children;
        return this;
    }

    // endregion
}
