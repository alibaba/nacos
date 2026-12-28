/*
 * Copyright 1999-2026 Alibaba Group Holding Ltd.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.alibaba.nacos.console.config;

import com.alibaba.nacos.api.config.model.ConfigDetailInfo;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.common.event.ServerConfigChangeEvent;
import com.alibaba.nacos.console.proxy.config.ConfigProxy;
import com.alibaba.nacos.copilot.config.CopilotAgentManager;
import com.alibaba.nacos.copilot.config.CopilotConfigStorage;
import com.alibaba.nacos.copilot.config.CopilotConfiguration;
import com.alibaba.nacos.copilot.config.CopilotDynamicConfig;
import com.alibaba.nacos.copilot.config.StoredCopilotConfig;
import com.alibaba.nacos.copilot.connection.CopilotModelResolver;
import com.alibaba.nacos.copilot.connection.SelectionSource;
import com.alibaba.nacos.maintainer.client.config.ConfigMaintainerFactory;
import com.alibaba.nacos.maintainer.client.config.ConfigMaintainerService;
import io.agentscope.core.model.Model;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;

import java.util.Properties;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Exercises the console reader with real Copilot state and Spring lifecycle callbacks.
 */
class ConsoleCopilotConfigReaderTest {
    
    private static final String DATA_ID = "copilot-config.json";
    
    private static final String GROUP = "nacos-copilot";
    
    private static final String STORED_CONTENT = "{\"selectedConnection\":\"Second\","
        + "\"model\":\"stored-model\",\"apiKey\":null,\"enabled\":true}";
    
    private ConfigMaintainerService oldClient;
    
    private ConfigProxy configProxy;
    
    private CopilotModelResolver modelResolver;
    
    @BeforeEach
    void setUp() throws Exception {
        oldClient = mock(ConfigMaintainerService.class);
        configProxy = mock(ConfigProxy.class);
        modelResolver = mock(CopilotModelResolver.class);
        when(modelResolver.canResolve(any())).thenReturn(true);
        when(modelResolver.resolve(any())).thenReturn(mock(Model.class));
        when(oldClient.getConfig(anyString(), anyString(), anyString()))
            .thenReturn(
                detail("{\"model\":\"old-target-model\",\"selectedConnection\":\"first\"}"));
        when(configProxy.getConfigDetail(anyString(), anyString(), anyString()))
            .thenReturn(detail(STORED_CONTENT));
    }
    
    @Test
    void consoleOnlyStartupRefreshesFromProxyAfterSingletons() throws Exception {
        try (MockedStatic<ConfigMaintainerFactory> factory = mockFactory()) {
            consoleRunner("console").run(context -> {
                assertNull(context.getStartupFailure());
                CopilotAgentManager manager = context.getBean(CopilotAgentManager.class);
                assertStoredSelection(manager);
                assertEquals("stored-model", manager.getConfig().getModel());
                verify(configProxy).getConfigDetail(DATA_ID, GROUP, "public");
                verify(oldClient).getConfig(DATA_ID, GROUP, "public");
                clearInvocations(oldClient, configProxy);
                
                StoredCopilotConfig stored =
                    context.getBean(CopilotConfigStorage.class).getSnapshot();
                assertNotNull(stored);
                assertEquals(STORED_CONTENT, stored.getContent());
                assertTrue(stored.declares(StoredCopilotConfig.API_KEY));
                assertNull(stored.getRaw(StoredCopilotConfig.API_KEY));
                assertFalse(stored.declares(StoredCopilotConfig.STUDIO_URL));
                assertEquals("Second", stored.getRaw(StoredCopilotConfig.SELECTED_CONNECTION));
                verifyNoInteractions(oldClient);
                verify(configProxy).getConfigDetail(DATA_ID, GROUP, "public");
            });
        }
    }
    
    @Test
    void mergedChildRebindsParentStorageAndRefreshesParentManagerDespiteOldTargetFailure()
        throws Exception {
        when(oldClient.getConfig(anyString(), anyString(), anyString()))
            .thenThrow(new NacosException(NacosException.SERVER_ERROR, "old target unavailable"));
        AtomicReference<String> content = new AtomicReference<>(STORED_CONTENT);
        when(configProxy.getConfigDetail(DATA_ID, GROUP, "public"))
            .thenAnswer(invocation -> detail(content.get()));
        try (MockedStatic<ConfigMaintainerFactory> factory = mockFactory()) {
            copilotRunner("merged").run(parent -> {
                assertNull(parent.getStartupFailure());
                CopilotAgentManager manager = parent.getBean(CopilotAgentManager.class);
                CopilotConfigStorage storage = parent.getBean(CopilotConfigStorage.class);
                assertNull(manager.getConnectionStatus().getEffectiveSelectedConnection());
                verify(oldClient).getConfig(DATA_ID, GROUP, "public");
                clearInvocations(oldClient);
                
                consoleRunner("merged").withParent(parent)
                    .withUserConfiguration(NacosConsoleBeanPostProcessorConfiguration.class)
                    .run(child -> {
                        assertNull(child.getStartupFailure());
                        assertSame(manager, child.getBean(CopilotAgentManager.class));
                        assertSame(storage, child.getBean(CopilotConfigStorage.class));
                        assertStoredSelection(manager);
                        verify(configProxy).getConfigDetail(DATA_ID, GROUP, "public");
                        
                        content.set("{\"selectedConnection\":\"first\"}");
                        manager.refreshConfig();
                        assertEquals("first", manager.getConnectionStatus().getActiveConnection());
                        content.set(STORED_CONTENT);
                        parent.getBean(CopilotDynamicConfig.class)
                            .onEvent(ServerConfigChangeEvent.newEvent());
                        assertStoredSelection(manager);
                        verify(configProxy, times(3)).getConfigDetail(DATA_ID, GROUP, "public");
                        verifyNoInteractions(oldClient);
                    });
            });
        }
    }
    
