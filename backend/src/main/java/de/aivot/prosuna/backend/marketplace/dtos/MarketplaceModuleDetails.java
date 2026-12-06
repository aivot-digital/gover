package de.aivot.prosuna.backend.marketplace.dtos;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record MarketplaceModuleDetails(
        @Nonnull String id,
        @Nullable String organization,
        @Nullable @JsonProperty("organization_id") String organizationId,
        @Nullable String title,
        @Nullable @JsonProperty("description_short") String descriptionShort,
        @JsonProperty("is_public") boolean publicModule,
        @Nullable @JsonProperty("current_version") String currentVersion,
        @Nullable @JsonProperty("datenfeld_id") String dataFieldId,
        @Nullable String description,
        @Nullable @JsonProperty("recent_changes") String recentChanges,
        @Nonnull List<String> versions
) {
    public MarketplaceModuleDetails {
        versions = versions == null ? List.of() : versions;
    }
}
