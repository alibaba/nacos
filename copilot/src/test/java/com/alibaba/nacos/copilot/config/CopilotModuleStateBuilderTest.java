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

package com.alibaba.nacos.copilot.config;

import com.alibaba.nacos.copilot.connection.ConnectionTable;
import com.alibaba.nacos.copilot.connection.CopilotModelResolver;
import com.alibaba.nacos.copilot.connection.DefaultCopilotModelRouter;
import com.alibaba.nacos.copilot.connection.ProviderReaderAggregator;
import com.alibaba.nacos.sys.env.EnvUtil;
import com.alibaba.nacos.sys.module.ModuleState;
import com.alibaba.nacos.sys.utils.ApplicationUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.ApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Tests for the effective Copilot module state.
 *
 * @author nacos
 */
class CopilotModuleStateBuilderTest {
    
    private ApplicationContext previousContext;
    
    private ConfigurableEnvironment previousEnvironment;
    
    private GenericApplicationContext context;
    
    private MockEnvironment environment;
    
    private CopilotConfigStorage configStorage;
    
    private CopilotAgentManager manager;
    
    private CopilotModuleStateBuilder builder;
    
    @BeforeEach
    void setUp() {
        previousContext = ApplicationUtils.getApplicationContext();
        previousEnvironment = EnvUtil.getEnvironment();
        environment = new MockEnvironment();
        EnvUtil.setEnvironment(environment);
        context = new GenericApplicationContext();
        context.refresh();
        ApplicationUtils.injectContext(context);
        configStorage = mock(CopilotConfigStorage.class);
        ProviderReaderAggregator providerReaders = mock(ProviderReaderAggregator.class);
        when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
        manager = new CopilotAgentManager(configStorage, providerReaders,
            mock(CopilotModelResolver.class), new DefaultCopilotModelRouter(), environment);
        builder = new CopilotModuleStateBuilder();
    }
    
    @AfterEach
    void tearDown() {
        ReflectionTestUtils.setField(ApplicationUtils.class, "applicationContext", previousContext);
        EnvUtil.setEnvironment(previousEnvironment);
        context.close();
    }
    
    @Test
    void testStateIsNotCacheable() {
        assertFalse(builder.isCacheable());
    }
    
    @Test
    void testMissingContextIsDisabledWithoutDeploymentFallback() {
        environment.setProperty("nacos.copilot.enabled", "true");
        ApplicationUtils.injectContext(null);
        
        assertEnabled(false);
    }
    
    @Test
    void testMissingManagerIsDisabledWithoutDeploymentFallback() {
        environment.setProperty("nacos.copilot.enabled", "true");
        
        assertEnabled(false);
    }
    
    @Test
    void testInitialEmptySnapshotIsDisabledWithoutDeploymentFallback() {
        environment.setProperty("nacos.copilot.enabled", "true");
        registerManager();
        
        assertNull(manager.getConfig());
        assertEnabled(false);
    }
    
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void testStoredOnlyEnabled(boolean enabled) {
        when(configStorage.isAvailable()).thenReturn(true);
        when(configStorage.getSnapshot()).thenReturn(
            StoredCopilotConfig.parse("{\"enabled\":" + enabled + "}"));
        registerManager();
        manager.refreshConfig();
        
        assertEnabled(enabled);
    }
    
    @Test
    void testBuildFollowsEachPublishedDeploymentSnapshot() {
        registerManager();
        environment.setProperty("nacos.copilot.enabled", "false");
        manager.refreshConfig();
        assertEnabled(false);
        
        environment.setProperty("nacos.copilot.enabled", "true");
        assertEnabled(false);
        manager.refreshConfig();
        assertEnabled(true);
        
        environment.setProperty("nacos.copilot.enabled", "false");
        assertEnabled(true);
        manager.refreshConfig();
        assertEnabled(false);
    }
    
    @ParameterizedTest
    @ValueSource(strings = {"not-a-boolean", ""})
    void testInvalidDeploymentRefreshKeepsPreviousModuleState(String invalidEnabled) {
        registerManager();
        environment.setProperty("nacos.copilot.enabled", "true");
        manager.refreshConfig();
        assertEnabled(true);
        
        environment.setProperty("nacos.copilot.enabled", invalidEnabled);
        assertThrows(RuntimeException.class, manager::refreshConfig);
        
        assertEnabled(true);
    }
    
    @ParameterizedTest
    @ValueSource(strings = {"not-a-boolean", ""})
    void testInvalidDeploymentAtStartupKeepsModuleDisabled(String invalidEnabled) {
        registerManager();
        environment.setProperty("nacos.copilot.enabled", invalidEnabled);
        manager.init();
        
        assertNull(manager.getConfig());
        assertEnabled(false);
    }
    
    @Test
    void testEnabledConfigurationDoesNotRequireAnAvailableRoute() {
        registerManager();
        environment.setProperty("nacos.copilot.enabled", "true");
        manager.refreshConfig();
        
        assertTrue(manager.getConnectionStatus().getConnections().isEmpty());
        assertFalse(manager.isEnabled());
        assertEnabled(true);
    }
    
    @Test
    void testManagerCanBeResolvedFromParentContext() {
        registerManager();
        environment.setProperty("nacos.copilot.enabled", "true");
        manager.refreshConfig();
        try (GenericApplicationContext child = new GenericApplicationContext(context)) {
            child.refresh();
            ApplicationUtils.injectContext(child);
            assertEnabled(true);
        }
    }
    
    private void registerManager() {
        context.getBeanFactory().registerSingleton("copilotAgentManager", manager);
    }
    
    private void assertEnabled(boolean enabled) {
        ModuleState state = assertDoesNotThrow(builder::build);
        assertEquals("copilot", state.getModuleName());
        assertEquals(enabled, state.getStates().get("copilot_enabled"));
    }
}
