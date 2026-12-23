package de.aivot.prosuna.backend.process.models;

import de.aivot.prosuna.backend.elements.enums.ElementDisplayContext;
import de.aivot.prosuna.backend.elements.enums.OptionsSourceType;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseInputElement;
import de.aivot.prosuna.backend.elements.models.elements.LayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.HeadlineContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.*;
import de.aivot.prosuna.backend.elements.models.elements.layout.*;
import de.aivot.prosuna.backend.elements.models.elements.steps.BaseStepElement;
import de.aivot.prosuna.backend.elements.models.elements.steps.GenericStepElement;
import de.aivot.prosuna.backend.elements.models.elements.steps.IntroductionStepElement;
import de.aivot.prosuna.backend.elements.utils.ElementStreamUtils;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.LinkedList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public record ProcessNodeDefinitionMetadata(
        @Nonnull
        List<ReusableUiDefinition> reusableUiDefinitions,
        @Nonnull
        List<ForwardedAttachmentSet> forwardedAttachmentSets,
        @Nonnull
        List<ForwardedProcessDataKey> forwardedProcessDataKeys,
        @Nonnull
        List<ForwardedIdentity> forwardedIdentities,
        @Nonnull
        List<InputVariableSuggestion> inputVariables
) {
    private static final String COMPLETE_FORM_LABEL = "Gesamtes Formular";
    private static final String INTRODUCTION_LABEL = "Allgemeine Informationen";
    private static final String FALLBACK_UI_DEFINITION_LABEL = "UI-Definition";
    private static final int MAX_ATTACHMENT_SET_DATA_KEY_LENGTH = 255;
    private static final Pattern ELEMENT_ID_PATTERN = Pattern.compile("^[a-z][a-zA-Z0-9_]*$");

    public ProcessNodeDefinitionMetadata(
            @Nonnull List<ReusableUiDefinition> reusableUiDefinitions,
            @Nonnull List<ForwardedAttachmentSet> forwardedAttachmentSets,
            @Nonnull List<ForwardedProcessDataKey> forwardedProcessDataKeys,
            @Nonnull List<ForwardedIdentity> forwardedIdentities
    ) {
        this(reusableUiDefinitions, forwardedAttachmentSets, forwardedProcessDataKeys, forwardedIdentities, new LinkedList<>());
    }

    public static ProcessNodeDefinitionMetadata empty() {
        return new ProcessNodeDefinitionMetadata(
                new LinkedList<>(),
                new LinkedList<>(),
                new LinkedList<>(),
                new LinkedList<>(),
                new LinkedList<>()
        );
    }

    public static ProcessNodeDefinitionMetadata reuse(ProcessNodeDefinitionMetadata previous) {
        return new ProcessNodeDefinitionMetadata(
                copyList(previous.reusableUiDefinitions()),
                copyList(previous.forwardedAttachmentSets()),
                copyList(previous.forwardedProcessDataKeys()),
                copyList(previous.forwardedIdentities()),
                copyList(previous.inputVariables())
        );
    }

    // Plugin providers may leave lists unset or immutable. Copies are always complete and mutable.
    @Nonnull
    private static <T> LinkedList<T> copyList(@Nullable List<T> source) {
        return source == null ? new LinkedList<>() : new LinkedList<>(source);
    }


    public ProcessNodeDefinitionMetadata addReusableUiDefinition(@Nonnull
                                                                 String label,
                                                                 @Nullable
                                                                 String subLabel,
                                                                 @Nonnull
                                                                 BaseElement uiDefinition,
                                                                 @Nonnull
                                                                 ProcessNodeEntity origin) {
        return addReusableUiDefinition(new ReusableUiDefinition(label, subLabel, uiDefinition, origin));
    }

    public ProcessNodeDefinitionMetadata addReusableUiDefinition(@Nonnull
                                                                 String label,
                                                                 @Nullable
                                                                 String subLabel,
                                                                 @Nonnull
                                                                 BaseElement uiDefinition,
                                                                 @Nonnull
                                                                 ProcessNodeEntity origin,
                                                                 @Nonnull
                                                                 ReusableUiDefinitionKind kind) {
        return addReusableUiDefinition(label, subLabel, uiDefinition, origin, kind, null);
    }

    public ProcessNodeDefinitionMetadata addReusableUiDefinition(@Nonnull
                                                                 String label,
                                                                 @Nullable
                                                                 String subLabel,
                                                                 @Nonnull
                                                                 BaseElement uiDefinition,
                                                                 @Nonnull
                                                                 ProcessNodeEntity origin,
                                                                 @Nonnull
                                                                 ReusableUiDefinitionKind kind,
                                                                 @Nullable
                                                                 String fieldId) {
        return addReusableUiDefinition(new ReusableUiDefinition(label, subLabel, uiDefinition, origin, kind, fieldId, null));
    }

    public ProcessNodeDefinitionMetadata addReusableUiDefinition(ReusableUiDefinition reusableUiDefinition) {
        reusableUiDefinitions.add(reusableUiDefinition);
        return this;
    }

    public ProcessNodeDefinitionMetadata addForwardedAttachmentSet(@Nonnull
                                                                   String dataKey,
                                                                   @Nonnull
                                                                   String label,
                                                                   @Nullable
                                                                   String subLabel,
                                                                   boolean isMultifile,
                                                                   @Nonnull
                                                                   ProcessNodeEntity origin) {
        return addForwardedAttachmentSet(new ForwardedAttachmentSet(dataKey, label, subLabel, isMultifile, origin));
    }

    public ProcessNodeDefinitionMetadata addForwardedAttachmentSet(ForwardedAttachmentSet forwardedAttachmentSet) {
        forwardedAttachmentSets.add(forwardedAttachmentSet);
        return this;
    }

    public ProcessNodeDefinitionMetadata addForwardedProcessDataKey(@Nonnull
                                                                    String processDataKey,
                                                                    @Nonnull
                                                                    String label,
                                                                    @Nullable
                                                                    String subLabel,
                                                                    @Nonnull
                                                                    ProcessNodeEntity origin) {
        return addForwardedProcessDataKey(new ForwardedProcessDataKey(processDataKey, label, subLabel, origin));
    }

    public ProcessNodeDefinitionMetadata addForwardedProcessDataKey(@Nonnull
                                                                    String processDataKey,
                                                                    @Nonnull
                                                                    String label,
                                                                    @Nullable
                                                                    String subLabel,
                                                                    @Nonnull
                                                                    ProcessNodeEntity origin,
                                                                    @Nullable
                                                                    List<ForwardedProcessDataKey.ValueOption> valueOptions) {
        return addForwardedProcessDataKey(new ForwardedProcessDataKey(processDataKey, label, subLabel, origin, valueOptions, null, null, null, null));
    }

    public ProcessNodeDefinitionMetadata addForwardedProcessDataKey(ForwardedProcessDataKey forwardedProcessDataKey) {
        forwardedProcessDataKeys.add(forwardedProcessDataKey);
        return this;
    }

    public ProcessNodeDefinitionMetadata addForwardedIdentity(@Nonnull
                                                              String identityId,
                                                              @Nonnull
                                                              String label,
                                                              @Nullable
                                                              String subLabel,
                                                              @Nonnull
                                                              List<UUID> identityProviderKeys,
                                                              @Nonnull
                                                              ProcessNodeEntity origin) {
        return addForwardedIdentity(new ForwardedIdentity(identityId, label, subLabel, identityProviderKeys, origin));
    }


    public ProcessNodeDefinitionMetadata addForwardedIdentity(ForwardedIdentity forwardedIdentity) {
        forwardedIdentities.add(forwardedIdentity);
        return this;
    }

    public ProcessNodeDefinitionMetadata addInputVariable(@Nonnull InputVariableSuggestion suggestion) {
        var alreadyPresent = inputVariables.stream().anyMatch(existing ->
                existing.source() == suggestion.source() &&
                        java.util.Objects.equals(existing.path(), suggestion.path()) &&
                        java.util.Objects.equals(existing.nodeDataKey(), suggestion.nodeDataKey())
        );
        if (!alreadyPresent) {
            inputVariables.add(suggestion);
        }
        return this;
    }

    public ProcessNodeDefinitionMetadata withLayout(@Nullable LayoutElement<?> layout, @Nonnull ProcessNodeEntity origin) {
        return withLayout(layout, origin, null);
    }

    /**
     * @param fieldId the configuration field of the origin that holds the layout. Without it, the layout can be copied
     *                but not referenced.
     */
    public ProcessNodeDefinitionMetadata withLayout(@Nullable LayoutElement<?> layout,
                                                    @Nonnull ProcessNodeEntity origin,
                                                    @Nullable String fieldId) {
        if (layout == null) {
            return this;
        }

        if (layout instanceof FormLayoutElement formLayout) {
            addCompleteFormReusableUiDefinition(formLayout, origin, fieldId);
        } else if (layout instanceof GroupLayoutElement ||
                layout instanceof StepperLayoutElement ||
                layout instanceof TabLayoutElement) {
            addCompleteUiDefinitionReusableUiDefinition((BaseElement) layout, origin, fieldId);
        }

        ElementStreamUtils.applyActionWithParents((BaseElement) layout, (parents, e) -> {
            if (e instanceof BaseInputElement<?> i && StringUtils.isNotNullOrEmpty(i.getDestinationKey())) {
                var parentDestinationKey = parents
                        .stream()
                        .filter(p -> p instanceof ReplicatingContainerLayoutElement)
                        .map(p -> (ReplicatingContainerLayoutElement) p)
                        .map(ReplicatingContainerLayoutElement::getDestinationKey)
                        .filter(StringUtils::isNotNullOrEmpty)
                        .collect(Collectors.joining("[*]."));
                if (StringUtils.isNotNullOrEmpty(parentDestinationKey)) {
                    parentDestinationKey += "[*].";
                }

                var valueOptions = getValueOptions(i);
                var codeListKey = getCodeListKey(i);

                this.addForwardedProcessDataKey(new ForwardedProcessDataKey(
                        parentDestinationKey + i.getDestinationKey(),
                        StringUtils.isNotNullOrEmpty(i.getLabel()) ? i.getLabel() : i.getId(),
                        i.getHint(),
                        origin,
                        valueOptions,
                        codeListKey,
                        codeListKey == null ? null : getCodeListValueColumnKey(i),
                        codeListKey == null ? null : getCodeListLabelColumnKey(i),
                        getCodeListValueMode(i, codeListKey),
                        i instanceof RichTextInputElement
                ));
            }

            if (e instanceof FileUploadInputElement f) {
                var attachmentSetDataKey = resolveAttachmentSetDataKey(f);
                if (attachmentSetDataKey != null) {
                    var isMultifile = Boolean.TRUE.equals(f.getIsMultifile()) ||
                            parents.stream().anyMatch(ReplicatingContainerLayoutElement.class::isInstance);

                    this.addForwardedAttachmentSet(
                            attachmentSetDataKey,
                            StringUtils.isNotNullOrEmpty(f.getLabel()) ? f.getLabel() : attachmentSetDataKey,
                            f.getHint(),
                            isMultifile,
                            origin
                    );
                }
            }

            if (e instanceof BaseStepElement step) {
                var kind = resolveReusableUiDefinitionKind(parents);
                if (kind != null) {
                    var group = createReusableGroupForStep(step);
                    if (group != null) {
                        this.addReusableUiDefinition(Objects.requireNonNull(group.getName()), null, group, origin, kind, fieldId);
                    }
                }
            }
        });

        return this;
    }

    private @Nullable List<ForwardedProcessDataKey.ValueOption> getValueOptions(BaseInputElement<?> i) {
        List<ForwardedProcessDataKey.ValueOption> valueOptions = switch (i) {
            case SelectInputElement s -> {
                var os = s.getOptionsSource();
                if (os == null) {
                    os = OptionsSourceType.Manual;
                }

                yield switch (os) {
                    case Manual -> s
                            .getOptions() == null ? null : s
                            .getOptions()
                            .stream()
                            .filter(o -> o.getValue() != null && o.getLabel() != null)
                            .map(o -> new ForwardedProcessDataKey.ValueOption(o.getValue(), o.getLabel()))
                            .toList();
                    case CodeList -> null;
                };
            }
            case MultiCheckboxInputElement m -> {
                var os = m.getOptionsSource();
                if (os == null) {
                    os = OptionsSourceType.Manual;
                }

                yield switch (os) {
                    case Manual -> m.getOptions() == null ? null : m
                            .getOptions()
                            .stream()
                            .filter(o -> o.getValue() != null && o.getLabel() != null)
                            .map(o -> new ForwardedProcessDataKey.ValueOption(o.getValue(), o.getLabel()))
                            .toList();
                    case CodeList -> null;
                };
            }
            case ChipInputElement c -> {
                var os = c.getOptionsSource();
                if (os == null) {
                    os = OptionsSourceType.Manual;
                }

                yield switch (os) {
                    case Manual -> c.getSuggestions() == null ? null : c
                            .getSuggestions()
                            .stream()
                            .filter(Objects::nonNull)
                            .map(s -> new ForwardedProcessDataKey.ValueOption(s, s))
                            .toList();
                    case CodeList -> null;
                };
            }
            default -> null;
        };

        return valueOptions;
    }

    private static @Nullable String getCodeListKey(@Nonnull BaseInputElement<?> i) {
        var codeListKey = switch (i) {
            case SelectInputElement s when s.getOptionsSource() == OptionsSourceType.CodeList -> s.getCodeListKey();
            case MultiCheckboxInputElement m when m.getOptionsSource() == OptionsSourceType.CodeList -> m.getCodeListKey();
            case ChipInputElement c when c.getOptionsSource() == OptionsSourceType.CodeList -> c.getCodeListKey();
            default -> null;
        };

        return StringUtils.toNullableTrimmedString(codeListKey);
    }

    private static @Nullable String getCodeListValueColumnKey(@Nonnull BaseInputElement<?> i) {
        return switch (i) {
            case SelectInputElement s -> StringUtils.toNullableTrimmedString(s.getCodeListValueColumnKey());
            case MultiCheckboxInputElement m -> StringUtils.toNullableTrimmedString(m.getCodeListValueColumnKey());
            // Chip inputs store the text of their suggestion column.
            case ChipInputElement c -> StringUtils.toNullableTrimmedString(c.getCodeListLabelColumnKey());
            default -> null;
        };
    }

    private static @Nullable String getCodeListLabelColumnKey(@Nonnull BaseInputElement<?> i) {
        return switch (i) {
            case SelectInputElement s -> StringUtils.toNullableTrimmedString(s.getCodeListLabelColumnKey());
            case MultiCheckboxInputElement m -> StringUtils.toNullableTrimmedString(m.getCodeListLabelColumnKey());
            case ChipInputElement c -> StringUtils.toNullableTrimmedString(c.getCodeListLabelColumnKey());
            default -> null;
        };
    }

    private static @Nullable ForwardedProcessDataKey.CodeListValueMode getCodeListValueMode(@Nonnull BaseInputElement<?> i,
                                                                                             @Nullable String codeListKey) {
        if (codeListKey == null) {
            return null;
        }

        // Chip inputs store plain strings, so they keep the label of the selected code list item instead of its value.
        return i instanceof ChipInputElement
                ? ForwardedProcessDataKey.CodeListValueMode.LabelOnly
                : ForwardedProcessDataKey.CodeListValueMode.ValueAndLabel;
    }

    private void addCompleteFormReusableUiDefinition(@Nonnull FormLayoutElement formLayout,
                                                     @Nonnull ProcessNodeEntity origin,
                                                     @Nullable String fieldId) {
        var group = createReusableGroupForForm(formLayout);
        if (group.getChildren().isEmpty()) {
            return;
        }

        var introduction = formLayout.getIntroductionStep();
        var description = introduction != null && !introduction.getChildren().isEmpty()
                ? (group.getChildren().size() == 1 ? "Eigene Elemente aus " : "Alle Standardabschnitte und eigene Elemente aus ")
                        + StringUtils.quote(INTRODUCTION_LABEL) + "."
                : null;
        this.addReusableUiDefinition(
                COMPLETE_FORM_LABEL,
                description,
                group,
                origin,
                ReusableUiDefinitionKind.CompleteForm,
                fieldId
        );
    }

    private void addCompleteUiDefinitionReusableUiDefinition(@Nonnull BaseElement uiDefinition,
                                                             @Nonnull ProcessNodeEntity origin,
                                                             @Nullable String fieldId) {
        if (!(uiDefinition instanceof LayoutElement<?> layout) || layout.getChildren().isEmpty()) {
            return;
        }

        this.addReusableUiDefinition(
                StringUtils.isNotNullOrEmpty(uiDefinition.getName()) ? uiDefinition.getName() : FALLBACK_UI_DEFINITION_LABEL,
                null,
                uiDefinition,
                origin,
                ReusableUiDefinitionKind.UiDefinition,
                fieldId
        );
    }

    @Nullable
    private static ReusableUiDefinitionKind resolveReusableUiDefinitionKind(@Nonnull List<BaseElement> parents) {
        if (parents.isEmpty()) {
            return null;
        }

        return switch (parents.getLast()) {
            case FormLayoutElement ignored -> ReusableUiDefinitionKind.FormSection;
            case StepperLayoutElement ignored -> ReusableUiDefinitionKind.StepperSection;
            case TabLayoutElement ignored -> ReusableUiDefinitionKind.Tab;
            default -> null;
        };
    }

    /**
     * Creates a group with the sections of the form. The IDs only depend on the form, because references to the form
     * store the ID of the selected element.
     */
    @Nonnull
    public static GroupLayoutElement createReusableGroupForForm(@Nonnull FormLayoutElement formLayout) {
        var stepGroups = new LinkedList<BaseFormElement>();
        for (var child : formLayout.getChildren()) {
            var stepGroup = createReusableGroupForStep(child);
            if (stepGroup != null) {
                // The fields used by the rule are usually part of the form, unlike for a single section.
                stepGroup.setVisibility(child.getVisibility());
                stepGroups.add(stepGroup);
            }
        }

        var group = new GroupLayoutElement();
        group.setId(resolveElementId(formLayout.getId(), "gp"));
        group.setName(COMPLETE_FORM_LABEL);
        group.setChildren(stepGroups);
        return group;
    }

    @Nullable
    private static GroupLayoutElement createReusableGroupForStep(@Nonnull BaseStepElement step) {
        var group = new GroupLayoutElement();
        String title;
        List<BaseFormElement> elements;
        if (step instanceof GenericStepElement section) {
            group.setId(resolveElementId(section.getId(), "gp"));
            title = section.getResolvedTitle();
            elements = section.getChildren();
        } else if (step instanceof IntroductionStepElement introduction && !introduction.getChildren().isEmpty()) {
            // Only authored children are reusable. The step ID itself holds the privacy acknowledgement.
            group.setId(createElementId(introduction.getId(), "gp"));
            title = INTRODUCTION_LABEL;
            elements = introduction.getChildren();
        } else {
            return null;
        }
        group.setName(title);

        var headline = new HeadlineContentElement().setOrigin(HeadlineContentElement.Origin.FormSection);
        headline.setId(createElementId(group.getId(), "hd"));
        headline.setContent(title);

        var children = new LinkedList<BaseFormElement>();
        children.add(headline);
        children.addAll(elements);
        group.setChildren(children);

        return group;
    }

    @Nonnull
    private static String resolveElementId(@Nullable String candidate, @Nonnull String prefix) {
        if (candidate != null && ELEMENT_ID_PATTERN.matcher(candidate).matches()) {
            return candidate;
        }

        return createElementId(candidate, prefix);
    }

    @Nonnull
    private static String createElementId(@Nullable String candidate, @Nonnull String prefix) {
        return prefix + "_" + (candidate == null ? "" : candidate.replaceAll("[^a-zA-Z0-9_]", "_"));
    }

    @Nullable
    private static String resolveAttachmentSetDataKey(@Nonnull FileUploadInputElement element) {
        var sourceKey = StringUtils.toNullableTrimmedString(element.getDestinationKey());
        if (sourceKey == null) {
            sourceKey = StringUtils.toNullableTrimmedString(element.getId());
        }

        if (sourceKey == null) {
            return null;
        }

        var dataKey = sourceKey.replace('.', '_');
        return dataKey.length() > MAX_ATTACHMENT_SET_DATA_KEY_LENGTH ? null : dataKey;
    }

    public record ReusableUiDefinition(
            @Nonnull
            String label,
            @Nullable
            String subLabel,
            @Nonnull
            BaseElement uiDefinition,
            @Nonnull
            ProcessNodeEntity origin,
            @Nonnull
            ReusableUiDefinitionKind kind,
            @Nullable
            String fieldId,
            // Audience of the configuration field. Set by the process node service, so providers do not need to pass it.
            @Nullable
            ElementDisplayContext displayContext
    ) {
        public ReusableUiDefinition(@Nonnull String label,
                                    @Nullable String subLabel,
                                    @Nonnull BaseElement uiDefinition,
                                    @Nonnull ProcessNodeEntity origin) {
            this(label, subLabel, uiDefinition, origin, ReusableUiDefinitionKind.UiDefinition, null, null);
        }

        @Nonnull
        public ReusableUiDefinition withDisplayContext(@Nullable ElementDisplayContext displayContext) {
            return new ReusableUiDefinition(label, subLabel, uiDefinition, origin, kind, fieldId, displayContext);
        }
    }

    public enum ReusableUiDefinitionKind {
        CompleteForm,
        FormSection,
        UiDefinition,
        StepperSection,
        Tab
    }

    public record ForwardedAttachmentSet(
            @Nonnull
            String dataKey,
            @Nonnull
            String label,
            @Nullable
            String subLabel,
            boolean isMultifile,
            @Nonnull
            ProcessNodeEntity origin
    ) {
    }

    public record ForwardedProcessDataKey(
            @Nonnull
            String processDataKey,
            @Nonnull
            String label,
            @Nullable
            String subLabel,
            @Nonnull
            ProcessNodeEntity origin,
            @Nullable
            List<ValueOption> valueOptions,
            // Set instead of valueOptions when the options come from a code list. Clients load the options of the
            // given columns themselves and use codeListValueMode to determine what the process data contains.
            @Nullable
            String codeListKey,
            @Nullable
            String codeListValueColumnKey,
            @Nullable
            String codeListLabelColumnKey,
            @Nullable
            CodeListValueMode codeListValueMode,
            // Values of Markdown inputs, which the variable picker inserts as plain text unless they keep their formatting.
            boolean markdown,
            // Standalone TypeScript type expression of the value, if known. The code editor uses it for IntelliSense.
            @Nullable
            String typeDefinition
    ) {
        public ForwardedProcessDataKey(@Nonnull String processDataKey,
                                       @Nonnull String label,
                                       @Nullable String subLabel,
                                       @Nonnull ProcessNodeEntity origin,
                                       @Nullable List<ValueOption> valueOptions,
                                       @Nullable String codeListKey,
                                       @Nullable String codeListValueColumnKey,
                                       @Nullable String codeListLabelColumnKey,
                                       @Nullable CodeListValueMode codeListValueMode,
                                       boolean markdown) {
            this(processDataKey, label, subLabel, origin, valueOptions, codeListKey, codeListValueColumnKey,
                    codeListLabelColumnKey, codeListValueMode, markdown, null);
        }

        public ForwardedProcessDataKey(@Nonnull String processDataKey,
                                       @Nonnull String label,
                                       @Nullable String subLabel,
                                       @Nonnull ProcessNodeEntity origin) {
            this(processDataKey, label, subLabel, origin, null, null, null, null, null, false);
        }

        public ForwardedProcessDataKey(@Nonnull String processDataKey,
                                       @Nonnull String label,
                                       @Nullable String subLabel,
                                       @Nonnull ProcessNodeEntity origin,
                                       @Nullable List<ValueOption> valueOptions,
                                       @Nullable String codeListKey,
                                       @Nullable String codeListValueColumnKey,
                                       @Nullable String codeListLabelColumnKey,
                                       @Nullable CodeListValueMode codeListValueMode) {
            this(processDataKey, label, subLabel, origin, valueOptions, codeListKey, codeListValueColumnKey,
                    codeListLabelColumnKey, codeListValueMode, false);
        }

        public record ValueOption(
                @Nonnull
                String value,
                @Nonnull
                String label
        ) {
        }

        public enum CodeListValueMode {
            // The process data contains the cell of the value column; the label column is used for display.
            ValueAndLabel,
            // The process data contains the cell of the label column itself.
            LabelOnly
        }
    }

    public record ForwardedIdentity(
            @Nonnull
            String identityId,
            @Nonnull
            String label,
            @Nullable
            String subLabel,
            @Nonnull
            List<UUID> identityProviderKeys,
            @Nonnull
            ProcessNodeEntity origin
    ) {
    }
}
