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

package com.alibaba.nacos.console.controller.v3.ai;

import com.alibaba.nacos.api.config.model.ConfigDetailInfo;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.exception.api.NacosApiException;
import com.alibaba.nacos.api.model.v2.ErrorCode;
import com.alibaba.nacos.api.model.v2.Result;
import com.alibaba.nacos.common.utils.JacksonUtils;
import com.alibaba.nacos.common.utils.MD5Utils;
import com.alibaba.nacos.config.server.model.ConfigRequestInfo;
import com.alibaba.nacos.config.server.model.form.ConfigForm;
import com.alibaba.nacos.console.model.ai.ConsoleCopilotConfig;
import com.alibaba.nacos.console.model.ai.ConsoleCopilotConfigForm;
import com.alibaba.nacos.console.proxy.config.ConfigProxy;
import com.alibaba.nacos.copilot.config.CopilotAgentManager;
import com.alibaba.nacos.copilot.config.CopilotProperties;
import com.alibaba.nacos.copilot.connection.ConnectionSource;
import com.alibaba.nacos.copilot.connection.CopilotConnectionInfo;
import com.alibaba.nacos.copilot.connection.CopilotConnectionStatus;
import com.alibaba.nacos.copilot.connection.CopilotModelConnection;
import com.alibaba.nacos.copilot.connection.CredentialSource;
import com.alibaba.nacos.copilot.connection.SelectionSource;
import com.alibaba.nacos.core.exception.NacosApiExceptionHandler;
import com.fasterxml.jackson.core.type.TypeReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class ConsoleCopilotConfigControllerTest {
    
    private static final String DATA_ID = "copilot-config.json";
    
    private static final String GROUP = "nacos-copilot";
    
    private static final String NAMESPACE = "public";
    
    @Mock
    private CopilotAgentManager agentManager;
    
    @Mock
    private ConfigProxy configProxy;
    
    private MockMvc mockMvc;
    
    @BeforeEach
    void setUp() {
        ConsoleCopilotConfigController controller =
            new ConsoleCopilotConfigController(agentManager, configProxy, true);
        ReflectionTestUtils.setField(controller, "configNamespace", NAMESPACE);
        mockMvc = MockMvcBuilders.standaloneSetup(
            controller).setControllerAdvice(new NacosApiExceptionHandler()).build();
    }
    
    @Test
    void testGetConfigMasksStoredApiKey() throws Exception {
        CopilotProperties stored = new CopilotProperties();
        stored.setApiKey("test-api-key-1234");
        stored.setModel("qwen-plus");
        stored.setStudioUrl("http://studio.example.com");
        stored.setStudioProject("TestProject");
        stored.setSelectedConnection("legacy");
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE))
            .thenReturn(configDetail(stored));
        when(agentManager.getConnectionStatus()).thenReturn(statusOf("legacy"));
        
        ConsoleCopilotConfig result = getConfig();
        
        assertEquals("te******34", result.getApiKey());
        assertNotEquals("test-api-key-1234", result.getApiKey());
        assertEquals("qwen-plus", result.getModel());
        assertEquals("http://studio.example.com", result.getStudioUrl());
        assertEquals("TestProject", result.getStudioProject());
        assertEquals("legacy", result.getSelectedConnection());
        assertEquals("legacy", result.getActiveConnection());
        assertEquals(1, result.getConnections().size());
        assertEquals("legacy", result.getConnections().get(0).getName());
    }
    
    @Test
    void testGetConfigReportsDeploymentOverriddenSelection() throws Exception {
        CopilotProperties stored = new CopilotProperties();
        stored.setSelectedConnection("alpha");
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE))
            .thenReturn(configDetail(stored));
        CopilotModelConnection alpha = deploymentConnection("alpha", true, true, null);
        CopilotModelConnection beta = deploymentConnection("beta", true, true, null);
        when(agentManager.getConnectionStatus()).thenReturn(new CopilotConnectionStatus(
            Arrays.asList(CopilotConnectionInfo.from(alpha), CopilotConnectionInfo.from(beta)),
            "beta", "beta", SelectionSource.DEPLOYMENT));
        
        ConsoleCopilotConfig result = getConfig();
        
        assertEquals("alpha", result.getSelectedConnection());
        assertEquals("beta", result.getEffectiveSelectedConnection());
        assertEquals(SelectionSource.DEPLOYMENT, result.getSelectedConnectionSource());
        assertEquals("beta", result.getActiveConnection());
    }
    
    @Test
    void testGetConfigReturnsDefaultWhenNull() throws Exception {
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE)).thenReturn(null);
        when(agentManager.getConnectionStatus()).thenReturn(statusOf(null));
        
        ConsoleCopilotConfig result = getConfig();
        
        assertNotNull(result);
        assertNull(result.getApiKey());
        assertEquals("qwen-turbo", result.getModel());
        assertEquals("NacosCopilot", result.getStudioProject());
        assertNull(result.getActiveConnection());
    }
    
    @Test
    void testGetConfigReadFailureDoesNotReturnDefaultsOrRawReason() throws Exception {
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE))
            .thenThrow(new RuntimeException("probe-secret-key"));
        
        MockHttpServletResponse response = mockMvc.perform(get("/v3/console/copilot/config"))
            .andExpect(status().isServiceUnavailable()).andReturn().getResponse();
        
        assertFalse(response.getContentAsString().contains("probe-secret-key"));
        verify(agentManager, never()).getConnectionStatus();
    }
    
    @Test
    void testSaveConfigSuccess() throws Exception {
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE)).thenReturn(null);
        when(configProxy.publishConfig(any(), any())).thenReturn(true);
        
        String body = "{\"apiKey\":\"new-key-1234\",\"model\":\"qwen-max\","
            + "\"studioUrl\":\"http://new.url\",\"studioProject\":\"Proj\"}";
        
        MockHttpServletResponse response = mockMvc.perform(
            post("/v3/console/copilot/config")
                .contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isOk()).andReturn().getResponse();
        
        Result<Boolean> result = JacksonUtils.toObj(
            response.getContentAsString(), new TypeReference<>() {
            });
        assertTrue(result.getData());
        verify(agentManager).refreshConfig();
        
        ArgumentCaptor<ConfigForm> configFormCaptor = ArgumentCaptor.forClass(ConfigForm.class);
        ArgumentCaptor<ConfigRequestInfo> requestInfoCaptor =
            ArgumentCaptor.forClass(ConfigRequestInfo.class);
        verify(configProxy).publishConfig(configFormCaptor.capture(), requestInfoCaptor.capture());
        assertEquals(DATA_ID, configFormCaptor.getValue().getDataId());
        assertEquals(GROUP, configFormCaptor.getValue().getGroup());
        assertEquals(NAMESPACE, configFormCaptor.getValue().getNamespaceId());
        assertEquals("nacos-copilot", configFormCaptor.getValue().getAppName());
        assertEquals("system", configFormCaptor.getValue().getSrcUser());
        assertEquals("Copilot configuration", configFormCaptor.getValue().getDesc());
        assertEquals("json", configFormCaptor.getValue().getType());
        assertEquals("http", requestInfoCaptor.getValue().getSrcType());
        assertNull(requestInfoCaptor.getValue().getCasMd5());
        Map<String, Object> saved = savedConfig();
        assertEquals("new-key-1234", saved.get("apiKey"));
        assertEquals("qwen-max", saved.get("model"));
    }
    
    @Test
    void testSaveConfigKeepsMaskedApiKey() throws Exception {
        CopilotProperties stored = new CopilotProperties();
        stored.setApiKey("keep-me-1234");
        stored.setModel("old-model");
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE))
            .thenReturn(configDetail(stored));
        when(configProxy.publishConfig(any(), any())).thenReturn(true);
        
        saveConfig("{\"apiKey\":\"ke******34\",\"model\":\"new-model\"}");
        
        Map<String, Object> saved = savedConfig();
        assertEquals("keep-me-1234", saved.get("apiKey"));
        assertEquals("new-model", saved.get("model"));
        assertFalse(saved.containsKey("apiKeyCleared"));
        verify(agentManager).refreshConfig();
    }
    
    @Test
    void testSaveConfigReplacesApiKey() throws Exception {
        CopilotProperties stored = new CopilotProperties();
        stored.setApiKey("old-key-1234");
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE))
            .thenReturn(configDetail(stored));
        when(configProxy.publishConfig(any(), any())).thenReturn(true);
        
        saveConfig("{\"apiKey\":\"new-key-5678\"}");
        
        Map<String, Object> saved = savedConfig();
        assertEquals("new-key-5678", saved.get("apiKey"));
        assertFalse(saved.containsKey("apiKeyCleared"));
    }
    
    @Test
    void testSaveConfigReplacesClearedApiKeyAndRemovesTombstone() throws Exception {
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE))
            .thenReturn(
                configDetailJson("{\"apiKey\":\"\",\"apiKeyCleared\":true,\"custom\":\"keep\"}"));
        when(configProxy.publishConfig(any(), any())).thenReturn(true);
        
        saveConfig("{\"apiKey\":\"replacement-key-5678\"}");
        
        Map<String, Object> saved = savedConfig();
        assertEquals("replacement-key-5678", saved.get("apiKey"));
        assertFalse(saved.containsKey("apiKeyCleared"));
        assertEquals("keep", saved.get("custom"));
        verify(agentManager).refreshConfig();
    }
    
    @Test
    void testSaveConfigClearsApiKeyAndBlocksEnvironmentFallback() throws Exception {
        CopilotProperties stored = new CopilotProperties();
        stored.setApiKey("old-key-1234");
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE))
            .thenReturn(configDetail(stored));
        when(configProxy.publishConfig(any(), any())).thenReturn(true);
        
        saveConfig("{\"apiKey\":\"\"}");
        
        Map<String, Object> saved = savedConfig();
        assertEquals("", saved.get("apiKey"));
        assertEquals(Boolean.TRUE, saved.get("apiKeyCleared"));
        verify(agentManager).refreshConfig();
    }
    
    @Test
    void testSaveConfigEmptyApiKeyWithoutStoredKeyKeepsEnvironmentFallback() throws Exception {
        CopilotProperties stored = new CopilotProperties();
        stored.setModel("qwen-plus");
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE))
            .thenReturn(configDetail(stored));
        when(configProxy.publishConfig(any(), any())).thenReturn(true);
        
        saveConfig("{\"apiKey\":\"\"}");
        
        Map<String, Object> saved = savedConfig();
        assertFalse(saved.containsKey("apiKeyCleared"));
        assertNull(saved.get("apiKey"));
        assertEquals("qwen-plus", saved.get("model"));
    }
    
    @Test
    void testSaveConfigPreservesFieldsAbsentFromRequest() throws Exception {
        CopilotProperties stored = new CopilotProperties();
        stored.setApiKey("keep-me-1234");
        stored.setModel("keep-model");
        stored.setStudioUrl("keep-url");
        stored.setStudioProject("keep-proj");
        stored.setSelectedConnection("keep-connection");
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE))
            .thenReturn(configDetail(stored));
        when(configProxy.publishConfig(any(), any())).thenReturn(true);
        
        saveConfig("{\"model\":\"new-model\"}");
        
        Map<String, Object> saved = savedConfig();
        assertEquals("keep-me-1234", saved.get("apiKey"));
        assertEquals("new-model", saved.get("model"));
        assertEquals("keep-url", saved.get("studioUrl"));
        assertEquals("keep-proj", saved.get("studioProject"));
        assertEquals("keepconnection", saved.get("selectedConnection"));
    }
    
    @Test
    void testSaveConfigWritesTrimmedSelectedConnection() throws Exception {
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE)).thenReturn(null);
        when(configProxy.publishConfig(any(), any())).thenReturn(true);
        when(agentManager.getConnectionStatus()).thenReturn(
            statusOfConnections(deploymentConnection("prod-qwen", true, true, null)));
        
        saveConfig("{\"selectedConnection\":\"  prod-qwen  \"}");
        
        assertEquals("prodqwen", savedConfig().get("selectedConnection"));
    }
    
    @Test
    void testSaveConfigStoresCanonicalSelectedConnectionName() throws Exception {
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE)).thenReturn(null);
        when(configProxy.publishConfig(any(), any())).thenReturn(true);
        when(agentManager.getConnectionStatus()).thenReturn(
            statusOfConnections(deploymentConnection("prod-qwen", true, true, null)));
        
        saveConfig("{\"selectedConnection\":\"PROD-QWEN\"}");
        
        assertEquals("prodqwen", savedConfig().get("selectedConnection"));
    }
    
    @Test
    void testSaveConfigAcceptsRelaxedSpellingOfSelectedConnection() throws Exception {
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE)).thenReturn(null);
        when(configProxy.publishConfig(any(), any())).thenReturn(true);
        when(agentManager.getConnectionStatus()).thenReturn(
            statusOfConnections(deploymentConnection("prod-qwen", true, true, null)));
        
        saveConfig("{\"selectedConnection\":\"prodqwen\"}");
        
        assertEquals("prodqwen", savedConfig().get("selectedConnection"));
    }
    
    @ParameterizedTest
    @ValueSource(strings = {"Prod-Qwen", "PROD-QWEN", "prodqwen", "prod_qwen", "  Prod_Qwen  "})
    void testSaveAcceptedSelectionSpellingsStoresCanonicalId(String selection) throws Exception {
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE)).thenReturn(null);
        when(configProxy.publishConfig(any(), any())).thenReturn(true);
        when(agentManager.getConnectionStatus()).thenReturn(
            statusOfConnections(deploymentConnection("Prod-Qwen", true, true, null)));
        
        saveConfig("{\"selectedConnection\":\"" + selection + "\"}");
        
        assertEquals("prodqwen", savedConfig().get("selectedConnection"));
    }
    
    @ParameterizedTest
    @ValueSource(strings = {"prod.qwen", "prod$qwen", "prod qwen", "生产", "-_"})
    void testSaveInvalidSelectionRejectsWithoutPersistence(String selection) throws Exception {
        org.mockito.Mockito.lenient().when(agentManager.getConnectionStatus()).thenReturn(
            statusOfConnections(deploymentConnection("prodqwen", true, true, null)));
        mockMvc.perform(post("/v3/console/copilot/config")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"selectedConnection\":\"" + selection + "\"}"))
            .andExpect(status().isBadRequest());
        
        verify(configProxy, never()).publishConfig(any(), any());
        verify(agentManager, never()).refreshConfig();
    }
    
    @Test
    void testGetCanonicalStoredSelectionKeepsDifferentDeploymentSelectionAndSource()
        throws Exception {
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE))
            .thenReturn(configDetailJson("{\"selectedConnection\":\"  Prod_Qwen  \"}"));
        when(agentManager.getConnectionStatus()).thenReturn(new CopilotConnectionStatus(
            Arrays.asList(CopilotConnectionInfo.from(deploymentConnection("Prod-Qwen", true,
                true, null)), CopilotConnectionInfo.from(
                    deploymentConnection("Other-Qwen",
                        true, true, null))),
            "otherqwen", "otherqwen", SelectionSource.DEPLOYMENT));
        
        ConsoleCopilotConfig result = getConfig();
        
        assertEquals("prodqwen", result.getSelectedConnection());
        assertEquals("otherqwen", result.getEffectiveSelectedConnection());
        assertEquals("otherqwen", result.getActiveConnection());
        assertEquals(SelectionSource.DEPLOYMENT, result.getSelectedConnectionSource());
        assertEquals("prodqwen", result.getConnections().get(0).getName());
    }
    
    @Test
    void testGetCanonicalStoredSelectionReportsStoredSource() throws Exception {
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE))
            .thenReturn(configDetailJson("{\"selectedConnection\":\"PROD_QWEN\"}"));
        when(agentManager.getConnectionStatus()).thenReturn(new CopilotConnectionStatus(
            Collections.singletonList(CopilotConnectionInfo.from(deploymentConnection(
                "prodqwen", true, true, null))),
            "prodqwen", "prodqwen", SelectionSource.STORED));
        
        ConsoleCopilotConfig result = getConfig();
        
        assertEquals("prodqwen", result.getSelectedConnection());
        assertEquals("prodqwen", result.getEffectiveSelectedConnection());
        assertEquals(SelectionSource.STORED, result.getSelectedConnectionSource());
    }
    
    @ParameterizedTest
    @ValueSource(strings = {"prod.qwen", "___"})
    void testGetInvalidStoredSelectionPreservesRawDiagnosticWithoutRewriting(String selection)
        throws Exception {
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE)).thenReturn(
            configDetailJson("{\"selectedConnection\":\"  " + selection + "  \"}"));
        when(agentManager.getConnectionStatus()).thenReturn(new CopilotConnectionStatus(
            Arrays.asList(CopilotConnectionInfo.from(deploymentConnection("alpha", true,
                true, null)), CopilotConnectionInfo.from(
                    deploymentConnection("prodqwen",
                        true, true, null))),
            "alpha", selection, SelectionSource.STORED));
        
        ConsoleCopilotConfig result = getConfig();
        
        assertEquals(selection, result.getSelectedConnection());
        assertEquals(selection, result.getEffectiveSelectedConnection());
        assertEquals(SelectionSource.STORED, result.getSelectedConnectionSource());
        assertEquals("alpha", result.getActiveConnection());
        verify(configProxy, never()).publishConfig(any(), any());
        verify(agentManager, never()).refreshConfig();
    }
    
    @Test
    void testUnrelatedSaveDoesNotRewriteRawStoredSelectionSpelling() throws Exception {
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE))
            .thenReturn(configDetailJson("{\"selectedConnection\":\"  Prod_Qwen  \"}"));
        when(configProxy.publishConfig(any(), any())).thenReturn(true);
        
        saveConfig("{\"studioProject\":\"new-project\"}");
        
        assertEquals("  Prod_Qwen  ", savedConfig().get("selectedConnection"));
    }
    
    @Test
    void testSaveConfigRejectsUnknownSelectedConnection() throws Exception {
        when(agentManager.getConnectionStatus()).thenReturn(
            statusOfConnections(deploymentConnection("prod-qwen", true, true, null)));
        
        mockMvc.perform(post("/v3/console/copilot/config")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"selectedConnection\":\"missing\"}"))
            .andExpect(status().isBadRequest());
        
        verify(configProxy, never()).publishConfig(any(), any());
        verify(agentManager, never()).refreshConfig();
    }
    
    @Test
    void testSaveConfigAcceptsDisabledSelectedConnection() throws Exception {
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE)).thenReturn(null);
        when(configProxy.publishConfig(any(), any())).thenReturn(true);
        when(agentManager.getConnectionStatus()).thenReturn(
            statusOfConnections(deploymentConnection("prod-qwen", false, true, null)));
        
        saveConfig("{\"selectedConnection\":\"prod-qwen\"}");
        
        // Usability is decided at call time, so the declaration can be saved while disabled.
        assertEquals("prodqwen", savedConfig().get("selectedConnection"));
        verify(agentManager).refreshConfig();
    }
    
    @Test
    void testSaveConfigAcceptsSelectedConnectionWithInvalidDeclaration() throws Exception {
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE)).thenReturn(null);
        when(configProxy.publishConfig(any(), any())).thenReturn(true);
        when(agentManager.getConnectionStatus()).thenReturn(
            statusOfConnections(deploymentConnection("prod-qwen", true, false, "no provider")));
        
        saveConfig("{\"selectedConnection\":\"prod-qwen\"}");
        
        assertEquals("prodqwen", savedConfig().get("selectedConnection"));
        verify(agentManager).refreshConfig();
    }
    
    @Test
    void testSaveConfigAcceptsSelectingLegacyWithANewKeyInTheSameRequest() throws Exception {
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE)).thenReturn(null);
        when(configProxy.publishConfig(any(), any())).thenReturn(true);
        when(agentManager.getConnectionStatus()).thenReturn(
            statusOfConnections(legacyConnection(false, "legacy connection has no api key")));
        
        saveConfig("{\"apiKey\":\"new-key-1234\",\"selectedConnection\":\"legacy\"}");
        
        // The table from the previous refresh has no credential yet; the new key and the
        // selection are persisted together and become runnable after the refresh.
        Map<String, Object> saved = savedConfig();
        assertEquals("new-key-1234", saved.get("apiKey"));
        assertEquals("legacy", saved.get("selectedConnection"));
        verify(agentManager).refreshConfig();
    }
    
    @Test
    void testSaveConfigClearsApiKeyWhileKeepingSelectedLegacy() throws Exception {
        CopilotProperties stored = new CopilotProperties();
        stored.setApiKey("stored-key-1234");
        stored.setSelectedConnection("legacy");
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE))
            .thenReturn(configDetail(stored));
        when(configProxy.publishConfig(any(), any())).thenReturn(true);
        when(agentManager.getConnectionStatus())
            .thenReturn(statusOfConnections(legacyConnection(true, null)));
        
        saveConfig("{\"apiKey\":\"\",\"selectedConnection\":\"legacy\"}");
        
        Map<String, Object> saved = savedConfig();
        assertEquals("", saved.get("apiKey"));
        assertEquals(Boolean.TRUE, saved.get("apiKeyCleared"));
        assertEquals("legacy", saved.get("selectedConnection"));
        verify(agentManager).refreshConfig();
    }
    
    @Test
    void testGetConfigExposesActualCredentialSource() throws Exception {
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE)).thenReturn(null);
        CopilotModelConnection connection = CopilotModelConnection.builder()
            .name("legacy")
            .providerId("dashscope")
            .model("qwen-plus")
            .source(ConnectionSource.LEGACY)
            .apiKey("env-key")
            .credentialSource(CredentialSource.ENVIRONMENT)
            .build();
        when(agentManager.getConnectionStatus())
            .thenReturn(statusOfConnections(connection));
        
        ConsoleCopilotConfig result = getConfig();
        
        assertEquals(CredentialSource.ENVIRONMENT,
            result.getConnections().get(0).getActualSource());
        assertTrue(result.getConnections().get(0).isApiKeyConfigured());
    }
    
    @Test
    void testSaveConfigClearsSelectedConnection() throws Exception {
        CopilotProperties stored = new CopilotProperties();
        stored.setSelectedConnection("prod-qwen");
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE))
            .thenReturn(configDetail(stored));
        when(configProxy.publishConfig(any(), any())).thenReturn(true);
        
        saveConfig("{\"selectedConnection\":\"   \"}");
        
        Map<String, Object> saved = savedConfig();
        assertTrue(saved.containsKey("selectedConnection"));
        assertNull(saved.get("selectedConnection"));
    }
    
    @Test
    void testSaveConfigWithExplicitNullFieldsPreservesExisting() throws Exception {
        CopilotProperties existing = new CopilotProperties();
        existing.setApiKey("keep-this-key");
        existing.setModel("keep-model");
        existing.setStudioUrl("keep-url");
        existing.setStudioProject("keep-proj");
        existing.setSelectedConnection("keep-connection");
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE))
            .thenReturn(configDetail(existing));
        when(configProxy.publishConfig(any(), any())).thenReturn(true);
        
        String body = "{\"apiKey\":null,\"model\":null,\"studioUrl\":null,"
            + "\"studioProject\":null,\"selectedConnection\":null}";
        saveConfig(body);
        
        Map<String, Object> saved = savedConfig();
        assertEquals("keep-this-key", saved.get("apiKey"));
        assertEquals("keep-model", saved.get("model"));
        assertEquals("keep-url", saved.get("studioUrl"));
        assertEquals("keep-proj", saved.get("studioProject"));
        assertEquals("keepconnection", saved.get("selectedConnection"));
    }
    
    @Test
    void testSaveConfigReturnsFalseDoesNotRefresh() throws Exception {
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE)).thenReturn(null);
        when(configProxy.publishConfig(any(), any())).thenReturn(false);
        
        MockHttpServletResponse response = mockMvc.perform(
            post("/v3/console/copilot/config")
                .contentType(MediaType.APPLICATION_JSON).content("{\"apiKey\":\"key-1234\"}"))
            .andExpect(status().isOk()).andReturn().getResponse();
        
        Result<Boolean> result = JacksonUtils.toObj(
            response.getContentAsString(), new TypeReference<>() {
            });
        assertFalse(result.getData());
        verify(agentManager, never()).refreshConfig();
    }
    
    @Test
    void testSaveConfigUsesOrdinaryPublishWhenStoredDocumentIsAbsent() throws Exception {
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE)).thenReturn(null);
        when(configProxy.publishConfig(any(), any())).thenReturn(true);
        
        saveConfig("{\"model\":\"new-model\"}");
        
        ArgumentCaptor<ConfigRequestInfo> captor =
            ArgumentCaptor.forClass(ConfigRequestInfo.class);
        verify(configProxy).publishConfig(any(), captor.capture());
        assertTrue(captor.getValue().getUpdateForExist());
        assertNull(captor.getValue().getCasMd5());
        verify(agentManager).refreshConfig();
    }
    
    @Test
    void testSaveConfigSetsCasMd5FromStoredDocument() throws Exception {
        String storedJson = "{\"model\":\"old-model\"}";
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE))
            .thenReturn(configDetailJson(storedJson));
        when(configProxy.publishConfig(any(), any())).thenReturn(true);
        
        saveConfig("{\"model\":\"new-model\"}");
        
        ArgumentCaptor<ConfigRequestInfo> captor =
            ArgumentCaptor.forClass(ConfigRequestInfo.class);
        verify(configProxy).publishConfig(any(), captor.capture());
        assertEquals(MD5Utils.md5Hex(storedJson, StandardCharsets.UTF_8.name()),
            captor.getValue().getCasMd5());
    }
    
    @Test
    void testSaveConfigRetriesOnConflictAndKeepsConcurrentUpdate() throws Exception {
        String firstRead = "{\"model\":\"old-model\"}";
        String secondRead = "{\"model\":\"old-model\",\"studioProject\":\"concurrent\"}";
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE))
            .thenReturn(configDetailJson(firstRead), configDetailJson(secondRead));
        when(configProxy.publishConfig(any(), any()))
            .thenThrow(new NacosApiException(HttpStatus.CONFLICT.value(),
                ErrorCode.RESOURCE_CONFLICT, "changed"))
            .thenReturn(true);
        
        saveConfig("{\"model\":\"new-model\"}");
        
        ArgumentCaptor<ConfigForm> captor = ArgumentCaptor.forClass(ConfigForm.class);
        verify(configProxy, times(2)).publishConfig(captor.capture(), any());
        Map<String, Object> saved = JacksonUtils.toObj(captor.getAllValues().get(1).getContent(),
            new TypeReference<>() {
            });
        assertEquals("new-model", saved.get("model"));
        assertEquals("concurrent", saved.get("studioProject"));
        verify(agentManager).refreshConfig();
    }
    
    @Test
    void testSaveConfigExhaustsConflictRetriesAndRepatchesEachSnapshot() throws Exception {
        List<String> storedDocuments = Arrays.asList(
            "{\"model\":\"old-model\",\"custom\":\"first\"}",
            "{\"model\":\"old-model\",\"custom\":\"second\"}",
            "{\"model\":\"old-model\",\"custom\":\"third\"}");
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE))
            .thenReturn(configDetailJson(storedDocuments.get(0)),
                configDetailJson(storedDocuments.get(1)), configDetailJson(storedDocuments.get(2)));
        when(configProxy.publishConfig(any(), any()))
            .thenThrow(new NacosApiException(HttpStatus.CONFLICT.value(),
                ErrorCode.RESOURCE_CONFLICT, "changed"));
        
        MockHttpServletResponse response = mockMvc.perform(
            post("/v3/console/copilot/config").contentType(MediaType.APPLICATION_JSON)
                .content("{\"model\":\"new-model\"}"))
            .andExpect(status().isConflict()).andReturn().getResponse();
        
        Result<String> result = JacksonUtils.toObj(
            response.getContentAsString(), new TypeReference<>() {
            });
        assertEquals(ErrorCode.RESOURCE_CONFLICT.getCode(), result.getCode());
        verify(configProxy, times(3)).getConfigDetail(DATA_ID, GROUP, NAMESPACE);
        ArgumentCaptor<ConfigForm> forms = ArgumentCaptor.forClass(ConfigForm.class);
        ArgumentCaptor<ConfigRequestInfo> requests =
            ArgumentCaptor.forClass(ConfigRequestInfo.class);
        verify(configProxy, times(3)).publishConfig(forms.capture(), requests.capture());
        List<String> customValues = Arrays.asList("first", "second", "third");
        for (int attempt = 0; attempt < storedDocuments.size(); attempt++) {
            Map<String, Object> saved = JacksonUtils.toObj(
                forms.getAllValues().get(attempt).getContent(), new TypeReference<>() {
                });
            assertEquals(Map.of("model", "new-model", "custom", customValues.get(attempt)), saved);
            assertEquals(MD5Utils.md5Hex(storedDocuments.get(attempt),
                StandardCharsets.UTF_8.name()), requests.getAllValues().get(attempt).getCasMd5());
        }
        verify(agentManager, never()).refreshConfig();
    }
    
    @ParameterizedTest
    @MethodSource("nonCasPublishFailures")
    void testSaveConfigPropagatesNonCasPublishFailureWithoutRetry(NacosException failure)
        throws Exception {
        ConsoleCopilotConfigController controller =
            new ConsoleCopilotConfigController(agentManager, configProxy, true);
        ReflectionTestUtils.setField(controller, "configNamespace", NAMESPACE);
        ConsoleCopilotConfigForm config = new ConsoleCopilotConfigForm();
        config.setModel("new-model");
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE))
            .thenReturn(configDetailJson("{\"model\":\"old-model\"}"));
        when(configProxy.publishConfig(any(), any())).thenThrow(failure);
        
        NacosException thrown = assertThrows(NacosException.class,
            () -> controller.saveConfig(new MockHttpServletRequest(), config));
        
        assertSame(failure, thrown);
        verify(configProxy).getConfigDetail(DATA_ID, GROUP, NAMESPACE);
        verify(configProxy).publishConfig(any(), any());
        verify(agentManager, never()).refreshConfig();
    }
    
    private static Stream<NacosException> nonCasPublishFailures() {
        return Stream.of(
            new NacosException(HttpStatus.CONFLICT.value(), "changed"),
            new NacosApiException(HttpStatus.CONFLICT.value(), ErrorCode.SERVER_ERROR, "changed"),
            new NacosException(NacosException.CONFIG_ALREADY_EXISTS, "already exists"));
    }
    
    @Test
    void testSaveConfigReportsStoredButNotActivatedWhenRefreshFails() throws Exception {
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE)).thenReturn(null);
        when(configProxy.publishConfig(any(), any())).thenReturn(true);
        doThrow(new IllegalStateException("model registry unavailable"))
            .when(agentManager).refreshConfig();
        
        MockHttpServletResponse response = mockMvc.perform(
            post("/v3/console/copilot/config")
                .contentType(MediaType.APPLICATION_JSON).content("{\"model\":\"qwen-max\"}"))
            .andExpect(status().isInternalServerError()).andReturn().getResponse();
        
        verify(configProxy).publishConfig(any(), any());
        assertTrue(response.getContentAsString().contains("stored but not activated"));
    }
    
    @Test
    void testUnrelatedSavePreservesNullDeclarations() throws Exception {
        String stored = "{\"apiKey\":null,\"model\":null,\"selectedConnection\":null,"
            + "\"custom\":{\"keep\":null}}";
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE))
            .thenReturn(configDetailJson(stored));
        when(configProxy.publishConfig(any(), any())).thenReturn(true);
        
        saveConfig("{\"studioProject\":\"new-project\"}");
        
        Map<String, Object> saved = savedConfig();
        assertTrue(saved.containsKey("apiKey"));
        assertNull(saved.get("apiKey"));
        assertTrue(saved.containsKey("model"));
        assertNull(saved.get("model"));
        assertTrue(saved.containsKey("selectedConnection"));
        assertNull(saved.get("selectedConnection"));
        Map<?, ?> custom = (Map<?, ?>) saved.get("custom");
        assertTrue(custom.containsKey("keep"));
        assertNull(custom.get("keep"));
        assertEquals("new-project", saved.get("studioProject"));
    }
    
    @Test
    void testCasRetryKeepsConcurrentlyClearedCredential() throws Exception {
        String initial = "{\"apiKey\":\"stored-key\"}";
        String concurrent = "{\"apiKey\":\"\",\"apiKeyCleared\":true,"
            + "\"studioProject\":\"concurrent\"}";
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE))
            .thenReturn(configDetailJson(initial), configDetailJson(concurrent));
        when(configProxy.publishConfig(any(), any()))
            .thenThrow(new NacosApiException(HttpStatus.CONFLICT.value(),
                ErrorCode.RESOURCE_CONFLICT, "changed"))
            .thenReturn(true);
        
        saveConfig("{\"model\":\"new-model\"}");
        
        ArgumentCaptor<ConfigForm> forms = ArgumentCaptor.forClass(ConfigForm.class);
        ArgumentCaptor<ConfigRequestInfo> requests =
            ArgumentCaptor.forClass(ConfigRequestInfo.class);
        verify(configProxy, times(2)).publishConfig(forms.capture(), requests.capture());
        assertEquals(MD5Utils.md5Hex(initial, StandardCharsets.UTF_8.name()),
            requests.getAllValues().get(0).getCasMd5());
        assertEquals(MD5Utils.md5Hex(concurrent, StandardCharsets.UTF_8.name()),
            requests.getAllValues().get(1).getCasMd5());
        Map<String, Object> saved = JacksonUtils.toObj(forms.getAllValues().get(1).getContent(),
            new TypeReference<>() {
            });
        assertEquals("", saved.get("apiKey"));
        assertEquals(Boolean.TRUE, saved.get("apiKeyCleared"));
        assertEquals("concurrent", saved.get("studioProject"));
        assertEquals("new-model", saved.get("model"));
        verify(agentManager).refreshConfig();
    }
    
    @Test
    void testStoredReadFailureRejectsSaveWithoutLeakingDetails() throws Exception {
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE))
            .thenThrow(new NacosException(503, "probe-secret-key"));
        
        MockHttpServletResponse response = mockMvc.perform(
            post("/v3/console/copilot/config").contentType(MediaType.APPLICATION_JSON)
                .content("{\"model\":\"new-model\"}"))
            .andExpect(status().isServiceUnavailable()).andReturn().getResponse();
        
        assertFalse(response.getContentAsString().contains("probe-secret-key"));
        verify(configProxy, never()).publishConfig(any(), any());
        verify(agentManager, never()).refreshConfig();
    }
    
    @Test
    void testMalformedStoredDocumentRejectsSave() throws Exception {
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE))
            .thenReturn(configDetailJson("{\"apiKey\":\"probe-secret-key\""));
        
        MockHttpServletResponse response = mockMvc.perform(
            post("/v3/console/copilot/config").contentType(MediaType.APPLICATION_JSON)
                .content("{\"model\":\"new-model\"}"))
            .andExpect(status().isServiceUnavailable()).andReturn().getResponse();
        
        assertFalse(response.getContentAsString().contains("probe-secret-key"));
        verify(configProxy, never()).publishConfig(any(), any());
        verify(agentManager, never()).refreshConfig();
    }
    
    @ParameterizedTest
    @ValueSource(strings = {"[]", "\"probe-secret-key\"", "null"})
    void testNonObjectStoredDocumentRejectsGetAndSaveWithoutLeakingDetails(String storedJson)
        throws Exception {
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE))
            .thenReturn(configDetailJson(storedJson));
        
        MockHttpServletResponse getResponse = mockMvc.perform(get("/v3/console/copilot/config"))
            .andExpect(status().isServiceUnavailable()).andReturn().getResponse();
        MockHttpServletResponse saveResponse = mockMvc.perform(
            post("/v3/console/copilot/config").contentType(MediaType.APPLICATION_JSON)
                .content("{\"model\":\"new-model\"}"))
            .andExpect(status().isServiceUnavailable()).andReturn().getResponse();
        
        for (MockHttpServletResponse response : Arrays.asList(getResponse, saveResponse)) {
            Result<Object> result = JacksonUtils.toObj(
                response.getContentAsString(), new TypeReference<>() {
                });
            assertEquals(ErrorCode.SERVER_ERROR.getCode(), result.getCode());
            assertFalse(response.getContentAsString().contains("probe-secret-key"));
        }
        verify(configProxy, never()).publishConfig(any(), any());
        verify(agentManager, never()).refreshConfig();
        verify(agentManager, never()).getConnectionStatus();
    }
    
    @Test
    void testStoredDocumentWithTrailingContentRejectsSave() throws Exception {
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE))
            .thenReturn(configDetailJson("{\"apiKey\":\"probe-secret-key\"} trailing-not-json"));
        
        MockHttpServletResponse response = mockMvc.perform(
            post("/v3/console/copilot/config").contentType(MediaType.APPLICATION_JSON)
                .content("{\"model\":\"new-model\"}"))
            .andExpect(status().isServiceUnavailable()).andReturn().getResponse();
        
        assertFalse(response.getContentAsString().contains("probe-secret-key"));
        verify(configProxy, never()).publishConfig(any(), any());
        verify(agentManager, never()).refreshConfig();
    }
    
    @Test
    void testActivationFailureDoesNotExposeRawReason() throws Exception {
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE)).thenReturn(null);
        when(configProxy.publishConfig(any(), any())).thenReturn(true);
        doThrow(new IllegalStateException("probe-secret-key"))
            .when(agentManager).refreshConfig();
        
        MockHttpServletResponse response = mockMvc.perform(
            post("/v3/console/copilot/config").contentType(MediaType.APPLICATION_JSON)
                .content("{\"model\":\"new-model\"}"))
            .andExpect(status().isInternalServerError()).andReturn().getResponse();
        
        assertTrue(response.getContentAsString().contains("stored but not activated"));
        assertTrue(response.getContentAsString().contains("reason: invalid configuration state"));
        assertFalse(response.getContentAsString().contains("probe-secret-key"));
    }
    
    @Test
    void testActivationBindingFailureReportsSafeCategory() throws Exception {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("nacos.copilot.enabled", "probe-secret-key");
        RuntimeException failure = assertThrows(BindException.class,
            () -> Binder.get(environment).bind("nacos.copilot.enabled", Boolean.class));
        when(configProxy.getConfigDetail(DATA_ID, GROUP, NAMESPACE)).thenReturn(null);
        when(configProxy.publishConfig(any(), any())).thenReturn(true);
        doThrow(failure).when(agentManager).refreshConfig();
        
        MockHttpServletResponse response = mockMvc.perform(
            post("/v3/console/copilot/config").contentType(MediaType.APPLICATION_JSON)
                .content("{\"model\":\"new-model\"}"))
            .andExpect(status().isInternalServerError()).andReturn().getResponse();
        
        assertTrue(
            response.getContentAsString().contains("reason: deployment property binding failed"));
        assertFalse(response.getContentAsString().contains("probe-secret-key"));
    }
    
    private ConsoleCopilotConfig getConfig() throws Exception {
        MockHttpServletResponse response = mockMvc.perform(
            get("/v3/console/copilot/config"))
            .andExpect(status().isOk()).andReturn().getResponse();
        Result<ConsoleCopilotConfig> result = JacksonUtils.toObj(
            response.getContentAsString(), new TypeReference<>() {
            });
        assertNotNull(result.getData());
        return result.getData();
    }
    
    private void saveConfig(String body) throws Exception {
        mockMvc.perform(post("/v3/console/copilot/config")
            .contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isOk());
    }
    
    private Map<String, Object> savedConfig() throws Exception {
        ArgumentCaptor<ConfigForm> captor = ArgumentCaptor.forClass(ConfigForm.class);
        verify(configProxy).publishConfig(captor.capture(), any());
        Map<String, Object> saved = JacksonUtils.toObj(captor.getValue().getContent(),
            new TypeReference<>() {
            });
        assertNotNull(saved);
        return saved;
    }
    
    private CopilotConnectionStatus statusOf(String activeConnection) {
        CopilotModelConnection connection = CopilotModelConnection.builder()
            .name("legacy")
            .providerId("dashscope")
            .displayName("Legacy DashScope")
            .model("qwen-plus")
            .source(ConnectionSource.LEGACY)
            .priority(100)
            .apiKey("configured-key")
            .build();
        return new CopilotConnectionStatus(
            Collections.singletonList(CopilotConnectionInfo.from(connection)), activeConnection);
    }
    
    private CopilotConnectionStatus statusOfConnections(CopilotModelConnection... connections) {
        List<CopilotConnectionInfo> infos = Arrays.stream(connections)
            .map(CopilotConnectionInfo::from).collect(Collectors.toList());
        return new CopilotConnectionStatus(infos, null);
    }
    
    private CopilotModelConnection deploymentConnection(String name, boolean enabled,
        boolean configValid, String invalidReason) {
        return CopilotModelConnection.builder()
            .name(name)
            .providerId("dashscope")
            .displayName(name)
            .model("qwen-max")
            .source(ConnectionSource.DEPLOYMENT)
            .priority(10)
            .apiKey("configured-key")
            .enabled(enabled)
            .configValid(configValid)
            .invalidReason(invalidReason)
            .build();
    }
    
    private CopilotModelConnection legacyConnection(boolean configValid, String invalidReason) {
        return CopilotModelConnection.builder()
            .name("legacy")
            .providerId("dashscope")
            .displayName("Legacy DashScope")
            .model("qwen-plus")
            .source(ConnectionSource.LEGACY)
            .priority(100)
            .apiKey("configured-key")
            .credentialSource(CredentialSource.CONSOLE)
            .configValid(configValid)
            .invalidReason(invalidReason)
            .build();
    }
    
    private ConfigDetailInfo configDetail(CopilotProperties config) {
        ConfigDetailInfo result = new ConfigDetailInfo();
        result.setContent(JacksonUtils.toJson(config));
        return result;
    }
    
    private ConfigDetailInfo configDetailJson(String json) {
        ConfigDetailInfo result = new ConfigDetailInfo();
        result.setContent(json);
        return result;
    }
}
