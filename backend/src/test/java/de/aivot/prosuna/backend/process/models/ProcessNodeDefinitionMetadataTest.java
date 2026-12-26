package de.aivot.prosuna.backend.process.models;

import de.aivot.prosuna.backend.elements.enums.SelectInputPresentation;
import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.enums.OptionsSourceType;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.HeadlineContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.ChipInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.FileUploadInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.RichTextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElementOption;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.FormLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.StepperLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.TabLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.steps.GenericStepElement;
import de.aivot.prosuna.backend.elements.models.elements.steps.IntroductionStepElement;
import de.aivot.prosuna.backend.elements.models.elements.steps.SubmitStepElement;
import de.aivot.prosuna.backend.elements.models.elements.steps.SummaryStepElement;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinitionMetadata.ForwardedProcessDataKey.CodeListValueMode;
import org.junit.jupiter.api.Test;

import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProcessNodeDefinitionMetadataTest {
    @Test
    void withLayout_ShouldUseBracketWildcardsForNestedReplicatingContainers() {
        var field = textInput("name");
        field.setDestinationKey("value");
        var inner = new ReplicatingContainerLayoutElement();
        inner.setId("inner");
        inner.setDestinationKey("addresses");
        inner.setChildren(List.of(field));
        var outer = new ReplicatingContainerLayoutElement();
        outer.setId("outer");
        outer.setDestinationKey("people");
        outer.setChildren(List.of(inner));
        var root = new GroupLayoutElement();
        root.setId("root");
        root.setChildren(List.of(outer));

        var keys = ProcessNodeDefinitionMetadata.empty().withLayout(root, origin())
                .forwardedProcessDataKeys().stream().map(ProcessNodeDefinitionMetadata.ForwardedProcessDataKey::processDataKey).toList();
        assertTrue(keys.contains("people[*].addresses[*].value"));
    }

    @Test
    void withLayout_ShouldMarkValuesOfMarkdownInputs() {
        var name = textInput("name");
        name.setDestinationKey("name");
        var message = new RichTextInputElement();
        message.setId("message");
        message.setDestinationKey("message");
        var root = new GroupLayoutElement();
        root.setId("root");
        root.setChildren(List.of(name, message));

        var markdownByKey = ProcessNodeDefinitionMetadata.empty().withLayout(root, origin())
                .forwardedProcessDataKeys()
                .stream()
                .collect(Collectors.toMap(
                        ProcessNodeDefinitionMetadata.ForwardedProcessDataKey::processDataKey,
                        ProcessNodeDefinitionMetadata.ForwardedProcessDataKey::markdown
                ));

        assertEquals(Map.of("name", false, "message", true), markdownByKey);
    }

    private static final Pattern ELEMENT_ID_PATTERN = Pattern.compile("^[a-z][a-zA-Z0-9_]*$");

    @Test
    void withLayout_ShouldExposeStableIdsAndTheFieldOfReferencedForms() {
        var formLayout = new FormLayoutElement();
        formLayout.setId("7c9e6679-7425-40de-944b-e07fc1f90ae7");
        formLayout.setChildren(List.of(step("st_person", "Personendaten", textInput("tx_name"))));

        var first = ProcessNodeDefinitionMetadata.empty().withLayout(formLayout, origin(), "formLayout").reusableUiDefinitions().getFirst();
        var second = ProcessNodeDefinitionMetadata.empty().withLayout(formLayout, origin(), "formLayout").reusableUiDefinitions().getFirst();

        assertEquals("formLayout", first.fieldId());
        assertEquals("gp_7c9e6679_7425_40de_944b_e07fc1f90ae7", first.uiDefinition().getId());
        assertEquals(first.uiDefinition(), second.uiDefinition());
    }

    @Test
    void includesOnlyCustomIntroductionElementsInTheWholeFormAndTheIndividualSection() {
        var field = textInput("tx_reference");
        field.setDestinationKey("reference");
        var nested = group("gp_details", field);
        var introduction = new IntroductionStepElement().setPrivacyText("Nur im Formular").setExpectedCosts("10 EUR");
        introduction.setId("in_intro");
        introduction.setChildren(List.of(nested));
        var form = new FormLayoutElement();
        form.setId("rt_form");
        form.setChildren(List.of(introduction, step("st_person", "Person", textInput("tx_name")),
                new SummaryStepElement(), new SubmitStepElement()));

        var metadata = ProcessNodeDefinitionMetadata.empty().withLayout(form, origin(), "formLayout");
        var definitions = metadata.reusableUiDefinitions();
        assertEquals(List.of("Gesamtes Formular", "Allgemeine Informationen", "Person"),
                definitions.stream().map(ProcessNodeDefinitionMetadata.ReusableUiDefinition::label).toList());
        assertEquals("Alle Standardabschnitte und eigene Elemente aus „Allgemeine Informationen“.", definitions.getFirst().subLabel());
        var complete = assertInstanceOf(GroupLayoutElement.class, definitions.getFirst().uiDefinition());
        assertEquals(2, complete.getChildren().size());
        var section = definitions.get(1);
        assertEquals(ProcessNodeDefinitionMetadata.ReusableUiDefinitionKind.FormSection, section.kind());
        assertEquals("formLayout", section.fieldId());
        var group = assertInstanceOf(GroupLayoutElement.class, section.uiDefinition());
        assertEquals(group, complete.getChildren().getFirst());
        assertSectionHeadline(group, "Allgemeine Informationen");
        assertEquals(2, group.getChildren().size());
        assertSame(nested, group.getChildren().getLast());
        assertEquals("reference", metadata.forwardedProcessDataKeys().getFirst().processDataKey());
    }

    @Test
    void skipsBuiltInIntroductionContentButReusesEvenASingleDisplayElement() {
        var introduction = new IntroductionStepElement().setPrivacyText("Datenschutz").setTeaserText("Einleitung");
        introduction.setId("in_intro");
        var form = new FormLayoutElement();
        form.setId("rt_form");
        form.setChildren(List.of(introduction, new SummaryStepElement(), new SubmitStepElement()));
        assertTrue(ProcessNodeDefinitionMetadata.empty().withLayout(form, origin()).reusableUiDefinitions().isEmpty());

        var heading = new HeadlineContentElement();
        heading.setId("hd_info");
        heading.setContent("Hinweise zur Antragstellung");
        introduction.setChildren(List.of(heading));
        var definitions = ProcessNodeDefinitionMetadata.empty().withLayout(form, origin(), "formLayout").reusableUiDefinitions();
        assertEquals(2, definitions.size());
        assertEquals("Eigene Elemente aus „Allgemeine Informationen“.", definitions.getFirst().subLabel());
        var section = assertInstanceOf(GroupLayoutElement.class, definitions.getLast().uiDefinition());
        assertSectionHeadline(section, "Allgemeine Informationen");
        assertEquals(List.of(section.getChildren().getFirst(), heading), section.getChildren());
        assertNull(heading.getOrigin());
    }

    @Test
    void withLayout_ShouldExposeCompleteFormAndIndividualSectionsAsReusableUiDefinitions() {
        var formLayout = new FormLayoutElement();
        formLayout.setId("rt_form");
        formLayout.setChildren(List.of(
                step("st_person", "Personendaten", textInput("tx_name")),
                step("st_unnamed", null, textInput("tx_note"))
        ));

        var metadata = ProcessNodeDefinitionMetadata
                .empty()
                .withLayout(formLayout, origin());

        assertEquals(3, metadata.reusableUiDefinitions().size());

        var completeFormDefinition = metadata.reusableUiDefinitions().get(0);
        assertEquals("Gesamtes Formular", completeFormDefinition.label());
        assertEquals(
                ProcessNodeDefinitionMetadata.ReusableUiDefinitionKind.CompleteForm,
                completeFormDefinition.kind()
        );

        var completeFormGroup = assertInstanceOf(GroupLayoutElement.class, completeFormDefinition.uiDefinition());
        assertEquals("Gesamtes Formular", completeFormGroup.getName());
        assertValidElementId(completeFormGroup.getId());
        assertEquals(2, completeFormGroup.getChildren().size());

        var firstSectionGroup = assertInstanceOf(GroupLayoutElement.class, completeFormGroup.getChildren().get(0));
        assertEquals("Personendaten", firstSectionGroup.getName());
        assertSectionHeadline(firstSectionGroup, "Personendaten");

        var secondSectionGroup = assertInstanceOf(GroupLayoutElement.class, completeFormGroup.getChildren().get(1));
        assertEquals("Unbenannter Abschnitt", secondSectionGroup.getName());
        assertSectionHeadline(secondSectionGroup, "Unbenannter Abschnitt");

        var namedSectionDefinition = metadata.reusableUiDefinitions().get(1);
        assertEquals("Personendaten", namedSectionDefinition.label());
        assertEquals(
                ProcessNodeDefinitionMetadata.ReusableUiDefinitionKind.FormSection,
                namedSectionDefinition.kind()
        );
        var namedSectionGroup = assertInstanceOf(GroupLayoutElement.class, namedSectionDefinition.uiDefinition());
        assertEquals("Personendaten", namedSectionGroup.getName());
        assertSectionHeadline(namedSectionGroup, "Personendaten");

        var unnamedSectionDefinition = metadata.reusableUiDefinitions().get(2);
        assertEquals("Unbenannter Abschnitt", unnamedSectionDefinition.label());
        assertEquals(
                ProcessNodeDefinitionMetadata.ReusableUiDefinitionKind.FormSection,
                unnamedSectionDefinition.kind()
        );
        var unnamedSectionGroup = assertInstanceOf(GroupLayoutElement.class, unnamedSectionDefinition.uiDefinition());
        assertEquals("Unbenannter Abschnitt", unnamedSectionGroup.getName());
        assertSectionHeadline(unnamedSectionGroup, "Unbenannter Abschnitt");
    }

    @Test
    void withLayout_ShouldExposeRootGroupLayoutsFromNonFormUiDefinitions() {
        var groupLayout = new GroupLayoutElement();
        groupLayout.setId("gp_task");
        groupLayout.setName("Aufgabendaten");
        groupLayout.setChildren(new LinkedList<>(List.of(textInput("tx_task"))));

        var metadata = ProcessNodeDefinitionMetadata
                .empty()
                .withLayout(groupLayout, origin());

        assertEquals(1, metadata.reusableUiDefinitions().size());

        var reusableUiDefinition = metadata.reusableUiDefinitions().get(0);
        assertEquals("Aufgabendaten", reusableUiDefinition.label());
        assertEquals(
                ProcessNodeDefinitionMetadata.ReusableUiDefinitionKind.UiDefinition,
                reusableUiDefinition.kind()
        );
        assertInstanceOf(GroupLayoutElement.class, reusableUiDefinition.uiDefinition());
    }

    @Test
    void withLayout_ShouldExposeCompleteStepperAndIndividualSectionsAsReusableUiDefinitions() {
        var stepperLayout = new StepperLayoutElement();
        stepperLayout.setId("sp_task");
        stepperLayout.setName("Aufgabenbearbeitung");
        stepperLayout.setChildren(List.of(
                step("st_data", "Daten", textInput("tx_data")),
                step("st_review", "Prüfung", textInput("tx_review"))
        ));

        var metadata = ProcessNodeDefinitionMetadata
                .empty()
                .withLayout(stepperLayout, origin());

        assertEquals(3, metadata.reusableUiDefinitions().size());

        var completeDefinition = metadata.reusableUiDefinitions().get(0);
        assertEquals("Aufgabenbearbeitung", completeDefinition.label());
        assertEquals(
                ProcessNodeDefinitionMetadata.ReusableUiDefinitionKind.UiDefinition,
                completeDefinition.kind()
        );
        assertSame(stepperLayout, completeDefinition.uiDefinition());

        var firstSectionDefinition = metadata.reusableUiDefinitions().get(1);
        assertEquals("Daten", firstSectionDefinition.label());
        assertEquals(
                ProcessNodeDefinitionMetadata.ReusableUiDefinitionKind.StepperSection,
                firstSectionDefinition.kind()
        );
        assertSectionHeadline(
                assertInstanceOf(GroupLayoutElement.class, firstSectionDefinition.uiDefinition()),
                "Daten"
        );

        var secondSectionDefinition = metadata.reusableUiDefinitions().get(2);
        assertEquals("Prüfung", secondSectionDefinition.label());
        assertEquals(
                ProcessNodeDefinitionMetadata.ReusableUiDefinitionKind.StepperSection,
                secondSectionDefinition.kind()
        );
    }

    @Test
    void withLayout_ShouldExposeCompleteTabLayoutAndIndividualTabsAsReusableUiDefinitions() {
        var tabLayout = new TabLayoutElement();
        tabLayout.setId("tb_task");
        tabLayout.setName("Falldetails");
        tabLayout.setChildren(List.of(
                step("st_master", "Stammdaten", textInput("tx_master")),
                step("st_history", null, textInput("tx_history"))
        ));

        var metadata = ProcessNodeDefinitionMetadata
                .empty()
                .withLayout(tabLayout, origin());

        assertEquals(3, metadata.reusableUiDefinitions().size());

        var completeDefinition = metadata.reusableUiDefinitions().get(0);
        assertEquals("Falldetails", completeDefinition.label());
        assertEquals(
                ProcessNodeDefinitionMetadata.ReusableUiDefinitionKind.UiDefinition,
                completeDefinition.kind()
        );
        assertSame(tabLayout, completeDefinition.uiDefinition());

        var namedTabDefinition = metadata.reusableUiDefinitions().get(1);
        assertEquals("Stammdaten", namedTabDefinition.label());
        assertEquals(
                ProcessNodeDefinitionMetadata.ReusableUiDefinitionKind.Tab,
                namedTabDefinition.kind()
        );
        assertSectionHeadline(
                assertInstanceOf(GroupLayoutElement.class, namedTabDefinition.uiDefinition()),
                "Stammdaten"
        );

        var unnamedTabDefinition = metadata.reusableUiDefinitions().get(2);
        assertEquals("Unbenannter Abschnitt", unnamedTabDefinition.label());
        assertEquals(
                ProcessNodeDefinitionMetadata.ReusableUiDefinitionKind.Tab,
                unnamedTabDefinition.kind()
        );
    }

    @Test
    void withLayout_ShouldSkipEmptyReusableUiDefinitions() {
        assertTrue(ProcessNodeDefinitionMetadata.empty()
                .withLayout(new GroupLayoutElement(), origin())
                .reusableUiDefinitions()
                .isEmpty());
        assertTrue(ProcessNodeDefinitionMetadata.empty()
                .withLayout(new StepperLayoutElement(), origin())
                .reusableUiDefinitions()
                .isEmpty());
        assertTrue(ProcessNodeDefinitionMetadata.empty()
                .withLayout(new TabLayoutElement(), origin())
                .reusableUiDefinitions()
                .isEmpty());
    }

    @Test
    void addReusableUiDefinition_ShouldDefaultLegacyOverloadToCompleteUiDefinitionKind() throws Exception {
        var metadata = ProcessNodeDefinitionMetadata
                .empty()
                .addReusableUiDefinition("Falldaten", null, group("gp_case", textInput("tx_case")), origin());

        assertEquals(
                ProcessNodeDefinitionMetadata.ReusableUiDefinitionKind.UiDefinition,
                metadata.reusableUiDefinitions().getFirst().kind()
        );

        var json = JsonMapperFactory
                .getInstance()
                .writeValueAsString(metadata);

        assertTrue(json.contains("\"kind\":\"UiDefinition\""));
    }

    @Test
    void withLayout_ShouldExposeFileUploadAttachmentSetMultiplicity() {
        var groupLayout = new GroupLayoutElement();
        groupLayout.setId("gp_uploads");
        groupLayout.setName("Uploaddaten");
        groupLayout.setChildren(new LinkedList<>(List.of(
                fileUpload("fu_single", "documents.single", "Einzeldokument", false),
                fileUpload("fu_multi", "documents.multi", "Mehrere Dokumente", true),
                replicatingContainer("rc_documents", "documentRows", group(
                        "gp_nested_uploads",
                        fileUpload("fu_replicated", "documents.replicated", "Wiederholtes Dokument", false)
                ))
        )));

        var metadata = ProcessNodeDefinitionMetadata
                .empty()
                .withLayout(groupLayout, origin());

        assertEquals(3, metadata.forwardedAttachmentSets().size());

        var singleFileAttachmentSet = metadata.forwardedAttachmentSets().get(0);
        assertEquals("documents_single", singleFileAttachmentSet.dataKey());
        assertEquals("Einzeldokument", singleFileAttachmentSet.label());
        assertFalse(singleFileAttachmentSet.isMultifile());

        var multiFileAttachmentSet = metadata.forwardedAttachmentSets().get(1);
        assertEquals("documents_multi", multiFileAttachmentSet.dataKey());
        assertEquals("Mehrere Dokumente", multiFileAttachmentSet.label());
        assertTrue(multiFileAttachmentSet.isMultifile());

        var replicatedAttachmentSet = metadata.forwardedAttachmentSets().get(2);
        assertEquals("documents_replicated", replicatedAttachmentSet.dataKey());
        assertEquals("Wiederholtes Dokument", replicatedAttachmentSet.label());
        assertTrue(replicatedAttachmentSet.isMultifile());
    }

    @Test
    void withLayout_ShouldSkipFileUploadAttachmentSetWhenNormalizedDataKeyExceedsRuntimeLimit() {
        var validDataKey = "x".repeat(255);

        var groupLayout = new GroupLayoutElement();
        groupLayout.setId("gp_uploads");
        groupLayout.setName("Uploaddaten");
        groupLayout.setChildren(new LinkedList<>(List.of(
                fileUpload("fu_valid", validDataKey, "Gültiges Dokument", false),
                fileUpload("fu_too_long", "x".repeat(256), "Zu langes Dokument", false)
        )));

        var metadata = ProcessNodeDefinitionMetadata
                .empty()
                .withLayout(groupLayout, origin());

        assertEquals(1, metadata.forwardedAttachmentSets().size());
        assertEquals(validDataKey, metadata.forwardedAttachmentSets().getFirst().dataKey());
    }

    @Test
    void forwardedAttachmentSet_ShouldSerializeMultifileFlagWithFrontendPropertyName() throws Exception {
        var metadata = ProcessNodeDefinitionMetadata
                .empty()
                .addForwardedAttachmentSet("documents", "Dokumente", null, true, origin());

        var json = JsonMapperFactory
                .getInstance()
                .writeValueAsString(metadata);

        assertTrue(json.contains("\"isMultifile\":true"));
    }

    @Test
    void withLayout_ShouldForwardCodeListKeyInsteadOfValueOptions() {
        var radio = new SelectInputElement().setPresentation(SelectInputPresentation.Radio);
        radio.setId("rd_status");
        radio.setDestinationKey("status");
        radio.setOptionsSource(OptionsSourceType.CodeList);
        radio.setCodeListKey(" marital_status ");
        radio.setCodeListValueColumnKey(" code ");
        radio.setCodeListLabelColumnKey("name");
        radio.setOptions(List.of(SelectInputElementOption.of("stale", "Veraltet")));

        var chipInput = new ChipInputElement();
        chipInput.setId("ch_languages");
        chipInput.setDestinationKey("languages");
        chipInput.setOptionsSource(OptionsSourceType.CodeList);
        chipInput.setCodeListKey("languages");
        chipInput.setCodeListLabelColumnKey("language");

        var forwardedKeys = ProcessNodeDefinitionMetadata
                .empty()
                .withLayout(group("gp_code_lists", radio, chipInput), origin())
                .forwardedProcessDataKeys();

        var radioKey = forwardedKeys.get(0);
        assertEquals("marital_status", radioKey.codeListKey());
        assertEquals("code", radioKey.codeListValueColumnKey());
        assertEquals("name", radioKey.codeListLabelColumnKey());
        assertEquals(CodeListValueMode.ValueAndLabel, radioKey.codeListValueMode());
        assertNull(radioKey.valueOptions());

        var chipInputKey = forwardedKeys.get(1);
        assertEquals("languages", chipInputKey.codeListKey());
        // Chip inputs store the text of their suggestion column, which therefore provides value and label.
        assertEquals("language", chipInputKey.codeListValueColumnKey());
        assertEquals("language", chipInputKey.codeListLabelColumnKey());
        assertEquals(CodeListValueMode.LabelOnly, chipInputKey.codeListValueMode());
        assertNull(chipInputKey.valueOptions());
    }

    @Test
    void withLayout_ShouldForwardManualValueOptionsWithoutCodeListKey() {
        var select = new SelectInputElement();
        select.setId("sl_status");
        select.setDestinationKey("status");
        select.setOptionsSource(OptionsSourceType.Manual);
        select.setCodeListKey("unused");
        select.setCodeListValueColumnKey("unused");
        select.setOptions(List.of(SelectInputElementOption.of("1", "Ledig")));

        var forwardedKey = ProcessNodeDefinitionMetadata
                .empty()
                .withLayout(group("gp_manual", select), origin())
                .forwardedProcessDataKeys()
                .getFirst();

        assertEquals(
                List.of(new ProcessNodeDefinitionMetadata.ForwardedProcessDataKey.ValueOption("1", "Ledig")),
                forwardedKey.valueOptions()
        );
        assertNull(forwardedKey.codeListKey());
        assertNull(forwardedKey.codeListValueColumnKey());
        assertNull(forwardedKey.codeListValueMode());
    }

    @Test
    void withLayout_ShouldNotForwardBlankCodeListKey() {
        var select = new SelectInputElement();
        select.setId("sl_unconfigured");
        select.setDestinationKey("unconfigured");
        select.setOptionsSource(OptionsSourceType.CodeList);
        select.setCodeListKey("  ");

        var forwardedKey = ProcessNodeDefinitionMetadata
                .empty()
                .withLayout(group("gp_unconfigured", select), origin())
                .forwardedProcessDataKeys()
                .getFirst();

        assertNull(forwardedKey.codeListKey());
        assertNull(forwardedKey.codeListValueMode());
        assertNull(forwardedKey.valueOptions());
    }

    @Test
    void forwardedProcessDataKey_ShouldSerializeCodeListValueModeByName() throws Exception {
        var chipInput = new ChipInputElement();
        chipInput.setId("ch_languages");
        chipInput.setDestinationKey("languages");
        chipInput.setOptionsSource(OptionsSourceType.CodeList);
        chipInput.setCodeListKey("languages");

        var metadata = ProcessNodeDefinitionMetadata
                .empty()
                .withLayout(group("gp_languages", chipInput), origin());

        var json = JsonMapperFactory
                .getInstance()
                .writeValueAsString(metadata.forwardedProcessDataKeys().getFirst());

        assertTrue(json.contains("\"codeListKey\":\"languages\""));
        assertTrue(json.contains("\"codeListValueMode\":\"LabelOnly\""));
    }

    private static void assertSectionHeadline(GroupLayoutElement sectionGroup, String expectedTitle) {
        assertTrue(sectionGroup.getChildren().size() >= 1);

        var headline = assertInstanceOf(HeadlineContentElement.class, sectionGroup.getChildren().get(0));
        assertEquals(HeadlineContentElement.Origin.FormSection, headline.getOrigin());
        assertEquals(expectedTitle, headline.getContent());
        assertValidElementId(headline.getId());
    }

    private static void assertValidElementId(String id) {
        assertTrue(ELEMENT_ID_PATTERN.matcher(id).matches(), "Expected valid element id, got " + id);
    }

    private static GenericStepElement step(String id, String title, BaseFormElement... children) {
        var step = new GenericStepElement();
        step.setId(id);
        step.setTitle(title);
        step.setChildren(List.of(children));
        return step;
    }

    private static TextInputElement textInput(String id) {
        var textInput = new TextInputElement();
        textInput.setId(id);
        return textInput;
    }

    private static GroupLayoutElement group(String id, BaseFormElement... children) {
        var group = new GroupLayoutElement();
        group.setId(id);
        group.setChildren(List.of(children));
        return group;
    }

    private static ReplicatingContainerLayoutElement replicatingContainer(String id, String destinationKey, BaseFormElement... children) {
        var replicatingContainer = new ReplicatingContainerLayoutElement();
        replicatingContainer.setId(id);
        replicatingContainer.setDestinationKey(destinationKey);
        replicatingContainer.setChildren(List.of(children));
        return replicatingContainer;
    }

    private static FileUploadInputElement fileUpload(String id, String destinationKey, String label, boolean isMultifile) {
        var fileUpload = new FileUploadInputElement();
        fileUpload.setId(id);
        fileUpload.setDestinationKey(destinationKey);
        fileUpload.setLabel(label);
        fileUpload.setIsMultifile(isMultifile);
        return fileUpload;
    }

    private static ProcessNodeEntity origin() {
        return new ProcessNodeEntity()
                .setId(123)
                .setName("Ausgangsknoten");
    }
}
