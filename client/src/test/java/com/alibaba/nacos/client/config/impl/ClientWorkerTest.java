/*
 *   Copyright 1999-2018 Alibaba Group Holding Ltd.
 *
 *   Licensed under the Apache License, Version 2.0 (the "License");
 *   you may not use this file except in compliance with the License.
 *   You may obtain a copy of the License at
 *
 *        http://www.apache.org/licenses/LICENSE-2.0
 *
 *   Unless required by applicable law or agreed to in writing, software
 *   distributed under the License is distributed on an "AS IS" BASIS,
 *   WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *   See the License for the specific language governing permissions and
 *   limitations under the License.
 */

package com.alibaba.nacos.client.config.impl;

import com.alibaba.nacos.api.PropertyKeyConst;
import com.alibaba.nacos.api.config.ConfigType;
import com.alibaba.nacos.api.config.listener.AbstractListener;
import com.alibaba.nacos.api.config.listener.Listener;
import com.alibaba.nacos.api.config.remote.request.ClientConfigMetricRequest;
import com.alibaba.nacos.api.config.remote.request.ConfigBatchListenRequest;
import com.alibaba.nacos.api.config.remote.request.ConfigChangeNotifyRequest;
import com.alibaba.nacos.api.config.remote.request.ConfigPublishRequest;
import com.alibaba.nacos.api.config.remote.request.ConfigQueryRequest;
import com.alibaba.nacos.api.config.remote.request.ConfigRemoveRequest;
import com.alibaba.nacos.api.config.remote.response.ClientConfigMetricResponse;
import com.alibaba.nacos.api.config.remote.response.ConfigChangeBatchListenResponse;
import com.alibaba.nacos.api.config.remote.response.ConfigChangeNotifyResponse;
import com.alibaba.nacos.api.config.remote.response.ConfigPublishResponse;
import com.alibaba.nacos.api.config.remote.response.ConfigQueryResponse;
import com.alibaba.nacos.api.config.remote.response.ConfigRemoveResponse;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.client.config.common.GroupKey;
import com.alibaba.nacos.client.config.filter.impl.ConfigFilterChainManager;
import com.alibaba.nacos.client.config.filter.impl.ConfigResponse;
import com.alibaba.nacos.client.env.NacosClientProperties;
import com.alibaba.nacos.client.monitor.MetricsMonitor;
import com.alibaba.nacos.common.remote.ConnectionType;
import com.alibaba.nacos.common.remote.client.RpcClient;
import com.alibaba.nacos.common.remote.client.RpcClientFactory;
import com.alibaba.nacos.common.remote.client.grpc.GrpcClientConfig;
import com.alibaba.nacos.common.utils.JacksonUtils;
import com.alibaba.nacos.common.utils.MD5Utils;
import com.fasterxml.jackson.databind.JsonNode;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static com.alibaba.nacos.api.annotation.NacosProperties.NAMESPACE;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;

@ExtendWith(MockitoExtension.class)
class ClientWorkerTest {
    
    private static final String TEST_NAMESPACE = "TEST_NAMESPACE";
    
    MockedStatic<RpcClientFactory> rpcClientFactoryMockedStatic;
    
    MockedStatic<LocalConfigInfoProcessor> localConfigInfoProcessorMockedStatic;
    
    @Mock
    RpcClient rpcClient;
    
    private ClientWorker clientWorker;
    
    private ClientWorker clientWorkerSpy;
    
    @BeforeEach
    void before() throws Exception {
        rpcClientFactoryMockedStatic = Mockito.mockStatic(RpcClientFactory.class);
        
        rpcClientFactoryMockedStatic
            .when(() -> RpcClientFactory.createClient(anyString(), any(ConnectionType.class),
                any(GrpcClientConfig.class)))
            .thenReturn(rpcClient);
        rpcClientFactoryMockedStatic
            .when(() -> RpcClientFactory.createClient(anyString(), any(ConnectionType.class),
                any(GrpcClientConfig.class)))
            .thenReturn(rpcClient);
        localConfigInfoProcessorMockedStatic = Mockito.mockStatic(LocalConfigInfoProcessor.class);
        Properties properties = new Properties();
        properties.put(PropertyKeyConst.NAMESPACE, TEST_NAMESPACE);
        ConfigFilterChainManager filter = new ConfigFilterChainManager(properties);
        ConfigServerListManager serverListManager = mock(ConfigServerListManager.class);
        final NacosClientProperties nacosClientProperties =
            NacosClientProperties.PROTOTYPE.derive(properties);
        try {
            clientWorker = new ClientWorker(filter, serverListManager, nacosClientProperties);
        } catch (NacosException e) {
            throw new RuntimeException(e);
        }
        clientWorkerSpy = Mockito.spy(clientWorker);
    }
    
    @AfterEach
    void after() {
        rpcClientFactoryMockedStatic.close();
        localConfigInfoProcessorMockedStatic.close();
    }
    
    @Test
    void testConstruct() throws NacosException {
        Properties prop = new Properties();
        ConfigFilterChainManager filter = new ConfigFilterChainManager(new Properties());
        ConfigServerListManager agent = Mockito.mock(ConfigServerListManager.class);
        
        final NacosClientProperties nacosClientProperties =
            NacosClientProperties.PROTOTYPE.derive(prop);
        ClientWorker clientWorker = new ClientWorker(filter, agent, nacosClientProperties);
        assertNotNull(clientWorker);
    }
    
    @Test
    void testAddListenerWithoutTenant() throws NacosException {
        Properties prop = new Properties();
        ConfigFilterChainManager filter = new ConfigFilterChainManager(new Properties());
        ConfigServerListManager agent = Mockito.mock(ConfigServerListManager.class);
        
        final NacosClientProperties nacosClientProperties =
            NacosClientProperties.PROTOTYPE.derive(prop);
        ClientWorker clientWorker = new ClientWorker(filter, agent, nacosClientProperties);
        String dataId = "a";
        String group = "b";
        
        Listener listener = new AbstractListener() {
            
            @Override
            public void receiveConfigInfo(String configInfo) {
            }
        };
        
        clientWorker.addListeners(dataId, group, Collections.singletonList(listener));
        List<Listener> listeners = clientWorker.getCache(dataId, group).getListeners();
        assertEquals(1, listeners.size());
        assertEquals(listener, listeners.get(0));
        
        clientWorker.removeListener(dataId, group, listener);
        listeners = clientWorker.getCache(dataId, group).getListeners();
        assertEquals(0, listeners.size());
        
        CacheData cacheData = clientWorker.addCacheDataIfAbsent(dataId, group);
        assertEquals(cacheData, clientWorker.getCache(dataId, group));
    }
    
    @Test
    void testListenerWithTenant() throws NacosException {
        Properties prop = new Properties();
        ConfigFilterChainManager filter = new ConfigFilterChainManager(new Properties());
        ConfigServerListManager agent = Mockito.mock(ConfigServerListManager.class);
        
        final NacosClientProperties nacosClientProperties =
            NacosClientProperties.PROTOTYPE.derive(prop);
        ClientWorker clientWorker = new ClientWorker(filter, agent, nacosClientProperties);
        
        Listener listener = new AbstractListener() {
            
            @Override
            public void receiveConfigInfo(String configInfo) {
            }
        };
        
        String dataId = "a";
        String group = "b";
        
        clientWorker.addTenantListeners(dataId, group, Collections.singletonList(listener));
        List<Listener> listeners = clientWorker.getCache(dataId, group).getListeners();
        assertEquals(1, listeners.size());
        assertEquals(listener, listeners.get(0));
        
        clientWorker.removeTenantListener(dataId, group, listener);
        listeners = clientWorker.getCache(dataId, group).getListeners();
        assertEquals(0, listeners.size());
        
        String content = "d";
        clientWorker.addTenantListenersWithContent(dataId, group, content, null,
            Collections.singletonList(listener));
        listeners = clientWorker.getCache(dataId, group).getListeners();
        assertEquals(1, listeners.size());
        assertEquals(listener, listeners.get(0));
        
        clientWorker.removeTenantListener(dataId, group, listener);
        listeners = clientWorker.getCache(dataId, group).getListeners();
        assertEquals(0, listeners.size());
        
        String tenant = "c";
        CacheData cacheData = clientWorker.addCacheDataIfAbsent(dataId, group, tenant);
        assertEquals(cacheData, clientWorker.getCache(dataId, group, tenant));
        
        clientWorker.removeCache(dataId, group, tenant);
        assertNull(clientWorker.getCache(dataId, group, tenant));
        
    }
    
