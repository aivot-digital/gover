package de.aivot.prosuna.backend.elements.utils;

import de.aivot.prosuna.backend.elements.models.ComputedElementState;
import de.aivot.prosuna.backend.elements.models.ComputedElementStates;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.LayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import jakarta.annotation.Nonnull;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

public class ElementStreamUtils {
    public static void applyAction(BaseElement element, Consumer<BaseElement> action) {
        action.accept(element);

        if (element instanceof LayoutElement<?> layoutElement) {
            for (BaseElement child : layoutElement.getChildren()) {
                applyAction(child, action);
            }
        }
    }

    public static void applyActionWithParents(BaseElement element, BiConsumer<List<BaseElement>, BaseElement> action) {
        applyActionWithParents(new LinkedList<>(), element, action);
    }

    private static void applyActionWithParents(List<BaseElement> parents, BaseElement element, BiConsumer<List<BaseElement>, BaseElement> action) {
        action.accept(parents, element);

        if (element instanceof LayoutElement<?> layoutElement) {
            var newParents = new LinkedList<>(parents);
            newParents.add(element);

            for (BaseElement child : layoutElement.getChildren()) {
                applyActionWithParents(newParents, child, action);
            }
        }
    }

    public static void applyAction(BaseElement element, ComputedElementStates states, BiConsumer<BaseElement, ComputedElementState> action) {
        var state = states.getOrDefault(element.getId(), new ComputedElementState());

        action.accept(element, state);

        if (element instanceof ReplicatingContainerLayoutElement replicatingContainerLayoutElement) {
            var substates = state.getSubStates();

            if (substates != null) {
                for (var substate : substates) {
                    for (BaseElement child : replicatingContainerLayoutElement.getChildren()) {
                        applyAction(child, substate.getStates(), action);
                    }
                }
            }
        } else if (element instanceof LayoutElement<?> layoutElement) {
            for (BaseElement child : layoutElement.getChildren()) {
                applyAction(child, states, action);
            }
        }
    }

    /** Whether a dynamic structure can change the element or the elements inside it at runtime. */
    public static boolean hasDynamicStructure(@Nonnull BaseElement definition) {
        var found = new AtomicBoolean();
        applyAction(definition, element -> found.compareAndSet(false, element.getOverride() != null && element.getOverride().getType() != null));
        return found.get();
    }

    /**
     * The elements in a layout at runtime: those of its dynamic structure, followed by the ones that the structure leaves
     * out. Inputs can still contain values for the latter, but the states know nothing about them.
     */
    @Nonnull
    public static List<BaseElement> findRuntimeChildren(@Nonnull BaseElement layout, @Nonnull ComputedElementStates states) {
        var children = new ArrayList<BaseElement>();
        var state = states.get(layout.getId());
        if (state != null && state.getOverride() instanceof LayoutElement<?> structure) {
            children.addAll(structure.getChildren());
            ((LayoutElement<?>) layout).getChildren().stream()
                    .filter(child -> structure.findChild(child.getId()).isEmpty())
                    .forEach(children::add);
        } else if (layout instanceof LayoutElement<?> definition) {
            children.addAll(definition.getChildren());
        }
        return children;
    }

    /**
     * All inputs that a layout and its dynamic structures contain in these states, for finding values by the input that
     * they belong to. The result has no other groups. The rows of a list can have different structures, so the list
     * contains the inputs of all its rows.
     */
    @Nonnull
    public static GroupLayoutElement collectRuntimeInputs(@Nonnull BaseElement layout, @Nonnull ComputedElementStates states) {
        var inputs = new LinkedHashMap<String, BaseFormElement>();
        collectRuntimeInputs(layout, states, inputs);
        var group = new GroupLayoutElement();
        group.setId(layout.getId());
        return group.setChildren(new ArrayList<>(inputs.values()));
    }

    private static void collectRuntimeInputs(@Nonnull BaseElement element, @Nonnull ComputedElementStates states,
                                             @Nonnull Map<String, BaseFormElement> inputs) {
        var state = states.getOrDefault(element.getId(), new ComputedElementState());
        var current = state.getOverride() == null ? element : state.getOverride();
        if (current instanceof ReplicatingContainerLayoutElement list) {
            var rowInputs = new LinkedHashMap<String, BaseFormElement>();
            // The rows around the list can contain it several times.
            if (inputs.get(list.getId()) instanceof ReplicatingContainerLayoutElement known) {
                known.getChildren().forEach(input -> rowInputs.put(input.getId(), input));
            }
            var children = findRuntimeChildren(element, states);
            if (state.getSubStates() != null) {
                state.getSubStates().forEach(row -> children.forEach(child -> collectRuntimeInputs(child, row.getStates(), rowInputs)));
            }
            children.forEach(child -> collectRuntimeInputs(child, new ComputedElementStates(), rowInputs));
            var copy = new ReplicatingContainerLayoutElement();
            copy.setId(list.getId());
            copy.setLabel(list.getLabel());
            copy.setDestinationKey(list.getDestinationKey());
            copy.setChildren(new ArrayList<>(rowInputs.values()));
            inputs.put(copy.getId(), copy);
        } else if (current instanceof LayoutElement<?>) {
            findRuntimeChildren(element, states).forEach(child -> collectRuntimeInputs(child, states, inputs));
        } else if (current instanceof BaseFormElement input) {
            inputs.putIfAbsent(input.getId(), input);
        }
    }

    public static BaseElement mapAction(BaseElement element, Function<BaseElement, BaseElement> action) {
        var mapped = action.apply(element);

        if (mapped != element) {
            return mapped;
        }

        if (mapped instanceof LayoutElement<?> mappedLayoutElement && element instanceof LayoutElement<?> originalLayoutElement) {
            mapLayoutChildren(mappedLayoutElement, originalLayoutElement, action);
        }

        return mapped;
    }

    private static <T extends BaseElement, S extends BaseElement> void mapLayoutChildren(LayoutElement<S> layoutElement,
                                                                                         LayoutElement<T> originalLayoutElement,
                                                                                         Function<BaseElement, BaseElement> action) {
        List<S> mappedChildren = new LinkedList<>();
        for (T child : originalLayoutElement.getChildren()) {
            BaseElement mappedChild = mapAction(child, action);

            S castedMappedChild;
            try {
                castedMappedChild = (S) mappedChild;
            } catch (ClassCastException e) {
                throw new IllegalArgumentException("Mapped child is not of the expected type: " + mappedChild.getClass().getName(), e);
            }

            mappedChildren.add(castedMappedChild);
        }
        layoutElement.setChildren(mappedChildren);
    }
}
