/*
 * Copyright 1999-2025 Alibaba Group Holding Ltd.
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

import com.alibaba.nacos.common.utils.JacksonUtils;
import com.alibaba.nacos.copilot.connection.ConnectionSource;
import com.alibaba.nacos.copilot.connection.ConnectionTable;
import com.alibaba.nacos.copilot.connection.CopilotConnectionInfo;
import com.alibaba.nacos.copilot.connection.CopilotConnectionStatus;
import com.alibaba.nacos.copilot.connection.CopilotConnectionValidator;
import com.alibaba.nacos.copilot.connection.CopilotHttpTransport;
import com.alibaba.nacos.copilot.connection.CopilotModelConnection;
import com.alibaba.nacos.copilot.connection.CopilotModelResolver;
import com.alibaba.nacos.copilot.connection.CopilotModelRouter;
import com.alibaba.nacos.copilot.connection.CredentialSource;
import com.alibaba.nacos.copilot.connection.DefaultCopilotModelRouter;
import com.alibaba.nacos.copilot.connection.DeploymentConfigProviderReader;
import com.alibaba.nacos.copilot.connection.LegacyConfigProviderReader;
import com.alibaba.nacos.copilot.connection.ProviderReaderAggregator;
import com.alibaba.nacos.copilot.connection.ProviderReadContext;
import com.alibaba.nacos.copilot.connection.SelectionSource;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.model.Model;
import io.agentscope.core.studio.StudioManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.stubbing.Answer;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.mock.env.MockEnvironment;
import reactor.core.publisher.Mono;

import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Test for CopilotAgentManager.
 *
 * @author nacos
 */
@ExtendWith(MockitoExtension.class)
class CopilotAgentManagerTest {
    
    @Mock
    private CopilotConfigStorage configStorage;
    
    private MockEnvironment environment;
    
    @Mock
    private ProviderReaderAggregator providerReaders;
    
    @Mock
    private CopilotModelResolver modelResolver;
    
    @Mock
    private CopilotModelRouter modelRouter;
    
    private CopilotAgentManager copilotAgentManager;
    
    private final AtomicBoolean studioInitialized = new AtomicBoolean();
    
    @BeforeEach
    void setUp() {
        environment = new MockEnvironment();
        // Studio initialization runs on its own executor in production; run it inline here so
        // the assertions observe the result deterministically.
        copilotAgentManager = new CopilotAgentManager(configStorage,
            providerReaders, modelResolver, modelRouter, environment, Runnable::run);
    }
    
    @Test
    void testIsEnabledWhenDisabled() {
        // Given
        when(configStorage.isAvailable()).thenReturn(false);
        when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
        environment.setProperty("nacos.copilot.enabled", "false");
        copilotAgentManager.refreshConfig();
        
        // When
        boolean result = copilotAgentManager.isEnabled();
        
        // Then
        assertFalse(result);
    }
    
    @Test
    void testIsEnabledWithoutRoutableConnection() {
        // Given
        when(configStorage.isAvailable()).thenReturn(false);
        when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
        environment.setProperty("nacos.copilot.enabled", "true");
        when(modelRouter.route(any(), any())).thenReturn(null);
        copilotAgentManager.refreshConfig();
        
        // When
        boolean result = copilotAgentManager.isEnabled();
        
        // Then
        assertFalse(result);
    }
    
    @Test
    void testIsEnabledWithAvailableConnection() {
        // Given
        CopilotModelConnection connection = buildConnection("test-api-key");
        when(configStorage.isAvailable()).thenReturn(false);
        when(providerReaders.readAll(any())).thenReturn(tableOf(connection));
        environment.setProperty("nacos.copilot.enabled", "true");
        when(modelRouter.route(any(), any())).thenReturn(connection);
        copilotAgentManager.refreshConfig();
        
        // When
        boolean result = copilotAgentManager.isEnabled();
        
        // Then
        assertTrue(result);
    }
    
    @Test
    void testCreateAgentWhenDisabled() {
        // Given
        when(configStorage.isAvailable()).thenReturn(false);
        when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
        environment.setProperty("nacos.copilot.enabled", "false");
        copilotAgentManager.refreshConfig();
        
        // When
        ReActAgent agent = copilotAgentManager.createAgent("test prompt");
        
        // Then
        assertNull(agent);
    }
    
    @Test
    void testCreateAgentWhenNoConnection() {
        // Given
        when(configStorage.isAvailable()).thenReturn(false);
        when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
        environment.setProperty("nacos.copilot.enabled", "true");
        when(modelRouter.candidates(any(), any())).thenReturn(Collections.emptyList());
        copilotAgentManager.refreshConfig();
        
        // When
        ReActAgent agent = copilotAgentManager.createAgent("test prompt");
        
        // Then
        assertNull(agent);
    }
    
    @Test
    void testCreateAgentAllowsConnectionWithoutApiKey() {
        // Given
        CopilotModelConnection connection = buildConnection(null, ConnectionSource.DEPLOYMENT);
        when(configStorage.isAvailable()).thenReturn(false);
        when(providerReaders.readAll(any())).thenReturn(tableOf(connection));
        environment.setProperty("nacos.copilot.enabled", "true");
        when(modelRouter.candidates(any(), any()))
            .thenReturn(Collections.singletonList(connection));
        when(modelResolver.resolve(connection)).thenReturn(mockModel());
        copilotAgentManager.refreshConfig();
        
        // When
        ReActAgent agent = copilotAgentManager.createAgent("test prompt");
        
        // Then
        assertNotNull(agent);
        verify(modelResolver).resolve(connection);
    }
    
    @Test
    void testCreateAgentSkipsInvalidDeclaration() {
        // Given
        CopilotModelConnection connection = buildConnection("test-api-key")
            .withConfigValidity(false, "missing provider");
        CopilotAgentManager manager = new CopilotAgentManager(configStorage,
            providerReaders, modelResolver, new DefaultCopilotModelRouter(),
            new MockEnvironment(), Runnable::run);
        when(configStorage.isAvailable()).thenReturn(false);
        when(providerReaders.readAll(any())).thenReturn(tableOf(connection));
        environment.setProperty("nacos.copilot.enabled", "true");
        manager.refreshConfig();
        
        // When
        ReActAgent agent = manager.createAgent("test prompt");
        
        // Then
        assertNull(agent);
        verifyNoInteractions(modelResolver);
    }
    
    @Test
    void testCreateAgentUsesRoutedConnection() {
        // Given
        CopilotModelConnection connection = buildConnection("test-api-key");
        when(configStorage.isAvailable()).thenReturn(false);
        when(providerReaders.readAll(any())).thenReturn(tableOf(connection));
        environment.setProperty("nacos.copilot.enabled", "true");
        environment.setProperty("nacos.copilot.selectedConnection", "selected");
        when(modelRouter.candidates(any(), eq("selected")))
            .thenReturn(Collections.singletonList(connection));
        when(modelResolver.resolve(connection)).thenReturn(mockModel());
        copilotAgentManager.refreshConfig();
        
        // When
        ReActAgent agent = copilotAgentManager.createAgent("test prompt");
        
        // Then
        assertNotNull(agent);
        verify(modelResolver).resolve(connection);
    }
    
    @Test
    void testCreateAgentWhenResolveFails() {
        // Given
        CopilotModelConnection connection = buildConnection("test-api-key");
        when(configStorage.isAvailable()).thenReturn(false);
        when(providerReaders.readAll(any())).thenReturn(tableOf(connection));
        environment.setProperty("nacos.copilot.enabled", "true");
        when(modelRouter.candidates(any(), any()))
            .thenReturn(Collections.singletonList(connection));
        when(modelResolver.resolve(connection))
            .thenThrow(new IllegalArgumentException("no provider"));
        copilotAgentManager.refreshConfig();
        
        // When
        ReActAgent agent = copilotAgentManager.createAgent("test prompt");
        
        // Then
        assertNull(agent);
    }
    
    @Test
    void testCreateAgentFallsBackToNextCandidateWhenConstructionFails() {
        // Given
        CopilotModelConnection failing = buildConnection("failing-key");
        CopilotModelConnection healthy = buildConnection("healthy-key",
            ConnectionSource.DEPLOYMENT);
        when(configStorage.isAvailable()).thenReturn(false);
        when(providerReaders.readAll(any())).thenReturn(
            new ConnectionTable(Arrays.asList(failing, healthy)));
        environment.setProperty("nacos.copilot.enabled", "true");
        when(modelRouter.candidates(any(), any())).thenReturn(Arrays.asList(failing, healthy));
        when(modelResolver.resolve(failing))
            .thenThrow(new IllegalArgumentException("provider missing"));
        when(modelResolver.resolve(healthy)).thenReturn(mockModel());
        copilotAgentManager.refreshConfig();
        
        // When
        ReActAgent agent = copilotAgentManager.createAgent("test prompt");
        
        // Then
        assertNotNull(agent);
        verify(modelResolver).resolve(failing);
        verify(modelResolver).resolve(healthy);
    }
    
    @Test
    void testCreateAgentDoesNotLogTheCredentialWhenConstructionFails() {
        // Given
        CopilotModelConnection connection = buildConnection("leaky-secret");
        when(configStorage.isAvailable()).thenReturn(false);
        when(providerReaders.readAll(any())).thenReturn(tableOf(connection));
        environment.setProperty("nacos.copilot.enabled", "true");
        when(modelRouter.candidates(any(), any()))
            .thenReturn(Collections.singletonList(connection));
        when(modelResolver.resolve(connection))
            .thenThrow(new IllegalArgumentException("rejected key leaky-secret"));
        copilotAgentManager.refreshConfig();
        
        // When
        List<ILoggingEvent> warnings = captureLogs(
            () -> assertNull(copilotAgentManager.createAgent("test prompt")));
        
        // Then
        assertTrue(warnings.stream().anyMatch(event -> event.getFormattedMessage()
            .contains("rejected key ******")));
        assertFalse(warnings.stream().anyMatch(event -> event.getFormattedMessage()
            .contains("leaky-secret")));
    }
    
    @Test
    void testGetConfig() {
        // Given
        when(configStorage.isAvailable()).thenReturn(false);
        when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
        copilotAgentManager.refreshConfig();
        
        // When
        CopilotProperties config = copilotAgentManager.getConfig();
        
        // Then
        assertNotNull(config);
    }
    
    @Test
    void testGetConnectionStatusReturnsSanitizedConnections() {
        // Given
        CopilotModelConnection connection = buildConnection("super-secret-key");
        when(configStorage.isAvailable()).thenReturn(false);
        when(providerReaders.readAll(any())).thenReturn(tableOf(connection));
        environment.setProperty("nacos.copilot.selectedConnection", "legacy");
        environment.setProperty("nacos.copilot.enabled", "true");
        when(modelRouter.route(any(), eq("legacy"))).thenReturn(connection);
        copilotAgentManager.refreshConfig();
        
        // When
        CopilotConnectionStatus status = copilotAgentManager.getConnectionStatus();
        
        // Then
        assertEquals(1, status.getConnections().size());
        CopilotConnectionInfo info = status.getConnections().get(0);
        assertEquals("legacy", info.getName());
        assertEquals("dashscope", info.getProviderId());
        assertEquals("qwen-plus", info.getModel());
        assertEquals(ConnectionSource.LEGACY, info.getSource());
        assertTrue(info.isEnabled());
        assertTrue(info.isConfigValid());
        assertNull(info.getInvalidReason());
        assertTrue(info.isApiKeyConfigured());
        assertEquals("legacy", status.getActiveConnection());
        assertFalse(JacksonUtils.toJson(status).contains("super-secret-key"));
    }
    