    @Test
    void testPublishConfigSuccess() throws NacosException {
        Properties prop = new Properties();
        ConfigFilterChainManager filter = new ConfigFilterChainManager(new Properties());
        ConfigServerListManager agent = Mockito.mock(ConfigServerListManager.class);
        
        final NacosClientProperties nacosClientProperties =
            NacosClientProperties.PROTOTYPE.derive(prop);
        ClientWorker clientWorker = new ClientWorker(filter, agent, nacosClientProperties);
        
        String dataId = "a";
        String group = "b";
        String tenant = "c";
        String content = "d";
        
        String appName = "app";
        String tag = "tag";
        
        String betaIps = "1.1.1.1";
        String casMd5 = "1111";
        
        String type = "properties";
        Mockito.when(rpcClient.request(any(ConfigPublishRequest.class)))
            .thenReturn(new ConfigPublishResponse());
        boolean b = clientWorker.publishConfig(dataId, group, tenant, appName, tag, betaIps,
            content, null, casMd5,
            type);
        assertTrue(b);
    }
    
    @Test
    void testPublishConfigFail() throws NacosException {
        Properties prop = new Properties();
        ConfigFilterChainManager filter = new ConfigFilterChainManager(new Properties());
        ConfigServerListManager agent = Mockito.mock(ConfigServerListManager.class);
        
        final NacosClientProperties nacosClientProperties =
            NacosClientProperties.PROTOTYPE.derive(prop);
        ClientWorker clientWorker = new ClientWorker(filter, agent, nacosClientProperties);
        
        String dataId = "a";
        String group = "b";
        String tenant = "c";
        String content = "d";
        
        String appName = "app";
        String tag = "tag";
        
        String betaIps = "1.1.1.1";
        String casMd5 = "1111";
        
        String type = "properties";
        Mockito.when(rpcClient.request(any(ConfigPublishRequest.class)))
            .thenReturn(ConfigPublishResponse.buildFailResponse(503, "over limit"));
        boolean b = clientWorker.publishConfig(dataId, group, tenant, appName, tag, betaIps,
            content, null, casMd5,
            type);
        assertFalse(b);
        
    }
    
    @Test
    void testPublishConfigException() throws NacosException {
        Properties prop = new Properties();
        ConfigFilterChainManager filter = new ConfigFilterChainManager(new Properties());
        ConfigServerListManager agent = Mockito.mock(ConfigServerListManager.class);
        
        final NacosClientProperties nacosClientProperties =
            NacosClientProperties.PROTOTYPE.derive(prop);
        ClientWorker clientWorker = new ClientWorker(filter, agent, nacosClientProperties);
        
        String dataId = "a";
        String group = "b";
        String tenant = "c";
        String content = "d";
        
        String appName = "app";
        String tag = "tag";
        
        String betaIps = "1.1.1.1";
        String casMd5 = "1111";
        
        String type = "properties";
        Mockito.when(rpcClient.request(any(ConfigPublishRequest.class)))
            .thenThrow(new NacosException());
        boolean b = clientWorker.publishConfig(dataId, group, tenant, appName, tag, betaIps,
            content, null, casMd5,
            type);
        assertFalse(b);
        
    }
    
    @Test
    void testPublishConfigWithResponsePreservesErrorCodeFromRpcException() throws NacosException {
        // Test the real ConfigRpcTransportClient.publishConfigWithResponse() layer:
        // when requestProxy/RPC throws NacosException carrying an error code (e.g., NO_RIGHT,
        // CAS conflict), the returned ConfigPublishResponse must preserve that error code
        // instead of collapsing to -1. This tests the actual RPC-to-result mapping, not a
        // mocked ClientWorker.publishConfigWithResponse().
        Properties prop = new Properties();
        ConfigFilterChainManager filter = new ConfigFilterChainManager(new Properties());
        ConfigServerListManager agent = Mockito.mock(ConfigServerListManager.class);
        
        final NacosClientProperties nacosClientProperties =
            NacosClientProperties.PROTOTYPE.derive(prop);
        ClientWorker clientWorker = new ClientWorker(filter, agent, nacosClientProperties);
        
        String dataId = "a";
        String group = "b";
        String tenant = "c";
        String content = "d";
        String appName = "app";
        String tag = "tag";
        String betaIps = "1.1.1.1";
        String casMd5 = "1111";
        String type = "properties";
        
        // RPC layer throws NacosException with NO_RIGHT error code (simulating server rejection)
        Mockito.when(rpcClient.request(any(ConfigPublishRequest.class)))
            .thenThrow(new NacosException(NacosException.NO_RIGHT, "no right for publish"));
        
        ConfigPublishResponse response = clientWorker.publishConfigWithResponse(dataId, group,
            tenant, appName, tag, betaIps, content, null, casMd5, type);
        
        // Error code and message must be preserved from the NacosException
        assertFalse(response.isSuccess());
        assertEquals(NacosException.NO_RIGHT, response.getErrorCode());
        assertEquals("no right for publish", response.getMessage());
    }
    
    @Test
    void testPublishConfigWithResponsePreservesCasConflictErrorCode() throws NacosException {
        // Verify CAS conflict error code (409) is preserved through the RPC layer
        Properties prop = new Properties();
        ConfigFilterChainManager filter = new ConfigFilterChainManager(new Properties());
        ConfigServerListManager agent = Mockito.mock(ConfigServerListManager.class);
        
        final NacosClientProperties nacosClientProperties =
            NacosClientProperties.PROTOTYPE.derive(prop);
        ClientWorker clientWorker = new ClientWorker(filter, agent, nacosClientProperties);
        
        Mockito.when(rpcClient.request(any(ConfigPublishRequest.class)))
            .thenThrow(new NacosException(409, "cas md5 conflict"));
        
        ConfigPublishResponse response = clientWorker.publishConfigWithResponse("a", "b", "c",
            "app", "tag", "1.1.1.1", "content", null, "old-md5", "properties");
        
        assertFalse(response.isSuccess());
        assertEquals(409, response.getErrorCode());
        assertEquals("cas md5 conflict", response.getMessage());
    }
    
    @Test
    void testAddTenantListenersWithContentUsesAtomicUpdate() throws Exception {
        // Test the real ClientWorker.addTenantListenersWithContent() production path on an
        // existing cache. Verify that the method uses atomic setConfigContentAndKey() (which
        // sets verifiedPair=true) rather than two separate setters. This test would fail if
        // the production path reverted to separate setEncryptedDataKey() + setContent() calls.
        Properties prop = new Properties();
        ConfigFilterChainManager filter = new ConfigFilterChainManager(new Properties());
        ConfigServerListManager agent = Mockito.mock(ConfigServerListManager.class);
        
        final NacosClientProperties nacosClientProperties =
            NacosClientProperties.PROTOTYPE.derive(prop);
        ClientWorker clientWorker = new ClientWorker(filter, agent, nacosClientProperties);
        
        String dataId = "test-data";
        String group = "test-group";
        String content = "listener-content-v1";
        String encryptedDataKey = "listener-key-v1";
        
        // First register the cache (existing cache scenario)
        CacheData cacheData = clientWorker.addCacheDataIfAbsent(dataId, group);
        assertNotNull(cacheData);
        
        // Pre-populate with an initial verified pair
        cacheData.setConfigContentAndKey("initial-content", "initial-key");
        
        // Call the real production method with an empty listener list
        clientWorker.addTenantListenersWithContent(dataId, group, content, encryptedDataKey,
            new ArrayList<>());
        
        // Verify the cache data was updated atomically
        CacheData updatedCache = clientWorker.getCache(dataId, group);
        assertNotNull(updatedCache);
        assertEquals(content, updatedCache.getContent());
        assertEquals(encryptedDataKey, updatedCache.getEncryptedDataKey());
        
        // Verify verifiedPair is true (proves setConfigContentAndKey was used, not separate setters)
        Field verifiedPairField = CacheData.class.getDeclaredField("verifiedPair");
        verifiedPairField.setAccessible(true);
        boolean verifiedPair = (boolean) verifiedPairField.get(updatedCache);
        assertTrue(verifiedPair,
            "addTenantListenersWithContent must use atomic setConfigContentAndKey (verifiedPair=true)");
        
        // Verify getConsistentSnapshot returns the consistent pair
        CacheData.ConfigSnapshot snapshot = updatedCache.getConsistentSnapshot();
        assertNotNull(snapshot);
        assertEquals(content, snapshot.getContent());
        assertEquals(encryptedDataKey, snapshot.getEncryptedDataKey());
    }
    
