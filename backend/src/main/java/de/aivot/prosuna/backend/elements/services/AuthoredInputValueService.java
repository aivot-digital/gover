package de.aivot.prosuna.backend.elements.services;

import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import de.aivot.prosuna.backend.elements.models.elements.LayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.elements.models.input.AuthoredInputValue;
import de.aivot.prosuna.backend.elements.models.input.LiteralAuthoredInputValue;
import de.aivot.prosuna.backend.elements.utils.ComparableElementValue;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Converts ordinary values into authored envelopes using the element tree to identify nested container rows.
 * Dynamic values are resolved by the derivation service, not by these structural conversions.
 */
@Service
public class AuthoredInputValueService {
    private final JsonMapper jsonMapper;

    public AuthoredInputValueService(JsonMapper jsonMapper) {
        this.jsonMapper = jsonMapper;
    }

    @Nullable
    public Object unwrapLiteral(@Nullable AuthoredInputValue value) {
        return value instanceof LiteralAuthoredInputValue literal ? literal.value() : null;
    }

    // Only wrap the current level here; callers must normalize container children using the element tree.
    @Nonnull
    private AuthoredElementValues wrapLiteralLevel(@Nullable Object value) {
        if (value == null) {
            return new AuthoredElementValues();
        }

        var rawValues = toMap(value);
        var result = new AuthoredElementValues();
        for (var entry : rawValues.entrySet()) {
            if (entry.getKey() instanceof String key) {
                result.putLiteral(key, entry.getValue());
            }
        }
        return result;
    }

    /**
     * Converts effective values back into editable literal values. The element tree is required because only it can
     * distinguish a replicating-container row from an arbitrary list of business objects.
     */
    @Nonnull
    public AuthoredElementValues toLiteralAuthoredElementValues(
            @Nonnull BaseElement rootElement,
            @Nullable Object effectiveValues
    ) {
        var rawValues = effectiveValues == null ? Map.of() : toMap(effectiveValues);
        var result = wrapLiteralLevel(rawValues);
        normalizeReplicatingContainers(rootElement, rawValues, result);
        return result;
    }

    private void normalizeReplicatingContainers(
            @Nonnull BaseElement element,
            @Nonnull Map<?, ?> effectiveValues,
            @Nonnull AuthoredElementValues authoredValues
    ) {
        if (element instanceof ReplicatingContainerLayoutElement replicatingContainer) {
            if (effectiveValues.containsKey(element.getId())) {
                authoredValues.putLiteral(
                        element.getId(),
                        toLiteralReplicatingContainerValue(replicatingContainer, effectiveValues.get(element.getId()))
                );
            }
            return;
        }

        if (element instanceof LayoutElement<?> layoutElement) {
            for (var child : layoutElement.getChildren()) {
                normalizeReplicatingContainers(child, effectiveValues, authoredValues);
            }
        }
    }

    @Nullable
    private Object toLiteralReplicatingContainerValue(
            @Nonnull ReplicatingContainerLayoutElement element,
            @Nullable Object effectiveValue
    ) {
        if (!(effectiveValue instanceof Collection<?> rows)) {
            return effectiveValue;
        }

        return toLiteralReplicatingContainerRows(element, rows);
    }

    /**
     * Converts effective container rows into the canonical authored row shape, including nested replicating
     * containers. Callers still decide whether an empty collection is a valid field value.
     */
    @Nonnull
    public List<ReplicatingContainerLayoutElementValue> toLiteralReplicatingContainerRows(
            @Nonnull ReplicatingContainerLayoutElement element,
            @Nonnull Collection<?> rows
    ) {

        var authoredRows = new ArrayList<ReplicatingContainerLayoutElementValue>(rows.size());
        for (var rawRow : rows) {
            if (rawRow == null) {
                authoredRows.add(new ReplicatingContainerLayoutElementValue()
                        .setValues(new AuthoredElementValues()));
                continue;
            }

            var row = toMap(rawRow);
            var rawRowValues = row.containsKey("values") ? row.get("values") : row;
            var rowValues = wrapLiteralLevel(rawRowValues);
            var effectiveRowValues = rawRowValues == null ? Map.of() : toMap(rawRowValues);
            for (var child : element.getChildren()) {
                normalizeReplicatingContainers(child, effectiveRowValues, rowValues);
            }

            authoredRows.add(new ReplicatingContainerLayoutElementValue()
                    .setId(StringUtils.toNullableTrimmedString(row.get("id")))
                    .setValues(rowValues));
        }
        return authoredRows;
    }

    /**
     * Converts values read from process data into the literal values that prefill a form. The rows of its lists have the
     * same IDs each time, so that submitted rows can be matched with the process data that they come from.
     */
    @Nonnull
    public AuthoredElementValues toPrefilledValues(@Nonnull BaseElement rootElement, @Nullable Object effectiveValues) {
        var values = toLiteralAuthoredElementValues(rootElement, effectiveValues);
        assignPositionalRowIds(rootElement, values);
        return values;
    }

