package de.aivot.prosuna.backend.submission.services;

import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.ComputedElementState;
import de.aivot.prosuna.backend.elements.models.ComputedElementSubState;
import de.aivot.prosuna.backend.elements.models.ComputedElementStates;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseInputElement;
import de.aivot.prosuna.backend.elements.models.elements.LayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TableInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.elements.models.elements.layout.EffectiveReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.elements.services.AuthoredInputValueService;
import de.aivot.prosuna.backend.elements.utils.ElementStreamUtils;
import de.aivot.prosuna.backend.utils.StringUtils;
import de.aivot.prosuna.backend.process.models.ProcessDataValueUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * Builds the outbound destination payload from authored element values and the element tree.
 * <p>
 * The form model stores user input by element id, while downstream integrations usually expect a
 * domain-shaped payload addressed by destination keys. This service is the bridge between those
 * two representations: it walks the configured elements, looks up their effective values and
 * materializes the nested object/array structure described by each element's
 * {@code destinationKey}.
 * <p>
 * The implementation is intentionally structure-driven instead of value-driven. It only exports
 * values for elements that explicitly declare a destination key and it derives nesting from the
 * form definition itself. This keeps the payload stable and predictable even when unrelated values
 * exist in the effective value map.
 * <p>
 * In addition to regular dotted object paths, destination keys may address arrays. Numeric path
 * segments such as {@code members[0].first_name} target a concrete array slot, while {@code *}
 * behaves as a contextual wildcard:
 * <ul>
 *     <li>inside a replicating container it resolves to the current row index so repeated form
 *     rows can write into the matching payload item,</li>
 *     <li>outside a replicating container it is treated as a broadcast over the existing target
 *     array so a single value can be copied to all items.</li>
 * </ul>
 * This dual behavior allows form authors to mix row-local mappings with cross-cutting mappings
 * without needing separate transformation passes.
 */
@Service
public class ElementDataTransformService {
    private static final Object PAYLOAD_VALUE_NOT_FOUND = new Object();
    /** Takes the place of a row that only another list for the same array has. */
    private static final Map<String, Object> MISSING_ROW = Map.of("values", Map.of());

    /**
     * Creates a payload map for the given form tree.
     * <p>
     * The returned map is suitable for downstream submission targets that address data by
     * destination keys rather than internal element ids.
     *
     * @param rootElement the root of the form tree that defines which values should be exported
     *                    and where they should be written
     * @param effectiveValues the resolved element values keyed by element id
     * @return a newly built payload containing only data referenced by destination keys
     */
    @Nonnull
    public Map<String, Object> buildPayload(@Nullable BaseElement rootElement,
                                            @Nonnull Map<String, Object> effectiveValues) {
        return buildPayload(rootElement, effectiveValues, new HashMap<>());
    }

    /**
     * Creates a payload map from a runtime-derived form tree.
     * <p>
     * Dynamic element overrides may change structural export metadata such as
     * {@code destinationKey}. Passing the computed element states lets the traversal use the same
     * runtime element definition that produced the effective values.
     *
     * @param rootElement the static root of the form tree
     * @param effectiveValues the resolved element values keyed by element id
     * @param computedElementStates the runtime states containing optional element overrides
     * @return a newly built payload containing only data referenced by destination keys
     */
    @Nonnull
    public Map<String, Object> buildPayload(@Nullable BaseElement rootElement,
                                            @Nonnull Map<String, Object> effectiveValues,
                                            @Nonnull ComputedElementStates computedElementStates) {
        return buildPayload(rootElement, effectiveValues, computedElementStates, new HashMap<>());
    }

    /**
     * Creates a payload map for the given form tree.
     * <p>
     * The returned map is suitable for downstream submission targets that address data by
     * destination keys rather than internal element ids.
     *
     * @param rootElement the root of the form tree that defines which values should be exported
     *                    and where they should be written
     * @param effectiveValues the resolved element values keyed by element id
     * @param existingPayload an existing payload to patch the built payload onto
     * @return a newly built payload containing only data referenced by destination keys
     */
    @Nonnull
    public Map<String, Object> buildPayload(@Nullable BaseElement rootElement,
                                            @Nonnull Map<String, Object> effectiveValues,
                                            @Nonnull Map<String, Object> existingPayload) {
        return buildPayload(rootElement, effectiveValues, new ComputedElementStates(), existingPayload);
    }

    /**
     * Creates a payload map from a runtime-derived form tree and patches it onto an existing
     * payload.
     *
     * @param rootElement the static root of the form tree
     * @param effectiveValues the resolved element values keyed by element id
     * @param computedElementStates the runtime states containing optional element overrides
     * @param existingPayload an existing payload to patch the built payload onto
     * @return a newly built payload containing only data referenced by destination keys
     */
    @Nonnull
    public Map<String, Object> buildPayload(@Nullable BaseElement rootElement,
                                            @Nonnull Map<String, Object> effectiveValues,
                                            @Nonnull ComputedElementStates computedElementStates,
                                            @Nonnull Map<String, Object> existingPayload) {
        var payload = new LinkedHashMap<>(existingPayload);
        mergeDestinationKeyPayload(rootElement, effectiveValues, payload, List.of(), computedElementStates);
        return payload;
    }

    /**
     * Applies runtime-derived form values to a null-preserving copy of the current process data.
     * The supplied process data is not mutated. If no form tree is provided, an unchanged copy is
     * returned.
     *
     * @param rootElement the form tree defining which values are written and their destination keys
     * @param derivedRuntimeData the effective values and runtime element states to apply
     * @param currentProcessData the process data to copy and update
     * @return a copy of the process data with the mapped form values applied
     */
    @Nonnull
    public Map<String, Object> buildUpdatedProcessData(@Nullable BaseElement rootElement,
                                                       @Nonnull DerivedRuntimeElementData derivedRuntimeData,
                                                       @Nonnull Map<String, Object> currentProcessData) {
        var processDataCopy = JsonMapperFactory.Utils.convertToMapPreservingNulls(currentProcessData);
        return buildPayload(
                rootElement,
                derivedRuntimeData.getEffectiveValues(),
                derivedRuntimeData.getElementStates(),
                processDataCopy
        );
    }

    /**
     * Applies runtime-derived form values like
     * {@link #buildUpdatedProcessData(BaseElement, DerivedRuntimeElementData, Map)}, but keeps data that the form does
     * not contain with its row when rows were added, removed or moved. Rows are matched by ID instead of position, and
     * new rows start without data of another row.
     *
     * @param rootElements  the form trees, whose element IDs differ. Where several write to the same destination, the
     *                      first one decides the value and, for an array, which rows it has.
     * @param currentValues the values that the rows of the form are based on, with the IDs that the form used
     */
    @Nonnull
    public Map<String, Object> buildUpdatedProcessData(@Nonnull List<? extends BaseElement> rootElements,
                                                       @Nonnull DerivedRuntimeElementData derivedRuntimeData,
                                                       @Nonnull Map<String, Object> currentProcessData,
                                                       @Nonnull AuthoredElementValues currentValues) {
        return buildUpdatedProcessData(rootElements, derivedRuntimeData, currentProcessData, currentValues, List.of());
    }

