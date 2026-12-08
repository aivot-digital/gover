package de.aivot.prosuna.backend.process.models;

import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.elements.form.content.HeadlineContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.RichTextContentElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.List;

/** Confirmation for a submitted customer task action. It carries no task values or actions. */
public record ProcessNodeCustomerReceipt(@Nonnull String title, @Nonnull String text, @Nullable String additionalText) {
    public ProcessNodeCustomerReceipt(@Nonnull String title, @Nonnull String text) {
        this(title, text, null);
    }

    @Nonnull
    public GroupLayoutElement createLayout() {
        var heading = new HeadlineContentElement().setContent(title);
        heading.setId("customer-task-receipt-heading");
        var content = new RichTextContentElement().setContent(text);
        content.setId("customer-task-receipt-content");
        var layout = new GroupLayoutElement();
        layout.setId("customer-task-receipt");
        layout.addChild(heading);
        layout.addChild(content);
        if (additionalText != null && !additionalText.isBlank()) {
            var hint = new RichTextContentElement().setContent(additionalText);
            hint.setId("customer-task-receipt-hint");
            layout.addChild(hint);
        }
        return layout;
    }

    @Nonnull
    public ProcessNodeCustomerView createView() {
        return new ProcessNodeCustomerView(createLayout(), List.of(), new AuthoredElementValues(), null);
    }
}