    @Test
    void testGetConnectionStatusReportsNoActiveConnection() {
        // Given
        when(configStorage.isAvailable()).thenReturn(false);
        when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
        copilotAgentManager.refreshConfig();
        
        // When
        CopilotConnectionStatus status = copilotAgentManager.getConnectionStatus();
        
        // Then
        assertTrue(status.getConnections().isEmpty());
        assertNull(status.getActiveConnection());
    }
    
    @Test
    void testGetConnectionStatusReportsDeploymentSelection() {
        StoredCopilotConfig stored = snapshotOf("{\"selectedConnection\":\"alpha\"}");
        MockEnvironment environment = new MockEnvironment()
            .withProperty("nacos.copilot.selectedConnection", "beta");
        CopilotAgentManager manager = new CopilotAgentManager(configStorage,
            providerReaders, modelResolver, modelRouter, environment);
        when(configStorage.isAvailable()).thenReturn(true);
        when(configStorage.getSnapshot()).thenReturn(stored);
        when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
        
        manager.refreshConfig();
        CopilotConnectionStatus status = manager.getConnectionStatus();
        
        assertEquals("beta", status.getEffectiveSelectedConnection());
        assertEquals(SelectionSource.DEPLOYMENT, status.getSelectionSource());
    }
    
    @Test
    void testRefreshPassesDeploymentApiKeyOriginToReaders() {
        StoredCopilotConfig stored = snapshotOf("{\"apiKey\":\"console-key\"}");
        MockEnvironment environment =
            new MockEnvironment().withProperty("nacos.copilot.apiKey", "deploy-key");
        CopilotAgentManager manager = new CopilotAgentManager(configStorage,
            providerReaders, modelResolver, modelRouter, environment);
        when(configStorage.isAvailable()).thenReturn(true);
        when(configStorage.getSnapshot()).thenReturn(stored);
        when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
        ArgumentCaptor<ProviderReadContext> captor =
            ArgumentCaptor.forClass(ProviderReadContext.class);
        
        manager.refreshConfig();
        
        verify(providerReaders).readAll(captor.capture());
        assertEquals(CredentialSource.DEPLOYMENT, captor.getValue().getLegacyCredentialSource());
        assertEquals("deploy-key", captor.getValue().getLegacyConfig().getApiKey());
    }
    
    @Test
    void testGetConnectionStatusReportsStoredSelection() {
        StoredCopilotConfig stored = snapshotOf("{\"selectedConnection\":\"alpha\"}");
        CopilotAgentManager manager = new CopilotAgentManager(configStorage,
            providerReaders, modelResolver, modelRouter, new MockEnvironment());
        when(configStorage.isAvailable()).thenReturn(true);
        when(configStorage.getSnapshot()).thenReturn(stored);
        when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
        
        manager.refreshConfig();
        CopilotConnectionStatus status = manager.getConnectionStatus();
        
        assertEquals("alpha", status.getEffectiveSelectedConnection());
        assertEquals(SelectionSource.STORED, status.getSelectionSource());
    }
    
    @Test
    void testGetConnectionStatusReportsNoSelection() {
        when(configStorage.isAvailable()).thenReturn(false);
        when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
        copilotAgentManager.refreshConfig();
        
        CopilotConnectionStatus status = copilotAgentManager.getConnectionStatus();
        
        assertNull(status.getEffectiveSelectedConnection());
        assertEquals(SelectionSource.NONE, status.getSelectionSource());
    }
    
    @Test
    void testGetConnectionStatusClearsStoredSelectionWhenDeploymentSelectionIsEmpty() {
        StoredCopilotConfig stored = snapshotOf("{\"selectedConnection\":\"beta\"}");
        MockEnvironment environment = new MockEnvironment()
            .withProperty("nacos.copilot.selectedConnection", "");
        CopilotAgentManager manager = new CopilotAgentManager(configStorage,
            providerReaders, modelResolver, modelRouter, environment);
        when(configStorage.isAvailable()).thenReturn(true);
        when(configStorage.getSnapshot()).thenReturn(stored);
        when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
        
        manager.refreshConfig();
        CopilotConnectionStatus status = manager.getConnectionStatus();
        
        assertNull(status.getEffectiveSelectedConnection());
        assertEquals(SelectionSource.NONE, status.getSelectionSource());
    }
    
    @Test
    void testGetConnectionStatusClearsStoredSelectionWhenDeploymentSelectionIsWhitespace() {
        StoredCopilotConfig stored = snapshotOf("{\"selectedConnection\":\"beta\"}");
        MockEnvironment environment = new MockEnvironment()
            .withProperty("nacos.copilot.selectedConnection", "   ");
        CopilotAgentManager manager = new CopilotAgentManager(configStorage,
            providerReaders, modelResolver, modelRouter, environment);
        when(configStorage.isAvailable()).thenReturn(true);
        when(configStorage.getSnapshot()).thenReturn(stored);
        when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
        
        manager.refreshConfig();
        CopilotConnectionStatus status = manager.getConnectionStatus();
        
        assertNull(status.getEffectiveSelectedConnection());
        assertEquals(SelectionSource.NONE, status.getSelectionSource());
    }
    
    @Test
    void testGetConnectionStatusReturnsNoActiveConnectionWhenDisabled() {
        StoredCopilotConfig stored = snapshotOf(
            "{\"enabled\":false,\"selectedConnection\":\"prod-qwen\"}");
        CopilotModelConnection connection = buildConnection("test-api-key",
            ConnectionSource.DEPLOYMENT);
        CopilotAgentManager manager = new CopilotAgentManager(configStorage,
            providerReaders, modelResolver, new DefaultCopilotModelRouter(),
            new MockEnvironment());
        when(configStorage.isAvailable()).thenReturn(true);
        when(configStorage.getSnapshot()).thenReturn(stored);
        when(providerReaders.readAll(any())).thenReturn(tableOf(connection));
        
        manager.refreshConfig();
        CopilotConnectionStatus status = manager.getConnectionStatus();
        
        assertNull(status.getActiveConnection());
        assertEquals("prodqwen", status.getEffectiveSelectedConnection());
        assertEquals(1, status.getConnections().size());
    }
    
    @Test
    void testGetConnectionStatusRoutesWhenEnabled() {
        StoredCopilotConfig stored = snapshotOf(
            "{\"enabled\":true,\"selectedConnection\":\"prod-qwen\"}");
        CopilotModelConnection connection = buildConnection("test-api-key",
            ConnectionSource.DEPLOYMENT);
        CopilotAgentManager manager = new CopilotAgentManager(configStorage,
            providerReaders, modelResolver, new DefaultCopilotModelRouter(),
            new MockEnvironment());
        when(configStorage.isAvailable()).thenReturn(true);
        when(configStorage.getSnapshot()).thenReturn(stored);
        when(providerReaders.readAll(any())).thenReturn(tableOf(connection));
        
        manager.refreshConfig();
        CopilotConnectionStatus status = manager.getConnectionStatus();
        
        assertEquals("prodqwen", status.getActiveConnection());
        assertEquals("prodqwen", status.getEffectiveSelectedConnection());
    }
    
    @Test
    void testRefreshKeepsClearedApiKeyMarker() {
        // Given
        StoredCopilotConfig stored = snapshotOf("{\"apiKey\":\"\",\"apiKeyCleared\":true}");
        when(configStorage.isAvailable()).thenReturn(true);
        when(configStorage.getSnapshot()).thenReturn(stored);
        when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
        
        // When
        copilotAgentManager.refreshConfig();
        
        // Then
        assertEquals(Boolean.TRUE, copilotAgentManager.getConfig().getApiKeyCleared());
        assertNull(copilotAgentManager.getConfig().getApiKey());
    }
    
    @Test
    void testCreateAgentWithRealModelRegistry() {
        // Given
        MockEnvironment environment = new MockEnvironment()
            .withProperty("COPILOT_API_KEY", "test-api-key");
        when(configStorage.isAvailable()).thenReturn(false);
        environment.setProperty("nacos.copilot.enabled", "true");
        CopilotConnectionValidator validator = new CopilotConnectionValidator();
        ProviderReaderAggregator realReaders = new ProviderReaderAggregator(
            Collections.singletonList(new LegacyConfigProviderReader()), validator);
        CopilotAgentManager realManager = new CopilotAgentManager(configStorage,
            realReaders, new CopilotModelResolver(mock(CopilotHttpTransport.class)),
            new DefaultCopilotModelRouter(), environment);
        realManager.refreshConfig();
        
        // When
        ReActAgent agent = realManager.createAgent("test prompt");
        
        // Then
        assertNotNull(agent);
    }
    
    @Test
    void testRefreshReadsStoredConfigurationOnce() {
        StoredCopilotConfig stored = snapshotOf(
            "{\"enabled\":true,\"model\":\"qwen-max\",\"apiKey\":\"stored-key\"}");
        when(configStorage.isAvailable()).thenReturn(true);
        when(configStorage.getSnapshot()).thenReturn(stored);
        CopilotConnectionValidator validator = new CopilotConnectionValidator();
        ProviderReaderAggregator realReaders = new ProviderReaderAggregator(
            Collections.singletonList(new LegacyConfigProviderReader()), validator);
        CopilotAgentManager realManager = new CopilotAgentManager(configStorage,
            realReaders, modelResolver, new DefaultCopilotModelRouter(), new MockEnvironment());
        
        realManager.refreshConfig();
        
        verify(configStorage, times(1)).getSnapshot();
        assertEquals("qwen-max", realManager.getConfig().getModel());
        assertTrue(realManager.isEnabled());
    }
    
    @Test
    void testRefreshRebindsDeploymentConfiguration() {
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty("nacos.copilot.selectedConnection", "prod-qwen");
        environment.setProperty("nacos.copilot.connections.prod-qwen.model", "qwen-max");
        CopilotAgentManager manager = new CopilotAgentManager(configStorage,
            providerReaders, modelResolver, modelRouter, environment);
        when(configStorage.isAvailable()).thenReturn(false);
        when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
        
        manager.refreshConfig();
        
        assertEquals("prodqwen", manager.getConfig().getSelectedConnection());
    }
    
    @Test
    void testDeploymentSelectionOverridesStoredConfiguration() {
        StoredCopilotConfig stored = snapshotOf(
            "{\"apiKey\":\"old-key\",\"model\":\"qwen-turbo\"}");
        MockEnvironment environment = new MockEnvironment()
            .withProperty("nacos.copilot.selectedConnection", "beta");
        CopilotAgentManager manager = new CopilotAgentManager(configStorage,
            providerReaders, modelResolver, modelRouter, environment);
        when(configStorage.isAvailable()).thenReturn(true);
        when(configStorage.getSnapshot()).thenReturn(stored);
        when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
        
        manager.refreshConfig();
        
        assertEquals("beta", manager.getConfig().getSelectedConnection());
        assertEquals("qwen-turbo", manager.getConfig().getModel());
        assertEquals("old-key", manager.getConfig().getApiKey());
    }
    
