package de.aivot.prosuna.backend.process.utils;

import de.aivot.prosuna.backend.elements.enums.ElementDisplayContext;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.ElementVisibilityFunctions;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.FormLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.SummaryLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.UiStructureReferenceElement;
import de.aivot.prosuna.backend.elements.models.elements.steps.GenericStepElement;
import de.aivot.prosuna.backend.elements.models.elements.steps.IntroductionStepElement;
import de.aivot.prosuna.backend.elements.utils.ElementStreamUtils;
import de.aivot.prosuna.backend.javascript.models.JavascriptCode;
import de.aivot.prosuna.backend.nocode.models.NoCodeReference;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UiStructureReferenceResolverTest {
    private static final String FIELD_ID = "ui";

    private final Map<String, Supplier<UiStructureReferenceResolver.Source>> sources = new HashMap<>();

    @Test
    void shouldReplaceTheReferenceWithTheCompleteStructureByDefault() {
        var sectionVisibility = ElementVisibilityFunctions.of(NoCodeReference.of("own"));
        var reference = reference("ref", "source", null);
        reference.setName("Angaben prüfen");
        reference.setWeight(6.0);
        reference.setVisibility(sectionVisibility);
        source("source", () -> group("root", text("first"), text("second")));

        var result = resolve(group("target", text("own"), reference));

        assertEquals(List.of(), result.problems());
        assertEquals(List.of("target", "own", "ref", "root", "first", "second"), ids(result.uiDefinition()));
        var group = assertInstanceOf(GroupLayoutElement.class, ((GroupLayoutElement) result.uiDefinition()).getChildren().get(1));
        assertEquals("Angaben prüfen", group.getName());
        assertEquals(6.0, group.getWeight());
        assertEquals(sectionVisibility, group.getVisibility());
    }

    @Test
    void shouldOnlyUseTheSelectedElement() {
        source("source", () -> group("root", group("part", text("first")), text("second")));

        assertEquals(List.of("target", "ref", "part", "first"),
                ids(resolve(group("target", reference("ref", "source", "part"))).uiDefinition()));
        assertEquals(List.of("target", "ref", "second"),
                ids(resolve(group("target", reference("ref", "source", "second"))).uiDefinition()));
    }

    @Test
    void shouldResolveReferencesInSummariesButNotShowTheSameStructureTwice() {
        source("source", () -> group("root", text("first")));
        var summary = new SummaryLayoutElement();
        summary.setId("summary");
        summary.setChildren(List.of(reference("ref", "source", null)));

        var result = resolve(group("target", summary));
        assertEquals(List.of(), result.problems());
        assertEquals(List.of("target", "summary", "ref", "root", "first"), ids(result.uiDefinition()));

        summary.setChildren(List.of(reference("ref", "source", null)));
        var problems = resolve(group("target", reference("editable", "source", null), summary)).problems();
        assertTrue(problems.stream().anyMatch(problem -> problem.contains("Das Element ist mehrfach enthalten.")), problems.toString());
    }

    @Test
    void shouldConvertFormSectionsToGroupsWithStableIdsAndKeepTheirVisibility() {
        source("form", this::form);

        var complete = resolve(group("target", reference("ref", "form", null)));
        assertEquals(List.of(), complete.problems());
        assertEquals(List.of("target", "ref", "rt_form", "st_person", "hd_st_person", "name", "st_details", "hd_st_details", "details"),
                ids(complete.uiDefinition()));
        assertEquals(ids(complete.uiDefinition()), ids(resolve(group("target", reference("ref", "form", null))).uiDefinition()));
        assertNotNull(find(complete.uiDefinition(), "st_details").getVisibility());

        var section = resolve(group("target", reference("ref", "form", "st_person")));
        assertEquals(List.of(), section.problems());
        assertEquals(List.of("target", "ref", "st_person", "hd_st_person", "name"), ids(section.uiDefinition()));
    }

    @Test
    void resolvesTheIntroductionAndItsFieldsAndKeepsDependenciesAcrossSections() {
        source("form", () -> {
            var form = form();
            var introduction = new IntroductionStepElement();
            introduction.setId("in_intro");
            introduction.setChildren(new LinkedList<>(List.of(text("reference"))));
            introduction.setVisibility(ElementVisibilityFunctions.of(NoCodeReference.of("name")));
            form.getChildren().addFirst(introduction);
            form.getChildren().getLast().setVisibility(ElementVisibilityFunctions.of(NoCodeReference.of("reference")));
            return form;
        });

        var complete = resolve(group("target", reference("ref", "form", null)));
        assertEquals(List.of(), complete.problems());
        assertEquals(List.of("target", "ref", "rt_form", "gp_in_intro", "hd_gp_in_intro", "reference",
                "st_person", "hd_st_person", "name", "st_details", "hd_st_details", "details"), ids(complete.uiDefinition()));
        assertNotNull(find(complete.uiDefinition(), "gp_in_intro").getVisibility());
        var section = resolve(group("target", reference("person", "form", "name"), reference("ref", "form", "gp_in_intro")));
        assertEquals(List.of(), section.problems());
        assertEquals(List.of("target", "person", "name", "ref", "gp_in_intro", "hd_gp_in_intro", "reference"), ids(section.uiDefinition()));
        var field = resolve(group("target", reference("ref", "form", "reference")));
        assertEquals(List.of(), field.problems());
        assertEquals(List.of("target", "ref", "reference"), ids(field.uiDefinition()));
    }

    @Test
    void shouldResolveNestedReferences() {
        source("first", () -> group("root_first", text("first")));
        source("second", () -> group("root_second", reference("nested", "first", null), text("second")));

        var result = resolve(group("target", reference("ref", "second", null)));

        assertEquals(List.of(), result.problems());
        assertEquals(List.of("target", "ref", "root_second", "nested", "root_first", "first", "second"), ids(result.uiDefinition()));
        // Elements of a nested structure are part of the source and can be selected as well.
        assertEquals(List.of("target", "ref", "first"),
                ids(resolve(group("target", reference("ref", "second", "first"))).uiDefinition()));
    }

    @Test
    void shouldReportReferencesWithoutAvailableSourceAndKeepThem() {
        source("later", () -> group("root", text("field")), ElementDisplayContext.StaffFacing, false);

        assertProblem("Wählen Sie die Quelle der UI-Definition aus.", reference("ref", null, null));
        assertProblem("Unter dem Datenschlüssel „missing“ wurde keine UI-Definition gefunden.", reference("ref", "missing", null));
        assertProblem("liegt im Ablauf nicht vor diesem Prozesselement.", reference("ref", "later", null));
    }

    @Test
    void shouldReportSelectedElementsThatCannotBeUsedInsteadOfUsingTheCompleteStructure() {
        source("source", () -> group("root", rows("rows", text("cell"))));

        assertProblem("Das ausgewählte Element „removed“ ist in der Quelle nicht mehr vorhanden.", reference("ref", "source", "removed"));
        assertProblem("Wählen Sie stattdessen die gesamte Feldgruppe aus.", reference("ref", "source", "cell"));
        assertEquals(List.of(), resolve(group("target", reference("ref", "source", "rows"))).problems());
    }

    @Test
    void shouldReportCycles() {
        source("first", () -> group("root_first", reference("to_second", "second", null)));
        source("second", () -> group("root_second", reference("to_first", "first", null)));
        source("target", () -> group("target", reference("ref", "target", null)));

        assertTrue(resolve(group("target", reference("ref", "first", null))).problems().getFirst().contains("verweist auf sich selbst"));
        assertTrue(resolve(group("target", reference("ref", "target", null))).problems().getFirst().contains("verweist auf sich selbst"));
    }

    @Test
    void shouldLimitMultipliedReferences() {
        source("node_0", () -> group("root_0", text("field")));
        for (var i = 1; i <= 30; i++) {
            var previous = "node_" + (i - 1);
            var root = "root_" + i;
            source("node_" + i, () -> group(root, reference(root + "_a", previous, null), reference(root + "_b", previous, null)));
        }

        var result = resolve(group("target", reference("ref", "node_30", null)));

        assertTrue(result.problems().stream().anyMatch(problem -> problem.contains("zu viele Verweise")));
    }

    @Test
    void shouldOnlyAllowInternalStructuresForStaff() {
        source("internal", () -> group("root", text("field")), ElementDisplayContext.StaffFacing, true);
        var target = group("target", reference("ref", "internal", null));

        var customerResult = resolve(target, null);
        assertTrue(customerResult.problems().getFirst().contains("kann nicht für Beteiligte eingebunden werden"));
        assertEquals(List.of("target", "ref"), ids(customerResult.uiDefinition()));
        assertEquals(List.of(), resolve(group("target", reference("ref", "internal", null)), ElementDisplayContext.StaffFacing).problems());
    }

    @Test
    void shouldReportElementsIncludedMoreThanOnce() {
        source("source", () -> group("root", group("part", text("first")), text("second")));

        assertEquals(List.of(), resolve(group("target",
                reference("ref_a", "source", "part"),
                reference("ref_b", "source", "second")
        )).problems());
        assertEquals(List.of("Element „first“: Das Element ist mehrfach enthalten. Binden Sie jedes Element nur einmal ein."),
                resolve(group("target",
                        reference("ref_a", "source", "part"),
                        reference("ref_b", "source", "first")
                )).problems());
        assertEquals(1, resolve(group("target", text("second"), reference("ref", "source", "second"))).problems().size());
    }

    @Test
    void shouldReportRulesThatNeedElementsOutsideOfTheSelection() {
        source("source", () -> {
            var dependent = text("dependent");
            dependent.setVisibility(ElementVisibilityFunctions.of(NoCodeReference.of("trigger")));
            var scripted = text("scripted");
            scripted.setVisibility(new ElementVisibilityFunctions()
                    .setJavascriptCode(new JavascriptCode().setCode("ctx.effectiveValues.trigger === 'a'")));
            return group("root", text("trigger"), dependent, scripted);
        });

        assertEquals(List.of("Element „dependent“: Das Element verwendet „trigger“ aus derselben Quelle. Binden Sie auch dieses Element ein."),
                resolve(group("target", reference("ref", "source", "dependent"))).problems());
        assertEquals(1, resolve(group("target", reference("ref", "source", "scripted"))).problems().size());
        assertEquals(List.of(), resolve(group("target",
                reference("ref_a", "source", "dependent"),
                reference("ref_b", "source", "trigger")
        )).problems());
    }

    @Test
    void shouldReportDependentSelectsWithoutTheSelectTheyDependOn() {
        source("source", () -> group("root", group("address",
                select("region"),
                select("city").setDependsOnSelectFieldId("region"))));

        assertEquals(List.of("Element „city“: Das Element verwendet „region“ aus derselben Quelle. Binden Sie auch dieses Element ein."),
                resolve(group("target", reference("ref", "source", "city"))).problems());
        assertEquals(List.of(), resolve(group("target",
                reference("ref_a", "source", "region"),
                reference("ref_b", "source", "city")
        )).problems());

        var complete = resolve(group("target", reference("ref", "source", "address")));
        assertEquals(List.of(), complete.problems());
        assertEquals("region", assertInstanceOf(SelectInputElement.class, find(complete.uiDefinition(), "city")).getDependsOnSelectFieldId());
    }

    @Test
    void shouldReportReferencesInsideRows() {
        source("source", () -> group("root", text("field")));

        var result = resolve(group("target", rows("rows", reference("ref", "source", null))));

        assertEquals(1, result.problems().size());
        assertTrue(result.problems().getFirst().contains("nicht innerhalb einer Feldgruppe für mehrere Einträge"));
    }

    @Test
    void shouldIgnoreProblemsOutsideOfTheSelectedPart() {
        source("source", () -> group("root", text("field"), reference("broken", "missing", null)));

        assertEquals(List.of(), resolve(group("target", reference("ref", "source", "field"))).problems());
        assertFalse(resolve(group("target", reference("ref", "source", null))).problems().isEmpty());
    }

    private void assertProblem(String expected, UiStructureReferenceElement reference) {
        var result = resolve(group("target", reference), ElementDisplayContext.StaffFacing);
        assertEquals(1, result.problems().size());
        assertTrue(result.problems().getFirst().contains(expected), result.problems().getFirst());
        assertEquals(List.of("target", "ref"), ids(result.uiDefinition()));
    }

    private UiStructureReferenceResolver.Result resolve(BaseElement uiDefinition) {
        return resolve(uiDefinition, ElementDisplayContext.CustomerFacing);
    }

    private UiStructureReferenceResolver.Result resolve(BaseElement uiDefinition, ElementDisplayContext displayContext) {
        return new UiStructureReferenceResolver(displayContext, (dataKey, fieldId) -> {
            var source = FIELD_ID.equals(fieldId) ? sources.get(dataKey) : null;
            return source == null ? null : source.get();
        }).resolve(uiDefinition, "target", FIELD_ID);
    }

    private void source(String dataKey, Supplier<BaseElement> uiDefinition) {
        source(dataKey, uiDefinition, ElementDisplayContext.CustomerFacing, true);
    }

    private void source(String dataKey, Supplier<BaseElement> uiDefinition, ElementDisplayContext displayContext, boolean precedesNode) {
        sources.put(dataKey, () -> new UiStructureReferenceResolver.Source(uiDefinition.get(), displayContext, precedesNode));
    }

    private FormLayoutElement form() {
        var details = step("st_details", "Details", text("details"));
        details.setVisibility(ElementVisibilityFunctions.of(NoCodeReference.of("name")));
        var form = new FormLayoutElement();
        form.setId("rt_form");
        form.setChildren(new LinkedList<>(List.of(step("st_person", "Person", text("name")), details)));
        return form;
    }

    private static GenericStepElement step(String id, String title, BaseFormElement... children) {
        var step = new GenericStepElement();
        step.setId(id);
        step.setTitle(title);
        step.setChildren(new LinkedList<>(List.of(children)));
        return step;
    }

    private static UiStructureReferenceElement reference(String id, String dataKey, String elementId) {
        var reference = new UiStructureReferenceElement()
                .setSourceNodeDataKey(dataKey)
                .setSourceFieldId(FIELD_ID)
                .setSourceElementId(elementId);
        reference.setId(id);
        return reference;
    }

    private static GroupLayoutElement group(String id, BaseFormElement... children) {
        var group = new GroupLayoutElement();
        group.setId(id);
        group.setChildren(new LinkedList<>(List.of(children)));
        return group;
    }

    private static ReplicatingContainerLayoutElement rows(String id, BaseFormElement... children) {
        var rows = new ReplicatingContainerLayoutElement();
        rows.setId(id);
        rows.setChildren(new LinkedList<>(List.of(children)));
        return rows;
    }

    private static SelectInputElement select(String id) {
        var select = new SelectInputElement();
        select.setId(id);
        return select;
    }

    private static TextInputElement text(String id) {
        var text = new TextInputElement();
        text.setId(id);
        return text;
    }

    private static BaseElement find(BaseElement root, String id) {
        var matches = new ArrayList<BaseElement>();
        ElementStreamUtils.applyAction(root, element -> {
            if (id.equals(element.getId())) {
                matches.add(element);
            }
        });
        return matches.getFirst();
    }

    private static List<String> ids(BaseElement root) {
        var ids = new ArrayList<String>();
        ElementStreamUtils.applyAction(root, element -> ids.add(element.getId()));
        return ids;
    }
}