    @Test
    void testAddTenantListenersWithContentAtomicUnderLatchInterleaving() throws Exception {
        // Deterministic regression test through the real ClientWorker.addTenantListenersWithContent()
        // production path. Verifies that the worker uses atomic setConfigContentAndKey() and
        // NEVER calls individual setEncryptedDataKey() or setContent() for this update path.
        // This test FAILS if production regresses to the old two-setter implementation.
        // A latch is also used to cover the concurrency contract: if separate setters were used,
        // a concurrent reader between them must never see a mismatched content/key pair.
        Properties prop = new Properties();
        ConfigFilterChainManager filter = new ConfigFilterChainManager(new Properties());
        ConfigServerListManager agent = Mockito.mock(ConfigServerListManager.class);
        Mockito.lenient().when(agent.getTenant()).thenReturn("");
        Mockito.lenient().when(agent.getName()).thenReturn("test-agent");
        
        final NacosClientProperties nacosClientProperties =
            NacosClientProperties.PROTOTYPE.derive(prop);
        ClientWorker clientWorker = new ClientWorker(filter, agent, nacosClientProperties);
        
        String dataId = "test-data-latch";
        String group = "test-group";
        String tenant = "";
        String oldContent = "old-content-v1";
        String oldKey = "old-key-v1";
        String newContent = "new-content-v2";
        String newKey = "new-key-v2";
        
        // Create and pre-populate the cache with an initial verified pair (before spy creation)
        CacheData cacheData = clientWorker.addCacheDataIfAbsent(dataId, group, tenant);
        cacheData.setConfigContentAndKey(oldContent, oldKey);
        
        // Create a spy that inserts a latch after setEncryptedDataKey() to force interleaving.
        // If production uses atomic setConfigContentAndKey(), this method is never called.
        CacheData spyCache = Mockito.spy(cacheData);
        CountDownLatch writerMidLatch = new CountDownLatch(1);
        CountDownLatch readerDoneLatch = new CountDownLatch(1);
        AtomicReference<CacheData.ConfigSnapshot> capturedSnapshot = new AtomicReference<>();
        
        // Use lenient stubbing because atomic setConfigContentAndKey() never calls
        // setEncryptedDataKey(); the stub only triggers if production regresses to separate setters.
        Mockito.lenient().doAnswer(invocation -> {
            // Call the real method first (sets encryptedDataKey and verifiedPair=false)
            Object result = invocation.callRealMethod();
            // Signal that we're between the two setters
            writerMidLatch.countDown();
            // Wait for reader to finish capturing
            readerDoneLatch.await(5, TimeUnit.SECONDS);
            return result;
        }).when(spyCache).setEncryptedDataKey(anyString());
        
        // Replace the cache in cacheMap with the spy via reflection
        Field cacheMapField = ClientWorker.class.getDeclaredField("cacheMap");
        cacheMapField.setAccessible(true);
        AtomicReference<Map<String, CacheData>> cacheMapRef =
            (AtomicReference<Map<String, CacheData>>) cacheMapField.get(clientWorker);
        Map<String, CacheData> newMap = new HashMap<>(cacheMapRef.get());
        newMap.put(GroupKey.getKeyTenant(dataId, group, tenant), spyCache);
        cacheMapRef.set(newMap);
        
        // Start writer thread calling the real production method
        Thread writerThread = new Thread(() -> {
            try {
                clientWorker.addTenantListenersWithContent(dataId, group, newContent, newKey,
                    new ArrayList<>());
            } catch (NacosException e) {
                throw new RuntimeException(e);
            }
        });
        writerThread.start();
        
        // Wait for writer to reach mid-point (between setters), or timeout if atomic path
        boolean interleavingOccurred = writerMidLatch.await(2, TimeUnit.SECONDS);
        
        if (interleavingOccurred) {
            // Writer is between two setters - capture snapshot now (configLock is released
            // between individual setters, so getConsistentSnapshot() can proceed)
            capturedSnapshot.set(spyCache.getConsistentSnapshot());
            // Allow writer to continue
            readerDoneLatch.countDown();
        } else {
            // Atomic path - setConfigContentAndKey() never calls setEncryptedDataKey(),
            // so writer already completed. Release latch to unblock (no-op if already done).
            readerDoneLatch.countDown();
        }
        
        writerThread.join(5000);
        
        // Verify final state is correct
        CacheData finalCache = clientWorker.getCache(dataId, group, tenant);
        assertEquals(newContent, finalCache.getContent());
        assertEquals(newKey, finalCache.getEncryptedDataKey());
        
        // === CORE ASSERTION: verify the worker used the atomic update API ===
        // This is what makes the test fail against the two-setter regression.
        // Use qualified Mockito.verify() to avoid static import loss in merge refs.
        Mockito.verify(spyCache, times(1)).setConfigContentAndKey(newContent, newKey);
        Mockito.verify(spyCache, never()).setEncryptedDataKey(anyString());
        Mockito.verify(spyCache, never()).setContent(anyString());
        
        // Concurrency contract: if interleaving occurred (separate setters), the captured
        // snapshot must be null (verifiedPair invalidated) or a complete consistent pair.
        if (interleavingOccurred && capturedSnapshot.get() != null) {
            CacheData.ConfigSnapshot snap = capturedSnapshot.get();
            boolean isOldPair = oldContent.equals(snap.getContent())
                && oldKey.equals(snap.getEncryptedDataKey());
            boolean isNewPair = newContent.equals(snap.getContent())
                && newKey.equals(snap.getEncryptedDataKey());
            assertTrue(isOldPair || isNewPair,
                "Captured snapshot between setters must be a consistent pair (old or new), "
                    + "not mismatched: content=" + snap.getContent()
                    + ", key=" + snap.getEncryptedDataKey());
        }
    }
    
    @Test
    void testRemoveConfig() throws NacosException {
        
        Properties prop = new Properties();
        ConfigFilterChainManager filter = new ConfigFilterChainManager(new Properties());
        ConfigServerListManager agent = Mockito.mock(ConfigServerListManager.class);
        
        final NacosClientProperties nacosClientProperties =
            NacosClientProperties.PROTOTYPE.derive(prop);
        ClientWorker clientWorker = new ClientWorker(filter, agent, nacosClientProperties);
        
        String dataId = "a";
        String group = "b";
        String tenant = "c";
        
        String tag = "tag";
        try {
            Mockito.when(rpcClient.request(any(ConfigRemoveRequest.class)))
                .thenThrow(new NacosException(503, "overlimit"));
            
            clientWorker.removeConfig(dataId, group, tenant, tag);
            fail();
        } catch (NacosException e) {
            assertEquals("overlimit", e.getErrMsg());
            assertEquals(503, e.getErrCode());
            
        }
    }
    
    @Test
    void testGeConfigConfigSuccess() throws NacosException {
        
        Properties prop = new Properties();
        ConfigServerListManager agent = Mockito.mock(ConfigServerListManager.class);
        final NacosClientProperties nacosClientProperties =
            NacosClientProperties.PROTOTYPE.derive(prop);
        ClientWorker clientWorker = new ClientWorker(null, agent, nacosClientProperties);
        
        String dataId = "a";
        String group = "b";
        String tenant = "c";
        String content = "content" + System.currentTimeMillis();
        
        Mockito.when(rpcClient.request(any(ConfigQueryRequest.class), anyLong()))
            .thenReturn(ConfigQueryResponse.buildSuccessResponse(content));
        
        ConfigResponse configResponse =
            clientWorker.getServerConfig(dataId, group, tenant, 100, true);
        assertEquals(content, configResponse.getContent());
        localConfigInfoProcessorMockedStatic.verify(
            () -> LocalConfigInfoProcessor.saveSnapshot(eq(clientWorker.getAgentName()),
                eq(dataId), eq(group),
                eq(tenant), eq(content)),
            times(1));
    }
    
