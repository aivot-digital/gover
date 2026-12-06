package de.aivot.prosuna.backend.system.controllers;

import de.aivot.prosuna.backend.asset.services.AssetService;
import de.aivot.prosuna.backend.config.entities.SystemConfigEntity;
import de.aivot.prosuna.backend.config.permissions.ConfigPermissionProvider;
import de.aivot.prosuna.backend.config.repositories.SystemConfigRepository;
import de.aivot.prosuna.backend.config.services.SystemConfigService;
import de.aivot.prosuna.backend.core.configs.MarketplaceKeySystemConfigDefinition;
import de.aivot.prosuna.backend.core.configs.ProviderNameSystemConfigDefinition;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.storage.services.KnownExtensionsService;
import de.aivot.prosuna.backend.system.services.SystemService;
import de.aivot.prosuna.backend.theme.entities.ThemeEntity;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AppConfigControllerTest {
    @Test
    void getAppConfigJsExposesMissingSystemThemeMediaAsNull() throws Exception {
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

        var controller = new AppConfigController(
                mock(ProsunaConfig.class),
                systemConfigService,
                mock(AssetService.class),
                systemService,
                mock(KnownExtensionsService.class)
        );
        ReflectionTestUtils.setField(controller, "oidcIssuerURI", "https://identity.example");
        ReflectionTestUtils.setField(controller, "oidcClientId", "prosuna");
        ReflectionTestUtils.setField(controller, "oidcRealm", "example");

        var body = controller.getAppConfigJs().getBody();

        assertNotNull(body);
        assertTrue(body.contains("\"faviconUrl\":null"));
        assertTrue(body.contains("\"logoUrl\":null"));
        assertTrue(body.contains("\"logoUrlDark\":null"));
    }

    @Test
    void appConfigReturnsTheSamePublicProjectionForEveryPrincipal() throws Exception {
        var provider = new ProviderNameSystemConfigDefinition();
        var marketplaceKey = new MarketplaceKeySystemConfigDefinition();
        var publicValue = config(provider.getKey(), "Example City");
        var repository = mock(SystemConfigRepository.class);
        when(repository.findById(provider.getKey())).thenReturn(Optional.of(publicValue));
        when(repository.findAll(any(Specification.class))).thenReturn(List.of(
                publicValue,
                config(marketplaceKey.getKey(), "synthetic-marketplace-secret"),
                config("old.setting", "synthetic-retired-value")
        ));
        var systemService = mock(SystemService.class);
        when(systemService.retrieveDefaultTheme()).thenReturn(new ThemeEntity(
                1, "System", "#111111", "#222222", null, null, null, null, null));
        var controller = new AppConfigController(
                mock(ProsunaConfig.class),
                new SystemConfigService(repository, List.of(provider, marketplaceKey)),
                mock(AssetService.class),
                systemService,
                mock(KnownExtensionsService.class)
        );
        ReflectionTestUtils.setField(controller, "oidcIssuerURI", "https://identity.example");
        ReflectionTestUtils.setField(controller, "oidcClientId", "prosuna");
        ReflectionTestUtils.setField(controller, "oidcRealm", "example");
        var mvc = MockMvcBuilders.standaloneSetup(controller).build();
        var path = "/api/public/system/app-config.js";
        var token = Jwt.withTokenValue("synthetic-token").header("alg", "none").subject("staff-reader").build();
        var staff = new JwtAuthenticationToken(token);
        var configAdmin = new JwtAuthenticationToken(token, List.of(new SimpleGrantedAuthority(ConfigPermissionProvider.SYSTEM_CONFIG_READ)));

        var publicResponse = mvc.perform(get(path))
                .andExpect(status().isOk())
                .andExpect(content().contentType("text/javascript"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse().getContentAsString();
        for (var principal : List.of(staff, configAdmin)) {
            var staffResponse = mvc.perform(get(path).principal(principal))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Cache-Control", "no-store"))
                    .andReturn().getResponse().getContentAsString();
            assertEquals(publicResponse, staffResponse);
        }

        assertTrue(publicResponse.contains("\"systemConfigs\":{\"" + provider.getKey() + "\":\"Example City\"}"));
        assertTrue(publicResponse.contains("\"clientId\":\"prosuna\""));
        assertFalse(publicResponse.contains(marketplaceKey.getKey()));
        assertFalse(publicResponse.contains("synthetic-marketplace-secret"));
        assertFalse(publicResponse.contains("synthetic-retired-value"));
    }

    private static SystemConfigEntity config(String key, String value) {
        return new SystemConfigEntity().setKey(key).setValue(value).setPublicConfig(true);
    }
}
