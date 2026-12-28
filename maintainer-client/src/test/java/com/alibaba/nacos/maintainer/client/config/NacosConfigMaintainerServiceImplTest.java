/*
 * Copyright 1999-$toady.year Alibaba Group Holding Ltd.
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

package com.alibaba.nacos.maintainer.client.config;

import com.alibaba.nacos.api.common.Constants;
import com.alibaba.nacos.api.config.model.ConfigBasicInfo;
import com.alibaba.nacos.api.config.model.ConfigCloneInfo;
import com.alibaba.nacos.api.config.model.ConfigDetailInfo;
import com.alibaba.nacos.api.config.model.ConfigGrayInfo;
import com.alibaba.nacos.api.config.model.ConfigHistoryBasicInfo;
import com.alibaba.nacos.api.config.model.ConfigHistoryDetailInfo;
import com.alibaba.nacos.api.config.model.ConfigListenerInfo;
import com.alibaba.nacos.api.config.model.SameConfigPolicy;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.exception.api.NacosApiException;
import com.alibaba.nacos.api.model.Page;
import com.alibaba.nacos.api.model.v2.ErrorCode;
import com.alibaba.nacos.api.model.v2.Result;
import com.alibaba.nacos.common.http.HttpRestResult;
import com.alibaba.nacos.common.utils.JacksonUtils;
import com.alibaba.nacos.maintainer.client.core.AbstractCoreMaintainerService;
import com.alibaba.nacos.maintainer.client.model.HttpRequest;
import com.alibaba.nacos.maintainer.client.remote.ClientHttpProxy;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NacosConfigMaintainerServiceImplTest {
    
    @Mock
    private ClientHttpProxy clientHttpProxy;
    
    private NacosConfigMaintainerServiceImpl nacosConfigMaintainerServiceImpl;
    
    @BeforeEach
    void setUp() throws Exception {
        Properties properties = new Properties();
        properties.setProperty("serverAddr", "localhost:8848");
        nacosConfigMaintainerServiceImpl = new NacosConfigMaintainerServiceImpl(properties);
        Field clientHttpProxyField =
            AbstractCoreMaintainerService.class.getDeclaredField("clientHttpProxy");
        clientHttpProxyField.setAccessible(true);
        clientHttpProxyField.set(nacosConfigMaintainerServiceImpl, clientHttpProxy);
    }
    
    @Test
    void testGetConfig() throws Exception {
        // Arrange
        String dataId = "testDataId";
        ConfigDetailInfo expectedConfig = new ConfigDetailInfo();
        expectedConfig.setDataId(dataId);
        expectedConfig.setGroupName(Constants.DEFAULT_GROUP);
        expectedConfig.setNamespaceId(Constants.DEFAULT_NAMESPACE_ID);
        
        expectedConfig.setSchema("schema text");
        HttpRestResult<String> mockHttpRestResult = new HttpRestResult<>();
        mockHttpRestResult.setData(JacksonUtils.toJson(new Result<>(expectedConfig)));
        
        when(clientHttpProxy.executeSyncHttpRequest(any(HttpRequest.class)))
            .thenReturn(mockHttpRestResult);
        
        // Act
        ConfigDetailInfo result = nacosConfigMaintainerServiceImpl.getConfig(dataId);
        
        // Assert
        assertNotNull(result);
        assertEquals(expectedConfig.getSchema(), result.getSchema());
        assertEquals(dataId, result.getDataId());
        assertEquals(Constants.DEFAULT_GROUP, result.getGroupName());
        assertEquals(Constants.DEFAULT_NAMESPACE_ID, result.getNamespaceId());
        verify(clientHttpProxy, times(1)).executeSyncHttpRequest(any(HttpRequest.class));
    }
    
    @Test
    void testPublishConfig() throws Exception {
        // Arrange
        String dataId = "testDataId";
        String content = "testContent";
        
        HttpRestResult<String> mockHttpRestResult = new HttpRestResult<>();
        mockHttpRestResult.setData(JacksonUtils.toJson(new Result<>(true)));
        
        when(clientHttpProxy.executeSyncHttpRequest(any(HttpRequest.class)))
            .thenReturn(mockHttpRestResult);
        
        // Act
        boolean result = nacosConfigMaintainerServiceImpl.publishConfig(dataId, content);
        
        // Assert
        assertTrue(result);
        ArgumentCaptor<HttpRequest> captor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(clientHttpProxy).executeSyncHttpRequest(captor.capture());
        assertFalse(captor.getValue().getParamValues().containsKey("updateForExist"));
        assertFalse(captor.getValue().getHeaders().containsKey("updateForExist"));
        assertFalse(captor.getValue().getHeaders().containsKey("casMd5"));
    }
    
    @Test
    void testPublishConfigWithFalseResult() throws Exception {
        String dataId = "testDataId";
        String content = "testContent";
        
        HttpRestResult<String> mockHttpRestResult = new HttpRestResult<>();
        mockHttpRestResult.setData(JacksonUtils.toJson(new Result<>(false)));
        
        when(clientHttpProxy.executeSyncHttpRequest(any(HttpRequest.class)))
            .thenReturn(mockHttpRestResult);
        
        boolean result = nacosConfigMaintainerServiceImpl.publishConfig(dataId, content);
        
        assertFalse(result);
        verify(clientHttpProxy, times(1)).executeSyncHttpRequest(any(HttpRequest.class));
    }
    
    @ParameterizedTest
    @CsvSource(value = {
        "NULL,NULL, /v3/admin/cs/config, NULL",
        "'','', /v3/admin/cs/config?configTags=&desc=, NULL",
        "'',NULL, /v3/admin/cs/config?configTags=, previous-md5",
        "NULL,'', /v3/admin/cs/config?desc=, previous-md5",
        "'',description, /v3/admin/cs/config?configTags=, NULL",
        "tags,'', /v3/admin/cs/config?desc=, NULL",
        "tags,description, /v3/admin/cs/config, previous-md5"
    }, nullValues = "NULL")
    void testPublishConfigRoutesOnlyEmptyMetadataToQuery(String configTags, String desc,
        String expectedPath, String casMd5) throws Exception {
        HttpRestResult<String> response = new HttpRestResult<>();
        response.setData(JacksonUtils.toJson(new Result<>(true)));
        when(clientHttpProxy.executeSyncHttpRequest(any(HttpRequest.class))).thenReturn(response);
        assertTrue(nacosConfigMaintainerServiceImpl.publishConfig("dataId", "group", "public",
            "content", "app", "user", configTags, desc, "text", "save settings", casMd5));
        
        ArgumentCaptor<HttpRequest> captor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(clientHttpProxy).executeSyncHttpRequest(captor.capture());
        HttpRequest request = captor.getValue();
        assertEquals("POST", request.getHttpMethod());
        assertEquals(expectedPath, request.getPath());
        Map<String, String> params = request.getParamValues();
        assertEquals("dataId", params.get("dataId"));
        assertEquals("group", params.get("groupName"));
        assertEquals("public", params.get("namespaceId"));
        assertEquals("content", params.get("content"));
        assertEquals("app", params.get("appName"));
        assertEquals("user", params.get("srcUser"));
        assertEquals("text", params.get("type"));
        assertEquals("save settings", params.get("changeMessage"));
        assertEquals("".equals(configTags) ? null : configTags, params.get("configTags"));
        assertEquals("".equals(desc) ? null : desc, params.get("desc"));
        if ("".equals(configTags)) {
            assertFalse(params.containsKey("configTags"));
        }
        if ("".equals(desc)) {
            assertFalse(params.containsKey("desc"));
        }
        assertEquals(casMd5, request.getHeaders().get("casMd5"));
        assertFalse(request.getHeaders().containsKey("betaIps"));
    }
    
    @Test
    void testPublishConfigWithFailureResult() throws Exception {
        HttpRestResult<String> mockHttpRestResult = new HttpRestResult<>();
        mockHttpRestResult.setData(JacksonUtils.toJson(Result.failure(ErrorCode.SERVER_ERROR)));
        
        when(clientHttpProxy.executeSyncHttpRequest(any(HttpRequest.class)))
            .thenReturn(mockHttpRestResult);
        
        NacosException exception = assertThrows(NacosException.class,
            () -> nacosConfigMaintainerServiceImpl.publishConfig("testDataId", "testContent"));
        
        assertEquals(NacosException.SERVER_ERROR, exception.getErrCode());
        assertEquals(ErrorCode.SERVER_ERROR.getMsg(), exception.getErrMsg());
        verify(clientHttpProxy, times(1)).executeSyncHttpRequest(any(HttpRequest.class));
    }
    
    @Test
    void testPublishConfigWithFailureResultWithoutMessage() throws Exception {
        HttpRestResult<String> mockHttpRestResult = new HttpRestResult<>();
        mockHttpRestResult.setData(JacksonUtils.toJson(
            new Result<Boolean>(ErrorCode.SERVER_ERROR.getCode(), "")));
        
        when(clientHttpProxy.executeSyncHttpRequest(any(HttpRequest.class)))
            .thenReturn(mockHttpRestResult);
        
        NacosException exception = assertThrows(NacosException.class,
            () -> nacosConfigMaintainerServiceImpl.publishConfig("testDataId", "testContent"));
        
        assertEquals(NacosException.SERVER_ERROR, exception.getErrCode());
        assertEquals("request failed", exception.getErrMsg());
        verify(clientHttpProxy, times(1)).executeSyncHttpRequest(any(HttpRequest.class));
    }
    
    @Test
    void testPublishConfigWithEmptyResult() throws Exception {
        HttpRestResult<String> mockHttpRestResult = new HttpRestResult<>();
        mockHttpRestResult.setData("null");
        
        when(clientHttpProxy.executeSyncHttpRequest(any(HttpRequest.class)))
            .thenReturn(mockHttpRestResult);
        
        NacosException exception = assertThrows(NacosException.class,
            () -> nacosConfigMaintainerServiceImpl.publishConfig("testDataId", "testContent"));
        
        assertEquals(NacosException.SERVER_ERROR, exception.getErrCode());
        assertEquals("empty Result", exception.getErrMsg());
        verify(clientHttpProxy, times(1)).executeSyncHttpRequest(any(HttpRequest.class));
    }
    
    @Test
    void testPublishConfigWithEmptyBooleanData() throws Exception {
        HttpRestResult<String> mockHttpRestResult = new HttpRestResult<>();
        mockHttpRestResult.setData(JacksonUtils.toJson(
            new Result<Boolean>(ErrorCode.SUCCESS.getCode(), ErrorCode.SUCCESS.getMsg())));
        
        when(clientHttpProxy.executeSyncHttpRequest(any(HttpRequest.class)))
            .thenReturn(mockHttpRestResult);
        
        NacosException exception = assertThrows(NacosException.class,
            () -> nacosConfigMaintainerServiceImpl.publishConfig("testDataId", "testContent"));
        
        assertEquals(NacosException.SERVER_ERROR, exception.getErrCode());
        assertEquals("empty boolean result data", exception.getErrMsg());
        verify(clientHttpProxy, times(1)).executeSyncHttpRequest(any(HttpRequest.class));
    }
    
    @Test
    void testCasPublishForwardsHeaderAndMetadata() throws Exception {
        HttpRestResult<String> response = new HttpRestResult<>();
        response.setData(JacksonUtils.toJson(new Result<>(true)));
        when(clientHttpProxy.executeSyncHttpRequest(any(HttpRequest.class))).thenReturn(response);
        assertTrue(nacosConfigMaintainerServiceImpl.publishConfig("dataId", "group", "public",
            "content", "app", "user", "tags", "description", "text", "save settings",
            "previous-md5"));
        ArgumentCaptor<HttpRequest> captor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(clientHttpProxy).executeSyncHttpRequest(captor.capture());
        HttpRequest request = captor.getValue();
        assertEquals("POST", request.getHttpMethod());
        assertEquals("/v3/admin/cs/config", request.getPath());
        assertEquals("dataId", request.getParamValues().get("dataId"));
        assertEquals("group", request.getParamValues().get("groupName"));
        assertEquals("public", request.getParamValues().get("namespaceId"));
        assertEquals("content", request.getParamValues().get("content"));
        assertEquals("previous-md5", request.getHeaders().get("casMd5"));
        assertFalse(request.getParamValues().containsKey("casMd5"));
        assertFalse(request.getHeaders().containsKey("betaIps"));
        assertFalse(request.getParamValues().containsKey("updateForExist"));
        assertFalse(request.getHeaders().containsKey("updateForExist"));
        assertEquals("save settings", request.getParamValues().get("changeMessage"));
        assertEquals("app", request.getParamValues().get("appName"));
        assertEquals("user", request.getParamValues().get("srcUser"));
        assertEquals("tags", request.getParamValues().get("configTags"));
        assertEquals("description", request.getParamValues().get("desc"));
        assertEquals("text", request.getParamValues().get("type"));
    }
    
    @Test
    void testPublishWithBlankCasUsesOrdinaryRequest() throws Exception {
        HttpRestResult<String> response = new HttpRestResult<>();
        response.setData(JacksonUtils.toJson(new Result<>(true)));
        when(clientHttpProxy.executeSyncHttpRequest(any(HttpRequest.class))).thenReturn(response);
        for (String casMd5 : new String[] {null, "", "  "}) {
            assertTrue(nacosConfigMaintainerServiceImpl.publishConfig("dataId", "group", "public",
                "content", null, null, null, null, "text", null, casMd5));
        }
        ArgumentCaptor<HttpRequest> captor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(clientHttpProxy, times(3)).executeSyncHttpRequest(captor.capture());
        for (HttpRequest request : captor.getAllValues()) {
            assertEquals("POST", request.getHttpMethod());
            assertEquals("/v3/admin/cs/config", request.getPath());
            assertEquals("content", request.getParamValues().get("content"));
            assertFalse(request.getHeaders().containsKey("casMd5"));
            assertFalse(request.getParamValues().containsKey("casMd5"));
            assertFalse(request.getParamValues().containsKey("updateForExist"));
            assertFalse(request.getHeaders().containsKey("updateForExist"));
            assertFalse(request.getParamValues().containsKey("changeMessage"));
        }
    }
    
    @Test
    void testCasPublishRetainsTypedConflict() throws Exception {
        NacosApiException conflict = new NacosApiException(500,
            ErrorCode.RESOURCE_CONFLICT.getCode(), "conflict", "conflict");
        when(clientHttpProxy.executeSyncHttpRequest(any(HttpRequest.class))).thenThrow(conflict);
        NacosApiException actual = assertThrows(NacosApiException.class,
            () -> nacosConfigMaintainerServiceImpl.publishConfig("dataId", "group", "public",
                "content", null, null, null, null, "text", "must not apply", "previous-md5"));
        assertSame(conflict, actual);
        assertEquals(500, actual.getErrCode());
        assertEquals(ErrorCode.RESOURCE_CONFLICT.getCode(), actual.getDetailErrCode());
        ArgumentCaptor<HttpRequest> captor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(clientHttpProxy).executeSyncHttpRequest(captor.capture());
        assertEquals("previous-md5", captor.getValue().getHeaders().get("casMd5"));
        assertFalse(captor.getValue().getParamValues().containsKey("updateForExist"));
        assertFalse(captor.getValue().getHeaders().containsKey("updateForExist"));
    }
    
    @Test
    void testCasPublishRejectsOversizedMessageBeforeHttp() {
        NacosException exception = assertThrows(NacosException.class,
            () -> nacosConfigMaintainerServiceImpl.publishConfig("dataId", "group", "public",
                "content", null, null, null, null, "text", "x".repeat(513), "previous-md5"));
        assertEquals(NacosException.INVALID_PARAM, exception.getErrCode());
        org.mockito.Mockito.verifyNoInteractions(clientHttpProxy);
    }
    
    @Test
    void testPublishDefaultRejectsUnsupportedCas() throws Exception {
        ConfigMaintainerService legacy = mock(ConfigMaintainerService.class, CALLS_REAL_METHODS);
        NacosException exception = assertThrows(NacosException.class,
            () -> legacy.publishConfig("dataId", "group", "public", "content", "app", "user",
                "tags", "description", "text", "save settings", "previous-md5"));
        assertEquals(NacosException.SERVER_NOT_IMPLEMENTED, exception.getErrCode());
        verify(legacy).publishConfig("dataId", "group", "public", "content", "app", "user",
            "tags", "description", "text", "save settings", "previous-md5");
        org.mockito.Mockito.verifyNoMoreInteractions(legacy);
    }
    
    @Test
    void testPublishDefaultDelegatesBlankCasWithMetadataAndMessage() throws Exception {
        ConfigMaintainerService legacy = mock(ConfigMaintainerService.class, CALLS_REAL_METHODS);
        org.mockito.Mockito.doReturn(true).when(legacy).publishConfig("dataId", "group", "public",
            "content", "app", "user", "tags", "description", "text", "save settings");
        for (String casMd5 : new String[] {null, "", "  "}) {
            assertTrue(legacy.publishConfig("dataId", "group", "public", "content", "app", "user",
                "tags", "description", "text", "save settings", casMd5));
            verify(legacy).publishConfig("dataId", "group", "public", "content", "app", "user",
                "tags", "description", "text", "save settings", casMd5);
        }
        verify(legacy, times(3)).publishConfig("dataId", "group", "public", "content", "app",
            "user", "tags", "description", "text", "save settings");
        org.mockito.Mockito.verifyNoMoreInteractions(legacy);
    }
    
    @Test
    void testUpdateConfigMetadata() throws Exception {
        HttpRestResult<String> mockHttpRestResult = new HttpRestResult<>();
        mockHttpRestResult.setData(JacksonUtils.toJson(new Result<>(true)));
        when(clientHttpProxy.executeSyncHttpRequest(any(HttpRequest.class)))
            .thenReturn(mockHttpRestResult);
        
        boolean result =
            nacosConfigMaintainerServiceImpl.updateConfigMetadata("testDataId",
                Constants.DEFAULT_GROUP, Constants.DEFAULT_NAMESPACE_ID, "description", "tag");
        
        assertTrue(result);
        verify(clientHttpProxy, times(1)).executeSyncHttpRequest(any(HttpRequest.class));
    }
    
    @Test
    void testPublishBetaConfig() throws Exception {
        String dataId = "testDataId";
        String content = "testContent";
        String betaIps = "127.0.0.1";
        HttpRestResult<String> mockHttpRestResult = new HttpRestResult<>();
        mockHttpRestResult.setData(JacksonUtils.toJson(new Result<>(true)));
        
        when(clientHttpProxy.executeSyncHttpRequest(any(HttpRequest.class)))
            .thenReturn(mockHttpRestResult);
        
        // Act
        boolean result =
            nacosConfigMaintainerServiceImpl.publishBetaConfig(dataId, Constants.DEFAULT_GROUP,
                Constants.DEFAULT_NAMESPACE_ID, content, null, null, null, null, null, betaIps);
        
        // Assert
        assertTrue(result);
        ArgumentCaptor<HttpRequest> captor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(clientHttpProxy).executeSyncHttpRequest(captor.capture());
        assertEquals(betaIps, captor.getValue().getHeaders().get("betaIps"));
        assertFalse(captor.getValue().getHeaders().containsKey("casMd5"));
        assertFalse(captor.getValue().getParamValues().containsKey("updateForExist"));
        assertFalse(captor.getValue().getHeaders().containsKey("updateForExist"));
        assertFalse(captor.getValue().getParamValues().containsKey("changeMessage"));
    }
    
    @Test
    void testPublishBetaConfigWithoutBetaIps() throws Exception {
        String dataId = "testDataId";
        String content = "testContent";
        assertThrows(NacosException.class,
            () -> nacosConfigMaintainerServiceImpl.publishBetaConfig(dataId,
                Constants.DEFAULT_GROUP,
                Constants.DEFAULT_NAMESPACE_ID, content, null, null, null, null, null, ""),
            "betaIps is empty, not publish beta configuration, please use `publishConfig` directly");
    }
    
    @Test
    void testPublishBetaConfigKeepsExistingFormRequestWithEmptyMetadata() throws Exception {
        HttpRestResult<String> response = new HttpRestResult<>();
        response.setData(JacksonUtils.toJson(new Result<>(true)));
        when(clientHttpProxy.executeSyncHttpRequest(any(HttpRequest.class))).thenReturn(response);
        assertTrue(nacosConfigMaintainerServiceImpl.publishBetaConfig("dataId", "group", "public",
            "content", null, null, "", "", "text", "127.0.0.1"));
        
        ArgumentCaptor<HttpRequest> captor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(clientHttpProxy).executeSyncHttpRequest(captor.capture());
        HttpRequest request = captor.getValue();
        assertEquals("/v3/admin/cs/config", request.getPath());
        assertEquals("", request.getParamValues().get("configTags"));
        assertEquals("", request.getParamValues().get("desc"));
        assertEquals("127.0.0.1", request.getHeaders().get("betaIps"));
    }
    
    @Test
    void testDeleteConfig() throws Exception {
        // Arrange
        String dataId = "testDataId";
        
        HttpRestResult<String> mockHttpRestResult = new HttpRestResult<>();
        mockHttpRestResult.setData(JacksonUtils.toJson(new Result<>(true)));
        
        when(clientHttpProxy.executeSyncHttpRequest(any(HttpRequest.class)))
            .thenReturn(mockHttpRestResult);
        
        // Act
        boolean result = nacosConfigMaintainerServiceImpl.deleteConfig(dataId);
        
        // Assert
        assertTrue(result);
        verify(clientHttpProxy, times(1)).executeSyncHttpRequest(any(HttpRequest.class));
    }
    
    @Test
    void testDeleteConfigs() throws Exception {
        List<Long> ids = new ArrayList<>();
        ids.add(1L);
        ids.add(2L);
        ArgumentCaptor<HttpRequest> requestCaptor = ArgumentCaptor.forClass(HttpRequest.class);
        HttpRestResult<String> mockHttpRestResult = new HttpRestResult<>();
        mockHttpRestResult.setData(JacksonUtils.toJson(new Result<>(true)));
        
        when(clientHttpProxy.executeSyncHttpRequest(any(HttpRequest.class)))
            .thenReturn(mockHttpRestResult);
        
        boolean result = nacosConfigMaintainerServiceImpl.deleteConfigs(ids);
        
        assertTrue(result);
        verify(clientHttpProxy, times(1)).executeSyncHttpRequest(requestCaptor.capture());
        assertEquals("1,2", requestCaptor.getValue().getParamValues().get("ids"));
        assertEquals(Constants.DEFAULT_NAMESPACE_ID,
            requestCaptor.getValue().getParamValues().get("namespaceId"));
    }
    
    @Test
    void testDeleteConfigsWithNamespaceId() throws Exception {
        List<Long> ids = new ArrayList<>();
        ids.add(1L);
        ids.add(2L);
        ArgumentCaptor<HttpRequest> requestCaptor = ArgumentCaptor.forClass(HttpRequest.class);
        HttpRestResult<String> mockHttpRestResult = new HttpRestResult<>();
        mockHttpRestResult.setData(JacksonUtils.toJson(new Result<>(true)));
        
        when(clientHttpProxy.executeSyncHttpRequest(any(HttpRequest.class)))
            .thenReturn(mockHttpRestResult);
        
        boolean result = nacosConfigMaintainerServiceImpl.deleteConfigs(ids, "namespaceId");
        
        assertTrue(result);
        verify(clientHttpProxy, times(1)).executeSyncHttpRequest(requestCaptor.capture());
        assertEquals("1,2", requestCaptor.getValue().getParamValues().get("ids"));
        assertEquals("namespaceId", requestCaptor.getValue().getParamValues().get("namespaceId"));
    }
    
    @Test
    void testListConfigs() throws Exception {
        // Arrange
        final String namespaceId = "testNamespace";
        int pageNo = 1;
        int pageSize = 100;
        
        Page<ConfigBasicInfo> expectedPage = new Page<>();
        expectedPage.setPageNumber(pageNo);
        expectedPage.setPagesAvailable(pageSize);
        
        HttpRestResult<String> mockHttpRestResult = new HttpRestResult<>();
        mockHttpRestResult.setData(JacksonUtils.toJson(new Result<>(expectedPage)));
        
        when(clientHttpProxy.executeSyncHttpRequest(any(HttpRequest.class)))
            .thenReturn(mockHttpRestResult);
        
        // Act
        Page<ConfigBasicInfo> result = nacosConfigMaintainerServiceImpl.listConfigs(namespaceId);
        
        // Assert
        assertNotNull(result);
        assertEquals(pageNo, result.getPageNumber());
        assertEquals(pageSize, result.getPagesAvailable());
        verify(clientHttpProxy, times(1)).executeSyncHttpRequest(any(HttpRequest.class));
    }
    
    @Test
    void testSearchConfigs() throws Exception {
        // Arrange
        final String dataId = "testDataId";
        final String groupName = "testGroup";
        final String namespaceId = "testNamespace";
        int pageNo = 1;
        int pageSize = 100;
        
        Page<ConfigBasicInfo> expectedPage = new Page<>();
        expectedPage.setPageNumber(pageNo);
        expectedPage.setPagesAvailable(pageSize);
        
        HttpRestResult<String> mockHttpRestResult = new HttpRestResult<>();
        mockHttpRestResult.setData(JacksonUtils.toJson(new Result<>(expectedPage)));
        
        when(clientHttpProxy.executeSyncHttpRequest(any(HttpRequest.class)))
            .thenReturn(mockHttpRestResult);
        
        // Act
        Page<ConfigBasicInfo> result =
            nacosConfigMaintainerServiceImpl.searchConfigs(dataId, groupName, namespaceId);
        
        // Assert
        assertNotNull(result);
        assertEquals(pageNo, result.getPageNumber());
        assertEquals(pageSize, result.getPagesAvailable());
        verify(clientHttpProxy, times(1)).executeSyncHttpRequest(any(HttpRequest.class));
    }
    
    @Test
    void testSearchConfigByDetails() throws Exception {
        // Arrange
        final String dataId = "testDataId";
        final String groupName = "testGroup";
        final String namespaceId = "testNamespace";
        final String configDetail = "testDetail";
        final String search = "testSearch";
        int pageNo = 1;
        int pageSize = 10;
        
        Page<ConfigBasicInfo> expectedPage = new Page<>();
        expectedPage.setPageNumber(pageNo);
        expectedPage.setPagesAvailable(pageSize);
        
        HttpRestResult<String> mockHttpRestResult = new HttpRestResult<>();
        mockHttpRestResult.setData(JacksonUtils.toJson(new Result<>(expectedPage)));
        
        when(clientHttpProxy.executeSyncHttpRequest(any(HttpRequest.class)))
            .thenReturn(mockHttpRestResult);
        
        // Act
        Page<ConfigBasicInfo> result =
            nacosConfigMaintainerServiceImpl.searchConfigByDetails(dataId, groupName,
                namespaceId, configDetail, search, "", "", "", pageNo, pageSize);
        
        // Assert
        assertNotNull(result);
        assertEquals(pageNo, result.getPageNumber());
        assertEquals(pageSize, result.getPagesAvailable());
        verify(clientHttpProxy, times(1)).executeSyncHttpRequest(any(HttpRequest.class));
    }
    
    @Test
    void testGetListeners() throws Exception {
        // Arrange
        final String dataId = "testDataId";
        final String groupName = "testGroup";
        Map<String, String> lisentersGroupkeyStatusMap = new HashMap<>();
        ConfigListenerInfo expectedStatus = new ConfigListenerInfo();
        expectedStatus.setQueryType(ConfigListenerInfo.QUERY_TYPE_CONFIG);
        expectedStatus.setListenersStatus(lisentersGroupkeyStatusMap);
        
        HttpRestResult<String> mockHttpRestResult = new HttpRestResult<>();
        mockHttpRestResult.setData(JacksonUtils.toJson(new Result<>(expectedStatus)));
        
        when(clientHttpProxy.executeSyncHttpRequest(any(HttpRequest.class)))
            .thenReturn(mockHttpRestResult);
        
        // Act
        ConfigListenerInfo result =
            nacosConfigMaintainerServiceImpl.getListeners(dataId, groupName);
        
        // Assert
        assertNotNull(result);
        assertEquals(ConfigListenerInfo.QUERY_TYPE_CONFIG, result.getQueryType());
        assertEquals(lisentersGroupkeyStatusMap, result.getListenersStatus());
        verify(clientHttpProxy, times(1)).executeSyncHttpRequest(any(HttpRequest.class));
    }
    
    @Test
    void testStopBeta() throws Exception {
        // Arrange
        String dataId = "testDataId";
        String groupName = "testGroup";
        
        HttpRestResult<String> mockHttpRestResult = new HttpRestResult<>();
        mockHttpRestResult.setData(JacksonUtils.toJson(new Result<>(true)));
        
        when(clientHttpProxy.executeSyncHttpRequest(any(HttpRequest.class)))
            .thenReturn(mockHttpRestResult);
        
        // Act
        boolean result = nacosConfigMaintainerServiceImpl.stopBeta(dataId, groupName);
        
        // Assert
        assertTrue(result);
        verify(clientHttpProxy, times(1)).executeSyncHttpRequest(any(HttpRequest.class));
    }
    
    @Test
    void testQueryBeta() throws Exception {
        // Arrange
        final String dataId = "testDataId";
        final String groupName = "testGroup";
        
        ConfigGrayInfo expectedConfig = new ConfigGrayInfo();
        expectedConfig.setDataId(dataId);
        expectedConfig.setGroupName(groupName);
        
        HttpRestResult<String> mockHttpRestResult = new HttpRestResult<>();
        mockHttpRestResult.setData(JacksonUtils.toJson(new Result<>(expectedConfig)));
        
        when(clientHttpProxy.executeSyncHttpRequest(any(HttpRequest.class)))
            .thenReturn(mockHttpRestResult);
        
        // Act
        ConfigGrayInfo result = nacosConfigMaintainerServiceImpl.queryBeta(dataId, groupName);
        
        // Assert
        assertNotNull(result);
        assertEquals(dataId, result.getDataId());
        assertEquals(groupName, result.getGroupName());
        verify(clientHttpProxy, times(1)).executeSyncHttpRequest(any(HttpRequest.class));
    }
    
    @Test
    void testCloneConfig() throws Exception {
        // Arrange
        final String namespaceId = "testNamespace";
        final List<ConfigCloneInfo> configBeansList = new ArrayList<>();
        final String srcUser = "testUser";
        final SameConfigPolicy policy = SameConfigPolicy.ABORT;
        
        Map<String, Object> expectedResult = new HashMap<>();
        expectedResult.put("success", true);
        
        HttpRestResult<String> mockHttpRestResult = new HttpRestResult<>();
        mockHttpRestResult.setData(JacksonUtils.toJson(new Result<>(expectedResult)));
        
        when(clientHttpProxy.executeSyncHttpRequest(any(HttpRequest.class)))
            .thenReturn(mockHttpRestResult);
        
        // Act
        Map<String, Object> result =
            nacosConfigMaintainerServiceImpl.cloneConfig(namespaceId, configBeansList, srcUser,
                policy);
        
        // Assert
        assertNotNull(result);
        assertTrue((Boolean) result.get("success"));
        ArgumentCaptor<HttpRequest> requestCaptor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(clientHttpProxy, times(1)).executeSyncHttpRequest(requestCaptor.capture());
        Map<String, String> params = requestCaptor.getValue().getParamValues();
        assertEquals(namespaceId, params.get("namespaceId"));
        assertEquals(namespaceId, params.get("sourceNamespaceId"));
    }
    
    @Test
    void testCloneConfigWithSourceAndTargetNamespace() throws Exception {
        final String sourceNamespaceId = "sourceNamespace";
        final String targetNamespaceId = "targetNamespace";
        final List<ConfigCloneInfo> configBeansList = new ArrayList<>();
        final String srcUser = "testUser";
        final SameConfigPolicy policy = SameConfigPolicy.ABORT;
        
        Map<String, Object> expectedResult = new HashMap<>();
        expectedResult.put("success", true);
        
        HttpRestResult<String> mockHttpRestResult = new HttpRestResult<>();
        mockHttpRestResult.setData(JacksonUtils.toJson(new Result<>(expectedResult)));
        
        when(clientHttpProxy.executeSyncHttpRequest(any(HttpRequest.class)))
            .thenReturn(mockHttpRestResult);
        
        Map<String, Object> result =
            nacosConfigMaintainerServiceImpl.cloneConfig(sourceNamespaceId, targetNamespaceId,
                configBeansList, srcUser, policy);
        
        assertNotNull(result);
        assertTrue((Boolean) result.get("success"));
        ArgumentCaptor<HttpRequest> requestCaptor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(clientHttpProxy, times(1)).executeSyncHttpRequest(requestCaptor.capture());
        Map<String, String> params = requestCaptor.getValue().getParamValues();
        assertEquals(targetNamespaceId, params.get("namespaceId"));
        assertEquals(sourceNamespaceId, params.get("sourceNamespaceId"));
    }
    
    @Test
    void testCloneConfigWithResultPreservesBusinessFailure() throws Exception {
        Result<Map<String, Object>> failure =
            Result.failure(ErrorCode.NO_SELECTED_CONFIG, Collections.singletonMap("succCount", 0));
        HttpRestResult<String> response = new HttpRestResult<>();
        response.setData(JacksonUtils.toJson(failure));
        when(clientHttpProxy.executeSyncHttpRequest(any(HttpRequest.class))).thenReturn(response);
        
        Result<Map<String, Object>> actual = nacosConfigMaintainerServiceImpl.cloneConfigWithResult(
            "sourceNamespace", "targetNamespace", Collections.emptyList(), "testUser",
            SameConfigPolicy.ABORT);
        
        assertEquals(failure.getCode(), actual.getCode());
        assertEquals(failure.getMessage(), actual.getMessage());
        assertEquals(failure.getData(), actual.getData());
    }
    
    @Test
    void testCloneConfigWithResultDefaultRejectsUnsupportedImplementation() throws Exception {
        ConfigMaintainerService legacy = mock(ConfigMaintainerService.class, CALLS_REAL_METHODS);
        NacosException exception = assertThrows(NacosException.class,
            () -> legacy.cloneConfigWithResult("public", "public", Collections.emptyList(),
                "testUser", SameConfigPolicy.ABORT));
        assertEquals(NacosException.SERVER_NOT_IMPLEMENTED, exception.getErrCode());
        verify(legacy).cloneConfigWithResult("public", "public", Collections.emptyList(),
            "testUser", SameConfigPolicy.ABORT);
        org.mockito.Mockito.verifyNoMoreInteractions(legacy);
    }
    
    @Test
    void testListConfigHistory() throws Exception {
        // Arrange
        String dataId = "testDataId";
        String groupName = "testGroup";
        String namespaceId = "testNamespace";
        int pageNo = 1;
        int pageSize = 10;
        
        Page<ConfigHistoryBasicInfo> expectedPage = new Page<>();
        HttpRestResult<String> mockHttpRestResult = new HttpRestResult<>();
        mockHttpRestResult
            .setData(new ObjectMapper().writeValueAsString(new Result<>(expectedPage)));
        
        when(clientHttpProxy.executeSyncHttpRequest(any())).thenReturn(mockHttpRestResult);
        
        // Act
        Page<ConfigHistoryBasicInfo> result =
            nacosConfigMaintainerServiceImpl.listConfigHistory(dataId, groupName,
                namespaceId, pageNo, pageSize);
        
        // Assert
        assertNotNull(result);
        verify(clientHttpProxy, times(1)).executeSyncHttpRequest(any());
    }
    
    @Test
    void testGetConfigHistoryInfo() throws Exception {
        // Arrange
        final String dataId = "testDataId";
        final String groupName = "testGroup";
        final String namespaceId = "testNamespace";
        final Long nid = 1L;
        
        ConfigHistoryDetailInfo expectedConfig = new ConfigHistoryDetailInfo();
        expectedConfig.setCreateTime(System.currentTimeMillis());
        expectedConfig.setModifyTime(System.currentTimeMillis());
        expectedConfig.setSchema("schema text");
        HttpRestResult<String> mockHttpRestResult = new HttpRestResult<>();
        mockHttpRestResult
            .setData(new ObjectMapper().writeValueAsString(new Result<>(expectedConfig)));
        
        when(clientHttpProxy.executeSyncHttpRequest(any())).thenReturn(mockHttpRestResult);
        
        // Act
        ConfigHistoryDetailInfo result =
            nacosConfigMaintainerServiceImpl.getConfigHistoryInfo(dataId, groupName,
                namespaceId, nid);
        
        // Assert
        assertNotNull(result);
        assertEquals(expectedConfig.getSchema(), result.getSchema());
        verify(clientHttpProxy, times(1)).executeSyncHttpRequest(any());
    }
    
    @Test
    void testGetPreviousConfigHistoryInfo() throws Exception {
        // Arrange
        final String dataId = "testDataId";
        final String groupName = "testGroup";
        final String namespaceId = "testNamespace";
        final Long id = 1L;
        
        ConfigHistoryDetailInfo expectedConfig = new ConfigHistoryDetailInfo();
        expectedConfig.setCreateTime(System.currentTimeMillis());
        expectedConfig.setModifyTime(System.currentTimeMillis());
        expectedConfig.setSchema("schema text");
        HttpRestResult<String> mockHttpRestResult = new HttpRestResult<>();
        mockHttpRestResult
            .setData(new ObjectMapper().writeValueAsString(new Result<>(expectedConfig)));
        
        when(clientHttpProxy.executeSyncHttpRequest(any())).thenReturn(mockHttpRestResult);
        
        // Act
        ConfigHistoryDetailInfo result =
            nacosConfigMaintainerServiceImpl.getPreviousConfigHistoryInfo(dataId,
                groupName, namespaceId, id);
        
        // Assert
        assertNotNull(result);
        assertEquals(expectedConfig.getSchema(), result.getSchema());
        verify(clientHttpProxy, times(1)).executeSyncHttpRequest(any());
    }
    
    @Test
    void testGetConfigListByNamespace() throws Exception {
        // Arrange
        String namespaceId = "testNamespace";
        
        List<ConfigBasicInfo> expectedList = new ArrayList<>();
        HttpRestResult<String> mockHttpRestResult = new HttpRestResult<>();
        mockHttpRestResult
            .setData(new ObjectMapper().writeValueAsString(new Result<>(expectedList)));
        
        when(clientHttpProxy.executeSyncHttpRequest(any())).thenReturn(mockHttpRestResult);
        
        // Act
        List<ConfigBasicInfo> result =
            nacosConfigMaintainerServiceImpl.getConfigListByNamespace(namespaceId);
        
        // Assert
        assertNotNull(result);
        verify(clientHttpProxy, times(1)).executeSyncHttpRequest(any());
    }
    
    @Test
    void testUpdateLocalCacheFromStore() throws Exception {
        // Arrange
        HttpRestResult<String> mockHttpRestResult = new HttpRestResult<>();
        mockHttpRestResult.setData(new ObjectMapper().writeValueAsString(new Result<>("success")));
        
        when(clientHttpProxy.executeSyncHttpRequest(any())).thenReturn(mockHttpRestResult);
        
        // Act
        String result = nacosConfigMaintainerServiceImpl.updateLocalCacheFromStore();
        
        // Assert
        assertEquals("success", result);
        verify(clientHttpProxy, times(1)).executeSyncHttpRequest(any());
    }
    
    @Test
    void testSetLogLevel() throws Exception {
        // Arrange
        String logName = "testLog";
        String logLevel = "INFO";
        
        HttpRestResult<String> mockHttpRestResult = new HttpRestResult<>();
        mockHttpRestResult.setData(new ObjectMapper().writeValueAsString(new Result<>("success")));
        
        when(clientHttpProxy.executeSyncHttpRequest(any())).thenReturn(mockHttpRestResult);
        
        // Act
        String result = nacosConfigMaintainerServiceImpl.setLogLevel(logName, logLevel);
        
        // Assert
        assertEquals("success", result);
        verify(clientHttpProxy, times(1)).executeSyncHttpRequest(any());
    }
    
    @Test
    void testGetAllSubClientConfigByIp() throws Exception {
        
        ConfigListenerInfo expectedStatus = new ConfigListenerInfo();
        HttpRestResult<String> mockHttpRestResult = new HttpRestResult<>();
        expectedStatus.setQueryType(ConfigListenerInfo.QUERY_TYPE_IP);
        mockHttpRestResult
            .setData(new ObjectMapper().writeValueAsString(new Result<>(expectedStatus)));
        when(clientHttpProxy.executeSyncHttpRequest(any())).thenReturn(mockHttpRestResult);
        // Arrange
        String ip = "127.0.0.1";
        boolean all = true;
        String namespaceId = "testNamespace";
        
        // Act
        ConfigListenerInfo result =
            nacosConfigMaintainerServiceImpl.getAllSubClientConfigByIp(ip, all, namespaceId,
                true);
        
        // Assert
        assertNotNull(result);
        verify(clientHttpProxy, times(1)).executeSyncHttpRequest(any());
    }
    
    @Test
    void testPublishOperationMessageForwarding() throws Exception {
        HttpRestResult<String> response = new HttpRestResult<>();
        response.setData(JacksonUtils.toJson(new Result<>(true)));
        when(clientHttpProxy.executeSyncHttpRequest(any(HttpRequest.class))).thenReturn(response);
        String message = "  release\nreason  ";
        assertTrue(nacosConfigMaintainerServiceImpl.publishConfig("data", "group", "", "content",
            "app", "user", "tags", "description", "text", message));
        ArgumentCaptor<HttpRequest> captor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(clientHttpProxy).executeSyncHttpRequest(captor.capture());
        assertEquals(message, captor.getValue().getParamValues().get("changeMessage"));
        assertEquals("description", captor.getValue().getParamValues().get("desc"));
        assertFalse(captor.getValue().getParamValues().containsKey("updateForExist"));
        assertFalse(captor.getValue().getHeaders().containsKey("updateForExist"));
        assertFalse(captor.getValue().getHeaders().containsKey("casMd5"));
    }
    
    @Test
    void testPublishOperationMessageRejectsOversizeBeforeHttp() {
        NacosException error = assertThrows(NacosException.class,
            () -> nacosConfigMaintainerServiceImpl.publishConfig("data", "group", "", "content",
                "app", "user", "tags", "description", "text", new String(new char[513])));
        assertEquals(NacosException.INVALID_PARAM, error.getErrCode());
        org.mockito.Mockito.verifyNoInteractions(clientHttpProxy);
    }
    
}