    @Test
    void testHandleConfigChangeReqeust() throws Exception {
        
        Properties prop = new Properties();
        String tenant = "c";
        
        prop.put(NAMESPACE, tenant);
        ConfigServerListManager agent = Mockito.mock(ConfigServerListManager.class);
        final NacosClientProperties nacosClientProperties =
            NacosClientProperties.PROTOTYPE.derive(prop);
        ClientWorker clientWorker = new ClientWorker(null, agent, nacosClientProperties);
        
        AtomicReference<Map<String, CacheData>> cacheMapMocked =
            Mockito.mock(AtomicReference.class);
        Field cacheMap = ClientWorker.class.getDeclaredField("cacheMap");
        cacheMap.setAccessible(true);
        cacheMap.set(clientWorker, cacheMapMocked);
        Map<String, CacheData> cacheDataMapMocked = Mockito.mock(Map.class);
        Mockito.when(cacheMapMocked.get()).thenReturn(cacheDataMapMocked);
        CacheData cacheDataMocked = Mockito.mock(CacheData.class);
        AtomicBoolean atomicBoolean = Mockito.mock(AtomicBoolean.class);
        Mockito.when(cacheDataMocked.getReceiveNotifyChanged()).thenReturn(atomicBoolean);
        String dataId = "a";
        String group = "b";
        Mockito.when(cacheDataMapMocked.get(GroupKey.getKeyTenant(dataId, group, tenant)))
            .thenReturn(cacheDataMocked);
        ConfigChangeNotifyRequest configChangeNotifyRequest =
            ConfigChangeNotifyRequest.build(dataId, group, tenant);
        ((ClientWorker.ConfigRpcTransportClient) clientWorker.getAgent())
            .handleConfigChangeNotifyRequest(
                configChangeNotifyRequest, "testname");
        Mockito.verify(cacheDataMocked, times(1)).setConsistentWithServer(false);
        Mockito.verify(atomicBoolean, times(1)).set(true);
    }
    
    @Test
    void testHandleConfigChangeRequestWithoutMatchingCache() {
        ClientWorker.ConfigRpcTransportClient transportClient =
            Mockito.spy((ClientWorker.ConfigRpcTransportClient) clientWorker.getAgent());
        ConfigChangeNotifyRequest request =
            ConfigChangeNotifyRequest.build("missingDataId", "testGroup", TEST_NAMESPACE);
        
        ConfigChangeNotifyResponse response =
            transportClient.handleConfigChangeNotifyRequest(request, "testname");
        
        assertNotNull(response);
        assertTrue(response.isSuccess());
        Mockito.verify(transportClient, never()).notifyListenConfig();
    }
    
    @Test
    void testHandleClientMetricsReqeust() throws Exception {
        
        Properties prop = new Properties();
        String tenant = "c";
        
        prop.put(NAMESPACE, tenant);
        ConfigServerListManager agent = Mockito.mock(ConfigServerListManager.class);
        final NacosClientProperties nacosClientProperties =
            NacosClientProperties.PROTOTYPE.derive(prop);
        ClientWorker clientWorker = new ClientWorker(null, agent, nacosClientProperties);
        
        AtomicReference<Map<String, CacheData>> cacheMapMocked =
            Mockito.mock(AtomicReference.class);
        Field cacheMap = ClientWorker.class.getDeclaredField("cacheMap");
        cacheMap.setAccessible(true);
        cacheMap.set(clientWorker, cacheMapMocked);
        Map<String, CacheData> cacheDataMapMocked = Mockito.mock(Map.class);
        Mockito.when(cacheMapMocked.get()).thenReturn(cacheDataMapMocked);
        CacheData cacheDataMocked = Mockito.mock(CacheData.class);
        String content = "content1324567";
        String md5 = MD5Utils.md5Hex(content, "UTF-8");
        Mockito.when(cacheDataMocked.getContent()).thenReturn(content);
        Mockito.when(cacheDataMocked.getMd5()).thenReturn(md5);
        Field uuid1 = ClientWorker.class.getDeclaredField("uuid");
        uuid1.setAccessible(true);
        String uuid = (String) uuid1.get(clientWorker);
        String dataId = "a23456789";
        String group = "b";
        Mockito.when(cacheDataMapMocked.get(GroupKey.getKeyTenant(dataId, group, tenant)))
            .thenReturn(cacheDataMocked);
        ClientConfigMetricRequest configMetricsRequest = new ClientConfigMetricRequest();
        
        configMetricsRequest.setMetricsKeys(Arrays.asList(
            ClientConfigMetricRequest.MetricsKey.build(
                ClientConfigMetricRequest.MetricsKey.CACHE_DATA,
                GroupKey.getKeyTenant(dataId, group, tenant)),
            ClientConfigMetricRequest.MetricsKey.build(
                ClientConfigMetricRequest.MetricsKey.SNAPSHOT_DATA,
                GroupKey.getKeyTenant(dataId, group, tenant))));
        
        ClientConfigMetricResponse metricResponse =
            ((ClientWorker.ConfigRpcTransportClient) clientWorker.getAgent())
                .handleClientMetricsRequest(
                    configMetricsRequest);
        JsonNode jsonNode = JacksonUtils.toObj(metricResponse.getMetrics().get(uuid).toString());
        String metricValues = jsonNode.get("metricValues")
            .get(ClientConfigMetricRequest.MetricsKey
                .build(ClientConfigMetricRequest.MetricsKey.CACHE_DATA,
                    GroupKey.getKeyTenant(dataId, group, tenant))
                .toString())
            .textValue();
        
        int colonIndex = metricValues.lastIndexOf(":");
        assertEquals(content, metricValues.substring(0, colonIndex));
        assertEquals(md5, metricValues.substring(colonIndex + 1, metricValues.length()));
        
    }
    
    @Test
    void testGeConfigConfigNotFound() throws NacosException {
        
        Properties prop = new Properties();
        ConfigServerListManager agent = Mockito.mock(ConfigServerListManager.class);
        final NacosClientProperties nacosClientProperties =
            NacosClientProperties.PROTOTYPE.derive(prop);
        ClientWorker clientWorker = new ClientWorker(null, agent, nacosClientProperties);
        
        String dataId = "a";
        String group = "b";
        String tenant = "c";
        ConfigQueryResponse configQueryResponse = new ConfigQueryResponse();
        configQueryResponse.setErrorInfo(ConfigQueryResponse.CONFIG_NOT_FOUND, "config not found");
        Mockito.when(rpcClient.request(any(ConfigQueryRequest.class), anyLong()))
            .thenReturn(configQueryResponse);
        
        ConfigResponse configResponse =
            clientWorker.getServerConfig(dataId, group, tenant, 100, true);
        assertNull(configResponse.getContent());
        localConfigInfoProcessorMockedStatic.verify(
            () -> LocalConfigInfoProcessor.saveSnapshot(eq(clientWorker.getAgentName()),
                eq(dataId), eq(group),
                eq(tenant), eq(null)),
            times(1));
        
    }
    
    @Test
    void testGeConfigConfigConflict() throws NacosException {
        
        Properties prop = new Properties();
        ConfigServerListManager agent = Mockito.mock(ConfigServerListManager.class);
        final NacosClientProperties nacosClientProperties =
            NacosClientProperties.PROTOTYPE.derive(prop);
        ClientWorker clientWorker = new ClientWorker(null, agent, nacosClientProperties);
        
        String dataId = "a";
        String group = "b";
        String tenant = "c";
        ConfigQueryResponse configQueryResponse = new ConfigQueryResponse();
        configQueryResponse.setErrorInfo(ConfigQueryResponse.CONFIG_QUERY_CONFLICT,
            "config is being modified");
        Mockito.when(rpcClient.request(any(ConfigQueryRequest.class), anyLong()))
            .thenReturn(configQueryResponse);
        
        try {
            clientWorker.getServerConfig(dataId, group, tenant, 100, true);
            fail();
        } catch (NacosException e) {
            assertEquals(NacosException.CONFLICT, e.getErrCode());
        }
    }
    
    @Test
    void testShutdown() throws NacosException, NoSuchFieldException, IllegalAccessException {
        Properties prop = new Properties();
        ConfigFilterChainManager filter = new ConfigFilterChainManager(new Properties());
        ConfigServerListManager agent = Mockito.mock(ConfigServerListManager.class);
        
        final NacosClientProperties nacosClientProperties =
            NacosClientProperties.PROTOTYPE.derive(prop);
        ClientWorker clientWorker = new ClientWorker(filter, agent, nacosClientProperties);
        clientWorker.shutdown();
        Field agent1 = ClientWorker.class.getDeclaredField("agent");
        agent1.setAccessible(true);
        ConfigTransportClient o = (ConfigTransportClient) agent1.get(clientWorker);
        assertTrue(o.getExecutor().isShutdown());
        agent1.setAccessible(false);
        
        assertNull(clientWorker.getAgentName());
    }
    
