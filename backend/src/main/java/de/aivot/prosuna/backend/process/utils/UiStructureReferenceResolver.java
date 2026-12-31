package de.aivot.prosuna.backend.process.utils;

import de.aivot.prosuna.backend.elements.enums.ElementDisplayContext;
import de.aivot.prosuna.backend.elements.models.ElementConfigurationErrors;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.FormLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.UiStructureReferenceElement;
import de.aivot.prosuna.backend.elements.utils.ElementReferenceUtils;
import de.aivot.prosuna.backend.elements.utils.ElementStreamUtils;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinitionMetadata;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Replaces the UI structure references of a UI definition with groups holding the structures they refer to.
 * <p>
 * References that cannot be resolved stay in the tree, so drafts remain usable. Callers that show the UI definition to
 * people must reject a result with problems. An instance resolves a single UI definition.
 */
public class UiStructureReferenceResolver {
    // Structures can be nested, so a few chained nodes could otherwise multiply into an excessively large tree.
    private static final int MAX_RESOLVED_REFERENCES = 200;

    private final SourceLookup sources;
    private final boolean staffFacing;

    private final Map<BaseElement, String> problemsByReference = new IdentityHashMap<>();
    private final Set<BaseElement> resolvedGroups = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<String, BaseElement> sourceElements = new HashMap<>();

    /**
     * @param displayContext the audience of the UI definition that contains the references
     */
    public UiStructureReferenceResolver(@Nullable ElementDisplayContext displayContext, @Nonnull SourceLookup sources) {
        this.staffFacing = displayContext == ElementDisplayContext.StaffFacing;
        this.sources = sources;
    }

    public static boolean containsReference(@Nonnull BaseElement uiDefinition) {
        var references = new LinkedList<BaseElement>();
        ElementStreamUtils.applyAction(uiDefinition, element -> {
            if (element instanceof UiStructureReferenceElement) {
                references.add(element);
            }
        });
        return !references.isEmpty();
    }

    /**
     * @param uiDefinition the UI definition to resolve, which is modified
     * @param nodeDataKey  the data key of the node that holds the UI definition
     * @param fieldId      the configuration field that holds the UI definition
     */
    @Nonnull
    public Result resolve(@Nonnull BaseElement uiDefinition, @Nonnull String nodeDataKey, @Nonnull String fieldId) {
        var resolved = resolveReferences(uiDefinition, List.of(new Location(nodeDataKey, fieldId)));
        var problems = collectProblems(resolved);
        // Dependencies between own and referenced elements only exist in the resolved tree.
        ElementReferenceUtils.recalculateReferencedIds(resolved);
        return new Result(resolved, problems);
    }

    @Nonnull
    private BaseElement resolveReferences(@Nonnull BaseElement uiDefinition, @Nonnull List<Location> path) {
        return ElementStreamUtils.mapAction(uiDefinition, element -> element instanceof UiStructureReferenceElement reference
                ? resolveReference(reference, path)
                : element);
    }

    @Nonnull
    private BaseElement resolveReference(@Nonnull UiStructureReferenceElement reference, @Nonnull List<Location> path) {
        if (!reference.hasSource()) {
            return fail(reference, "Wählen Sie die Quelle der UI-Definition aus.");
        }

        var location = new Location(reference.getSourceNodeDataKey(), reference.getSourceFieldId());
        var quotedDataKey = StringUtils.quote(location.nodeDataKey());
        if (path.contains(location)) {
            return fail(reference, "Die UI-Definition verweist auf sich selbst. Wählen Sie eine andere Quelle aus.");
        }
        if (resolvedGroups.size() >= MAX_RESOLVED_REFERENCES) {
            return fail(reference, "Die UI-Definition enthält zu viele Verweise auf andere UI-Definitionen.");
        }

        var source = sources.find(location.nodeDataKey(), location.fieldId());
        if (source == null) {
            return fail(reference, "Unter dem Datenschlüssel " + quotedDataKey + " wurde keine UI-Definition gefunden. Wählen Sie die Quelle neu aus.");
        }
        if (!source.precedesNode()) {
            return fail(reference, "Das Prozesselement mit dem Datenschlüssel " + quotedDataKey + " liegt im Ablauf nicht vor diesem Prozesselement. Wählen Sie eine andere Quelle aus.");
        }
        // Otherwise, a later change to the source could disclose internal fields.
        if (!staffFacing && source.displayContext() == ElementDisplayContext.StaffFacing) {
            return fail(reference, "Die UI-Definition des Prozesselements mit dem Datenschlüssel " + quotedDataKey + " ist nur für Mitarbeiter:innen bestimmt und kann nicht für Beteiligte eingebunden werden.");
        }

        var sourcePath = new ArrayList<>(path);
        sourcePath.add(location);
        var sourceDefinition = resolveReferences(source.uiDefinition(), sourcePath);
        ElementStreamUtils.applyAction(sourceDefinition, element -> sourceElements.putIfAbsent(element.getId(), element));
        if (sourceDefinition instanceof FormLayoutElement form) {
            sourceDefinition = ProcessNodeDefinitionMetadata.createReusableGroupForForm(form);
        }

        var selected = sourceDefinition;
        if (StringUtils.isNotNullOrEmpty(reference.getSourceElementId())) {
            var matches = new LinkedList<BaseElement>();
            var matchesInRows = new LinkedList<BaseElement>();
            ElementStreamUtils.applyActionWithParents(sourceDefinition, (parents, element) -> {
                if (reference.getSourceElementId().equals(element.getId())) {
                    (isInRows(parents) ? matchesInRows : matches).add(element);
                }
            });
            if (matches.isEmpty()) {
                // Never fall back to the complete UI definition, because that would show fields nobody selected.
                return fail(reference, matchesInRows.isEmpty()
                        ? "Das ausgewählte Element " + StringUtils.quote(reference.getSourceElementId()) + " ist in der Quelle nicht mehr vorhanden. Wählen Sie das Element neu aus."
                        : "Das ausgewählte Element liegt in einer Feldgruppe für mehrere Einträge. Wählen Sie stattdessen die gesamte Feldgruppe aus.");
            }
            selected = matches.getFirst();
        }
        if (!(selected instanceof BaseFormElement formElement)) {
            return fail(reference, "Dieser Teil der UI-Definition kann nicht eingebunden werden. Wählen Sie ein anderes Element aus.");
        }

        var group = new GroupLayoutElement();
        group.setId(reference.getId());
        group.setName(reference.getName());
        group.setVisibility(reference.getVisibility());
        group.setWeight(reference.getWeight());
        group.addChild(formElement);
        resolvedGroups.add(group);
        return group;
    }

