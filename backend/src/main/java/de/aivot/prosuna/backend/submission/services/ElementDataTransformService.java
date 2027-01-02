package de.aivot.prosuna.backend.submission.services;

import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.enums.EffectiveValueSource;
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
import de.aivot.prosuna.backend.elements.models.elements.layout.SummaryLayoutElement;
import de.aivot.prosuna.backend.elements.services.AuthoredInputValueService;
import de.aivot.prosuna.backend.elements.utils.ComparableElementValue;
import de.aivot.prosuna.backend.elements.utils.ElementStreamUtils;
import de.aivot.prosuna.backend.utils.StringUtils;
import de.aivot.prosuna.backend.process.models.ProcessDataValueUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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
    private static final Pattern READS_ALL_DATA = Pattern.compile("(?<![\\w$])\\$(?!\\s*(\\?\\.|[.\\[\\w{$]))");
    // Also code that puts each row in front of the others, such as rows.unshift(row) or [row, ...rows], or that takes the rows from the end.
    private static final Pattern MOVES_ROWS = Pattern.compile("\\.\\s*(sort|toSorted|sortBy|orderBy|reverse|toReversed|reduceRight|unshift|pop)\\s*\\(|,\\s*\\.\\.\\.\\s*\\w+\\s*]|;[^;{}]*(?:--|-=)[^;{}]*\\)|\\bwhile\\b(?s:.*)(?:--|-=)");
    private static final Pattern REMOVES_ROWS = Pattern.compile("\\.\\s*(flatMap|slice(?!\\s*\\(\\s*(0\\s*,|\\)))|splice|toSpliced|shift|filter)\\s*\\(");
    private static final Pattern ADDS_ROWS = Pattern.compile("\\.\\s*(concat|splice|toSpliced)\\s*\\(|\\[\\s*\\.\\.\\.[^],]*,");
    // Such as id: index + 1, but not id: member.id or id: 1.
    private static final Pattern NUMBERS_ROWS = Pattern.compile("(?<![\\w$.])['\"]?id['\"]?\\s*:(?!\\s*\\d+\\s*[,}]|[^,}]*(?i:id)(?![\\w$]))");
    // Such as id: member.id, id: 1 or only id.
    private static final Pattern READS_ID = Pattern.compile("(?<![\\w$.])['\"]?id['\"]?\\s*:(?=\\s*\\d+\\s*[,}]|[^,}]*(?i:id)(?![\\w$]))|(?<=[{,]\\s{0,9})id\\s*[,}]");
    private static final Pattern KEEPS_FIRST_ROWS = Pattern.compile("\\.\\s*slice\\s*\\(\\s*0\\s*,");
    // Such as const list = $.members || [];
    private static final Pattern ARRAY_VARIABLE = Pattern.compile("(?U)(?:\\b(?:const|let|var)\\s+)?(?<![\\w$.])(\\w+)\\s*=\\s*\\(?\\s*(\\$(?:\\s*\\??\\.\\s*\\w+)*)\\s*(?:(?:\\|\\||\\?\\?)\\s*\\[\\s*]\\s*)?\\)?\\s*(?:;|,|\\R|$)");
    // Such as const {members, profiles: list = []} = $;
    private static final Pattern DESTRUCTURED_VARIABLES = Pattern.compile("(?U)\\b(?:const|let|var)\\s*\\{((?:[\\w\\s,:=]++|\\[\\s*])*+)}\\s*=\\s*(\\$(?:\\s*\\??\\.\\s*\\w+)*)\\s*(?:;|\\R|$)");
    private static final Pattern EMPTY_DEFAULT = Pattern.compile("(?:\\|\\||\\?\\?)\\s*\\[\\s*]");
    // The brackets around what runs for each row or makes up its values, such as in .map(member => ...) or for (...) {...}.
    private static final Pattern ROW_CODE = Pattern.compile("(?<![A-Z]\\w{0,30}\\s{0,3}|\\.)\\.\\s*(?!(?:concat|slice|reduce)\\b|push\\s*\\(\\s*\\.\\.\\.)\\w+\\s*(?:\\?\\.\\s*)?\\("
            + "|(?<!\\bif\\s{0,3}\\([^{}]{0,300}\\)\\s{0,3}|\\belse\\s{0,3})\\{(?!\\s*length\\s*:)");
    // Such as function toRows(list) {, const toRows = list => { or (() => {
    private static final Pattern FUNCTION_BLOCK = Pattern.compile("(?U)\\s*(?:return\\b)?[\\s(]*(?:(?:const|let|var)\\s+\\w+\\s*=\\s*)?(?:function\\b[^{]*|\\(?[\\w\\s,$]*\\)?\\s*=>\\s*)\\{");
    private static final Pattern GOES_THROUGH_KEYS = Pattern.compile("\\bkeys\\s*\\(|\\bin\\s");
    private static final Pattern VARIABLE = Pattern.compile("(?U)(?<![\\w$]|(?<!\\.\\.)\\.)[\\p{L}_]\\w*");
    // What follows the name of an array: a call such as .map( or .find(, a single row such as [index], or only .length.
    private static final Pattern ARRAY_ACCESS = Pattern.compile("(?U)['\")\\]\\s]*(?:\\??\\.\\s*(?:(length)\\b|(\\w+)\\s*(?:\\?\\.\\s*)?\\()|(?:\\?\\.\\s*)?\\[)");
    // Each row of a list asks for the function that computes its nested lists.
    private static final int MAX_CACHED_FUNCTIONS = 500;
    private static final Map<String, String> COMPUTATION_CODE_CACHE = createFunctionCache();
    private static final Map<String, RowSource> ROW_SOURCE_CACHE = createFunctionCache();
    private static final String UNKNOWN_LIST = "";
    /** Takes the place of a row that only another list for the same array has. */
    private static final Map<String, Object> MISSING_ROW = Map.of("values", Map.of());
    private static final Pattern STRING_OR_COMMENT = Pattern.compile("'(?:[^'\\\\\\n]++|\\\\.)*+'|\"(?:[^\"\\\\\\n]++|\\\\.)*+\"|`(?:[^`\\\\]++|\\\\.)*+`|(?<=[(,=:]\\s?)/(?![/*])(?:[^/\\\\\\n]++|\\\\.)++/|//[^\\n]*|/\\*(?s:.*?)\\*/");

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
        mergeDestinationKeyPayload(rootElement, effectiveValues, payload, new Origin(existingPayload, List.of()), List.of(), computedElementStates);
        return payload;
    }

    /**
     * Applies runtime-derived form values to a null-preserving copy of the current process data, which is not mutated.
     * Data that the form does not contain stay with their row when rows were added, removed or moved. Rows are matched by
     * ID instead of position, and new rows start without data of another row.
     *
     * @param rootElements  the form trees, whose element IDs differ. Where several write to the same destination, the
     *                      first one decides the value and, for an array, which rows it has. Within a form tree, the first
     *                      list that people can edit decides the rows. Without form trees, the copy is unchanged.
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
        var alignment = new RowAlignment(rootElements, new HashMap<>(), new HashMap<>(), findUuids(currentProcessData), null, !currentInputs.isEmpty());
        for (var rootElement : rootElements) {
            alignRows(List.of(RowScope.of(rootElement, effectiveValues, elementStates, processDataCopy, currentValues, currentInputs, currentProcessData)), alignment);
        }
        for (var rootElement : rootElements.reversed()) {
            processDataCopy = buildPayload(rootElement, effectiveValues, elementStates, processDataCopy);
        }
        fillEmptyPlaces(processDataCopy, alignment);
        return processDataCopy;
    }

    /**
     * A row can have no item in one of its arrays, while later rows have one. The place of a new row is only needed to write
     * the values of the later ones, so an array stays as it is if nobody has entered something for the new row there. Another
     * row keeps its place with an empty record, because functions that read the array do not expect null among the records.
     */
    private void fillEmptyPlaces(@Nonnull Map<String, Object> processData, @Nonnull RowAlignment alignment) {
        // The paths of nested arrays contain the position of their row.
        var paths = alignment.rowOrders().keySet().stream().sorted(Comparator.comparing(List<String>::size).reversed()).toList();
        for (var path : paths) {
            var items = readItems(processData, path);
            if (items.stream().noneMatch(Objects::isNull)) {
                continue;
            }
            var indices = alignment.rowOrders().get(path).indices();
            var originalSize = alignment.originalItems().getOrDefault(path, List.of()).size();
            var hasRecords = items.stream().anyMatch(Map.class::isInstance);
            var filledItems = new ArrayList<Object>();
            for (var row = 0; row < items.size(); row++) {
                var index = row < indices.size() ? indices.get(row) : RowOrder.UNRELATED_ROW;
                var isMissing = items.get(row) == null && (index < 0 || index >= originalSize);
                if (!isMissing || index != RowOrder.NEW_ROW) {
                    filledItems.add(isMissing && hasRecords ? new LinkedHashMap<String, Object>() : items.get(row));
                }
            }
            writePayloadValue(processData, path, 0, filledItems);
        }
    }

    /**
     * A list for which {@link #buildUpdatedProcessData} would lose something.
     *
     * @param decidingList the list that decides the rows of the same array, although someone changed the rows of this list
     *                     differently. It is {@code null} if the process data would lose data because nothing shows to which
     *                     of their rows a row of this list belongs.
     * @param isComputed   whether a function has computed the rows
     */
    public record RowConflict(@Nonnull ReplicatingContainerLayoutElement list,
                              @Nonnull ComputedElementState state,
                              @Nullable ReplicatingContainerLayoutElement decidingList,
                              boolean isComputed) {
    }

    /** Finds the lists for which {@link #buildUpdatedProcessData} would lose something with the same arguments. */
    @Nonnull
    public List<RowConflict> findRowConflicts(@Nonnull List<? extends BaseElement> rootElements,
                                              @Nonnull DerivedRuntimeElementData derivedRuntimeData,
                                              @Nonnull Map<String, Object> currentProcessData,
                                              @Nonnull AuthoredElementValues currentValues,
                                              @Nonnull List<BaseFormElement> currentInputs) {
        var processDataCopy = JsonMapperFactory.Utils.convertToMapPreservingNulls(currentProcessData);
        var effectiveValues = JsonMapperFactory.Utils.convertToMapPreservingNulls(derivedRuntimeData.getEffectiveValues());
        var conflicts = new ArrayList<RowConflict>();
        var elementStates = derivedRuntimeData.getElementStates();
        var alignment = new RowAlignment(rootElements, new HashMap<>(), new HashMap<>(), findUuids(currentProcessData), conflicts, !currentInputs.isEmpty());
        for (var rootElement : rootElements) {
            alignRows(List.of(RowScope.of(rootElement, effectiveValues, elementStates, processDataCopy, currentValues, currentInputs, currentProcessData)), alignment);
        }
        return conflicts;
    }

    /** The UUIDs that the process data have as IDs. Forms and computations also generate some for rows without an ID. */
    @Nonnull
    private static Set<String> findUuids(@Nonnull Map<String, Object> processData) {
        var uuids = new HashSet<String>();
        var remaining = new ArrayDeque<Object>(List.of(processData));
        while (!remaining.isEmpty()) {
            var value = remaining.pop();
            if (value instanceof Map<?, ?> map && map.get("id") instanceof String id && id.trim().length() == 36) {
                uuids.add(id.trim());
            }
            var children = value instanceof Map<?, ?> map ? map.values() : (Collection<?>) value;
            children.stream().filter(child -> child instanceof Map<?, ?> || child instanceof Collection<?>).forEach(remaining::push);
        }
        return uuids;
    }

    /**
     * @param rootElements    the form trees
     * @param rowOrders       the rows of all arrays that are in order already, by their path in the process data
     * @param originalItems   the items of these arrays in their original order
     * @param storedUuids     see {@link #findUuids}
     * @param conflicts       receives the conflicts, or is {@code null} if nobody asks for them
     * @param readsByPosition whether functions have read changed rows by their position, as in a review. If rows were moved,
     *                        they can have combined the data of different rows.
     */
    private record RowAlignment(@Nonnull List<? extends BaseElement> rootElements,
                                @Nonnull Map<List<String>, RowOrder> rowOrders,
                                @Nonnull Map<List<String>, List<?>> originalItems,
                                @Nonnull Set<String> storedUuids,
                                @Nullable List<RowConflict> conflicts,
                                boolean readsByPosition) {
    }

    /**
     * The order of the rows in an array. All lists that address the array share it, and each of them can add rows to it.
     *
     * @param indices      the original positions of the rows, with {@link #NEW_ROW} for new rows and {@link #UNRELATED_ROW}
     *                     for rows that only write to other arrays
     * @param originalSize the number of original rows that the list deciding the order has shown
     * @param decidedSize  the number of rows that this list has decided, before other lists added theirs
     * @param list         the list that decides the order
     * @param arrangedBy   the list that brought the array into this order, which is another one if the deciding list does not
     *                     address the array
     * @param newRecords   what the new rows write into the array, by their position in the order
     * @param lists        the lists that write the whole array, which would drop the rows that another list adds
     */
    private record RowOrder(@Nonnull List<Integer> indices,
                            int originalSize,
                            int decidedSize,
                            @Nonnull ScopedList list,
                            @Nonnull ScopedList arrangedBy,
                            @Nonnull Map<Integer, Object> newRecords,
                            @Nonnull List<OrderedList> lists) {
        private static final int NEW_ROW = -1;
        private static final int UNRELATED_ROW = -2;

        @Nonnull
        private List<Integer> decidedIndices() {
            return List.copyOf(indices.subList(0, decidedSize));
        }

        /** Whether other lists have given another array a different order, so that the rows of a list cannot follow both. */
        private boolean contradicts(@Nonnull RowOrder other) {
            return IntStream.range(0, Math.min(indices.size(), other.indices().size())).anyMatch(row -> indices.get(row) != UNRELATED_ROW
                    && other.indices().get(row) != UNRELATED_ROW && !indices.get(row).equals(other.indices().get(row)));
        }

        /** Whether the array had a row with this original position, even if it was removed since then. */
        private boolean knows(int index) {
            return index >= 0 && (index < originalSize || indices.contains(index));
        }

        private boolean hasRemoved(int index) {
            return knows(index) && !indices.contains(index);
        }

        /** Whether a row with this original position would write into an item of another row or create a removed one again. */
        private boolean isMisplaced(int position, int index) {
            var orderedIndex = position < indices.size() ? indices.get(position) : UNRELATED_ROW;
            // A new row can take a further row of another array, for which this array had no item.
            return orderedIndex == UNRELATED_ROW || orderedIndex == NEW_ROW ? knows(index) : orderedIndex != index;
        }

        private void addRow(int index, @Nullable Object newRecord) {
            newRecords.put(indices.size(), newRecord);
            indices.add(knows(index) ? UNRELATED_ROW : index);
            for (var list : lists) {
                list.rows().add(MISSING_ROW);
                // A list without rows has no value.
                list.effectiveValues().put(list.id(), list.rows());
            }
        }

        /**
         * The order in which the further rows of a longer array take the place of new rows at the end. The deciding list has
         * not shown these rows. They do not take the place of a new row before others, because nobody has moved them.
         */
        @Nonnull
        private List<Integer> withFurtherRows(@Nonnull List<Integer> furtherIndices) {
            var remainingIndices = furtherIndices.iterator();
            var lastRow = IntStream.range(0, indices.size()).filter(row -> indices.get(row) >= 0).max().orElse(-1);
            return IntStream.range(0, indices.size()).mapToObj(row -> row > lastRow && indices.get(row) == NEW_ROW && remainingIndices.hasNext() ? remainingIndices.next() : indices.get(row))
                    .collect(Collectors.toCollection(ArrayList::new));
        }
    }

    private record OrderedList(@Nonnull Map<String, Object> effectiveValues, @Nonnull String id, @Nonnull List<Object> rows) {
    }

    /**
     * The form, or one row of a list in it.
     *
     * @param effectiveValues the values of the form, in which later lists get the rows of the first one for the same array
     * @param payload         the process data, or the item that belongs to the row
     * @param payloadPath     the path of the payload in the process data
     * @param currentValues   the values that the rows of the form are based on
     * @param currentInputs   the inputs of the scope in the current values, or none if they are the same
     * @param originalPayload the payload before any rows were moved, or {@code null} if the form has no dynamic structures.
     *                        These can change the data keys, so the current values can come from elsewhere.
     * @param originalIndices the original positions of the rows around the scope
     * @param redirected      whether the current values come from another array than the one that the row is written to
     * @param editable        whether people can edit lists in it
     * @param computedBy      the list whose function has computed the row, or {@code null}
     * @param readsRows       whether that function can read the array of the row, and not only rows from elsewhere
     */
    private record RowScope(@Nonnull List<? extends BaseElement> elements,
                            @Nonnull Map<String, Object> effectiveValues,
                            @Nonnull ComputedElementStates elementStates,
                            @Nonnull Map<String, Object> payload,
                            @Nonnull List<String> payloadPath,
                            @Nonnull AuthoredElementValues currentValues,
                            @Nonnull List<BaseFormElement> currentInputs,
                            @Nullable Map<String, Object> originalPayload,
                            @Nonnull List<Integer> originalIndices,
                            boolean redirected,
                            @Nonnull List<Integer> replicationIndices,
                            boolean editable,
                            @Nullable ReplicatingContainerLayoutElement computedBy,
                            boolean readsRows) {
        @Nonnull
        private static RowScope of(@Nonnull BaseElement rootElement,
                                   @Nonnull Map<String, Object> effectiveValues,
                                   @Nonnull ComputedElementStates elementStates,
                                   @Nonnull Map<String, Object> processData,
                                   @Nonnull AuthoredElementValues currentValues,
                                   @Nonnull List<BaseFormElement> currentInputs,
                                   @Nonnull Map<String, Object> originalProcessData) {
            return new RowScope(List.of(rootElement), effectiveValues, elementStates, processData, List.of(), currentValues, currentInputs,
                    ElementStreamUtils.hasDynamicStructure(rootElement) ? originalProcessData : null, List.of(), false, List.of(), true, null, false);
        }
    }

    private record ScopedList(@Nonnull RowScope scope,
                              @Nonnull ReplicatingContainerLayoutElement element,
                              @Nullable ComputedElementState state,
                              boolean editable) {
        /** The list whose function has computed the rows of this list, or {@code null}. */
        @Nullable
        private ReplicatingContainerLayoutElement computedBy() {
            return state != null && state.getValueSource() == EffectiveValueSource.Derived ? element : scope.computedBy();
        }

        @Nonnull
        private RowConflict conflict(@Nullable ReplicatingContainerLayoutElement decidingList) {
            return new RowConflict(element, Objects.requireNonNull(state), decidingList, computedBy() != null);
        }

        private boolean hasCurrentRows() {
            return scope.currentValues().getLiteral(element.getId()) instanceof Collection<?> rows && !rows.isEmpty();
        }

        /** The list with the inputs of its current rows, or {@code null} if they are the same. */
        @Nullable
        private ReplicatingContainerLayoutElement currentElement() {
            return scope.currentInputs().stream()
                    .filter(input -> element.getId().equals(input.getId()))
                    .filter(ReplicatingContainerLayoutElement.class::isInstance)
                    .map(ReplicatingContainerLayoutElement.class::cast)
                    .findFirst()
                    .orElse(null);
        }
    }

    /**
     * Brings the rows in the payload into the order of the form, because values are written to rows by position.
     * <p>
     * Lists that nobody can edit come later. They would otherwise undo what someone changes in another list for the same
     * array. Lists in summaries come last, because they only show the array and would also undo what a function computes.
     *
     * @param scopes the form, or all rows of the lists on the same level
     */
    private void alignRows(@Nonnull List<RowScope> scopes, @Nonnull RowAlignment alignment) {
        var lists = new ArrayList<ScopedList>();
        var shownLists = new ArrayList<ScopedList>();
        for (var scope : scopes) {
            collectLists(scope.elements(), scope, scope.editable(), lists, shownLists);
        }
        lists.addAll(shownLists);
        lists.sort(Comparator.comparing(ScopedList::editable).reversed());
        if (alignment.conflicts() != null) {
            reportUnreadArrays(lists, alignment);
        }
        var rowScopes = new ArrayList<RowScope>();
        lists.forEach(list -> rowScopes.addAll(alignRows(list, alignment)));
        if (!rowScopes.isEmpty()) {
            alignRows(rowScopes, alignment);
        }
    }

    /** @param shownLists receives the lists in summaries */
    private void collectLists(@Nonnull List<? extends BaseElement> elements, @Nonnull RowScope scope, boolean editable,
                              @Nonnull List<ScopedList> lists, @Nonnull List<ScopedList> shownLists) {
        for (var element : elements) {
            var state = scope.elementStates().get(element.getId());
            var runtimeElement = resolveRuntimeElement(element, state);
            if (runtimeElement instanceof ReplicatingContainerLayoutElement list) {
                if (scope.effectiveValues().containsKey(list.getId())) {
                    lists.add(new ScopedList(scope, list, state,
                            editable && !Boolean.TRUE.equals(list.getDisabled()) && !Boolean.TRUE.equals(list.getTechnical())));
                }
            } else if (runtimeElement instanceof SummaryLayoutElement summary) {
                collectLists(summary.getChildren(), scope, false, shownLists, shownLists);
            } else if (runtimeElement instanceof LayoutElement<?> layoutElement) {
                collectLists(layoutElement.getChildren(), scope, editable, lists, shownLists);
            }
        }
    }

    /** @return the rows of the list */
    @Nonnull
    private List<RowScope> alignRows(@Nonnull ScopedList list, @Nonnull RowAlignment alignment) {
        var scope = list.scope();
        var element = list.element();
        // A list without rows has no value.
        var rows = new ArrayList<Object>(scope.effectiveValues().get(element.getId()) instanceof List<?> values ? values : List.of());
        var writtenRows = scope.originalPayload() == null
                ? OriginalRows.of(List.of())
                : readOriginalRows(element, list.state(), scope.originalPayload(), scope.originalIndices());
        var redirected = !writtenRows.ids().isEmpty() && isRedirected(list, alignment.rootElements());
        // A function reads the process data itself, so what nested lists were prefilled with from elsewhere shows nothing.
        var readsProcessData = list.computedBy() != null && !writtenRows.ids().isEmpty();
        List<ReplicatingContainerLayoutElementValue> currentRows = readsProcessData ? List.of()
                : redirected ? placeShownRows(list, writtenRows, alignment) : findShownRows(list, alignment);
        var originals = readsProcessData ? writtenRows : OriginalRows.of(currentRows);
        var currentElement = list.currentElement();
        var rowListSegments = redirected ? findWrittenRowListSegments(list) : findRowListSegments(list);
        // Several containers can address the same array. The first one decides its rows, and the others follow it,
        // because values written by position would otherwise end up in the row of someone else.
        var sharedOrder = rowListSegments.stream()
                .map(segments -> alignment.rowOrders().get(append(scope.payloadPath(), segments)))
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
        var readsRows = list.computedBy() != null && computationReadsRows(list);
        // The arrays whose rows another list has decided already.
        var sharedArrays = rowListSegments.stream()
                .filter(segments -> alignment.rowOrders().containsKey(append(scope.payloadPath(), segments)))
                .collect(Collectors.toSet());
        var hasOwnRows = StringUtils.isNotNullOrEmpty(element.getDestinationKey());
        var originalSize = sharedOrder == null ? originals.ids().size() : Math.max(sharedOrder.originalSize(), originals.ids().size());
        var readArrays = list.computedBy() == null ? Map.<List<String>, Boolean>of() : findReadArrays(list, sharedArrays, alignment);
        var readsSharedList = list.computedBy() != null && sharedOrder != null && computationCode(list.computedBy()).contains(sharedOrder.list().element().getId());
        var rowsInPlace = readsRows || readsSharedList ? countRowsInPlace(list, rows.size(), readArrays, alignment) : 0;
        List<Integer> currentIndices;
        if (sharedOrder != null) {
            var sharedIndices = List.copyOf(sharedOrder.indices());
            if (alignment.conflicts() != null && list.state() != null && sharedArrays.stream()
                    .anyMatch(segments -> sharedOrder.contradicts(alignment.rowOrders().get(append(scope.payloadPath(), segments))))) {
                alignment.conflicts().add(list.conflict(list.editable() && list.computedBy() == null ? sharedOrder.list().element() : null));
            }
            if (list.computedBy() == null) {
                var rowIndices = findRowIndices(rows, currentRows);
                reportOtherChanges(list, rows, currentRows, rowIndices, sharedOrder, alignment);
                currentIndices = followOrder(list, rows, rowIndices, rowListSegments, sharedOrder, sharedArrays, alignment);
            } else {
                currentIndices = followComputedRows(list, rows, originals, rowListSegments, sharedOrder, readArrays, rowsInPlace, originalSize, alignment);
            }
            keepNewRows(list, rows, sharedIndices, currentIndices, sharedArrays, findRowListSegments(sharedOrder.list()));
            for (var array : sharedArrays) {
                var order = alignment.rowOrders().get(append(scope.payloadPath(), array));
                leaveOutMisplacedRows(list, rows, currentIndices, array, order, alignment);
                // A further array only gets longer if the list writes something there.
                var lastRow = IntStream.range(order.indices().size(), rows.size())
                        .filter(row -> order == sharedOrder || findData(buildRecord(list, rows.get(row), array)) != null).max().orElse(-1);
                for (var row = order.indices().size(); row <= lastRow; row++) {
                    order.addRow(currentIndices.get(row), currentIndices.get(row) == RowOrder.NEW_ROW ? buildRecord(list, rows.get(row), array) : null);
                }
            }
        } else if (list.computedBy() == null) {
            currentIndices = findRowIndices(rows, currentRows);
            if (redirected && alignment.conflicts() != null && list.state() != null && hidesRows(list, currentRows, rowListSegments)) {
                alignment.conflicts().add(list.conflict(null));
            }
        } else {
            // A computation that does not read the rows cannot move them either, but it can return the IDs of other rows.
            var comparison = compareRows(list, rows, findRowStates(list, rows), originals, alignment);
            var usePosition = !readsRows && rows.size() == originals.ids().size() && !haveOtherIds(comparison);
            var keepsPositions = usePosition && canKeepPositions(comparison);
            currentIndices = keepsPositions
                    ? IntStream.range(0, rows.size()).boxed().toList()
                    : findComputedRowIndices(comparison, usePosition ? rows.size() : rowsInPlace);
            if (alignment.conflicts() != null && list.state() != null
                    && (!keepsPositions && hasAmbiguousRows(comparison, currentIndices, rowListSegments)
                    || rowsInPlace == 0 && followsUnreadArray(comparison, currentIndices, readArrays, alignment)
                    || combinesMovedRows(comparison, currentIndices, readArrays, rowsInPlace)
                    || readsRows && leavesOutUnreadItems(list, currentIndices, rowListSegments, alignment))) {
                alignment.conflicts().add(list.conflict(null));
            }
            if (!hasOwnRows) {
                currentIndices = new ArrayList<>(currentIndices);
                for (var index : findFurtherRows(list, rowListSegments, currentIndices, alignment)) {
                    var laterRow = currentIndices.stream().filter(other -> other > index).findFirst();
                    var position = laterRow.map(currentIndices::indexOf).orElse(rows.size());
                    rows.add(position, MISSING_ROW);
                    currentIndices.add(position, index);
                }
            }
        }
        if (!rows.isEmpty() || scope.effectiveValues().get(element.getId()) != null) {
            scope.effectiveValues().put(element.getId(), rows);
        }
        arrangeItems(list, rowListSegments, rows, currentIndices, originalSize, sharedOrder == null ? list : sharedOrder.list(), alignment);
        if (hasOwnRows) {
            rowListSegments.forEach(segments -> alignment.rowOrders().get(append(scope.payloadPath(), segments)).lists()
                    .add(new OrderedList(scope.effectiveValues(), element.getId(), rows)));
        }
        if (alignment.conflicts() != null && list.state() != null
                && losesItems(list, sharedOrder, rowListSegments, sharedArrays, rows, currentIndices, originals, rowsInPlace > 0, alignment)) {
            alignment.conflicts().add(list.conflict(null));
        }

        var alignedItems = resolveExistingReplicatingContainerItems(scope.payload(), element, scope.replicationIndices());
        var originalItems = scope.originalPayload() == null ? List.of()
                : resolveExistingReplicatingContainerItems(scope.originalPayload(), element, scope.originalIndices());
        var rowStates = findRowStates(list, rows);
        var rowsBefore = new ArrayList<ReplicatingContainerLayoutElementValue>();
        for (var rowIndex = 0; rowIndex < rows.size(); rowIndex++) {
            var currentIndex = currentIndices.get(rowIndex);
            // A shared array can have more rows than the values of this container.
            rowsBefore.add(currentIndex >= 0 && currentIndex < originals.ids().size() ? toCurrentRow(originals.row().apply(rowStates.get(rowIndex), currentIndex)) : null);
        }
        if (!hasOwnRows) {
            removeMissingValues(element, rowStates, rows, rowsBefore, currentIndices, scope.payload(), scope.replicationIndices());
        }
        var rowScopes = new ArrayList<RowScope>();
        for (var rowIndex = 0; rowIndex < rows.size(); rowIndex++) {
            var rowValues = resolveReplicatingContainerItemValues(rows.get(rowIndex));
            if (rowValues == null) {
                continue;
            }

            var currentIndex = currentIndices.get(rowIndex);
            var currentRow = rowsBefore.get(rowIndex);
            var currentRowValues = currentRow == null ? null : currentRow.getValues();
            rowScopes.add(new RowScope(
                    element.getChildren(),
                    rowValues,
                    rowStates.get(rowIndex),
                    hasOwnRows ? resolveExistingReplicatingContainerItemPayload(alignedItems, rowIndex) : scope.payload(),
                    hasOwnRows
                            ? append(append(scope.payloadPath(), rowListSegments.iterator().next()), List.of(String.valueOf(rowIndex)))
                            : scope.payloadPath(),
                    currentRowValues == null ? new AuthoredElementValues() : currentRowValues,
                    currentRow == null || currentElement == null ? List.of() : currentElement.getRowChildren(currentRow.getId()),
                    scope.originalPayload() == null ? null
                            : currentIndex < 0 ? Map.of()
                            : hasOwnRows ? resolveExistingReplicatingContainerItemPayload(originalItems, currentIndex) : scope.originalPayload(),
                    appendReplicationIndex(scope.originalIndices(), currentIndex),
                    redirected,
                    appendReplicationIndex(scope.replicationIndices(), rowIndex),
                    list.editable(),
                    list.computedBy(),
                    readsRows
            ));
        }
        return rowScopes;
    }

    /**
     * Brings the items of the arrays that no other list has decided yet into the order.
     *
     * @param decidingList the list that decides these rows
     */
    private void arrangeItems(@Nonnull ScopedList list,
                              @Nonnull Set<List<String>> rowListSegments,
                              @Nonnull List<?> rows,
                              @Nonnull List<Integer> indices,
                              int originalSize,
                              @Nonnull ScopedList decidingList,
                              @Nonnull RowAlignment alignment) {
        var scope = list.scope();
        for (var segments : rowListSegments) {
            var path = append(scope.payloadPath(), segments);
            if (alignment.rowOrders().containsKey(path)) {
                continue;
            }
            var newRecords = new HashMap<Integer, Object>();
            IntStream.range(0, rows.size()).filter(index -> indices.get(index) == RowOrder.NEW_ROW)
                    .forEach(index -> newRecords.put(index, buildRecord(list, rows.get(index), segments)));
            alignment.rowOrders().put(path, new RowOrder(new ArrayList<>(indices), originalSize, indices.size(), decidingList, list, newRecords, new ArrayList<>()));
            if (readPayloadValue(scope.payload(), segments, 0) instanceof List<?> items) {
                alignment.originalItems().put(path, items);
                var arrangedItems = new LinkedList<Object>();
                for (var currentIndex : indices) {
                    arrangedItems.add(currentIndex >= 0 && currentIndex < items.size() ? items.get(currentIndex) : null);
                }
                // Rows without a value must not leave empty entries. Writing a value extends the array again.
                while (!arrangedItems.isEmpty() && arrangedItems.getLast() == null) {
                    arrangedItems.removeLast();
                }
                writePayloadValue(scope.payload(), segments, 0, arrangedItems);
            }
        }
    }

    /**
     * Reports lists that a dynamic structure writes to a further array, while they keep writing to one that their rows come
     * from. The position connects the rows of the further array with those of the form. That is not safe for rows beyond the
     * ones that people have seen, or if IDs or values show that the array has another order.
     *
     * @param lists all lists on the same level in the order in which they decide the rows of the arrays
     */
    private void reportUnreadArrays(@Nonnull List<ScopedList> lists, @Nonnull RowAlignment alignment) {
        var decidedArrays = new HashSet<List<String>>();
        for (var list : lists) {
            var scope = list.scope();
            if (scope.originalPayload() != null && !scope.redirected() && list.computedBy() == null && list.state() != null) {
                var writtenArrays = findWrittenRowListSegments(list);
                var readArrays = findReadRowListSegments(list, alignment.rootElements());
                if (readArrays != null && !Collections.disjoint(writtenArrays, readArrays) && writtenArrays.stream()
                        .filter(array -> !readArrays.contains(array))
                        .anyMatch(array -> !decidedArrays.contains(append(scope.payloadPath(), array)) && hasUnseenRows(list, array, alignment)
                                || hasOtherOrder(list, array, readArrays, alignment))) {
                    alignment.conflicts().add(list.conflict(null));
                }
            }
            findRowListSegments(list).forEach(array -> decidedArrays.add(append(scope.payloadPath(), array)));
        }
    }

    private boolean hasUnseenRows(@Nonnull ScopedList list, @Nonnull List<String> array, @Nonnull RowAlignment alignment) {
        return readItems(list.scope().payload(), array).stream()
                .skip(findShownRows(list, alignment).size())
                .anyMatch(item -> findData(item) != null);
    }

    /** Whether a row of the form belongs to another item of the array than the one at its position, and the array has data that would get mixed up. */
    private boolean hasOtherOrder(@Nonnull ScopedList list,
                                  @Nonnull List<String> array,
                                  @Nonnull Set<List<String>> readArrays,
                                  @Nonnull RowAlignment alignment) {
        var scope = list.scope();
        var items = readItems(scope.payload(), array);
        var ids = items.stream().map(this::findItemId).toList();
        var shownRows = findShownRows(list, alignment);
        var rowStates = findShownStates(list, shownRows);
        var originals = readOriginalRows(list.element(), list.state(), scope.payload(), scope.replicationIndices());
        var comparison = compareRows(list, shownRows, rowStates, originals, alignment);
        var hasOtherOrder = IntStream.range(0, shownRows.size()).anyMatch(index -> {
            var knownIds = readArrays.stream()
                    .map(readArray -> readItems(scope.payload(), readArray))
                    .map(readItems -> index < readItems.size() ? findItemId(readItems.get(index)) : null)
                    .filter(id -> id != null && ids.contains(id))
                    .toList();
            if (!knownIds.isEmpty()) {
                return index >= ids.size() || !knownIds.contains(ids.get(index));
            }

            if (rowStates.get(index) == null) {
                return false;
            }
            var fields = new HashSet<String>();
            for (var child : list.element().getChildren()) {
                collectWildcardListSegments(child, rowStates.get(index), scope.replicationIndices(), (segments, id) -> {
                    if (segments.equals(array)) {
                        fields.add(id);
                    }
                });
            }
            var contents = only(comparison.contents().get(index), fields);
            var originalContents = comparison.originalContents().get(index).stream().limit(items.size()).map(original -> only(original, fields)).toList();
            // Several rows can have the same value, so only an item that does not fit the row at its own position counts.
            return !contents.isEmpty() && (index >= items.size() || !contents.equals(originalContents.get(index)))
                    && IntStream.range(0, items.size()).anyMatch(other -> contents.equals(originalContents.get(other))
                            && (other >= shownRows.size() || !contents.equals(only(comparison.contents().get(other), fields))));
        });
        return hasOtherOrder && items.stream().anyMatch(item -> hasUnseenData(list, item, findRowStates(list.state(), 0), array));
    }

    /**
     * Whether a computation decides about the items of an array without knowing them. It only shows which rows of the
     * arrays that it reads are left, and the position connects these rows with the items of the other arrays.
     *
     * @param sharedOrder  the order that another list has decided, or {@code null}
     * @param sharedArrays the arrays whose rows another list has decided before
     * @param indices      the original positions of the rows
     * @param inPlace      whether the first computed rows belong to the items at their position, see {@link #countRowsInPlace}
     */
    private boolean losesItems(@Nonnull ScopedList list,
                               @Nullable RowOrder sharedOrder,
                               @Nonnull Set<List<String>> rowListSegments,
                               @Nonnull Set<List<String>> sharedArrays,
                               @Nonnull List<?> rows,
                               @Nonnull List<Integer> indices,
                               @Nonnull OriginalRows originals,
                               boolean inPlace,
                               @Nonnull RowAlignment alignment) {
        var decidingList = sharedOrder == null ? list : sharedOrder.list();
        var definedArrays = list.scope().originalPayload() == null ? null : findReadRowListSegments(list, alignment.rootElements());
        var hasOtherArrays = findRowListSegments(list).size() > 1;
        var rowStates = findRowStates(list, rows);
        var comparison = list.computedBy() != null && hasOtherArrays ? compareRows(list, rows, rowStates, originals, alignment) : null;
        return rowListSegments.stream().anyMatch(array -> {
            var items = findOriginalItems(list, array, alignment);
            var isShared = sharedArrays.contains(array);
            var isDynamic = definedArrays != null && !definedArrays.contains(array);
            var isUnread = decidingList.computedBy() != null && !readsAllData(decidingList) && !namesArray(decidingList, array);
            // A computation that reads none of the defined arrays replaces their rows with those from elsewhere.
            if (!isShared && isUnread && isDynamic && findFilledItems(items).stream().filter(index -> !indices.contains(index))
                    .anyMatch(index -> hasUnseenData(list, items.get(index), findRowStates(list.state(), 0), array))) {
                return true;
            }
            var unseenItems = comparison == null ? List.<Integer>of() : IntStream.range(0, items.size()).filter(index -> hasUnseenData(list, items.get(index),
                    indices.contains(index) ? rowStates.get(indices.indexOf(index)) : findRowStates(list.state(), 0), array)).boxed().toList();
            return !unseenItems.isEmpty() && belongToOtherItems(comparison, sharedOrder, isShared, inPlace, indices, array, items, unseenItems, isDynamic, isUnread, alignment);
        });
    }

    /**
     * Whether IDs or values show that computed rows belong to other items of the array than those that they get by their
     * position.
     *
     * @param isShared    whether another list has decided the rows of the array. Then only IDs count, because the rows do not
     *                    move its items and can show what people have changed in the other list.
     * @param inPlace     see {@link #losesItems}
     * @param unseenItems the positions of the items with data that the list does not show
     * @param isDynamic whether only a dynamic structure writes the rows to the array. The definition does not connect its
     *                  items with the rows then, so values also count for rows that stay in their place, and something must
     *                  show for each item of an unread array that it belongs to the row with which it is moved.
     */
    private boolean belongToOtherItems(@Nonnull RowComparison comparison,
                                       @Nullable RowOrder sharedOrder,
                                       boolean isShared,
                                       boolean inPlace,
                                       @Nonnull List<Integer> indices,
                                       @Nonnull List<String> array,
                                       @Nonnull List<?> items,
                                       @Nonnull List<Integer> unseenItems,
                                       boolean isDynamic,
                                       boolean isUnread,
                                       @Nonnull RowAlignment alignment) {
        var list = comparison.list();
        var rowIds = findSourceIds(comparison);
        var itemIds = items.stream().map(this::findItemId).toList();
        var otherIds = findRowListSegments(list).stream().filter(other -> !other.equals(array))
                .map(other -> findOriginalItems(list, other, alignment).stream().map(this::findItemId).toList()).toList();
        var allOtherIds = Stream.concat(rowIds.stream(), otherIds.stream().flatMap(List::stream)).filter(Objects::nonNull).collect(Collectors.toSet());
        var filledItems = findFilledItems(items);
        // The items whose ID already shows to which row they belong.
        var identifiedItems = filledItems.stream().filter(index -> itemIds.get(index) != null && allOtherIds.contains(itemIds.get(index))).toList();
        var keepsItems = indices.containsAll(filledItems);
        var isComputedOrder = !isShared && (sharedOrder == null || sharedOrder.list().computedBy() != null);
        var positionsCount = isShared || inPlace || !isDynamic && !isComputedOrder && !MOVES_ROWS.matcher(findRowSource(list).code()).find();
        // A function that reads another array by the position of its rows connects both, whatever IDs these have. A loop with
        // an index only goes through one of them.
        var readArrays = findReadArrays(list, Set.of(), alignment);
        var readsByPosition = (findIteratedArrays(list, readArrays).containsKey(array) || readsByPosition(list, array.getLast()))
                && findLookedUpArrays(list, readArrays).stream().anyMatch(other -> readsByPosition(list, other.getLast()));
        var movesItems = false;
        var isConfirmed = false;
        var movesUnknownItem = false;
        for (var row = 0; row < indices.size(); row++) {
            var index = indices.get(row);
            var values = resolveReplicatingContainerItemValues(comparison.rows().get(row));
            if (values == null || index < 0 && rowIds.get(row) == null) {
                continue;
            }
            var fields = findRowInputs(list, comparison.rows(), row, Set.of(array)).filter(values::containsKey).collect(Collectors.toSet());

            var contents = only(comparison.contents().get(row), fields);
            var originalContents = comparison.originalContents().get(row);
            var isFilled = filledItems.contains(index);
            var hasSameContents = isFilled && contents.equals(only(originalContents.get(index), fields));
            var hasMoved = index >= 0 && index != row && isComputedOrder;
            var itemId = isFilled ? itemIds.get(index) : null;
            var knownIds = Stream.concat(Stream.ofNullable(rowIds.get(row)),
                    otherIds.stream().filter(ids -> index >= 0 && index < ids.size() && ids.get(index) != null).map(ids -> ids.get(index))).toList();
            var isMatch = false;
            if (itemId != null && knownIds.contains(itemId)) {
                isMatch = Collections.frequency(itemIds, itemId) == 1;
                isConfirmed |= hasMoved && isMatch;
            } else if (!(readsByPosition && keepsItems && index == row)
                    && (knownIds.stream().anyMatch(itemIds::contains) || itemId != null && allOtherIds.contains(itemId))) {
                if (!keepsItems && !isShared || !hasSameContents) {
                    return true;
                }
            } else if (hasSameContents) {
                isMatch = hasMoved && isOnlyMatch(comparison, indices, row, array, items, identifiedItems);
                isConfirmed |= isMatch && !contents.isEmpty();
            } else if (index >= 0 && !contents.isEmpty() && (hasMoved || !positionsCount) && filledItems.stream()
                    .filter(other -> !identifiedItems.contains(other))
                    .anyMatch(other -> contents.equals(only(originalContents.get(other), fields))
                            && (!indices.contains(other) || !contents.equals(only(comparison.contents().get(indices.indexOf(other)), fields))))) {
                return true;
            }
            movesItems |= hasMoved && isFilled;
            movesUnknownItem |= hasMoved && isFilled && !isMatch && unseenItems.contains(index);
        }
        return isDynamic && isUnread && movesItems && (!isConfirmed || movesUnknownItem);
    }

    /**
     * Whether a row and its item show the same values in the array, and no other row or item shows them as well. Equal items
     * can take each other's place.
     *
     * @param identifiedItems the positions of the items whose ID already shows to which row they belong
     */
    private boolean isOnlyMatch(@Nonnull RowComparison comparison,
                                @Nonnull List<Integer> indices,
                                int row,
                                @Nonnull List<String> array,
                                @Nonnull List<?> items,
                                @Nonnull List<Integer> identifiedItems) {
        var fields = findRowInputs(comparison.list(), comparison.rows(), row, Set.of(array)).collect(Collectors.toSet());
        var contents = only(comparison.contents().get(row), fields);
        var sameItems = IntStream.range(0, items.size()).filter(item -> !identifiedItems.contains(item))
                .filter(item -> contents.equals(only(comparison.originalContents().get(row).get(item), fields))).boxed().toList();
        var itemsOfSameRows = IntStream.range(0, indices.size()).filter(other -> !identifiedItems.contains(indices.get(other)))
                .filter(other -> contents.equals(only(comparison.contents().get(other), fields))).mapToObj(indices::get);
        return sameItems.contains(indices.get(row)) && itemsOfSameRows.allMatch(sameItems::contains)
                && sameItems.stream().map(items::get).distinct().count() == 1;
    }

    /**
     * Whether only the values of an array that the computation does not read place the rows in another order than the one in
     * which the computation returns them. Both arrays then have different orders. If the computation leaves out rows, these
     * values also show nothing if the array has no item for some of them.
     *
     * @param readArrays the arrays that the computation reads, and whether it sees their rows in the order of another list
     */
    private boolean followsUnreadArray(@Nonnull RowComparison comparison,
                                       @Nonnull List<Integer> indices,
                                       @Nonnull Map<List<String>, Boolean> readArrays,
                                       @Nonnull RowAlignment alignment) {
        var list = comparison.list();
        if (readArrays.isEmpty() || readArrays.size() == findRowListSegments(list).size() || movesRows(list, readArrays)
                || findSourceIds(comparison).stream().anyMatch(Objects::nonNull)) {
            return false;
        }

        var readSize = countReadRows(list, readArrays, alignment);
        var matchedRows = IntStream.range(0, indices.size()).filter(row -> indices.get(row) >= 0).boxed().toList();
        var matchedIndices = matchedRows.stream().map(indices::get).toList();
        var lacksItems = indices.size() < readSize && !matchedRows.isEmpty() && findRowListSegments(list).stream()
                .anyMatch(array -> !readArrays.containsKey(array) && findOriginalItems(list, array, alignment).size() < readSize);
        // One row for each row that the computation has read, or else some of them in the same order.
        var hasOtherOrder = !matchedIndices.equals(indices.size() == readSize ? matchedRows : matchedIndices.stream().sorted().toList());
        return (hasOtherOrder || lacksItems) && matchedRows.stream().noneMatch(row -> {
            var fields = findRowInputs(list, comparison.rows(), row, readArrays.keySet()).collect(Collectors.toSet());
            var contents = only(comparison.contents().get(row), fields);
            return !contents.isEmpty() && contents.equals(only(comparison.originalContents().get(row).get(indices.get(row)), fields));
        });
    }

    @Nonnull
    private static List<Integer> findFilledItems(@Nonnull List<?> items) {
        return IntStream.range(0, items.size()).filter(index -> findData(items.get(index)) != null).boxed().toList();
    }

    /**
     * The data that is stored in a value. Unlike in a {@link ComparableElementValue}, {@code false} and empty texts count,
     * because people can have entered them. Only {@code null} and objects that contain nothing else are no data.
     */
    @Nullable
    private static Object findData(@Nullable Object value) {
        if (value instanceof List<?> list) {
            return list.stream().map(ElementDataTransformService::findData).collect(Collectors.toCollection(ArrayList::new));
        }
        if (!(value instanceof Map<?, ?> map)) {
            return value;
        }
        var data = new HashMap<Object, Object>();
        map.forEach((key, entry) -> data.put(key, findData(entry)));
        data.values().removeIf(Objects::isNull);
        return data.isEmpty() ? null : data;
    }

    /** Whether the item has data that the list would not show in a row with these states. */
    private boolean hasUnseenData(@Nonnull ScopedList list, @Nullable Object item, @Nonnull ComputedElementStates rowStates, @Nonnull List<String> array) {
        if (!(item instanceof Map<?, ?> values)) {
            return false;
        }
        var payload = new LinkedHashMap<String, Object>();
        writePayloadValue(payload, array, 0, List.of(values));
        var row = readOriginalRows(list.element(), list.state(), payload, list.scope().replicationIndices()).row().apply(rowStates, 0);
        removeInvisibleValues(Objects.requireNonNull(resolveReplicatingContainerItemValues(row)), rowStates);
        return hasOtherData(list, values, row, array);
    }

    private void removeInvisibleValues(@Nonnull Map<String, Object> values, @Nonnull ComputedElementStates states) {
        states.forEach((id, state) -> {
            if (!state.getVisible()) {
                values.remove(id);
            } else if (values.get(id) instanceof List<?> rows && hasRows(state)) {
                for (var index = 0; index < rows.size(); index++) {
                    removeInvisibleValues(Objects.requireNonNull(resolveReplicatingContainerItemValues(rows.get(index))), findRowStates(state, index));
                }
            }
        });
    }

    /**
     * Whether a dynamic structure writes the list to an array that the current rows do not come from. If this array has
     * rows already, the process data must not lose what they contain.
     */
    private boolean isRedirected(@Nonnull ScopedList list, @Nonnull List<? extends BaseElement> rootElements) {
        if (list.scope().redirected()) {
            return true;
        }

        var readArrays = findReadRowListSegments(list, rootElements);
        if (readArrays == null) {
            // Callers that name the inputs of the current values have read those of other inputs with their dynamic structures.
            return list.scope().currentInputs().isEmpty();
        }
        var writtenArrays = findWrittenRowListSegments(list);
        return !writtenArrays.isEmpty() && Collections.disjoint(writtenArrays, readArrays);
    }

    /** The arrays that the current rows of the list come from, or {@code null} if the definition does not contain the list. */
    @Nullable
    private Set<List<String>> findReadRowListSegments(@Nonnull ScopedList list, @Nonnull List<? extends BaseElement> rootElements) {
        var readList = list.scope().currentInputs().isEmpty()
                ? rootElements.stream()
                        .filter(LayoutElement.class::isInstance)
                        .flatMap(rootElement -> ((LayoutElement<?>) rootElement).findChild(list.element().getId(), ReplicatingContainerLayoutElement.class).stream())
                        .findFirst()
                        .orElse(null)
                : list.currentElement();
        return readList == null ? null : findRowListSegments(readList, null, null, false, list.scope().replicationIndices());
    }

    /** The arrays to which the rows of the list are written, without those that only its former rows address. */
    @Nonnull
    private Set<List<String>> findWrittenRowListSegments(@Nonnull ScopedList list) {
        return findRowListSegments(list.element(), list.state(), null, false, list.scope().replicationIndices());
    }

    /**
     * The original rows that the rows of a list can belong to.
     *
     * @param ids the IDs that the process data have for them, or {@code null} for those without one
     * @param row what a row of the list with these states would show for the original row at a position. Dynamic structures
     *            can give each row other fields and data keys.
     */
    private record OriginalRows(@Nonnull List<String> ids, @Nonnull BiFunction<ComputedElementStates, Integer, Object> row) {
        @Nonnull
        private static OriginalRows of(@Nonnull List<ReplicatingContainerLayoutElementValue> rows) {
            return new OriginalRows(rows.stream().map(ReplicatingContainerLayoutElementValue::getSourceId).toList(), (states, index) -> rows.get(index));
        }
    }

    /** Reads the rows of the array to which the list is written with the data keys that the form writes them with. */
    @Nonnull
    private OriginalRows readOriginalRows(@Nonnull ReplicatingContainerLayoutElement list,
                                          @Nullable ComputedElementState state,
                                          @Nonnull Map<String, Object> payload,
                                          @Nonnull List<Integer> replicationIndices) {
        var hasOwnRows = StringUtils.isNotNullOrEmpty(list.getDestinationKey());
        var arrays = findRowListSegments(list, state, null, false, replicationIndices).stream().map(segments -> readItems(payload, segments)).toList();
        var ids = IntStream.range(0, arrays.stream().mapToInt(List::size).max().orElse(0))
                .mapToObj(index -> arrays.stream()
                        .map(items -> index < items.size() ? findItemId(items.get(index)) : null)
                        .filter(Objects::nonNull)
                        .findFirst()
                        .orElse(null))
                .toList();
        return new OriginalRows(ids, (states, index) -> new EffectiveReplicatingContainerLayoutElementValue()
                .setId(ids.get(index))
                .setValues(readValues(list.getChildren(), states,
                        hasOwnRows ? resolveExistingReplicatingContainerItemPayload(arrays.getFirst(), index) : payload,
                        appendReplicationIndex(replicationIndices, index))));
    }

    @Nonnull
    private EffectiveElementValues readValues(@Nonnull List<? extends BaseElement> elements,
                                              @Nonnull ComputedElementStates states,
                                              @Nonnull Map<String, Object> payload,
                                              @Nonnull List<Integer> replicationIndices) {
        var values = new EffectiveElementValues();
        for (var element : elements) {
            var state = states.get(element.getId());
            var runtimeElement = resolveRuntimeElement(element, state);
            if (runtimeElement instanceof ReplicatingContainerLayoutElement list) {
                var rows = readOriginalRows(list, state, payload, replicationIndices);
                if (!rows.ids().isEmpty()) {
                    values.put(list.getId(), IntStream.range(0, rows.ids().size()).mapToObj(index -> rows.row().apply(findRowStates(state, index), index)).toList());
                }
            } else if (runtimeElement instanceof BaseInputElement<?> input) {
                mergeInputEffectiveValue(input, payload, values, replicationIndices);
            } else if (runtimeElement instanceof LayoutElement<?> layoutElement) {
                var childValues = readValues(layoutElement.getChildren(), states, payload, replicationIndices);
                // A summary never replaces the value of an input.
                childValues.forEach(runtimeElement instanceof SummaryLayoutElement ? values::putIfAbsent : values::put);
            }
        }
        return values;
    }

    @Nonnull
    private List<?> readItems(@Nonnull Map<String, Object> payload, @Nonnull List<String> segments) {
        return readPayloadValue(payload, segments, 0) instanceof List<?> items ? items : List.of();
    }

    @Nullable
    private String findItemId(@Nullable Object item) {
        return item instanceof Map<?, ?> map ? resolveReplicatingContainerItemId(map) : null;
    }

    /** The states of the row at a position, or else those of the last one, because rows usually have the same structure. */
    @Nonnull
    private static ComputedElementStates findRowStates(@Nullable ComputedElementState listState, int index) {
        return hasRows(listState)
                ? listState.getSubStates().get(Math.min(index, listState.getSubStates().size() - 1)).getStates()
                : new ComputedElementStates();
    }

    @Nonnull
    private List<ComputedElementStates> findRowStates(@Nonnull ScopedList list, @Nonnull List<?> rows) {
        return IntStream.range(0, rows.size()).mapToObj(index -> resolveReplicatingContainerItemStates(list.state(), rows.get(index), index)).toList();
    }

    /**
     * The states of the rows that the form started with. The form has none for a removed row, but usually it had the same
     * structure as the others. They are {@code null} if the rows have different structures.
     */
    @Nonnull
    private List<ComputedElementStates> findShownStates(@Nonnull ScopedList list, @Nonnull List<ReplicatingContainerLayoutElementValue> shownRows) {
        var children = list.element().getChildren();
        var subStates = hasRows(list.state()) ? list.state().getSubStates() : List.<ComputedElementSubState>of();
        var haveSameStructure = children.stream().noneMatch(ElementStreamUtils::hasDynamicStructure)
                || subStates.stream().map(subState -> findDataKeys(children, subState.getStates())).distinct().count() == 1;
        var otherStates = haveSameStructure ? findRowStates(list.state(), 0) : null;
        return shownRows.stream().map(row -> subStates.stream()
                .filter(subState -> Objects.equals(subState.getId(), row.getId()))
                .findFirst()
                .map(ComputedElementSubState::getStates)
                .orElse(otherStates)).toList();
    }

    /** The fields and data keys of a row, which tell rows with different dynamic structures apart. */
    @Nonnull
    private List<?> findDataKeys(@Nonnull List<? extends BaseElement> elements, @Nonnull ComputedElementStates states) {
        return elements.stream().map(element -> {
            var state = states.get(element.getId());
            var runtimeElement = resolveRuntimeElement(element, state);
            var destinationKey = runtimeElement instanceof BaseInputElement<?> input ? Objects.requireNonNullElse(input.getDestinationKey(), "") : "";
            List<?> children = List.of();
            if (runtimeElement instanceof ReplicatingContainerLayoutElement list) {
                if (hasRows(state) && list.getChildren().stream().anyMatch(ElementStreamUtils::hasDynamicStructure)) {
                    var rows = state.getSubStates().stream().map(subState -> findDataKeys(list.getChildren(), subState.getStates())).toList();
                    children = rows.stream().distinct().count() == 1 ? List.of(rows.getFirst()) : rows;
                }
            } else if (runtimeElement instanceof LayoutElement<?> layoutElement) {
                children = findDataKeys(layoutElement.getChildren(), states);
            }
            return List.of(runtimeElement.getId(), destinationKey, children);
        }).toList();
    }

    /**
     * The rows that the form is based on, at the positions of the rows in the array to which the list is written. If a
     * dynamic structure has changed the array, people can have seen rows from elsewhere. These are matched like computed
     * rows from other data, and rows of the array that people have not seen have no ID.
     */
    @Nonnull
    private List<ReplicatingContainerLayoutElementValue> placeShownRows(@Nonnull ScopedList list, @Nonnull OriginalRows originals, @Nonnull RowAlignment alignment) {
        var currentRows = new ArrayList<ReplicatingContainerLayoutElementValue>();
        originals.ids().forEach(id -> currentRows.add(new ReplicatingContainerLayoutElementValue().setSourceId(id)));
        var shownRows = findShownRows(list, alignment);
        var rowStates = findShownStates(list, shownRows);
        var rowsFromElsewhere = shownRows.stream()
                .map(row -> new ReplicatingContainerLayoutElementValue().setId(row.getSourceId()).setValues(row.getValues())).toList();
        var comparison = compareRows(list, rowsFromElsewhere, rowStates, originals, alignment);
        // If all rows were removed, nothing can end up in the wrong one.
        var usePosition = shownRows.size() == currentRows.size() && (!rowStates.contains(null) || !hasRows(list.state())) && !haveOtherIds(comparison);
        var indices = usePosition && canKeepPositions(comparison)
                ? IntStream.range(0, shownRows.size()).boxed().toList()
                : findComputedRowIndices(comparison, usePosition ? shownRows.size() : 0);
        IntStream.range(0, shownRows.size()).filter(index -> indices.get(index) >= 0)
                .forEach(index -> currentRows.set(indices.get(index), shownRows.get(index)));
        return currentRows;
    }

    @Nonnull
    private static List<ReplicatingContainerLayoutElementValue> findShownRows(@Nonnull ScopedList list, @Nonnull RowAlignment alignment) {
        var rows = ReplicatingContainerLayoutElement._formatValue(list.scope().currentValues().getLiteral(list.element().getId()));
        // Rows without an ID in the process data were prefilled with a random one.
        return rows == null ? List.of() : rows.stream()
                .map(row -> !AuthoredInputValueService.isRandomRowId(row.getSourceId()) || alignment.storedUuids().contains(row.getSourceId())
                        ? row : new ReplicatingContainerLayoutElementValue().setId(row.getId()).setValues(row.getValues()))
                .toList();
    }

    @Nonnull
    private ReplicatingContainerLayoutElementValue toCurrentRow(@Nonnull Object originalRow) {
        if (originalRow instanceof ReplicatingContainerLayoutElementValue row) {
            return row;
        }
        var values = new AuthoredElementValues();
        Objects.requireNonNull(resolveReplicatingContainerItemValues(originalRow)).forEach(values::putLiteral);
        return new ReplicatingContainerLayoutElementValue().setValues(values);
    }

    /** Whether the array has a row that people have not seen, with data that the list does not contain either. */
    private boolean hidesRows(@Nonnull ScopedList list,
                              @Nonnull List<ReplicatingContainerLayoutElementValue> currentRows,
                              @Nonnull Set<List<String>> rowListSegments) {
        return rowListSegments.stream().anyMatch(segments -> {
            var items = readItems(list.scope().payload(), segments);
            return IntStream.range(0, Math.min(items.size(), currentRows.size())).anyMatch(index -> currentRows.get(index).getId() == null
                    && hasUnseenData(list, items.get(index), findRowStates(list.state(), 0), segments));
        });
    }

    /** Reports a list that someone has changed differently than the list which decides the rows of the same array. */
    private void reportOtherChanges(@Nonnull ScopedList list,
                                    @Nonnull List<?> rows,
                                    @Nonnull List<ReplicatingContainerLayoutElementValue> currentRows,
                                    @Nonnull List<Integer> indices,
                                    @Nonnull RowOrder sharedOrder,
                                    @Nonnull RowAlignment alignment) {
        if (alignment.conflicts() == null || list.state() == null) {
            return;
        }

        var decidedIndices = sharedOrder.decidedIndices();
        var furtherIndices = indices.stream().filter(index -> index >= sharedOrder.originalSize()).toList();
        var allIndices = Stream.concat(decidedIndices.stream(), furtherIndices.stream()).toList();
        // Someone changed both lists in the same way. New rows can come before or after the further ones of this list.
        if (decidedIndices.equals(indices.stream().filter(index -> index < sharedOrder.originalSize()).toList())
                && allIndices.stream().filter(index -> index >= 0).toList().equals(indices.stream().filter(index -> index >= 0).toList())) {
            return;
        }
        // A new row of the other list would take the position of a further row of this one.
        var movesFurtherRows = decidedIndices.contains(RowOrder.NEW_ROW) && !furtherIndices.isEmpty();
        if (movesFurtherRows || list.editable() && list.state().isAuthoredValueAdopted()
                && hasChangedRows(list.element(), list.state(), rows, currentRows, allIndices)) {
            alignment.conflicts().add(list.conflict(sharedOrder.list().element()));
        }
    }

    /**
     * Brings the rows of a list into the order that another list has decided for the arrays which both address. Rows are
     * only left out if somebody removed them from a list and they have no data in another array.
     *
     * @param rows         the rows, which get {@link #MISSING_ROW} for those that this list does not have
     * @param sharedArrays the arrays with an order
     * @return the original positions of the arranged rows
     */
    @Nonnull
    private List<Integer> followOrder(@Nonnull ScopedList list,
                                      @Nonnull List<Object> rows,
                                      @Nonnull List<Integer> currentIndices,
                                      @Nonnull Set<List<String>> rowListSegments,
                                      @Nonnull RowOrder order,
                                      @Nonnull Set<List<String>> sharedArrays,
                                      @Nonnull RowAlignment alignment) {
        var scope = list.scope();
        var orders = sharedArrays.stream().collect(Collectors.toMap(Function.identity(), segments -> alignment.rowOrders().get(append(scope.payloadPath(), segments))));
        var sharedIds = IntStream.range(0, rows.size()).mapToObj(row -> findRowInputs(list, rows, row, sharedArrays).toList()).toList();
        var arrangedRows = new ArrayList<Object>();
        var arrangedIndices = new ArrayList<Integer>();
        var openRows = IntStream.range(0, rows.size()).boxed().collect(Collectors.toCollection(ArrayList::new));
        for (var index = 0; index < order.indices().size(); index++) {
            var position = index;
            var orderedIndex = order.indices().get(position);
            var row = openRows.stream()
                    // New rows of both lists belong together, unless they contradict each other.
                    .filter(open -> currentIndices.get(open).equals(orderedIndex) && (orderedIndex != RowOrder.NEW_ROW
                            || orders.entrySet().stream().noneMatch(entry -> contradicts(entry.getValue().newRecords().get(position),
                            buildRecord(list, rows.get(open), entry.getKey())))))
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
        }

        for (var row : openRows) {
            var index = currentIndices.get(row);
            // Somebody removed the row from some of the arrays, but its data in others are still there.
            var removedArrays = sharedArrays.stream().filter(segments -> orders.get(segments).hasRemoved(index)).collect(Collectors.toSet());
            if (!removedArrays.isEmpty()) {
                if (orders.values().stream().noneMatch(shared -> shared.indices().contains(index)) && rowListSegments.stream().noneMatch(segments -> !orders.containsKey(segments)
                        && readPayloadValue(scope.payload(), segments, 0) instanceof List<?> items && index < items.size() && items.get(index) != null)) {
                    continue;
                }
                if (resolveReplicatingContainerItemValues(rows.get(row)) instanceof Map<String, Object> values) {
                    findRowInputs(list, rows, row, removedArrays).forEach(values::remove);
                }
            }
            arrangedRows.add(rows.get(row));
            arrangedIndices.add(index);
        }
        rows.clear();
        rows.addAll(arrangedRows);
        return arrangedIndices;
    }

    private boolean hasValue(@Nullable Object row, @Nonnull List<String> ids) {
        return resolveReplicatingContainerItemValues(row) instanceof Map<String, Object> values && ids.stream().anyMatch(id -> values.get(id) != null);
    }

    /** What a row writes into one of its arrays, which tells whether new rows of two lists can be the same one. */
    @Nullable
    private Object buildRecord(@Nonnull ScopedList list, @Nullable Object row, @Nonnull List<String> segments) {
        var payload = new LinkedHashMap<String, Object>();
        mergeRows(list, Map.of(list.element().getId(), Collections.singletonList(row)), payload);
        var record = readPayloadValue(payload, append(segments, List.of("0")), 0);
        return record == PAYLOAD_VALUE_NOT_FOUND ? null : record;
    }

    /** Writes the rows of a single list, to compare them. Only a data review has table rows that name their record, and it matches its rows itself. */
    private void mergeRows(@Nonnull ScopedList list, @Nonnull Map<String, Object> effectiveValues, @Nonnull Map<String, Object> payload) {
        mergeReplicatingContainerPayload(list.element(), effectiveValues, payload, new Origin(payload, List.of()), list.scope().replicationIndices(), list.state());
    }

    private static boolean contradicts(@Nullable Object first, @Nullable Object second) {
        if (first instanceof Map<?, ?> firstMap && second instanceof Map<?, ?> secondMap) {
            return firstMap.entrySet().stream().anyMatch(entry -> contradicts(entry.getValue(), secondMap.get(entry.getKey())));
        }
        return first != null && second != null && !first.equals(second);
    }

    /**
     * Brings the rows that a function has computed into the order that another list has decided for one of their arrays.
     *
     * @param rows       the rows, which get {@link #MISSING_ROW} for those that this list does not have
     * @param readArrays see {@link #findReadArrays}
     * @return the original positions of the arranged rows
     */
    @Nonnull
    private List<Integer> followComputedRows(@Nonnull ScopedList list,
                                             @Nonnull List<Object> rows,
                                             @Nonnull OriginalRows originals,
                                             @Nonnull Set<List<String>> rowListSegments,
                                             @Nonnull RowOrder order,
                                             @Nonnull Map<List<String>, Boolean> readArrays,
                                             int rowsInPlace,
                                             int originalSize,
                                             @Nonnull RowAlignment alignment) {
        var other = order.list().element();
        var readsRows = computationReadsRows(list) || computationCode(list.computedBy()).contains(other.getId());
        // For the computation, the arrays have different orders if the other list has only changed some of them so far.
        var iteratedArrays = findIteratedArrays(list, readArrays);
        var seesChanges = !readsRows || readArrays.isEmpty() || (iteratedArrays.isEmpty() ? readArrays : iteratedArrays).containsValue(true);
        var originalArrays = new LinkedHashMap<>(readArrays);
        originalArrays.replaceAll((array, isChanged) -> false);
        var pairedSize = countPairedRows(list, originalArrays, alignment);
        var indices = order.withFurtherRows(IntStream.range(order.originalSize(), pairedSize).boxed().filter(index -> !order.indices().contains(index)).toList());
        // The deciding list has not removed the other rows from all arrays, so they stay.
        var otherIndices = Stream.concat(IntStream.range(order.originalSize(), pairedSize).boxed(), findFurtherRows(list, rowListSegments, indices, alignment).stream())
                .filter(index -> !indices.contains(index)).distinct().sorted().toList();
        indices.addAll(otherIndices.stream().filter(index -> index < pairedSize).toList());
        // Rows behind the returned ones can change without moving any of these.
        var unchangedArrays = new LinkedHashMap<>(readArrays);
        unchangedArrays.values().removeIf(Boolean::booleanValue);
        var unchangedSize = countReadRows(list, unchangedArrays, alignment);
        var haveSamePositions = IntStream.range(0, Math.min(rows.size(), indices.size()))
                .allMatch(row -> indices.get(row) == row || indices.get(row) == RowOrder.NEW_ROW && row >= unchangedSize);
        var readsOneOrder = haveSamePositions || !iteratedArrays.containsValue(true) || !iteratedArrays.containsValue(false);
        var newRows = rowsInPlace > 0 && readsOneOrder ? rows.size() - rowsInPlace : 0;
        var newPosition = indices.size();
        indices.addAll(Collections.nCopies(newRows, RowOrder.NEW_ROW));
        indices.addAll(otherIndices.stream().filter(index -> index >= pairedSize).toList());
        arrangeItems(list, rowListSegments, List.of(), indices, originalSize, order.list(), alignment);

        // Nothing but the position connects rows from elsewhere with the array, until someone removes or moves its rows.
        var hasOriginalPositions = order.indices().size() >= order.originalSize() && IntStream.range(0, order.indices().size())
                .allMatch(index -> order.indices().get(index) == (index < order.originalSize() ? index : RowOrder.NEW_ROW));
        var positions = new ArrayList<Integer>();
        if (!alignment.readsByPosition() || hasOriginalPositions || !computationReadsRows(list)) {
            var comparison = compareRows(list, rows, findRowStates(list, rows), seesChanges ? readChangedRows(list, order.list(), indices.size()) : originals, alignment);
            positions.addAll(findComputedRowIndices(comparison, !readsRows ? hasOriginalPositions && rows.size() <= comparison.originalIds().size() ? rows.size() : 0
                    : readsOneOrder ? rowsInPlace : 0));
            IntStream.range(0, newRows).forEach(row -> positions.set(rowsInPlace + row, newPosition + row));
            if (alignment.conflicts() != null && list.state() != null) {
                // The computation can then return rows that combine the data of different items.
                var combinesItems = !haveSamePositions && readArrays.containsValue(true) && readArrays.containsValue(false)
                        && Stream.concat(findLookedUpArrays(list, readArrays).stream().map(List::getLast), Stream.of(other.getId())).anyMatch(name -> readsByPosition(list, name));
                if (positions.contains(-1) || combinesItems
                        || combinesMovedRows(comparison, positions.subList(0, rows.size() - newRows), readArrays, rowsInPlace)
                        || rowsInPlace == 0 && followsUnreadArray(comparison, positions, readArrays, alignment)) {
                    var canBeResolved = list.editable() && list.scope().computedBy() == null && positions.contains(-1);
                    alignment.conflicts().add(list.conflict(canBeResolved ? other : null));
                }
            }
            if (!seesChanges) {
                // The computation has returned a row for a record that somebody then removed.
                IntStream.range(0, rows.size() - newRows).filter(row -> positions.get(row) >= 0).forEach(row -> positions.set(row, iteratedArrays.keySet().stream()
                        .map(array -> alignment.rowOrders().get(append(list.scope().payloadPath(), array))).anyMatch(shared -> shared.hasRemoved(positions.get(row)))
                        ? -1 : indices.indexOf(positions.get(row))));
            }
        }
        var arrangedRows = IntStream.range(0, indices.size()).mapToObj(position -> positions.contains(position) ? rows.get(positions.indexOf(position)) : MISSING_ROW).toList();
        rows.clear();
        rows.addAll(arrangedRows);
        return indices;
    }

    /**
     * The arrays of a computed list that its computation reads, and whether it sees their rows in the order of another list.
     * It only sees the changes of lists that come first in the form.
     *
     * @param sharedArrays the arrays whose rows another list has decided. Rows from elsewhere can only follow these.
     */
    @Nonnull
    private Map<List<String>, Boolean> findReadArrays(@Nonnull ScopedList list, @Nonnull Set<List<String>> sharedArrays, @Nonnull RowAlignment alignment) {
        var computedBy = Objects.requireNonNull(list.computedBy());
        var readsRows = computationReadsRows(list);
        var readArrays = new LinkedHashMap<List<String>, Boolean>();
        for (var array : findRowListSegments(list)) {
            var order = sharedArrays.contains(array) ? alignment.rowOrders().get(append(list.scope().payloadPath(), array)) : null;
            var readsArray = readsAllData(list) || namesArray(list, array);
            var readsOtherList = order != null && (!readsRows || computationCode(computedBy).contains(order.list().element().getId()));
            if (readsArray || readsOtherList) {
                // The process data only have the new order after both the list that decides it and the one that arranges them.
                readArrays.put(array, order != null && comesFirst(alignment.rootElements(), order.list().element(), computedBy)
                        && (!readsArray || comesFirst(alignment.rootElements(), order.arrangedBy().element(), computedBy)));
            }
        }
        return readArrays;
    }

    /** @param readArrays see {@link #findReadArrays} */
    private int countReadRows(@Nonnull ScopedList list, @Nonnull Map<List<String>, Boolean> readArrays, @Nonnull RowAlignment alignment) {
        return readArrays.entrySet().stream().mapToInt(entry -> {
            var array = entry.getKey();
            return entry.getValue() ? readItems(buildChangedPayload(list, alignment.rowOrders().get(append(list.scope().payloadPath(), array)).list()), array).size()
                    : findOriginalItems(list, array, alignment).size();
        }).max().orElse(0);
    }

    @Nonnull
    private List<?> findOriginalItems(@Nonnull ScopedList list, @Nonnull List<String> array, @Nonnull RowAlignment alignment) {
        var items = alignment.originalItems().get(append(list.scope().payloadPath(), array));
        return items == null ? readItems(list.scope().payload(), array) : items;
    }

    /**
     * Whether the computation connects one array with another by the position of its rows, although these are not, or not
     * certainly, at the position of their items. Without IDs, the order is also unclear if it looks up rows of the same array
     * and only the values show moved ones: another row can have had these values before.
     */
    private boolean combinesMovedRows(@Nonnull RowComparison comparison, @Nonnull List<Integer> indices, @Nonnull Map<List<String>, Boolean> readArrays, int rowsInPlace) {
        var hasMovedRows = IntStream.range(0, indices.size()).anyMatch(row -> indices.get(row) >= 0 && indices.get(row) != row);
        var hasIds = findSourceIds(comparison).stream().anyMatch(Objects::nonNull);
        return hasMovedRows && !hasIds && looksUpOwnRows(comparison.list(), readArrays)
                || readArrays.size() > 1 && findLookedUpArrays(comparison.list(), readArrays).stream().anyMatch(array -> readsByPosition(comparison.list(), array.getLast()))
                && (hasMovedRows || !indices.isEmpty() && rowsInPlace == 0 && !hasIds);
    }

    /** The arrays that the computation reads next to the one that it takes its rows from. */
    @Nonnull
    private Set<List<String>> findLookedUpArrays(@Nonnull ScopedList list, @Nonnull Map<List<String>, Boolean> readArrays) {
        var iteratedArrays = findIteratedArrays(list, readArrays).keySet();
        return readArrays.keySet().stream().filter(array -> iteratedArrays.size() > 1 || !iteratedArrays.contains(array)).collect(Collectors.toSet());
    }

    /** Whether the computation uses the position of a row to read an array or a list, such as {@code $.profiles[index]}. */
    private static boolean readsByPosition(@Nonnull ScopedList list, @Nonnull String name) {
        var code = computationCode(list.computedBy());
        return Pattern.compile("(?U)(?<!\\w)" + Pattern.quote(name) + "(\\s*(\\|\\||\\?\\?)\\s*\\[\\s*])?['\"\\])]*\\s*(\\??\\.\\s*at\\s*\\(|(\\?\\.)?\\[)(?!\\s*-?\\d)")
                .matcher(code).find();
    }

    /** What the list shows after the other list has written its values to the array that both address. */
    @Nonnull
    private OriginalRows readChangedRows(@Nonnull ScopedList list, @Nonnull ScopedList other, int size) {
        var rows = readOriginalRows(list.element(), list.state(), buildChangedPayload(list, other), list.scope().replicationIndices());
        var ids = new ArrayList<>(rows.ids());
        while (ids.size() < size) {
            ids.add(null);
        }
        return new OriginalRows(ids, (states, index) -> index < rows.ids().size() ? rows.row().apply(states, index) : Map.of());
    }

    /** The data of the scope of the list after the other list has written its values. */
    @Nonnull
    private Map<String, Object> buildChangedPayload(@Nonnull ScopedList list, @Nonnull ScopedList other) {
        var payload = JsonMapperFactory.Utils.convertToMapPreservingNulls(list.scope().payload());
        mergeRows(other, other.scope().effectiveValues(), payload);
        return payload;
    }

    private static boolean comesFirst(@Nonnull List<? extends BaseElement> rootElements, @Nonnull BaseElement element, @Nonnull BaseElement other) {
        var ids = new ArrayList<String>();
        rootElements.forEach(rootElement -> ElementStreamUtils.applyAction(rootElement, child -> ids.add(child.getId())));
        return ids.indexOf(element.getId()) < ids.indexOf(other.getId());
    }

    /** Whether someone added, removed or moved rows of the list, or changed a row that is missing in the other order. */
    private boolean hasChangedRows(@Nonnull ReplicatingContainerLayoutElement list,
                                   @Nonnull ComputedElementState state,
                                   @Nonnull List<?> rows,
                                   @Nonnull List<ReplicatingContainerLayoutElementValue> currentRows,
                                   @Nonnull List<Integer> order) {
        if (!findRowIndices(rows, currentRows).equals(IntStream.range(0, currentRows.size()).boxed().toList())) {
            return true;
        }
        return IntStream.range(0, rows.size()).anyMatch(index -> !order.contains(index)
                && resolveReplicatingContainerItemValues(rows.get(index)) instanceof Map<String, Object> values
                && hasChangedInputs(list.getChildren(), values, resolveReplicatingContainerItemStates(state, rows.get(index), index),
                        Objects.requireNonNullElseGet(currentRows.get(index).getValues(), AuthoredElementValues::new)));
    }

    /** Whether someone changed an input. Computed and hidden ones can differ from the process data without that. */
    private boolean hasChangedInputs(@Nonnull List<? extends BaseElement> elements,
                                     @Nonnull Map<String, Object> values,
                                     @Nonnull ComputedElementStates states,
                                     @Nonnull AuthoredElementValues currentValues) {
        return elements.stream().anyMatch(element -> {
            var state = states.get(element.getId());
            var runtimeElement = resolveRuntimeElement(element, state);
            if (!(runtimeElement instanceof BaseInputElement<?> input)) {
                return runtimeElement instanceof LayoutElement<?> layoutElement && hasChangedInputs(layoutElement.getChildren(), values, states, currentValues);
            }
            if (state == null || !state.isAuthoredValueAdopted()) {
                return false;
            }
            var value = values.get(input.getId());
            var currentValue = currentValues.getLiteral(input.getId());
            return input instanceof ReplicatingContainerLayoutElement nestedList
                    ? hasChangedRows(nestedList, state, value instanceof List<?> rows ? rows : List.of(),
                            Objects.requireNonNullElse(ReplicatingContainerLayoutElement._formatValue(currentValue), List.of()), List.of())
                    : !Objects.equals(comparableValue(input, value), comparableValue(input, currentValue));
        });
    }

    /**
     * The rows of a list next to the original ones.
     *
     * @param rowIds           the IDs of the rows, or {@code null} for those that have none or only a generated one
     * @param contents         what each row shows
     * @param originalContents for each row, what it would show for each of the original rows. Rows with the same structure
     *                         have the same object here.
     */
    private record RowComparison(@Nonnull ScopedList list,
                                 @Nonnull List<?> rows,
                                 @Nonnull List<String> rowIds,
                                 @Nonnull List<Map<String, Object>> contents,
                                 @Nonnull List<String> originalIds,
                                 @Nonnull List<List<Map<String, Object>>> originalContents) {
    }

    /** @param rowStates the states of each row, or {@code null} for a row whose dynamic structures are unknown. Only its other fields are compared. */
    @Nonnull
    private RowComparison compareRows(@Nonnull ScopedList list,
                                      @Nonnull List<?> rows,
                                      @Nonnull List<ComputedElementStates> rowStates,
                                      @Nonnull OriginalRows originals,
                                      @Nonnull RowAlignment alignment) {
        var children = list.element().getChildren();
        var knownChildren = children.stream().filter(child -> !ElementStreamUtils.hasDynamicStructure(child)).toList();
        var rowIds = rows.stream().map(this::resolveReplicatingContainerItemId)
                .map(id -> AuthoredInputValueService.isGeneratedRowId(id) && !alignment.storedUuids().contains(id) ? null : id)
                .toList();
        var contents = new ArrayList<Map<String, Object>>();
        var originalContents = new ArrayList<List<Map<String, Object>>>();
        var contentsByDataKeys = new HashMap<List<?>, List<Map<String, Object>>>();
        for (var index = 0; index < rows.size(); index++) {
            var comparedChildren = rowStates.get(index) == null ? knownChildren : children;
            var states = Objects.requireNonNullElseGet(rowStates.get(index), ComputedElementStates::new);
            contents.add(visibleContents(comparedChildren, states, rows.get(index)));
            originalContents.add(contentsByDataKeys.computeIfAbsent(
                    list.scope().originalPayload() == null ? List.of() : findDataKeys(comparedChildren, states),
                    dataKeys -> IntStream.range(0, originals.ids().size())
                            .mapToObj(original -> visibleContents(comparedChildren, states, originals.row().apply(states, original)))
                            .toList()));
        }
        return new RowComparison(list, rows, rowIds, contents, originals.ids(), originalContents);
    }

    /**
     * Finds the original position of each computed row, because expressions see the rows of the process data without the
     * IDs of the form. A computed row belongs to an original one if the computation returns the ID that the process data
     * have for it, or else if it still shows the same values. The position decides about the remaining rows, unless
     * something shows that the computation moves or replaces rows.
     *
     * @param comparison  the rows with those that the computation can have read
     * @param rowsInPlace the number of first rows that belong to the original ones at the same position, unless something
     *                    shows the opposite
     * @return a changeable list, with -1 for rows that belong to no original row or could belong to several ones
     */
    @Nonnull
    private List<Integer> findComputedRowIndices(@Nonnull RowComparison comparison, int rowsInPlace) {
        var rowIds = findSourceIds(comparison);
        var sourceIds = comparison.originalIds();
        var positions = IntStream.range(0, comparison.rows().size()).boxed().toList();
        // The shown values must not decide here: a new value can be the one that another row had before.
        var readsRows = computationReadsRows(comparison.list());
        var originalPositions = positions.stream().map(index -> index >= rowsInPlace || index >= sourceIds.size()
                || hasOtherId(rowIds.get(index), sourceIds.get(index)) && (!readsRows || sourceIds.contains(rowIds.get(index))) ? -1 : index).toList();
        if (rowsInPlace > 0 && readsRows && originalPositions.stream().limit(Math.min(rowsInPlace, sourceIds.size())).noneMatch(index -> index < 0)) {
            return new ArrayList<>(originalPositions);
        }

        var indices = new ArrayList<Integer>();
        for (var rowId : rowIds) {
            var isUnique = rowId != null && Collections.frequency(rowIds, rowId) == 1 && Collections.frequency(sourceIds, rowId) == 1;
            indices.add(isUnique ? sourceIds.indexOf(rowId) : -1);
        }

        var contents = comparison.contents();
        // Fields that no original row has filled in can get their first value from the computation, and hidden ones have none.
        var structures = Collections.<List<Map<String, Object>>>newSetFromMap(new IdentityHashMap<>());
        structures.addAll(comparison.originalContents());
        var fields = structures.stream().flatMap(List::stream).flatMap(row -> row.keySet().stream()).collect(Collectors.toSet());
        comparison.rows().stream().map(this::resolveReplicatingContainerItemValues).filter(Objects::nonNull).forEach(values -> fields.retainAll(values.keySet()));
        var fieldsWithoutLists = new HashSet<>(fields);
        ElementStreamUtils.applyAction(comparison.list().element(), element -> {
            if (element instanceof ReplicatingContainerLayoutElement) {
                fieldsWithoutLists.remove(element.getId());
            }
        });
        // The computation can also change the rows of nested lists, so the second attempt leaves these lists out.
        for (var comparedFields : List.of(fields, fieldsWithoutLists)) {
            var openOriginals = IntStream.range(0, sourceIds.size()).boxed().filter(index -> !indices.contains(index)).toList();
            var originalsByStructure = new IdentityHashMap<List<Map<String, Object>>, Map<Map<String, Object>, List<Integer>>>();
            var rowsByOriginals = positions.stream().filter(index -> indices.get(index) < 0)
                    .collect(Collectors.groupingBy(index -> originalsByStructure
                            .computeIfAbsent(comparison.originalContents().get(index), originalContents -> openOriginals.stream()
                                    .collect(Collectors.groupingBy(original -> only(originalContents.get(original), comparedFields))))
                            .getOrDefault(only(contents.get(index), comparedFields), List.of())));
            rowsByOriginals.forEach((originals, candidates) -> {
                var firstCandidate = candidates.getFirst();
                var originalContents = comparison.originalContents().get(firstCandidate);
                // Rows with equal contents can take each other's place as long as none is missing: each original row is
                // then still there with all its data. Rows with another structure can also look like one of them.
                if (!originals.isEmpty() && !only(contents.get(firstCandidate), comparedFields).isEmpty() && candidates.size() >= originals.size()
                        && !contradicts(contents.get(firstCandidate), originalContents.get(originals.getFirst()))
                        && candidates.stream().map(contents::get).distinct().count() == 1
                        && originals.stream().map(originalContents::get).distinct().count() == 1
                        && (structures.size() == 1 || rowsByOriginals.keySet().stream()
                                .allMatch(others -> others.equals(originals) || Collections.disjoint(others, originals)))) {
                    // With more rows than before, those at the original positions are not the new ones.
                    var hasNewRows = candidates.size() > originals.size();
                    var otherCandidates = candidates.stream().filter(index -> !hasNewRows || !originals.contains(index)).iterator();
                    for (var original : originals) {
                        var candidate = hasNewRows && candidates.contains(original) ? original : otherCandidates.next();
                        if (!hasOtherId(rowIds.get(candidate), sourceIds.get(original))) {
                            indices.set(candidate, original);
                        }
                    }
                }
            });
        }

        // Some of the rows can have a value now that another one had before.
        if (rowsInPlace > 0 && (readsRows ? indices.contains(-1)
                : positions.stream().allMatch(index -> indices.get(index) < 0 || indices.get(index).equals(index)))) {
            return new ArrayList<>(originalPositions);
        }
        return indices;
    }

    /** Whether as many rows from elsewhere belong to the original ones, because they have no IDs of these and none shows another value. */
    private boolean canKeepPositions(@Nonnull RowComparison comparison) {
        return findSourceIds(comparison).stream().allMatch(Objects::isNull)
                && IntStream.range(0, comparison.rows().size()).noneMatch(index ->
                        contradicts(comparison.contents().get(index), comparison.originalContents().get(index).get(index)));
    }

    /** Whether both rows show a different value in a field. A field can be hidden in other rows, which leaves it out there. */
    private static boolean contradicts(@Nonnull Map<String, Object> contents, @Nonnull Map<String, Object> originalContents) {
        return contents.entrySet().stream().anyMatch(entry -> !(entry.getValue() instanceof List<?>)
                && !entry.getValue().equals(originalContents.getOrDefault(entry.getKey(), entry.getValue())));
    }

    /**
     * The IDs of the computed rows, or only {@code null} if they are not those of the process data. The computation can
     * also number its rows, and such a number can be the ID of another row.
     */
    @Nonnull
    private List<String> findSourceIds(@Nonnull RowComparison comparison) {
        var rowIds = comparison.rowIds();
        return rowIds.stream().anyMatch(id -> id != null && comparison.originalIds().contains(id))
                && !areNumbered(comparison.list(), rowIds) && !haveUnclearNumbers(comparison)
                ? rowIds : Collections.nCopies(rowIds.size(), null);
    }

    private static boolean areRunningNumbers(@Nonnull List<String> rowIds) {
        return IntStream.of(0, 1).anyMatch(start -> IntStream.range(0, rowIds.size())
                .allMatch(index -> String.valueOf(start + index).equals(rowIds.get(index))));
    }

    /**
     * Whether the computation can have numbered the rows instead of returning IDs that it has read. Rows that were not
     * computed have the IDs of the data that they come from.
     */
    private boolean areNumbered(@Nonnull ScopedList list, @Nonnull List<String> rowIds) {
        return areRunningNumbers(rowIds) && list.computedBy() != null && canSetIds(list, NUMBERS_ROWS);
    }

    /**
     * Whether a row was matched with another original row than the one that has the ID, although nothing shows that this ID
     * is a number: the computation returns nested lists as well, reads IDs of the process data and numbers rows in code
     * that names no field of a list. If the computation leaves all rows of the array in their place, the ID is only a number.
     */
    private boolean haveOtherRowsThanTheirIds(@Nonnull RowComparison comparison, @Nonnull List<Integer> indices) {
        var list = comparison.list();
        var rowIds = comparison.rowIds();
        var sourceIds = comparison.originalIds();
        if (!areNumbered(list, rowIds) || computationReadsRows(list) && indices.equals(IntStream.range(0, sourceIds.size()).boxed().toList())
                || IntStream.range(0, rowIds.size()).noneMatch(index -> indices.get(index) >= 0
                        && sourceIds.contains(rowIds.get(index)) && !rowIds.get(index).equals(sourceIds.get(indices.get(index))))) {
            return false;
        }

        return findComputedLists(list).size() > 1
                && !findIdOwners(list, NUMBERS_ROWS).contains(list.element().getId())
                && canSetIds(list, READS_ID);
    }

    /** Whether the pattern finds an ID that can be one for the rows of the list. */
    private static boolean canSetIds(@Nonnull ScopedList list, @Nonnull Pattern pattern) {
        return findIdOwners(list, pattern).stream().anyMatch(owner -> owner.equals(UNKNOWN_LIST) || owner.equals(list.element().getId()));
    }

    /** All lists whose rows the computation returns, with the outer ones first. */
    @Nonnull
    private static List<ReplicatingContainerLayoutElement> findComputedLists(@Nonnull ScopedList list) {
        var computedLists = new ArrayList<ReplicatingContainerLayoutElement>();
        ElementStreamUtils.applyAction(list.computedBy(), element -> {
            if (element instanceof ReplicatingContainerLayoutElement computedList) {
                computedLists.add(computedList);
            }
        });
        return computedLists;
    }

    /**
     * Finds the lists for whose rows the computation sets IDs, because it can compute nested lists as well.
     *
     * @return for each place that the pattern finds, the ID of the list whose fields the object there names, or
     *         {@link #UNKNOWN_LIST} if it names none, such as {@code {id: 1, values: toPet(pet)}}
     */
    @Nonnull
    private static List<String> findIdOwners(@Nonnull ScopedList list, @Nonnull Pattern pattern) {
        var computedLists = findComputedLists(list);
        var code = computationCode(list.computedBy());
        // Brackets in texts and comments belong to no object.
        var brackets = STRING_OR_COMMENT.matcher(code).replaceAll(match -> Matcher.quoteReplacement(match.group().replaceAll("[\\[\\](){};]", " ")));
        return pattern.matcher(code).results().map(match -> {
            var object = findSurroundingObject(code, brackets, match.start());
            // The object of an outer row also contains the fields of the rows in it.
            return computedLists.stream().filter(computedList -> hasFieldOf(computedList, object)).findFirst().map(BaseElement::getId).orElse(UNKNOWN_LIST);
        }).toList();
    }

    /** @return the code between the curly brackets around the position, or an empty text if they do not match */
    @Nonnull
    private static String findSurroundingObject(@Nonnull String code, @Nonnull String brackets, int position) {
        var start = position - 1;
        for (var depth = 0; start >= 0 && (depth > 0 || brackets.charAt(start) != '{'); start--) {
            depth += brackets.charAt(start) == '}' ? 1 : brackets.charAt(start) == '{' ? -1 : 0;
        }
        var end = start < 0 ? -1 : findClosingBracket(brackets, start);
        return end < 0 ? "" : code.substring(start, end + 1);
    }

    /** Whether the code sets a field of the rows of the list, and not only one of the lists in them. */
    private static boolean hasFieldOf(@Nonnull LayoutElement<?> layout, @Nonnull String code) {
        return layout.getChildren().stream().anyMatch(child -> {
            if (child instanceof LayoutElement<?> childLayout && !(child instanceof ReplicatingContainerLayoutElement)) {
                return hasFieldOf(childLayout, code);
            }
            return hasKey(code, child.getId());
        });
    }

    private static boolean hasKey(@Nonnull String code, @Nonnull String key) {
        return Pattern.compile("(?U)(?<![\\w$.])['\"]?" + Pattern.quote(key) + "['\"]?\\s*:|[{,]\\s*" + Pattern.quote(key) + "\\s*[,}]").matcher(code).find();
    }

    /**
     * Whether rows from elsewhere have running numbers that are IDs of the process data, while one of the rows shows more
     * values of another original row, also as a part of a text such as "Ada (33)". The numbers can then be those of the
     * process data or of the other data, whose rows were numbered again.
     */
    private boolean haveUnclearNumbers(@Nonnull RowComparison comparison) {
        var rowIds = comparison.rowIds();
        if (!areRunningNumbers(rowIds) || areNumbered(comparison.list(), rowIds) || computationReadsRows(comparison.list())) {
            return false;
        }

        var sourceIds = comparison.originalIds();
        return IntStream.range(0, rowIds.size()).filter(index -> sourceIds.contains(rowIds.get(index))).anyMatch(index -> {
            var contents = comparison.contents().get(index);
            var counts = comparison.originalContents().get(index).stream().map(original -> countShownValues(contents, original)).toList();
            return counts.get(sourceIds.indexOf(rowIds.get(index))) < Collections.max(counts);
        });
    }

    private static long countShownValues(@Nonnull Map<String, Object> contents, @Nonnull Map<String, Object> originalContents) {
        return originalContents.entrySet().stream()
                .filter(entry -> contents.containsKey(entry.getKey()))
                .filter(entry -> Pattern.compile("(?iU)(?<!\\w)" + Pattern.quote(entry.getValue().toString()) + "(?!\\w)")
                        .matcher(contents.get(entry.getKey()).toString()).find())
                .count();
    }

    /**
     * Whether rows from elsewhere have IDs that show that they are not the original rows at the same positions. IDs show
     * nothing if a row still has the values of the original one there, because the other data then have IDs of another kind.
     */
    private boolean haveOtherIds(@Nonnull RowComparison comparison) {
        var rowIds = comparison.rowIds();
        var otherRows = IntStream.range(0, rowIds.size())
                .filter(index -> hasOtherId(rowIds.get(index), comparison.originalIds().get(index))).boxed().toList();
        return !otherRows.isEmpty() && !areNumbered(comparison.list(), rowIds)
                && findSourceIds(comparison).stream().allMatch(Objects::isNull)
                && otherRows.stream().noneMatch(index -> comparison.contents().get(index).equals(comparison.originalContents().get(index).get(index)));
    }

    /** Whether the computation returned another ID for the row than the process data have for the original row. */
    private static boolean hasOtherId(@Nullable String rowId, @Nullable String sourceId) {
        return rowId != null && sourceId != null && !rowId.equals(sourceId);
    }

    /** The filled in {@link ComparableElementValue comparable values} that a row with these states shows in an effective or prefilled row. */
    @Nonnull
    private Map<String, Object> visibleContents(@Nonnull List<? extends BaseElement> elements, @Nonnull ComputedElementStates states, @Nonnull Object row) {
        var contents = new HashMap<String, Object>();
        addVisibleContents(elements, states, row, contents);
        return contents;
    }

    private void addVisibleContents(@Nonnull List<? extends BaseElement> elements, @Nonnull ComputedElementStates states, @Nonnull Object row,
                                    @Nonnull Map<String, Object> contents) {
        for (var element : elements) {
            var state = states.get(element.getId());
            var runtimeElement = resolveRuntimeElement(element, state);
            if (runtimeElement instanceof BaseInputElement<?> input) {
                var value = row instanceof ReplicatingContainerLayoutElementValue prefilledRow
                        ? prefilledRow.getValues() == null ? null : prefilledRow.getValues().getLiteral(input.getId())
                        : resolveReplicatingContainerItemValues(row) instanceof Map<String, Object> values ? values.get(input.getId()) : null;
                var comparableValue = !(input instanceof ReplicatingContainerLayoutElement nestedList)
                        ? comparableValue(input, value)
                        : ComparableElementValue.of(value instanceof List<?> nestedRows
                                ? IntStream.range(0, nestedRows.size())
                                        .mapToObj(index -> visibleContents(nestedList.getChildren(), findRowStates(state, index), nestedRows.get(index))).toList() : null);
                if (comparableValue != null) {
                    contents.put(input.getId(), comparableValue);
                }
            } else if (runtimeElement instanceof LayoutElement<?> layoutElement) {
                addVisibleContents(layoutElement.getChildren(), states, row, contents);
            }
        }
    }

    /** The process data can contain values of another type than the input, such as a number for a text field. */
    @Nullable
    private static Object comparableValue(@Nonnull BaseInputElement<?> input, @Nullable Object value) {
        try {
            return ComparableElementValue.of(input.formatValue(value));
        } catch (RuntimeException e) {
            // The input cannot show the value at all.
            return ComparableElementValue.of(value);
        }
    }

    @Nonnull
    private static Map<String, Object> only(@Nonnull Map<String, Object> contents, @Nonnull Set<String> fields) {
        var filtered = new HashMap<>(contents);
        filtered.keySet().retainAll(fields);
        return filtered;
    }

    /**
     * Whether a row of the process data is missing in the computed rows and has data that the list does not show, while one
     * of the new rows can be this row with other values. That is not the case for a row with another ID than the one in the
     * process data, unless it still shows the same values.
     */
    private boolean hasAmbiguousRows(@Nonnull RowComparison comparison,
                                     @Nonnull List<Integer> currentIndices,
                                     @Nonnull Set<List<String>> rowListSegments) {
        var list = comparison.list();
        var rowIds = findSourceIds(comparison);
        var isUnclear = haveUnclearNumbers(comparison) || haveOtherRowsThanTheirIds(comparison, currentIndices);
        var matchedIndices = isUnclear ? Collections.nCopies(rowIds.size(), -1) : currentIndices;
        for (var segments : rowListSegments) {
            var items = readItems(list.scope().payload(), segments);
            for (var index = 0; index < items.size() && index < comparison.originalIds().size(); index++) {
                if (matchedIndices.contains(index) || !(items.get(index) instanceof Map<?, ?> item)) {
                    continue;
                }
                var itemIndex = index;
                var itemId = resolveReplicatingContainerItemId(item);
                var changedRow = IntStream.range(0, rowIds.size())
                        .filter(rowIndex -> matchedIndices.get(rowIndex) < 0)
                        .filter(rowIndex -> itemId == null || rowIds.get(rowIndex) == null || itemId.equals(rowIds.get(rowIndex))
                                || comparison.originalContents().get(rowIndex).get(itemIndex).equals(comparison.contents().get(rowIndex)))
                        .mapToObj(rowIndex -> (Object) comparison.rows().get(rowIndex))
                        .findFirst();
                if (changedRow.isPresent() && hasOtherData(list, item, changedRow.get(), segments)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Whether the function that computes the rows of a list can read the array to which they are written, and not only an
     * array with the same key elsewhere, such as {@code $.application.members}.
     */
    private boolean computationReadsRows(@Nonnull ScopedList list) {
        if (list.computedBy() == list.scope().computedBy() && !list.scope().readsRows()) {
            return false;
        }
        return readsAllData(list) || findRowListSegments(list).stream().anyMatch(segments -> namesArray(list, segments));
    }

    /** Code that passes on all process data, such as Object.values($), can read every array. */
    private static boolean readsAllData(@Nonnull ScopedList list) {
        return READS_ALL_DATA.matcher(computationCode(list.computedBy())).find();
    }

    private boolean namesArray(@Nonnull ScopedList list, @Nonnull List<String> segments) {
        var keys = segments.stream().filter(segment -> !isArraySegment(segment)).toList();
        // The rows of nested lists are read from the outer row, whose name the author chooses.
        var isRoot = list.scope().payloadPath().isEmpty();
        return IntStream.range(0, keys.size()).allMatch(index -> Pattern
                .compile("(?U)" + (isRoot && index == 0 ? "(\\$\\s*\\??\\.\\s*|(?<![\\w.]))" : "(?<!\\w)") + Pattern.quote(keys.get(index)) + "(?!\\w)")
                .matcher(computationCode(list.computedBy())).find());
    }

    /**
     * The original rows that a computed list without own data key does not have, although one of its arrays has an item for
     * them. Such a list only writes the fields of its rows, so it never removes an item.
     */
    @Nonnull
    private List<Integer> findFurtherRows(@Nonnull ScopedList list,
                                          @Nonnull Set<List<String>> rowListSegments,
                                          @Nonnull List<Integer> indices,
                                          @Nonnull RowAlignment alignment) {
        return rowListSegments.stream().flatMap(array -> {
            var order = alignment.rowOrders().get(append(list.scope().payloadPath(), array));
            return findFilledItems(findOriginalItems(list, array, alignment)).stream().filter(index -> order == null || order.indices().contains(index));
        }).filter(index -> !indices.contains(index)).distinct().sorted().toList();
    }

    /**
     * Whether the computation leaves out rows before others, while an array that it does not read has items for them. Nothing
     * then shows that the rows of both arrays still belong together.
     */
    private boolean leavesOutUnreadItems(@Nonnull ScopedList list,
                                         @Nonnull List<Integer> indices,
                                         @Nonnull Set<List<String>> rowListSegments,
                                         @Nonnull RowAlignment alignment) {
        if (readsAllData(list) || IntStream.range(0, indices.size()).noneMatch(row -> indices.get(row) > row)) {
            return false;
        }
        var readSize = rowListSegments.stream().filter(array -> namesArray(list, array)).mapToInt(array -> findOriginalItems(list, array, alignment).size()).max().orElse(0);
        return rowListSegments.stream().filter(array -> !namesArray(list, array))
                .anyMatch(array -> findFilledItems(findOriginalItems(list, array, alignment)).stream().anyMatch(index -> index < readSize && !indices.contains(index)));
    }

    /**
     * The number of first rows that still belong to the item at their position, or 0 if nothing shows that. It is the usual
     * case, so it only needs as many rows as the computation has read, or visibly fewer or more at the end. It does not
     * matter what the computation looks up, or whether another row had the new values before.
     *
     * @param readArrays see {@link #findReadArrays}
     */
    private int countRowsInPlace(@Nonnull ScopedList list, int rowCount, @Nonnull Map<List<String>, Boolean> readArrays, @Nonnull RowAlignment alignment) {
        var iteratedArrays = findIteratedArrays(list, readArrays);
        if (iteratedArrays.isEmpty() || movesRows(list, readArrays)) {
            return 0;
        }
        var code = findRowSource(list).code();
        // If the computation goes through several arrays, only as many rows as in the longest one show that none is missing.
        var size = countReadRows(list, iteratedArrays, alignment);
        var isInPlace = rowCount == size ? !REMOVES_ROWS.matcher(code).find() || !ADDS_ROWS.matcher(code).find()
                : !REMOVES_ROWS.matcher(code).find() && (rowCount < size ? KEEPS_FIRST_ROWS.matcher(code).find()
                : ADDS_ROWS.matcher(code).find() && iteratedArrays.size() == 1 && Pattern.compile("(?:^|[;=>]|\\breturn\\b|\\bof\\b)[\\s(\\[.]*" + arrayPattern(list, iteratedArrays.keySet().iterator().next()))
                        .matcher(code).find());
        return isInPlace ? Math.min(rowCount, countPairedRows(list, readArrays, alignment)) : 0;
    }

    /** Whether the computation visibly moves rows, or can do so because it takes single ones again. */
    private boolean movesRows(@Nonnull ScopedList list, @Nonnull Map<List<String>, Boolean> readArrays) {
        // shortcut: only knows the usual functions, not code that moves rows in a loop, analyse the code if that matters
        var source = findRowSource(list);
        return MOVES_ROWS.matcher(source.code()).find() || looksUpOwnRows(list, readArrays);
    }

    /**
     * Whether the computation takes single rows from the array that it goes through, such as {@code $.members[index - 1]}.
     * Nothing in the code shows whether these replace the rows or only add something to them.
     */
    private boolean looksUpOwnRows(@Nonnull ScopedList list, @Nonnull Map<List<String>, Boolean> readArrays) {
        var source = findRowSource(list);
        return findIteratedArrays(list, readArrays).keySet().stream().anyMatch(array -> {
            var uses = findUses(source.code() + source.rowCode(), arrayPattern(list, array));
            var goesThroughIndexes = GOES_THROUGH_KEYS.matcher(source.code()).find() || findUses(source.code(), arrayPattern(list, array)).contains(ArrayUse.LENGTH);
            return uses.contains(ArrayUse.ROW) || !goesThroughIndexes && uses.contains(ArrayUse.ROW_AT_INDEX);
        });
    }

    /** The number of rows in the longest array that the computation goes through or reads by the position of the row. */
    private int countPairedRows(@Nonnull ScopedList list, @Nonnull Map<List<String>, Boolean> readArrays, @Nonnull RowAlignment alignment) {
        var pairedArrays = new LinkedHashMap<>(readArrays);
        pairedArrays.keySet().retainAll(Stream.concat(findIteratedArrays(list, readArrays).keySet().stream(),
                readArrays.keySet().stream().filter(array -> readsByPosition(list, array.getLast()))).toList());
        return countReadRows(list, pairedArrays, alignment);
    }

    /** The arrays from which the computation takes its rows, and not only single ones or what it needs for their values. */
    @Nonnull
    private Map<List<String>, Boolean> findIteratedArrays(@Nonnull ScopedList list, @Nonnull Map<List<String>, Boolean> readArrays) {
        var source = findRowSource(list);
        var iteratedArrays = new LinkedHashMap<>(readArrays);
        iteratedArrays.keySet().removeIf(array -> {
            var uses = findUses(source.code(), arrayPattern(list, array));
            return !READS_ALL_DATA.matcher(source.code()).find() && namesArray(list, array) && !uses.contains(ArrayUse.ROWS)
                    // Such as for (let i = 0; i < $.members.length; i++) { const member = $.members[i];
                    && !(uses.contains(ArrayUse.LENGTH) && findUses(source.code() + source.rowCode(), arrayPattern(list, array)).contains(ArrayUse.ROW_AT_INDEX));
        });
        return iteratedArrays;
    }

    private enum ArrayUse {
        ROWS, LENGTH,
        /** A single row, such as with {@code $.members[index]} or else with {@code $.members.find(...)}. */
        ROW_AT_INDEX, ROW,
        /** A fixed row such as {@code $.members[0]}, or one of some selected rows such as {@code $.members.filter(...)[0]}. */
        SELECTED_ROW
    }

    /** How the code uses an array, also after other calls such as {@code $.members.map(...).find(...)}. */
    @Nonnull
    private static Set<ArrayUse> findUses(@Nonnull String code, @Nonnull String array) {
        return Pattern.compile(array).matcher(code).results().map(use -> {
            for (var access = ARRAY_ACCESS.matcher(code).region(use.end(), code.length()); access.lookingAt(); ) {
                var calls = code.substring(use.end(), access.start());
                if (access.group(1) != null) {
                    return calls.contains("(") ? ArrayUse.ROWS : ArrayUse.LENGTH;
                }
                var end = findClosingBracket(code, access.end() - 1);
                if (end < 0) {
                    return ArrayUse.ROWS;
                }
                var index = access.group(2) == null ? code.substring(access.end(), end).trim() : null;
                if (index != null || Set.of("find", "findLast", "at").contains(access.group(2))) {
                    return index != null && index.matches("\\d+") || calls.contains("(") && !MOVES_ROWS.matcher(calls).find() ? ArrayUse.SELECTED_ROW
                            : index != null && index.matches("(?U)\\w+") ? ArrayUse.ROW_AT_INDEX : ArrayUse.ROW;
                }
                access.region(end + 1, code.length());
            }
            return ArrayUse.ROWS;
        }).collect(Collectors.toSet());
    }

    /** An expression that finds the array in the code of a function. Rows of nested lists are read from a variable with any name. */
    @Nonnull
    private String arrayPattern(@Nonnull ScopedList list, @Nonnull List<String> array) {
        var keys = array.stream().filter(segment -> !isArraySegment(segment)).map(Pattern::quote).toList();
        return "(?U)" + (list.scope().payloadPath().isEmpty() && list.computedBy() == list.element()
                ? "(?:\\$\\s*\\??\\.\\s*|(?<![\\w.]))" + String.join("\\W{1,4}", keys) : "(?<!\\w)" + keys.getLast()) + "(?!\\w)";
    }

    /**
     * What a function makes the rows of a list from.
     *
     * @param code    the last statement and those that change what it uses, but only the calls and loops without what runs in them
     * @param rowCode what runs for each row or makes up its values, such as {@code member.name.split(' ').reverse()}
     */
    private record RowSource(@Nonnull String code, @Nonnull String rowCode) {
    }

    @Nonnull
    private static RowSource findRowSource(@Nonnull ScopedList list) {
        var computedList = Objects.requireNonNull(list.computedBy());
        var code = computationCode(computedList);
        var javascriptCode = Objects.requireNonNull(computedList.getValue()).getJavascriptCode();
        if (javascriptCode == null || javascriptCode.isEmpty()) {
            return new RowSource(code, "");
        }
        var nestedListId = computedList == list.element() ? null : list.element().getId();
        return ROW_SOURCE_CACHE.computeIfAbsent(nestedListId + "\n" + code, key -> findRowSource(code, nestedListId));
    }

    @Nonnull
    private static RowSource findRowSource(@Nonnull String computationCode, @Nullable String nestedListId) {
        // Brackets in texts and comments belong to no code.
        var code = EMPTY_DEFAULT.matcher(STRING_OR_COMMENT.matcher(computationCode).replaceAll(match ->
                match.group().startsWith("/") ? "" : Matcher.quoteReplacement(match.group().replaceAll("[\\[\\](){};]", " ")))).replaceAll("");
        var statements = new ArrayList<>(splitStatements(code));
        IntStream.range(0, code.length()).filter(index -> code.charAt(index) == '{')
                .forEach(index -> statements.addAll(splitStatements(code.substring(index + 1, Math.max(index + 1, findClosingBracket(code, index))))));
        var open = new LinkedList<String>();
        if (nestedListId == null) {
            splitStatements(code).reversed().stream().limit(1).forEach(open::add);
        } else {
            // Such as pets: member.pets.map(...) for a list in the computed rows.
            Pattern.compile("(?U)(?<![\\w$.])" + Pattern.quote(nestedListId) + "(?!\\w)['\"]?\\s*:?").matcher(code).results()
                    .forEach(key -> (key.group().endsWith(":") ? splitStatements(code.substring(key.end())) : List.of(key.group())).stream().limit(1).forEach(open::add));
        }

        var source = new StringBuilder();
        var rowCode = new StringBuilder();
        while (!open.isEmpty()) {
            var statement = open.remove();
            statements.removeIf(statement::equals);
            var function = FUNCTION_BLOCK.matcher(statement);
            if (function.lookingAt()) {
                open.addAll(splitStatements(statement.substring(function.end(), Math.max(function.end(), findClosingBracket(statement, function.end() - 1)))).reversed().stream().limit(1).toList());
                continue;
            }
            var start = source.length();
            addStatement(statement, source, rowCode);
            VARIABLE.matcher(source.substring(start)).results().map(MatchResult::group).distinct().forEach(variable -> {
                var change = Pattern.compile("(?U)(?<![\\w$.])" + variable + "\\s*(?:(?:\\[[^]]*]\\s*)?=(?![=>])|\\.\\s*(?:push|unshift|splice|sort|reverse|set|add)\\s*\\()|\\bfunction\\s+" + variable + "(?!\\w)");
                var changes = statements.stream().filter(other -> change.matcher(other).find()).toList();
                open.addAll(changes);
                statements.removeAll(changes);
                // Also a loop that puts each row in front of the others moves them.
                if (changes.stream().anyMatch(other -> Pattern.compile("(?U)(?<![\\w$.])" + variable + "\\s*\\.\\s*unshift\\(").matcher(other).find())) {
                    source.append(variable).append(".unshift();");
                }
            });
        }
        return new RowSource(source.toString(), rowCode.toString());
    }

    private static void addStatement(@Nonnull String statement, @Nonnull StringBuilder source, @Nonnull StringBuilder rowCode) {
        var position = 0;
        // A while loop can take its rows from anywhere.
        var isWhileLoop = Pattern.compile("\\bwhile\\b").matcher(statement).find();
        for (var brackets = ROW_CODE.matcher(statement); !isWhileLoop && brackets.find(position); ) {
            var end = findClosingBracket(statement, brackets.end() - 1);
            if (end < 0) {
                break;
            }
            source.append(statement, position, brackets.end());
            rowCode.append(statement, brackets.end(), end).append(';');
            position = end;
        }
        source.append(statement.substring(position)).append(';');
    }

    /** Splits the code at semicolons, and at line breaks and commas that end an expression. Brackets stay together. */
    @Nonnull
    private static List<String> splitStatements(@Nonnull String code) {
        var statements = new ArrayList<String>();
        var start = 0;
        for (var index = 0; index <= code.length(); index++) {
            var character = index == code.length() ? ';' : code.charAt(index);
            if ("([{".indexOf(character) >= 0) {
                index = Math.max(index, findClosingBracket(code, index));
            } else if (")]};,".indexOf(character) >= 0 || character == '\n' && !continuesExpression(code, start, index)) {
                statements.add(code.substring(start, index));
                start = index + 1;
            }
        }
        statements.removeIf(String::isBlank);
        return statements;
    }

    /** Whether an operator stands before or after the line break, so that the expression goes on in the next line. */
    private static boolean continuesExpression(@Nonnull String code, int start, int lineBreak) {
        var before = lineBreak - 1;
        while (before >= start && Character.isWhitespace(code.charAt(before))) {
            before--;
        }
        var after = lineBreak + 1;
        while (after < code.length() && Character.isWhitespace(code.charAt(after))) {
            after++;
        }
        return before >= start && "=.?:+-*/&|>".indexOf(code.charAt(before)) >= 0 || after < code.length() && "=.?:+-*/&|".indexOf(code.charAt(after)) >= 0;
    }

    /** @return the position, or -1 if the brackets do not match, such as with a single one in a text */
    private static int findClosingBracket(@Nonnull String code, int start) {
        var open = new ArrayDeque<Character>();
        for (var index = start; index < code.length(); index++) {
            var character = code.charAt(index);
            if ("([{".indexOf(character) >= 0) {
                open.push(character);
            } else if (")]}".indexOf(character) >= 0) {
                if ("([{".indexOf(open.pop()) != ")]}".indexOf(character)) {
                    return -1;
                }
                if (open.isEmpty()) {
                    return index;
                }
            }
        }
        return -1;
    }

    /** The code of the function that computes the rows, in which the arrays replace the variables that only stand for them. */
    @Nonnull
    private static String computationCode(@Nonnull ReplicatingContainerLayoutElement computedList) {
        var function = Objects.requireNonNull(computedList.getValue());
        var javascriptCode = function.getJavascriptCode();
        if (javascriptCode == null || javascriptCode.isEmpty()) {
            return JsonMapperFactory.getInstance().writeValueAsString(function.getNoCode());
        }
        return COMPUTATION_CODE_CACHE.computeIfAbsent(javascriptCode.getCode(), ElementDataTransformService::resolveVariables);
    }

    @Nonnull
    private static String resolveVariables(@Nonnull String javascriptCode) {
        var code = DESTRUCTURED_VARIABLES.matcher(javascriptCode).replaceAll(match -> Matcher.quoteReplacement(Arrays.stream(match.group(1).split(","))
                .map(variable -> variable.split("=")[0].split(":"))
                .map(names -> "const " + names[names.length - 1].trim() + " = " + match.group(2) + "." + names[0].trim() + ";").collect(Collectors.joining())));
        for (var variable : ARRAY_VARIABLE.matcher(code).results().toList()) {
            code = Pattern.compile("(?U)(?<![\\w$]|(?<!\\.)\\.)" + variable.group(1) + "(?!\\w|\\s*[:=](?!=))")
                    .matcher(code.replace(variable.group(), "")).replaceAll(Matcher.quoteReplacement(variable.group(2)));
        }
        return code;
    }

    @Nonnull
    private static <T> Map<String, T> createFunctionCache() {
        return Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(@Nonnull Map.Entry<String, T> eldest) {
                return size() > MAX_CACHED_FUNCTIONS;
            }
        });
    }

    /** Whether the item of the process data has data that a row of the list would not write to a new item. */
    private boolean hasOtherData(@Nonnull ScopedList list, @Nonnull Map<?, ?> item, @Nonnull Object row, @Nonnull List<String> segments) {
        var effectiveValues = Map.<String, Object>of(list.element().getId(), List.of(row));
        var changedItem = new LinkedHashMap<String, Object>();
        writePayloadValue(changedItem, segments, 0, List.of(JsonMapperFactory.Utils.convertToMapPreservingNulls(item)));
        var newItem = new LinkedHashMap<String, Object>();
        mergeRows(list, effectiveValues, changedItem);
        mergeRows(list, effectiveValues, newItem);
        return !Objects.equals(findData(changedItem), findData(newItem));
    }

    private boolean changesItem(@Nonnull ScopedList list, @Nonnull Map<?, ?> item, @Nonnull Object row, @Nonnull List<String> segments) {
        var payload = new LinkedHashMap<String, Object>();
        writePayloadValue(payload, segments, 0, List.of(JsonMapperFactory.Utils.convertToMapPreservingNulls(item)));
        var data = findData(readItems(payload, segments));
        mergeRows(list, Map.of(list.element().getId(), List.of(row)), payload);
        return !Objects.equals(data, findData(readItems(payload, segments)));
    }

    /**
     * The rows of a form without own array can belong to several arrays, of which some are shorter. Without a value, a row
     * must not extend an array that did not contain it, unless a later row extends the array anyway. A new row without any
     * value stays as an empty one.
     */
    private void removeMissingValues(@Nonnull ReplicatingContainerLayoutElement replicatingContainer,
                                     @Nonnull List<ComputedElementStates> rowStates,
                                     @Nonnull List<?> rows,
                                     @Nonnull List<ReplicatingContainerLayoutElementValue> rowsBefore,
                                     @Nonnull List<Integer> currentIndices,
                                     @Nonnull Map<String, Object> payload,
                                     @Nonnull List<Integer> replicationIndices) {
        var extendedSegments = new HashSet<List<String>>();
        for (var rowIndex = rows.size() - 1; rowIndex >= 0; rowIndex--) {
            var rowValues = resolveReplicatingContainerItemValues(rows.get(rowIndex));
            if (rowValues == null) {
                continue;
            }
            var idsBySegments = findRowInputs(replicatingContainer, rowStates.get(rowIndex), replicationIndices);
            var currentIndex = currentIndices.get(rowIndex);
            var isNewEmptyRow = currentIndex < 0 && idsBySegments.values().stream().flatMap(List::stream).allMatch(id -> rowValues.get(id) == null);
            var currentRowValues = rowsBefore.get(rowIndex) == null ? null : rowsBefore.get(rowIndex).getValues();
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
                                                          @Nonnull ComputedElementStates rowStates,
                                                          @Nonnull List<Integer> replicationIndices) {
        var idsBySegments = new LinkedHashMap<List<String>, List<String>>();
        for (var child : replicatingContainer.getChildren()) {
            collectWildcardListSegments(child, rowStates, replicationIndices,
                    (segments, id) -> idsBySegments.computeIfAbsent(segments, key -> new ArrayList<>()).add(id));
        }
        return idsBySegments;
    }

    /** The IDs of the inputs in a row that address one of the arrays. */
    @Nonnull
    private Stream<String> findRowInputs(@Nonnull ScopedList list, @Nonnull List<?> rows, int rowIndex, @Nonnull Set<List<String>> arrays) {
        var rowStates = resolveReplicatingContainerItemStates(list.state(), rows.get(rowIndex), rowIndex);
        return findRowInputs(list.element(), rowStates, list.scope().replicationIndices()).entrySet().stream()
                .filter(entry -> arrays.contains(entry.getKey()))
                .flatMap(entry -> entry.getValue().stream());
    }

    /** A new row of the deciding list keeps its values. A further row in its place has none for them, and an empty new row must not clear them. */
    private void keepNewRows(@Nonnull ScopedList list,
                             @Nonnull List<?> rows,
                             @Nonnull List<Integer> sharedIndices,
                             @Nonnull List<Integer> indices,
                             @Nonnull Set<List<String>> sharedArrays,
                             @Nonnull Set<List<String>> decidingArrays) {
        for (var rowIndex = 0; rowIndex < sharedIndices.size(); rowIndex++) {
            if (sharedIndices.get(rowIndex) == RowOrder.NEW_ROW && rows.get(rowIndex) != MISSING_ROW
                    && resolveReplicatingContainerItemValues(rows.get(rowIndex)) instanceof Map<String, Object> values) {
                if (indices.get(rowIndex) >= 0 && list.computedBy() == null) {
                    findRowInputs(list, rows, rowIndex, sharedArrays).forEach(values::remove);
                } else {
                    // A computed value also belongs to the new row.
                    findRowInputs(list, rows, rowIndex, decidingArrays).filter(id -> values.get(id) == null).forEach(values::remove);
                }
            }
        }
    }

    /**
     * The rows of a list follow one array, while other lists can have removed or moved them in a second one. Their values
     * must not get into the item of another row there or create a removed item again, also not as an empty entry before a
     * later row, so they are left out. The list is reported if something gets lost that way.
     */
    private void leaveOutMisplacedRows(@Nonnull ScopedList list,
                                       @Nonnull List<?> rows,
                                       @Nonnull List<Integer> indices,
                                       @Nonnull List<String> array,
                                       @Nonnull RowOrder order,
                                       @Nonnull RowAlignment alignment) {
        var haveLaterRowsValues = false;
        for (var row = rows.size() - 1; row >= 0; row--) {
            var record = buildRecord(list, rows.get(row), array);
            var hasValues = findData(record) != null;
            if (order.isMisplaced(row, indices.get(row)) && resolveReplicatingContainerItemValues(rows.get(row)) instanceof Map<String, Object> values) {
                var items = readItems(list.scope().payload(), array);
                var position = order.indices().indexOf(indices.get(row));
                var isLost = position >= 0 && position < items.size() && items.get(position) instanceof Map<?, ?> item
                        ? changesItem(list, item, rows.get(row), array) : hasValues;
                // The list stands before the one in which somebody removed the record, so the value is as old as the record.
                var isObsolete = list.computedBy() != null && order.hasRemoved(indices.get(row)) && comesFirst(alignment.rootElements(), list.computedBy(), order.arrangedBy().element());
                if (!isObsolete && alignment.conflicts() != null && list.state() != null && (isLost || haveLaterRowsValues && row >= order.indices().size())) {
                    alignment.conflicts().add(list.conflict(list.editable() && list.computedBy() == null ? order.list().element() : null));
                }
                findRowInputs(list, rows, row, Set.of(array)).forEach(values::remove);
            }
            haveLaterRowsValues |= hasValues;
        }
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
    private Set<List<String>> findRowListSegments(@Nonnull ScopedList list) {
        return findRowListSegments(list.element(), list.state(), list.currentElement(), list.hasCurrentRows(), list.scope().replicationIndices());
    }

    @Nonnull
    private static List<String> append(@Nonnull List<String> path, @Nonnull List<String> segments) {
        var appended = new ArrayList<>(path);
        appended.addAll(segments);
        return appended;
    }

    /** Uses each row once, so that a submitted row that repeats an ID does not get data of the original row. */
    @Nonnull
    private List<Integer> findRowIndices(@Nonnull List<?> rows, @Nonnull List<ReplicatingContainerLayoutElementValue> currentRows) {
        var indices = new ArrayList<Integer>();
        for (var row : rows) {
            var rowId = resolveReplicatingContainerItemId(row);
            indices.add(IntStream.range(0, currentRows.size())
                    .filter(index -> rowId != null && rowId.equals(currentRows.get(index).getId()) && !indices.contains(index))
                    .findFirst()
                    .orElse(-1));
        }
        return indices;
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
     * Where a payload comes from.
     *
     * @param data the unchanged data that the whole payload is based on
     * @param path the path of the payload in the data, which is not empty for the payload of a row
     */
    private record Origin(@Nonnull Map<String, Object> data, @Nonnull List<String> path) {
        @Nonnull
        private Origin at(@Nonnull List<String> segments) {
            return new Origin(data, Stream.concat(path.stream(), segments.stream()).toList());
        }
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
                                            @Nonnull Origin origin,
                                            @Nonnull List<Integer> replicationIndices,
                                            @Nonnull ComputedElementStates computedElementStates) {
        if (element == null) {
            return;
        }

        var elementState = computedElementStates.get(element.getId());
        var runtimeElement = resolveRuntimeElement(element, elementState);

        if (runtimeElement instanceof ReplicatingContainerLayoutElement replicatingContainer) {
            mergeReplicatingContainerPayload(replicatingContainer, effectiveValues, payload, origin, replicationIndices, elementState);
            return;
        }

        if (runtimeElement instanceof BaseInputElement<?> inputElement) {
            mergeInputPayload(inputElement, effectiveValues, payload, origin, replicationIndices);
        }

        if (runtimeElement instanceof LayoutElement<?> layoutElement) {
            for (var child : layoutElement.getChildren()) {
                mergeDestinationKeyPayload(child, effectiveValues, payload, origin, replicationIndices, computedElementStates);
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
                                                  @Nonnull Origin origin,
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
                    mergeDestinationKeyPayload(child, itemEffectiveValues, payload, origin, itemReplicationIndices, itemElementStates);
                }

                continue;
            }

            var itemPayload = resolveExistingReplicatingContainerItemPayload(existingItems, itemIndex);
            var itemOrigin = origin
                    .at(substituteWildcardSegments(parseDestinationKeySegments(replicatingContainer.getDestinationKey()), replicationIndices))
                    .at(List.of(String.valueOf(itemIndex)));
            for (var child : replicatingContainer.getChildren()) {
                mergeDestinationKeyPayload(child, itemEffectiveValues, itemPayload, itemOrigin, itemReplicationIndices, itemElementStates);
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

            mappedItems.add(createReplicatingContainerItemValue(
                    itemEffectiveValues,
                    findItemId(replicatingContainer, payload, replicationIndices, itemIndex)
            ));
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

    /** The ID that the payload has for a row of a container without its own destination key. */
    @Nullable
    private String findItemId(@Nonnull ReplicatingContainerLayoutElement replicatingContainer,
                              @Nonnull Map<String, Object> payload,
                              @Nonnull List<Integer> replicationIndices,
                              int itemIndex) {
        return findRowListSegments(replicatingContainer, null, null, false, replicationIndices).stream()
                .map(segments -> readPayloadValue(payload, append(segments, List.of(String.valueOf(itemIndex))), 0))
                .map(item -> item instanceof Map<?, ?> itemMap ? resolveReplicatingContainerItemId(itemMap) : null)
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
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
                                   @Nonnull Origin origin,
                                   @Nonnull List<Integer> replicationIndices) {
        if (StringUtils.isNullOrEmpty(inputElement.getDestinationKey()) || !effectiveValues.containsKey(inputElement.getId())) {
            return;
        }

        var value = effectiveValues.get(inputElement.getId());
        if (inputElement instanceof TableInputElement && value instanceof List<?> rows) {
            var array = origin.at(substituteWildcardSegments(parseDestinationKeySegments(inputElement.getDestinationKey()), replicationIndices));
            value = rows.stream().map(row -> mergeRecord(row, array)).toList();
        }
        writePayloadValue(
                payload,
                inputElement.getDestinationKey(),
                value,
                replicationIndices
        );
    }

    /**
     * Puts a table row over the record that it names, because the row can lack the values that the table does not show.
     *
     * @param array where the rows belong. Only its records count, because a computed table can contain the rows of another
     *              one. The rows around the table can have moved, so their positions do not count.
     */
    @Nullable
    private Object mergeRecord(@Nullable Object row, @Nonnull Origin array) {
        if (!(row instanceof Map<?, ?> values) || !(values.get(TableInputElement.RECORD_KEY) instanceof String key)) {
            return row;
        }
        var recordPath = Arrays.stream(key.split("/")).skip(1).map(step -> step.replace("~1", "/").replace("~0", "~")).toList();
        var merged = new LinkedHashMap<String, Object>();
        if (recordPath.size() == array.path().size() + 1
                && IntStream.range(0, array.path().size()).allMatch(index -> isArrayIndex(array.path().get(index)) || array.path().get(index).equals(recordPath.get(index)))
                && readPayloadValue(array.data(), recordPath, 0) instanceof Map<?, ?> record) {
            merged.putAll(toStringObjectMap(record));
        }
        merged.putAll(toStringObjectMap(values));
        merged.remove(TableInputElement.RECORD_KEY);
        return merged;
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
