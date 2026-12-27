package de.aivot.prosuna.backend.dataObject.filters;

import de.aivot.prosuna.backend.dataObject.entities.DataObjectItemEntity;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.lib.models.Filter;
import de.aivot.prosuna.backend.utils.StringUtils;
import de.aivot.prosuna.backend.utils.specification.SpecificationBuilder;
import jakarta.annotation.Nonnull;
import org.springframework.data.jpa.domain.Specification;

import java.io.Serializable;
import java.util.List;

public class DataObjectItemFilter implements Filter<DataObjectItemEntity>, Serializable {
    private static final String OPERATOR_EQUALS = "eq";
    private static final String OPERATOR_NOT_EQUALS = "ne";

    private String schemaKey;
    private String id;
    private List<DataObjectFilterField> dataFields;

    public static DataObjectItemFilter create() {
        return new DataObjectItemFilter();
    }

    @Nonnull
    @Override
    public Specification<DataObjectItemEntity> build() {
        var filter = SpecificationBuilder
                .create(DataObjectItemEntity.class)
                .withEquals("schemaKey", schemaKey)
                .withNull("deleted") // Never show deleted items
                .withContains("id", id);

        if (dataFields != null) {
            for (var field : dataFields) {
                // Incomplete field filters add no condition here. They are rejected by validate() before the list
                // is read, because a skipped condition would return more items than the caller asked for.
                if (field == null || field.operator == null || field.path == null) {
                    continue;
                }

                switch (field.operator) {
                    case OPERATOR_EQUALS -> filter.withJsonEquals("data", List.of(field.path), field.value);
                    case OPERATOR_NOT_EQUALS -> filter.withJsonNotEquals("data", List.of(field.path), field.value);
                    default -> {
                    }
                }
            }
        }

        return filter.build();
    }

    /**
     * Rejects field filters that would not restrict the list: a filter without a path, without a comparison value or
     * with an unknown operator adds no condition, so the list would silently contain all items of the schema.
     * A missing comparison value is rejected as well, because it is not a search for empty fields.
     */
    public void validate() throws ResponseException {
        if (dataFields == null) {
            return;
        }

        for (var field : dataFields) {
            if (field == null || field.path == null || field.path.isBlank()) {
                throw ResponseException.badRequest("Ein Feldfilter für Datenobjekte enthält keinen Feldpfad.");
            }

            if (field.operator == null || field.operator.isBlank()) {
                throw ResponseException.badRequest(
                        "Der Feldfilter für %s enthält keinen Vergleich. Unterstützt werden %s und %s.",
                        StringUtils.quote(field.path),
                        StringUtils.quote(OPERATOR_EQUALS),
                        StringUtils.quote(OPERATOR_NOT_EQUALS)
                );
            }

            if (!OPERATOR_EQUALS.equals(field.operator) && !OPERATOR_NOT_EQUALS.equals(field.operator)) {
                throw ResponseException.badRequest(
                        "Der Feldfilter für %s verwendet den unbekannten Vergleich %s. Unterstützt werden %s und %s.",
                        StringUtils.quote(field.path),
                        StringUtils.quote(String.valueOf(field.operator)),
                        StringUtils.quote(OPERATOR_EQUALS),
                        StringUtils.quote(OPERATOR_NOT_EQUALS)
                );
            }

            if (field.value == null) {
                throw ResponseException.badRequest(
                        "Der Feldfilter für %s enthält keinen Vergleichswert. Eine Suche nach leeren Feldern wird nicht unterstützt.",
                        StringUtils.quote(field.path)
                );
            }
        }
    }

    public String getSchemaKey() {
        return schemaKey;
    }

    public DataObjectItemFilter setSchemaKey(String schemaKey) {
        this.schemaKey = schemaKey;
        return this;
    }

    public String getId() {
        return id;
    }

    public DataObjectItemFilter setId(String id) {
        this.id = id;
        return this;
    }

    public List<DataObjectFilterField> getDataFields() {
        return dataFields;
    }

    public DataObjectItemFilter setDataFields(List<DataObjectFilterField> dataFields) {
        this.dataFields = dataFields;
        return this;
    }

    public static class DataObjectFilterField implements Serializable {
        private String operator;
        private String path;
        private String value;

        public String getOperator() {
            return operator;
        }

        public DataObjectFilterField setOperator(String operator) {
            this.operator = operator;
            return this;
        }

        public String getPath() {
            return path;
        }

        public DataObjectFilterField setPath(String path) {
            this.path = path;
            return this;
        }

        public String getValue() {
            return value;
        }

        public DataObjectFilterField setValue(String value) {
            this.value = value;
            return this;
        }
    }
}
