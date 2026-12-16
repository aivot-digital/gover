package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.models.lib.DiffItem;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.process.dtos.ProcessChangeHistoryDTO;
import de.aivot.prosuna.backend.process.enums.ProcessChangeActorType;
import de.aivot.prosuna.backend.process.enums.ProcessChangeEntityType;
import de.aivot.prosuna.backend.process.enums.ProcessChangeOperation;
import de.aivot.prosuna.backend.process.permissions.ProcessPermissionProvider;
import de.aivot.prosuna.backend.services.DiffService;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.user.repositories.UserRepository;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.persistence.EntityManager;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Reads the change history (Änderungsverlauf) of processes. Viewing it requires the permission to read the process.
 */
@Service
@Transactional(readOnly = true)
public class ProcessChangeHistoryService {
    // Bookkeeping and identifying columns are no changes a modeller made.
    private static final Set<String> HIDDEN_FIELDS = Set.of(
            "id", "process_id", "process_version", "access_key", "created", "updated", "lock_version",
            "version_count", "drafted_version", "published_version"
    );

    // Entries of the requested version and the process itself, whose settings apply to every version.
    private static final String VERSION_SCOPE = "process_id = :processId and (process_version = :processVersion or process_version is null)";

    private static final String CHANGE_COLUMNS = """
            id, change_set_id::text, recorded_at, entity_type, entity_key, process_version, operation, changed_columns::text,
            actor_type, actor_id, request_route, restored_from_change_set_id::text,
            coalesce(row_data ->> 'name', row_data ->> 'internal_title', row_data ->> 'public_title'),
            row_data ->> 'process_node_definition_key', (row_data ->> 'process_node_definition_version')::integer""";

    private final EntityManager entityManager;
    private final PermissionService permissionService;
    private final UserRepository userRepository;

    public ProcessChangeHistoryService(EntityManager entityManager,
                                       PermissionService permissionService,
                                       UserRepository userRepository) {
        this.entityManager = entityManager;
        this.permissionService = permissionService;
        this.userRepository = userRepository;
    }

    /**
     * Lists the change sets of a process version, newest first.
     */
    @Nonnull
    public Page<ProcessChangeHistoryDTO.ChangeSet> listChangeSets(@Nonnull String userId,
                                                                  @Nonnull Integer processId,
                                                                  @Nonnull Integer processVersion,
                                                                  @Nonnull Pageable pageable) throws ResponseException {
        permissionService.requireProcessPermission(userId, processId, ProcessPermissionProvider.PROCESS_DEFINITION_READ);

        var total = ((Number) entityManager
                .createNativeQuery("select count(distinct change_set_id) from process_changes where " + VERSION_SCOPE)
                .setParameter("processId", processId)
                .setParameter("processVersion", processVersion)
                .getSingleResult()).longValue();
        if (total == 0) {
            return Page.empty(pageable);
        }

        @SuppressWarnings("unchecked")
        List<String> changeSetIds = entityManager
                .createNativeQuery("select change_set_id::text from process_changes where " + VERSION_SCOPE +
                        " group by change_set_id order by max(id) desc limit :limit offset :offset")
                .setParameter("processId", processId)
                .setParameter("processVersion", processVersion)
                .setParameter("limit", pageable.getPageSize())
                .setParameter("offset", pageable.getOffset())
                .getResultList();
        if (changeSetIds.isEmpty()) {
            return new PageImpl<>(List.of(), pageable, total);
        }

        @SuppressWarnings("unchecked")
        List<Object[]> rows = entityManager
                .createNativeQuery("select " + CHANGE_COLUMNS + " from process_changes where " + VERSION_SCOPE +
                        " and change_set_id::text in (:changeSetIds) order by id")
                .setParameter("processId", processId)
                .setParameter("processVersion", processVersion)
                .setParameter("changeSetIds", changeSetIds)
                .getResultList();

        var rowsByChangeSet = rows.stream().collect(Collectors.groupingBy(row -> (String) row[1], LinkedHashMap::new, Collectors.toList()));
        var names = userNames(rows.stream().map(row -> (String) row[9]));

        var changeSets = changeSetIds.stream()
                .map(changeSetId -> {
                    var changeSetRows = rowsByChangeSet.get(changeSetId);
                    var first = changeSetRows.getFirst();
                    return new ProcessChangeHistoryDTO.ChangeSet(
                            UUID.fromString(changeSetId),
                            actor(first[8], first[9], first[2], names),
                            (String) first[10],
                            first[11] != null ? UUID.fromString((String) first[11]) : null,
                            changeSetRows.stream().map(ProcessChangeHistoryService::change).toList()
                    );
                })
                .toList();

        return new PageImpl<>(changeSets, pageable, total);
    }

