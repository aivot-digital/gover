package de.aivot.prosuna.backend.elements.models.elements.form.input;

import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.models.elements.BaseInputElement;
import de.aivot.prosuna.backend.elements.models.elements.PrintableElement;
import de.aivot.prosuna.backend.enums.ElementType;
import de.aivot.prosuna.backend.exceptions.RequiredValidationException;
import de.aivot.prosuna.backend.exceptions.ValidationException;
import de.aivot.prosuna.backend.process.services.FileUploadMultipartInputService;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import tools.jackson.core.JacksonException;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

public class FileUploadInputElement extends BaseInputElement<List<FileUploadInputElementItem>> implements PrintableElement<List<FileUploadInputElementItem>> {
    @Nullable
    private List<String> extensions;

    @Nullable
    private Boolean isMultifile;

    @Nullable
    private Integer maxFiles;

    @Nullable
    private Integer minFiles;

    @Nullable
    private String submittedFileName;

    public FileUploadInputElement() {
        super(ElementType.FileUpload);
    }

    @Nonnull
    @Override
    public Map<String, List<String>> validateConfiguration() {
        var errors = super.validateConfiguration();
        // The editor only offers the file limits for multiple files.
        if (Boolean.TRUE.equals(isMultifile)) {
            addMinimumExceedsMaximumError(errors, "minFiles", minFiles, "maxFiles", maxFiles,
                    "Sie fordern mehr Anlagen, als Sie maximal zulassen.");
        }
        // An empty list rejects every upload. A missing list still allows every extension at runtime, but authors must
        // choose the allowed extensions explicitly, so both are reported.
        if (extensions == null || extensions.isEmpty()) {
            addConfigurationError(errors, "extensions", "Wählen Sie mindestens eine erlaubte Dateiendung aus.");
        }
        // Uploads are stored under this name; FileUploadMultipartInputService rejects every upload without it.
        if (StringUtils.isNullOrEmpty(submittedFileName)) {
            addConfigurationError(errors, "submittedFileName", "Geben Sie einen Dateinamen bei Übermittlung an.");
        }
        return errors;
    }

    /** New files already get the name under which they will be stored, so that rules decide the same before and after that. */
    @Nullable
    @Override
    public List<FileUploadInputElementItem> formatValue(@Nullable Object value) {
        var items = _formatValue(value);
        if (items == null || StringUtils.toNullableTrimmedString(submittedFileName) == null) {
            return items;
        }

        var usedFileNames = items.stream()
                .filter(item -> !item.requiresUpload())
                .map(FileUploadInputElementItem::getName)
                .collect(Collectors.toCollection(HashSet::new));
        var formattedItems = new ArrayList<>(items);
        for (var index = 0; index < items.size(); index++) {
            var item = items.get(index);
            // The validation reports missing names.
            if (!item.requiresUpload() || StringUtils.toNullableTrimmedString(item.getName()) == null) {
                continue;
            }
            var originalFileName = Objects.requireNonNullElse(StringUtils.toNullableTrimmedString(item.getOriginalFileName()), item.getName());
            var storedFileName = resolveStoredFileName(originalFileName, index + 1, usedFileNames);
            usedFileNames.add(storedFileName);
            formattedItems.set(index, new FileUploadInputElementItem()
                    .setName(storedFileName)
                    .setOriginalFileName(originalFileName)
                    .setUri(item.getUri())
                    .setSize(item.getSize()));
        }
        return formattedItems;
    }

    /**
     * The name under which a new file is stored: the configured name with the extension of the file and, if the field
     * takes several files, a number.
     *
     * @param position      the position of the file in the field, starting at 1
     * @param usedFileNames the names of the other files in the field
     */
    @Nonnull
    public String resolveStoredFileName(@Nonnull String originalFileName, int position, @Nonnull Set<String> usedFileNames) {
        var configuredName = Objects.requireNonNull(StringUtils.toNullableTrimmedString(submittedFileName));
        var lastDotIndex = configuredName.lastIndexOf('.');
        var baseName = lastDotIndex <= 0 ? configuredName : configuredName.substring(0, lastDotIndex);
        var extension = StringUtils.extractExtensionFromFileName(originalFileName).map(value -> "." + value).orElse("");
        if (!Boolean.TRUE.equals(isMultifile)) {
            return baseName + extension;
        }

        // Stored uploads keep their names, so after a removal the number of the position can already be taken.
        // Nobody could tell two files with the same name apart.
        var number = position;
        String storedFileName;
        do {
            storedFileName = (baseName.contains("#") ? baseName.replace("#", String.valueOf(number)) : baseName + "-" + number) + extension;
            number++;
        } while (usedFileNames.contains(storedFileName));
        return storedFileName;
    }

    @Nonnull
    @Override
    public String toDisplayValue(@Nullable List<FileUploadInputElementItem> value) {
        if (value == null || value.isEmpty()) {
            return "Keine Dateien hochgeladen";
        }

        return value
                .stream()
                .map(FileUploadInputElementItem::getName)
                .filter(Objects::nonNull)
                .reduce((a, b) -> a + ", " + b)
                .orElse("Keine Dateien hochgeladen");
    }

