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

package com.alibaba.nacos.maintainer.client.remote;

import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.exception.api.NacosApiException;
import com.alibaba.nacos.common.constant.HttpHeaderConsts;
import com.alibaba.nacos.common.http.client.handler.StringResponseHandler;
import com.alibaba.nacos.common.http.client.response.HttpClientResponse;
import com.alibaba.nacos.common.http.param.Header;
import com.alibaba.nacos.common.http.param.Query;
import com.alibaba.nacos.common.http.HttpClientConfig;
import com.alibaba.nacos.common.http.HttpRestResult;
import com.alibaba.nacos.common.http.client.NacosRestTemplate;
import com.alibaba.nacos.common.utils.IoUtils;
import com.alibaba.nacos.maintainer.client.address.DefaultServerListManager;
import com.alibaba.nacos.maintainer.client.model.HttpRequest;
import com.alibaba.nacos.maintainer.client.utils.ParamUtil;
import com.alibaba.nacos.plugin.auth.api.RequestResource;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.reflect.Field;
import java.io.ByteArrayInputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

public class ClientHttpProxyTest {
    
    private static final RequestResource REQUEST_RESOURCE = new RequestResource();
    
    private ClientHttpProxy clientHttpProxy;
    
    private DefaultServerListManager mockServerListManager;
    
    private NacosRestTemplate mockNacosRestTemplate;
    
    private int cachedReadTimeout;
    
    @BeforeEach
    public void setUp() throws Exception {
        cachedReadTimeout = ParamUtil.getReadTimeout();
        mockServerListManager = mock(DefaultServerListManager.class);
        mockNacosRestTemplate = mock(NacosRestTemplate.class);
        
        HttpClientManager mockHttpClientManager = mock(HttpClientManager.class);
        when(mockHttpClientManager.getNacosRestTemplate()).thenReturn(mockNacosRestTemplate);
        
        Field instanceField = HttpClientManager.class.getDeclaredField("httpClientManager");
        instanceField.setAccessible(true);
        instanceField.set(null, mockHttpClientManager);
        
        Properties properties = new Properties();
        properties.setProperty("serverAddr", "localhost:8848");
        clientHttpProxy = new ClientHttpProxy(properties);
        
        Field serverListManagerField = ClientHttpProxy.class.getDeclaredField("serverListManager");
        serverListManagerField.setAccessible(true);
        serverListManagerField.set(clientHttpProxy, mockServerListManager);
    }
    
    @AfterEach
    void tearDown() throws NacosException {
        clientHttpProxy.shutdown();
        ParamUtil.setReadTimeout(cachedReadTimeout);
    }
    
    @ParameterizedTest
    @ValueSource(strings = {"POST", "PUT"})
    void testMultipartBodyOmitsNullAndEmptyFields(String method) throws Exception {
        when(mockServerListManager.getCurrentServer()).thenReturn("http://127.0.0.1:8848");
        String card = "{\"description\":\"中文 + & %\"}";
        when(mockNacosRestTemplate.exchange(anyString(), any(), any(), any(), any(), eq(method),
            eq(String.class))).thenAnswer(call -> {
                Header headers = call.getArgument(2);
                Query query = call.getArgument(3);
                String body = call.getArgument(4);
                assertTrue(query.isEmpty());
                assertEquals("test-token", headers.getValue("accessToken"));
                String type = headers.getValue(HttpHeaderConsts.CONTENT_TYPE);
                assertTrue(type.startsWith("multipart/form-data; boundary="));
                String boundary = type.substring(type.indexOf('=') + 1);
                assertEquals(
                    "--" + boundary + "\r\nContent-Disposition: form-data; name=\"skillCard\"\r\n"
                        + "Content-Type: text/plain;charset=UTF-8\r\n\r\n" + card + "\r\n--"
                        + boundary + "--\r\n",
                    body);
                HttpRestResult<String> result = new HttpRestResult<>();
                result.setCode(200);
                return result;
            });
        Map<String, String> fields = new HashMap<>();
        fields.put("skillCard", card);
        fields.put("commitMsg", "");
        fields.put("basedOnVersion", null);
        HttpRequest request = new HttpRequest.Builder().setHttpMethod(method).setPath("/draft")
            .addHeader(Collections.singletonMap("accessToken", "test-token"))
            .setMultipartForm(true)
            .setParamValue(fields).build();
        assertEquals(200, clientHttpProxy.executeSyncHttpRequest(request).getCode());
    }
    
