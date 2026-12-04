package de.aivot.prosuna.backend.dataObject.repositories;

import de.aivot.prosuna.backend.dataObject.entities.DataObjectItemEntity;
import de.aivot.prosuna.backend.dataObject.entities.DataObjectItemEntityId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface DataObjectItemRepository extends JpaRepository<DataObjectItemEntity, DataObjectItemEntityId>, JpaSpecificationExecutor<DataObjectItemEntity> {
    @Query(value = """
            SELECT MAX(CAST(SUBSTRING(id FROM :prefixLength + 1 FOR :width) AS BIGINT))
            FROM data_object_items
            WHERE schema_key = :schemaKey
              AND CHAR_LENGTH(id) = :expectedLength
              AND LEFT(id, :prefixLength) = :prefix
              AND RIGHT(id, :suffixLength) = :suffix
              AND SUBSTRING(id FROM :prefixLength + 1 FOR :width) ~ '^[0-9]+$'
            """, nativeQuery = true)
    Long getMaxTemplateCounter(@Param("schemaKey") String schemaKey,
                               @Param("prefix") String prefix,
                               @Param("suffix") String suffix,
                               @Param("prefixLength") int prefixLength,
                               @Param("suffixLength") int suffixLength,
                               @Param("width") int width,
                               @Param("expectedLength") int expectedLength);

    @Query(
            value = "SELECT MAX( CAST( id as INT ) ) FROM data_object_items WHERE schema_key = :schema_key",
            nativeQuery = true
    )
    Integer getMaxIdBySchemaKey(@Param("schema_key") String schemaKey);


    List<DataObjectItemEntity> findAllBySchemaKey(@Param("schema_key") String schemaKey);
}
