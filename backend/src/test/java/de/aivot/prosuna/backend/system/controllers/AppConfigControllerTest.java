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
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AppConfigControllerTest {
    @Test
    void getAppConfigJsExposesMissingSystemThemeMediaAsNull() throws Exception {
        var body = createController(mock(ProsunaConfig.class), 0L).getAppConfigJs(null).getBody();

        assertNotNull(body);
        assertTrue(body.contains("\"faviconUrl\":null"));
        assertTrue(body.contains("\"logoUrl\":null"));
        assertTrue(body.contains("\"logoUrlDark\":null"));
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 104857600})
    void getAppConfigJsExposesTheEffectiveAttachmentLimit(long effectiveLimit) throws Exception {
        var body = createController(mock(ProsunaConfig.class), effectiveLimit).getAppConfigJs(null).getBody();

        assertNotNull(body);
        var limit = Pattern.compile("\"maxAttachmentFileSizeInBytes\":(-?\\d+)").matcher(body);
        assertTrue(limit.find(), body);
        assertEquals(effectiveLimit, Long.parseLong(limit.group(1)));
    }

    @Test
    void getAppConfigJsExposesTheEnvironmentForErrorReporting() throws Exception {
        var prosunaConfig = mock(ProsunaConfig.class);
        when(prosunaConfig.getEnvironment()).thenReturn("staging");

        var body = createController(prosunaConfig, 0L).getAppConfigJs(null).getBody();

        assertNotNull(body);
        assertTrue(body.contains("\"environment\":\"staging\""));
    }

    private static AppConfigController createController(ProsunaConfig prosunaConfig,
                                                        long effectiveLimit) throws Exception {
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
        when(processInstanceAttachmentService.getEffectiveMaxFileSizeInBytes()).thenReturn(effectiveLimit);

        var controller = new AppConfigController(
                prosunaConfig,
                systemConfigService,
                mock(AssetService.class),
                systemService,
                mock(KnownExtensionsService.class),
                processInstanceAttachmentService
        );
        ReflectionTestUtils.setField(controller, "oidcIssuerURI", "https://identity.example");
        ReflectionTestUtils.setField(controller, "oidcClientId", "prosuna");
        ReflectionTestUtils.setField(controller, "oidcRealm", "example");
        return controller;
    }
}