    /**
     * Applies the values like the method above to forms whose rows have dynamic structures. The structure of a row that
     * the form removed is unknown to the form, but its fields can address arrays that no other row does.
     *
     * @param currentInputs the inputs of the rows in the current values, see {@link ElementStreamUtils#collectRuntimeInputs}
     */
    @Nonnull
    public Map<String, Object> buildUpdatedProcessData(@Nonnull List<? extends BaseElement> rootElements,
                                                       @Nonnull DerivedRuntimeElementData derivedRuntimeData,
                                                       @Nonnull Map<String, Object> currentProcessData,
                                                       @Nonnull AuthoredElementValues currentValues,
                                                       @Nonnull List<BaseFormElement> currentInputs) {
        var processDataCopy = JsonMapperFactory.Utils.convertToMapPreservingNulls(currentProcessData);
        // A copy, because lists that share an array get the same rows.
        var effectiveValues = JsonMapperFactory.Utils.convertToMapPreservingNulls(derivedRuntimeData.getEffectiveValues());
        var elementStates = derivedRuntimeData.getElementStates();
        var rowOrders = new HashMap<List<String>, RowOrder>();
        for (var rootElement : rootElements) {
            alignRows(rootElement, effectiveValues, elementStates, processDataCopy, List.of(), currentValues, currentInputs, List.of(), rowOrders);
        }
        for (var rootElement : rootElements.reversed()) {
            processDataCopy = buildPayload(rootElement, effectiveValues, elementStates, processDataCopy);
        }
        return processDataCopy;
    }

    /**
     * The order of the rows in an array. All lists that address the array share it, and each of them can add rows to it.
     *
     * @param indices      the original positions of the rows, with {@link #NEW_ROW} for new rows and {@link #UNRELATED_ROW}
     *                     for rows that only write to other arrays
     * @param originalSize the number of original rows that the list deciding the order has shown
     * @param newRecords   what the new rows write into the array, by their position in the order
     * @param lists        the lists that write the whole array, which would drop the rows that another list adds
     */
    private record RowOrder(@Nonnull List<Integer> indices,
                            int originalSize,
                            @Nonnull Map<Integer, Object> newRecords,
                            @Nonnull List<OrderedList> lists) {
        private static final int NEW_ROW = -1;
        private static final int UNRELATED_ROW = -2;

        private void addRow(int index, @Nullable Object newRecord) {
            newRecords.put(indices.size(), newRecord);
            indices.add(index);
            for (var list : lists) {
                list.rows().add(MISSING_ROW);
                // A list without rows has no value.
                list.effectiveValues().put(list.id(), list.rows());
            }
        }
    }

    private record OrderedList(@Nonnull Map<String, Object> effectiveValues, @Nonnull String id, @Nonnull List<Object> rows) {
    }

    /**
     * Brings the rows in the payload into the order of the form, because values are written to rows by position.
     *
     * @param effectiveValues the values of the form, in which later lists get the rows of the first one for the same array
     * @param payloadPath     the path of the payload in the process data, which is not empty for the payload of a row
     * @param currentInputs   the inputs of the scope in the current values, or none if they are the same
     * @param rowOrders       the rows of all arrays that are in order already, by their path in the process data
     */
    private void alignRows(@Nonnull BaseElement element,
                           @Nonnull Map<String, Object> effectiveValues,
                           @Nonnull ComputedElementStates computedElementStates,
                           @Nonnull Map<String, Object> payload,
                           @Nonnull List<String> payloadPath,
                           @Nonnull AuthoredElementValues currentValues,
                           @Nonnull List<BaseFormElement> currentInputs,
                           @Nonnull List<Integer> replicationIndices,
                           @Nonnull Map<List<String>, RowOrder> rowOrders) {
        var elementState = computedElementStates.get(element.getId());
        var runtimeElement = resolveRuntimeElement(element, elementState);
        if (!(runtimeElement instanceof ReplicatingContainerLayoutElement replicatingContainer)) {
            if (runtimeElement instanceof LayoutElement<?> layoutElement) {
                for (var child : layoutElement.getChildren()) {
                    alignRows(child, effectiveValues, computedElementStates, payload, payloadPath, currentValues, currentInputs, replicationIndices, rowOrders);
                }
            }
            return;
        }

        if (!effectiveValues.containsKey(replicatingContainer.getId())) {
            return;
        }

        // A list without rows has no value.
        var rows = effectiveValues.get(replicatingContainer.getId()) instanceof List<?> list ? list : List.of();
        var currentRows = Objects.requireNonNullElse(
                ReplicatingContainerLayoutElement._formatValue(currentValues.getLiteral(replicatingContainer.getId())),
                List.<ReplicatingContainerLayoutElementValue>of()
        );
        List<Integer> currentIndices = new ArrayList<>();
        for (var row : rows) {
            currentIndices.add(findUnusedRowIndex(currentRows, resolveReplicatingContainerItemId(row), currentIndices));
        }

        var currentContainer = currentInputs.stream()
                .filter(input -> replicatingContainer.getId().equals(input.getId()))
                .filter(ReplicatingContainerLayoutElement.class::isInstance)
                .map(ReplicatingContainerLayoutElement.class::cast)
                .findFirst()
                .orElse(null);
        var rowListSegments = findRowListSegments(replicatingContainer, elementState, currentContainer, !currentRows.isEmpty(), replicationIndices);
        // Several containers can address the same array. The first one decides its rows, and the others follow it,
        // because values written by position would otherwise end up in the row of someone else.
        var sharedSegments = rowListSegments.stream().filter(segments -> rowOrders.containsKey(append(payloadPath, segments))).toList();
        var orderedRows = new ArrayList<Object>(rows);
        if (!sharedSegments.isEmpty()) {
            orderedRows.clear();
            currentIndices = followOrder(replicatingContainer, elementState, rows, currentIndices, orderedRows,
                    rowListSegments, sharedSegments, payload, payloadPath, replicationIndices, rowOrders);
        }
        rows = orderedRows;
        if (!rows.isEmpty() || effectiveValues.get(replicatingContainer.getId()) != null) {
            effectiveValues.put(replicatingContainer.getId(), rows);
        }
        var hasOwnRows = StringUtils.isNotNullOrEmpty(replicatingContainer.getDestinationKey());
        for (var segments : rowListSegments) {
            var path = append(payloadPath, segments);
            if (!rowOrders.containsKey(path)) {
                var newRecords = new HashMap<Integer, Object>();
                for (var rowIndex = 0; rowIndex < rows.size(); rowIndex++) {
                    if (currentIndices.get(rowIndex) == RowOrder.NEW_ROW) {
                        newRecords.put(rowIndex, buildRecord(replicatingContainer, elementState, rows.get(rowIndex), segments, replicationIndices));
                    }
                }
                rowOrders.put(path, new RowOrder(new ArrayList<>(currentIndices), currentRows.size(), newRecords, new ArrayList<>()));
                if (readPayloadValue(payload, segments, 0) instanceof List<?> items) {
                    var alignedItems = new LinkedList<Object>();
                    for (var currentIndex : currentIndices) {
                        alignedItems.add(currentIndex >= 0 && currentIndex < items.size() ? items.get(currentIndex) : null);
                    }
                    // Rows without a value must not leave empty entries. Writing a value extends the array again.
                    while (!alignedItems.isEmpty() && alignedItems.getLast() == null) {
                        alignedItems.removeLast();
                    }
                    writePayloadValue(payload, segments, 0, alignedItems);
                }
            }
            if (hasOwnRows) {
                rowOrders.get(path).lists().add(new OrderedList(effectiveValues, replicatingContainer.getId(), orderedRows));
            }
        }

        var alignedItems = resolveExistingReplicatingContainerItems(payload, replicatingContainer, replicationIndices);
        if (!hasOwnRows) {
            removeMissingValues(replicatingContainer, elementState, rows, currentRows, currentIndices, payload, replicationIndices);
        }
        for (var rowIndex = 0; rowIndex < rows.size(); rowIndex++) {
            var rowValues = resolveReplicatingContainerItemValues(rows.get(rowIndex));
            if (rowValues == null) {
                continue;
            }

            var currentIndex = currentIndices.get(rowIndex);
            // A shared array can have more rows than the values of this container.
            var currentRow = currentIndex >= 0 && currentIndex < currentRows.size() ? currentRows.get(currentIndex) : null;
            var currentRowValues = currentRow == null ? null : currentRow.getValues();
            for (var child : replicatingContainer.getChildren()) {
                alignRows(
                        child,
                        rowValues,
                        resolveReplicatingContainerItemStates(elementState, rows.get(rowIndex), rowIndex),
                        hasOwnRows ? resolveExistingReplicatingContainerItemPayload(alignedItems, rowIndex) : payload,
                        hasOwnRows
                                ? append(append(payloadPath, rowListSegments.iterator().next()), List.of(String.valueOf(rowIndex)))
                                : payloadPath,
                        currentRowValues == null ? new AuthoredElementValues() : currentRowValues,
                        currentRow == null || currentContainer == null ? List.of() : currentContainer.getRowChildren(currentRow.getId()),
                        appendReplicationIndex(replicationIndices, rowIndex),
                        rowOrders
                );
            }
        }
    }