    /** A list whose rows could not be matched, with the rows of the surrounding lists that contain it. */
    public record UnmatchedList(@Nonnull List<RowPosition> surroundingRows, @Nonnull String listId) {
    }

    public record RowPosition(@Nonnull String listId, int index) {
    }

    /**
     * Matches rows of inputs from before prefilled rows had the same IDs each time. Such rows have the ID from the process
     * data, or else a random one that matches no prefilled row. If none of the latter was removed or moved, they get the ID
     * of the prefilled row at the same position. The browser gives the rows that someone adds a UUIDv7.
     * <p>
     * A list with rows that could belong to several prefilled rows starts over with the prefilled rows. The lists around it
     * keep their inputs.
     *
     * @return the lists that start over and lose changes
     */
    @Nonnull
    public static List<UnmatchedList> adoptPrefilledRowIds(@Nonnull BaseElement rootElement,
                                                           @Nonnull AuthoredElementValues inputs,
                                                           @Nonnull AuthoredElementValues prefilledValues) {
        var unmatchedLists = new ArrayList<UnmatchedList>();
        adoptPrefilledRowIds(rootElement, inputs, prefilledValues, List.of(), unmatchedLists);
        return unmatchedLists;
    }

    private static void adoptPrefilledRowIds(@Nonnull BaseElement element,
                                             @Nonnull AuthoredElementValues inputs,
                                             @Nonnull AuthoredElementValues prefilledValues,
                                             @Nonnull List<RowPosition> surroundingRows,
                                             @Nonnull List<UnmatchedList> unmatchedLists) {
        if (!(element instanceof ReplicatingContainerLayoutElement list)) {
            if (element instanceof LayoutElement<?> layoutElement) {
                for (var child : layoutElement.getChildren()) {
                    adoptPrefilledRowIds(child, inputs, prefilledValues, surroundingRows, unmatchedLists);
                }
            }
            return;
        }

        var prefilledRows = ReplicatingContainerLayoutElement._formatValue(prefilledValues.getLiteral(list.getId()));
        var rows = ReplicatingContainerLayoutElement._formatValue(inputs.getLiteral(list.getId()));
        if (prefilledRows == null || rows == null) {
            return;
        }

        var prefilledIds = prefilledRows.stream().map(ReplicatingContainerLayoutElementValue::getId).toList();
        var sourceIds = prefilledRows.stream().map(ReplicatingContainerLayoutElementValue::getSourceId).toList();
        // The process data can also contain a UUIDv7, so only an unknown one shows that someone added the row.
        var addedRows = rows.stream().filter(row -> isAddedRowId(row.getId()) && !sourceIds.contains(row.getId())).toList();
        if (rows.stream().allMatch(row -> prefilledIds.contains(row.getId()) || addedRows.contains(row))) {
            return;
        }

        var matches = new HashMap<ReplicatingContainerLayoutElementValue, ReplicatingContainerLayoutElementValue>();
        for (var row : rows) {
            var prefilledRow = findPrefilledRow(prefilledRows, row.getId());
            if (prefilledRow != null) {
                matches.put(row, prefilledRow);
            }
        }
        var openRows = rows.stream().filter(row -> !matches.containsKey(row) && !addedRows.contains(row)).toList();
        var openPrefilledRows = prefilledRows.stream().filter(row -> !matches.containsValue(row)).toList();
        // The order of a single row is certain, also if the list can be sorted.
        if (!openRows.isEmpty() && (openRows.size() != openPrefilledRows.size() || openRows.size() > 1 && Boolean.TRUE.equals(list.getSortable()))) {
            // Someone can replace a row with a new one that looks the same.
            if (!addedRows.isEmpty() || !Objects.equals(ComparableElementValue.of(rows), ComparableElementValue.of(prefilledRows))) {
                unmatchedLists.add(new UnmatchedList(surroundingRows, list.getId()));
            }
            inputs.put(list.getId(), prefilledValues.get(list.getId()));
            return;
        }
        for (var index = 0; index < openRows.size(); index++) {
            matches.put(openRows.get(index), openPrefilledRows.get(index));
        }

        for (var index = 0; index < rows.size(); index++) {
            var row = rows.get(index);
            var prefilledRow = matches.get(row);
            if (prefilledRow == null) {
                continue;
            }
            row.setId(prefilledRow.getId());
            if (row.getValues() != null && prefilledRow.getValues() != null) {
                var rowsAroundChildren = new ArrayList<>(surroundingRows);
                rowsAroundChildren.add(new RowPosition(list.getId(), index));
                for (var child : list.getChildren()) {
                    adoptPrefilledRowIds(child, row.getValues(), prefilledRow.getValues(), rowsAroundChildren, unmatchedLists);
                }
            }
        }
        inputs.putLiteral(list.getId(), rows);
    }