    /**
     * Lists the changes of one change set to a process version, each with the fields it changed.
     */
    @Nonnull
    public List<ProcessChangeHistoryDTO.ChangeDetail> getChangeSet(@Nonnull String userId,
                                                                   @Nonnull Integer processId,
                                                                   @Nonnull Integer processVersion,
                                                                   @Nonnull UUID changeSetId) throws ResponseException {
        permissionService.requireProcessPermission(userId, processId, ProcessPermissionProvider.PROCESS_DEFINITION_READ);

        // The previous entry of the same object holds the state before this change.
        @SuppressWarnings("unchecked")
        List<Object[]> rows = entityManager
                .createNativeQuery("select " + CHANGE_COLUMNS + ", row_data::text, previous_row_data::text " +
                        "from process_changes change " +
                        "left join lateral (select earlier.row_data as previous_row_data from process_changes earlier " +
                        "where earlier.process_id = change.process_id and earlier.entity_type = change.entity_type " +
                        "and earlier.entity_key = change.entity_key and earlier.id < change.id " +
                        "order by earlier.id desc limit 1) previous on true " +
                        "where " + VERSION_SCOPE + " and change_set_id = cast(:changeSetId as uuid) order by id")
                .setParameter("processId", processId)
                .setParameter("processVersion", processVersion)
                .setParameter("changeSetId", changeSetId.toString())
                .getResultList();
        if (rows.isEmpty()) {
            throw ResponseException.notFound();
        }

        return rows.stream()
                .map(row -> {
                    var change = change(row);
                    var current = change.operation() == ProcessChangeOperation.DELETE ? Map.<String, Object>of() : visibleFields((String) row[15]);
                    var previous = change.operation() == ProcessChangeOperation.DELETE ? visibleFields((String) row[15]) : visibleFields((String) row[16]);
                    return new ProcessChangeHistoryDTO.ChangeDetail(change, diff(previous, current));
                })
                .toList();
    }

    /**
     * Lists for each version of a process who changed it last, and who published and revoked it. The state recorded
     * when the change history was introduced names no one.
     */
    @Nonnull
    public List<ProcessChangeHistoryDTO.VersionActors> listVersionActors(@Nonnull String userId,
                                                                         @Nonnull Integer processId) throws ResponseException {
        permissionService.requireProcessPermission(userId, processId, ProcessPermissionProvider.PROCESS_DEFINITION_READ);

        var lastChanges = latestActorPerVersion(processId, "true");
        // Status 1 is Published, status 2 is Revoked (ProcessVersionStatus, stored by its ordinal).
        var published = latestActorPerVersion(processId, "entity_type = 'VERSION' and changed_columns @> '[\"status\"]' and row_data ->> 'status' = '1'");
        var revoked = latestActorPerVersion(processId, "entity_type = 'VERSION' and changed_columns @> '[\"status\"]' and row_data ->> 'status' = '2'");

        var names = userNames(lastChanges.values().stream().map(row -> (String) row[2]));
        names.putAll(userNames(published.values().stream().map(row -> (String) row[2])));
        names.putAll(userNames(revoked.values().stream().map(row -> (String) row[2])));

        return new TreeSet<>(lastChanges.keySet()).stream()
                .map(version -> new ProcessChangeHistoryDTO.VersionActors(
                        version,
                        actorOf(lastChanges.get(version), names),
                        actorOf(published.get(version), names),
                        actorOf(revoked.get(version), names)
                ))
                .toList();
    }

    /**
     * Finds who last changed each of the given processes. Processes the user may not read are left out.
     */
    @Nonnull
    public Map<Integer, ProcessChangeHistoryDTO.Actor> findLatestChanges(@Nonnull String userId,
                                                                         @Nonnull Collection<Integer> processIds) {
        var readableProcessIds = new ArrayList<>(processIds);
        if (!permissionService.hasSystemPermission(userId, ProcessPermissionProvider.PROCESS_DEFINITION_READ)) {
            readableProcessIds.retainAll(permissionService.getProcessesWithPermission(userId, ProcessPermissionProvider.PROCESS_DEFINITION_READ));
        }
        if (readableProcessIds.isEmpty()) {
            return Map.of();
        }

        @SuppressWarnings("unchecked")
        List<Object[]> rows = entityManager
                .createNativeQuery("select distinct on (process_id) process_id, actor_type, actor_id, recorded_at " +
                        "from process_changes where process_id in (:processIds) and operation <> 'BASELINE' " +
                        "order by process_id, id desc")
                .setParameter("processIds", readableProcessIds)
                .getResultList();

        var names = userNames(rows.stream().map(row -> (String) row[2]));
        var result = new LinkedHashMap<Integer, ProcessChangeHistoryDTO.Actor>();
        for (var row : rows) {
            result.put(((Number) row[0]).intValue(), actor(row[1], row[2], row[3], names));
        }
        return result;
    }