    /**
     * Brings the rows of a list into the order that another list has decided for the arrays which both address. Rows are
     * only left out if somebody removed them from the deciding list and they have no data in another array.
     *
     * @param arrangedRows   receives the rows, with {@link #MISSING_ROW} for those that this list does not have
     * @param sharedSegments the arrays with an order, which gets the rows that only this list has
     * @return the original positions of the arranged rows
     */
    @Nonnull
    private List<Integer> followOrder(@Nonnull ReplicatingContainerLayoutElement replicatingContainer,
                                      @Nullable ComputedElementState containerState,
                                      @Nonnull List<?> rows,
                                      @Nonnull List<Integer> currentIndices,
                                      @Nonnull List<Object> arrangedRows,
                                      @Nonnull Set<List<String>> rowListSegments,
                                      @Nonnull List<List<String>> sharedSegments,
                                      @Nonnull Map<String, Object> payload,
                                      @Nonnull List<String> payloadPath,
                                      @Nonnull List<Integer> replicationIndices,
                                      @Nonnull Map<List<String>, RowOrder> rowOrders) {
        var orders = sharedSegments.stream().collect(Collectors.toMap(Function.identity(), segments -> rowOrders.get(append(payloadPath, segments))));
        var order = orders.get(sharedSegments.getFirst());
        var sharedIds = new ArrayList<List<String>>();
        for (var rowIndex = 0; rowIndex < rows.size(); rowIndex++) {
            sharedIds.add(findSharedInputs(replicatingContainer, containerState, rows.get(rowIndex), rowIndex, payloadPath, replicationIndices, rowOrders).toList());
        }
        var arrangedIndices = new ArrayList<Integer>();
        var openRows = IntStream.range(0, rows.size()).boxed().collect(Collectors.toCollection(ArrayList::new));
        for (var index = 0; index < order.indices().size(); index++) {
            var position = index;
            var orderedIndex = order.indices().get(position);
            var row = openRows.stream()
                    // New rows of both lists belong together, unless they contradict each other.
                    .filter(open -> currentIndices.get(open).equals(orderedIndex) && (orderedIndex != RowOrder.NEW_ROW
                            || orders.entrySet().stream().noneMatch(entry -> contradicts(entry.getValue().newRecords().get(position),
                            buildRecord(replicatingContainer, containerState, rows.get(open), entry.getKey(), replicationIndices)))))
                    .findFirst()
                    // The deciding list can address a shorter array. The further rows of this list take the place of its new
                    // rows, which would otherwise leave empty entries in the longer arrays, unless they have a value there.
                    .or(() -> openRows.stream()
                            .filter(open -> orderedIndex == RowOrder.NEW_ROW && currentIndices.get(open) >= order.originalSize()
                                    && !hasValue(rows.get(open), sharedIds.get(open)))
                            .findFirst())
                    .orElse(null);
            openRows.remove(row);
            arrangedRows.add(row == null ? MISSING_ROW : rows.get(row));
            arrangedIndices.add(row == null ? orderedIndex : currentIndices.get(row));
            if (row != null && orderedIndex == RowOrder.NEW_ROW && currentIndices.get(row) >= 0) {
                // The new row keeps its values, which the further row in its place does not have.
                removeInputs(rows.get(row), sharedIds.get(row));
            }
        }

        for (var row : openRows) {
            var index = currentIndices.get(row);
            // Somebody removed the row from the deciding list, but its data in other arrays are still there.
            var isUnrelated = index >= 0 && index < order.originalSize();
            if (isUnrelated) {
                if (rowListSegments.stream().noneMatch(segments -> !orders.containsKey(segments)
                        && readPayloadValue(payload, segments, 0) instanceof List<?> items && index < items.size() && items.get(index) != null)) {
                    continue;
                }
                removeInputs(rows.get(row), sharedIds.get(row));
            }
            arrangedRows.add(rows.get(row));
            arrangedIndices.add(index);
            orders.forEach((segments, shared) -> shared.addRow(isUnrelated ? RowOrder.UNRELATED_ROW : index,
                    index == RowOrder.NEW_ROW ? buildRecord(replicatingContainer, containerState, rows.get(row), segments, replicationIndices) : null));
        }
        return arrangedIndices;
    }

    private boolean hasValue(@Nullable Object row, @Nonnull List<String> ids) {
        return resolveReplicatingContainerItemValues(row) instanceof Map<String, Object> values && ids.stream().anyMatch(id -> values.get(id) != null);
    }

    private void removeInputs(@Nullable Object row, @Nonnull List<String> ids) {
        if (resolveReplicatingContainerItemValues(row) instanceof Map<String, Object> values) {
            ids.forEach(values::remove);
        }
    }

    /** What a row writes into one of its arrays, which tells whether new rows of two lists can be the same one. */
    @Nullable
    private Object buildRecord(@Nonnull ReplicatingContainerLayoutElement replicatingContainer,
                               @Nullable ComputedElementState containerState,
                               @Nullable Object row,
                               @Nonnull List<String> segments,
                               @Nonnull List<Integer> replicationIndices) {
        var payload = new LinkedHashMap<String, Object>();
        mergeReplicatingContainerPayload(replicatingContainer, Map.of(replicatingContainer.getId(), Collections.singletonList(row)), payload, replicationIndices, containerState);
        var record = readPayloadValue(payload, append(segments, List.of("0")), 0);
        return record == PAYLOAD_VALUE_NOT_FOUND ? null : record;
    }

    private static boolean contradicts(@Nullable Object first, @Nullable Object second) {
        if (first instanceof Map<?, ?> firstMap && second instanceof Map<?, ?> secondMap) {
            return firstMap.entrySet().stream().anyMatch(entry -> contradicts(entry.getValue(), secondMap.get(entry.getKey())));
        }
        return first != null && second != null && !first.equals(second);
    }

    /**
     * The rows of a form without own array can belong to several arrays, of which some are shorter. Without a value, a row
     * must not extend an array that did not contain it, unless a later row extends the array anyway. A new row without any
     * value stays as an empty one.
     */
    private void removeMissingValues(@Nonnull ReplicatingContainerLayoutElement replicatingContainer,
                                     @Nullable ComputedElementState containerState,
                                     @Nonnull List<?> rows,
                                     @Nonnull List<ReplicatingContainerLayoutElementValue> currentRows,
                                     @Nonnull List<Integer> currentIndices,
                                     @Nonnull Map<String, Object> payload,
                                     @Nonnull List<Integer> replicationIndices) {
        var extendedSegments = new HashSet<List<String>>();
        for (var rowIndex = rows.size() - 1; rowIndex >= 0; rowIndex--) {
            var rowValues = resolveReplicatingContainerItemValues(rows.get(rowIndex));
            if (rowValues == null) {
                continue;
            }
            var idsBySegments = findRowInputs(replicatingContainer, containerState, rows.get(rowIndex), rowIndex, replicationIndices);
            var currentIndex = currentIndices.get(rowIndex);
            var isNewEmptyRow = currentIndex < 0 && idsBySegments.values().stream().flatMap(List::stream).allMatch(id -> rowValues.get(id) == null);
            var currentRowValues = currentIndex >= 0 && currentIndex < currentRows.size() ? currentRows.get(currentIndex).getValues() : null;
            for (var entry : idsBySegments.entrySet()) {
                var ids = entry.getValue();
                var isMissing = (!(readPayloadValue(payload, entry.getKey(), 0) instanceof List<?> items) || items.size() <= rowIndex)
                        && (currentRowValues == null || ids.stream().noneMatch(currentRowValues::containsKey));
                if (isMissing && !isNewEmptyRow && !extendedSegments.contains(entry.getKey()) && ids.stream().allMatch(id -> rowValues.get(id) == null)) {
                    ids.forEach(rowValues::remove);
                } else if (ids.stream().anyMatch(rowValues::containsKey)) {
                    extendedSegments.add(entry.getKey());
                }
            }
        }
    }

