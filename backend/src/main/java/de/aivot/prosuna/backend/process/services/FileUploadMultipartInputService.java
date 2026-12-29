package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.av.services.AVService;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.ComputedElementStates;
import de.aivot.prosuna.backend.elements.models.ComputedElementSubState;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.LayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.FileUploadInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.FileUploadInputElementItem;
import de.aivot.prosuna.backend.elements.models.elements.layout.EffectiveReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.elements.models.input.LiteralAuthoredInputValue;
import de.aivot.prosuna.backend.elements.utils.ElementStreamUtils;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentSetEntity;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Collectors;

@Service
public class FileUploadMultipartInputService {
    public static final String PROCESS_INSTANCE_ATTACHMENT_URI_PREFIX = "process-instance-attachment:";

    private final ProcessInstanceAttachmentService processInstanceAttachmentService;
    private final ProcessInstanceAttachmentSetService processInstanceAttachmentSetService;
    private final AVService avService;

    @Autowired
    public FileUploadMultipartInputService(ProcessInstanceAttachmentService processInstanceAttachmentService,
                                           ProcessInstanceAttachmentSetService processInstanceAttachmentSetService,
                                           AVService avService) {
        this.processInstanceAttachmentService = processInstanceAttachmentService;
        this.processInstanceAttachmentSetService = processInstanceAttachmentSetService;
        this.avService = avService;
    }

    /**
     * Checks the uploaded files before anything is stored for them: the allowed file types, the virus scan and the size
     * limit of the storage provider for attachments. Run it before {@link #normalizeInputs}, and before creating a
     * process instance for the upload, so a rejected file does not leave a failed instance behind.
     */
    public void validateFiles(@Nullable MultipartFile[] files) throws ResponseException {
        avService.testMultipartFiles(files);
        if (files != null) {
            // shortcut: like the virus scan, this also checks files of hidden upload fields that are discarded later;
            // check only stored files if customers get stuck on a file they can no longer remove.
            processInstanceAttachmentService.requireWithinMaxFileSize(Arrays.asList(files));
        }
    }

    /**
     * Stores the uploaded files of the upload fields whose authored value the derivation of the inputs takes, and
     * replaces their transient items with references to the stored attachments. Check the files with
     * {@link #validateFiles} first.
     * <p>
     * Hidden upload fields and upload fields whose value the derivation does not take, such as disabled or technical
     * fields in customer input, store nothing. Their transient items are removed and their files discarded, because
     * the frontend sends them with legitimate submissions as well.
     * <p>
     * The same applies to transient items of upload fields that a dynamic structure no longer contains.
     * <p>
     * For inputs of a task, the files of later updates join the attachment set that the task already has for the data
     * key, and attachments that the task uploaded but its upload fields no longer reference are flagged as removed.
     *
     * @param elementStates the element states of the derivation of {@code inputs}
     */
    @Nonnull
    public NormalizationResult normalizeInputs(@Nonnull BaseElement layout,
                                               @Nonnull AuthoredElementValues inputs,
                                               @Nonnull ComputedElementStates elementStates,
                                               @Nullable MultipartFile[] files,
                                               @Nullable List<String> fileUris,
                                               @Nonnull Long processInstanceId,
                                               @Nullable Long processInstanceTaskId,
                                               @Nullable String uploadedByUserId) throws ResponseException {
        return normalizeInputs(layout, inputs, elementStates, files, fileUris, processInstanceId, processInstanceTaskId, uploadedByUserId, null);
    }

    /**
     * Stores the files like the method above, but new files in a row of the trusted data join the attachment group that
     * the files of this row already have, because a task view can show the row under another ID than the original form.
     *
     * @param trustedData the data of the view from stable sources, without values that its user saved, or {@code null}
     *                    to group new files by the row IDs of the inputs
     */
    @Nonnull
    public NormalizationResult normalizeInputs(@Nonnull BaseElement layout,
                                               @Nonnull AuthoredElementValues inputs,
                                               @Nonnull ComputedElementStates elementStates,
                                               @Nullable MultipartFile[] files,
                                               @Nullable List<String> fileUris,
                                               @Nonnull Long processInstanceId,
                                               @Nullable Long processInstanceTaskId,
                                               @Nullable String uploadedByUserId,
                                               @Nullable AuthoredElementValues trustedData) throws ResponseException {
        return normalizeInputs(layout, inputs, elementStates, files, fileUris, processInstanceId, processInstanceTaskId, uploadedByUserId, new LinkedHashMap<>(), new LinkedHashMap<>(),
                // Only new files need a group.
                files == null || files.length == 0 || trustedData == null ? Map.of()
                        : findStoredGroups(ElementStreamUtils.collectRuntimeInputs(layout, elementStates), trustedData, processInstanceId));
    }

    @Nonnull
    private NormalizationResult normalizeInputs(@Nonnull BaseElement layout,
                                                @Nonnull AuthoredElementValues inputs,
                                                @Nonnull ComputedElementStates elementStates,
                                                @Nullable MultipartFile[] files,
                                                @Nullable List<String> fileUris,
                                                @Nonnull Long processInstanceId,
                                                @Nullable Long processInstanceTaskId,
                                                @Nullable String uploadedByUserId,
                                                @Nonnull Map<String, ProcessInstanceAttachmentSetEntity> attachmentSetsByDataKey,
                                                @Nonnull Map<String, Integer> nextAttachmentPositionsByDataKey,
                                                @Nonnull Map<RowFiles, String> storedGroups) throws ResponseException {
        var remainingFiles = new LinkedList<MultipartFile>();
        if (files != null) {
            remainingFiles.addAll(Arrays.asList(files));
        }

        var filesByUri = buildFilesByUri(files, fileUris);
        var normalizedInputs = inputs.clone();
        var createdAttachments = new LinkedList<ProcessInstanceAttachmentEntity>();
        var createdFileItems = new LinkedList<FileUploadInputElementItem>();
        var skippedFileItems = new LinkedList<FileUploadInputElementItem>();
        var referencedAttachmentKeys = new HashSet<UUID>();
        var attachmentPositions = new HashMap<UUID, Integer>();

        normalizeElement(
                layout,
                normalizedInputs,
                elementStates,
                remainingFiles,
                filesByUri,
                processInstanceId,
                processInstanceTaskId,
                uploadedByUserId,
                createdAttachments,
                createdFileItems,
                skippedFileItems,
                attachmentSetsByDataKey,
                nextAttachmentPositionsByDataKey,
                referencedAttachmentKeys,
                attachmentPositions,
                storedGroups,
                null,
                false
        );

        var runtimeInputs = ElementStreamUtils.collectRuntimeInputs(layout, elementStates);
        var hasDynamicStructure = ElementStreamUtils.hasDynamicStructure(layout);
        if (hasDynamicStructure) {
            skipUnknownUploads(runtimeInputs.getChildren(), normalizedInputs, skippedFileItems, referencedAttachmentKeys);
        }

        // Discard the files of skipped upload fields only after the stored fields took theirs, so a skipped field
        // cannot claim a file that a stored field matches by name and size.
        discardSkippedFiles(skippedFileItems, remainingFiles, filesByUri);

        if (!remainingFiles.isEmpty()) {
            throw ResponseException.badRequest("Es wurden Dateien übertragen, die keinem Anlagen-Feld zugeordnet werden konnten.");
        }

        if (processInstanceTaskId != null) {
            var attachmentSetIds = findUploadAttachmentSetIds(runtimeInputs, processInstanceId, processInstanceTaskId);
            if (hasDynamicStructure) {
                attachmentSetIds.addAll(findUnknownUploadAttachmentSetIds(attachmentSetIds, processInstanceId, processInstanceTaskId, uploadedByUserId));
            }
            // Only the task's own uploads are flagged: documents of other tasks, e.g. submitted with a form, stay in
            // the instance when an upload field of this task no longer references them.
            processInstanceAttachmentService.updateRemovedUploadsOfTask(processInstanceTaskId, attachmentSetIds, referencedAttachmentKeys, attachmentPositions);
        }

        return new NormalizationResult(
                normalizedInputs,
                List.copyOf(createdAttachments),
                List.copyOf(createdFileItems)
        );
    }

