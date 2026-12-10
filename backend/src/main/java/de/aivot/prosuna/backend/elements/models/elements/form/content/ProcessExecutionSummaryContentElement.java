package de.aivot.prosuna.backend.elements.models.elements.form.content;

import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.enums.ElementType;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.Objects;

/** Read-only information about another task execution, supplied by a process node at runtime. */
public class ProcessExecutionSummaryContentElement extends BaseFormElement {
    @Nonnull
    private String title = "";
    @Nonnull
    private String markdown = "";
    @Nullable
    private String historyHref;

    public ProcessExecutionSummaryContentElement() {
        super(ElementType.ProcessExecutionSummary);
    }

    @Nonnull
    public String getTitle() {
        return title;
    }

    public ProcessExecutionSummaryContentElement setTitle(@Nonnull String title) {
        this.title = title;
        return this;
    }

    @Nonnull
    public String getMarkdown() {
        return markdown;
    }

    public ProcessExecutionSummaryContentElement setMarkdown(@Nonnull String markdown) {
        this.markdown = markdown;
        return this;
    }

    @Nullable
    public String getHistoryHref() {
        return historyHref;
    }

    public ProcessExecutionSummaryContentElement setHistoryHref(@Nullable String historyHref) {
        this.historyHref = historyHref;
        return this;
    }

    @Override
    public boolean equals(Object other) {
        if (!(other instanceof ProcessExecutionSummaryContentElement element) || !super.equals(other)) return false;
        return Objects.equals(title, element.title) && Objects.equals(markdown, element.markdown)
                && Objects.equals(historyHref, element.historyHref);
    }

    @Override
    public int hashCode() {
        return Objects.hash(super.hashCode(), title, markdown, historyHref);
    }
}