    /** The IDs of the inputs in a row by the path of the array that they address. */
    @Nonnull
    private Map<List<String>, List<String>> findRowInputs(@Nonnull ReplicatingContainerLayoutElement replicatingContainer,
                                                          @Nullable ComputedElementState containerState,
                                                          @Nullable Object row,
                                                          int rowIndex,
                                                          @Nonnull List<Integer> replicationIndices) {
        var idsBySegments = new LinkedHashMap<List<String>, List<String>>();
        var rowStates = resolveReplicatingContainerItemStates(containerState, row, rowIndex);
        for (var child : replicatingContainer.getChildren()) {
            collectWildcardListSegments(child, rowStates, replicationIndices,
                    (segments, id) -> idsBySegments.computeIfAbsent(segments, key -> new ArrayList<>()).add(id));
        }
        return idsBySegments;
    }

    /** The IDs of the inputs in a row that address an array whose rows another list has decided. */
    @Nonnull
    private Stream<String> findSharedInputs(@Nonnull ReplicatingContainerLayoutElement replicatingContainer,
                                            @Nullable ComputedElementState containerState,
                                            @Nullable Object row,
                                            int rowIndex,
                                            @Nonnull List<String> payloadPath,
                                            @Nonnull List<Integer> replicationIndices,
                                            @Nonnull Map<List<String>, RowOrder> rowOrders) {
        return findRowInputs(replicatingContainer, containerState, row, rowIndex, replicationIndices).entrySet().stream()
                .filter(entry -> rowOrders.containsKey(append(payloadPath, entry.getKey())))
                .flatMap(entry -> entry.getValue().stream());
    }

    /**
     * Finds the arrays in the payload that hold the rows of a container: the one it addresses itself, or else those that
     * the wildcard destination keys of its children address, including the dynamic structures of its rows. The definition
     * only counts without rows, because a dynamic structure can replace the destination keys in it.
     *
     * @param currentContainer the container with the inputs of its current rows, or {@code null} if they are unknown
     * @param hasCurrentRows   whether there are rows in the current values
     */
    @Nonnull
    private Set<List<String>> findRowListSegments(@Nonnull ReplicatingContainerLayoutElement replicatingContainer,
                                                  @Nullable ComputedElementState containerState,
                                                  @Nullable ReplicatingContainerLayoutElement currentContainer,
                                                  boolean hasCurrentRows,
                                                  @Nonnull List<Integer> replicationIndices) {
        if (StringUtils.isNotNullOrEmpty(replicatingContainer.getDestinationKey())) {
            return Set.of(substituteWildcardSegments(
                    parseDestinationKeySegments(replicatingContainer.getDestinationKey()),
                    replicationIndices
            ));
        }

        var rowListSegments = new LinkedHashSet<List<String>>();
        BiConsumer<List<String>, String> collector = (segments, id) -> rowListSegments.add(segments);
        var knowsCurrentRows = hasCurrentRows && currentContainer != null;
        if (!knowsCurrentRows || hasRows(containerState)) {
            collectRowListSegments(replicatingContainer, containerState, replicationIndices, collector);
        }
        if (knowsCurrentRows) {
            collectRowListSegments(currentContainer, null, replicationIndices, collector);
        } else if (hasCurrentRows) {
            // Removed rows can have had the fields of the definition.
            collectRowListSegments(replicatingContainer, null, replicationIndices, collector);
        }
        return rowListSegments;
    }

    /**
     * Whether the data tell how many rows a container has, because the container or a field in its rows addresses an
     * array. Fields that only a dynamic structure in the rows adds do not count, because they are unknown without a row.
     *
     * @param depth the number of containers around this one
     */
    public boolean addressesRows(@Nonnull ReplicatingContainerLayoutElement replicatingContainer, int depth) {
        return !findRowListSegments(replicatingContainer, null, null, false, Collections.nCopies(depth, 0)).isEmpty();
    }

    private void collectRowListSegments(@Nonnull ReplicatingContainerLayoutElement replicatingContainer,
                                        @Nullable ComputedElementState containerState,
                                        @Nonnull List<Integer> replicationIndices,
                                        @Nonnull BiConsumer<List<String>, String> collector) {
        var rowStates = hasRows(containerState)
                ? containerState.getSubStates().stream().map(ComputedElementSubState::getStates).toList()
                : List.of(new ComputedElementStates());
        for (var states : rowStates) {
            for (var child : replicatingContainer.writableChildren()) {
                collectWildcardListSegments(child, states, replicationIndices, collector);
            }
        }
    }

    private static boolean hasRows(@Nullable ComputedElementState containerState) {
        return containerState != null && containerState.getSubStates() != null && !containerState.getSubStates().isEmpty();
    }

    /** @param collector receives the path of each array with the ID of the input that addresses it */
    private void collectWildcardListSegments(@Nonnull BaseElement element,
                                             @Nonnull ComputedElementStates computedElementStates,
                                             @Nonnull List<Integer> replicationIndices,
                                             @Nonnull BiConsumer<List<String>, String> collector) {
        var elementState = computedElementStates.get(element.getId());
        var runtimeElement = resolveRuntimeElement(element, elementState);
        if (runtimeElement instanceof BaseInputElement<?> inputElement && StringUtils.isNotNullOrEmpty(inputElement.getDestinationKey())) {
            var segments = substituteWildcardSegments(parseDestinationKeySegments(inputElement.getDestinationKey()), replicationIndices);
            var wildcardIndex = segments.indexOf("*");
            if (wildcardIndex > 0) {
                collector.accept(List.copyOf(segments.subList(0, wildcardIndex)), inputElement.getId());
            }
            // The keys inside a container with its own key are relative to its rows.
            return;
        }

        if (runtimeElement instanceof ReplicatingContainerLayoutElement replicatingContainer) {
            collectRowListSegments(replicatingContainer, elementState, replicationIndices, collector);
        } else if (runtimeElement instanceof LayoutElement<?> layoutElement) {
            for (var child : layoutElement.getChildren()) {
                collectWildcardListSegments(child, computedElementStates, replicationIndices, collector);
            }
        }
    }

    @Nonnull
    private static List<String> append(@Nonnull List<String> path, @Nonnull List<String> segments) {
        var appended = new ArrayList<>(path);
        appended.addAll(segments);
        return appended;
    }

    /** Uses each row once, so that a submitted row that repeats an ID does not get data of the original row. */
    private static int findUnusedRowIndex(@Nonnull List<ReplicatingContainerLayoutElementValue> rows,
                                          @Nullable String rowId,
                                          @Nonnull List<Integer> usedIndices) {
        for (var index = 0; index < rows.size(); index++) {
            if (rowId != null && rowId.equals(rows.get(index).getId()) && !usedIndices.contains(index)) {
                return index;
            }
        }
        return -1;
    }

