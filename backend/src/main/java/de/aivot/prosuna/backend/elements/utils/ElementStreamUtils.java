package de.aivot.prosuna.backend.elements.utils;

import de.aivot.prosuna.backend.elements.models.ComputedElementState;
import de.aivot.prosuna.backend.elements.models.ComputedElementStates;
import de.aivot.prosuna.backend.elements.models.ComputedElementSubState;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseInputElement;
import de.aivot.prosuna.backend.elements.models.elements.LayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.SummaryLayoutElement;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;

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
            children.addAll(findLeftOutChildren(layout, structure));
        } else if (layout instanceof LayoutElement<?> definition) {
            children.addAll(definition.getChildren());
        }
        return children;
    }

    /**
     * All inputs that a layout and its dynamic structures contain in these states, for finding values by the input that
     * they belong to. The result has no other groups. Dynamic structures can differ from row to row and even use the same
     * ID for inputs with other destination keys, so the lists in the result know the inputs of each row, see
     * {@link ReplicatingContainerLayoutElement#getRowChildren}.
     */
    @Nonnull
    public static GroupLayoutElement collectRuntimeInputs(@Nonnull BaseElement layout, @Nonnull ComputedElementStates states) {
        var group = new GroupLayoutElement();
        group.setId(layout.getId());
        return group.setChildren(collectRuntimeInputs(List.of(layout), List.of(), states).all());
    }

    /**
     * The inputs of one scope, which is a layout or a row.
     *
     * @param notDisplayed the elements that a dynamic structure leaves out
     */
    @Nonnull
    private static RuntimeInputs collectRuntimeInputs(@Nonnull List<? extends BaseElement> elements,
                                                      @Nonnull List<? extends BaseElement> notDisplayed,
                                                      @Nonnull ComputedElementStates states) {
        var inputs = new LinkedHashMap<String, BaseFormElement>();
        // Summaries and left out elements come last, so that they never replace an input with the same ID.
        var remaining = new LinkedList<BaseElement>();
        elements.forEach(element -> collectRuntimeInputs(element, states, inputs, remaining));
        var writable = new ArrayList<>(inputs.values());
        remaining.addAll(notDisplayed);
        while (!remaining.isEmpty()) {
            collectRuntimeInputs(remaining.removeFirst(), states, inputs, remaining);
        }
        return new RuntimeInputs(new ArrayList<>(inputs.values()), writable);
    }

    /** @param writable the inputs that the form contains outside of summaries, so that it writes their values */
    private record RuntimeInputs(@Nonnull List<BaseFormElement> all, @Nonnull List<BaseFormElement> writable) {
    }

    private static void collectRuntimeInputs(@Nonnull BaseElement element, @Nonnull ComputedElementStates states,
                                             @Nonnull Map<String, BaseFormElement> inputs, @Nonnull List<BaseElement> remaining) {
        var state = states.getOrDefault(element.getId(), new ComputedElementState());
        var current = state.getOverride() == null ? element : state.getOverride();
        if (current instanceof ReplicatingContainerLayoutElement list) {
            inputs.computeIfAbsent(list.getId(), id -> RuntimeList.of(list, findLeftOutChildren(element, list), state));
        } else if (current instanceof SummaryLayoutElement summary) {
            remaining.addAll(summary.getChildren());
        } else if (current instanceof LayoutElement<?> structure) {
            structure.getChildren().forEach(child -> collectRuntimeInputs(child, states, inputs, remaining));
            remaining.addAll(findLeftOutChildren(element, structure));
        } else if (current instanceof BaseFormElement input) {
            inputs.putIfAbsent(input.getId(), input);
        }
    }

    /** The elements of the definition that its dynamic structure does not contain. */
    @Nonnull
    private static List<? extends BaseElement> findLeftOutChildren(@Nonnull BaseElement definition, @Nonnull LayoutElement<?> structure) {
        return definition == structure || !(definition instanceof LayoutElement<?> layout) ? List.of() : layout.getChildren().stream()
                .filter(child -> structure.findChild(child.getId()).isEmpty())
                .toList();
    }

    /** A list with the inputs of each row. Its children are the inputs of all rows, in which an ID can occur several times. */
    private static final class RuntimeList extends ReplicatingContainerLayoutElement {
        private final Map<String, List<BaseFormElement>> rows = new HashMap<>();
        private final List<BaseFormElement> writableChildren = new ArrayList<>();
        private final List<BaseFormElement> definedChildren = new ArrayList<>();

        @Nonnull
        static RuntimeList of(@Nonnull ReplicatingContainerLayoutElement list, @Nonnull List<? extends BaseElement> leftOutChildren,
                              @Nonnull ComputedElementState state) {
            var children = new ArrayList<BaseFormElement>();
            var runtimeList = copyOf(list);
            for (var row : Objects.requireNonNullElse(state.getSubStates(), List.<ComputedElementSubState>of())) {
                var rowChildren = collectRuntimeInputs(list.getChildren(), leftOutChildren, row.getStates());
                runtimeList.rows.put(row.getId(), rowChildren.all());
                rowChildren.all().forEach(child -> addChild(children, child));
                rowChildren.writable().forEach(child -> addChild(runtimeList.writableChildren, child));
            }
            // A list without rows still contains the inputs of its definition.
            var definedChildren = collectRuntimeInputs(list.getChildren(), leftOutChildren, new ComputedElementStates());
            definedChildren.all().forEach(child -> addChild(children, child));
            runtimeList.definedChildren.addAll(definedChildren.writable());
            if (runtimeList.rows.isEmpty()) {
                runtimeList.writableChildren.addAll(definedChildren.writable());
            }
            runtimeList.setChildren(children);
            return runtimeList;
        }

        @Nonnull
        private static RuntimeList copyOf(@Nonnull ReplicatingContainerLayoutElement list) {
            var copy = new RuntimeList();
            copy.setId(list.getId());
            copy.setLabel(list.getLabel());
            copy.setDestinationKey(list.getDestinationKey());
            copy.setValue(list.getValue());
            return copy;
        }

        private static void addChild(@Nonnull List<BaseFormElement> children, @Nonnull BaseFormElement child) {
            for (var index = 0; index < children.size(); index++) {
                var known = children.get(index);
                if (!known.getId().equals(child.getId()) || known.getType() != child.getType()
                        || !Objects.equals(destinationKey(known), destinationKey(child))) {
                    continue;
                }
                // The rows around a list each contain it with their own rows.
                if (known instanceof RuntimeList knownList && child instanceof RuntimeList list) {
                    var merged = copyOf(knownList);
                    merged.rows.putAll(knownList.rows);
                    merged.rows.putAll(list.rows);
                    var mergedChildren = new ArrayList<>(knownList.getChildren());
                    list.getChildren().forEach(added -> addChild(mergedChildren, added));
                    merged.setChildren(mergedChildren);
                    // Without rows, a list only knows the inputs of its definition.
                    Stream.of(knownList, list).filter(part -> !part.rows.isEmpty() || merged.rows.isEmpty())
                            .forEach(part -> part.writableChildren.forEach(added -> addChild(merged.writableChildren, added)));
                    Stream.of(knownList, list).forEach(part -> part.definedChildren.forEach(added -> addChild(merged.definedChildren, added)));
                    children.set(index, merged);
                }
                return;
            }
            children.add(child);
        }

        @Nullable
        private static String destinationKey(@Nonnull BaseFormElement element) {
            return element instanceof BaseInputElement<?> input ? input.getDestinationKey() : null;
        }

        @Nonnull
        @Override
        public List<BaseFormElement> getRowChildren(@Nullable String rowId) {
            return rowId == null ? getChildren() : rows.getOrDefault(rowId, getChildren());
        }

        @Nonnull
        @Override
        public List<BaseFormElement> writableChildren() {
            return writableChildren;
        }

        @Nonnull
        @Override
        public List<BaseFormElement> definedChildren() {
            return definedChildren;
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