    @Test
    void testExecuteConfigListen() throws Exception {
        Properties prop = new Properties();
        ConfigFilterChainManager filter = new ConfigFilterChainManager(new Properties());
        ConfigServerListManager agent = Mockito.mock(ConfigServerListManager.class);
        Mockito.when(agent.getName()).thenReturn("mocktest");
        final NacosClientProperties nacosClientProperties =
            NacosClientProperties.PROTOTYPE.derive(prop);
        ClientWorker clientWorker = new ClientWorker(filter, agent, nacosClientProperties);
        clientWorker.shutdown();
        
        List<CacheData> cacheDatas = new ArrayList<>();
        String group = "group123";
        String tenant = "tenant122324";
        //mock discards cache
        String dataIdDiscard = "dataIdDiscard" + System.currentTimeMillis();
        
        CacheData cacheDataDiscard =
            discardCache(filter, agent.getName(), dataIdDiscard, group, tenant);
        cacheDatas.add(cacheDataDiscard);
        //mock use local cache
        String dataIdUseLocalCache = "dataIdUseLocalCache" + System.currentTimeMillis();
        CacheData cacheUseLocalCache =
            useLocalCache(filter, agent.getName(), dataIdUseLocalCache, group, tenant,
                "content" + System.currentTimeMillis());
        assertFalse(cacheUseLocalCache.isUseLocalConfigInfo());
        
        cacheDatas.add(cacheUseLocalCache);
        
        //mock normal cache
        String dataIdNormal = "dataIdNormal" + System.currentTimeMillis();
        CacheData cacheNormal =
            normalNotConsistentCache(filter, agent.getName(), dataIdNormal, group, tenant);
        AtomicReference<String> normalContent = new AtomicReference<>();
        cacheNormal.addListener(new Listener() {
            
            @Override
            public Executor getExecutor() {
                return null;
            }
            
            @Override
            public void receiveConfigInfo(String configInfo) {
                System.out.println(configInfo);
                normalContent.set(configInfo);
            }
        });
        cacheDatas.add(cacheNormal);
        cacheNormal.setInitializing(false);
        Map<String, CacheData> cacheDataMapMocked = Mockito.mock(Map.class);
        Mockito.when(cacheDataMapMocked.get(GroupKey.getKeyTenant(dataIdNormal, group, tenant)))
            .thenReturn(cacheNormal);
        
        Mockito.when(cacheDataMapMocked.values()).thenReturn(cacheDatas);
        AtomicReference<Map<String, CacheData>> cacheMapMocked =
            Mockito.mock(AtomicReference.class);
        Mockito.when(cacheMapMocked.get()).thenReturn(cacheDataMapMocked);
        Field cacheMap = ClientWorker.class.getDeclaredField("cacheMap");
        cacheMap.setAccessible(true);
        cacheMap.set(clientWorker, cacheMapMocked);
        
        //mock request
        ConfigChangeBatchListenResponse.ConfigContext configContext =
            new ConfigChangeBatchListenResponse.ConfigContext();
        configContext.setDataId(dataIdNormal);
        configContext.setGroup(group);
        configContext.setTenant(tenant);
        ConfigChangeBatchListenResponse response = new ConfigChangeBatchListenResponse();
        response.setChangedConfigs(Collections.singletonList(configContext));
        
        RpcClient rpcClientInner = Mockito.mock(RpcClient.class);
        Mockito.when(rpcClientInner.isWaitInitiated()).thenReturn(true, false);
        rpcClientFactoryMockedStatic
            .when(() -> RpcClientFactory.createClient(anyString(), any(ConnectionType.class),
                any(GrpcClientConfig.class)))
            .thenReturn(rpcClientInner);
        // mock listen and remove listen request
        Mockito.when(rpcClientInner.request(any(ConfigBatchListenRequest.class)))
            .thenReturn(response, response);
        // mock query changed config
        ConfigQueryResponse configQueryResponse = new ConfigQueryResponse();
        configQueryResponse.setContent("content" + System.currentTimeMillis());
        configQueryResponse.setContentType(ConfigType.JSON.getType());
        Mockito.when(rpcClientInner.request(any(ConfigQueryRequest.class)))
            .thenReturn(configQueryResponse);
        (clientWorker.getAgent()).executeConfigListen();
        //assert
        //use local cache.
        assertTrue(cacheUseLocalCache.isUseLocalConfigInfo());
        //discard cache to be deleted.
        assertFalse(cacheMapMocked.get()
            .containsKey(GroupKey.getKeyTenant(dataIdDiscard, group, tenant)));
        //normal cache listener be notified.
        assertEquals(configQueryResponse.getContent(), normalContent.get());
        
    }
    
    @Test
    void testNotifiesListenerOfFailoverUpdateWhileServerSyncIsPending() throws NacosException {
        clientWorker.shutdown();
        String dataId = "failover-update";
        String group = "failover-group";
        CacheData cache = clientWorker.addCacheDataIfAbsent(dataId, group);
        String envName = cache.envName;
        String tenant = cache.getTenant();
        File failoverFile = mock(File.class);
        Mockito.when(failoverFile.exists()).thenReturn(true);
        Mockito.when(failoverFile.lastModified()).thenReturn(1L);
        localConfigInfoProcessorMockedStatic.when(
            () -> LocalConfigInfoProcessor.getFailoverFile(envName, dataId, group, tenant))
            .thenReturn(failoverFile);
        localConfigInfoProcessorMockedStatic.when(
            () -> LocalConfigInfoProcessor.getFailover(envName, dataId, group, tenant))
            .thenReturn("A", "B");
        
        List<String> received = new ArrayList<>();
        cache.addListener(new AbstractListener() {
            
            @Override
            public void receiveConfigInfo(String configInfo) {
                received.add(configInfo);
            }
        });
        cache.setConsistentWithServer(true);
        clientWorker.getAgent().executeConfigListen();
        assertEquals(Collections.singletonList("A"), received);
        
        cache.setConsistentWithServer(false);
        Mockito.when(failoverFile.lastModified()).thenReturn(2L);
        clientWorker.getAgent().executeConfigListen();
        
        assertEquals("B", cache.getContent());
        assertEquals(Arrays.asList("A", "B"), received);
        
        clientWorker.getAgent().executeConfigListen();
        assertEquals(Arrays.asList("A", "B"), received);
    }
    
    @Test
    void testResyncsListenerWhenFailoverFileIsRemoved() throws NacosException {
        clientWorker.shutdown();
        String dataId = "failover-removal";
        String group = "failover-group";
        String serverContent = "feature.mode=server";
        String failoverContent = "feature.mode=failover";
        CacheData cache = clientWorker.addCacheDataIfAbsent(dataId, group);
        String tenant = cache.getTenant();
        cache.setContent(serverContent);
        cache.setInitializing(false);
        cache.setConsistentWithServer(true);
        
        File failoverFile = mock(File.class);
        Mockito.when(failoverFile.exists()).thenReturn(true);
        localConfigInfoProcessorMockedStatic.when(
            () -> LocalConfigInfoProcessor.getFailoverFile(cache.envName, dataId, group, tenant))
            .thenReturn(failoverFile);
        localConfigInfoProcessorMockedStatic.when(
            () -> LocalConfigInfoProcessor.getFailover(cache.envName, dataId, group, tenant))
            .thenReturn(failoverContent);
        List<String> received = new ArrayList<>();
        cache.addListener(new AbstractListener() {
            
            @Override
            public void receiveConfigInfo(String configInfo) {
                received.add(configInfo);
            }
        });
        
        ClientWorker.ConfigRpcTransportClient agent =
            (ClientWorker.ConfigRpcTransportClient) clientWorker.getAgent();
        agent.executeConfigListen();
        assertEquals(Collections.singletonList(failoverContent), received);
        assertTrue(cache.isConsistentWithServer());
        Mockito.verify(rpcClient, never()).request(any(ConfigBatchListenRequest.class));
        
        ConfigChangeBatchListenResponse.ConfigContext changed =
            new ConfigChangeBatchListenResponse.ConfigContext();
        changed.setDataId(dataId);
        changed.setGroup(group);
        changed.setTenant(tenant);
        ConfigChangeBatchListenResponse listenResponse = new ConfigChangeBatchListenResponse();
        listenResponse.setChangedConfigs(Collections.singletonList(changed));
        ConfigQueryResponse queryResponse = new ConfigQueryResponse();
        queryResponse.setContent(serverContent);
        Mockito.when(rpcClient.request(any(ConfigBatchListenRequest.class)))
            .thenReturn(listenResponse, new ConfigChangeBatchListenResponse());
        Mockito.when(rpcClient.request(any(ConfigQueryRequest.class))).thenReturn(queryResponse);
        ExecutorService listenExecutor = mock(ExecutorService.class);
        Mockito.when(listenExecutor.submit(any(Runnable.class))).thenAnswer(invocation -> {
            invocation.getArgument(0, Runnable.class).run();
            return CompletableFuture.completedFuture(null);
        });
        agent.multiTaskExecutor.put(String.valueOf(cache.getTaskId()), listenExecutor);
        
        Mockito.when(failoverFile.exists()).thenReturn(false);
        agent.executeConfigListen();
        
        assertFalse(cache.isUseLocalConfigInfo());
        assertEquals(serverContent, cache.getContent());
        assertEquals(Arrays.asList(failoverContent, serverContent), received);
        
        agent.executeConfigListen();
        assertTrue(cache.isConsistentWithServer());
        assertEquals(Arrays.asList(failoverContent, serverContent), received);
    }
    