    private void normalizeElement(@Nonnull BaseElement element,
                                  @Nonnull AuthoredElementValues values,
                                  @Nonnull ComputedElementStates elementStates,
                                  @Nonnull List<MultipartFile> remainingFiles,
                                  @Nonnull Map<String, Deque<MultipartFile>> filesByUri,
                                  @Nonnull Long processInstanceId,
                                  @Nullable Long processInstanceTaskId,
                                  @Nullable String uploadedByUserId,
                                  @Nonnull List<ProcessInstanceAttachmentEntity> createdAttachments,
                                  @Nonnull List<FileUploadInputElementItem> createdFileItems,
                                  @Nonnull List<FileUploadInputElementItem> skippedFileItems,
                                  @Nonnull Map<String, ProcessInstanceAttachmentSetEntity> attachmentSetsByDataKey,
                                  @Nonnull Map<String, Integer> nextAttachmentPositionsByDataKey,
                                  @Nonnull Set<UUID> referencedAttachmentKeys,
                                  @Nonnull Map<UUID, Integer> attachmentPositions,
                                  @Nonnull Map<RowFiles, String> storedGroups,
                                  @Nullable String attachmentGroup,
                                  boolean hasMissingAttachmentGroupPart) throws ResponseException {
        if (element instanceof FileUploadInputElement fileUploadElement) {
            if (!values.containsKey(fileUploadElement.getId())) {
                return;
            }

            var authoredValue = values.get(fileUploadElement.getId());
            if (!(authoredValue instanceof LiteralAuthoredInputValue literal)) {
                return;
            }

            var elementState = elementStates.get(fileUploadElement.getId());
            if (elementState == null || !elementState.isAuthoredValueAdopted()) {
                skipFileUploadValue(fileUploadElement, values, literal.value(), skippedFileItems, referencedAttachmentKeys);
                return;
            }

            // Name and group the files by the dynamic structure of the field, as the submitted data does.
            var runtimeElement = elementState.getOverride() instanceof FileUploadInputElement override
                    ? override
                    : fileUploadElement;

            values.putLiteral(
                    fileUploadElement.getId(),
                    normalizeFileUploadValue(
                            runtimeElement,
                            literal.value(),
                            remainingFiles,
                            filesByUri,
                            processInstanceId,
                            processInstanceTaskId,
                            uploadedByUserId,
                            createdAttachments,
                            createdFileItems,
                            attachmentSetsByDataKey,
                            nextAttachmentPositionsByDataKey,
                            referencedAttachmentKeys,
                            attachmentPositions,
                            resolveStoredGroup(attachmentGroup, fileUploadElement.getId(), storedGroups, processInstanceTaskId),
                            hasMissingAttachmentGroupPart
                    )
            );
            return;
        }

        if (element instanceof ReplicatingContainerLayoutElement replicatingContainer) {
            var rawValue = values.getLiteral(replicatingContainer.getId());
            if (!(rawValue instanceof List<?> rawRows)) {
                return;
            }

            // Rows of a container whose value the derivation does not take have no states, so their upload fields are
            // skipped as well.
            var containerState = elementStates.get(replicatingContainer.getId());
            var rowStates = containerState != null && containerState.isAuthoredValueAdopted()
                    ? containerState.getSubStates()
                    : null;

            var normalizedRows = new ArrayList<>(rawRows.size());
            for (var rowIndex = 0; rowIndex < rawRows.size(); rowIndex++) {
                var rawRow = rawRows.get(rowIndex);
                var rowValue = resolveReplicatingContainerRowValue(rawRow);
                if (rowValue == null) {
                    normalizedRows.add(rawRow);
                    continue;
                }

                var rowValues = rowValue.getValues() != null ? rowValue.getValues() : new AuthoredElementValues();
                var rowId = StringUtils.toNullableTrimmedString(rowValue.getId());
                var childAttachmentGroup = appendAttachmentGroup(attachmentGroup, rowId);
                var childHasMissingAttachmentGroupPart = hasMissingAttachmentGroupPart || rowId == null;
                var rowElementStates = resolveRowElementStates(rowStates, rowIndex, rowValue.getId());
                for (var child : ElementStreamUtils.findRuntimeChildren(replicatingContainer, elementStates)) {
                    normalizeElement(
                            child,
                            rowValues,
                            rowElementStates,
                            remainingFiles,
                            filesByUri,
                            processInstanceId,
                            processInstanceTaskId,
                            uploadedByUserId,
                            createdAttachments,
                            createdFileItems,
                            skippedFileItems,
                            attachmentSetsByDataKey,
                            nextAttachmentPositionsByDataKey,
                            referencedAttachmentKeys,
                            attachmentPositions,
                            storedGroups,
                            childAttachmentGroup,
                            childHasMissingAttachmentGroupPart
                    );
                }
                normalizedRows.add(rowValue.setValues(rowValues));
            }

            values.putLiteral(replicatingContainer.getId(), normalizedRows);
            return;
        }

        if (element instanceof LayoutElement<?>) {
            for (var child : ElementStreamUtils.findRuntimeChildren(element, elementStates)) {
                normalizeElement(
                        child,
                        values,
                        elementStates,
                        remainingFiles,
                        filesByUri,
                        processInstanceId,
                        processInstanceTaskId,
                        uploadedByUserId,
                        createdAttachments,
                        createdFileItems,
                        skippedFileItems,
                        attachmentSetsByDataKey,
                        nextAttachmentPositionsByDataKey,
                        referencedAttachmentKeys,
                        attachmentPositions,
                        storedGroups,
                        attachmentGroup,
                        hasMissingAttachmentGroupPart
                );
            }
        }
    }

    /** The files of a row, named by the group that its row IDs give, or only those in one of its upload fields. */
    private record RowFiles(@Nonnull String rowGroup, @Nullable String fieldId) {
    }