    /**
     * Creates effective element values from a destination payload and the form tree.
     * <p>
     * This is the inverse view of {@link #buildPayload(BaseElement, Map)}. The payload alone is not
     * enough to reconstruct form values because only the element tree defines which destination
     * keys are relevant and how replicated rows should be grouped back into per-element values.
     *
     * @param rootElement the root of the form tree that defines which destination keys should be
     *                    read from the payload
     * @param payload the destination-shaped payload keyed by external data paths
     * @return effective values keyed by element id
     */
    @Nonnull
    public EffectiveElementValues buildEffectiveValues(@Nullable BaseElement rootElement,
                                                       @Nonnull Map<String, Object> payload) {
        var effectiveValues = new EffectiveElementValues();
        mergeEffectiveValues(rootElement, payload, effectiveValues, List.of(), "");
        return effectiveValues;
    }

    /**
     * Traverses the element tree and delegates payload generation based on element type.
     * <p>
     * Replication indices are carried alongside the traversal so nested writes can resolve
     * wildcard array segments relative to the current replicating-container row. Passing that
     * context through the traversal avoids coupling path resolution to a specific element type and
     * keeps wildcard handling consistent for all descendants.
     */
    private void mergeDestinationKeyPayload(@Nullable BaseElement element,
                                            @Nonnull Map<String, Object> effectiveValues,
                                            @Nonnull Map<String, Object> payload,
                                            @Nonnull List<Integer> replicationIndices,
                                            @Nonnull ComputedElementStates computedElementStates) {
        if (element == null) {
            return;
        }

        var elementState = computedElementStates.get(element.getId());
        var runtimeElement = resolveRuntimeElement(element, elementState);

        if (runtimeElement instanceof ReplicatingContainerLayoutElement replicatingContainer) {
            mergeReplicatingContainerPayload(replicatingContainer, effectiveValues, payload, replicationIndices, elementState);
            return;
        }

        if (runtimeElement instanceof BaseInputElement<?> inputElement) {
            mergeInputPayload(inputElement, effectiveValues, payload, replicationIndices);
        }

        if (runtimeElement instanceof LayoutElement<?> layoutElement) {
            for (var child : layoutElement.getChildren()) {
                mergeDestinationKeyPayload(child, effectiveValues, payload, replicationIndices, computedElementStates);
            }
        }
    }

    /**
     * Traverses the element tree and reconstructs effective element values from the payload.
     * <p>
     * The traversal mirrors the forward mapping so the same structural rules are used in both
     * directions. This keeps reverse mapping deterministic even when different elements point into
     * the same payload subtree.
     *
     * @param rowPath the {@link AuthoredInputValueService#rowPath path} of the row that contains the element, because
     *                rows can have different elements
     */
    private void mergeEffectiveValues(@Nullable BaseElement element,
                                      @Nonnull Map<String, Object> payload,
                                      @Nonnull EffectiveElementValues effectiveValues,
                                      @Nonnull List<Integer> replicationIndices,
                                      @Nonnull String rowPath) {
        if (element == null) {
            return;
        }

        if (element instanceof ReplicatingContainerLayoutElement replicatingContainer) {
            mergeReplicatingContainerEffectiveValues(replicatingContainer, payload, effectiveValues, replicationIndices, rowPath);
            return;
        }

        if (element instanceof BaseInputElement<?> inputElement) {
            mergeInputEffectiveValue(inputElement, payload, effectiveValues, replicationIndices);
        }

        if (element instanceof LayoutElement<?> layoutElement) {
            for (var child : layoutElement.getChildren()) {
                mergeEffectiveValues(child, payload, effectiveValues, replicationIndices, rowPath);
            }
        }
    }

    /**
     * Maps the value of a replicating container into the destination payload.
     * <p>
     * Replicating containers are special because they contribute both data and positional context.
     * Each item in the source list may become a payload object on its own, but the item index is
     * also relevant for descendant destination keys that use {@code *}. By propagating the current
     * item index to child traversal, the service can support destination keys such as
     * {@code members[*].first_name} without requiring child elements to know anything about their
     * surrounding container.
     * <p>
     * When the container itself has no destination key, its children still participate in payload
     * generation. This allows a replicating UI structure to write directly into an existing payload
     * array defined elsewhere instead of forcing a one-to-one mapping between UI containers and
     * payload containers.
     */
    private void mergeReplicatingContainerPayload(@Nonnull ReplicatingContainerLayoutElement replicatingContainer,
                                                  @Nonnull Map<String, Object> effectiveValues,
                                                  @Nonnull Map<String, Object> payload,
                                                  @Nonnull List<Integer> replicationIndices,
                                                  @Nullable ComputedElementState replicatingContainerState) {
        if (!effectiveValues.containsKey(replicatingContainer.getId())) {
            return;
        }

        var rawValue = effectiveValues.get(replicatingContainer.getId());
        if (rawValue == null) {
            writePayloadValue(payload, replicatingContainer.getDestinationKey(), null, replicationIndices);
            return;
        }

        if (!(rawValue instanceof List<?> rawItems)) {
            writePayloadValue(payload, replicatingContainer.getDestinationKey(), rawValue, replicationIndices);
            return;
        }

        var existingItems = resolveExistingReplicatingContainerItems(
                payload,
                replicatingContainer,
                replicationIndices
        );
        var mappedItems = new LinkedList<Object>();
        for (var itemIndex = 0; itemIndex < rawItems.size(); itemIndex++) {
            var rawItem = rawItems.get(itemIndex);
            var itemEffectiveValues = resolveReplicatingContainerItemValues(rawItem);
            if (itemEffectiveValues == null) {
                mappedItems.add(rawItem);
                continue;
            }

            var itemReplicationIndices = appendReplicationIndex(replicationIndices, itemIndex);
            var itemElementStates = resolveReplicatingContainerItemStates(replicatingContainerState, rawItem, itemIndex);

            if (StringUtils.isNullOrEmpty(replicatingContainer.getDestinationKey())) {
                for (var child : replicatingContainer.getChildren()) {
                    mergeDestinationKeyPayload(child, itemEffectiveValues, payload, itemReplicationIndices, itemElementStates);
                }

                continue;
            }

            var itemPayload = resolveExistingReplicatingContainerItemPayload(existingItems, itemIndex);
            for (var child : replicatingContainer.getChildren()) {
                mergeDestinationKeyPayload(child, itemEffectiveValues, itemPayload, itemReplicationIndices, itemElementStates);
            }

            mappedItems.add(itemPayload);
        }
        // Another list decides whether the array gets longer.
        while (mappedItems.size() > existingItems.size() && rawItems.get(mappedItems.size() - 1) == MISSING_ROW) {
            mappedItems.removeLast();
        }

        // A list without rows of its own has no value.
        var value = mappedItems.isEmpty() && !rawItems.isEmpty() ? null : mappedItems;
        writePayloadValue(payload, replicatingContainer.getDestinationKey(), value, replicationIndices);
    }

    @Nonnull
    private BaseElement resolveRuntimeElement(@Nonnull BaseElement element,
                                              @Nullable ComputedElementState elementState) {
        return elementState != null && elementState.getOverride() != null
                ? elementState.getOverride()
                : element;
    }

    @Nonnull
    private ComputedElementStates resolveReplicatingContainerItemStates(@Nullable ComputedElementState elementState,
                                                                        @Nullable Object rawItem,
                                                                        int itemIndex) {
        var subStates = elementState != null ? elementState.getSubStates() : null;
        if (subStates == null) {
            return new ComputedElementStates();
        }

        var itemId = resolveReplicatingContainerItemId(rawItem);
        if (itemId != null) {
            for (ComputedElementSubState subState : subStates) {
                if (itemId.equals(subState.getId())) {
                    return subState.getStates();
                }
            }
        }

        return itemIndex >= 0 && itemIndex < subStates.size() ? subStates.get(itemIndex).getStates() : new ComputedElementStates();
    }