    // region Helpers

    /**
     * Returns per version the latest non-baseline entry matching the condition, as {@code [version, actor type,
     * actor ID, recorded at]}.
     */
    @Nonnull
    private Map<Integer, Object[]> latestActorPerVersion(@Nonnull Integer processId, @Nonnull String condition) {
        @SuppressWarnings("unchecked")
        List<Object[]> rows = entityManager
                .createNativeQuery("select distinct on (process_version) process_version, actor_type, actor_id, recorded_at " +
                        "from process_changes where process_id = :processId and process_version is not null " +
                        "and operation <> 'BASELINE' and " + condition + " order by process_version, id desc")
                .setParameter("processId", processId)
                .getResultList();

        var result = new HashMap<Integer, Object[]>();
        for (var row : rows) {
            result.put(((Number) row[0]).intValue(), row);
        }
        return result;
    }

    @Nonnull
    private static ProcessChangeHistoryDTO.Change change(@Nonnull Object[] row) {
        return new ProcessChangeHistoryDTO.Change(
                ((Number) row[0]).longValue(),
                ProcessChangeEntityType.valueOf((String) row[3]),
                (String) row[4],
                row[5] != null ? ((Number) row[5]).intValue() : null,
                ProcessChangeOperation.valueOf((String) row[6]),
                JsonMapperFactory.getInstance().readValue((String) row[7], new TypeReference<List<String>>() {
                }),
                (String) row[12],
                (String) row[13],
                row[14] != null ? ((Number) row[14]).intValue() : null
        );
    }

    @Nullable
    private static ProcessChangeHistoryDTO.Actor actorOf(@Nullable Object[] row, @Nonnull Map<String, String> names) {
        return row != null ? actor(row[1], row[2], row[3], names) : null;
    }

    @Nonnull
    private static ProcessChangeHistoryDTO.Actor actor(@Nonnull Object type,
                                                       @Nullable Object id,
                                                       @Nonnull Object recordedAt,
                                                       @Nonnull Map<String, String> names) {
        var actorType = ProcessChangeActorType.valueOf((String) type);
        var actorId = (String) id;
        return new ProcessChangeHistoryDTO.Actor(
                actorType,
                actorId,
                actorType == ProcessChangeActorType.USER && actorId != null ? names.get(actorId) : null,
                instant(recordedAt)
        );
    }

    @Nonnull
    private static Instant instant(@Nonnull Object value) {
        return switch (value) {
            case Instant instant -> instant;
            case OffsetDateTime offsetDateTime -> offsetDateTime.toInstant();
            case Timestamp timestamp -> timestamp.toInstant();
            default -> throw new IllegalStateException("Unexpected timestamp type " + value.getClass());
        };
    }

    @Nonnull
    private Map<String, String> userNames(@Nonnull Stream<String> userIds) {
        var ids = userIds.filter(Objects::nonNull).collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return new HashMap<>();
        }
        return userRepository.findAllById(ids).stream()
                .collect(Collectors.toMap(UserEntity::getId, UserEntity::getFullName, (first, second) -> first, HashMap::new));
    }

    @Nonnull
    private static Map<String, Object> visibleFields(@Nullable String rowData) {
        if (rowData == null) {
            return Map.of();
        }
        var fields = JsonMapperFactory.getInstance().readValue(rowData, new TypeReference<Map<String, Object>>() {
        });
        fields.keySet().removeAll(HIDDEN_FIELDS);
        return fields;
    }

    @Nonnull
    private static List<DiffItem> diff(@Nonnull Map<String, Object> previous, @Nonnull Map<String, Object> current) {
        return DiffService.createDiff(previous, current).stream()
                // A field that is empty before and after did not change.
                .filter(item -> item.oldValue() != null || item.newValue() != null)
                .toList();
    }

    // endregion
}