    /** Returns the groups that the stored files in the rows of the values belong to. */
    @Nonnull
    private Map<RowFiles, String> findStoredGroups(@Nonnull BaseElement layout,
                                                      @Nonnull AuthoredElementValues values,
                                                      @Nonnull Long processInstanceId) {
        var storedGroups = new HashMap<RowFiles, String>();
        var groupsByKey = processInstanceAttachmentService.findGroups(processInstanceId, findReferencedAttachmentKeys(layout, values));
        collectStoredGroups(layout, values, null, groupsByKey, storedGroups);
        return storedGroups;
    }

    private void collectStoredGroups(@Nonnull BaseElement element,
                                          @Nonnull AuthoredElementValues values,
                                          @Nullable String rowGroup,
                                          @Nonnull Map<UUID, String> groupsByKey,
                                          @Nonnull Map<RowFiles, String> storedGroups) {
        if (element instanceof FileUploadInputElement) {
            if (rowGroup != null) {
                findReferencedAttachmentKeys(element, values).stream()
                        .map(groupsByKey::get)
                        .filter(Objects::nonNull)
                        .findFirst()
                        .ifPresent(group -> {
                            storedGroups.putIfAbsent(new RowFiles(rowGroup, element.getId()), group);
                            storedGroups.putIfAbsent(new RowFiles(rowGroup, null), group);
                        });
            }
        } else if (element instanceof ReplicatingContainerLayoutElement replicatingContainer) {
            if (!(values.getLiteral(replicatingContainer.getId()) instanceof List<?> rawRows)) {
                return;
            }
            for (var rawRow : rawRows) {
                var row = resolveReplicatingContainerRowValue(rawRow);
                var rowId = row == null ? null : StringUtils.toNullableTrimmedString(row.getId());
                if (rowId == null || row.getValues() == null) {
                    continue;
                }
                var childRowGroup = appendAttachmentGroup(rowGroup, rowId);
                for (var child : replicatingContainer.getRowChildren(rowId)) {
                    collectStoredGroups(child, row.getValues(), childRowGroup, groupsByKey, storedGroups);
                }
                // The group of a nested row starts with the group of the row around it, which may have no own files.
                var storedGroup = storedGroups.get(new RowFiles(childRowGroup, null));
                if (rowGroup != null && storedGroup != null && storedGroup.contains("/")) {
                    storedGroups.putIfAbsent(new RowFiles(rowGroup, null), storedGroup.substring(0, storedGroup.lastIndexOf('/')));
                }
            }
        } else if (element instanceof LayoutElement<?> layoutElement) {
            for (var child : layoutElement.getChildren()) {
                collectStoredGroups(child, values, rowGroup, groupsByKey, storedGroups);
            }
        }
    }

    /**
     * Returns the group that the files of the field already have, or else those of its row. For a row without stored
     * files, only the part of the group that stands for a row around it is replaced.
     */
    @Nullable
    private static String resolveStoredGroup(@Nullable String group,
                                             @Nullable String fieldId,
                                             @Nonnull Map<RowFiles, String> storedGroups,
                                             @Nullable Long processInstanceTaskId) {
        if (group == null) {
            return null;
        }
        var storedGroup = storedGroups.getOrDefault(new RowFiles(group, fieldId), storedGroups.get(new RowFiles(group, null)));
        if (storedGroup != null) {
            return storedGroup;
        }
        var end = group.lastIndexOf('/');
        var newGroup = end < 0
                ? group
                : resolveStoredGroup(group.substring(0, end), null, storedGroups, processInstanceTaskId) + group.substring(end);
        // Tasks can give their rows the same IDs, and an export would mix the files of both rows.
        return storedGroups.containsValue(newGroup) ? newGroup + "-" + processInstanceTaskId : newGroup;
    }

    /**
     * Rejects values with a file that was not stored. Storing the files can change values such as the file names, and
     * an upload field that only appears through this change could not store its file. Fields that do not take their
     * submitted value are left out: older process data can contain such a file, and nobody could replace it there.
     *
     * @param derived the data that were derived after the files were stored
     */
    public static void requireStoredFiles(@Nonnull DerivedRuntimeElementData derived) throws ResponseException {
        requireStoredFiles(derived.getEffectiveValues(), derived.getElementStates());
    }

    private static void requireStoredFiles(@Nonnull Map<String, Object> effectiveValues,
                                           @Nonnull ComputedElementStates elementStates) throws ResponseException {
        for (var entry : effectiveValues.entrySet()) {
            var state = elementStates.get(entry.getKey());
            if (state == null || !state.isAuthoredValueAdopted() || !(entry.getValue() instanceof List<?> items)) {
                continue;
            }
            for (var index = 0; index < items.size(); index++) {
                if (items.get(index) instanceof FileUploadInputElementItem file && requiresUpload(file)) {
                    throw ResponseException.badRequest("Die Datei „%s“ wurde noch nicht gespeichert. Prüfen Sie Ihre Angaben und laden Sie die Datei erneut hoch.",
                            resolveDisplayName(file));
                }
                if (items.get(index) instanceof EffectiveReplicatingContainerLayoutElementValue row && row.getValues() != null) {
                    requireStoredFiles(row.getValues(), state.getSubStates().get(index).getStates());
                }
            }
        }
    }

    /**
     * Removes the transient items of an upload field whose value the derivation does not take, so the inputs keep no
     * reference to a file that is not stored. Items of attachments stored before stay unchanged and remain referenced.
     */
    private void skipFileUploadValue(@Nonnull FileUploadInputElement element,
                                     @Nonnull AuthoredElementValues values,
                                     @Nullable Object rawValue,
                                     @Nonnull List<FileUploadInputElementItem> skippedFileItems,
                                     @Nonnull Set<UUID> referencedAttachmentKeys) {
        var items = FileUploadInputElement._formatValue(rawValue);
        if (items == null) {
            return;
        }

        for (var item : items) {
            var attachmentKey = parseAttachmentKey(item.getUri());
            if (attachmentKey != null) {
                referencedAttachmentKeys.add(attachmentKey);
            }
        }

        if (items.stream().noneMatch(FileUploadMultipartInputService::requiresUpload)) {
            return;
        }

        var keptItems = new ArrayList<Map<String, Object>>(items.size());
        for (var item : items) {
            if (requiresUpload(item)) {
                skippedFileItems.add(item);
            } else {
                keptItems.add(createFileUploadItemMap(item));
            }
        }

        if (keptItems.isEmpty()) {
            values.remove(element.getId());
        } else {
            values.putLiteral(element.getId(), keptItems);
        }
    }

