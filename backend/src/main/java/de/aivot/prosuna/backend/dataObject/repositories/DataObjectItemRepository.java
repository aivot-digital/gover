package de.aivot.prosuna.backend.dataObject.repositories;

import de.aivot.prosuna.backend.dataObject.entities.DataObjectItemEntity;
import de.aivot.prosuna.backend.dataObject.entities.DataObjectItemEntityId;
import jakarta.annotation.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.List;

public interface DataObjectItemRepository extends JpaRepository<DataObjectItemEntity, DataObjectItemEntityId>, JpaSpecificationExecutor<DataObjectItemEntity> {
    // Soft-deleted IDs remain reserved. Short counters still count after increasing the padding in a template.
    @Nullable
    @Query(value = """
            SELECT MAX(CAST(counter AS NUMERIC))
            FROM (
                SELECT SUBSTRING(LEFT(id, CHAR_LENGTH(id) - :suffixLength) FROM :prefixLength + 1) AS counter
                FROM data_object_items
                WHERE schema_key = :schemaKey
                  AND CHAR_LENGTH(id) > :prefixLength + :suffixLength
                  AND LEFT(id, :prefixLength) = :prefix
                  AND RIGHT(id, :suffixLength) = :suffix
            ) candidates
            WHERE counter ~ '^[0-9]+$'
            """, nativeQuery = true)
    BigDecimal getMaxTemplateCounter(@Param("schemaKey") String schemaKey,
                                     @Param("prefix") String prefix,
                                     @Param("suffix") String suffix,
                                     @Param("prefixLength") int prefixLength,
                                     @Param("suffixLength") int suffixLength);

    @Query(
            value = "SELECT MAX( CAST( id as INT ) ) FROM data_object_items WHERE schema_key = :schema_key",
            nativeQuery = true
    )
    Integer getMaxIdBySchemaKey(@Param("schema_key") String schemaKey);


    List<DataObjectItemEntity> findAllBySchemaKey(@Param("schema_key") String schemaKey);
}