    @ParameterizedTest
    @CsvSource(
        value = {"''|public", "'   '|public", "' public '|public", "' tenant-one '|tenant-one"},
        delimiter = '|')
    void namespaceUsesSameNormalizationAsConsoleWrites(String configured, String expected)
        throws Exception {
        try (MockedStatic<ConfigMaintainerFactory> factory = mockFactory()) {
            consoleRunner("console")
                .withPropertyValues("nacos.copilot.config.namespace=" + configured)
                .run(context -> {
                    assertNull(context.getStartupFailure());
                    assertStoredSelection(context.getBean(CopilotAgentManager.class));
                    verify(configProxy).getConfigDetail(DATA_ID, GROUP, expected);
                });
        }
    }
    
    @Test
    void absentDocumentDoesNotFallBackToOldClient() throws Exception {
        when(configProxy.getConfigDetail(DATA_ID, GROUP, "public")).thenReturn(null);
        try (MockedStatic<ConfigMaintainerFactory> factory = mockFactory()) {
            consoleRunner("console").run(context -> {
                assertNull(context.getStartupFailure());
                CopilotAgentManager manager = context.getBean(CopilotAgentManager.class);
                assertNull(manager.getConnectionStatus().getEffectiveSelectedConnection());
                assertEquals(SelectionSource.NONE,
                    manager.getConnectionStatus().getSelectionSource());
                clearInvocations(oldClient);
                assertNull(context.getBean(CopilotConfigStorage.class).getSnapshot());
                verifyNoInteractions(oldClient);
            });
        }
    }
    
    @ParameterizedTest
    @ValueSource(strings = {"false", "", "not-a-boolean"})
    void disabledOrInvalidDeploymentDoesNotAbortConsoleStartup(String enabled) throws Exception {
        try (MockedStatic<ConfigMaintainerFactory> factory = mockFactory()) {
            consoleRunner("console").withPropertyValues("nacos.copilot.enabled=" + enabled)
                .run(context -> {
                    assertNull(context.getStartupFailure());
                    CopilotAgentManager manager = context.getBean(CopilotAgentManager.class);
                    assertFalse(manager.isEnabled());
                    assertNull(manager.getConnectionStatus().getActiveConnection());
                    if ("false".equals(enabled)) {
                        assertFalse(manager.getConfig().isEnabled());
                        assertEquals("second",
                            manager.getConnectionStatus().getEffectiveSelectedConnection());
                    } else {
                        assertNull(manager.getConfig());
                    }
                    verify(configProxy).getConfigDetail(DATA_ID, GROUP, "public");
                });
        }
    }
    
    @Test
    void proxyReaderRemainsAvailableWhenPrivateClientInitializationFails() throws Exception {
        try (MockedStatic<ConfigMaintainerFactory> factory =
            mockStatic(ConfigMaintainerFactory.class)) {
            factory.when(() -> ConfigMaintainerFactory.createConfigMaintainerService(
                any(Properties.class)))
                .thenThrow(new NacosException(NacosException.SERVER_ERROR, "client unavailable"));
            consoleRunner("console").run(context -> {
                assertNull(context.getStartupFailure());
                assertTrue(context.getBean(CopilotConfigStorage.class).isAvailable());
                assertStoredSelection(context.getBean(CopilotAgentManager.class));
                verifyNoInteractions(oldClient);
            });
        }
    }
    
    private ApplicationContextRunner copilotRunner(String deployment) {
        return new ApplicationContextRunner()
            .withUserConfiguration(CopilotConfiguration.class)
            .withBean("copilotModelResolver", CopilotModelResolver.class, () -> modelResolver)
            .withPropertyValues("nacos.deployment.type=" + deployment,
                "nacos.copilot.config.contextPath=/nacos",
                "nacos.copilot.studioUrl=",
                "nacos.copilot.connections.first.providerId=test",
                "nacos.copilot.connections.first.model=first-model",
                "nacos.copilot.connections.second.providerId=test",
                "nacos.copilot.connections.second.model=second-model");
    }
    
    private ApplicationContextRunner consoleRunner(String deployment) {
        return copilotRunner(deployment)
            .withUserConfiguration(ConsoleReaderScan.class)
            .withBean(ConfigProxy.class, () -> configProxy);
    }
    
    private MockedStatic<ConfigMaintainerFactory> mockFactory() {
        MockedStatic<ConfigMaintainerFactory> factory = mockStatic(ConfigMaintainerFactory.class);
        factory.when(() -> ConfigMaintainerFactory.createConfigMaintainerService(
            any(Properties.class)))
            .thenReturn(oldClient);
        return factory;
    }
    
    private static ConfigDetailInfo detail(String content) {
        ConfigDetailInfo detail = new ConfigDetailInfo();
        detail.setContent(content);
        return detail;
    }
    
    private static void assertStoredSelection(CopilotAgentManager manager) {
        assertEquals("second", manager.getConnectionStatus().getEffectiveSelectedConnection());
        assertEquals(SelectionSource.STORED, manager.getConnectionStatus().getSelectionSource());
        assertEquals("second", manager.getConnectionStatus().getActiveConnection());
    }
    
    @Configuration(proxyBeanMethods = false)
    @ComponentScan(basePackages = "com.alibaba.nacos.console.config", useDefaultFilters = false,
        includeFilters = @ComponentScan.Filter(type = FilterType.REGEX,
            pattern = "com\\.alibaba\\.nacos\\.console\\.config\\.ConsoleCopilotConfigReader"))
    static class ConsoleReaderScan {
    }
}