    /**
     * Skips the upload fields that the dynamic structures of the layout no longer contain, although the inputs still have
     * values for them. Nothing tells the type of these values, so only the URIs of the items identify files.
     *
     * @param inputs the inputs that the layout or the row contains
     */
    private void skipUnknownUploads(@Nonnull List<BaseFormElement> inputs,
                                    @Nonnull AuthoredElementValues values,
                                    @Nonnull List<FileUploadInputElementItem> skippedFileItems,
                                    @Nonnull Set<UUID> referencedAttachmentKeys) {
        for (var id : List.copyOf(values.keySet())) {
            var input = inputs.stream().filter(candidate -> candidate.getId().equals(id)).findFirst().orElse(null);
            if (!(values.getLiteral(id) instanceof List<?> items) || input != null && !(input instanceof ReplicatingContainerLayoutElement)) {
                continue;
            }
            if (input == null && items.stream().anyMatch(item -> item instanceof Map<?, ?> file && file.get("uri") instanceof String uri
                    && (uri.startsWith("blob:") || parseAttachmentKey(uri) != null))) {
                var upload = new FileUploadInputElement();
                upload.setId(id);
                skipFileUploadValue(upload, values, items, skippedFileItems, referencedAttachmentKeys);
                continue;
            }

            var rows = new ArrayList<Object>(items);
            rows.replaceAll(item -> {
                if (item instanceof ReplicatingContainerLayoutElementValue || item instanceof Map<?, ?> map && map.get("values") instanceof Map<?, ?>) {
                    var row = resolveReplicatingContainerRowValue(item);
                    if (row != null && row.getValues() != null) {
                        skipUnknownUploads(input instanceof ReplicatingContainerLayoutElement list ? list.getRowChildren(row.getId()) : List.of(),
                                row.getValues(), skippedFileItems, referencedAttachmentKeys);
                        return row;
                    }
                }
                return item;
            });
            values.putLiteral(id, rows);
        }
    }

    @Nullable
    private Object normalizeFileUploadValue(@Nonnull FileUploadInputElement element,
                                            @Nullable Object rawValue,
                                            @Nonnull List<MultipartFile> remainingFiles,
                                            @Nonnull Map<String, Deque<MultipartFile>> filesByUri,
                                            @Nonnull Long processInstanceId,
                                            @Nullable Long processInstanceTaskId,
                                            @Nullable String uploadedByUserId,
                                            @Nonnull List<ProcessInstanceAttachmentEntity> createdAttachments,
                                            @Nonnull List<FileUploadInputElementItem> createdFileItems,
                                            @Nonnull Map<String, ProcessInstanceAttachmentSetEntity> attachmentSetsByDataKey,
                                            @Nonnull Map<String, Integer> nextAttachmentPositionsByDataKey,
                                            @Nonnull Set<UUID> referencedAttachmentKeys,
                                            @Nonnull Map<UUID, Integer> attachmentPositions,
                                            @Nullable String attachmentGroup,
                                            boolean hasMissingAttachmentGroupPart) throws ResponseException {
        var items = FileUploadInputElement._formatValue(rawValue);
        if (items == null) {
            return rawValue;
        }

        var attachmentSetDataKey = resolveAttachmentSetDataKey(element);
        var normalizedItems = new ArrayList<Map<String, Object>>(items.size());
        var configuredSubmittedFileName = StringUtils.toNullableTrimmedString(element.getSubmittedFileName());
        var usedFileNames = new HashSet<String>();
        for (var item : items) {
            if (!requiresUpload(item)) {
                usedFileNames.add(item.getName());
            }
        }

        for (var itemIndex = 0; itemIndex < items.size(); itemIndex++) {
            var item = items.get(itemIndex);
            var itemPosition = nextAttachmentPositionsByDataKey.getOrDefault(attachmentSetDataKey, 1);
            nextAttachmentPositionsByDataKey.put(attachmentSetDataKey, itemPosition + 1);

            if (!requiresUpload(item)) {
                var attachmentKey = parseAttachmentKey(item.getUri());
                if (attachmentKey != null) {
                    referencedAttachmentKeys.add(attachmentKey);
                    attachmentPositions.put(attachmentKey, itemPosition);
                }

                normalizedItems.add(createFileUploadItemMap(
                        item.getName(),
                        item.getOriginalFileName(),
                        item.getUri(),
                        item.getSize()
                ));
                continue;
            }

            if (hasMissingAttachmentGroupPart) {
                throw ResponseException.badRequest(
                        "Für das Anlagen-Feld „%s“ fehlt eine ID des Listeneintrags.",
                        describeUploadElement(element)
                );
            }

            var multipartFile = resolveMultipartFile(item, remainingFiles, filesByUri);
            var originalFileName = resolveOriginalFileName(item, multipartFile);
            validateFileMatchesInput(item, multipartFile, originalFileName);

            if (configuredSubmittedFileName == null) {
                throw ResponseException.badRequest(
                        "Für das Anlagen-Feld „%s“ muss ein Dateiname bei Übermittlung konfiguriert sein.",
                        describeUploadElement(element)
                );
            }

            var fileNumber = itemIndex + 1;
            var finalFileName = resolveConfiguredSubmittedFileName(
                    element,
                    configuredSubmittedFileName,
                    originalFileName,
                    resolveFileNameIndices(element, fileNumber)
            );
            // Stored uploads keep their names, so after a removal the number of the position can already be taken.
            // Nobody could tell two files with the same name apart.
            while (Boolean.TRUE.equals(element.getIsMultifile()) && usedFileNames.contains(finalFileName)) {
                fileNumber++;
                finalFileName = resolveConfiguredSubmittedFileName(
                        element,
                        configuredSubmittedFileName,
                        originalFileName,
                        resolveFileNameIndices(element, fileNumber)
                );
            }
            usedFileNames.add(finalFileName);

            byte[] fileBytes;
            try {
                fileBytes = multipartFile.getBytes();
            } catch (IOException e) {
                throw ResponseException.internalServerError(e, "Fehler beim Lesen der hochgeladenen Datei.");
            }

            var attachment = ProcessInstanceAttachmentEntity
                    .of(finalFileName, originalFileName, attachmentGroup, itemPosition, processInstanceId, processInstanceTaskId, fileBytes)
                    .setUploadedByUserId(uploadedByUserId);

            var attachmentSet = resolveAttachmentSet(element, attachmentSetDataKey, processInstanceId, processInstanceTaskId, attachmentSetsByDataKey);
            attachment.setAttachmentSetId(attachmentSet.getId());

            processInstanceAttachmentService.deleteFileAfterRollback(attachment);
            var createdAttachment = processInstanceAttachmentService.create(attachment);
            createdAttachments.add(createdAttachment);
            referencedAttachmentKeys.add(createdAttachment.getKey());

            var fileItem = buildAttachmentItem(createdAttachment, multipartFile.getSize());
            createdFileItems.add(fileItem);
            normalizedItems.add(createFileUploadItemMap(fileItem));
        }

        return normalizedItems;
    }

    @Nonnull
    private ProcessInstanceAttachmentSetEntity resolveAttachmentSet(@Nonnull FileUploadInputElement element,
                                                                    @Nonnull String dataKey,
                                                                    @Nonnull Long processInstanceId,
                                                                    @Nullable Long processInstanceTaskId,
                                                                    @Nonnull Map<String, ProcessInstanceAttachmentSetEntity> attachmentSetsByDataKey) throws ResponseException {
        var attachmentSet = attachmentSetsByDataKey.get(dataKey);
        if (attachmentSet != null) {
            return attachmentSet;
        }

        // Each update of a task view stores only its new files, so they join the set of the earlier updates.
        if (processInstanceTaskId != null) {
            var existingAttachmentSet = processInstanceAttachmentSetService
                    .retrieveLatestByProcessInstanceIdAndTaskIdAndDataKey(processInstanceId, processInstanceTaskId, dataKey);
            if (existingAttachmentSet.isPresent()) {
                attachmentSetsByDataKey.put(dataKey, existingAttachmentSet.get());
                return existingAttachmentSet.get();
            }
        }

        attachmentSet = processInstanceAttachmentSetService.create(
                new ProcessInstanceAttachmentSetEntity()
                        .setName(resolveAttachmentSetName(element, dataKey))
                        .setDataKey(dataKey)
                        .setProcessInstanceId(processInstanceId)
                        .setProcessInstanceTaskId(processInstanceTaskId)
        );
        attachmentSetsByDataKey.put(dataKey, attachmentSet);
        return attachmentSet;
    }