    @Nullable
    private String resolveReplicatingContainerItemId(@Nullable Object rawItem) {
        if (rawItem == null) {
            return null;
        }

        if (rawItem instanceof EffectiveReplicatingContainerLayoutElementValue row) {
            return row.getId();
        }
        if (rawItem instanceof Map<?, ?> map) {
            return StringUtils.toNullableTrimmedString(map.get("id"));
        }

        var itemValues = ReplicatingContainerLayoutElement._formatValue(List.of(rawItem));
        return itemValues == null || itemValues.isEmpty() ? null : itemValues.getFirst().getId();
    }

    @Nonnull
    private List<?> resolveExistingReplicatingContainerItems(@Nonnull Map<String, Object> payload,
                                                             @Nonnull ReplicatingContainerLayoutElement replicatingContainer,
                                                             @Nonnull List<Integer> replicationIndices) {
        if (StringUtils.isNullOrEmpty(replicatingContainer.getDestinationKey())) {
            return List.of();
        }

        var existingContainerValue = readPayloadValue(
                payload,
                replicatingContainer.getDestinationKey(),
                replicationIndices
        );
        return existingContainerValue instanceof List<?> existingItems ? existingItems : List.of();
    }

    @Nonnull
    private LinkedHashMap<String, Object> resolveExistingReplicatingContainerItemPayload(@Nonnull List<?> existingItems,
                                                                                         int itemIndex) {
        if (itemIndex >= 0 && itemIndex < existingItems.size() && existingItems.get(itemIndex) instanceof Map<?, ?> existingItemMap) {
            return toStringObjectMap(existingItemMap);
        }

        return new LinkedHashMap<>();
    }

    /**
     * Reconstructs the effective value of a replicating container from the payload.
     * <p>
     * Containers with their own destination key read an explicit list subtree and map each item
     * back into row-local effective values. Containers without a destination key infer their row
     * count from descendant wildcard paths and then read each row directly from the surrounding
     * payload. This preserves the same flexibility as the forward mapping where row data may either
     * live under a dedicated array node or be written into an externally owned array.
     */
    private void mergeReplicatingContainerEffectiveValues(@Nonnull ReplicatingContainerLayoutElement replicatingContainer,
                                                          @Nonnull Map<String, Object> payload,
                                                          @Nonnull EffectiveElementValues effectiveValues,
                                                          @Nonnull List<Integer> replicationIndices,
                                                          @Nonnull String rowPath) {
        if (StringUtils.isNotNullOrEmpty(replicatingContainer.getDestinationKey())) {
            var rawValue = readPayloadValue(payload, replicatingContainer.getDestinationKey(), replicationIndices);
            if (rawValue == PAYLOAD_VALUE_NOT_FOUND) {
                return;
            }

            if (rawValue == null) {
                effectiveValues.put(replicatingContainer.getId(), null);
                return;
            }

            if (!(rawValue instanceof List<?> rawItems)) {
                effectiveValues.put(replicatingContainer.getId(), rawValue);
                return;
            }

            var mappedItems = new LinkedList<Object>();
            for (var itemIndex = 0; itemIndex < rawItems.size(); itemIndex++) {
                var rawItem = rawItems.get(itemIndex);
                if (rawItem instanceof Map<?, ?> rawItemMap) {
                    var itemPayload = toStringObjectMap(rawItemMap);
                    var itemEffectiveValues = new EffectiveElementValues();
                    var itemReplicationIndices = appendReplicationIndex(replicationIndices, itemIndex);

                    var itemPath = AuthoredInputValueService.rowPath(rowPath, replicatingContainer.getId(), itemIndex);
                    for (var child : replicatingContainer.getRowChildren(AuthoredInputValueService.rowId(itemPath))) {
                        mergeEffectiveValues(child, itemPayload, itemEffectiveValues, itemReplicationIndices, itemPath);
                    }

                    mappedItems.add(createReplicatingContainerItemValue(
                            itemEffectiveValues,
                            resolveReplicatingContainerItemId(rawItemMap)
                    ));
                } else {
                    mappedItems.add(rawItem);
                }
            }

            effectiveValues.put(replicatingContainer.getId(), mappedItems);
            return;
        }

        var rowCount = determineReplicationItemCount(replicatingContainer, payload, replicationIndices);
        if (rowCount <= 0) {
            return;
        }

        var mappedItems = new LinkedList<Object>();
        for (var itemIndex = 0; itemIndex < rowCount; itemIndex++) {
            var itemEffectiveValues = new EffectiveElementValues();
            var itemReplicationIndices = appendReplicationIndex(replicationIndices, itemIndex);

            var itemPath = AuthoredInputValueService.rowPath(rowPath, replicatingContainer.getId(), itemIndex);
            for (var child : replicatingContainer.getRowChildren(AuthoredInputValueService.rowId(itemPath))) {
                mergeEffectiveValues(child, payload, itemEffectiveValues, itemReplicationIndices, itemPath);
            }

            mappedItems.add(createReplicatingContainerItemValue(itemEffectiveValues));
        }

        effectiveValues.put(replicatingContainer.getId(), mappedItems);
    }

    @Nullable
    private Map<String, Object> resolveReplicatingContainerItemValues(@Nullable Object rawItem) {
        if (rawItem instanceof EffectiveReplicatingContainerLayoutElementValue row) {
            return row.getValues() == null ? Map.of() : row.getValues();
        }
        if (rawItem instanceof Map<?, ?> map) {
            var values = map.containsKey("values") ? map.get("values") : map;
            return values instanceof Map<?, ?> valueMap ? toStringObjectMap(valueMap) : null;
        }
        return null;
    }

    @Nonnull
    private EffectiveReplicatingContainerLayoutElementValue createReplicatingContainerItemValue(@Nonnull EffectiveElementValues itemEffectiveValues) {
        return createReplicatingContainerItemValue(itemEffectiveValues, null);
    }

    @Nonnull
    private EffectiveReplicatingContainerLayoutElementValue createReplicatingContainerItemValue(@Nonnull EffectiveElementValues itemEffectiveValues,
                                                                                      @Nullable String itemId) {
        var id = StringUtils.toNullableTrimmedString(itemId);
        return new EffectiveReplicatingContainerLayoutElementValue()
                .setId(id != null ? id : UUID.randomUUID().toString())
                .setValues(itemEffectiveValues);
    }

    @Nullable
    private String resolveReplicatingContainerItemId(@Nonnull Map<?, ?> rawItemMap) {
        return StringUtils.toNullableTrimmedString(rawItemMap.get("id"));
    }

    /**
     * Writes a single input element value into the destination payload.
     * <p>
     * Inputs are only exported when both a destination key is configured and an effective value is
     * present. This keeps the generated payload aligned with explicit mapping intent and prevents
     * accidental leakage of internal-only elements.
     */
    private void mergeInputPayload(@Nonnull BaseInputElement<?> inputElement,
                                   @Nonnull Map<String, Object> effectiveValues,
                                   @Nonnull Map<String, Object> payload,
                                   @Nonnull List<Integer> replicationIndices) {
        if (StringUtils.isNullOrEmpty(inputElement.getDestinationKey()) || !effectiveValues.containsKey(inputElement.getId())) {
            return;
        }

        var value = effectiveValues.get(inputElement.getId());
        if (inputElement instanceof TableInputElement && value instanceof List<?> rows) {
            value = rows.stream().map(ElementDataTransformService::withoutRecordKey).toList();
        }
        writePayloadValue(
                payload,
                inputElement.getDestinationKey(),
                value,
                replicationIndices
        );
    }

    @Nullable
    private static Object withoutRecordKey(@Nullable Object row) {
        if (!(row instanceof Map<?, ?> values) || !values.containsKey(TableInputElement.RECORD_KEY)) {
            return row;
        }
        var copy = new LinkedHashMap<Object, Object>(values);
        copy.remove(TableInputElement.RECORD_KEY);
        return copy;
    }

