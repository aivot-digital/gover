package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonValue;
import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.models.ComputedElementStates;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The progress of a data review. It is stored in the element data, which clients cannot write, so the history of a
 * review cannot be changed through the task views.
 *
 * @param round   the current round, starting with 1. Each correction by the participant starts a new round.
 * @param remark  the internal remark of staff, which participants never see
 * @param notice  the notice to participants that came with the open correction request, or {@code null}
 * @param values  the values by element ID at the last hand-over, or {@code null} before the first one
 * @param internalValues the internal information by element ID, which participants never see, see {@code values}
 * @param changes what the review changes in the process data so far, or {@code null} before the first hand-over. The next
 *                turn starts with the process data and these changes. The values only matter for inputs without a data key and
 *                for lists that follow their default.
 * @param dataKeys the data keys that the inputs of {@code values} had at the last hand-over, by the key of the input in the
 *                review. Dynamic structures can use the same element ID for other data later. Empty without such a structure.
 * @param internalDataKeys the same for {@code internalValues}, because both sections can use an ID at different times
 * @param inputFields the key of the field by the key of each input at the last hand-over, see {@link DataReviewForm#inputFields}
 * @param proposals the corrections by staff that the participant has not agreed to yet, by the key of what they corrected: an
 *                  input, a row that they added or removed, or a list whose rows they moved.
 *                An objection leaves the corrected value in place, so the correction stays open until the participant agrees
 *                to it or changes the value. It only ends with its input if no other one shows the value, because
 *                then the value is not saved either.
 * @param computedRows the rows that lists took from their default at the last hand-over, before anybody corrected them, by
 *                the key of the list in the review. They tell which rows follow when the default computes other ones.
 * @param fields  the visible fields at the last hand-over with their current rating
 * @param history all ratings, changes and comments in chronological order
 */
record DataReviewState(
        int round,
        @Nullable String remark,
        @Nullable String notice,
        @Nullable Map<String, Object> values,
        @Nullable Map<String, Object> internalValues,
        @Nullable DataReviewChanges changes,
        @Nonnull Map<String, String> dataKeys,
        @Nonnull Map<String, String> internalDataKeys,
        @Nonnull Map<String, String> inputFields,
        @Nonnull Map<String, Proposal> proposals,
        @Nonnull Map<String, Object> computedRows,
        @Nonnull List<Field> fields,
        @Nonnull List<Entry> history
) {
    static final String REMARK = "remark";
    static final String NOTICE = "notice";
    static final String ROUNDS = "rounds";
    static final String OPEN_CORRECTIONS = "openCorrections";
    static final String FIELDS = "fields";
    static final String HISTORY = "history";
    static final String VALUES = "unmapped";
    static final String INTERNAL_VALUES = "internalValues";
    static final String CHANGES = "changes";
    static final String DATA_KEYS = "dataKeys";
    static final String INTERNAL_DATA_KEYS = "internalDataKeys";
    static final String INPUT_FIELDS = "inputFields";
    static final String PROPOSALS = "proposals";
    static final String COMPUTED_ROWS = "computedRows";

    @Nonnull
    static DataReviewState from(@Nullable Map<String, Object> nodeData) {
        var data = nodeData == null ? Map.<String, Object>of() : nodeData;
        return new DataReviewState(
                data.get(ROUNDS) instanceof Number round ? round.intValue() : 1,
                data.get(REMARK) instanceof String remark ? remark : null,
                data.get(NOTICE) instanceof String notice ? notice : null,
                data.get(VALUES) == null ? null : JsonMapperFactory.Utils.convertToMap(data.get(VALUES)),
                data.get(INTERNAL_VALUES) == null ? null : JsonMapperFactory.Utils.convertToMap(data.get(INTERNAL_VALUES)),
                data.get(CHANGES) == null ? null : new DataReviewChanges(JsonMapperFactory.Utils.convertToList(data.get(CHANGES), DataReviewChanges.Change.class)),
                texts(data.get(DATA_KEYS)),
                texts(data.get(INTERNAL_DATA_KEYS)),
                texts(data.get(INPUT_FIELDS)),
                data.get(PROPOSALS) == null ? Map.of() : JsonMapperFactory.Utils.convertToMap(data.get(PROPOSALS)).entrySet().stream()
                        .collect(Collectors.toMap(Map.Entry::getKey, entry -> JsonMapperFactory.getInstance().convertValue(entry.getValue(), Proposal.class))),
                data.get(COMPUTED_ROWS) == null ? Map.of() : JsonMapperFactory.Utils.convertToMap(data.get(COMPUTED_ROWS)),
                JsonMapperFactory.Utils.convertToList(data.get(FIELDS), Field.class),
                JsonMapperFactory.Utils.convertToList(data.get(HISTORY), Entry.class)
        );
    }

    @Nonnull
    static Map<String, String> texts(@Nullable Object value) {
        return value instanceof Map<?, ?> map ? map.entrySet().stream()
                .collect(Collectors.toMap(entry -> String.valueOf(entry.getKey()), entry -> String.valueOf(entry.getValue()))) : Map.of();
    }

    /** Such a review stored its values, but not what it changed. Nobody can tell the corrections apart from the process data anymore. */
    boolean isFromEarlierVersion() {
        return values != null && changes == null;
    }

    /** The changes with which a turn starts. */
    @Nonnull
    DataReviewChanges startChanges() {
        if (isFromEarlierVersion()) {
            // The task views stop before this, see isFromEarlierVersion.
            throw new IllegalStateException("The corrections of this review are not known.");
        }
        return Objects.requireNonNullElse(changes, DataReviewChanges.NONE);
    }

    /** The result contains only JSON values, so it reads the same before and after it was stored. */
    @Nonnull
    Map<String, Object> toNodeData() {
        var data = new LinkedHashMap<String, Object>();
        data.put(REMARK, remark);
        data.put(NOTICE, notice);
        data.put(ROUNDS, round);
        data.put(OPEN_CORRECTIONS, fields.stream().filter(field -> field.rating() == Action.CorrectionNeeded).count());
        data.put(FIELDS, toJsonValue(fields));
        data.put(HISTORY, toJsonValue(history));
        data.put(VALUES, toJsonValue(values));
        data.put(INTERNAL_VALUES, toJsonValue(internalValues));
        data.put(CHANGES, changes == null ? null : toJsonValue(changes.changes()));
        data.put(DATA_KEYS, dataKeys.isEmpty() ? null : dataKeys);
        data.put(INTERNAL_DATA_KEYS, internalDataKeys.isEmpty() ? null : internalDataKeys);
        data.put(INPUT_FIELDS, inputFields.isEmpty() ? null : inputFields);
        data.put(PROPOSALS, proposals.isEmpty() ? null : toJsonValue(proposals));
        data.put(COMPUTED_ROWS, computedRows.isEmpty() ? null : toJsonValue(computedRows));
        return data;
    }

    @Nonnull
    DataReviewState next(int nextRound, @Nullable String nextRemark, @Nullable String nextNotice,
                         @Nonnull Map<String, Object> nextValues, @Nullable Map<String, Object> nextInternalValues,
                         @Nonnull List<Field> nextFields, @Nonnull List<Entry> newEntries) {
        var nextHistory = new ArrayList<>(history);
        nextHistory.addAll(newEntries);
        return new DataReviewState(nextRound, nextRemark, nextNotice, nextValues, nextInternalValues, changes, dataKeys, internalDataKeys, inputFields, proposals, computedRows, nextFields, nextHistory);
    }

    /** Describes the inputs whose values are handed over. */
    @Nonnull
    DataReviewState withInputs(@Nonnull Map<String, String> nextDataKeys, @Nonnull Map<String, String> nextInternalDataKeys,
                               @Nonnull Map<String, String> nextInputFields, @Nonnull Map<String, Proposal> nextProposals) {
        return new DataReviewState(round, remark, notice, values, internalValues, changes, nextDataKeys, nextInternalDataKeys, nextInputFields, nextProposals, computedRows, fields, history);
    }

    /** @param collected what the turn that ends with this state changes */
    @Nonnull
    DataReviewState withChanges(@Nonnull DataReviewChanges.Collected collected) {
        // Several fields can show a record that somebody added in each of them. From now on, its rows have the same ID everywhere.
        var names = collected.rowNames();
        var internalNames = collected.internalRowNames();
        var nextInputFields = new HashMap<String, String>();
        inputFields.forEach((key, field) -> nextInputFields.put(names.key(key), names.key(field)));
        var nextComputedRows = new HashMap<String, Object>();
        computedRows.forEach((key, rows) -> nextComputedRows.put(names.key(key), names.value(key, rows)));
        var nextProposals = new HashMap<String, Proposal>();
        proposals.forEach((key, proposal) -> nextProposals.put(names.key(key), proposal.withRowNames(names)));
        return new DataReviewState(round, remark, notice, values == null ? null : names.values("", values), internalValues == null ? null : internalNames.values("", internalValues),
                collected.changes(), names.keys(dataKeys), internalNames.keys(internalDataKeys), nextInputFields, nextProposals, nextComputedRows,
                fields.stream().map(field -> new Field(names.key(field.elementId()), field.label(), field.rating(), field.note(), field.hasOtherData())).toList(),
                history.stream().map(entry -> entry.withRowNames(names)).toList());
    }

    /** The process data contain the changes after the decision. */
    @Nonnull
    DataReviewState withoutChanges() {
        return new DataReviewState(round, remark, notice, values, internalValues, DataReviewChanges.NONE, dataKeys, internalDataKeys, inputFields, proposals, computedRows, fields, history);
    }

    @Nonnull
    DataReviewState withProposals(@Nonnull Map<String, Proposal> nextProposals) {
        return withInputs(dataKeys, internalDataKeys, inputFields, nextProposals);
    }

    @Nonnull
    DataReviewState withComputedRows(@Nonnull Map<String, Object> handedOver) {
        return new DataReviewState(round, remark, notice, values, internalValues, changes, dataKeys, internalDataKeys, inputFields, proposals, handedOver, fields, history);
    }

    /**
     * The state with what still applies to the inputs that a form shows after an edit. A dynamic structure can give a field
     * other data or inputs, but a rating, a request and a proposal only concern the values that they were given for. A field
     * without any of these values counts as one that nobody has seen yet, and a proposal follows its value to another field.
     *
     * @param definition the reviewed data with the states that the form has after the edit
     * @param work       the reviewed data with which the turn started
     */
    @Nonnull
    DataReviewState forInputs(@Nonnull DataReviewBindings bindings, @Nonnull GroupLayoutElement definition, @Nonnull ComputedElementStates states,
                              @Nonnull DataReviewChanges.Work work) {
        var nextInputFields = DataReviewForm.inputFields(definition, states);
        var rowKeys = DataReviewForm.rowKeys(definition, states);
        var nextProposals = proposalsIn(definition, states, work, key -> hasSameData(key, bindings));
        // A list that was presented as a whole still presents the values in its rows.
        nextProposals.replaceAll((key, proposal) -> proposal.decidedBy().startsWith(proposals.get(key).decidedBy() + "/") ? proposals.get(key) : proposal);
        // A group itself is no input.
        var shownInputs = nextInputFields.keySet().stream().filter(bindings.inputs()::containsKey).collect(Collectors.groupingBy(nextInputFields::get));
        var nextFields = fields.stream().flatMap(field -> {
            var shown = shownInputs.getOrDefault(field.elementId(), List.of());
            var rated = shown.stream().filter(key -> field.elementId().equals(inputFields.get(key)) && hasSameData(key, bindings)).count();
            // Nobody has confirmed the other values of the group.
            var rating = shown.isEmpty() || rated == shown.size() || field.rating() != Action.Correct ? field.rating() : Action.NotRated;
            return !shown.isEmpty() && rated == 0 ? Stream.empty()
                    : Stream.of(new Field(field.elementId(), field.label(), rating, field.note(), lacksData(field.elementId(), bindings, nextInputFields, rowKeys)));
        }).toList();
        return new DataReviewState(round, remark, notice, values, internalValues, changes, dataKeys, internalDataKeys, inputFields, nextProposals, computedRows, nextFields, history);
    }

    /** See {@link #forInputs}, for inputs that have the data keys of the last hand-over. */
    @Nonnull
    Map<String, Proposal> proposalsIn(@Nonnull GroupLayoutElement definition, @Nonnull ComputedElementStates states, @Nonnull DataReviewChanges.Work work) {
        return proposalsIn(definition, states, work, key -> true);
    }

    /**
     * The proposals with the fields that contain their values now. If the input that staff corrected is hidden or shows other
     * data, another one that shows the corrected data decides, because these are still saved. The rules are those of
     * {@link DataReviewChanges}, which drops the other changes.
     */
    @Nonnull
    private Map<String, Proposal> proposalsIn(@Nonnull GroupLayoutElement definition, @Nonnull ComputedElementStates states, @Nonnull DataReviewChanges.Work work,
                                              @Nonnull Predicate<String> hasSameData) {
        var nextProposals = new HashMap<String, Proposal>();
        if (proposals.isEmpty()) {
            return nextProposals;
        }
        var nextInputFields = DataReviewForm.inputFields(definition, states);
        var shownPaths = DataReviewScope.of(work).shownPaths(definition, states);
        proposals.forEach((key, proposal) -> {
            var ownField = nextInputFields.get(ownInput(key, proposal, nextInputFields, shownPaths));
            var decidedBy = proposal.isShownByItsInput(key, shownPaths) || proposal.isOfRemovedRecord(work) ? null
                    : proposal.pathsOutwards(work, shownPaths).flatMap(paths -> shownPaths.entrySet().stream().filter(shown -> isShownBy(paths, shown.getValue()))
                            .map(shown -> nextInputFields.get(inputOf(shown.getKey()))).filter(Objects::nonNull)).findFirst().orElse(null);
            if (decidedBy == null && ownField != null && hasSameData.test(key)) {
                decidedBy = ownField;
            }
            if (decidedBy != null) {
                nextProposals.put(key, proposal.withDecidedBy(decidedBy));
            }
        });
        return nextProposals;
    }

    /**
     * The key of the input that staff corrected. A list like {@code people[0].jobs} can show those of another person by now, while
     * the corrected one is still saved. Then it is the key of this list.
     */
    @Nullable
    private String ownInput(@Nonnull String key, @Nonnull Proposal proposal, @Nonnull Map<String, String> nextInputFields, @Nonnull Map<String, List<List<Object>>> shownPaths) {
        var input = inputOf(key);
        var hasIndex = changes != null && changes.changes().stream().anyMatch(change -> change.inputs() != null && proposal.paths().contains(change.path()));
        while (hasIndex && input.contains("/") && !nextInputFields.containsKey(input)) {
            input = inputOf(input.substring(0, input.lastIndexOf('/')));
            if (isShownBy(proposal.paths(), shownPaths.getOrDefault(input, List.of()).stream().map(path -> path.subList(0, path.size() - 1)).toList())) {
                // The list still shows the record, so the form hides the input in this row.
                return null;
            }
        }
        return input;
    }

    private static boolean isShownBy(@Nonnull List<List<Object>> paths, @Nonnull List<List<Object>> shownPaths) {
        return paths.stream().anyMatch(path -> shownPaths.stream().anyMatch(shown -> DataReviewScope.overlaps(path, shown)));
    }

    /** The key of an input, which for a row is the one of its list. */
    @Nonnull
    static String inputOf(@Nonnull String key) {
        return isRowKey(key) ? key.substring(0, key.lastIndexOf('/')) : key;
    }

    /** The key of an input is {@code <input>} or {@code <list>/<row>/<input>}, and the one of a row is {@code <list>/<row>}. */
    static boolean isRowKey(@Nonnull String key) {
        return key.chars().filter(character -> character == '/').count() % 2 == 1;
    }

    /**
     * Whether a field shows other data for one of its inputs than at the last hand-over, or no longer contains it. An input
     * that is gone with its row does not count, because rows can come and go.
     */
    private boolean lacksData(@Nonnull String fieldKey, @Nonnull DataReviewBindings bindings, @Nonnull Map<String, String> nextInputFields,
                              @Nonnull Set<String> rowKeys) {
        return inputFields.entrySet().stream()
                .filter(entry -> entry.getValue().equals(fieldKey))
                .map(Map.Entry::getKey)
                .anyMatch(key -> nextInputFields.containsKey(key) ? !fieldKey.equals(nextInputFields.get(key)) || !hasSameData(key, bindings)
                        : !key.contains("/") || rowKeys.contains(key.substring(0, key.lastIndexOf('/') + 1)));
    }

    /** Whether an input and the lists around it have the data keys of the last hand-over. */
    private boolean hasSameData(@Nonnull String key, @Nonnull DataReviewBindings bindings) {
        for (var end = key.length(); end > 0; end = key.lastIndexOf('/', end - 1)) {
            var input = key.substring(0, end);
            if (dataKeys.containsKey(input) && bindings.inputs().containsKey(input)
                    && !bindings.inputs().get(input).equals(DataReviewBindings.REVIEWED + ":" + dataKeys.get(input))) {
                return false;
            }
        }
        return true;
    }

    /** The proposals that a field decides about. */
    @Nonnull
    List<Proposal> proposals(@Nonnull String elementId) {
        return proposals.values().stream().filter(proposal -> proposal.decidedBy().equals(elementId)).toList();
    }

    /** Whether a comment on a field from the last hand-over is about the data that the field shows now. */
    boolean isAboutSameData(@Nonnull String elementId) {
        return fields.stream().anyMatch(field -> field.elementId().equals(elementId) && !Boolean.TRUE.equals(field.hasOtherData()));
    }

    /** {@code null} if the field was not visible at the last hand-over. */
    @Nullable
    Action rating(@Nonnull String elementId) {
        return fields.stream()
                .filter(field -> field.elementId().equals(elementId))
                .map(Field::rating)
                .findFirst()
                .orElse(null);
    }

    @Nullable
    static Object toJsonValue(@Nullable Object value) {
        return value == null ? null : JsonMapperFactory.getInstance().convertValue(value, Object.class);
    }

    /** @param hasOtherData whether the field shows other data by now, see {@link #forInputs}. A hand-over never contains it. */
    record Field(@Nonnull String elementId, @Nonnull String label, @Nonnull Action rating, @Nullable String note,
                 @Nullable @JsonInclude(JsonInclude.Include.NON_DEFAULT) Boolean hasOtherData) {
        Field(@Nonnull String elementId, @Nonnull String label, @Nonnull Action rating, @Nullable String note) {
            this(elementId, label, rating, note, null);
        }
    }

    /**
     * Something that staff corrected. The field that contains it can change, for example if a list is locked by now.
     *
     * @param decidedBy  the key of the field that contains it
     * @param elementId  the key of the field in which staff corrected it
     * @param label      the label of the field in which staff corrected it
     * @param removedRow the values of a row that staff removed. A browser cannot restore a row, but add one with these values.
     * @param openParts  the corrected parts of an input that are still open. Empty if its value is not made of parts.
     * @param paths      the corrected data, see {@link DataReviewScope#shownPaths}. Empty if the input has no data key.
     */
    record Proposal(@Nonnull String decidedBy, @Nonnull String elementId, @Nonnull String label, @Nullable Object removedRow,
                    @Nonnull List<DataReviewPart> openParts, @Nonnull List<List<Object>> paths) {
        @Nonnull
        Proposal withDecidedBy(@Nonnull String nextField) {
            return new Proposal(nextField, elementId, label, removedRow, openParts, paths);
        }

        @Nonnull
        Proposal withRemovedRow(@Nonnull Object row) {
            return new Proposal(decidedBy, elementId, label, row, openParts, paths);
        }

        @Nonnull
        Proposal withParts(@Nonnull List<DataReviewPart> nextParts) {
            return new Proposal(decidedBy, elementId, label, removedRow, nextParts, paths);
        }

        @Nonnull
        Proposal withPaths(@Nonnull List<List<Object>> nextPaths) {
            return new Proposal(decidedBy, elementId, label, removedRow, openParts, nextPaths);
        }

        @Nonnull
        private Proposal withRowNames(@Nonnull DataReviewChanges.RowNames names) {
            return new Proposal(names.key(decidedBy), names.key(elementId), label, removedRow,
                    openParts.stream().map(part -> part.row() == null ? part : new DataReviewPart(part.kind(), part.entry(), names.records().getOrDefault(part.row(), part.row()), part.item())).toList(), paths);
        }

        /**
         * What a field has to show so that it can decide, from the corrected data outwards. The records of an array stay changed as
         * long as the form shows anything in it, and the values of a new record stay with it if no list shows the record.
         */
        @Nonnull
        private Stream<List<List<Object>>> pathsOutwards(@Nonnull DataReviewChanges.Work work, @Nonnull Map<String, List<List<Object>>> shownPaths) {
            var records = Stream.concat(
                    paths.stream().filter(path -> path.getLast().equals(DataReviewScope.RECORDS)).map(path -> path.subList(0, path.size() - 1)),
                    paths.stream().flatMap(path -> work.arraysWithNewRecord(path)
                            .filter(array -> shownPaths.values().stream().noneMatch(shown -> shown.contains(DataReviewChanges.append(array, DataReviewScope.RECORDS))))
                            .map(array -> path.subList(0, array.size() + 1)))).toList();
            return Stream.of(paths, records, records.stream().map(path -> path.subList(0, path.size() - 1)).filter(work.orders()::containsKey).toList());
        }

        /**
         * Whether the input that staff corrected still shows the corrected data.
         *
         * @param key        the key of this proposal
         * @param shownPaths see {@link DataReviewScope#shownPaths}
         */
        boolean isShownByItsInput(@Nonnull String key, @Nonnull Map<String, List<List<Object>>> shownPaths) {
            return paths.isEmpty() || DataReviewState.isShownBy(paths, shownPaths.getOrDefault(inputOf(key), List.of()));
        }

        /** Whether the corrected value was in a record that somebody removed since. */
        private boolean isOfRemovedRecord(@Nonnull DataReviewChanges.Work work) {
            return paths.stream().allMatch(path -> !path.contains(DataReviewScope.RECORDS) && work.place(path) == null);
        }
    }

    /**
     * @param staff    whether a staff member or the participant acted
     * @param personId the user ID or the identity ID, see {@code staff}
     * @param note     the comment, which both sides see
     * @param automatic whether a locked field changed as a result of a participant's other edits
     */
    record Entry(int round, @Nonnull String at, boolean staff, @Nonnull String personId, @Nullable String personName,
                 @Nonnull String elementId, @Nonnull String label, @Nonnull Action action, @Nullable String note,
                 @Nonnull List<Change> changes, @Nullable @JsonInclude(JsonInclude.Include.NON_DEFAULT) Boolean automatic) {
        boolean countsAsCorrection() {
            return action == Action.Corrected || action == Action.Changed && !Boolean.TRUE.equals(automatic);
        }

        @Nonnull
        private Entry withRowNames(@Nonnull DataReviewChanges.RowNames names) {
            return new Entry(round, at, staff, personId, personName, names.key(elementId), label, action, note, changes.stream().map(change -> new Change(names.key(change.elementId()),
                    change.label(), names.value(change.elementId(), change.oldValue()), names.value(change.elementId(), change.newValue()), change.oldText(), change.newText())).toList(), automatic);
        }
    }

    /** The texts keep a change readable when a file is deleted or the options of a field change later. */
    record Change(@Nonnull String elementId, @Nonnull String label, @Nullable Object oldValue, @Nullable Object newValue,
                  @Nonnull String oldText, @Nonnull String newText) {
    }

    enum Action {
        Correct("correct", "Korrekt"),
        Corrected("corrected", "Korrigiert"),
        CorrectionNeeded("correction_needed", "Korrektur nötig"),
        NotRated("not_rated", "Nicht bewertet"),
        Changed("changed", "Geändert"),
        /** Only a choice. The history records it as objection or comment. */
        Kept("kept", "Beibehalten"),
        /** The participant agreed to a correction by staff. */
        Agreed("agreed", "Geeint"),
        Objected("objected", "Widersprochen"),
        Commented("commented", "Kommentiert");

        private final String key;
        private final String label;

        Action(@Nonnull String key, @Nonnull String label) {
            this.key = key;
            this.label = label;
        }

        @Nonnull
        @JsonValue
        String key() {
            return key;
        }

        @Nonnull
        String label() {
            return label;
        }

        @Nonnull
        @JsonCreator
        static Action of(@Nonnull String key) {
            return Arrays.stream(values()).filter(action -> action.key.equals(key)).findFirst().orElseThrow();
        }

        /** Staff choose one of these for each field. */
        @Nonnull
        static List<Action> ratings() {
            return List.of(Correct, Corrected, CorrectionNeeded);
        }

        /** The participant chooses one of these for each field that they may change. */
        @Nonnull
        static List<Action> answers() {
            return List.of(Changed, Kept, Agreed);
        }
    }
}