    /**
     * Settles the attachments when a task replaces values of its instance. Attachments that only the earlier values
     * reference are hidden from later steps but retained, also those of other tasks. The task's own uploads follow the
     * new values, even if the last inputs still contain files of fields that the task did not take. This covers all
     * attachment sets of the task, because a dynamic structure may no longer contain the field of an earlier upload.
     *
     * @param earlierKeys the keys that the replaced values reference
     * @param currentKeys the keys that the new values reference
     */
    public void replaceAttachments(@Nonnull Long processInstanceId,
                                   @Nonnull Long processInstanceTaskId,
                                   @Nonnull Set<UUID> earlierKeys,
                                   @Nonnull Set<UUID> currentKeys) {
        processInstanceAttachmentService.updateRemovedUploadsOfTask(
                processInstanceTaskId,
                processInstanceAttachmentSetService
                        .findAllByProcessInstanceIdAndTaskId(processInstanceId, processInstanceTaskId)
                        .stream()
                        .map(ProcessInstanceAttachmentSetEntity::getId)
                        .toList(),
                currentKeys,
                Map.of()
        );
        processInstanceAttachmentService.replace(processInstanceId, earlierKeys
                .stream()
                .filter(key -> !currentKeys.contains(key))
                .toList());
    }

    /**
     * Adapts the uploads of a task to the output of its form when the form completes the task. A file whose field
     * disappeared stays with a draft, so that it is there when the field comes back, but later steps must not find it.
     * A file whose field has another data key by now joins the attachment set of this key.
     *
     * @param inputs  the last inputs, which can still reference the files of fields that disappeared
     * @param derived the data that the form derives from these inputs
     * @param result  the result of the task, which can keep files in its own way
     */
    public void settleUploads(@Nonnull BaseElement layout,
                              @Nonnull AuthoredElementValues inputs,
                              @Nonnull DerivedRuntimeElementData derived,
                              @Nonnull ProcessNodeExecutionResultTaskCompleted result,
                              @Nonnull Long processInstanceId,
                              @Nonnull Long processInstanceTaskId) throws ResponseException {
        var removedKeys = findAttachmentKeys(toJsonValue(inputs));
        if (removedKeys.isEmpty()) {
            return;
        }
        removedKeys.removeAll(findAttachmentKeys(toJsonValue(derived.getEffectiveValues())));
        removedKeys.removeAll(findAttachmentKeys(toJsonValue(result.getNodeData())));
        removedKeys.removeAll(findAttachmentKeys(toJsonValue(result.getProcessData())));

        var uploadFields = new LinkedHashMap<UUID, List<FileUploadInputElement>>();
        collectUploadFields(ElementStreamUtils.collectRuntimeInputs(layout, derived.getElementStates()).getChildren(),
                toJsonValue(derived.getEffectiveValues()), uploadFields);
        var dataKeysBySetId = processInstanceAttachmentSetService
                .findAllByProcessInstanceIdAndTaskId(processInstanceId, processInstanceTaskId)
                .stream()
                .collect(Collectors.toMap(ProcessInstanceAttachmentSetEntity::getId, ProcessInstanceAttachmentSetEntity::getDataKey));
        var attachmentSetIds = new HashMap<UUID, Integer>();
        var attachmentSetsByDataKey = new HashMap<String, ProcessInstanceAttachmentSetEntity>();
        for (var attachment : processInstanceAttachmentService.findAllUploadsOfTask(processInstanceTaskId, dataKeysBySetId.keySet())) {
            FileUploadInputElement field = null;
            for (var candidate : uploadFields.getOrDefault(attachment.getKey(), List.of())) {
                if (resolveAttachmentSetDataKey(candidate).equals(dataKeysBySetId.get(attachment.getAttachmentSetId()))) {
                    field = null;
                    break;
                }
                field = field == null ? candidate : field;
            }
            if (field != null) {
                attachmentSetIds.put(attachment.getKey(), resolveAttachmentSet(field, resolveAttachmentSetDataKey(field),
                        processInstanceId, processInstanceTaskId, attachmentSetsByDataKey).getId());
            }
        }
        processInstanceAttachmentService.settleUploadsOfTask(processInstanceId, processInstanceTaskId, removedKeys, attachmentSetIds);
    }

    @Nullable
    private static Object toJsonValue(@Nullable Object value) {
        return JsonMapperFactory.getInstance().convertValue(value, Object.class);
    }

    /** Finds the upload fields that reference each attachment in the effective values, which are given as JSON. */
    private static void collectUploadFields(@Nonnull List<BaseFormElement> inputs,
                                            @Nullable Object values,
                                            @Nonnull Map<UUID, List<FileUploadInputElement>> uploadFields) {
        if (!(values instanceof Map<?, ?> valuesById)) {
            return;
        }
        for (var input : inputs) {
            if (input instanceof FileUploadInputElement upload) {
                findAttachmentKeys(valuesById.get(upload.getId()))
                        .forEach(key -> uploadFields.computeIfAbsent(key, ignored -> new ArrayList<>()).add(upload));
            } else if (input instanceof ReplicatingContainerLayoutElement list && valuesById.get(list.getId()) instanceof List<?> rows) {
                for (var row : rows) {
                    if (row instanceof Map<?, ?> rowMap) {
                        collectUploadFields(list.getRowChildren(rowMap.get("id") instanceof String id ? id : null), rowMap.get("values"), uploadFields);
                    }
                }
            }
        }
    }

    /**
     * Returns the keys of the stored attachments that the upload fields of the task view may remove. These are the
     * task's own uploads, which are flagged once its inputs no longer reference them. Documents of other tasks stay
     * protected.
     *
     * @param layout with a dynamic structure, the {@link ElementStreamUtils#collectRuntimeInputs runtime inputs} of the
     *               layout, because the structure can contain other upload fields. The same applies to the other methods
     *               that only take the layout.
     */
    @Nonnull
    public List<UUID> findRemovableAttachmentKeys(@Nonnull BaseElement layout,
                                                  @Nonnull Long processInstanceId,
                                                  @Nonnull Long processInstanceTaskId) throws ResponseException {
        return processInstanceAttachmentService
                .findAllUploadsOfTask(processInstanceTaskId, findUploadAttachmentSetIds(layout, processInstanceId, processInstanceTaskId))
                .stream()
                .map(ProcessInstanceAttachmentEntity::getKey)
                .toList();
    }