    /**
     * Regression test for NPE in ConfigRpcTransportClient.checkListenCache.
     *
     * <p>Reproduces the same bug class fixed by PR #9461 (issue: NullPointer judgement order):
     * if server returns a {@code changeKey} in {@link ConfigChangeBatchListenResponse} that no
     * longer exists in the local {@code cacheMap} (e.g. user has just called {@code removeListener}
     * concurrently), the call site previously did
     * {@code cacheMap.get().get(changeKey).isInitializing()} without null-check.
     *
     * <p>The NPE is swallowed by the surrounding {@code catch (Throwable)} so we cannot
     * detect it via {@code assertDoesNotThrow}. Instead we observe an indirect post-condition:
     * the buggy code aborts the {@code listenCaches} loop (which clears
     * {@code cacheData.isInitializing()}), whereas the fixed code skips the ghost key and
     * still executes that loop. So an unchanged {@code isInitializing()=true} after
     * {@code executeConfigListen} reveals the swallowed NPE.
     *
     * <p>Both former call sites at the buggy lines 1125 and 1136 share the same helper
     * {@code refreshContentAndCheck(RpcClient, String, boolean)}, so making either one safe
     * makes the other safe by construction; this test exercises the line-1125 path
     * (changedConfigs branch) and asserts the helper-level safety.
     */
    @Test
    void testCheckListenCacheSkipsRemovedKey() throws Exception {
        Properties prop = new Properties();
        ConfigFilterChainManager filter = new ConfigFilterChainManager(new Properties());
        ConfigServerListManager agent = Mockito.mock(ConfigServerListManager.class);
        Mockito.when(agent.getName()).thenReturn("mocktest");
        final NacosClientProperties nacosClientProperties =
            NacosClientProperties.PROTOTYPE.derive(prop);
        ClientWorker clientWorker = new ClientWorker(filter, agent, nacosClientProperties);
        clientWorker.shutdown();
        
        String group = "group-regression";
        String tenant = "tenant-regression";
        
        // local cache contains key K_LOCAL
        String dataIdLocal = "dataIdLocal" + System.currentTimeMillis();
        CacheData localCache =
            normalNotConsistentCache(filter, agent.getName(), dataIdLocal, group, tenant);
        List<CacheData> cacheDatas = new ArrayList<>();
        cacheDatas.add(localCache);
        
        // cacheMap.values() must return the local cache so executeConfigListen builds a non-empty
        // listenCachesMap. Production code under test only ever queries cacheMap.get(ghostKey),
        // which returns null by default (Mockito mock) — exactly modeling the concurrent
        // removeListener race we want to exercise.
        Map<String, CacheData> cacheDataMapMocked = Mockito.mock(Map.class);
        Mockito.when(cacheDataMapMocked.values()).thenReturn(cacheDatas);
        AtomicReference<Map<String, CacheData>> cacheMapMocked =
            Mockito.mock(AtomicReference.class);
        Mockito.when(cacheMapMocked.get()).thenReturn(cacheDataMapMocked);
        Field cacheMap = ClientWorker.class.getDeclaredField("cacheMap");
        cacheMap.setAccessible(true);
        cacheMap.set(clientWorker, cacheMapMocked);
        
        // server response carries a "ghost" changeKey that is NOT in cacheMap (concurrent remove)
        String dataIdGhost = "dataIdGhost" + System.currentTimeMillis();
        ConfigChangeBatchListenResponse.ConfigContext ghostContext =
            new ConfigChangeBatchListenResponse.ConfigContext();
        ghostContext.setDataId(dataIdGhost);
        ghostContext.setGroup(group);
        ghostContext.setTenant(tenant);
        ConfigChangeBatchListenResponse response = new ConfigChangeBatchListenResponse();
        response.setChangedConfigs(Collections.singletonList(ghostContext));
        
        RpcClient rpcClientInner = Mockito.mock(RpcClient.class);
        Mockito.when(rpcClientInner.isWaitInitiated()).thenReturn(true, false);
        rpcClientFactoryMockedStatic
            .when(() -> RpcClientFactory.createClient(anyString(), any(ConnectionType.class),
                any(GrpcClientConfig.class)))
            .thenReturn(rpcClientInner);
        Mockito.when(rpcClientInner.request(any(ConfigBatchListenRequest.class)))
            .thenReturn(response, response);
        
        // sanity check: localCache starts as initializing.
        assertTrue(localCache.isInitializing(),
            "precondition: CacheData should start with isInitializing=true");
        
        (clientWorker.getAgent()).executeConfigListen();
        
        // After executeConfigListen finishes:
        //   buggy 3.1.1 code: NPE is thrown at lines 1125 / 1136 because cacheMap.get().get(ghostKey)
        //               returns null; the surrounding catch (Throwable) swallows it but aborts the
        //               listenCaches loop, so cacheData.setInitializing(false) is never called and
        //               localCache.isInitializing() is still true.
        //   fixed code: ghost key is skipped (null-check inside refreshContentAndCheck shared by
        //               both former call sites), the listenCaches loop runs to completion, and
        //               localCache.isInitializing() is now false.
        assertFalse(localCache.isInitializing(),
            "ConfigRpcTransportClient.checkListenCache must clear isInitializing for the local "
                + "cache even when server returns a ghost changeKey; "
                + "if this assertion fails, the listen loop was likely aborted by an "
                + "NPE in cacheMap.get().get(changeKey).isInitializing() (regression of #9461)");
    }
    
    private CacheData discardCache(ConfigFilterChainManager filter, String envName, String dataId,
        String group,
        String tenant) {
        CacheData cacheData = new CacheData(filter, envName, dataId, group, tenant);
        cacheData.setDiscard(true);
        cacheData.setConsistentWithServer(false);
        File file = Mockito.mock(File.class);
        Mockito.when(file.exists()).thenReturn(false);
        localConfigInfoProcessorMockedStatic.when(
            () -> LocalConfigInfoProcessor.getFailoverFile(envName, dataId, group, tenant))
            .thenReturn(file);
        return cacheData;
    }
    
    private CacheData normalNotConsistentCache(ConfigFilterChainManager filter, String envName,
        String dataId,
        String group, String tenant) throws NacosException {
        CacheData cacheData = new CacheData(filter, envName, dataId, group, tenant);
        cacheData.setDiscard(false);
        cacheData.setConsistentWithServer(false);
        File file = Mockito.mock(File.class);
        Mockito.when(file.exists()).thenReturn(false);
        localConfigInfoProcessorMockedStatic.when(
            () -> LocalConfigInfoProcessor.getFailoverFile(envName, dataId, group, tenant))
            .thenReturn(file);
        return cacheData;
    }
    
    private CacheData useLocalCache(ConfigFilterChainManager filter, String envName, String dataId,
        String group,
        String tenant, String failOverContent) {
        CacheData cacheData = new CacheData(filter, envName, dataId, group, tenant);
        cacheData.setDiscard(true);
        File file = Mockito.mock(File.class);
        Mockito.when(file.exists()).thenReturn(true);
        localConfigInfoProcessorMockedStatic.when(
            () -> LocalConfigInfoProcessor.getFailoverFile(envName, dataId, group, tenant))
            .thenReturn(file);
        localConfigInfoProcessorMockedStatic.when(
            () -> LocalConfigInfoProcessor.getFailover(envName, dataId, group, tenant))
            .thenReturn(failOverContent);
        return cacheData;
    }
    
