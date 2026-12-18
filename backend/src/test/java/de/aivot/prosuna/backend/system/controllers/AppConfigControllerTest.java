package de.aivot.prosuna.backend.system.controllers;

import de.aivot.prosuna.backend.asset.services.AssetService;
import de.aivot.prosuna.backend.config.entities.SystemConfigEntity;
import de.aivot.prosuna.backend.config.services.SystemConfigService;
import de.aivot.prosuna.backend.core.configs.ProviderNameSystemConfigDefinition;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentService;
import de.aivot.prosuna.backend.storage.services.KnownExtensionsService;
import de.aivot.prosuna.backend.system.services.SystemService;
import de.aivot.prosuna.backend.theme.entities.ThemeEntity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.unit.DataSize;

import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AppConfigControllerTest {
    @Test
    void getAppConfigJsExposesMissingSystemThemeMediaAsNull() throws Exception {
        var body = createController(mock(ProsunaConfig.class), 0L, DataSize.ofMegabytes(100)).getAppConfigJs(null).getBody();

        assertNotNull(body);
        assertTrue(body.contains("\"faviconUrl\":null"));
        assertTrue(body.contains("\"logoUrl\":null"));
        assertTrue(body.contains("\"logoUrlDark\":null"));
    }

    @ParameterizedTest
    @CsvSource({
            // The storage provider for attachments sets the limit.
            "50000000, 104857600, 524288000, 50000000",
            // Without a provider limit, the system-wide upload limit still rejects larger files.
            "0, 104857600, 524288000, 104857600",
            // A provider limit above the system-wide limit cannot be reached.
            "200000000, 104857600, 524288000, 104857600",
            "50000000, -1, 524288000, 50000000",
            // Spring also rejects a single file above the limit for the whole request.
            "104857600, 104857600, 52428800, 52428800",
            "0, -1, 52428800, 52428800",
            // 0 tells upload fields that no limit applies.
            "0, -1, -1, 0",
    })
    void getAppConfigJsExposesTheLargestFileThatUploadFieldsAccept(long providerLimit,
                                                                  long systemLimit,
                                                                  long totalLimit,
                                                                  long expected) throws Exception {
        var body = createController(mock(ProsunaConfig.class), providerLimit, DataSize.ofBytes(systemLimit), DataSize.ofBytes(totalLimit)).getAppConfigJs(null).getBody();

        assertNotNull(body);
        var limit = Pattern.compile("\"maxAttachmentFileSizeInBytes\":(-?\\d+)").matcher(body);
        assertTrue(limit.find(), body);
        assertEquals(expected, Long.parseLong(limit.group(1)));
    }

    @Test
    void getAppConfigJsExposesEachUploadLimitForTheSystemInformation() throws Exception {
        var body = createController(mock(ProsunaConfig.class), 50L * 1024 * 1024, DataSize.ofMegabytes(100)).getAppConfigJs(null).getBody();

        assertNotNull(body);
        assertTrue(body.contains("\"maxUploadFileSizeInBytes\":104857600"), body);
        assertTrue(body.contains("\"maxUploadTotalSizeInBytes\":524288000"), body);
        assertTrue(body.contains("\"maxAttachmentStorageProviderFileSizeInBytes\":52428800"), body);
        assertTrue(body.contains("\"maxAttachmentFileSizeInBytes\":52428800"), body);
    }

    @Test
    void getAppConfigJsExposesTheEnvironmentForErrorReporting() throws Exception {
        var prosunaConfig = mock(ProsunaConfig.class);
        when(prosunaConfig.getEnvironment()).thenReturn("staging");

        var body = createController(prosunaConfig, 0L, DataSize.ofMegabytes(100)).getAppConfigJs(null).getBody();

        assertNotNull(body);
        assertTrue(body.contains("\"environment\":\"staging\""));
    }

    private static AppConfigController createController(ProsunaConfig prosunaConfig,
                                                        long providerLimit,
                                                        DataSize systemLimit) throws Exception {
        return createController(prosunaConfig, providerLimit, systemLimit, DataSize.ofMegabytes(500));
    }

    private static AppConfigController createController(ProsunaConfig prosunaConfig,
                                                        long providerLimit,
                                                        DataSize systemLimit,
                                                        DataSize totalLimit) throws Exception {
        var systemService = mock(SystemService.class);
        when(systemService.retrieveDefaultTheme()).thenReturn(new ThemeEntity(
                1,
                "System",
                "#111111",
                "#222222",
                null,
                null,
                null,
                null,
                null
        ));
        var systemConfigService = mock(SystemConfigService.class);
        when(systemConfigService.retrieve(ProviderNameSystemConfigDefinition.KEY)).thenReturn(
                new SystemConfigEntity()
                        .setKey(ProviderNameSystemConfigDefinition.KEY)
                        .setValue("Prosuna")
                        .setPublicConfig(true)
        );
        var processInstanceAttachmentService = mock(ProcessInstanceAttachmentService.class);
        when(processInstanceAttachmentService.getMaxFileSizeInBytes()).thenReturn(providerLimit);

        var controller = new AppConfigController(
                prosunaConfig,
                systemConfigService,
                mock(AssetService.class),
                systemService,
                mock(KnownExtensionsService.class),
                processInstanceAttachmentService,
                systemLimit,
                totalLimit
        );
        ReflectionTestUtils.setField(controller, "oidcIssuerURI", "https://identity.example");
        ReflectionTestUtils.setField(controller, "oidcClientId", "prosuna");
        ReflectionTestUtils.setField(controller, "oidcRealm", "example");
        return controller;
    }
}