    @Override
    public void performValidation(@Nullable List<FileUploadInputElementItem> value) throws ValidationException {
        if (value == null && Boolean.TRUE.equals(getRequired())) {
            throw new RequiredValidationException(this);
        }

        if (value != null) {
            if (!Boolean.TRUE.equals(isMultifile) && value.size() > 1) {
                throw new ValidationException(this, "Zu viele Dateien. Es darf nur eine Datei hochgeladen werden.");
            }

            if (Boolean.TRUE.equals(isMultifile)) {
                if (minFiles != null && minFiles > 0 && value.size() < minFiles) {
                    throw new ValidationException(this, "Zu wenige Dateien. Es müssen mindestens " + minFiles + " Dateien hochgeladen werden.");
                }

                if (maxFiles != null && maxFiles > 0 && value.size() > maxFiles) {
                    throw new ValidationException(this, "Zu viele Dateien. Es dürfen maximal " + maxFiles + " Dateien hochgeladen werden.");
                }
            }

            for (var file : value) {
                if (file.getName() == null || file.getName().isEmpty()) {
                    throw new ValidationException(this, "Dateiname fehlt.");
                }

                if (file.getUri() == null || file.getUri().isEmpty()) {
                    throw new ValidationException(this, "Datei-URI fehlt.");
                }

                // Stored attachments were checked during the upload, and mappings can reference them without a size.
                var isSizeRequired = FileUploadMultipartInputService.parseAttachmentKey(file.getUri()) == null;
                if (file.getSize() == null ? isSizeRequired : file.getSize() <= 0) {
                    throw new ValidationException(this, "Dateigröße fehlt oder ist ungültig.");
                }
                // No size limit here: uploads are limited by the storage provider and the system-wide upload limit.
            }

            if (extensions != null) {
                for (FileUploadInputElementItem item : value) {
                    String itemName = item.getName();
                    if (itemName != null) {
                        if (itemName.contains(".")) {
                            String extension = item.getName().substring(itemName.lastIndexOf(".") + 1);
                            boolean extensionFound = false;
                            for (String ext : extensions) {
                                if (ext.equalsIgnoreCase(extension)) {
                                    extensionFound = true;
                                    break;
                                }
                            }
                            if (!extensionFound) {
                                throw new ValidationException(this, "Nicht erlaubte Dateiendung " + extension + ".");
                            }
                        } else {
                            throw new ValidationException(this, "Dateiendung konnte nicht ermittelt werden.");
                        }
                    } else {
                        throw new ValidationException(this, "Fehlerhafte Datei.");
                    }
                }
            }
        }
    }

    @Nullable
    public static List<FileUploadInputElementItem> _formatValue(@Nullable Object value) {
        var om = JsonMapperFactory.getInstance();

        List<FileUploadInputElementItem> res = switch (value) {
            case null -> null;
            case Collection<?> cValue -> cValue
                    .stream()
                    .map(item -> switch (item) {
                        case FileUploadInputElementItem fItem -> fItem;
                        case Map<?, ?> mItem -> om.convertValue(mItem, FileUploadInputElementItem.class);
                        case String sItem -> {
                            try {
                                yield om.readValue(sItem, FileUploadInputElementItem.class);
                            } catch (JacksonException e) {
                                yield null;
                            }
                        }
                        default -> null;
                    })
                    .filter(Objects::nonNull)
                    .toList();
            case String sValue -> {
                try {
                    yield om
                            .readerForListOf(FileUploadInputElementItem.class)
                            .readValue(sValue);
                } catch (JacksonException e) {
                    yield null;
                }
            }
            default -> null;
        };

        return res == null || res.isEmpty() ? null : res;
    }

    // region Hash & Equals

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        if (!super.equals(o)) return false;

        FileUploadInputElement that = (FileUploadInputElement) o;
        return Objects.equals(extensions, that.extensions) &&
               Objects.equals(isMultifile, that.isMultifile) &&
               Objects.equals(maxFiles, that.maxFiles) &&
               Objects.equals(minFiles, that.minFiles) &&
               Objects.equals(submittedFileName, that.submittedFileName);
    }

    @Override
    public int hashCode() {
        int result = super.hashCode();
        result = 31 * result + Objects.hashCode(extensions);
        result = 31 * result + Objects.hashCode(isMultifile);
        result = 31 * result + Objects.hashCode(maxFiles);
        result = 31 * result + Objects.hashCode(minFiles);
        result = 31 * result + Objects.hashCode(submittedFileName);
        return result;
    }

    // endregion

    // region Getter & Setter

    @Nullable
    public List<String> getExtensions() {
        return extensions;
    }

    public FileUploadInputElement setExtensions(@Nullable List<String> extensions) {
        this.extensions = extensions;
        return this;
    }

    @Nullable
    public Boolean getIsMultifile() {
        return isMultifile;
    }

    public FileUploadInputElement setIsMultifile(@Nullable Boolean multifile) {
        isMultifile = multifile;
        return this;
    }

    @Nullable
    public Integer getMaxFiles() {
        return maxFiles;
    }

    public FileUploadInputElement setMaxFiles(@Nullable Integer maxFiles) {
        this.maxFiles = maxFiles;
        return this;
    }

    @Nullable
    public Integer getMinFiles() {
        return minFiles;
    }

    public FileUploadInputElement setMinFiles(@Nullable Integer minFiles) {
        this.minFiles = minFiles;
        return this;
    }

    @Nullable
    public String getSubmittedFileName() {
        return submittedFileName;
    }

    public FileUploadInputElement setSubmittedFileName(@Nullable String submittedFileName) {
        this.submittedFileName = submittedFileName;
        return this;
    }

    // endregion
}