    @Test
    void testDeploymentConfigurationOverridesStoredValues() {
        StoredCopilotConfig stored = snapshotOf("{\"enabled\":false,"
            + "\"defaultNamespace\":\"legacy-namespace\",\"apiKey\":\"old-key\","
            + "\"model\":\"qwen-turbo\",\"selectedConnection\":\"stored-choice\"}");
        MockEnvironment environment = new MockEnvironment()
            .withProperty("nacos.copilot.enabled", "true")
            .withProperty("nacos.copilot.model", "qwen-max")
            .withProperty("nacos.copilot.selectedConnection", "beta");
        CopilotAgentManager manager = new CopilotAgentManager(configStorage,
            providerReaders, modelResolver, modelRouter, environment);
        when(configStorage.isAvailable()).thenReturn(true);
        when(configStorage.getSnapshot()).thenReturn(stored);
        when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
        
        manager.refreshConfig();
        
        CopilotProperties config = manager.getConfig();
        assertTrue(config.isEnabled());
        assertEquals("qwen-max", config.getModel());
        assertEquals("beta", config.getSelectedConnection());
        assertEquals("old-key", config.getApiKey());
        assertEquals("legacy-namespace", config.getDefaultNamespace());
    }
    
    @Test
    void testDeploymentSelectionChangeAppliesWhileStoredConfigurationExists() {
        StoredCopilotConfig stored = snapshotOf(
            "{\"apiKey\":\"old-key\",\"model\":\"qwen-turbo\"}");
        MockEnvironment environment = new MockEnvironment()
            .withProperty("nacos.copilot.selectedConnection", "alpha");
        CopilotAgentManager manager = new CopilotAgentManager(configStorage,
            providerReaders, modelResolver, modelRouter, environment);
        when(configStorage.isAvailable()).thenReturn(true);
        when(configStorage.getSnapshot()).thenReturn(stored);
        when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
        
        manager.refreshConfig();
        assertEquals("alpha", manager.getConfig().getSelectedConnection());
        
        environment.setProperty("nacos.copilot.selectedConnection", "beta");
        manager.refreshConfig();
        
        assertEquals("beta", manager.getConfig().getSelectedConnection());
        verify(configStorage, times(2)).getSnapshot();
    }
    
    @Test
    void testStoredConfigurationRemainsEffectiveWithoutDeploymentOverrides() {
        StoredCopilotConfig stored = snapshotOf("{\"enabled\":false,\"apiKey\":\"old-key\","
            + "\"model\":\"qwen-turbo\",\"selectedConnection\":\"stored-choice\"}");
        CopilotAgentManager manager = new CopilotAgentManager(configStorage,
            providerReaders, modelResolver, modelRouter, new MockEnvironment());
        when(configStorage.isAvailable()).thenReturn(true);
        when(configStorage.getSnapshot()).thenReturn(stored);
        when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
        
        manager.refreshConfig();
        
        CopilotProperties config = manager.getConfig();
        assertFalse(config.isEnabled());
        assertEquals("qwen-turbo", config.getModel());
        assertEquals("old-key", config.getApiKey());
        assertEquals("storedchoice", config.getSelectedConnection());
    }
    
    @Test
    void testMixedCaseConnectionAndSelectionRouteEndToEnd() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("nacos.copilot.connections.Prod-Qwen.providerId", "dashscope")
            .withProperty("nacos.copilot.connections.Prod-Qwen.model", "qwen-max")
            .withProperty("nacos.copilot.connections.Prod-Qwen.apiKey", "secret")
            .withProperty("nacos.copilot.selectedConnection", "PROD-QWEN");
        when(configStorage.isAvailable()).thenReturn(false);
        environment.setProperty("nacos.copilot.enabled", "true");
        CopilotConnectionValidator validator = new CopilotConnectionValidator();
        ProviderReaderAggregator realReaders = new ProviderReaderAggregator(
            Arrays.asList(new DeploymentConfigProviderReader(),
                new LegacyConfigProviderReader()),
            validator);
        CopilotAgentManager manager = new CopilotAgentManager(configStorage,
            realReaders, modelResolver, new DefaultCopilotModelRouter(), environment);
        
        manager.refreshConfig();
        