    @Nonnull
    private BaseElement fail(@Nonnull UiStructureReferenceElement reference, @Nonnull String problem) {
        problemsByReference.put(reference, problem);
        return reference;
    }

    /**
     * Only the resolved tree is checked, so problems in parts of a source that were not selected are ignored.
     */
    @Nonnull
    private List<String> collectProblems(@Nonnull BaseElement resolved) {
        var problems = new LinkedHashSet<String>();
        // Values are stored by element ID, so elements of different structures must not share an ID.
        var ownersById = new HashMap<String, BaseElement>();

        ElementStreamUtils.applyActionWithParents(resolved, (parents, element) -> {
            if (problemsByReference.containsKey(element)) {
                problems.add(describe(element) + problemsByReference.get(element));
            }
            if (resolvedGroups.contains(element) && isInRows(parents)) {
                problems.add(describe(element) + "UI-Definitionen können nicht innerhalb einer Feldgruppe für mehrere Einträge eingebunden werden.");
            }

            var owner = parents.reversed().stream().filter(resolvedGroups::contains).findFirst().orElse(resolved);
            var previousOwner = ownersById.putIfAbsent(element.getId(), owner);
            if (previousOwner != null && previousOwner != owner) {
                problems.add(describe(element) + "Das Element ist mehrfach enthalten. Binden Sie jedes Element nur einmal ein.");
            }
        });

        ElementStreamUtils.applyActionWithParents(resolved, (parents, element) -> {
            if (parents.stream().noneMatch(resolvedGroups::contains)) {
                return;
            }
            for (var referencedId : getDirectlyReferencedIds(element)) {
                var missingElement = sourceElements.get(referencedId);
                if (missingElement != null && !ownersById.containsKey(referencedId)) {
                    problems.add(describe(element) + "Das Element verwendet "
                            + StringUtils.quote(ElementConfigurationErrors.describeElement(missingElement))
                            + " aus derselben Quelle. Binden Sie auch dieses Element ein.");
                }
            }
        });

        return List.copyOf(problems);
    }

    /**
     * Excludes inputs that are only used through process data, because those values are available to later nodes.
     */
    @Nonnull
    private static Set<String> getDirectlyReferencedIds(@Nonnull BaseElement element) {
        element.recalculateReferencedIds();

        var referencedIds = new HashSet<String>();
        if (element.getVisibility() != null) {
            addAll(referencedIds, element.getVisibility().getReferencedIds());
        }
        if (element.getOverride() != null) {
            addAll(referencedIds, element.getOverride().getReferencedIds());
        }
        if (element instanceof BaseInputElement<?> input) {
            if (input.getValue() != null) {
                addAll(referencedIds, input.getValue().getReferencedIds());
            }
            if (input.getValidation() != null) {
                addAll(referencedIds, input.getValidation().getReferencedIds());
            }
        }
        // Without the other select, neither the options nor the submitted value are restricted to its selection.
        if (element instanceof SelectInputElement select && select.getDependsOnSelectFieldId() != null) {
            referencedIds.add(select.getDependsOnSelectFieldId());
        }
        return referencedIds;
    }

    private static void addAll(@Nonnull Set<String> target, @Nullable Collection<String> values) {
        if (values != null) {
            target.addAll(values);
        }
    }

    private static boolean isInRows(@Nonnull List<BaseElement> parents) {
        return parents.stream().anyMatch(ReplicatingContainerLayoutElement.class::isInstance);
    }

    @Nonnull
    private static String describe(@Nonnull BaseElement element) {
        return "Element " + StringUtils.quote(ElementConfigurationErrors.describeElement(element)) + ": ";
    }

    private record Location(@Nonnull String nodeDataKey, @Nonnull String fieldId) {
    }

    /**
     * @param uiDefinition   the stored UI definition, which must be a new copy for every lookup
     * @param displayContext the audience of the UI definition
     * @param precedesNode   whether the node with this UI definition is executed before the referencing node
     */
    public record Source(
            @Nonnull BaseElement uiDefinition,
            @Nullable ElementDisplayContext displayContext,
            boolean precedesNode
    ) {
    }

    @FunctionalInterface
    public interface SourceLookup {
        @Nullable
        Source find(@Nonnull String nodeDataKey, @Nonnull String fieldId);
    }

    public record Result(@Nonnull BaseElement uiDefinition, @Nonnull List<String> problems) {
    }
}
