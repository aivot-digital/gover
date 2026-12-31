package de.aivot.prosuna.backend.elements.models.elements.form.input;

import jakarta.annotation.Nullable;

import java.io.Serializable;
import java.util.Objects;

public class FileUploadInputElementItem implements Serializable {
    @Nullable
    private String name;

    @Nullable
    private String originalFileName;

    @Nullable
    private String uri;

    @Nullable
    private Integer size;

    @Nullable
    public String getName() {
        return name;
    }

    /** Whether the file was only selected in a browser so far and has to be stored. */
    public boolean requiresUpload() {
        return uri != null && uri.startsWith("blob:");
    }

    /** The name under which somebody selected the file, because derived items have the name of the stored file. */
    @Nullable
    public String resolveSelectedFileName() {
        return originalFileName == null || originalFileName.isBlank() ? name : originalFileName;
    }

    // region Hash & Equals

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        FileUploadInputElementItem that = (FileUploadInputElementItem) o;
        return Objects.equals(name, that.name) &&
               Objects.equals(originalFileName, that.originalFileName) &&
               Objects.equals(uri, that.uri) &&
               Objects.equals(size, that.size);
    }

    @Override
    public int hashCode() {
        return Objects.hash(name, originalFileName, uri, size);
    }

    // endregion

    // region Getters & Setters

    public FileUploadInputElementItem setName(@Nullable String name) {
        this.name = name;
        return this;
    }

    @Nullable
    public String getOriginalFileName() {
        return originalFileName;
    }

    public FileUploadInputElementItem setOriginalFileName(@Nullable String originalFileName) {
        this.originalFileName = originalFileName;
        return this;
    }

    @Nullable
    public String getUri() {
        return uri;
    }

    public FileUploadInputElementItem setUri(@Nullable String uri) {
        this.uri = uri;
        return this;
    }

    @Nullable
    public Integer getSize() {
        return size;
    }

    public FileUploadInputElementItem setSize(@Nullable Integer size) {
        this.size = size;
        return this;
    }

    // endregion
}
