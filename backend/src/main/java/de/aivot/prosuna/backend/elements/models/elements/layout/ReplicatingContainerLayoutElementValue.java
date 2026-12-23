package de.aivot.prosuna.backend.elements.models.elements.layout;

import com.fasterxml.jackson.annotation.JsonIgnore;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import jakarta.annotation.Nullable;

public class ReplicatingContainerLayoutElementValue {
    private String id;
    /**
     * The ID that a prefilled row had before the form gave it one of its own. It comes from the process data if they have
     * an ID for the row. Known only on the server.
     */
    @JsonIgnore
    @Nullable
    private String sourceId;
    private AuthoredElementValues values;

    public String getId() {
        return id;
    }

    public ReplicatingContainerLayoutElementValue setId(String id) {
        this.id = id;
        return this;
    }

    @JsonIgnore
    @Nullable
    public String getSourceId() {
        return sourceId;
    }

    @JsonIgnore
    public ReplicatingContainerLayoutElementValue setSourceId(@Nullable String sourceId) {
        this.sourceId = sourceId;
        return this;
    }

    public AuthoredElementValues getValues() {
        return values;
    }

    public ReplicatingContainerLayoutElementValue setValues(AuthoredElementValues values) {
        this.values = values;
        return this;
    }
}