    /**
     * Returns the keys of the stored attachments that the upload fields of a customer task view may reference: those
     * that the trusted data of the view references and the uploads of customers in the task. Uploads flagged as removed
     * count as well, because the upload fields may reference them again. References in values that a customer submitted
     * or saved grant nothing by themselves, so they have to be checked against these keys.
     *
     * @param trustedData the data of the view from stable sources, without values the customer saved
     */
    @Nonnull
    public Set<UUID> findAuthorizedAttachmentKeys(@Nonnull BaseElement layout,
                                                  @Nonnull AuthoredElementValues trustedData,
                                                  @Nonnull Long processInstanceId,
                                                  @Nonnull Long processInstanceTaskId) throws ResponseException {
        var attachmentKeys = findReferencedAttachmentKeys(layout, trustedData);
        processInstanceAttachmentService
                .findAllUploadsOfTaskIncludingRemoved(processInstanceTaskId, findUploadAttachmentSetIds(layout, processInstanceId, processInstanceTaskId))
                .stream()
                // Staff can work on the same task, and their internal files can be in a set with the same data key.
                .filter(attachment -> attachment.getUploadedByUserId() == null)
                .forEach(attachment -> attachmentKeys.add(attachment.getKey()));
        return attachmentKeys;
    }

    /**
     * Returns the keys of the stored attachments that the values of the upload fields of the layout reference,
     * including upload fields in the rows of replicating containers.
     */
    @Nonnull
    public Set<UUID> findReferencedAttachmentKeys(@Nonnull BaseElement layout,
                                                  @Nonnull AuthoredElementValues values) {
        return findReferencedAttachmentKeys(layout, values, upload -> true);
    }

    /** @param filter decides which upload fields count */
    @Nonnull
    public Set<UUID> findReferencedAttachmentKeys(@Nonnull BaseElement layout,
                                                  @Nonnull AuthoredElementValues values,
                                                  @Nonnull Predicate<FileUploadInputElement> filter) {
        var attachmentKeys = new HashSet<UUID>();
        collectReferencedAttachmentKeys(layout, values, filter, attachmentKeys);
        return attachmentKeys;
    }

    private void collectReferencedAttachmentKeys(@Nonnull BaseElement element,
                                                 @Nonnull AuthoredElementValues values,
                                                 @Nonnull Predicate<FileUploadInputElement> filter,
                                                 @Nonnull Set<UUID> attachmentKeys) {
        if (element instanceof FileUploadInputElement fileUploadElement) {
            if (!filter.test(fileUploadElement)) {
                return;
            }
            var items = FileUploadInputElement._formatValue(values.getLiteral(fileUploadElement.getId()));
            if (items != null) {
                for (var item : items) {
                    var attachmentKey = parseAttachmentKey(item.getUri());
                    if (attachmentKey != null) {
                        attachmentKeys.add(attachmentKey);
                    }
                }
            }
            return;
        }

        if (element instanceof ReplicatingContainerLayoutElement replicatingContainer) {
            if (values.getLiteral(replicatingContainer.getId()) instanceof List<?> rawRows) {
                for (var rawRow : rawRows) {
                    var rowValue = resolveReplicatingContainerRowValue(rawRow);
                    if (rowValue == null || rowValue.getValues() == null) {
                        continue;
                    }
                    for (var child : replicatingContainer.getRowChildren(rowValue.getId())) {
                        collectReferencedAttachmentKeys(child, rowValue.getValues(), filter, attachmentKeys);
                    }
                }
            }
            return;
        }

        if (element instanceof LayoutElement<?> layoutElement) {
            for (var child : layoutElement.getChildren()) {
                collectReferencedAttachmentKeys(child, values, filter, attachmentKeys);
            }
        }
    }

    @Nonnull
    private List<Integer> findUploadAttachmentSetIds(@Nonnull BaseElement layout,
                                                     @Nonnull Long processInstanceId,
                                                     @Nonnull Long processInstanceTaskId) throws ResponseException {
        var dataKeys = new HashSet<String>();
        collectAttachmentSetDataKeys(layout, dataKeys);
        if (dataKeys.isEmpty()) {
            return new ArrayList<>();
        }

        return processInstanceAttachmentSetService
                .findAllByProcessInstanceIdAndTaskId(processInstanceId, processInstanceTaskId)
                .stream()
                .filter(attachmentSet -> dataKeys.contains(attachmentSet.getDataKey()))
                .map(ProcessInstanceAttachmentSetEntity::getId)
                .collect(Collectors.toCollection(ArrayList::new));
    }

    /**
     * Finds the other attachment sets of the task, whose upload fields a dynamic structure no longer contains. Staff and
     * customers can work on the same task, but the layout of one side does not have all fields of the other. So the sets
     * with files of the other side are left out.
     */
    @Nonnull
    private List<Integer> findUnknownUploadAttachmentSetIds(@Nonnull List<Integer> knownSetIds,
                                                            @Nonnull Long processInstanceId,
                                                            @Nonnull Long processInstanceTaskId,
                                                            @Nullable String uploadedByUserId) {
        var setIds = processInstanceAttachmentSetService
                .findAllByProcessInstanceIdAndTaskId(processInstanceId, processInstanceTaskId)
                .stream()
                .map(ProcessInstanceAttachmentSetEntity::getId)
                .filter(id -> !knownSetIds.contains(id))
                .toList();
        var setIdsOfOtherSide = processInstanceAttachmentService
                .findAllUploadsOfTaskIncludingRemoved(processInstanceTaskId, setIds)
                .stream()
                .filter(attachment -> (attachment.getUploadedByUserId() == null) != (uploadedByUserId == null))
                .map(ProcessInstanceAttachmentEntity::getAttachmentSetId)
                .toList();
        return setIds.stream().filter(id -> !setIdsOfOtherSide.contains(id)).toList();
    }

    private void collectAttachmentSetDataKeys(@Nonnull BaseElement element,
                                              @Nonnull Set<String> dataKeys) throws ResponseException {
        if (element instanceof FileUploadInputElement fileUploadElement) {
            dataKeys.add(resolveAttachmentSetDataKey(fileUploadElement));
            return;
        }

        if (element instanceof LayoutElement<?> layoutElement) {
            for (var child : layoutElement.getChildren()) {
                collectAttachmentSetDataKeys(child, dataKeys);
            }
        }
    }

    /** Returns the keys of the stored attachments that JSON data reference anywhere, no matter which element they belong to. */
    @Nonnull
    public static Set<UUID> findAttachmentKeys(@Nullable Object data) {
        var attachmentKeys = new HashSet<UUID>();
        if (data instanceof Map<?, ?> map) {
            map.values().forEach(value -> attachmentKeys.addAll(findAttachmentKeys(value)));
        } else if (data instanceof List<?> list) {
            list.forEach(item -> attachmentKeys.addAll(findAttachmentKeys(item)));
        } else if (data instanceof String uri) {
            var attachmentKey = parseAttachmentKey(uri);
            if (attachmentKey != null) {
                attachmentKeys.add(attachmentKey);
            }
        }
        return attachmentKeys;
    }