    @Test
    void testIsHealthServer() throws NacosException, NoSuchFieldException, IllegalAccessException {
        Properties prop = new Properties();
        ConfigFilterChainManager filter = new ConfigFilterChainManager(new Properties());
        ConfigServerListManager agent = Mockito.mock(ConfigServerListManager.class);
        
        final NacosClientProperties nacosClientProperties =
            NacosClientProperties.PROTOTYPE.derive(prop);
        ClientWorker clientWorker = new ClientWorker(filter, agent, nacosClientProperties);
        ClientWorker.ConfigRpcTransportClient client =
            Mockito.mock(ClientWorker.ConfigRpcTransportClient.class);
        Mockito.when(client.isHealthServer()).thenReturn(Boolean.TRUE);
        
        Field declaredField = ClientWorker.class.getDeclaredField("agent");
        declaredField.setAccessible(true);
        declaredField.set(clientWorker, client);
        
        assertTrue(clientWorker.isHealthServer());
        
        Mockito.when(client.isHealthServer()).thenReturn(Boolean.FALSE);
        assertFalse(clientWorker.isHealthServer());
    }
    
    @Test
    void testPutCache() throws Exception {
        // 反射调用私有方法putCacheIfAbsent
        Method putCacheMethod =
            ClientWorker.class.getDeclaredMethod("putCache", String.class, CacheData.class);
        putCacheMethod.setAccessible(true);
        Properties prop = new Properties();
        ConfigFilterChainManager filter = new ConfigFilterChainManager(new Properties());
        ConfigServerListManager agent = Mockito.mock(ConfigServerListManager.class);
        final NacosClientProperties nacosClientProperties =
            NacosClientProperties.PROTOTYPE.derive(prop);
        ClientWorker clientWorker = new ClientWorker(filter, agent, nacosClientProperties);
        String key = "testKey";
        CacheData cacheData = new CacheData(filter, "env", "dataId", "group");
        putCacheMethod.invoke(clientWorker, key, cacheData);
        Field cacheMapField = ClientWorker.class.getDeclaredField("cacheMap");
        cacheMapField.setAccessible(true);
        AtomicReference<Map<String, CacheData>> cacheMapRef =
            (AtomicReference<Map<String, CacheData>>) cacheMapField.get(
                clientWorker);
        // 检查cacheMap是否包含特定的key
        assertNotNull(cacheMapRef.get().get(key));
        assertEquals(cacheData, cacheMapRef.get().get(key));
        // 测试再次插入相同的key将覆盖原始的值
        CacheData newCacheData = new CacheData(filter, "newEnv", "newDataId", "newGroup");
        putCacheMethod.invoke(clientWorker, key, newCacheData);
        // 检查key对应的value是否改变为newCacheData
        assertEquals(newCacheData, cacheMapRef.get().get(key));
    }
    
    @Test
    void testAddListenersEnsureCacheDataSafe()
        throws NacosException, IllegalAccessException, NoSuchFieldException {
        String dataId = "testDataId";
        String group = "testGroup";
        // 将key-cacheData插入到cacheMap中
        CacheData cacheData = new CacheData(null, "env", dataId, group);
        Field cacheMapField = ClientWorker.class.getDeclaredField("cacheMap");
        cacheMapField.setAccessible(true);
        AtomicReference<Map<String, CacheData>> cacheMapRef =
            (AtomicReference<Map<String, CacheData>>) cacheMapField.get(
                clientWorker);
        String key = GroupKey.getKey(dataId, group);
        cacheMapRef.get().put(key, cacheData);
        // 当addCacheDataIfAbsent得到的differentCacheData，同cacheMap中该key对应的cacheData不一致
        CacheData differentCacheData = new CacheData(null, "env", dataId, group);
        doReturn(differentCacheData).when(clientWorkerSpy).addCacheDataIfAbsent(anyString(),
            anyString());
        // 使用addListeners将differentCacheData插入到cacheMap中
        clientWorkerSpy.addListeners(dataId, group, Collections.EMPTY_LIST);
        CacheData cacheDataFromCache1 = clientWorker.getCache(dataId, group);
        assertNotNull(cacheDataFromCache1);
        assertEquals(cacheDataFromCache1, differentCacheData);
        assertFalse(cacheDataFromCache1.isDiscard());
        assertFalse(cacheDataFromCache1.isConsistentWithServer());
        // 再次调用addListeners，此时addCacheDataIfAbsent得到的cacheData同cacheMap中该key对应的cacheData一致，均为differentCacheData
        clientWorkerSpy.addListeners(dataId, group, Collections.EMPTY_LIST);
        CacheData cacheDataFromCache2 = clientWorker.getCache(dataId, group);
        assertNotNull(cacheDataFromCache2);
        assertEquals(cacheDataFromCache2, differentCacheData);
        assertFalse(cacheDataFromCache2.isDiscard());
        assertFalse(cacheDataFromCache2.isConsistentWithServer());
    }
    
    @Test
    void testAddTenantListenersEnsureCacheDataSafe()
        throws NacosException, IllegalAccessException, NoSuchFieldException {
        String dataId = "testDataId";
        String group = "testGroup";
        // 将key-cacheData插入到cacheMap中
        CacheData cacheData = new CacheData(null, "env", dataId, group);
        Field cacheMapField = ClientWorker.class.getDeclaredField("cacheMap");
        cacheMapField.setAccessible(true);
        AtomicReference<Map<String, CacheData>> cacheMapRef =
            (AtomicReference<Map<String, CacheData>>) cacheMapField.get(
                clientWorker);
        String key = GroupKey.getKeyTenant(dataId, group, TEST_NAMESPACE);
        cacheMapRef.get().put(key, cacheData);
        // 当addCacheDataIfAbsent得到的differentCacheData，同cacheMap中该key对应的cacheData不一致
        CacheData differentCacheData = new CacheData(null, "env", dataId, group);
        doReturn(differentCacheData).when(clientWorkerSpy)
            .addCacheDataIfAbsent(anyString(), anyString(), eq(TEST_NAMESPACE));
        // 使用addListeners将differentCacheData插入到cacheMap中
        clientWorkerSpy.addTenantListeners(dataId, group, Collections.EMPTY_LIST);
        CacheData cacheDataFromCache1 = clientWorker.getCache(dataId, group, TEST_NAMESPACE);
        assertNotNull(cacheDataFromCache1);
        assertEquals(cacheDataFromCache1, differentCacheData);
        assertFalse(cacheDataFromCache1.isDiscard());
        assertFalse(cacheDataFromCache1.isConsistentWithServer());
        // 再次调用addListeners，此时addCacheDataIfAbsent得到的cacheData同cacheMap中该key对应的cacheData一致，均为differentCacheData
        clientWorkerSpy.addTenantListeners(dataId, group, Collections.EMPTY_LIST);
        CacheData cacheDataFromCache2 = clientWorker.getCache(dataId, group, TEST_NAMESPACE);
        assertNotNull(cacheDataFromCache2);
        assertEquals(cacheDataFromCache2, differentCacheData);
        assertFalse(cacheDataFromCache2.isDiscard());
        assertFalse(cacheDataFromCache2.isConsistentWithServer());
    }
    
    @Test
    void testAddTenantListenersWithContentEnsureCacheDataSafe()
        throws NacosException, IllegalAccessException, NoSuchFieldException {
        String dataId = "testDataId";
        String group = "testGroup";
        // 将key-cacheData插入到cacheMap中
        CacheData cacheData = new CacheData(null, "env", dataId, group);
        Field cacheMapField = ClientWorker.class.getDeclaredField("cacheMap");
        cacheMapField.setAccessible(true);
        AtomicReference<Map<String, CacheData>> cacheMapRef =
            (AtomicReference<Map<String, CacheData>>) cacheMapField.get(
                clientWorker);
        String key = GroupKey.getKeyTenant(dataId, group, TEST_NAMESPACE);
        cacheMapRef.get().put(key, cacheData);
        // 当addCacheDataIfAbsent得到的differentCacheData，同cacheMap中该key对应的cacheData不一致
        CacheData differentCacheData = new CacheData(null, "env", dataId, group);
        doReturn(differentCacheData).when(clientWorkerSpy)
            .addCacheDataIfAbsent(anyString(), anyString(), eq(TEST_NAMESPACE));
        // 使用addListeners将differentCacheData插入到cacheMap中
        clientWorkerSpy.addTenantListenersWithContent(dataId, group, "", "",
            Collections.EMPTY_LIST);
        CacheData cacheDataFromCache1 = clientWorker.getCache(dataId, group, TEST_NAMESPACE);
        assertNotNull(cacheDataFromCache1);
        assertEquals(cacheDataFromCache1, differentCacheData);
        assertFalse(cacheDataFromCache1.isDiscard());
        assertFalse(cacheDataFromCache1.isConsistentWithServer());
        // 再次调用addListeners，此时addCacheDataIfAbsent得到的cacheData同cacheMap中该key对应的cacheData一致，均为differentCacheData
        clientWorkerSpy.addTenantListenersWithContent(dataId, group, "", "",
            Collections.EMPTY_LIST);
        CacheData cacheDataFromCache2 = clientWorker.getCache(dataId, group, TEST_NAMESPACE);
        assertNotNull(cacheDataFromCache2);
        assertEquals(cacheDataFromCache2, differentCacheData);
        assertFalse(cacheDataFromCache2.isDiscard());
        assertFalse(cacheDataFromCache2.isConsistentWithServer());
    }
    