    @Test
    void testFileUploadTakesPrecedenceOverMultipartTextFields() throws Exception {
        AtomicReference<String> query = new AtomicReference<>();
        AtomicReference<String> body = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/upload", exchange -> {
            try {
                query.set(exchange.getRequestURI().getRawQuery());
                body.set(
                    IoUtils.toString(exchange.getRequestBody(), StandardCharsets.UTF_8.name()));
                exchange.sendResponseHeaders(200, -1);
            } finally {
                exchange.close();
            }
        });
        server.start();
        try {
            when(mockServerListManager.getCurrentServer())
                .thenReturn("http://127.0.0.1:" + server.getAddress().getPort());
            HttpRequest request = new HttpRequest.Builder().setHttpMethod("POST").setPath("/upload")
                .setParamValue(Collections.singletonMap("namespaceId", "dev"))
                .setFileUpload("zip-data".getBytes(StandardCharsets.UTF_8), "skill.zip", "file")
                .setMultipartForm(true).build();
            
            assertEquals(200, clientHttpProxy.executeSyncHttpRequest(request).getCode());
            assertEquals("namespaceId=dev", query.get());
            assertTrue(body.get().contains("name=\"file\"; filename=\"skill.zip\""));
            assertTrue(body.get().contains("\r\n\r\nzip-data\r\n"));
        } finally {
            server.stop(0);
        }
    }
    
    @Test
    void testGetIgnoresMultipartFlagAndKeepsQueryParameters() throws Exception {
        when(mockServerListManager.getCurrentServer()).thenReturn("http://127.0.0.1:8848");
        when(mockNacosRestTemplate.get(anyString(), any(), any(), any(), eq(String.class)))
            .thenAnswer(call -> {
                Query query = call.getArgument(3);
                assertEquals("dev", query.getValue("namespaceId"));
                HttpRestResult<String> result = new HttpRestResult<>();
                result.setCode(200);
                return result;
            });
        HttpRequest request = new HttpRequest.Builder().setHttpMethod("GET").setPath("/test")
            .setParamValue(Collections.singletonMap("namespaceId", "dev"))
            .setMultipartForm(true).build();
        
        assertEquals(200, clientHttpProxy.executeSyncHttpRequest(request).getCode());
    }
    
    @Test
    void testInvalidMultipartFieldNameIsRejectedBeforeSending() {
        String server = "http://127.0.0.1:8848";
        when(mockServerListManager.getCurrentServer()).thenReturn(server);
        when(mockServerListManager.genNextServer()).thenReturn(server);
        HttpRequest request = new HttpRequest.Builder().setHttpMethod("POST").setPath("/draft")
            .setParamValue(Collections.singletonMap("bad\r\nname", "value"))
            .setMultipartForm(true).build();
        
        assertThrows(NacosException.class, () -> clientHttpProxy.executeSyncHttpRequest(request));
        verifyNoInteractions(mockNacosRestTemplate);
    }
    
    @Test
    void testExecuteSyncHttpRequestSuccess() throws Exception {
        when(mockServerListManager.getCurrentServer()).thenReturn("http://127.0.0.1:8848");
        
        HttpRestResult<Object> mockResult = new HttpRestResult<>();
        mockResult.setCode(200);
        mockResult.setData("Success");
        when(mockNacosRestTemplate.get(anyString(), any(), any(), any(), eq(String.class)))
            .thenReturn(mockResult);
        
        HttpRequest request = new HttpRequest("GET", "/test", new HashMap<>(), new HashMap<>(),
            null, REQUEST_RESOURCE);
        
        HttpRestResult<String> result = clientHttpProxy.executeSyncHttpRequest(request);
        
        assertNotNull(result);
        assertEquals(200, result.getCode());
        assertEquals("Success", result.getData());
        
        verify(mockNacosRestTemplate, times(1)).get(anyString(), any(), any(), any(),
            eq(String.class));
    }
    
    @Test
    void testExecuteSyncHttpRequestRetryOnFailure() throws Exception {
        when(mockServerListManager.getCurrentServer()).thenReturn("http://127.0.0.1:8848");
        when(mockServerListManager.genNextServer()).thenReturn("localhost:8848");
        
        HttpRestResult<Object> mockFailureResult = new HttpRestResult<>();
        mockFailureResult.setCode(500);
        mockFailureResult
            .setMessage("{\"code\":30000,\"message\":\"server error\",\"data\":\"retry\"}");
        HttpRestResult<Object> mockSuccessResult = new HttpRestResult<>();
        mockSuccessResult.setCode(200);
        mockSuccessResult.setData("Success");
        
        when(mockNacosRestTemplate.get(anyString(), any(), any(), any(), eq(String.class)))
            .thenReturn(
                mockFailureResult)
            .thenReturn(mockSuccessResult);
        
        HttpRequest request = new HttpRequest("GET", "/test", new HashMap<>(), new HashMap<>(),
            null, REQUEST_RESOURCE);
        
        HttpRestResult<String> result = clientHttpProxy.executeSyncHttpRequest(request);
        
        assertNotNull(result);
        assertEquals(200, result.getCode());
        assertEquals("Success", result.getData());
        
        verify(mockNacosRestTemplate, times(2)).get(anyString(), any(), any(), any(),
            eq(String.class));
        verify(mockServerListManager).genNextServer();
    }
    
    @Test
    void testExecuteSyncHttpRequestRetryOnException() throws Exception {
        when(mockServerListManager.getCurrentServer()).thenReturn("http://127.0.0.1:8848");
        when(mockServerListManager.genNextServer()).thenReturn("localhost:8848");
        
        HttpRestResult<Object> mockSuccessResult = new HttpRestResult<>();
        mockSuccessResult.setCode(200);
        mockSuccessResult.setData("Success");
        
        when(mockNacosRestTemplate.get(anyString(), any(), any(), any(), eq(String.class)))
            .thenThrow(
                new RuntimeException("Mock"))
            .thenReturn(mockSuccessResult);
        
        HttpRequest request = new HttpRequest("GET", "/test", new HashMap<>(), new HashMap<>(),
            null, REQUEST_RESOURCE);
        
        HttpRestResult<String> result = clientHttpProxy.executeSyncHttpRequest(request);
        
        assertNotNull(result);
        assertEquals(200, result.getCode());
        assertEquals("Success", result.getData());
        
        verify(mockNacosRestTemplate, times(2)).get(anyString(), any(), any(), any(),
            eq(String.class));
    }
    
    @Test
    void testExecuteSyncHttpRequestRetryOnExceptionExceeded() throws Exception {
        when(mockServerListManager.getCurrentServer()).thenReturn("http://127.0.0.1:8848");
        when(mockServerListManager.genNextServer()).thenReturn("localhost:8848");
        
        when(mockNacosRestTemplate.get(anyString(), any(), any(), any(), eq(String.class)))
            .thenThrow(
                new RuntimeException("Mock"));
        
        HttpRequest request = new HttpRequest("GET", "/test", new HashMap<>(), new HashMap<>(),
            null, REQUEST_RESOURCE);
        
        assertThrows(NacosException.class, () -> clientHttpProxy.executeSyncHttpRequest(request),
            "No available server after 3 retries, last tried server: localhost:8848");
        
        verify(mockNacosRestTemplate, times(4)).get(anyString(), any(), any(), any(),
            eq(String.class));
    }
    
    @Test
    void testExecuteSyncHttpRequestMaxRetryExceeded() throws Exception {
        when(mockServerListManager.getCurrentServer()).thenReturn("http://127.0.0.1:8848");
        when(mockServerListManager.genNextServer()).thenReturn("localhost:8848");
        
        HttpRestResult<Object> mockFailureResult = new HttpRestResult<>();
        mockFailureResult.setCode(500);
        when(mockNacosRestTemplate.get(anyString(), any(), any(), any(), eq(String.class)))
            .thenReturn(
                mockFailureResult);
        
        HttpRequest request = new HttpRequest("GET", "/test", new HashMap<>(), new HashMap<>(),
            null, REQUEST_RESOURCE);
        
        Exception exception = assertThrows(NacosException.class, () -> {
            clientHttpProxy.executeSyncHttpRequest(request);
        });
        
        assertTrue(exception.getMessage().contains("No available server after"));
        
        verify(mockNacosRestTemplate, times(4)).get(anyString(), any(), any(), any(),
            eq(String.class));
    }
    
    @Test
    void testExecuteSyncHttpRequestTimeout() throws Exception {
        when(mockServerListManager.getCurrentServer()).thenReturn("http://127.0.0.1:8848");
        when(mockServerListManager.genNextServer()).thenReturn("localhost:8848");
        ParamUtil.setReadTimeout(10);
        
        HttpRestResult<Object> mockFailureResult = new HttpRestResult<>();
        mockFailureResult.setCode(500);
        when(mockNacosRestTemplate.get(anyString(), any(), any(), any(), eq(String.class)))
            .thenReturn(
                mockFailureResult);
        
        HttpRequest request = new HttpRequest("GET", "/test", new HashMap<>(), new HashMap<>(),
            null, REQUEST_RESOURCE);
        
        Exception exception = assertThrows(NacosException.class, () -> {
            clientHttpProxy.executeSyncHttpRequest(request);
        });
        
        assertTrue(exception.getMessage().contains("No available server after"));
        
        verify(mockNacosRestTemplate, times(1)).get(anyString(), any(), any(), any(),
            eq(String.class));
    }
    
    @ParameterizedTest
    @CsvSource({"400,23000,false", "404,20004,false", "404,50100,false", "409,98765,false",
        "400,23000,true", "404,20004,true", "404,50100,true", "409,98765,true"})
    void testPreserveRemoteBusinessError(int status, int code, boolean uploadBody)
        throws Exception {
        String body = "{\"code\":" + code + ",\"message\":\"remote summary\","
            + "\"data\":\"Required parameter agentCard.protocolVersion not present\"}";
        HttpRestResult<Object> failure;
        if (uploadBody) {
            failure = new HttpRestResult<>(Header.newInstance(), status, body, "HTTP error");
        } else {
            HttpClientResponse response = mock(HttpClientResponse.class);
            when(response.getStatusCode()).thenReturn(status);
            when(response.getHeaders()).thenReturn(Header.newInstance());
            when(response.getBody())
                .thenReturn(new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)));
            HttpRestResult<String> handled = new StringResponseHandler().handle(response);
            assertNull(handled.getData());
            failure =
                new HttpRestResult<>(handled.getHeader(), handled.getCode(), handled.getData(),
                    handled.getMessage());
        }
        when(mockServerListManager.getCurrentServer()).thenReturn("localhost:8848");
        when(mockNacosRestTemplate.get(anyString(), any(), any(), any(), eq(String.class)))
            .thenReturn(failure);
        NacosApiException exception = assertThrows(NacosApiException.class,
            () -> clientHttpProxy.executeSyncHttpRequest(errorRequest()));
        assertEquals(status, exception.getErrCode());
        assertEquals(code, exception.getDetailErrCode());
        assertEquals("remote summary", exception.getErrAbstract());
        assertEquals("Required parameter agentCard.protocolVersion not present",
            exception.getErrMsg());
        verify(mockNacosRestTemplate, times(4)).get(anyString(), any(), any(), any(),
            eq(String.class));
        verify(mockServerListManager, never()).genNextServer();
    }
    
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"plain error", "{broken", "null", "[]", "{}",
        "{\"message\":\"legacy detail\"}", "{\"code\":null,\"message\":\"legacy detail\"}",
        "{\"code\":0,\"message\":\"success\"}",
        "{\"code\":20004,\"message\":\"object error\",\"data\":{\"reason\":\"missing\"}}"})
    void testNonstandardErrorFallback(String body) throws Exception {
        when(mockServerListManager.getCurrentServer()).thenReturn("localhost:8848");
        when(mockNacosRestTemplate.get(anyString(), any(), any(), any(), eq(String.class)))
            .thenReturn(new HttpRestResult<>(Header.newInstance(), 400, null, body));
        NacosException exception = assertThrows(NacosException.class,
            () -> clientHttpProxy.executeSyncHttpRequest(errorRequest()));
        assertFalse(exception instanceof NacosApiException);
        assertEquals(400, exception.getErrCode());
        assertTrue(exception.getErrMsg().contains("No available server after"));
        verify(mockNacosRestTemplate, times(4)).get(anyString(), any(), any(), any(),
            eq(String.class));
    }
    
    @Test
    void testBusinessErrorWithoutDetailUsesSummary() throws Exception {
        when(mockServerListManager.getCurrentServer()).thenReturn("localhost:8848");
        when(mockNacosRestTemplate.get(anyString(), any(), any(), any(), eq(String.class)))
            .thenReturn(new HttpRestResult<>(Header.newInstance(), 404, null,
                "{\"code\":20004,\"message\":\"resource missing\",\"data\":null}"));
        NacosApiException exception = assertThrows(NacosApiException.class,
            () -> clientHttpProxy.executeSyncHttpRequest(errorRequest()));
        assertEquals(404, exception.getErrCode());
        assertEquals(20004, exception.getDetailErrCode());
        assertEquals("resource missing", exception.getErrAbstract());
        assertEquals("resource missing", exception.getErrMsg());
    }
    
    private HttpRequest errorRequest() {
        return new HttpRequest("GET", "/test", new HashMap<>(), new HashMap<>(), null,
            REQUEST_RESOURCE);
    }
    
    @Test
    void testExecuteSyncHttpRequestRetryOnNoRight() throws Exception {
        clientHttpProxy = spy(clientHttpProxy);
        when(mockServerListManager.getCurrentServer()).thenReturn("http://127.0.0.1:8848");
        when(mockServerListManager.genNextServer()).thenReturn("localhost:8848");
        
        HttpRestResult<Object> mockFailureResult = new HttpRestResult<>();
        mockFailureResult.setCode(403);
        mockFailureResult.setMessage(
            "{\"code\":10002,\"message\":\"access denied\",\"data\":\"expired token\"}");
        HttpRestResult<Object> mockSuccessResult = new HttpRestResult<>();
        mockSuccessResult.setCode(200);
        mockSuccessResult.setData("Success");
        
        when(mockNacosRestTemplate.get(anyString(), any(), any(), any(), eq(String.class)))
            .thenReturn(
                mockFailureResult)
            .thenReturn(mockSuccessResult);
        
        HttpRequest request = new HttpRequest("GET", "/test", new HashMap<>(), new HashMap<>(),
            null, REQUEST_RESOURCE);
        
        HttpRestResult<String> result = clientHttpProxy.executeSyncHttpRequest(request);
        
        assertNotNull(result);
        assertEquals(200, result.getCode());
        assertEquals("Success", result.getData());
        verify(clientHttpProxy).reLogin();
        verify(mockServerListManager, never()).genNextServer();
        
        verify(mockNacosRestTemplate, times(2)).get(anyString(), any(), any(), any(),
            eq(String.class));
    }
    
    @Test
    void testExecutePostBody() throws Exception {
        when(mockServerListManager.getCurrentServer()).thenReturn("http://127.0.0.1:8848");
        HttpRestResult<Object> mockSuccessResult = new HttpRestResult<>();
        mockSuccessResult.setCode(200);
        mockSuccessResult.setData("Success");
        when(mockNacosRestTemplate.postJson(anyString(), any(), any(), any(), eq(String.class)))
            .thenReturn(
                mockSuccessResult);
        HttpRequest request =
            new HttpRequest("POST", "/test", new HashMap<>(), new HashMap<>(), "{\"key\":\"test\"}",
                REQUEST_RESOURCE);
        HttpRestResult<String> result = clientHttpProxy.executeSyncHttpRequest(request);
        assertNotNull(result);
        assertEquals(200, result.getCode());
        assertEquals("Success", result.getData());
    }
    
    @Test
    void testExecutePostForm() throws Exception {
        when(mockServerListManager.getCurrentServer()).thenReturn("http://127.0.0.1:8848");
        HttpRestResult<Object> mockSuccessResult = new HttpRestResult<>();
        mockSuccessResult.setCode(200);
        mockSuccessResult.setData("Success");
        when(mockNacosRestTemplate.postForm(anyString(), any(HttpClientConfig.class), any(), any(),
            eq(String.class))).thenReturn(mockSuccessResult);
        HttpRequest request =
            new HttpRequest("POST", "/test", new HashMap<>(), new HashMap<>(), null,
                REQUEST_RESOURCE);
        HttpRestResult<String> result = clientHttpProxy.executeSyncHttpRequest(request);
        assertNotNull(result);
        assertEquals(200, result.getCode());
        assertEquals("Success", result.getData());
    }
    
    @Test
    void testExecutePut() throws Exception {
        when(mockServerListManager.getCurrentServer()).thenReturn("http://127.0.0.1:8848");
        HttpRestResult<Object> mockSuccessResult = new HttpRestResult<>();
        mockSuccessResult.setCode(200);
        mockSuccessResult.setData("Success");
        when(mockNacosRestTemplate.putForm(anyString(), any(HttpClientConfig.class), any(), any(),
            eq(String.class))).thenReturn(mockSuccessResult);
        HttpRequest request = new HttpRequest("PUT", "/test", new HashMap<>(), new HashMap<>(),
            null, REQUEST_RESOURCE);
        HttpRestResult<String> result = clientHttpProxy.executeSyncHttpRequest(request);
        assertNotNull(result);
        assertEquals(200, result.getCode());
        assertEquals("Success", result.getData());
    }
    
    @Test
    void testExecuteDelete() throws Exception {
        when(mockServerListManager.getCurrentServer()).thenReturn("http://127.0.0.1:8848");
        HttpRestResult<Object> mockSuccessResult = new HttpRestResult<>();
        mockSuccessResult.setCode(200);
        mockSuccessResult.setData("Success");
        when(mockNacosRestTemplate.delete(anyString(), any(HttpClientConfig.class), any(), any(),
            eq(String.class))).thenReturn(mockSuccessResult);
        HttpRequest request =
            new HttpRequest("DELETE", "/test", new HashMap<>(), new HashMap<>(), null,
                REQUEST_RESOURCE);
        HttpRestResult<String> result = clientHttpProxy.executeSyncHttpRequest(request);
        assertNotNull(result);
        assertEquals(200, result.getCode());
        assertEquals("Success", result.getData());
    }
    
    @Test
    void testOtherHttpMethod() throws Exception {
        when(mockServerListManager.getCurrentServer()).thenReturn("http://127.0.0.1:8848");
        HttpRequest request =
            new HttpRequest("PATCH", "/test", new HashMap<>(), new HashMap<>(), null,
                REQUEST_RESOURCE);
        assertThrows(NacosException.class, () -> clientHttpProxy.executeSyncHttpRequest(request));
        
    }
}