    /**
     * Reads a single input element value from the payload and stores it under the element id.
     * <p>
     * Missing payload paths are ignored so partial payloads do not create synthetic effective
     * values. An explicit {@code null} at the destination path is preserved because it carries
     * semantic meaning distinct from the absence of the path.
     */
    private void mergeInputEffectiveValue(@Nonnull BaseInputElement<?> inputElement,
                                          @Nonnull Map<String, Object> payload,
                                          @Nonnull EffectiveElementValues effectiveValues,
                                          @Nonnull List<Integer> replicationIndices) {
        if (StringUtils.isNullOrEmpty(inputElement.getDestinationKey())) {
            return;
        }

        var value = readPayloadValue(payload, inputElement.getDestinationKey(), replicationIndices);
        if (value == PAYLOAD_VALUE_NOT_FOUND) {
            return;
        }

        effectiveValues.put(inputElement.getId(), value);
    }

    /**
     * Parses a destination key and forwards it to the structural writer.
     * <p>
     * Wildcard substitution is performed before the actual write so downstream container handling
     * can work with a uniform segment model. Any wildcard that cannot be resolved from replication
     * context remains untouched and is later interpreted as a broadcast over an existing array.
     */
    private void writePayloadValue(@Nonnull Map<String, Object> payload,
                                   @Nullable String destinationKey,
                                   @Nullable Object value,
                                   @Nonnull List<Integer> replicationIndices) {
        var segments = parseDestinationKeySegments(destinationKey);
        if (segments.isEmpty()) {
            return;
        }

        // Destination payloads must stay JSON-compatible so downstream merge/diff logic does not
        // accidentally compare raw Java time objects against already serialized strings.
        var normalizedValue = normalizePayloadValue(value);

        writePayloadValue(
                payload,
                substituteWildcardSegments(segments, replicationIndices),
                0,
                normalizedValue
        );
    }

    @Nullable
    private Object normalizePayloadValue(@Nullable Object value) {
        if (value == null) {
            return null;
        }

        return JsonMapperFactory
                .getInstance()
                .convertValue(value, Object.class);
    }

    /**
     * Resolves a destination key against the payload and returns the addressed value.
     * <p>
     * Known replication indices are substituted first so row-local reads target a concrete array
     * item. Any remaining wildcard is interpreted as a broadcast read and resolves to the first
     * matching value in the array, which mirrors the forward behavior where a single input value
     * may be written to all items of an existing array.
     */
    @Nullable
    private Object readPayloadValue(@Nonnull Map<String, Object> payload,
                                    @Nullable String destinationKey,
                                    @Nonnull List<Integer> replicationIndices) {
        var segments = parseDestinationKeySegments(destinationKey);
        if (segments.isEmpty()) {
            return PAYLOAD_VALUE_NOT_FOUND;
        }

        return readPayloadValue(payload, substituteWildcardSegments(segments, replicationIndices), 0);
    }

    /**
     * Recursively materializes the map/list structure addressed by the provided path segments.
     * <p>
     * This method supports three write modes:
     * <ul>
     *     <li>object traversal for regular path segments,</li>
     *     <li>indexed array access for numeric segments,</li>
     *     <li>array broadcast for unresolved {@code *} segments.</li>
     * </ul>
     * The method creates intermediate containers on demand because destination keys describe the
     * desired payload shape declaratively. That allows payload authors to specify deeply nested
     * targets without pre-initializing the entire structure elsewhere.
     */
    private void writePayloadValue(@Nonnull Object container,
                                   @Nonnull List<String> segments,
                                   int currentIndex,
                                   @Nullable Object value) {
        var segment = segments.get(currentIndex);
        var isLastSegment = currentIndex == segments.size() - 1;

        if (container instanceof Map<?, ?> currentMapContainer) {
            var currentMap = toStringObjectMap(currentMapContainer);
            if (isLastSegment) {
                currentMap.put(segment, value);
                return;
            }

            var nextSegment = segments.get(currentIndex + 1);
            var nextContainer = ensureChildContainer(currentMap.get(segment), nextSegment);
            currentMap.put(segment, nextContainer);
            writePayloadValue(nextContainer, segments, currentIndex + 1, value);
            return;
        }

        if (container instanceof List<?> currentListContainer) {
            var currentList = toMutableList(currentListContainer);

            if ("*".equals(segment)) {
                if (currentList.isEmpty()) {
                    return;
                }

                if (isLastSegment) {
                    Collections.fill(currentList, value);
                    return;
                }

                var nextSegment = segments.get(currentIndex + 1);
                for (var i = 0; i < currentList.size(); i++) {
                    var nextContainer = ensureChildContainer(currentList.get(i), nextSegment);
                    currentList.set(i, nextContainer);
                    writePayloadValue(nextContainer, segments, currentIndex + 1, value);
                }
                return;
            }

            if (!isArrayIndex(segment)) {
                return;
            }

            var arrayIndex = Integer.parseInt(segment);
            ensureListSize(currentList, arrayIndex + 1);
            if (isLastSegment) {
                currentList.set(arrayIndex, value);
                return;
            }

            var nextSegment = segments.get(currentIndex + 1);
            var nextContainer = ensureChildContainer(currentList.get(arrayIndex), nextSegment);
            currentList.set(arrayIndex, nextContainer);
            writePayloadValue(nextContainer, segments, currentIndex + 1, value);
        }
    }

    /**
     * Recursively resolves a value from a map/list payload structure.
     * <p>
     * Unresolved wildcard segments perform a fan-out read over the current array and return the
     * first matching value. This is sufficient for reverse-mapping broadcast values back into a
     * single effective value while remaining deterministic if all broadcast targets contain the
     * same data.
     */
    @Nullable
    private Object readPayloadValue(@Nullable Object container,
                                    @Nonnull List<String> segments,
                                    int currentIndex) {
        if (container == null) {
            return PAYLOAD_VALUE_NOT_FOUND;
        }

        var segment = segments.get(currentIndex);
        var isLastSegment = currentIndex == segments.size() - 1;

        if (container instanceof Map<?, ?> currentMap) {
            if (!(currentMap.containsKey(segment) && currentMap.get(segment) != PAYLOAD_VALUE_NOT_FOUND)) {
                return PAYLOAD_VALUE_NOT_FOUND;
            }

            var value = currentMap.get(segment);
            if (isLastSegment) {
                return value;
            }

            return readPayloadValue(value, segments, currentIndex + 1);
        }

        if (container instanceof List<?> currentList) {
            if ("*".equals(segment)) {
                for (var item : currentList) {
                    var value = isLastSegment
                            ? item
                            : readPayloadValue(item, segments, currentIndex + 1);
                    if (value != PAYLOAD_VALUE_NOT_FOUND) {
                        return value;
                    }
                }

                return PAYLOAD_VALUE_NOT_FOUND;
            }

            if (!isArrayIndex(segment)) {
                return PAYLOAD_VALUE_NOT_FOUND;
            }

            var index = Integer.parseInt(segment);
            if (index < 0 || index >= currentList.size()) {
                return PAYLOAD_VALUE_NOT_FOUND;
            }

            var value = currentList.get(index);
            if (isLastSegment) {
                return value;
            }

            return readPayloadValue(value, segments, currentIndex + 1);
        }

        return PAYLOAD_VALUE_NOT_FOUND;
    }