    /** The prefilled row that has this ID in the form or in the process data, unless several have it. */
    @Nullable
    private static ReplicatingContainerLayoutElementValue findPrefilledRow(@Nonnull List<ReplicatingContainerLayoutElementValue> prefilledRows,
                                                                           @Nullable String id) {
        var matches = prefilledRows.stream()
                .filter(row -> id != null && (id.equals(row.getId()) || id.equals(row.getSourceId())))
                .toList();
        return matches.size() == 1 ? matches.getFirst() : null;
    }

    /**
     * Replaces the IDs of all replicating container rows, including nested ones, with IDs derived from the position of
     * each row. Rows built from process data otherwise get new random IDs each time, so rows built twice from the same
     * data could not be matched by their ID.
     */
    public void assignPositionalRowIds(@Nonnull BaseElement rootElement, @Nonnull AuthoredElementValues values) {
        assignPositionalRowIds(rootElement, values, "");
    }

    private void assignPositionalRowIds(@Nonnull BaseElement element,
                                        @Nonnull AuthoredElementValues values,
                                        @Nonnull String path) {
        if (element instanceof ReplicatingContainerLayoutElement replicatingContainer) {
            if (!(values.getLiteral(element.getId()) instanceof List<?> rows)) {
                return;
            }

            for (var index = 0; index < rows.size(); index++) {
                if (!(rows.get(index) instanceof ReplicatingContainerLayoutElementValue row)) {
                    continue;
                }

                var rowPath = rowPath(path, element.getId(), index);
                row.setSourceId(row.getId()).setId(rowId(rowPath));
                if (row.getValues() != null) {
                    for (var child : replicatingContainer.getChildren()) {
                        assignPositionalRowIds(child, row.getValues(), rowPath);
                    }
                }
            }
            return;
        }

        if (element instanceof LayoutElement<?> layoutElement) {
            for (var child : layoutElement.getChildren()) {
                assignPositionalRowIds(child, values, path);
            }
        }
    }

    /**
     * Gives computed rows without an ID one that belongs to their contents, so that callers can match a row in the next
     * derivation, also after other rows were added, removed or moved. A row with other contents could belong to someone
     * else, so it gets another ID. The same applies to rows with equal contents as soon as anything in the list changes,
     * because nobody can tell which one of them was removed or moved.
     * <p>
     * IDs that the computation returns are kept, such as those of the rows of another container, unless they are empty
     * or repeated and therefore match no single row.
     * <p>
     * shortcut: rows whose contents differ in each derivation, such as the current time, never match. The computation has to return IDs then.
     */
    static void assignComputedRowIds(@Nonnull String containerId, @Nonnull List<?> rows) {
        var contents = rows.stream().map(ComparableElementValue::toJson).toList();
        var computedIds = rows.stream().map(row -> row instanceof ReplicatingContainerLayoutElementValue value ? value.getId() : null).toList();
        var listId = rowId(contents.toString());
        for (var index = 0; index < rows.size(); index++) {
            var computedId = computedIds.get(index);
            if (rows.get(index) instanceof ReplicatingContainerLayoutElementValue row
                    && (StringUtils.isNullOrEmpty(computedId) || Collections.frequency(computedIds, computedId) > 1)) {
                var content = contents.get(index);
                var isUnique = Collections.frequency(contents, content) == 1;
                row.setId(rowId("computed/" + containerId + "/" + (isUnique ? content : index + "/" + listId)));
            }
        }
    }

    /**
     * Whether someone added the row in a form. The browser gives such a row a UUIDv7, which computed rows only have if
     * their computation returns the ID of an added row.
     */
    public static boolean isAddedRowId(@Nullable String id) {
        return isUuidOfVersion(id, '7');
    }

    /** Whether the ID of a computed row only follows from its contents, because the computation returned none. */
    public static boolean isGeneratedRowId(@Nullable String id) {
        return isUuidOfVersion(id, '3');
    }

    /** Whether the ID is a random one, which rows get as long as nothing else identifies them. */
    public static boolean isRandomRowId(@Nullable String id) {
        return isUuidOfVersion(id, '4');
    }

    private static boolean isUuidOfVersion(@Nullable String id, char version) {
        // The version is the first digit of the third group.
        return id != null && id.length() == 36 && id.charAt(14) == version;
    }

    /** The path of a row by its position, which starts with the path of the row around its container or is relative to an empty one. */
    @Nonnull
    public static String rowPath(@Nonnull String parentPath, @Nonnull String containerId, int index) {
        return parentPath + containerId + "/" + index + "/";
    }

    /** The ID that {@link #assignPositionalRowIds} gives the row at this {@link #rowPath path}. */
    @Nonnull
    public static String rowId(@Nonnull String rowPath) {
        return UUID.nameUUIDFromBytes(rowPath.getBytes(StandardCharsets.UTF_8)).toString();
    }

    @Nonnull
    private Map<?, ?> toMap(@Nonnull Object value) {
        return value instanceof Map<?, ?> map ? map : jsonMapper.convertValue(value, Map.class);
    }
}