        assertEquals("prodqwen", manager.getConfig().getSelectedConnection());
        assertTrue(manager.isEnabled());
    }
    
    @ParameterizedTest
    @MethodSource("connectionSpellings")
    void testCanonicalSelectionRoutesDeclaredConnectionInsteadOfAlphabeticalFallback(
        String declaration, String selection) {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("nacos.copilot.connections." + declaration + ".providerId", "dashscope")
            .withProperty("nacos.copilot.connections." + declaration + ".model", "qwen-max")
            .withProperty("nacos.copilot.connections." + declaration + ".apiKey", "prod-key")
            .withProperty("nacos.copilot.connections.alpha.providerId", "dashscope")
            .withProperty("nacos.copilot.connections.alpha.model", "qwen-plus")
            .withProperty("nacos.copilot.connections.alpha.apiKey", "alpha-key")
            .withProperty("nacos.copilot.selectedConnection", selection);
        when(configStorage.isAvailable()).thenReturn(false);
        when(modelResolver.resolve(any())).thenReturn(mockModel());
        CopilotAgentManager manager = managerWithRealReaders(environment);
        
        manager.refreshConfig();
        CopilotConnectionStatus status = manager.getConnectionStatus();
        
        assertAll(
            () -> assertEquals("prodqwen", status.getActiveConnection()),
            () -> assertEquals("prodqwen", status.getEffectiveSelectedConnection()),
            () -> assertEquals("prodqwen", manager.getConfig().getSelectedConnection()),
            () -> assertEquals(SelectionSource.DEPLOYMENT, status.getSelectionSource()),
            () -> assertEquals(Arrays.asList("alpha", "prodqwen"), status.getConnections()
                .stream().map(CopilotConnectionInfo::getName).collect(Collectors.toList())));
        assertNotNull(manager.createAgent("test prompt"));
        ArgumentCaptor<CopilotModelConnection> captor =
            ArgumentCaptor.forClass(CopilotModelConnection.class);
        verify(modelResolver).resolve(captor.capture());
        CopilotModelConnection used = captor.getValue();
        assertEquals("prodqwen", used.getName());
        assertEquals("qwen-max", used.getModel());
        assertEquals("prod-key", used.getApiKey());
    }
    
    private static Stream<Arguments> connectionSpellings() {
        List<String> spellings = Arrays.asList("Prod-Qwen", "PROD-QWEN", "prodqwen", "prod_qwen");
        return spellings.stream().flatMap(declaration -> spellings.stream()
            .map(selection -> Arguments.of(declaration, selection)));
    }
    
    @ParameterizedTest
    @ValueSource(strings = {"prod.qwen", "___", "prod$qwen", "生产qwen"})
    void testInvalidDeploymentSelectionRetainsProvenanceAndWarnsInsteadOfClearing(
        String selection) {
        MockEnvironment environment = selectionEnvironment()
            .withProperty("nacos.copilot.selectedConnection", "  " + selection + "  ");
        when(configStorage.isAvailable()).thenReturn(true);
        when(configStorage.getSnapshot()).thenReturn(
            snapshotOf("{\"selectedConnection\":\"prodqwen\"}"));
        when(modelResolver.resolve(any())).thenReturn(mockModel());
        CopilotAgentManager manager = managerWithRealReaders(environment);
        
        List<ILoggingEvent> warnings = refreshAndCaptureWarnings(manager);
        CopilotConnectionStatus status = manager.getConnectionStatus();
        
        assertAll(
            () -> assertEquals(selection, status.getEffectiveSelectedConnection()),
            () -> assertEquals(selection, manager.getConfig().getSelectedConnection()),
            () -> assertEquals(SelectionSource.DEPLOYMENT, status.getSelectionSource()),
            () -> assertEquals("alpha", status.getActiveConnection()),
            () -> assertEquals(1, warnings.size()));
        assertTrue(warnings.get(0).getFormattedMessage().contains(selection));
        assertTrue(warnings.get(0).getFormattedMessage().contains("invalid"));
        assertNotNull(manager.createAgent("test prompt"));
        ArgumentCaptor<CopilotModelConnection> used =
            ArgumentCaptor.forClass(CopilotModelConnection.class);
        verify(modelResolver).resolve(used.capture());
        assertEquals("alpha", used.getValue().getName());
    }
    
    @ParameterizedTest
    @ValueSource(strings = {"prod.qwen", "___"})
    void testInvalidStoredSelectionRetainsDiagnosticValueAndWarns(String selection) {
        when(configStorage.isAvailable()).thenReturn(true);
        when(configStorage.getSnapshot()).thenReturn(
            snapshotOf("{\"selectedConnection\":\"  " + selection + "  \"}"));
        CopilotAgentManager manager = managerWithRealReaders(selectionEnvironment());
        
        List<ILoggingEvent> warnings = refreshAndCaptureWarnings(manager);
        CopilotConnectionStatus status = manager.getConnectionStatus();
        
        assertAll(
            () -> assertEquals(selection, status.getEffectiveSelectedConnection()),
            () -> assertEquals(SelectionSource.STORED, status.getSelectionSource()),
            () -> assertEquals("alpha", status.getActiveConnection()),
            () -> assertEquals(1, warnings.size()));
        assertTrue(warnings.get(0).getFormattedMessage().contains(selection));
        assertTrue(warnings.get(0).getFormattedMessage().contains("invalid"));
    }
    
    private MockEnvironment selectionEnvironment() {
        return new MockEnvironment()
            .withProperty("nacos.copilot.connections.prodqwen.providerId", "dashscope")
            .withProperty("nacos.copilot.connections.prodqwen.model", "qwen-max")
            .withProperty("nacos.copilot.connections.prodqwen.apiKey", "prod-key")
            .withProperty("nacos.copilot.connections.alpha.providerId", "dashscope")
            .withProperty("nacos.copilot.connections.alpha.model", "qwen-plus")
            .withProperty("nacos.copilot.connections.alpha.apiKey", "alpha-key");
    }
    
    @Test
    void testPureStandardEnvironmentConnectionAndSelectionRouteWithoutFileDeclaration() {
        MockEnvironment environment = new MockEnvironment();
        environment.getPropertySources().addFirst(new SystemEnvironmentPropertySource(
            "systemEnvironment", Map.of(
                "NACOS_COPILOT_CONNECTIONS_PRODQWEN_PROVIDERID", "dashscope",
                "NACOS_COPILOT_CONNECTIONS_PRODQWEN_MODEL", "qwen-max",
                "NACOS_COPILOT_CONNECTIONS_PRODQWEN_APIKEY", "env-key",
                "NACOS_COPILOT_SELECTEDCONNECTION", "PROD_QWEN")));
        when(configStorage.isAvailable()).thenReturn(false);
        when(modelResolver.resolve(any())).thenReturn(mockModel());
        CopilotAgentManager manager = managerWithRealReaders(environment);
        
        manager.refreshConfig();
        
        CopilotConnectionStatus status = manager.getConnectionStatus();
        assertEquals(1, status.getConnections().size());
        assertEquals("prodqwen", status.getConnections().get(0).getName());
        assertEquals("dashscope", status.getConnections().get(0).getProviderId());
        assertEquals("qwen-max", status.getConnections().get(0).getModel());
        assertEquals("prodqwen", status.getActiveConnection());
        assertEquals("prodqwen", status.getEffectiveSelectedConnection());
        assertEquals(SelectionSource.DEPLOYMENT, status.getSelectionSource());
        assertNotNull(manager.createAgent("test prompt"));
        ArgumentCaptor<CopilotModelConnection> captor =
            ArgumentCaptor.forClass(CopilotModelConnection.class);
        verify(modelResolver).resolve(captor.capture());
        assertEquals("env-key", captor.getValue().getApiKey());
    }
    
    @Test
    void testRefreshWarnsWhenSelectedConnectionHasInvalidDeclaration() {
        CopilotModelConnection connection =
            buildConnection("test-api-key", ConnectionSource.DEPLOYMENT)
                .withConfigValidity(false, "missing provider");
        when(configStorage.isAvailable()).thenReturn(false);
        when(providerReaders.readAll(any())).thenReturn(tableOf(connection));
        environment.setProperty("nacos.copilot.selectedConnection", "prod-qwen");
        
        List<ILoggingEvent> warnings = refreshAndCaptureWarnings();
        
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).getFormattedMessage().contains("prodqwen"));
        assertTrue(warnings.get(0).getFormattedMessage().contains("missing provider"));
    }
    
    @Test
    void testRefreshWarnsWhenSelectedConnectionCannotRunInTheCurrentSnapshot() {
        CopilotModelConnection connection = CopilotModelConnection.builder()
            .name("prod-qwen")
            .providerId("dashscope")
            .model("qwen-max")
            .source(ConnectionSource.DEPLOYMENT)
            .apiKey("")
            .build();
        when(configStorage.isAvailable()).thenReturn(false);
        when(providerReaders.readAll(any())).thenReturn(tableOf(connection));
        environment.setProperty("nacos.copilot.selectedConnection", "prod-qwen");
        
        List<ILoggingEvent> warnings = refreshAndCaptureWarnings();
        
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).getFormattedMessage().contains("prodqwen"));
        assertTrue(warnings.get(0).getFormattedMessage().contains("can not run"));
    }
    
    @Test
    void testRefreshWarnsWhenSelectedConnectionDoesNotExist() {
        when(configStorage.isAvailable()).thenReturn(false);
        when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
        environment.setProperty("nacos.copilot.selectedConnection", "unknown");
        
        List<ILoggingEvent> warnings = refreshAndCaptureWarnings();
        
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).getFormattedMessage().contains("unknown"));
    }
    
    @Test
    void testRefreshDoesNotWarnWithoutSelection() {
        when(configStorage.isAvailable()).thenReturn(false);
        when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
        
        assertTrue(refreshAndCaptureWarnings().isEmpty());
    }
    
    @Test
    void testRefreshWarnsAboutDeprecatedLegacyConnection() {
        CopilotModelConnection legacy = buildConnection("test-api-key");
        when(configStorage.isAvailable()).thenReturn(false);
        when(providerReaders.readAll(any())).thenReturn(tableOf(legacy));
        
        List<ILoggingEvent> warnings = refreshAndCaptureWarnings();
        
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).getFormattedMessage().contains("legacy"));
        assertTrue(warnings.get(0).getFormattedMessage().contains("nacos.copilot.connections"));
    }
    
    @Test
    void testRefreshDoesNotWarnAboutLegacyForDeploymentConnection() {
        CopilotModelConnection deployment =
            buildConnection("test-api-key", ConnectionSource.DEPLOYMENT);
        when(configStorage.isAvailable()).thenReturn(false);
        when(providerReaders.readAll(any())).thenReturn(tableOf(deployment));
        
        assertTrue(refreshAndCaptureWarnings().isEmpty());
    }
    
    @Test
    void testInitInitializesStudioOnce() {
        try (MockedStatic<StudioManager> studio = mockStatic(StudioManager.class)) {
            StudioManager.Builder builder = mockStudio(studio);
            when(configStorage.isAvailable()).thenReturn(false);
            when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
            environment.setProperty("nacos.copilot.studioUrl", "http://studio");
            environment.setProperty("nacos.copilot.studioProject", "project");
            
            copilotAgentManager.init();
            
            studio.verify(StudioManager::init, times(1));
            verify(builder, times(1)).initialize();
        }
    }
    
    @Test
    void testRefreshKeepsStudioWhenConfigurationIsUnchanged() {
        try (MockedStatic<StudioManager> studio = mockStatic(StudioManager.class)) {
            StudioManager.Builder builder = mockStudio(studio);
            when(configStorage.isAvailable()).thenReturn(false);
            when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
            environment.setProperty("nacos.copilot.studioUrl", "http://studio");
            environment.setProperty("nacos.copilot.studioProject", "project");
            
            copilotAgentManager.refreshConfig();
            copilotAgentManager.refreshConfig();
            
            studio.verify(StudioManager::init, times(1));
            verify(builder, times(1)).initialize();
        }
    }
    
    @Test
    void testRefreshReinitializesStudioWhenUrlChanges() {
        try (MockedStatic<StudioManager> studio = mockStatic(StudioManager.class)) {
            StudioManager.Builder builder = mockStudio(studio);
            when(configStorage.isAvailable()).thenReturn(false);
            when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
            environment.setProperty("nacos.copilot.studioUrl", "http://studio");
            environment.setProperty("nacos.copilot.studioProject", "project");
            
            copilotAgentManager.refreshConfig();
            environment.setProperty("nacos.copilot.studioUrl", "http://studio-2");
            copilotAgentManager.refreshConfig();
            
            studio.verify(StudioManager::init, times(2));
            verify(builder, times(2)).initialize();
        }
    }
    
    @Test
    void testRefreshRecoversStudioAfterFailedReconfiguration() {
        try (MockedStatic<StudioManager> studio = mockStatic(StudioManager.class)) {
            int[] attempts = {0};
            StudioManager.Builder builder = mockStudio(studio, invocation -> {
                attempts[0]++;
                if (attempts[0] == 2) {
                    // AgentScope calls StudioManager.shutdown() when initialization fails.
                    studioInitialized.set(false);
                    return Mono.error(new IllegalStateException("studio unavailable"));
                }
                studioInitialized.set(true);
                return Mono.empty();
            });
            when(configStorage.isAvailable()).thenReturn(false);
            when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
            environment.setProperty("nacos.copilot.studioUrl", "http://studio-a");
            environment.setProperty("nacos.copilot.studioProject", "project");
            
            copilotAgentManager.refreshConfig();
            environment.setProperty("nacos.copilot.studioUrl", "http://studio-b");
            copilotAgentManager.refreshConfig();
            environment.setProperty("nacos.copilot.studioUrl", "http://studio-a");
            copilotAgentManager.refreshConfig();
            
            studio.verify(StudioManager::init, times(3));
            verify(builder, times(3)).initialize();
            assertTrue(studioInitialized.get());
        }
    }
    
    @Test
    void testRefreshReinitializesStudioWhenInitializedStateIsCleared() {
        try (MockedStatic<StudioManager> studio = mockStatic(StudioManager.class)) {
            StudioManager.Builder builder = mockStudio(studio);
            when(configStorage.isAvailable()).thenReturn(false);
            when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
            environment.setProperty("nacos.copilot.studioUrl", "http://studio");
            environment.setProperty("nacos.copilot.studioProject", "project");
            
            copilotAgentManager.refreshConfig();
            studioInitialized.set(false);
            copilotAgentManager.refreshConfig();
            
            studio.verify(StudioManager::init, times(2));
            verify(builder, times(2)).initialize();
        }
    }
    
    @Test
    void testRefreshRetriesStudioAfterFailureClearsCachedConfiguration() {
        try (MockedStatic<StudioManager> studio = mockStatic(StudioManager.class)) {
            int[] attempts = {0};
            StudioManager.Builder builder = mockStudio(studio, invocation -> {
                attempts[0]++;
                if (attempts[0] == 2) {
                    return Mono.error(new IllegalStateException("studio unavailable"));
                }
                studioInitialized.set(true);
                return Mono.empty();
            });
            when(configStorage.isAvailable()).thenReturn(false);
            when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
            environment.setProperty("nacos.copilot.studioUrl", "http://studio-a");
            environment.setProperty("nacos.copilot.studioProject", "project");
            
            copilotAgentManager.refreshConfig();
            environment.setProperty("nacos.copilot.studioUrl", "http://studio-b");
            copilotAgentManager.refreshConfig();
            environment.setProperty("nacos.copilot.studioUrl", "http://studio-a");
            copilotAgentManager.refreshConfig();
            
            studio.verify(StudioManager::init, times(3));
            verify(builder, times(3)).initialize();
        }
    }
    
    @Test
    void testStudioInitializationRunsOffTheRefreshThread() {
        try (MockedStatic<StudioManager> studio = mockStatic(StudioManager.class)) {
            StudioManager.Builder builder = mockStudio(studio);
            when(configStorage.isAvailable()).thenReturn(false);
            when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
            environment.setProperty("nacos.copilot.studioUrl", "http://studio");
            List<Runnable> queued = new ArrayList<>();
            CopilotAgentManager manager = managerWithStudioExecutor(queued::add);
            
            manager.refreshConfig();
            
            assertEquals(1, queued.size());
            studio.verify(StudioManager::init, never());
            queued.get(0).run();
            studio.verify(StudioManager::init, times(1));
            verify(builder).initialize();
        }
    }
    
    @Test
    void testSupersededStudioInitializationIsIgnored() {
        try (MockedStatic<StudioManager> studio = mockStatic(StudioManager.class)) {
            StudioManager.Builder builder = mockStudio(studio);
            when(configStorage.isAvailable()).thenReturn(false);
            when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
            environment.setProperty("nacos.copilot.studioUrl", "http://studio-a");
            List<Runnable> queued = new ArrayList<>();
            CopilotAgentManager manager = managerWithStudioExecutor(queued::add);
            manager.refreshConfig();
            environment.setProperty("nacos.copilot.studioUrl", "http://studio-b");
            manager.refreshConfig();
            
            assertEquals(2, queued.size());
            queued.get(0).run();
            studio.verify(StudioManager::init, never());
            queued.get(1).run();
            studio.verify(StudioManager::init, times(1));
            verify(builder).studioUrl("http://studio-b");
        }
    }
    
    @Test
    void testClearingStudioUrlSupersedesPendingInitialization() {
        try (MockedStatic<StudioManager> studio = mockStatic(StudioManager.class)) {
            when(configStorage.isAvailable()).thenReturn(false);
            when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
            environment.setProperty("nacos.copilot.studioUrl", "http://studio-a");
            List<Runnable> queued = new ArrayList<>();
            CopilotAgentManager manager = managerWithStudioExecutor(queued::add);
            manager.refreshConfig();
            environment.setProperty("nacos.copilot.studioUrl", "");
            manager.refreshConfig();
            
            assertEquals(1, queued.size());
            queued.get(0).run();
            studio.verify(StudioManager::init, never());
        }
    }
    
    @Test
    void testClearingStudioUrlShutsDownInitializedStudio() {
        try (MockedStatic<StudioManager> studio = mockStatic(StudioManager.class)) {
            mockStudio(studio);
            when(configStorage.isAvailable()).thenReturn(false);
            when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
            environment.setProperty("nacos.copilot.studioUrl", "http://studio-a");
            
            copilotAgentManager.refreshConfig();
            environment.setProperty("nacos.copilot.studioUrl", "");
            copilotAgentManager.refreshConfig();
            
            studio.verify(StudioManager::shutdown, times(1));
        }
    }
    
    @Test
    void testSlowStudioInitializationIsAbandonedAtTheDeadline() throws Exception {
        CountDownLatch slowRequest = new CountDownLatch(1);
        CountDownLatch releaseSlow = new CountDownLatch(1);
        HttpServer slowStudio = studioServer(exchange -> {
            slowRequest.countDown();
            awaitQuietly(releaseSlow, 30000);
            respondJson(exchange, 200);
        });
        ExecutorService executor = studioTestExecutor();
        AtomicReference<Runnable> deadline = new AtomicReference<>();
        ScheduledExecutorService deadlines = mock(ScheduledExecutorService.class);
        when(deadlines.schedule(any(Runnable.class), anyLong(), any(TimeUnit.class)))
            .thenAnswer(invocation -> {
                deadline.set(invocation.getArgument(0));
                return null;
            });
        CopilotAgentManager manager = managerWithDeadline(executor, Duration.ofMinutes(5),
            deadlines);
        Logger logger = (Logger) LoggerFactory.getLogger(CopilotAgentManager.class);
        ListAppender<ILoggingEvent> events = new ListAppender<>();
        events.start();
        logger.addAppender(events);
        try {
            when(configStorage.isAvailable()).thenReturn(false);
            when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
            environment.setProperty("nacos.copilot.studioUrl", studioUrl(slowStudio));
            
            manager.refreshConfig();
            
            assertTrue(slowRequest.await(10, TimeUnit.SECONDS),
                "the slow Studio endpoint never received the registration request");
            assertNotNull(deadline.get(), "the Studio deadline was never scheduled");
            
            deadline.get().run();
            deadline.get().run();
            
            assertTrue(events.list.stream()
                .anyMatch(event -> event.getFormattedMessage().contains("was abandoned")));
            assertFalse(StudioManager.isInitialized());
        } finally {
            logger.detachAppender(events);
            events.stop();
            releaseSlow.countDown();
            StudioManager.shutdown();
            manager.destroy();
            slowStudio.stop(0);
            executor.shutdownNow();
        }
    }
    
    @Test
    void testExpiredAttemptDoesNotClearSuccessorStateWhenDeadlineResumesLate() throws Exception {
        CopilotAgentManager manager = new CopilotAgentManager(configStorage, providerReaders,
            modelResolver, modelRouter, environment, Runnable::run);
        CountDownLatch cancelPaused = new CountDownLatch(1);
        CountDownLatch resumeCancel = new CountDownLatch(1);
        FutureTask<Object> blockingCancel = new FutureTask<>(() -> null) {
            
            @Override
            public boolean cancel(boolean mayInterruptIfRunning) {
                cancelPaused.countDown();
                awaitQuietly(resumeCancel, 30000);
                return true;
            }
        };
        Class<?> attemptType = Class.forName(
            "com.alibaba.nacos.copilot.config.CopilotAgentManager$StudioInitAttempt");
        Object expiredAttempt = newAttempt(attemptType, 1L, blockingCancel);
        setField(manager, "studioAttempt", expiredAttempt);
        ((AtomicLong) getField(manager, "studioGeneration")).set(1L);
        setField(manager, "activeStudioUrl", "http://studio-successor");
        setField(manager, "activeStudioProject", "project");
        
        Method abandon = CopilotAgentManager.class.getDeclaredMethod("abandonStudioAttempt",
            attemptType);
        abandon.setAccessible(true);
        Thread watchdog = new Thread(() -> {
            try {
                abandon.invoke(manager, expiredAttempt);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }, "studio-deadline");
        try {
            // The deadline passes its checks and cancels the expired attempt, then pauses
            // before it clears the active state. A successor takes over in the meantime.
            watchdog.start();
            assertTrue(cancelPaused.await(10, TimeUnit.SECONDS),
                "the deadline never reached the expired attempt's cancellation");
            Object successorAttempt = newAttempt(attemptType, 2L, new FutureTask<>(() -> null));
            ((AtomicLong) getField(manager, "studioGeneration")).set(2L);
            setField(manager, "studioAttempt", successorAttempt);
            
            resumeCancel.countDown();
            watchdog.join(TimeUnit.SECONDS.toMillis(10));
            
            assertFalse(watchdog.isAlive(), "the expired attempt never finished abandoning");
            assertEquals("http://studio-successor", getField(manager, "activeStudioUrl"));
            assertEquals("project", getField(manager, "activeStudioProject"));
            assertSame(successorAttempt, getField(manager, "studioAttempt"));
        } finally {
            resumeCancel.countDown();
            setField(getField(manager, "studioAttempt"), "finished", true);
            manager.destroy();
        }
    }
    
    @Test
    void testSupersededSlowStudioInitializationDoesNotHoldUpTheNextEndpoint() throws Exception {
        CountDownLatch slowRequest = new CountDownLatch(1);
        CountDownLatch releaseSlow = new CountDownLatch(1);
        CountDownLatch fastRequest = new CountDownLatch(1);
        HttpServer slowStudio = studioServer(exchange -> {
            slowRequest.countDown();
            awaitQuietly(releaseSlow, 30000);
            respondJson(exchange, 200);
        });
        HttpServer fastStudio = studioServer(exchange -> {
            fastRequest.countDown();
            respondJson(exchange, 503);
        });
        ExecutorService executor = studioTestExecutor();
        // The deadline is injected as a no-op: this case only asserts that the latest endpoint
        // does not queue behind the hung one, so it must not depend on wall-clock timing.
        ScheduledExecutorService deadlines = mock(ScheduledExecutorService.class);
        CopilotAgentManager manager = managerWithDeadline(executor, Duration.ofMinutes(5),
            deadlines);
        try {
            when(configStorage.isAvailable()).thenReturn(false);
            when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
            environment.setProperty("nacos.copilot.studioUrl", studioUrl(slowStudio));
            manager.refreshConfig();
            assertTrue(slowRequest.await(10, TimeUnit.SECONDS),
                "the slow Studio endpoint never received the registration request");
            
            environment.setProperty("nacos.copilot.studioUrl", studioUrl(fastStudio));
            manager.refreshConfig();
            
            assertTrue(fastRequest.await(5, TimeUnit.SECONDS),
                "the latest Studio endpoint waited for the hung initialization");
        } finally {
            releaseSlow.countDown();
            StudioManager.shutdown();
            manager.destroy();
            slowStudio.stop(0);
            fastStudio.stop(0);
            executor.shutdownNow();
        }
    }
    
    @Test
    void testDeadlineAfterSuccessfulInitializationDoesNotTearDownStudio() throws Exception {
        try (MockedStatic<StudioManager> studio = mockStatic(StudioManager.class)) {
            mockStudio(studio);
            // Static mocks are thread-local, so the initialization task must run inline.
            ExecutorService executor = inlineExecutorService();
            AtomicReference<Runnable> deadline = new AtomicReference<>();
            ScheduledExecutorService deadlines = mock(ScheduledExecutorService.class);
            when(deadlines.schedule(any(Runnable.class), anyLong(), any(TimeUnit.class)))
                .thenAnswer(invocation -> {
                    deadline.set(invocation.getArgument(0));
                    return null;
                });
            CopilotAgentManager manager = managerWithDeadline(executor, Duration.ofMinutes(5),
                deadlines);
            try {
                when(configStorage.isAvailable()).thenReturn(false);
                when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
                environment.setProperty("nacos.copilot.studioUrl", "http://studio-a");
                manager.refreshConfig();
                assertEquals("http://studio-a", getField(manager, "activeStudioUrl"));
                assertNotNull(deadline.get(), "the Studio deadline was never scheduled");
                
                // The deadline fires after the endpoint was published. It must recognize the
                // attempt as finished instead of clearing the active endpoint and shutting down.
                deadline.get().run();
                
                assertEquals("http://studio-a", getField(manager, "activeStudioUrl"));
                studio.verify(StudioManager::shutdown, never());
            } finally {
                manager.destroy();
            }
        }
    }
    
    @Test
    void testSupersededRefreshDoesNotReinitializeStudio() throws Exception {
        try (MockedStatic<StudioManager> studio = mockStatic(StudioManager.class)) {
            mockStudio(studio);
            when(configStorage.isAvailable()).thenReturn(false);
            when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
            environment.setProperty("nacos.copilot.studioUrl", "http://studio-a");
            copilotAgentManager.refreshConfig();
            CopilotProperties staleConfig = copilotAgentManager.getConfig();
            studio.verify(StudioManager::init, times(1));
            
            environment.setProperty("nacos.copilot.studioUrl", "");
            copilotAgentManager.refreshConfig();
            studio.verify(StudioManager::shutdown, times(1));
            
            long staleGeneration =
                ((AtomicLong) getField(copilotAgentManager, "studioGeneration")).get() - 1;
            Method initStudio = CopilotAgentManager.class.getDeclaredMethod("initStudio",
                CopilotProperties.class, long.class);
            initStudio.setAccessible(true);
            initStudio.invoke(copilotAgentManager, staleConfig, staleGeneration);
            
            // A refresh published before the current snapshot must not restore a cleared
            // endpoint, even when it reaches initStudio after the newer refresh finished.
            studio.verify(StudioManager::init, times(1));
            assertNull(getField(copilotAgentManager, "activeStudioUrl"));
        }
    }
    
    @Test
    void testStoredConfigurationInheritsDefaultsForAbsentFields() {
        when(configStorage.isAvailable()).thenReturn(true);
        when(configStorage.getSnapshot())
            .thenReturn(snapshotOf("{\"selectedConnection\":\"alpha\"}"));
        when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
        
        copilotAgentManager.refreshConfig();
        
        assertEquals("qwen-turbo", copilotAgentManager.getConfig().getModel());
        assertEquals("alpha", copilotAgentManager.getConfig().getSelectedConnection());
    }
    
    @Test
    void testStoredNullClearsFieldInsteadOfInheritingDefault() {
        when(configStorage.isAvailable()).thenReturn(true);
        when(configStorage.getSnapshot()).thenReturn(snapshotOf("{\"model\":null}"));
        when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
        
        copilotAgentManager.refreshConfig();
        
        assertNull(copilotAgentManager.getConfig().getModel());
    }
    
    @Test
    void testStoredBlankStringClearsFieldInsteadOfInheritingDefault() {
        when(configStorage.isAvailable()).thenReturn(true);
        when(configStorage.getSnapshot()).thenReturn(
            snapshotOf("{\"studioUrl\":\"   \",\"studioProject\":\"   \"}"));
        when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
        
        copilotAgentManager.refreshConfig();
        
        assertNull(copilotAgentManager.getConfig().getStudioUrl());
        assertNull(copilotAgentManager.getConfig().getStudioProject());
    }
    
    @Test
    void testStoredFalseIsARealValue() {
        when(configStorage.isAvailable()).thenReturn(true);
        when(configStorage.getSnapshot()).thenReturn(snapshotOf("{\"enabled\":false}"));
        when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
        environment.setProperty("nacos.copilot.enabled", "true");
        
        copilotAgentManager.refreshConfig();
        
        assertFalse(copilotAgentManager.isEnabled());
    }
    
    @Test
    void testStoredBlankApiKeyBlocksEnvironmentFallback() {
        when(configStorage.isAvailable()).thenReturn(true);
        when(configStorage.getSnapshot()).thenReturn(snapshotOf("{\"apiKey\":\"\"}"));
        when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
        
        copilotAgentManager.refreshConfig();
        
        assertNull(copilotAgentManager.getConfig().getApiKey());
        assertEquals(Boolean.TRUE, copilotAgentManager.getConfig().getApiKeyCleared());
    }
    
    @Test
    void testDeploymentBlankApiKeyClearsStoredCredential() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("nacos.copilot.apiKey", "");
        CopilotAgentManager manager = new CopilotAgentManager(configStorage,
            providerReaders, modelResolver, modelRouter, environment);
        when(configStorage.isAvailable()).thenReturn(true);
        when(configStorage.getSnapshot())
            .thenReturn(snapshotOf("{\"apiKey\":\"console-key\"}"));
        when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
        
        manager.refreshConfig();
        
        assertNull(manager.getConfig().getApiKey());
        assertEquals(Boolean.TRUE, manager.getConfig().getApiKeyCleared());
    }
    
    @Test
    void testStoredClearDoesNotOverrideDeploymentValue() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("nacos.copilot.apiKey", "deploy-key");
        CopilotAgentManager manager = new CopilotAgentManager(configStorage,
            providerReaders, modelResolver, modelRouter, environment);
        when(configStorage.isAvailable()).thenReturn(true);
        when(configStorage.getSnapshot()).thenReturn(snapshotOf("{\"apiKey\":null}"));
        when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
        
        manager.refreshConfig();
        
        assertEquals("deploy-key", manager.getConfig().getApiKey());
        assertNull(manager.getConfig().getApiKeyCleared());
    }
    
    @ParameterizedTest
    @MethodSource("legacyCredentialCases")
    void testLegacyCredentialPrecedence(String storedJson, boolean deploymentDeclared,
        String deploymentKey, String expectedKey, CredentialSource expectedSource) {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("COPILOT_API_KEY", "env-key");
        if (deploymentDeclared) {
            Map<String, Object> fields = new LinkedHashMap<>();
            fields.put("nacos.copilot.apiKey", deploymentKey);
            environment.getPropertySources().addFirst(new MapPropertySource("deployment", fields));
        }
        when(configStorage.isAvailable()).thenReturn(true);
        when(configStorage.getSnapshot()).thenReturn(snapshotOf(storedJson));
        CopilotAgentManager manager = managerWithRealReaders(environment);
        
        manager.refreshConfig();
        
        CopilotConnectionInfo legacy = manager.getConnectionStatus().getConnections().get(0);
        assertEquals(expectedSource, legacy.getActualSource());
        assertEquals(expectedKey != null, legacy.isApiKeyConfigured());
        // A missing credential is a call-time condition, not an invalid declaration.
        assertTrue(legacy.isConfigValid());
        if (expectedKey == null) {
            assertEquals(Boolean.TRUE, manager.getConfig().getApiKeyCleared());
        }
        verifyNoInteractions(modelResolver);
    }
    
    private static Stream<Arguments> legacyCredentialCases() {
        return Stream.of(
            Arguments.of("{\"apiKey\":\"stored-key\"}", true, "deploy-key", "deploy-key",
                CredentialSource.DEPLOYMENT),
            Arguments.of("{\"apiKey\":\"stored-key\"}", false, null, "stored-key",
                CredentialSource.CONSOLE),
            Arguments.of("{}", false, null, "env-key", CredentialSource.ENVIRONMENT),
            Arguments.of("{\"apiKey\":\"stored-key\"}", true, "", null, null),
            Arguments.of("{\"apiKey\":\"stored-key\"}", true, "   ", null, null),
            Arguments.of("{\"apiKey\":\"stored-key\"}", true, null, null, null),
            Arguments.of("{\"apiKey\":null}", false, null, null, null),
            Arguments.of("{\"apiKey\":\"\"}", false, null, null, null),
            Arguments.of("{\"apiKey\":\"   \"}", false, null, null, null),
            Arguments.of("{\"apiKeyCleared\":true}", false, null, null, null),
            Arguments.of("{\"apiKey\":null}", true, "deploy-key", "deploy-key",
                CredentialSource.DEPLOYMENT),
            Arguments.of("{\"apiKeyCleared\":true}", true, "deploy-key", "deploy-key",
                CredentialSource.DEPLOYMENT));
    }
    
    @Test
    void testRefreshUsesPureDefaultsAfterCurrentDeclarationsAreRemoved() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("nacos.copilot.enabled", "false")
            .withProperty("nacos.copilot.model", "old-model")
            .withProperty("nacos.copilot.apiKey", "old-key")
            .withProperty("nacos.copilot.defaultNamespace", "old-namespace")
            .withProperty("nacos.copilot.studioProject", "old-project")
            .withProperty("nacos.copilot.selectedConnection", "old-choice");
        CopilotAgentManager manager = new CopilotAgentManager(configStorage,
            providerReaders, modelResolver, modelRouter, environment);
        when(configStorage.isAvailable()).thenReturn(false);
        when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
        manager.refreshConfig();
        environment.getPropertySources().remove("mockProperties");
        
        manager.refreshConfig();
        
        CopilotProperties config = manager.getConfig();
        assertTrue(config.isEnabled());
        assertEquals("qwen-turbo", config.getModel());
        assertEquals("public", config.getDefaultNamespace());
        assertEquals("NacosCopilot", config.getStudioProject());
        assertNull(config.getApiKey());
        assertNull(config.getSelectedConnection());
        assertEquals(SelectionSource.NONE, manager.getConnectionStatus().getSelectionSource());
    }
    
    @ParameterizedTest
    @MethodSource("legacyDeclarationCases")
    void testLegacyExistsOnlyForActualDeclarations(String storedJson, String deploymentModel,
        boolean expectedLegacy, boolean expectedConfigValid) {
        MockEnvironment environment = new MockEnvironment();
        if (deploymentModel != null) {
            environment.setProperty("nacos.copilot.model", deploymentModel);
        }
        when(configStorage.isAvailable()).thenReturn(true);
        when(configStorage.getSnapshot()).thenReturn(snapshotOf(storedJson));
        CopilotAgentManager manager = managerWithRealReaders(environment);
        
        List<ILoggingEvent> warnings = refreshAndCaptureWarnings(manager);
        
        assertEquals(expectedLegacy ? 1 : 0, manager.getConnectionStatus().getConnections().size());
        assertEquals(expectedLegacy ? 1 : 0, warnings.size());
        if (expectedLegacy) {
            CopilotConnectionInfo legacy =
                manager.getConnectionStatus().getConnections().get(0);
            assertEquals(expectedConfigValid, legacy.isConfigValid());
            assertFalse(legacy.isApiKeyConfigured());
        }
        verifyNoInteractions(modelResolver);
    }
    
    private static Stream<Arguments> legacyDeclarationCases() {
        return Stream.of(Arguments.of("{}", null, false, false),
            Arguments.of("{\"selectedConnection\":null}", null, false, false),
            Arguments.of("{\"model\":\"qwen-turbo\"}", null, true, true),
            Arguments.of("{}", "qwen-turbo", true, true),
            Arguments.of("{\"model\":null}", null, true, false),
            Arguments.of("{}", "", true, false),
            Arguments.of("{\"apiKey\":null}", null, true, true));
    }
    
    @Test
    void testDeploymentConnectionNamedLegacyDoesNotWarnOrInheritLegacyFields() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("nacos.copilot.connections.LEGACY.model", "deployment-model");
        when(configStorage.isAvailable()).thenReturn(true);
        when(configStorage.getSnapshot())
            .thenReturn(snapshotOf("{\"apiKey\":\"stored-key\",\"model\":\"stored-model\"}"));
        CopilotAgentManager manager = managerWithRealReaders(environment);
        
        List<ILoggingEvent> warnings = refreshAndCaptureWarnings(manager);
        
        assertTrue(warnings.isEmpty());
        CopilotConnectionInfo connection = manager.getConnectionStatus().getConnections().get(0);
        assertEquals(ConnectionSource.DEPLOYMENT, connection.getSource());
        assertEquals("deployment-model", connection.getModel());
        assertNull(connection.getProviderId());
        assertFalse(connection.isApiKeyConfigured());
        assertFalse(connection.isConfigValid());
        assertTrue(connection.getInvalidReason().contains("providerId"));
        verifyNoInteractions(modelResolver);
    }
    
    @Test
    void testRefreshReadersUseSameCapturedGenerationDespiteEnvironmentMutation() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("nacos.copilot.selectedConnection", "alpha")
            .withProperty("nacos.copilot.model", "qwen-plus")
            .withProperty("COPILOT_API_KEY", "env-before")
            .withProperty("MODEL", "qwen-max")
            .withProperty("nacos.copilot.connections.alpha.providerId", "dashscope")
            .withProperty("nacos.copilot.connections.alpha.model", "${MODEL}")
            .withProperty("nacos.copilot.connections.alpha.apiKey", "${COPILOT_API_KEY}");
        when(configStorage.isAvailable()).thenReturn(false);
        CopilotConnectionValidator validator = mock(CopilotConnectionValidator.class);
        when(validator.validate(any())).thenAnswer(invocation -> invocation.getArgument(0));
        ProviderReaderAggregator realReaders = new ProviderReaderAggregator(Arrays.asList(
            new DeploymentConfigProviderReader(),
            new LegacyConfigProviderReader()), validator);
        when(providerReaders.readAll(any())).thenAnswer(invocation -> {
            environment.setProperty("nacos.copilot.selectedConnection", "beta");
            environment.setProperty("nacos.copilot.model", "qwen-turbo");
            environment.setProperty("COPILOT_API_KEY", "env-after");
            environment.setProperty("MODEL", "qwen-turbo");
            ConnectionTable table = realReaders.readAll(invocation.getArgument(0));
            assertEquals("qwen-max", table.get("alpha").getModel());
            assertEquals("env-before", table.get("alpha").getApiKey());
            assertEquals("qwen-plus", table.get("legacy").getModel());
            assertEquals("env-before", table.get("legacy").getApiKey());
            return table;
        });
        CopilotAgentManager manager = new CopilotAgentManager(configStorage,
            providerReaders, modelResolver, new DefaultCopilotModelRouter(), environment);
        
        manager.refreshConfig();
        
        assertEquals("alpha", manager.getConfig().getSelectedConnection());
        assertEquals("alpha", manager.getConnectionStatus().getActiveConnection());
        assertEquals(SelectionSource.DEPLOYMENT,
            manager.getConnectionStatus().getSelectionSource());
    }
    
    @Test
    void testCapturedSourcesKeepRelaxedPrecedenceAndResolvePlaceholders() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("nacos.copilot.api-key", "lower-key")
            .withProperty("nacos.copilot.selected-connection", "lower-choice")
            .withProperty("nacos.copilot.connections.alpha.providerId", "dashscope")
            .withProperty("nacos.copilot.connections.alpha.model", "lower-model")
            .withProperty("nacos.copilot.connections.alpha.apiKey", "lower-key")
            .withProperty("KEY", "lower-placeholder");
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("nacos.copilot.apiKey", "${KEY}");
        fields.put("nacos.copilot.selectedConnection", "alpha");
        fields.put("nacos.copilot.connections.alpha.model", "higher-model");
        fields.put("nacos.copilot.connections.alpha.apiKey", "");
        fields.put("KEY", "higher-placeholder");
        environment.getPropertySources().addFirst(new MapPropertySource("higher", fields));
        when(configStorage.isAvailable()).thenReturn(false);
        CopilotAgentManager manager = managerWithRealReaders(environment);
        
        manager.refreshConfig();
        
        assertEquals("higher-placeholder", manager.getConfig().getApiKey());
        assertEquals("alpha", manager.getConfig().getSelectedConnection());
        CopilotConnectionInfo alpha = manager.getConnectionStatus().getConnections().get(0);
        assertEquals("higher-model", alpha.getModel());
        assertEquals("dashscope", alpha.getProviderId());
        assertFalse(alpha.isApiKeyConfigured());
        assertTrue(alpha.isConfigValid());
        assertNull(alpha.getInvalidReason());
        assertNull(alpha.getActualSource());
    }
    
    @Test
    void testDeploymentNullClearBlocksLowerPropertySources() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("nacos.copilot.api-key", "lower-key")
            .withProperty("nacos.copilot.selected-connection", "lower-choice")
            .withProperty("COPILOT_API_KEY", "env-key");
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("nacos.copilot.apiKey", null);
        fields.put("nacos.copilot.selectedConnection", null);
        environment.getPropertySources().addFirst(new MapPropertySource("higher", fields));
        when(configStorage.isAvailable()).thenReturn(true);
        when(configStorage.getSnapshot())
            .thenReturn(snapshotOf("{\"apiKey\":\"stored-key\","
                + "\"selectedConnection\":\"stored\"}"));
        CopilotAgentManager manager = managerWithRealReaders(environment);
        
        manager.refreshConfig();
        
        assertNull(manager.getConfig().getApiKey());
        assertNull(manager.getConfig().getSelectedConnection());
        assertEquals(SelectionSource.NONE, manager.getConnectionStatus().getSelectionSource());
        CopilotConnectionInfo legacy = manager.getConnectionStatus().getConnections().get(0);
        assertFalse(legacy.isApiKeyConfigured());
        assertNull(legacy.getActualSource());
        verifyNoInteractions(modelResolver);
    }
    
    @ParameterizedTest
    @ValueSource(strings = {"not-a-boolean", ""})
    void testInvalidDeploymentEnabledFailsRefreshAndKeepsPreviousSnapshot(
        String invalidEnabled) {
        environment.setProperty("nacos.copilot.enabled", "false");
        when(configStorage.isAvailable()).thenReturn(true);
        when(configStorage.getSnapshot()).thenReturn(snapshotOf(
            "{\"enabled\":true,\"selectedConnection\":\"Prod-Qwen\"}"));
        CopilotModelConnection connection =
            buildConnection("configured-key", ConnectionSource.DEPLOYMENT);
        when(providerReaders.readAll(any())).thenReturn(tableOf(connection));
        CopilotAgentManager manager = new CopilotAgentManager(configStorage,
            providerReaders, modelResolver, new DefaultCopilotModelRouter(), environment);
        manager.refreshConfig();
        assertFalse(manager.getConfig().isEnabled());
        
        environment.setProperty("nacos.copilot.enabled", invalidEnabled);
        
        assertThrows(RuntimeException.class, manager::refreshConfig);
        assertFalse(manager.getConfig().isEnabled());
        assertEquals("prodqwen", manager.getConfig().getSelectedConnection());
        CopilotConnectionStatus status = manager.getConnectionStatus();
        assertEquals(SelectionSource.STORED, status.getSelectionSource());
        assertNull(status.getActiveConnection());
        assertNull(manager.createAgent("test prompt"));
        verify(providerReaders, times(1)).readAll(any());
    }
    
    @ParameterizedTest
    @ValueSource(strings = {"not-a-boolean", ""})
    void testInitKeepsDisabledSnapshotWhenDeploymentEnabledIsInvalid(String invalidEnabled) {
        environment.setProperty("nacos.copilot.enabled", invalidEnabled);
        when(configStorage.isAvailable()).thenReturn(false);
        
        copilotAgentManager.init();
        
        assertNull(copilotAgentManager.getConfig());
        assertFalse(copilotAgentManager.isEnabled());
        assertNull(copilotAgentManager.createAgent("test prompt"));
        CopilotConnectionStatus status = copilotAgentManager.getConnectionStatus();
        assertTrue(status.getConnections().isEmpty());
        assertEquals(SelectionSource.NONE, status.getSelectionSource());
        verifyNoInteractions(providerReaders);
    }
    
    @Test
    void testMalformedDeploymentConnectionReplacesStoredLegacyWithoutRestoringCredential() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("nacos.copilot.connections.legacy.providerId", "dashscope")
            .withProperty("nacos.copilot.connections.legacy.model", "deployment-model")
            .withProperty("nacos.copilot.connections.legacy.stream", "not-a-boolean");
        when(configStorage.isAvailable()).thenReturn(true);
        when(configStorage.getSnapshot()).thenReturn(snapshotOf(
            "{\"apiKey\":\"stored-key\",\"model\":\"stored-model\"}"));
        CopilotAgentManager manager = managerWithRealReaders(environment);
        
        manager.refreshConfig();
        
        CopilotConnectionStatus status = manager.getConnectionStatus();
        assertEquals(1, status.getConnections().size());
        CopilotConnectionInfo connection = status.getConnections().get(0);
        assertEquals("legacy", connection.getName());
        assertEquals(ConnectionSource.DEPLOYMENT, connection.getSource());
        assertFalse(connection.isConfigValid());
        assertTrue(connection.getInvalidReason().contains("declaration"));
        assertFalse(connection.isApiKeyConfigured());
        assertNull(connection.getActualSource());
        assertNull(status.getActiveConnection());
        verifyNoInteractions(modelResolver);
    }
    
    @Test
    void testGetActiveConnectionNameReturnsRoutedConnection() {
        StoredCopilotConfig stored = snapshotOf(
            "{\"enabled\":true,\"selectedConnection\":\"prod-qwen\"}");
        CopilotModelConnection connection = buildConnection("test-api-key",
            ConnectionSource.DEPLOYMENT);
        CopilotAgentManager manager = new CopilotAgentManager(configStorage,
            providerReaders, modelResolver, new DefaultCopilotModelRouter(),
            new MockEnvironment(), Runnable::run);
        when(configStorage.isAvailable()).thenReturn(true);
        when(configStorage.getSnapshot()).thenReturn(stored);
        when(providerReaders.readAll(any())).thenReturn(tableOf(connection));
        
        manager.refreshConfig();
        
        assertEquals("prodqwen", manager.getActiveConnectionName());
    }
    
    @Test
    void testCreateAgentWithoutSystemPrompt() {
        CopilotModelConnection connection = buildConnection("test-api-key");
        when(configStorage.isAvailable()).thenReturn(false);
        when(providerReaders.readAll(any())).thenReturn(tableOf(connection));
        environment.setProperty("nacos.copilot.enabled", "true");
        when(modelRouter.candidates(any(), any()))
            .thenReturn(Collections.singletonList(connection));
        when(modelResolver.resolve(connection)).thenReturn(mockModel());
        copilotAgentManager.refreshConfig();
        
        ReActAgent agent = copilotAgentManager.createAgent(null);
        
        assertNotNull(agent);
    }
    
    @Test
    void testCreateAgentLogsExceptionTypeWhenFailureMessageIsBlank() {
        CopilotModelConnection connection = buildConnection("test-api-key");
        when(configStorage.isAvailable()).thenReturn(false);
        when(providerReaders.readAll(any())).thenReturn(tableOf(connection));
        environment.setProperty("nacos.copilot.enabled", "true");
        when(modelRouter.candidates(any(), any()))
            .thenReturn(Collections.singletonList(connection));
        when(modelResolver.resolve(connection)).thenThrow(new IllegalStateException());
        copilotAgentManager.refreshConfig();
        
        List<ILoggingEvent> warnings = captureLogs(
            () -> assertNull(copilotAgentManager.createAgent("test prompt")));
        
        assertTrue(warnings.stream().anyMatch(event -> event.getFormattedMessage()
            .contains("IllegalStateException")));
    }
    
    @Test
    void testCreateAgentTruncatesLongFailureMessage() {
        CopilotModelConnection connection = buildConnection("test-api-key");
        String longMessage = "x".repeat(250);
        when(configStorage.isAvailable()).thenReturn(false);
        when(providerReaders.readAll(any())).thenReturn(tableOf(connection));
        environment.setProperty("nacos.copilot.enabled", "true");
        when(modelRouter.candidates(any(), any()))
            .thenReturn(Collections.singletonList(connection));
        when(modelResolver.resolve(connection))
            .thenThrow(new IllegalStateException(longMessage));
        copilotAgentManager.refreshConfig();
        
        List<ILoggingEvent> warnings = captureLogs(
            () -> assertNull(copilotAgentManager.createAgent("test prompt")));
        
        assertTrue(warnings.stream().anyMatch(event -> event.getFormattedMessage()
            .contains("x".repeat(200) + "...")));
        assertFalse(warnings.stream().anyMatch(event -> event.getFormattedMessage()
            .contains(longMessage)));
    }
    
    @Test
    void testBlankStudioProjectUsesDefaultProject() {
        try (MockedStatic<StudioManager> studio = mockStatic(StudioManager.class)) {
            StudioManager.Builder builder = mockStudio(studio);
            when(configStorage.isAvailable()).thenReturn(false);
            when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
            environment.setProperty("nacos.copilot.studioUrl", "http://studio");
            environment.setProperty("nacos.copilot.studioProject", "   ");
            
            copilotAgentManager.refreshConfig();
            
            verify(builder).project("NacosCopilot");
        }
    }
    
    @Test
    void testStudioDeadlineSchedulingFailureDoesNotFailRefresh() throws Exception {
        try (MockedStatic<StudioManager> studio = mockStatic(StudioManager.class)) {
            mockStudio(studio);
            ScheduledExecutorService deadlines = mock(ScheduledExecutorService.class);
            when(deadlines.schedule(any(Runnable.class), anyLong(), any(TimeUnit.class)))
                .thenThrow(new IllegalStateException("scheduler rejected"));
            CopilotAgentManager manager = managerWithDeadline(inlineExecutorService(),
                Duration.ofMinutes(5), deadlines);
            try {
                when(configStorage.isAvailable()).thenReturn(false);
                when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
                environment.setProperty("nacos.copilot.studioUrl", "http://studio-a");
                
                List<ILoggingEvent> warnings = captureLogs(manager::refreshConfig);
                
                assertTrue(warnings.stream().anyMatch(event -> event.getFormattedMessage()
                    .contains("scheduler rejected")));
                assertEquals("http://studio-a", getField(manager, "activeStudioUrl"));
            } finally {
                manager.destroy();
            }
        }
    }
    
    @Test
    void testClearingStudioUrlToleratesShutdownFailure() throws Exception {
        try (MockedStatic<StudioManager> studio = mockStatic(StudioManager.class)) {
            mockStudio(studio);
            studio.when(StudioManager::shutdown)
                .thenThrow(new IllegalStateException("shutdown failed"));
            when(configStorage.isAvailable()).thenReturn(false);
            when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
            environment.setProperty("nacos.copilot.studioUrl", "http://studio-a");
            copilotAgentManager.refreshConfig();
            environment.setProperty("nacos.copilot.studioUrl", "");
            
            List<ILoggingEvent> warnings = captureLogs(copilotAgentManager::refreshConfig);
            
            assertNull(getField(copilotAgentManager, "activeStudioUrl"));
            assertTrue(warnings.stream().anyMatch(event -> event.getFormattedMessage()
                .contains("shutdown failed")));
        }
    }
    
    @Test
    void testStudioInitializationFailureToleratesShutdownFailure() throws Exception {
        try (MockedStatic<StudioManager> studio = mockStatic(StudioManager.class)) {
            mockStudio(studio, invocation -> Mono.error(new IllegalStateException("studio down")));
            studio.when(StudioManager::shutdown)
                .thenThrow(new IllegalStateException("shutdown failed"));
            when(configStorage.isAvailable()).thenReturn(false);
            when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
            environment.setProperty("nacos.copilot.studioUrl", "http://studio-a");
            
            List<ILoggingEvent> warnings = captureLogs(copilotAgentManager::refreshConfig);
            
            assertNull(getField(copilotAgentManager, "activeStudioUrl"));
            assertTrue(warnings.stream().anyMatch(event -> event.getFormattedMessage()
                .contains("shutdown failed")));
        }
    }
    
    @Test
    void testNullStudioConfigReleasesActiveStudio() throws Exception {
        try (MockedStatic<StudioManager> studio = mockStatic(StudioManager.class)) {
            mockStudio(studio);
            when(configStorage.isAvailable()).thenReturn(false);
            when(providerReaders.readAll(any())).thenReturn(ConnectionTable.empty());
            environment.setProperty("nacos.copilot.studioUrl", "http://studio-a");
            copilotAgentManager.refreshConfig();
            assertEquals("http://studio-a", getField(copilotAgentManager, "activeStudioUrl"));
            long generation =
                ((AtomicLong) getField(copilotAgentManager, "studioGeneration")).get();
            Method initStudio = CopilotAgentManager.class.getDeclaredMethod("initStudio",
                CopilotProperties.class, long.class);
            initStudio.setAccessible(true);
            
            initStudio.invoke(copilotAgentManager, null, generation);
            
            assertNull(getField(copilotAgentManager, "activeStudioUrl"));
            assertNull(getField(copilotAgentManager, "activeStudioProject"));
            studio.verify(StudioManager::shutdown, times(1));
        }
    }
    
    @Test
    void testAbandonedAttemptWithNoTaskDoesNotTouchNewerGeneration() throws Exception {
        try (MockedStatic<StudioManager> studio = mockStatic(StudioManager.class)) {
            CopilotAgentManager manager = new CopilotAgentManager(configStorage, providerReaders,
                modelResolver, modelRouter, environment, Runnable::run);
            Class<?> attemptType = Class.forName(
                "com.alibaba.nacos.copilot.config.CopilotAgentManager$StudioInitAttempt");
            Object attempt = newAttempt(attemptType, 1L, null);
            setField(manager, "studioAttempt", attempt);
            setField(manager, "activeStudioUrl", "http://studio-active");
            setField(manager, "activeStudioProject", "project");
            ((AtomicLong) getField(manager, "studioGeneration")).set(2L);
            Method abandon = CopilotAgentManager.class.getDeclaredMethod("abandonStudioAttempt",
                attemptType);
            abandon.setAccessible(true);
            
            abandon.invoke(manager, attempt);
            
            assertEquals("http://studio-active", getField(manager, "activeStudioUrl"));
            assertEquals("project", getField(manager, "activeStudioProject"));
            assertTrue((Boolean) getField(attempt, "abandoned"));
            studio.verify(StudioManager::shutdown, never());
        }
    }
    
    @Test
    void testPublicConstructorCreatesDaemonStudioExecutors() throws Exception {
        CopilotAgentManager manager = new CopilotAgentManager(configStorage, providerReaders,
            modelResolver, modelRouter, environment);
        try {
            Executor studioExecutor = (Executor) getField(manager, "studioExecutor");
            ScheduledExecutorService deadlineExecutor =
                (ScheduledExecutorService) getField(manager, "studioDeadlineExecutor");
            AtomicReference<String> initThread = new AtomicReference<>();
            AtomicReference<String> deadlineThread = new AtomicReference<>();
            CountDownLatch done = new CountDownLatch(2);
            studioExecutor.execute(() -> {
                Thread current = Thread.currentThread();
                initThread.set(current.getName() + ":" + current.isDaemon());
                done.countDown();
            });
            deadlineExecutor.schedule(() -> {
                Thread current = Thread.currentThread();
                deadlineThread.set(current.getName() + ":" + current.isDaemon());
                done.countDown();
            }, 0, TimeUnit.MILLISECONDS);
            
            assertTrue(done.await(10, TimeUnit.SECONDS));
            assertEquals("nacos-copilot-studio-init:true", initThread.get());
            assertEquals("nacos-copilot-studio-deadline:true", deadlineThread.get());
        } finally {
            manager.destroy();
        }
    }
    
    private CopilotAgentManager managerWithStudioExecutor(Executor studioExecutor) {
        return new CopilotAgentManager(configStorage, providerReaders, modelResolver, modelRouter,
            environment, studioExecutor);
    }
    
    private CopilotAgentManager managerWithDeadline(ExecutorService studioExecutor,
        Duration timeout, ScheduledExecutorService studioDeadlineExecutor) {
        return new CopilotAgentManager(configStorage, providerReaders, modelResolver, modelRouter,
            environment, studioExecutor, timeout, studioDeadlineExecutor);
    }
    
    private static Object newAttempt(Class<?> attemptType, long generation, Future<?> task)
        throws Exception {
        Constructor<?> constructor = attemptType.getDeclaredConstructor(long.class);
        constructor.setAccessible(true);
        Object attempt = constructor.newInstance(generation);
        setField(attempt, "task", task);
        return attempt;
    }
    
    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
    
    private static Object getField(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }
    
    private ExecutorService studioTestExecutor() {
        return Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "copilot-studio-test");
            thread.setDaemon(true);
            return thread;
        });
    }
    
    private HttpServer studioServer(StudioHandler handler) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try {
                handler.handle(exchange);
            } catch (Exception ignored) {
                // The stub is torn down together with the test; a closing exchange is expected.
            } finally {
                exchange.close();
            }
        });
        server.setExecutor(Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "copilot-studio-stub");
            thread.setDaemon(true);
            return thread;
        }));
        server.start();
        return server;
    }
    
    private static String studioUrl(HttpServer server) {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }
    
    private static ExecutorService inlineExecutorService() {
        return new AbstractExecutorService() {
            
            private volatile boolean shutdown;
            
            @Override
            public void shutdown() {
                shutdown = true;
            }
            
            @Override
            public List<Runnable> shutdownNow() {
                shutdown = true;
                return Collections.emptyList();
            }
            
            @Override
            public boolean isShutdown() {
                return shutdown;
            }
            
            @Override
            public boolean isTerminated() {
                return shutdown;
            }
            
            @Override
            public boolean awaitTermination(long timeout, TimeUnit unit) {
                return true;
            }
            
            @Override
            public void execute(Runnable command) {
                command.run();
            }
        };
    }
    
    private static void respondJson(HttpExchange exchange, int status) throws IOException {
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, body.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(body);
        }
    }
    
    private static void awaitQuietly(CountDownLatch latch, long millis) {
        try {
            latch.await(millis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
    
    private interface StudioHandler {
        
        void handle(HttpExchange exchange) throws Exception;
    }
    
    private CopilotAgentManager managerWithRealReaders(MockEnvironment environment) {
        CopilotConnectionValidator validator = new CopilotConnectionValidator();
        ProviderReaderAggregator readers = new ProviderReaderAggregator(Arrays.asList(
            new DeploymentConfigProviderReader(),
            new LegacyConfigProviderReader()), validator);
        return new CopilotAgentManager(configStorage, readers,
            modelResolver, new DefaultCopilotModelRouter(), environment, Runnable::run);
    }
    
    private StoredCopilotConfig snapshotOf(String json) {
        return StoredCopilotConfig.parse(json);
    }
    
    private List<ILoggingEvent> refreshAndCaptureWarnings() {
        return refreshAndCaptureWarnings(copilotAgentManager);
    }
    
    private List<ILoggingEvent> refreshAndCaptureWarnings(CopilotAgentManager manager) {
        return captureLogs(manager::refreshConfig);
    }
    
    private List<ILoggingEvent> captureLogs(Runnable action) {
        Logger logger = (Logger) LoggerFactory.getLogger(CopilotAgentManager.class);
        ListAppender<ILoggingEvent> events = new ListAppender<>();
        events.start();
        logger.addAppender(events);
        try {
            action.run();
        } finally {
            logger.detachAppender(events);
            events.stop();
        }
        return events.list.stream().filter(event -> Level.WARN.equals(event.getLevel()))
            .collect(Collectors.toList());
    }
    
    private StudioManager.Builder mockStudio(MockedStatic<StudioManager> studio) {
        return mockStudio(studio, invocation -> {
            studioInitialized.set(true);
            return Mono.empty();
        });
    }
    
    private StudioManager.Builder mockStudio(MockedStatic<StudioManager> studio,
        Answer<Mono<Void>> initializeAnswer) {
        StudioManager.Builder builder = mock(StudioManager.Builder.class);
        studio.when(StudioManager::init).thenReturn(builder);
        studio.when(StudioManager::isInitialized)
            .thenAnswer(invocation -> studioInitialized.get());
        when(builder.studioUrl(anyString())).thenReturn(builder);
        when(builder.project(anyString())).thenReturn(builder);
        when(builder.runName(anyString())).thenReturn(builder);
        when(builder.initialize()).thenAnswer(initializeAnswer);
        return builder;
    }
    
    private CopilotModelConnection buildConnection(String apiKey) {
        return buildConnection(apiKey, ConnectionSource.LEGACY);
    }
    
    private CopilotModelConnection buildConnection(String apiKey, ConnectionSource source) {
        boolean deployment = ConnectionSource.DEPLOYMENT == source;
        return CopilotModelConnection.builder()
            .name(deployment ? "prod-qwen" : "legacy")
            .providerId("dashscope")
            .model("qwen-plus")
            .source(source)
            .priority(deployment ? 10 : 100)
            .apiKey(apiKey)
            .stream(Boolean.TRUE)
            .enableThinking(Boolean.TRUE)
            .build();
    }
    
    private ConnectionTable tableOf(CopilotModelConnection connection) {
        return new ConnectionTable(Collections.singletonList(connection));
    }
    
    private Model mockModel() {
        return mock(Model.class);
    }
}
