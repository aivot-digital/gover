package de.aivot.prosuna.backend.config.services;

import de.aivot.prosuna.backend.asset.configs.DefaultStorageAssetsSystemConfigDefinition;
import de.aivot.prosuna.backend.config.entities.SystemConfigEntity;
import de.aivot.prosuna.backend.config.filters.SystemConfigFilter;
import de.aivot.prosuna.backend.config.models.SystemConfigDefinition;
import de.aivot.prosuna.backend.config.repositories.SystemConfigRepository;
import de.aivot.prosuna.backend.core.configs.ProviderNameSystemConfigDefinition;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.CheckboxInputElement;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.process.configs.DefaultStorageProcessAttachmentsSystemConfigDefinition;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import de.aivot.prosuna.backend.storage.repositories.StorageProviderRepository;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SystemConfigServiceTest {
    @Test
    void getValueShouldReturnParsedStoredValue() throws ResponseException {
        var repository = mock(SystemConfigRepository.class);
        var service = new SystemConfigService(repository, List.of(new BooleanSystemConfigDefinition()));

        when(repository.findById(BooleanSystemConfigDefinition.KEY))
                .thenReturn(Optional.of(new SystemConfigEntity()
                        .setKey(BooleanSystemConfigDefinition.KEY)
                        .setValue("true")
                        .setPublicConfig(false)));

        var value = service.getValue(BooleanSystemConfigDefinition.KEY);

        assertEquals(true, value);
    }

    @Test
    void getValueShouldReturnDefaultValueWhenStoredValueIsMissing() throws ResponseException {
        var repository = mock(SystemConfigRepository.class);
        var service = new SystemConfigService(repository, List.of(new BooleanSystemConfigDefinition()));

        when(repository.findById(BooleanSystemConfigDefinition.KEY))
                .thenReturn(Optional.empty());

        var value = service.getValue(BooleanSystemConfigDefinition.KEY);

        assertEquals(false, value);
    }

    @Test
    void getValueShouldRejectUnknownKey() {
        var repository = mock(SystemConfigRepository.class);
        var service = new SystemConfigService(repository, List.of(new BooleanSystemConfigDefinition()));

        var exception = assertThrows(ResponseException.class, () -> service.getValue("unknown.config"));

        assertEquals(HttpStatus.NOT_FOUND, exception.getStatus());
    }

    @Test
    void listShouldReturnStoredValuesForDefinitionsMatchedByAPartOfTheirKey() {
        var repository = mock(SystemConfigRepository.class);
        var service = new SystemConfigService(repository, List.of(new BooleanSystemConfigDefinition()));
        when(repository.findAllById(List.of(BooleanSystemConfigDefinition.KEY)))
                .thenReturn(List.of(new SystemConfigEntity()
                        .setKey(BooleanSystemConfigDefinition.KEY)
                        .setValue("true")
                        .setPublicConfig(false)));

        var page = service.list(PageRequest.of(0, 10), SystemConfigFilter.create().setKey("BOOL"));

        assertEquals(1, page.getTotalElements());
        assertEquals(BooleanSystemConfigDefinition.KEY, page.getContent().getFirst().getKey());
        // Without the stored value, the default "false" of the definition would be returned.
        assertEquals("true", page.getContent().getFirst().getValue());
    }

    @Test
    void partialKeySearchPreservesAllMatchingValues() {
        var service = configurationWithStoredValues();
        var all = values(service, SystemConfigFilter.create());
        assertEquals(Map.of(ProviderNameSystemConfigDefinition.KEY, "Beispielstadt",
                DefaultStorageAssetsSystemConfigDefinition.DEFAULT_STORAGE_ASSETS_KEY, "41",
                DefaultStorageProcessAttachmentsSystemConfigDefinition.KEY, "42"), all);
        for (var fragment : List.of("provider", "PROVIDER", "storage", "STORAGE", "default", ".", "default_storage_provider")) {
            var expected = all.entrySet().stream()
                    .filter(entry -> entry.getKey().toLowerCase(Locale.ROOT).contains(fragment.toLowerCase(Locale.ROOT)))
                    .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
            assertEquals(expected, values(service, SystemConfigFilter.create().setKey(fragment)), fragment);
        }
    }

    @Test
    void partialKeySearchRespectsPublicVisibility() {
        var service = configurationWithStoredValues();
        var name = Map.of(ProviderNameSystemConfigDefinition.KEY, "Beispielstadt");
        assertEquals(name, values(service, SystemConfigFilter.create().setKey("name").setPublicConfig(true)));
        assertEquals(Map.of(), values(service, SystemConfigFilter.create().setKey("name").setPublicConfig(false)));
        // All three keys contain "provider". Only the organization name is public.
        assertEquals(name, values(service, SystemConfigFilter.create().setKey("provider").setPublicConfig(true)));
        assertEquals(Map.of(DefaultStorageAssetsSystemConfigDefinition.DEFAULT_STORAGE_ASSETS_KEY, "41",
                        DefaultStorageProcessAttachmentsSystemConfigDefinition.KEY, "42"),
                values(service, SystemConfigFilter.create().setKey("provider").setPublicConfig(false)));
        assertEquals(Map.of(), values(service, SystemConfigFilter.create().setKey("gibt-es-nicht")));
    }

    private static SystemConfigService configurationWithStoredValues() {
        var repository = mock(SystemConfigRepository.class);
        var storage = mock(StorageProviderRepository.class);
        var name = new ProviderNameSystemConfigDefinition();
        var assets = new DefaultStorageAssetsSystemConfigDefinition(storage);
        var attachments = new DefaultStorageProcessAttachmentsSystemConfigDefinition(storage, mock(ProcessInstanceRepository.class));
        var stored = List.of(
                new SystemConfigEntity().setKey(name.getKey()).setValue("Beispielstadt").setPublicConfig(true),
                new SystemConfigEntity().setKey(assets.getKey()).setValue("41").setPublicConfig(false),
                new SystemConfigEntity().setKey(attachments.getKey()).setValue("42").setPublicConfig(false)
        );
        when(repository.findAllById(anyList())).thenAnswer(invocation -> {
            List<String> keys = invocation.getArgument(0);
            return stored.stream().filter(entity -> keys.contains(entity.getKey())).toList();
        });
        return new SystemConfigService(repository, List.of(name, assets, attachments));
    }

    private static Map<String, String> values(SystemConfigService service, SystemConfigFilter filter) {
        return service.list(PageRequest.of(0, 10), filter).stream()
                .collect(Collectors.toMap(SystemConfigEntity::getKey, SystemConfigEntity::getValue));
    }

    @Test
    void saveShouldValidateChangeWithOldAndNewValue() throws ResponseException {
        var repository = mock(SystemConfigRepository.class);
        var definition = new ChangeAwareBooleanSystemConfigDefinition();
        var service = new SystemConfigService(repository, List.of(definition));

        when(repository.findById(BooleanSystemConfigDefinition.KEY))
                .thenReturn(Optional.of(new SystemConfigEntity()
                        .setKey(BooleanSystemConfigDefinition.KEY)
                        .setValue("false")
                        .setPublicConfig(false)));

        var entity = new SystemConfigEntity()
                .setValue("true");

        service.save(BooleanSystemConfigDefinition.KEY, entity, true);

        assertEquals(false, definition.oldValue);
        assertEquals(true, definition.newValue);
        assertEquals(true, definition.changeConfirmed);
        verify(repository).save(entity);
    }

    private static class BooleanSystemConfigDefinition implements SystemConfigDefinition<Boolean> {
        private static final String KEY = "test.boolean";

        @Nonnull
        @Override
        public String getKey() {
            return KEY;
        }

        @Nonnull
        @Override
        public BaseElement getConfigElement() {
            return new CheckboxInputElement();
        }

        @Nonnull
        @Override
        public String getCategory() {
            return "Test";
        }

        @Nonnull
        @Override
        public String getLabel() {
            return "Boolean config";
        }

        @Nonnull
        @Override
        public String getDescription() {
            return "Boolean config for tests";
        }

        @Nonnull
        @Override
        public String serializeValueToDB(Boolean value) {
            return value == null ? Boolean.FALSE.toString() : value.toString();
        }

        @Override
        public Boolean parseValueFromDB(@Nonnull String value) throws ResponseException {
            return Boolean.parseBoolean(value);
        }
    }

    private static class ChangeAwareBooleanSystemConfigDefinition extends BooleanSystemConfigDefinition {
        private Boolean oldValue;
        private Boolean newValue;
        private boolean changeConfirmed;

        @Override
        public void validateChange(@Nullable Boolean oldValue,
                                   @Nullable Boolean newValue,
                                   boolean changeConfirmed) {
            this.oldValue = oldValue;
            this.newValue = newValue;
            this.changeConfirmed = changeConfirmed;
        }
    }
}