    @Nullable
    private static UUID parseAttachmentKey(@Nullable String uri) {
        if (uri == null || !uri.startsWith(PROCESS_INSTANCE_ATTACHMENT_URI_PREFIX)) {
            return null;
        }

        try {
            return UUID.fromString(uri.substring(PROCESS_INSTANCE_ATTACHMENT_URI_PREFIX.length()).trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    @Nonnull
    private String resolveAttachmentSetDataKey(@Nonnull FileUploadInputElement element) throws ResponseException {
        var sourceKey = StringUtils.toNullableTrimmedString(element.getDestinationKey());
        if (sourceKey == null) {
            sourceKey = StringUtils.toNullableTrimmedString(element.getId());
        }
        if (sourceKey == null) {
            throw ResponseException.badRequest("Ein Anlagen-Feld ohne Datenschlüssel benötigt eine Element-ID.");
        }

        var dataKey = sourceKey.replace('.', '_');
        if (dataKey.length() > 255) {
            throw ResponseException.badRequest("Der Datenschlüssel des Anlagen-Felds „%s“ ist zu lang.", describeUploadElement(element));
        }

        return dataKey;
    }

    @Nonnull
    private String resolveAttachmentSetName(@Nonnull FileUploadInputElement element,
                                            @Nonnull String dataKey) {
        var label = StringUtils.toNullableTrimmedString(element.getLabel());
        return label == null ? dataKey : StringUtils.truncate(label, 255);
    }

    @Nonnull
    private MultipartFile resolveMultipartFile(@Nonnull FileUploadInputElementItem item,
                                               @Nonnull List<MultipartFile> remainingFiles,
                                               @Nonnull Map<String, Deque<MultipartFile>> filesByUri) throws ResponseException {
        var itemUri = item.getUri();
        if (itemUri != null) {
            var mappedFiles = filesByUri.get(itemUri);
            if (mappedFiles != null && !mappedFiles.isEmpty()) {
                var mappedFile = mappedFiles.pollFirst();
                remainingFiles.remove(mappedFile);
                if (mappedFiles.isEmpty()) {
                    filesByUri.remove(itemUri);
                }
                return mappedFile;
            }
        }

        var iterator = remainingFiles.iterator();
        while (iterator.hasNext()) {
            var candidate = iterator.next();
            if (matchesFile(item, candidate)) {
                iterator.remove();
                return candidate;
            }
        }

        throw ResponseException.badRequest(
                "Für die Datei „%s“ wurden keine Binärdaten übertragen.",
                resolveDisplayName(item)
        );
    }

    /**
     * Discards the files of skipped transient items. A missing file is no error, because the frontend need not send
     * the files of fields the derivation does not take.
     */
    private void discardSkippedFiles(@Nonnull List<FileUploadInputElementItem> skippedFileItems,
                                     @Nonnull List<MultipartFile> remainingFiles,
                                     @Nonnull Map<String, Deque<MultipartFile>> filesByUri) {
        for (var item : skippedFileItems) {
            var mappedFiles = item.getUri() != null ? filesByUri.get(item.getUri()) : null;
            if (mappedFiles != null && !mappedFiles.isEmpty()) {
                remainingFiles.remove(mappedFiles.pollFirst());
                continue;
            }

            remainingFiles
                    .stream()
                    .filter(candidate -> matchesFile(item, candidate))
                    .findFirst()
                    .ifPresent(remainingFiles::remove);
        }
    }

    private boolean matchesFile(@Nonnull FileUploadInputElementItem item,
                                @Nonnull MultipartFile candidate) {
        var itemName = item.getName();
        var candidateName = candidate.getOriginalFilename();
        if (itemName != null && candidateName != null && !itemName.equals(candidateName)) {
            return false;
        }

        return item.getSize() == null || candidate.getSize() == item.getSize().longValue();
    }

    private void validateFileMatchesInput(@Nonnull FileUploadInputElementItem item,
                                          @Nonnull MultipartFile multipartFile,
                                          @Nonnull String originalFileName) throws ResponseException {
        if (multipartFile.isEmpty()) {
            throw ResponseException.badRequest(
                    "Die Datei „%s“ wurde ohne Inhalt übertragen.",
                    originalFileName
            );
        }

        if (item.getName() != null && !item.getName().equals(originalFileName)) {
            throw ResponseException.badRequest(
                    "Die hochgeladene Datei „%s“ passt nicht zur erwarteten Datei „%s“.",
                    originalFileName,
                    item.getName()
            );
        }

        if (item.getSize() != null && multipartFile.getSize() != item.getSize().longValue()) {
            throw ResponseException.badRequest(
                    "Die hochgeladene Datei „%s“ hat eine unerwartete Größe.",
                    originalFileName
            );
        }
    }

    @Nonnull
    private String resolveConfiguredSubmittedFileName(@Nonnull FileUploadInputElement element,
                                                      @Nonnull String configuredSubmittedFileName,
                                                      @Nonnull String originalFileName,
                                                      @Nonnull List<Integer> fileNameIndices) throws ResponseException {
        var configuredBaseFileName = applyFileNameIndices(
                removeExtensionFromConfiguredSubmittedFileName(configuredSubmittedFileName),
                fileNameIndices
        );
        var resolvedFileName = StringUtils
                .extractExtensionFromFileName(originalFileName)
                .map(extension -> configuredBaseFileName + "." + extension)
                .orElse(configuredBaseFileName);

        validateResolvedConfiguredFileName(element, resolvedFileName);
        return resolvedFileName;
    }

    @Nullable
    private String appendAttachmentGroup(@Nullable String attachmentGroup,
                                         @Nullable String itemId) {
        if (itemId == null) {
            return attachmentGroup;
        }

        return attachmentGroup == null ? itemId : attachmentGroup + "/" + itemId;
    }

    @Nonnull
    private List<Integer> resolveFileNameIndices(@Nonnull FileUploadInputElement element,
                                                 int fileNumber) {
        if (!Boolean.TRUE.equals(element.getIsMultifile())) {
            return List.of();
        }

        return List.of(fileNumber);
    }

    @Nonnull
    private String applyFileNameIndices(@Nonnull String configuredBaseFileName,
                                        @Nonnull List<Integer> fileNameIndices) {
        if (fileNameIndices.isEmpty()) {
            return configuredBaseFileName;
        }

        var index = String.join("-", fileNameIndices.stream().map(String::valueOf).toList());
        return configuredBaseFileName.contains("#")
                ? configuredBaseFileName.replace("#", index)
                : configuredBaseFileName + "-" + index;
    }

    @Nonnull
    private String removeExtensionFromConfiguredSubmittedFileName(@Nonnull String configuredSubmittedFileName) {
        var lastDotIndex = configuredSubmittedFileName.lastIndexOf('.');
        if (lastDotIndex <= 0) {
            return configuredSubmittedFileName;
        }

        return configuredSubmittedFileName.substring(0, lastDotIndex);
    }

    private void validateResolvedConfiguredFileName(@Nonnull FileUploadInputElement element,
                                                    @Nonnull String resolvedFileName) throws ResponseException {
        if (resolvedFileName.length() > 255) {
            throw ResponseException.badRequest(
                    "Der konfigurierte Dateiname für das Anlagen-Feld „%s“ ist zu lang.",
                    describeUploadElement(element)
            );
        }

        if (resolvedFileName.contains("/") || resolvedFileName.contains("\\") || resolvedFileName.contains("\r") || resolvedFileName.contains("\n")) {
            throw ResponseException.badRequest(
                    "Der konfigurierte Dateiname für das Anlagen-Feld „%s“ ist ungültig.",
                    describeUploadElement(element)
            );
        }

        var allowedExtensions = element.getExtensions();
        if (allowedExtensions == null || allowedExtensions.isEmpty()) {
            return;
        }

        var resolvedExtension = StringUtils.extractExtensionFromFileName(resolvedFileName)
                .orElseThrow(() -> ResponseException.badRequest(
                        "Der konfigurierte Dateiname für das Anlagen-Feld „%s“ benötigt eine erlaubte Dateiendung.",
                        describeUploadElement(element)
                ));

        var extensionAllowed = allowedExtensions
                .stream()
                .anyMatch(allowedExtension -> allowedExtension.equalsIgnoreCase(resolvedExtension));
        if (!extensionAllowed) {
            throw ResponseException.badRequest(
                    "Der konfigurierte Dateiname „%s“ für das Anlagen-Feld „%s“ hat eine nicht erlaubte Dateiendung.",
                    resolvedFileName,
                    describeUploadElement(element)
            );
        }
    }

    @Nonnull
    public static String describeUploadElement(@Nonnull FileUploadInputElement uploadElement) {
        var label = StringUtils.toNullableTrimmedString(uploadElement.getLabel());
        if (label == null) {
            return Objects.toString(uploadElement.getId(), "Unbenanntes Anlagen-Feld");
        }
        return label;
    }

    @Nonnull
    private static Map<String, Deque<MultipartFile>> buildFilesByUri(@Nullable MultipartFile[] files,
                                                                     @Nullable List<String> fileUris) {
        if (files == null || fileUris == null || files.length != fileUris.size()) {
            return new HashMap<>();
        }

        var filesByUri = new HashMap<String, Deque<MultipartFile>>();
        for (var i = 0; i < files.length; i++) {
            var uri = fileUris.get(i);
            if (uri == null || uri.isBlank()) {
                continue;
            }

            filesByUri
                    .computeIfAbsent(uri, ignored -> new ArrayDeque<>())
                    .addLast(files[i]);
        }
        return filesByUri;
    }

    private static boolean requiresUpload(@Nonnull FileUploadInputElementItem item) {
        var itemUri = item.getUri();
        return itemUri != null && itemUri.startsWith("blob:");
    }

    @Nonnull
    private String resolveOriginalFileName(@Nonnull FileUploadInputElementItem item,
                                           @Nonnull MultipartFile multipartFile) {
        var multipartFileName = multipartFile.getOriginalFilename();
        if (multipartFileName != null && !multipartFileName.isBlank()) {
            return multipartFileName;
        }

        var itemName = item.getName();
        if (itemName != null && !itemName.isBlank()) {
            return itemName;
        }

        return "Unbenannte Datei.dat";
    }

    @Nonnull
    private static String resolveDisplayName(@Nonnull FileUploadInputElementItem item) {
        var itemName = item.getName();
        return itemName == null || itemName.isBlank() ? "Unbenannte Datei" : itemName;
    }

    @Nonnull
    public static String buildAttachmentUri(@Nonnull UUID attachmentKey) {
        return PROCESS_INSTANCE_ATTACHMENT_URI_PREFIX + attachmentKey;
    }

    @Nonnull
    public static FileUploadInputElementItem buildAttachmentItem(@Nonnull ProcessInstanceAttachmentEntity attachment,
                                                                long fileSize) throws ResponseException {
        return new FileUploadInputElementItem()
                .setName(attachment.getFileName())
                .setOriginalFileName(attachment.getOriginalFileName())
                .setUri(buildAttachmentUri(attachment.getKey()))
                .setSize(safeFileSize(fileSize, attachment.getFileName()));
    }

    private static int safeFileSize(long fileSize,
                                    @Nonnull String fileName) throws ResponseException {
        if (fileSize > Integer.MAX_VALUE) {
            throw ResponseException.badRequest(
                    "Die Datei „%s“ ist zu groß für die Verarbeitung.",
                    fileName
            );
        }

        return (int) fileSize;
    }

    @Nonnull
    private static Map<String, Object> createFileUploadItemMap(@Nullable String name,
                                                               @Nullable String originalFileName,
                                                               @Nullable String uri,
                                                               @Nullable Integer size) {
        var itemMap = new LinkedHashMap<String, Object>();
        itemMap.put("name", name);
        itemMap.put("originalFileName", originalFileName);
        itemMap.put("uri", uri);
        itemMap.put("size", size);
        return itemMap;
    }

    @Nonnull
    private static Map<String, Object> createFileUploadItemMap(@Nonnull FileUploadInputElementItem item) {
        return createFileUploadItemMap(
                item.getName(),
                item.getOriginalFileName(),
                item.getUri(),
                item.getSize()
        );
    }

    @Nullable
    private ReplicatingContainerLayoutElementValue resolveReplicatingContainerRowValue(@Nullable Object rawRow) {
        if (!(rawRow instanceof ReplicatingContainerLayoutElementValue) && !(rawRow instanceof Map<?, ?>)) {
            return null;
        }

        var rows = ReplicatingContainerLayoutElement._formatValue(List.of(rawRow));
        return rows != null && !rows.isEmpty() ? rows.getFirst() : null;
    }

    /**
     * Finds the element states of a row by its position. The derivation keeps one state per row of the authored value
     * in the same order. Matching by position instead of by ID keeps rows apart that share an ID, and the ID check
     * skips a row whose state belongs to another row.
     */
    @Nonnull
    private static ComputedElementStates resolveRowElementStates(@Nullable List<ComputedElementSubState> rowStates,
                                                                 int rowIndex,
                                                                 @Nullable String rowId) {
        if (rowStates == null) {
            return new ComputedElementStates();
        }
        // The position keeps rows with the same ID apart. It differs from the input if the derivation kept the rows of
        // the container fixed, because it then leaves out added rows and restores removed ones.
        if (rowIndex < rowStates.size() && Objects.equals(rowStates.get(rowIndex).getId(), rowId)) {
            return rowStates.get(rowIndex).getStates();
        }
        return rowStates.stream()
                .filter(rowState -> rowId != null && rowId.equals(rowState.getId()))
                .findFirst()
                .map(ComputedElementSubState::getStates)
                .orElseGet(ComputedElementStates::new);
    }

    public record NormalizationResult(
            @Nonnull AuthoredElementValues inputs,
            @Nonnull List<ProcessInstanceAttachmentEntity> createdAttachments,
            @Nonnull List<FileUploadInputElementItem> createdFileItems
    ) {
        public NormalizationResult(@Nonnull AuthoredElementValues inputs,
                                   @Nonnull List<ProcessInstanceAttachmentEntity> createdAttachments) {
            this(inputs, createdAttachments, List.of());
        }
    }
}