    /**
     * Replaces wildcard segments with the current replication indices when such context is
     * available.
     * <p>
     * Wildcards are resolved from left to right so nested replicating containers can naturally map
     * to nested arrays. Unresolved wildcards are intentionally preserved to enable later broadcast
     * semantics when the destination path refers to an already materialized array outside the
     * current replication context.
     */
    @Nonnull
    private List<String> substituteWildcardSegments(@Nonnull List<String> segments,
                                                    @Nonnull List<Integer> replicationIndices) {
        var resolvedSegments = new LinkedList<String>();
        var replicationIndexCursor = 0;

        for (var segment : segments) {
            if ("*".equals(segment) && replicationIndexCursor < replicationIndices.size()) {
                resolvedSegments.add(String.valueOf(replicationIndices.get(replicationIndexCursor)));
                replicationIndexCursor++;
            } else {
                resolvedSegments.add(segment);
            }
        }

        return resolvedSegments;
    }

    /**
     * Determines how many rows a destination payload provides for a replicating container without
     * its own destination key.
     * <p>
     * Such containers rely on descendant wildcard paths to address the external array. The row
     * count is therefore inferred from the first unresolved wildcard list reachable through any
     * descendant mapping path, taking the maximum count to avoid truncating partially populated
     * rows.
     */
    private int determineReplicationItemCount(@Nonnull BaseElement element,
                                              @Nonnull Map<String, Object> payload,
                                              @Nonnull List<Integer> replicationIndices) {
        if (element instanceof ReplicatingContainerLayoutElement replicatingContainer) {
            if (StringUtils.isNotNullOrEmpty(replicatingContainer.getDestinationKey())) {
                var rawValue = readPayloadValue(payload, replicatingContainer.getDestinationKey(), replicationIndices);
                if (rawValue instanceof List<?> rawItems) {
                    return rawItems.size();
                }

                return rawValue == PAYLOAD_VALUE_NOT_FOUND ? -1 : 1;
            }

            var maxItemCount = -1;
            for (var child : replicatingContainer.getChildren()) {
                maxItemCount = Math.max(maxItemCount, determineReplicationItemCount(child, payload, replicationIndices));
            }
            return maxItemCount;
        }

        if (element instanceof BaseInputElement<?> inputElement) {
            return determineWildcardArraySize(payload, inputElement.getDestinationKey(), replicationIndices);
        }

        if (element instanceof LayoutElement<?> layoutElement) {
            var maxItemCount = -1;
            for (var child : layoutElement.getChildren()) {
                maxItemCount = Math.max(maxItemCount, determineReplicationItemCount(child, payload, replicationIndices));
            }
            return maxItemCount;
        }

        return -1;
    }

    /**
     * Returns the size of the first unresolved wildcard array in the given destination key.
     * <p>
     * This is used to infer replication row counts from payload paths that are anchored outside the
     * current container.
     */
    private int determineWildcardArraySize(@Nonnull Map<String, Object> payload,
                                           @Nullable String destinationKey,
                                           @Nonnull List<Integer> replicationIndices) {
        var segments = substituteWildcardSegments(
                parseDestinationKeySegments(destinationKey),
                replicationIndices
        );
        if (segments.isEmpty()) {
            return -1;
        }

        Object current = payload;
        for (var segment : segments) {
            if ("*".equals(segment)) {
                return current instanceof List<?> currentList ? currentList.size() : -1;
            }

            if (current instanceof Map<?, ?> currentMap) {
                if (!currentMap.containsKey(segment)) {
                    return -1;
                }
                current = currentMap.get(segment);
                continue;
            }

            if (current instanceof List<?> currentList) {
                if (!isArrayIndex(segment)) {
                    return -1;
                }

                var index = Integer.parseInt(segment);
                if (index < 0 || index >= currentList.size()) {
                    return -1;
                }

                current = currentList.get(index);
                continue;
            }

            return -1;
        }

        return -1;
    }

    /**
     * Normalizes destination keys before any structural reasoning happens.
     * <p>
     * Use the same property/index grammar as runtime references. Replication and broadcast operate
     * on parsed segments, so neither traversal needs to interpret the external bracket notation.
     */
    @Nonnull
    private List<String> parseDestinationKeySegments(@Nullable String destinationKey) {
        if (StringUtils.isNullOrEmpty(destinationKey)) {
            return List.of();
        }

        return ProcessDataValueUtils.parseDestinationKeySegments(destinationKey, true);
    }

    /**
     * Extends the current replication context with the index of the row currently being processed.
     * <p>
     * The context is represented as an ordered list so nested replicating containers can each
     * consume one wildcard segment without sharing mutable traversal state.
     */
    @Nonnull
    private List<Integer> appendReplicationIndex(@Nonnull List<Integer> replicationIndices,
                                                 int replicationIndex) {
        var result = new LinkedList<>(replicationIndices);
        result.add(replicationIndex);
        return result;
    }

    /**
     * Chooses or creates the intermediate container needed for the next path segment.
     * <p>
     * The decision is driven by the upcoming segment rather than the current one because the next
     * write target determines whether the current node must behave like an object or an array.
     * This allows the writer to construct the destination structure lazily while still honoring the
     * semantics encoded in the destination key.
     */
    @Nonnull
    private Object ensureChildContainer(@Nullable Object currentValue,
                                        @Nonnull String nextSegment) {
        if (isArraySegment(nextSegment)) {
            if (currentValue instanceof List<?> currentList) {
                return toMutableList(currentList);
            }

            return new LinkedList<>();
        }

        if (currentValue instanceof Map<?, ?> currentMap) {
            return toStringObjectMap(currentMap);
        }

        return new LinkedHashMap<String, Object>();
    }

    /**
     * Returns whether the path segment denotes array traversal.
     * <p>
     * Both explicit indices and wildcards are treated as array segments because they imply list
     * semantics for intermediate container creation.
     */
    private boolean isArraySegment(@Nullable String segment) {
        return "*".equals(segment) || isArrayIndex(segment);
    }

    /**
     * Returns whether the segment addresses a concrete array index.
     * <p>
     * Restricting indexed access to unsigned integer segments keeps destination-key parsing
     * unambiguous and mirrors the way array positions are represented in JSON-like payloads.
     */
    private boolean isArrayIndex(@Nullable String segment) {
        return segment != null && segment.matches("\\d+");
    }

    /**
     * Enlarges the target list so indexed writes can safely address sparse positions.
     * <p>
     * Missing slots are filled with {@code null} because an indexed destination key expresses
     * positional intent. Preserving the requested index is more important than compacting the array
     * and shifting later entries.
     */
    private void ensureListSize(@Nonnull List<Object> list, int size) {
        while (list.size() < size) {
            list.add(null);
        }
    }

    /**
     * Returns a mutable list instance for structural writes.
     * <p>
     * Existing mutable lists are reused so in-place updates remain visible to the parent payload.
     * Other list implementations are copied because the writer may need to resize or replace
     * elements while constructing the destination structure.
     */
    @Nonnull
    private List<Object> toMutableList(@Nonnull List<?> source) {
        if (source instanceof LinkedList<?> existingList) {
            @SuppressWarnings("unchecked")
            var mutableList = (List<Object>) existingList;
            return mutableList;
        }

        return new LinkedList<>(source);
    }

    /**
     * Returns a string-keyed map that can be safely mutated by the writer.
     * <p>
     * Reusing existing {@link LinkedHashMap} instances preserves insertion order and keeps changes
     * attached to the parent payload, while copying other map implementations normalizes key types
     * and shields the writer from immutable or non-string-keyed inputs.
     */
    @Nonnull
    private LinkedHashMap<String, Object> toStringObjectMap(@Nonnull Map<?, ?> source) {
        if (source instanceof LinkedHashMap<?, ?> existingMap) {
            @SuppressWarnings("unchecked")
            var mutableMap = (LinkedHashMap<String, Object>) existingMap;
            return mutableMap;
        }

        var result = new LinkedHashMap<String, Object>();
        source.forEach((key, value) -> {
            if (key instanceof String stringKey) {
                result.put(stringKey, value);
            }
        });
        return result;
    }
}