    @Test
    void testResponse403() throws NacosException {
        Properties prop = new Properties();
        ConfigFilterChainManager filter = new ConfigFilterChainManager(new Properties());
        ConfigServerListManager agent = Mockito.mock(ConfigServerListManager.class);
        
        final NacosClientProperties nacosClientProperties =
            NacosClientProperties.PROTOTYPE.derive(prop);
        final ClientWorker clientWorker = new ClientWorker(filter, agent, nacosClientProperties);
        
        ConfigRemoveResponse response =
            ConfigRemoveResponse.buildFailResponse("accessToken invalid");
        response.setErrorCode(ConfigQueryResponse.NO_RIGHT);
        Mockito.when(rpcClient.request(any(ConfigRemoveRequest.class))).thenReturn(response);
        boolean result = clientWorker.removeConfig("a", "b", "c", "tag");
        assertFalse(result);
    }
    
    @Test
    void testRemoveCacheWithMetricsEnabled() throws Exception {
        String dataId = "testDataId";
        String group = "testGroup";
        String tenant = "testTenant";
        
        Properties prop = new Properties();
        prop.put("enableClientMetrics", "true");
        ConfigFilterChainManager filter = new ConfigFilterChainManager(new Properties());
        ConfigServerListManager agent = mock(ConfigServerListManager.class);
        
        final NacosClientProperties nacosClientProperties =
            NacosClientProperties.PROTOTYPE.derive(prop);
        final ClientWorker clientWorker = new ClientWorker(filter, agent, nacosClientProperties);
        
        try (MockedStatic<MetricsMonitor> mockedMetricsMonitor =
            Mockito.mockStatic(MetricsMonitor.class)) {
            
            clientWorker.removeCache(dataId, group, tenant);
            
            mockedMetricsMonitor.verify(() -> MetricsMonitor.recordListenConfigCount(0), times(1));
        }
    }
    
    @Test
    void testRemoveCacheWithMetricsDisabled() throws Exception {
        String dataId = "testDataId";
        String group = "testGroup";
        String tenant = "testTenant";
        
        Properties prop = new Properties();
        prop.put(PropertyKeyConst.ENABLE_CLIENT_METRICS, "false");
        ConfigFilterChainManager filter = new ConfigFilterChainManager(new Properties());
        ConfigServerListManager agent = mock(ConfigServerListManager.class);
        
        final NacosClientProperties nacosClientProperties =
            NacosClientProperties.PROTOTYPE.derive(prop);
        final ClientWorker clientWorker = new ClientWorker(filter, agent, nacosClientProperties);
        clientWorkerSpy = Mockito.spy(clientWorker);
        
        try (MockedStatic<MetricsMonitor> mockedMetricsMonitor =
            Mockito.mockStatic(MetricsMonitor.class)) {
            
            clientWorker.removeCache(dataId, group, tenant);
            
            mockedMetricsMonitor.verify(() -> MetricsMonitor.recordListenConfigCount(0), times(0));
        }
    }
    
    @Test
    void testRemoveCacheWithDefaultClientMetricsEnabled() throws Exception {
        String dataId = "testDataId";
        String group = "testGroup";
        String tenant = "testTenant";
        
        Properties prop = new Properties();
        ConfigFilterChainManager filter = new ConfigFilterChainManager(new Properties());
        ConfigServerListManager agent = mock(ConfigServerListManager.class);
        
        final NacosClientProperties nacosClientProperties =
            NacosClientProperties.PROTOTYPE.derive(prop);
        final ClientWorker clientWorker = new ClientWorker(filter, agent, nacosClientProperties);
        
        try (MockedStatic<MetricsMonitor> mockedMetricsMonitor =
            Mockito.mockStatic(MetricsMonitor.class)) {
            
            clientWorker.removeCache(dataId, group, tenant);
            
            mockedMetricsMonitor.verify(() -> MetricsMonitor.recordListenConfigCount(0), times(1));
        }
    }
    
    @Test
    void testMetricsMonitorSetThrowsException() throws NacosException {
        String dataId = "testDataId";
        String group = "testGroup";
        String tenant = "testTenant";
        
        Properties prop = new Properties();
        prop.put(PropertyKeyConst.ENABLE_CLIENT_METRICS, "true");
        ConfigFilterChainManager filter = new ConfigFilterChainManager(new Properties());
        ConfigServerListManager agent = mock(ConfigServerListManager.class);
        
        final NacosClientProperties nacosClientProperties =
            NacosClientProperties.PROTOTYPE.derive(prop);
        final ClientWorker clientWorker = new ClientWorker(filter, agent, nacosClientProperties);
        clientWorkerSpy = Mockito.spy(clientWorker);
        
        try (MockedStatic<MetricsMonitor> mockedMetricsMonitor =
            Mockito.mockStatic(MetricsMonitor.class)) {
            
            RuntimeException exception = new RuntimeException("Mocked exception");
            mockedMetricsMonitor.when(() -> MetricsMonitor.recordListenConfigCount(0))
                .thenThrow(exception);
            
            assertDoesNotThrow(() -> clientWorker.removeCache(dataId, group, tenant));
        }
    }
    
    @Test
    public void testAddCacheDataIfAbsentEnableClientMetricsTrue() throws NacosException {
        String dataId = "testDataId";
        String group = "testGroup";
        String tenant = "testTenant";
        
        Properties prop = new Properties();
        prop.put(PropertyKeyConst.ENABLE_CLIENT_METRICS, "true");
        ConfigFilterChainManager filter = new ConfigFilterChainManager(new Properties());
        ConfigServerListManager agent = mock(ConfigServerListManager.class);
        
        NacosClientProperties nacosClientProperties = NacosClientProperties.PROTOTYPE.derive(prop);
        ClientWorker clientWorker = new ClientWorker(filter, agent, nacosClientProperties);
        
        try (MockedStatic<MetricsMonitor> mockedMetricsMonitor =
            Mockito.mockStatic(MetricsMonitor.class)) {
            
            clientWorker.addCacheDataIfAbsent(dataId, group, tenant);
            
            mockedMetricsMonitor.verify(() -> MetricsMonitor.recordListenConfigCount(1), times(1));
        }
    }
    
    @Test
    public void testAddCacheDataIfAbsentEnableClientMetricsFalse() throws NacosException {
        
        String dataId = "testDataId";
        String group = "testGroup";
        String tenant = "testTenant";
        
        Properties prop = new Properties();
        prop.put(PropertyKeyConst.ENABLE_CLIENT_METRICS, "false");
        ConfigFilterChainManager filter = new ConfigFilterChainManager(new Properties());
        ConfigServerListManager agent = mock(ConfigServerListManager.class);
        
        NacosClientProperties nacosClientProperties = NacosClientProperties.PROTOTYPE.derive(prop);
        ClientWorker clientWorker = new ClientWorker(filter, agent, nacosClientProperties);
        
        try (MockedStatic<MetricsMonitor> mockedMetricsMonitor =
            Mockito.mockStatic(MetricsMonitor.class)) {
            clientWorker.addCacheDataIfAbsent(dataId, group, tenant);
            
            mockedMetricsMonitor.verify(() -> MetricsMonitor.recordListenConfigCount(anyInt()),
                never());
        }
    }
    
    @Test
    public void testAddCacheDataIfAbsentEnableClientMetricsNotSet() throws NacosException {
        String dataId = "testDataId";
        String group = "testGroup";
        String tenant = "testTenant";
        
        Properties prop = new Properties();
        ConfigFilterChainManager filter = new ConfigFilterChainManager(new Properties());
        ConfigServerListManager agent = mock(ConfigServerListManager.class);
        
        NacosClientProperties nacosClientProperties = NacosClientProperties.PROTOTYPE.derive(prop);
        ClientWorker clientWorker = new ClientWorker(filter, agent, nacosClientProperties);
        
        try (MockedStatic<MetricsMonitor> mockedMetricsMonitor =
            Mockito.mockStatic(MetricsMonitor.class)) {
            
            clientWorker.addCacheDataIfAbsent(dataId, group, tenant);
            
            mockedMetricsMonitor.verify(() -> MetricsMonitor.recordListenConfigCount(1), times(1));
        }
    }
}
