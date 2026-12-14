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

package com.alibaba.nacos.client.ai;

import com.alibaba.nacos.api.ability.constant.AbilityStatus;

import com.alibaba.nacos.api.ai.model.agent.Endpoint;
import java.util.List;
import com.alibaba.nacos.api.PropertyKeyConst;
import com.alibaba.nacos.api.ai.AgentTransportMode;
import com.alibaba.nacos.api.ai.SkillService;
import com.alibaba.nacos.api.ai.A2aService;
import com.alibaba.nacos.client.ai.remote.A2aRadClientAdapter;
import com.alibaba.nacos.client.ai.remote.capability.A2aModeSelector;
import com.alibaba.nacos.client.ai.watch.A2aRadWatchAdapter;
import com.alibaba.nacos.api.ai.constant.AiConstants;
import com.alibaba.nacos.api.ai.listener.AbstractNacosAgentCardListener;
import com.alibaba.nacos.api.ai.listener.AbstractNacosAgentDiscoveryListener;
import com.alibaba.nacos.api.ai.listener.AbstractNacosAgentSpecListener;
import com.alibaba.nacos.api.ai.listener.AbstractNacosMcpServerListener;
import com.alibaba.nacos.api.ai.listener.AbstractNacosPromptListener;
import com.alibaba.nacos.api.ai.listener.NacosAgentCardEvent;
import com.alibaba.nacos.api.ai.listener.NacosAgentDiscoveryEvent;
import com.alibaba.nacos.api.ai.listener.NacosAgentSpecEvent;
import com.alibaba.nacos.api.ai.listener.NacosMcpServerEvent;
import com.alibaba.nacos.api.ai.listener.NacosPromptEvent;
import com.alibaba.nacos.api.ai.listener.NacosSkillEvent;
import com.alibaba.nacos.api.ai.listener.AbstractNacosSkillListener;
import com.alibaba.nacos.api.ai.model.a2a.AgentCard;
import com.alibaba.nacos.api.ai.model.a2a.AgentCardDetailInfo;
import com.alibaba.nacos.api.ai.model.a2a.AgentEndpoint;
import com.alibaba.nacos.api.ai.model.a2a.AgentInterface;
import com.alibaba.nacos.api.ai.model.agentspecs.AgentSpec;
import com.alibaba.nacos.api.ai.model.agent.AgentCallInterface;
import com.alibaba.nacos.api.ai.model.agent.client.AgentPublishRequest;
import com.alibaba.nacos.api.ai.model.agent.AgentVersionDetail;
import com.alibaba.nacos.api.ai.model.mcp.McpServerBasicInfo;
import com.alibaba.nacos.api.ai.model.mcp.McpToolSpecification;
import com.alibaba.nacos.api.ai.model.mcp.McpResourceSpecification;
import com.alibaba.nacos.api.ai.model.mcp.McpEndpointSpec;
import com.alibaba.nacos.api.ai.model.mcp.McpServerDetailInfo;
import com.alibaba.nacos.api.ai.model.mcp.registry.ServerVersionDetail;
import com.alibaba.nacos.api.ai.model.prompt.Prompt;
import com.alibaba.nacos.api.ai.model.agent.AgentSummary;
import com.alibaba.nacos.api.ai.model.agent.AgentDiscoveryFilter;
import com.alibaba.nacos.api.ai.model.agent.AgentDiscoveryRequest;
import com.alibaba.nacos.api.ai.model.agent.AgentDiscoveryResult;
import com.alibaba.nacos.api.ai.model.agent.AgentEndpointRegistrationBatch;
import com.alibaba.nacos.api.ai.model.agent.AgentReference;
import com.alibaba.nacos.api.ai.model.agent.AgentSearchRequest;
import com.alibaba.nacos.api.common.Constants;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.exception.api.NacosApiException;
import com.alibaba.nacos.api.model.Page;
import com.alibaba.nacos.client.ai.cache.NacosAgentCardCacheHolder;
import com.alibaba.nacos.client.ai.cache.NacosAgentDiscoveryCacheHolder;
import com.alibaba.nacos.client.ai.cache.NacosAgentSpecCacheHolder;
import com.alibaba.nacos.client.ai.cache.NacosMcpServerCacheHolder;
import com.alibaba.nacos.client.ai.cache.NacosPromptCacheHolder;
import com.alibaba.nacos.client.ai.cache.NacosSkillCacheHolder;
import com.alibaba.nacos.client.ai.event.AgentCardListenerInvoker;
import com.alibaba.nacos.client.ai.event.AgentSpecListenerInvoker;
import com.alibaba.nacos.client.ai.event.AiChangeNotifier;
import com.alibaba.nacos.client.ai.event.McpServerListenerInvoker;
import com.alibaba.nacos.client.ai.event.PromptListenerInvoker;
import com.alibaba.nacos.client.ai.event.SkillListenerInvoker;
import com.alibaba.nacos.client.ai.remote.AiClientProxy;
import com.alibaba.nacos.client.ai.remote.SkillQueryResponse;
import com.alibaba.nacos.client.ai.remote.AgentCapabilityResolver;
import com.alibaba.nacos.client.ai.remote.AiGrpcClient;
import com.alibaba.nacos.client.ai.remote.AiHttpClientProxy;
import com.alibaba.nacos.client.ai.remote.AgentGrpcTransport;
import com.alibaba.nacos.client.ai.remote.AgentHttpTransport;
import com.alibaba.nacos.client.ai.remote.AgentTransportRouter;
import com.alibaba.nacos.client.ai.remote.McpTransportRouter;
import com.alibaba.nacos.client.env.NacosClientProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.MockedConstruction;
import org.mockito.Mockito;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import com.alibaba.nacos.client.ai.remote.redo.AgentEndpointPublicationRedoData;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NacosAiServiceTest {
    
    @Mock
    private AiGrpcClient grpcClient;
    
    @Mock
    private NacosMcpServerCacheHolder mcpServerCacheHolder;
    
    @Mock
    private NacosAgentCardCacheHolder agentCardCacheHolder;
    
    @Mock
    private NacosPromptCacheHolder promptCacheHolder;
    
    @Mock
    private NacosAgentSpecCacheHolder agentSpecCacheHolder;
    
    @Mock
    private NacosSkillCacheHolder skillCacheHolder;
    
    @Mock
    private NacosAgentDiscoveryCacheHolder agentDiscoveryCacheHolder;
    
    @Mock
    private AgentEndpointPublicationManager agentEndpointPublicationManager;
    
    @Mock
    private AiHttpClientProxy httpProxy;
    
    @Mock
    private AiClientProxy aiClientProxy;
    
    @Mock
    private AgentGrpcTransport grpcTransport;
    
    @Mock
    private AgentHttpTransport httpTransport;
    
    @Mock
    private AgentTransportRouter agentTransportRouter;
    
    @Mock
    private McpTransportRouter mcpTransportRouter;
    
    @Mock
    private McpEndpointPublicationManager mcpEndpointPublicationManager;
    
    @Mock
    private AiHttpPublicationCoordinator httpPublicationCoordinator;
    
    @Mock
    private AiChangeNotifier aiChangeNotifier;
    
    NacosAiService nacosAiService;
    
    private MockedConstruction<AiGrpcClient> grpcClientConstruction;
    
    private MockedConstruction<AgentCapabilityResolver> capabilityConstruction;
    
    private MockedConstruction<AiHttpClientProxy> httpProxyConstruction;
    
    private MockedConstruction<NacosMcpServerCacheHolder> mcpServerCacheHolderConstruction;
    
    private MockedConstruction<NacosAgentCardCacheHolder> agentCardCacheHolderConstruction;
    
    private MockedConstruction<NacosPromptCacheHolder> promptCacheHolderConstruction;
    
    private MockedConstruction<NacosAgentSpecCacheHolder> agentSpecCacheHolderConstruction;
    
    private MockedConstruction<NacosSkillCacheHolder> skillCacheHolderConstruction;
    
    @BeforeEach
    void setUp() throws NacosException {
        mockChildConstructions();
        Properties properties = new Properties();
        properties.put(PropertyKeyConst.SERVER_ADDR, "127.0.0.1");
        nacosAiService = new NacosAiService(properties);
    }
    
    @AfterEach
    void tearDown() throws NacosException {
        try {
            if (null != nacosAiService) {
                nacosAiService.shutdown();
            }
        } finally {
            closeMockedConstructions();
        }
    }
    
    @Test
    void testConstructorWithNamespace()
        throws NoSuchFieldException, IllegalAccessException, NacosException {
        Field field = NacosAiService.class.getDeclaredField("namespaceId");
        field.setAccessible(true);
        assertEquals(Constants.DEFAULT_NAMESPACE_ID, field.get(nacosAiService));
        NacosAiService aiService = null;
        try {
            Properties properties = new Properties();
            properties.put(PropertyKeyConst.SERVER_ADDR, "127.0.0.1");
            properties.put(PropertyKeyConst.NAMESPACE, "test");
            aiService = new NacosAiService(properties);
            assertEquals("test", field.get(aiService));
        } finally {
            if (null != aiService) {
                aiService.shutdown();
            }
        }
    }
    
    @Test
    void configuredCapacityMustBePositiveInteger() throws NacosApiException {
        Properties properties = new Properties();
        properties.setProperty(AiConstants.AI_AGENT_ENDPOINT_MAX_PUBLICATIONS, "7");
        NacosClientProperties clientProperties =
            NacosClientProperties.PROTOTYPE.derive(properties);
        assertEquals(7, NacosAiService.resolvePositiveCapacity(clientProperties,
            AiConstants.AI_AGENT_ENDPOINT_MAX_PUBLICATIONS, 100));
        
        clientProperties.setProperty(AiConstants.AI_AGENT_ENDPOINT_MAX_PUBLICATIONS, "0");
        assertThrows(NacosApiException.class,
            () -> NacosAiService.resolvePositiveCapacity(clientProperties,
                AiConstants.AI_AGENT_ENDPOINT_MAX_PUBLICATIONS, 100));
        clientProperties.setProperty(AiConstants.AI_AGENT_ENDPOINT_MAX_PUBLICATIONS,
            "not-a-number");
        assertThrows(NacosApiException.class,
            () -> NacosAiService.resolvePositiveCapacity(clientProperties,
                AiConstants.AI_AGENT_ENDPOINT_MAX_PUBLICATIONS, 100));
    }
    
    @Test
    void agentTransportModeParsingIsStrictAndDefaultsToGrpc() throws NacosApiException {
        NacosClientProperties properties =
            NacosClientProperties.PROTOTYPE.derive(new Properties());
        assertEquals(AgentTransportMode.GRPC,
            NacosAiService.resolveAgentTransportMode(properties));
        properties.setProperty(AiConstants.AI_TRANSPORT_MODE, "AuTo");
        assertEquals(AgentTransportMode.AUTO,
            NacosAiService.resolveAgentTransportMode(properties));
        properties.setProperty(AiConstants.AI_TRANSPORT_MODE, " auto ");
        assertThrows(NacosApiException.class,
            () -> NacosAiService.resolveAgentTransportMode(properties));
        properties.setProperty(AiConstants.AI_TRANSPORT_MODE, "unknown");
        assertThrows(NacosApiException.class,
            () -> NacosAiService.resolveAgentTransportMode(properties));
    }
    
    @Test
    @SuppressWarnings("unchecked")
    void grpcCapacityRejectionDiscardsPublicationManagerCache()
        throws NoSuchFieldException, IllegalAccessException {
        AiGrpcClient constructedGrpcClient = grpcClientConstruction.constructed().get(0);
        ArgumentCaptor<BiConsumer<String, AgentEndpointRegistrationBatch>> handlerCaptor =
            ArgumentCaptor.forClass(BiConsumer.class);
        verify(constructedGrpcClient)
            .setAgentEndpointPublicationCapacityRejectedHandler(handlerCaptor.capture());
        injectMocks();
        AgentEndpointRegistrationBatch batch = new AgentEndpointRegistrationBatch();
        
        handlerCaptor.getValue().accept("tenant-b", batch);
        
        verify(agentEndpointPublicationManager)
            .discardAfterRemoteCapacityRejection("tenant-b", batch);
    }
    
    @Test
    @SuppressWarnings("unchecked")
    void grpcReplayUsesPublicationManagerAndReconcilesThroughTheSameClient() throws Exception {
        AiGrpcClient constructed = grpcClientConstruction.constructed().get(0);
        ArgumentCaptor<Consumer<AgentEndpointPublicationRedoData>> handler =
            ArgumentCaptor.forClass(Consumer.class);
        verify(constructed).setAgentEndpointPublicationRedoHandler(handler.capture());
        injectMocks();
        AgentEndpointRegistrationBatch batch = new AgentEndpointRegistrationBatch();
        batch.setAgentName("agent-a");
        batch.setProtocol("a2a");
        AgentEndpointPublicationRedoData data =
            new AgentEndpointPublicationRedoData("public", batch);
        handler.getValue().accept(data);
        ArgumentCaptor<Consumer<AgentEndpointPublicationRedoData>> reconcile =
            ArgumentCaptor.forClass(Consumer.class);
        verify(agentEndpointPublicationManager).redoGrpcPublication(eq(data), reconcile.capture());
        reconcile.getValue().accept(null);
        verify(grpcClient).reconcileAgentEndpointPublicationRedo(data, null);
    }
    
    @Test
    void getMcpServer() throws NoSuchFieldException, IllegalAccessException, NacosException {
        injectMocks();
        when(mcpTransportRouter.queryMcpServer("testMcpName", "1.0.0"))
            .thenReturn(new McpServerDetailInfo());
        assertNotNull(nacosAiService.getMcpServer("testMcpName", "1.0.0"));
    }
    
    @Test
    void getMcpServerWithInvalidMcpName()
        throws NoSuchFieldException, IllegalAccessException, NacosException {
        assertThrows(NacosApiException.class, () -> nacosAiService.getMcpServer("", "1.0.0"));
    }
    
    @Test
    void releaseMcpServer() throws NacosException, NoSuchFieldException, IllegalAccessException {
        injectMocks();
        McpServerBasicInfo serverSpecification = new McpServerBasicInfo();
        serverSpecification.setName("testMcpName");
        serverSpecification.setVersionDetail(new ServerVersionDetail());
        serverSpecification.getVersionDetail().setVersion("1.0.0");
        String id = UUID.randomUUID().toString();
        when(mcpTransportRouter.releaseMcpServer(serverSpecification, null, null, null, false))
            .thenReturn(id);
        assertEquals(id, nacosAiService.releaseMcpServer(serverSpecification, null));
        verify(mcpTransportRouter).releaseMcpServer(serverSpecification, null, null, null, false);
    }
    
    @Test
    void releaseMcpServerAsDraftRoutesExplicitFlag() throws Exception {
        injectMocks();
        McpServerBasicInfo serverSpecification = new McpServerBasicInfo();
        serverSpecification.setName("testMcpName");
        serverSpecification.setVersionDetail(new ServerVersionDetail());
        serverSpecification.getVersionDetail().setVersion("1.0.0");
        when(mcpTransportRouter.releaseMcpServer(serverSpecification, null, null, null, true))
            .thenReturn("mcp-id");
        
        assertEquals("mcp-id",
            nacosAiService.releaseMcpServer(serverSpecification, null, null, null, true));
    }
    
    @Test
    void releaseMcpServerWithInvalidParameters() throws NacosException {
        assertThrows(NacosApiException.class, () -> nacosAiService.releaseMcpServer(null, null));
        McpServerBasicInfo serverSpecification = new McpServerBasicInfo();
        assertThrows(NacosApiException.class,
            () -> nacosAiService.releaseMcpServer(serverSpecification, null));
        serverSpecification.setName("testMcpName");
        assertThrows(NacosApiException.class,
            () -> nacosAiService.releaseMcpServer(serverSpecification, null));
        serverSpecification.setVersionDetail(new ServerVersionDetail());
        assertThrows(NacosApiException.class,
            () -> nacosAiService.releaseMcpServer(serverSpecification, null));
    }
    
    @Test
    void registerMcpServerEndpoint()
        throws NoSuchFieldException, IllegalAccessException, NacosException {
        injectMocks();
        nacosAiService.registerMcpServerEndpoint("testMcpName", "1.1.1.1", 8848, "1.0.0");
        verify(mcpEndpointPublicationManager)
            .register("testMcpName", "1.1.1.1", 8848, "1.0.0");
    }
    
    @Test
    void registerMcpServerEndpointWithInvalidParameters() {
        assertThrows(NacosApiException.class,
            () -> nacosAiService.registerMcpServerEndpoint("", null, -1, "1.0.0"));
        assertThrows(NacosApiException.class,
            () -> nacosAiService.registerMcpServerEndpoint("testMcpName", null, -1, "1.0.0"));
        assertThrows(NacosApiException.class,
            () -> nacosAiService.registerMcpServerEndpoint("testMcpName", "1.1.1.1", -1,
                "1.0.0"));
    }
    
    @Test
    void deregisterMcpServerEndpoint()
        throws NoSuchFieldException, IllegalAccessException, NacosException {
        injectMocks();
        nacosAiService.deregisterMcpServerEndpoint("testMcpName", "1.1.1.1", 8848);
        verify(mcpEndpointPublicationManager).deregister("testMcpName", "1.1.1.1", 8848);
    }
    
    @Test
    void deregisterMcpServerEndpointWithInvalidParameters() {
        assertThrows(NacosApiException.class,
            () -> nacosAiService.deregisterMcpServerEndpoint("", null, -1));
        assertThrows(NacosApiException.class,
            () -> nacosAiService.deregisterMcpServerEndpoint("testMcpName", null, -1));
        assertThrows(NacosApiException.class,
            () -> nacosAiService.deregisterMcpServerEndpoint("testMcpName", "1.1.1.1", -1));
    }
    
    @Test
    void subscribeMcpServer() throws NoSuchFieldException, IllegalAccessException, NacosException {
        injectMocks();
        AbstractNacosMcpServerListener listener =
            Mockito.mock(AbstractNacosMcpServerListener.class);
        McpServerDetailInfo expected = new McpServerDetailInfo();
        when(mcpTransportRouter.queryMcpServer("testMcpName", null)).thenReturn(expected);
        when(aiChangeNotifier.isMcpServerSubscribed("testMcpName", null)).thenReturn(true);
        McpServerDetailInfo actual = nacosAiService.subscribeMcpServer("testMcpName", listener);
        assertEquals(expected, actual);
        verify(mcpServerCacheHolder).processMcpServerDetailInfo(expected);
        verify(mcpServerCacheHolder).addMcpServerUpdateTask("testMcpName", null);
        verify(aiChangeNotifier).registerListener(eq("testMcpName"), isNull(),
            any(McpServerListenerInvoker.class));
        verify(listener).onEvent(any(NacosMcpServerEvent.class));
    }
    
    @Test
    void resubscribingToCachedMcpServerRestartsPolling() throws Exception {
        injectMocks(new AiChangeNotifier());
        
        String mcpName = "testMcpName";
        AbstractNacosMcpServerListener firstListener =
            Mockito.mock(AbstractNacosMcpServerListener.class);
        AbstractNacosMcpServerListener nextListener =
            Mockito.mock(AbstractNacosMcpServerListener.class);
        McpServerDetailInfo detail = new McpServerDetailInfo();
        when(mcpServerCacheHolder.getMcpServer(mcpName, null)).thenReturn(null, detail);
        when(mcpTransportRouter.queryMcpServer(mcpName, null)).thenReturn(detail);
        
        assertSame(detail, nacosAiService.subscribeMcpServer(mcpName, firstListener));
        nacosAiService.unsubscribeMcpServer(mcpName, firstListener);
        assertSame(detail, nacosAiService.subscribeMcpServer(mcpName, nextListener));
        
        InOrder polling = Mockito.inOrder(mcpServerCacheHolder);
        polling.verify(mcpServerCacheHolder).addMcpServerUpdateTask(mcpName, null);
        polling.verify(mcpServerCacheHolder).removeMcpServerUpdateTask(mcpName, null);
        polling.verify(mcpServerCacheHolder).addMcpServerUpdateTask(mcpName, null);
        verify(mcpTransportRouter).queryMcpServer(mcpName, null);
        verify(nextListener).onEvent(any(NacosMcpServerEvent.class));
    }
    
    @Test
    void lastMcpUnsubscribeWhileInitialQueryIsInFlightPreventsPolling() throws Exception {
        injectMocks(new AiChangeNotifier());
        String mcpName = "testMcpName";
        AbstractNacosMcpServerListener listener =
            Mockito.mock(AbstractNacosMcpServerListener.class);
        McpServerDetailInfo detail = new McpServerDetailInfo();
        CountDownLatch queryStarted = new CountDownLatch(1);
        CountDownLatch resumeQuery = new CountDownLatch(1);
        when(mcpTransportRouter.queryMcpServer(mcpName, null)).thenAnswer(invocation -> {
            queryStarted.countDown();
            assertTrue(resumeQuery.await(5, TimeUnit.SECONDS), "initial query was not released");
            return detail;
        });
        
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<McpServerDetailInfo> subscription =
                executor.submit(() -> nacosAiService.subscribeMcpServer(mcpName, listener));
            assertTrue(queryStarted.await(5, TimeUnit.SECONDS), "initial query did not start");
            nacosAiService.unsubscribeMcpServer(mcpName, listener);
            verify(mcpServerCacheHolder).removeMcpServerUpdateTask(mcpName, null);
            resumeQuery.countDown();
            assertSame(detail, subscription.get(5, TimeUnit.SECONDS));
            verify(mcpServerCacheHolder, never()).addMcpServerUpdateTask(mcpName, null);
        } finally {
            resumeQuery.countDown();
            executor.shutdownNow();
        }
    }
    
    @Test
    void subscribeMcpServerWithInvalidParameters() {
        assertThrows(NacosApiException.class, () -> nacosAiService.subscribeMcpServer("", null));
        assertThrows(NacosApiException.class,
            () -> nacosAiService.subscribeMcpServer("testMcpName", null));
    }
    
    @Test
    void unsubscribeMcpServer()
        throws NoSuchFieldException, IllegalAccessException, NacosException {
        injectMocks();
        AbstractNacosMcpServerListener listener =
            Mockito.mock(AbstractNacosMcpServerListener.class);
        nacosAiService.unsubscribeMcpServer("testMcpName", listener);
        verify(aiChangeNotifier).deregisterListener(eq("testMcpName"), isNull(),
            any(McpServerListenerInvoker.class));
        verify(mcpServerCacheHolder).removeMcpServerUpdateTask("testMcpName", null);
    }
    
    @Test
    void unsubscribeMcpServerWithOtherListener()
        throws NoSuchFieldException, IllegalAccessException, NacosException {
        injectMocks();
        when(aiChangeNotifier.isMcpServerSubscribed("testMcpName", null)).thenReturn(true);
        AbstractNacosMcpServerListener listener =
            Mockito.mock(AbstractNacosMcpServerListener.class);
        nacosAiService.unsubscribeMcpServer("testMcpName", listener);
        verify(aiChangeNotifier).deregisterListener(eq("testMcpName"), isNull(),
            any(McpServerListenerInvoker.class));
        verify(mcpServerCacheHolder, never()).removeMcpServerUpdateTask("testMcpName", null);
    }
    
    @Test
    void unsubscribeMcpServerWithNullListener()
        throws NoSuchFieldException, IllegalAccessException, NacosException {
        injectMocks();
        nacosAiService.unsubscribeMcpServer("testMcpName", null);
        verify(aiChangeNotifier, never()).deregisterListener(eq("testMcpName"), isNull(),
            any(McpServerListenerInvoker.class));
        verify(mcpServerCacheHolder, never()).removeMcpServerUpdateTask("testMcpName", null);
    }
    
    @Test
    void unsubscribeMcpServerWithInvalidParameters() {
        assertThrows(NacosApiException.class, () -> nacosAiService.unsubscribeMcpServer("", null));
    }
    
    @Test
    void releaseAgentCardShouldAcceptLegacyFields() throws Exception {
        injectMocks();
        AgentCard agentCard = new AgentCard();
        agentCard.setName("testAgent");
        agentCard.setVersion("1.0.0");
        agentCard.setProtocolVersion("1.0");
        agentCard.setPreferredTransport("JSONRPC");
        agentCard.setUrl("http://127.0.0.1:8080/agent");
        nacosAiService.releaseAgentCard(agentCard, "service", true);
        verify(grpcClient).releaseAgentCard(agentCard, "service", true);
    }
    
    @Test
    void releaseAgentCardShouldAcceptV1Interfaces() throws Exception {
        injectMocks();
        AgentCard agentCard = new AgentCard();
        agentCard.setName("testAgent");
        agentCard.setVersion("1.0.0");
        AgentInterface agentInterface = new AgentInterface();
        agentInterface.setUrl("http://127.0.0.1:8080/agent");
        agentInterface.setProtocolBinding("JSONRPC");
        agentInterface.setProtocolVersion("1.0");
        agentCard.setSupportedInterfaces(Collections.singletonList(agentInterface));
        nacosAiService.releaseAgentCard(agentCard, "service", true);
        verify(grpcClient).releaseAgentCard(agentCard, "service", true);
    }
    
    @Test
    void releaseAgentCardShouldShowUnifiedErrorWhenFormatsInvalid() {
        AgentCard agentCard = new AgentCard();
        agentCard.setName("testAgent");
        agentCard.setVersion("1.0.0");
        NacosApiException exception = assertThrows(NacosApiException.class,
            () -> nacosAiService.releaseAgentCard(agentCard, "service", true));
        assertEquals(
            "Required parameter `agentCard.supportedInterfaces` not present, and old protocol fields "
                + "(`agentCard.protocolVersion`, `agentCard.preferredTransport`, `agentCard.url`) are incomplete. "
                + "Please prefer `agentCard.supportedInterfaces` for A2A 1.0.0.",
            exception.getMessage());
    }
    
    @Test
    void registerAgentEndpointWithCollection()
        throws NoSuchFieldException, IllegalAccessException, NacosException {
        injectMocks();
        Collection<AgentEndpoint> endpoints = createTestEndpoints();
        nacosAiService.registerAgentEndpoint("testAgent", endpoints);
        verify(grpcClient).registerAgentEndpoints("testAgent", endpoints);
    }
    
    @Test
    void registerAgentEndpointWithCollectionInvalidAgentName() {
        Collection<AgentEndpoint> endpoints = createTestEndpoints();
        assertThrows(NacosApiException.class,
            () -> nacosAiService.registerAgentEndpoint("", endpoints));
    }
    
    @Test
    void registerAgentEndpointWithCollectionNullEndpoints() {
        assertThrows(NacosApiException.class, () -> nacosAiService
            .registerAgentEndpoint("testAgent", (Collection<AgentEndpoint>) null));
    }
    
    @Test
    void registerAgentEndpointWithCollectionEmptyEndpoints() {
        assertThrows(NacosApiException.class,
            () -> nacosAiService.registerAgentEndpoint("testAgent", new ArrayList<>()));
    }
    
    @Test
    void registerAgentEndpointWithCollectionNullEndpointInList() {
        Collection<AgentEndpoint> endpoints = Arrays.asList(new AgentEndpoint(), null);
        assertThrows(NacosApiException.class,
            () -> nacosAiService.registerAgentEndpoint("testAgent", endpoints));
    }
    
    @Test
    void registerAgentEndpointWithCollectionEndpointWithoutVersion() {
        AgentEndpoint endpoint = new AgentEndpoint();
        endpoint.setAddress("1.1.1.1");
        endpoint.setPort(8080);
        // No version set
        Collection<AgentEndpoint> endpoints = Arrays.asList(endpoint);
        assertThrows(NacosApiException.class,
            () -> nacosAiService.registerAgentEndpoint("testAgent", endpoints));
    }
    
    @Test
    void registerAgentEndpointWithCollectionDifferentVersions() {
        AgentEndpoint endpoint1 = new AgentEndpoint();
        endpoint1.setAddress("1.1.1.1");
        endpoint1.setPort(8080);
        endpoint1.setVersion("1.0.0");
        
        AgentEndpoint endpoint2 = new AgentEndpoint();
        endpoint2.setAddress("2.2.2.2");
        endpoint2.setPort(9090);
        endpoint2.setVersion("2.0.0");
        
        Collection<AgentEndpoint> endpoints = Arrays.asList(endpoint1, endpoint2);
        assertThrows(NacosApiException.class,
            () -> nacosAiService.registerAgentEndpoint("testAgent", endpoints));
    }
    
    @Test
    void releaseAgentCardWithInvalidInterfaceShouldUseLegacyValidation() {
        // V1 interface fails validation (missing protocolVersion), legacy fields also missing
        AgentCard agentCard = new AgentCard();
        agentCard.setName("testAgent");
        agentCard.setVersion("1.0.0");
        AgentInterface invalid = new AgentInterface();
        invalid.setUrl("http://127.0.0.1:8080");
        invalid.setProtocolBinding("JSONRPC");
        // No protocolVersion → invalid → hasValidV1Interfaces returns false (line 417)
        agentCard.setSupportedInterfaces(Collections.singletonList(invalid));
        assertThrows(NacosApiException.class,
            () -> nacosAiService.releaseAgentCard(agentCard, "service", true));
    }
    
    @Test
    void getAgentCard() throws NoSuchFieldException, IllegalAccessException, NacosException {
        injectMocks();
        AgentCardDetailInfo expected = new AgentCardDetailInfo();
        when(grpcClient.getAgentCard("agentName", "1.0.0", "service")).thenReturn(expected);
        AgentCardDetailInfo actual = nacosAiService.getAgentCard("agentName", "1.0.0", "service");
        assertEquals(expected, actual);
    }
    
    @Test
    void getAgentCardWithBlankName() {
        assertThrows(NacosApiException.class,
            () -> nacosAiService.getAgentCard("", "1.0.0", "service"));
    }
    
    @Test
    void releaseAgentCardWithoutRegistrationTypeShouldUseDefault()
        throws NoSuchFieldException, IllegalAccessException, NacosException {
        injectMocks();
        AgentCard agentCard = new AgentCard();
        agentCard.setName("testAgent");
        agentCard.setVersion("1.0.0");
        AgentInterface ai = new AgentInterface();
        ai.setUrl("http://127.0.0.1:8080");
        ai.setProtocolBinding("JSONRPC");
        ai.setProtocolVersion("1.0");
        agentCard.setSupportedInterfaces(Collections.singletonList(ai));
        nacosAiService.releaseAgentCard(agentCard, "", true);
        verify(grpcClient).releaseAgentCard(eq(agentCard), eq(
            com.alibaba.nacos.api.ai.constant.AiConstants.A2a.A2A_ENDPOINT_TYPE_SERVICE), eq(true));
    }
    
    @Test
    void releaseAgentCardWithNullAgentCard() {
        assertThrows(NacosApiException.class,
            () -> nacosAiService.releaseAgentCard(null, "service", true));
    }
    
    @Test
    void releaseAgentCardWithBlankName() {
        AgentCard agentCard = new AgentCard();
        // missing name
        assertThrows(NacosApiException.class,
            () -> nacosAiService.releaseAgentCard(agentCard, "service", true));
    }
    
    @Test
    void registerAgentEndpoint()
        throws NoSuchFieldException, IllegalAccessException, NacosException {
        injectMocks();
        AgentEndpoint endpoint = new AgentEndpoint();
        endpoint.setAddress("1.1.1.1");
        endpoint.setPort(8080);
        endpoint.setVersion("1.0.0");
        nacosAiService.registerAgentEndpoint("testAgent", endpoint);
        verify(grpcClient).registerAgentEndpoint("testAgent", endpoint);
    }
    
    @Test
    void registerAgentEndpointWithBlankAgentName() {
        AgentEndpoint endpoint = new AgentEndpoint();
        endpoint.setAddress("1.1.1.1");
        endpoint.setPort(8080);
        endpoint.setVersion("1.0.0");
        assertThrows(NacosApiException.class,
            () -> nacosAiService.registerAgentEndpoint("", endpoint));
    }
    
    @Test
    void registerAgentEndpointWithNullEndpoint() {
        assertThrows(NacosApiException.class,
            () -> nacosAiService.registerAgentEndpoint("testAgent", (AgentEndpoint) null));
    }
    
    @Test
    void deregisterAgentEndpoint()
        throws NoSuchFieldException, IllegalAccessException, NacosException {
        injectMocks();
        AgentEndpoint endpoint = new AgentEndpoint();
        endpoint.setAddress("1.1.1.1");
        endpoint.setPort(8080);
        endpoint.setVersion("1.0.0");
        nacosAiService.deregisterAgentEndpoint("testAgent", endpoint);
        verify(grpcClient).deregisterAgentEndpoint("testAgent", endpoint);
    }
    
    @Test
    void deregisterAgentEndpointWithBlankAgentName() {
        assertThrows(NacosApiException.class,
            () -> nacosAiService.deregisterAgentEndpoint("", new AgentEndpoint()));
    }
    
    @Test
    void subscribeAgentCard() throws NoSuchFieldException, IllegalAccessException, NacosException {
        injectMocks();
        AbstractNacosAgentCardListener listener =
            Mockito.mock(AbstractNacosAgentCardListener.class);
        AgentCardDetailInfo expected = new AgentCardDetailInfo();
        when(grpcClient.subscribeAgentCard("agentName", "1.0.0")).thenReturn(expected);
        AgentCardDetailInfo actual =
            nacosAiService.subscribeAgentCard("agentName", "1.0.0", listener);
        assertEquals(expected, actual);
        verify(aiChangeNotifier).registerListener(eq("agentName"), eq("1.0.0"),
            any(AgentCardListenerInvoker.class));
        verify(listener).onEvent(any(NacosAgentCardEvent.class));
    }
    
    @Test
    void subscribeAgentCardWithBlankName() {
        assertThrows(NacosApiException.class,
            () -> nacosAiService.subscribeAgentCard("", "1.0.0", null));
    }
    
    @Test
    void subscribeAgentCardWithNullListener() {
        assertThrows(NacosApiException.class,
            () -> nacosAiService.subscribeAgentCard("agentName", "1.0.0", null));
    }
    
    @Test
    void unsubscribeAgentCard()
        throws NoSuchFieldException, IllegalAccessException, NacosException {
        injectMocks();
        AbstractNacosAgentCardListener listener =
            Mockito.mock(AbstractNacosAgentCardListener.class);
        nacosAiService.unsubscribeAgentCard("agentName", "1.0.0", listener);
        verify(aiChangeNotifier).deregisterListener(eq("agentName"), eq("1.0.0"),
            any(AgentCardListenerInvoker.class));
        verify(agentCardCacheHolder).removeAgentCardUpdateTask("agentName", "1.0.0");
    }
    
    @Test
    void unsubscribeAgentCardWithRemainingListeners()
        throws NoSuchFieldException, IllegalAccessException, NacosException {
        injectMocks();
        when(aiChangeNotifier.isAgentCardSubscribed("agentName", "1.0.0")).thenReturn(true);
        AbstractNacosAgentCardListener listener =
            Mockito.mock(AbstractNacosAgentCardListener.class);
        nacosAiService.unsubscribeAgentCard("agentName", "1.0.0", listener);
        verify(aiChangeNotifier).deregisterListener(eq("agentName"), eq("1.0.0"),
            any(AgentCardListenerInvoker.class));
        verify(grpcClient, never()).unsubscribeAgentCard("agentName", "1.0.0");
    }
    
    @Test
    void unsubscribeAgentCardWithNullListener()
        throws NoSuchFieldException, IllegalAccessException, NacosException {
        injectMocks();
        nacosAiService.unsubscribeAgentCard("agentName", "1.0.0", null);
        verify(aiChangeNotifier, never()).deregisterListener(eq("agentName"), eq("1.0.0"),
            any(AgentCardListenerInvoker.class));
        verify(grpcClient, never()).unsubscribeAgentCard("agentName", "1.0.0");
    }
    
    @Test
    void unsubscribeAgentCardWithBlankName() {
        assertThrows(NacosApiException.class,
            () -> nacosAiService.unsubscribeAgentCard("", null, null));
    }
    
    @Test
    void downloadSkillZip() throws NoSuchFieldException, IllegalAccessException, NacosException {
        injectMocks();
        byte[] zipBytes = new byte[] {1, 2, 3};
        when(httpProxy.downloadSkillZip("skillName", null, null)).thenReturn(zipBytes);
        assertEquals(zipBytes, nacosAiService.downloadSkillZip("skillName"));
    }
    
    @Test
    void downloadSkillZipWithBlankName() {
        assertThrows(NacosApiException.class, () -> nacosAiService.downloadSkillZip(""));
    }
    
    @Test
    void downloadSkillZipByVersion()
        throws NoSuchFieldException, IllegalAccessException, NacosException {
        injectMocks();
        byte[] zipBytes = new byte[] {4, 5, 6};
        when(httpProxy.downloadSkillZip("skillName", "1.0.0", null)).thenReturn(zipBytes);
        assertEquals(zipBytes, nacosAiService.downloadSkillZipByVersion("skillName", "1.0.0"));
    }
    
    @Test
    void downloadSkillZipByVersionWithBlankName() {
        assertThrows(NacosApiException.class,
            () -> nacosAiService.downloadSkillZipByVersion("", "1.0.0"));
    }
    
    @Test
    void downloadSkillZipByLabel()
        throws NoSuchFieldException, IllegalAccessException, NacosException {
        injectMocks();
        byte[] zipBytes = new byte[] {7, 8, 9};
        when(httpProxy.downloadSkillZip("skillName", null, "stable")).thenReturn(zipBytes);
        assertEquals(zipBytes, nacosAiService.downloadSkillZipByLabel("skillName", "stable"));
    }
    
    @Test
    void downloadSkillZipByLabelWithBlankName() {
        assertThrows(NacosApiException.class,
            () -> nacosAiService.downloadSkillZipByLabel("", "stable"));
    }
    
    @Test
    void loadAgentSpec() throws NoSuchFieldException, IllegalAccessException, NacosException {
        injectMocks();
        AgentSpec expected = new AgentSpec();
        when(agentSpecCacheHolder.queryAgentSpec("specName")).thenReturn(expected);
        assertEquals(expected, nacosAiService.loadAgentSpec("specName"));
    }
    
    @Test
    void loadAgentSpecWithBlankName() {
        assertThrows(NacosApiException.class, () -> nacosAiService.loadAgentSpec(""));
    }
    
    @Test
    void subscribeAgentSpec() throws NoSuchFieldException, IllegalAccessException, NacosException {
        injectMocks();
        AbstractNacosAgentSpecListener listener =
            Mockito.mock(AbstractNacosAgentSpecListener.class);
        AgentSpec expected = new AgentSpec();
        when(agentSpecCacheHolder.subscribeAgentSpec("specName")).thenReturn(expected);
        AgentSpec actual = nacosAiService.subscribeAgentSpec("specName", listener);
        assertEquals(expected, actual);
        verify(aiChangeNotifier).registerListener(eq("specName"),
            any(AgentSpecListenerInvoker.class));
        verify(listener).onEvent(any(NacosAgentSpecEvent.class));
    }
    
    @Test
    void subscribeAgentSpecWithBlankName() {
        assertThrows(NacosApiException.class,
            () -> nacosAiService.subscribeAgentSpec("", null));
    }
    
    @Test
    void subscribeAgentSpecWithNullListener() {
        assertThrows(NacosApiException.class,
            () -> nacosAiService.subscribeAgentSpec("specName", null));
    }
    
    @Test
    void unsubscribeAgentSpec()
        throws NoSuchFieldException, IllegalAccessException, NacosException {
        injectMocks();
        AbstractNacosAgentSpecListener listener =
            Mockito.mock(AbstractNacosAgentSpecListener.class);
        nacosAiService.unsubscribeAgentSpec("specName", listener);
        verify(aiChangeNotifier).deregisterListener(eq("specName"),
            any(AgentSpecListenerInvoker.class));
        verify(agentSpecCacheHolder).unsubscribeAgentSpec("specName");
    }
    
    @Test
    void unsubscribeAgentSpecWithRemainingListeners()
        throws NoSuchFieldException, IllegalAccessException, NacosException {
        injectMocks();
        when(aiChangeNotifier.isAgentSpecSubscribed("specName")).thenReturn(true);
        AbstractNacosAgentSpecListener listener =
            Mockito.mock(AbstractNacosAgentSpecListener.class);
        nacosAiService.unsubscribeAgentSpec("specName", listener);
        verify(aiChangeNotifier).deregisterListener(eq("specName"),
            any(AgentSpecListenerInvoker.class));
        verify(agentSpecCacheHolder, never()).unsubscribeAgentSpec("specName");
    }
    
    @Test
    void unsubscribeAgentSpecWithNullListener()
        throws NoSuchFieldException, IllegalAccessException, NacosException {
        injectMocks();
        nacosAiService.unsubscribeAgentSpec("specName", null);
        verify(aiChangeNotifier, never()).deregisterListener(eq("specName"),
            any(AgentSpecListenerInvoker.class));
        verify(agentSpecCacheHolder, never()).unsubscribeAgentSpec("specName");
    }
    
    @Test
    void unsubscribeAgentSpecWithBlankName() {
        assertThrows(NacosApiException.class,
            () -> nacosAiService.unsubscribeAgentSpec("", null));
    }
    
    @Test
    void getPrompt() throws NoSuchFieldException, IllegalAccessException, NacosException {
        injectMocks();
        Prompt expected = new Prompt("p1", "1.0.0", "tpl");
        when(aiClientProxy.queryPrompt("p1", null, null, null)).thenReturn(expected);
        assertEquals(expected, nacosAiService.getPrompt("p1"));
    }
    
    @Test
    void getPromptWithBlankKey() {
        assertThrows(NacosApiException.class, () -> nacosAiService.getPrompt(""));
    }
    
    @Test
    void getPromptByVersion()
        throws NoSuchFieldException, IllegalAccessException, NacosException {
        injectMocks();
        Prompt expected = new Prompt("p1", "1.0.0", "tpl");
        when(aiClientProxy.queryPrompt("p1", "1.0.0", null, null)).thenReturn(expected);
        assertEquals(expected, nacosAiService.getPromptByVersion("p1", "1.0.0"));
    }
    
    @Test
    void getPromptByVersionWithBlankVersion()
        throws NoSuchFieldException, IllegalAccessException, NacosException {
        injectMocks();
        Prompt expected = new Prompt("p1", "1.0.0", "tpl");
        when(aiClientProxy.queryPrompt("p1", null, null, null)).thenReturn(expected);
        assertEquals(expected, nacosAiService.getPromptByVersion("p1", ""));
    }
    
    @Test
    void getPromptByVersionWithBlankKey() {
        assertThrows(NacosApiException.class, () -> nacosAiService.getPromptByVersion("", "1.0.0"));
    }
    
    @Test
    void getPromptByLabel() throws NoSuchFieldException, IllegalAccessException, NacosException {
        injectMocks();
        Prompt expected = new Prompt("p1", "1.0.0", "tpl");
        when(aiClientProxy.queryPrompt("p1", null, "prod", null)).thenReturn(expected);
        assertEquals(expected, nacosAiService.getPromptByLabel("p1", "prod"));
    }
    
    @Test
    void getPromptByLabelWithBlankKey() {
        assertThrows(NacosApiException.class, () -> nacosAiService.getPromptByLabel("", "prod"));
    }
    
    @Test
    void getPromptByLabelWithBlankLabel() {
        assertThrows(NacosApiException.class, () -> nacosAiService.getPromptByLabel("p1", ""));
    }
    
    @Test
    void subscribePrompt() throws NoSuchFieldException, IllegalAccessException, NacosException {
        injectMocks();
        AbstractNacosPromptListener listener = Mockito.mock(AbstractNacosPromptListener.class);
        Prompt expected = new Prompt("p1", "1.0.0", "tpl");
        when(promptCacheHolder.subscribePrompt("p1", "1.0.0", null)).thenReturn(expected);
        Prompt actual = nacosAiService.subscribePrompt("p1", "1.0.0", null, listener);
        assertEquals(expected, actual);
        verify(aiChangeNotifier).registerListener(eq("p1"), eq("1.0.0"), isNull(),
            any(PromptListenerInvoker.class));
        verify(listener).onEvent(any(NacosPromptEvent.class));
    }
    
    @Test
    void subscribePromptWithBlankKey() {
        assertThrows(NacosApiException.class,
            () -> nacosAiService.subscribePrompt("", null, null, null));
    }
    
    @Test
    void subscribePromptWithNullListener() {
        assertThrows(NacosApiException.class,
            () -> nacosAiService.subscribePrompt("p1", null, null, null));
    }
    
    @Test
    void subscribePromptWithNullResult()
        throws NoSuchFieldException, IllegalAccessException, NacosException {
        injectMocks();
        AbstractNacosPromptListener listener = Mockito.mock(AbstractNacosPromptListener.class);
        when(promptCacheHolder.subscribePrompt("p1", "1.0.0", null)).thenReturn(null);
        Prompt actual = nacosAiService.subscribePrompt("p1", "1.0.0", null, listener);
        assertNull(actual);
        verify(listener, never()).onEvent(any(NacosPromptEvent.class));
    }
    
    @Test
    void unsubscribePrompt() throws NoSuchFieldException, IllegalAccessException, NacosException {
        injectMocks();
        AbstractNacosPromptListener listener = Mockito.mock(AbstractNacosPromptListener.class);
        nacosAiService.unsubscribePrompt("p1", "1.0.0", null, listener);
        verify(aiChangeNotifier).deregisterListener(eq("p1"), eq("1.0.0"), isNull(),
            any(PromptListenerInvoker.class));
        verify(promptCacheHolder).unsubscribePrompt("p1", "1.0.0", null);
    }
    
    @Test
    void unsubscribePromptWithRemainingListeners()
        throws NoSuchFieldException, IllegalAccessException, NacosException {
        injectMocks();
        when(aiChangeNotifier.isPromptSubscribed("p1", "1.0.0", null)).thenReturn(true);
        AbstractNacosPromptListener listener = Mockito.mock(AbstractNacosPromptListener.class);
        nacosAiService.unsubscribePrompt("p1", "1.0.0", null, listener);
        verify(aiChangeNotifier).deregisterListener(eq("p1"), eq("1.0.0"), isNull(),
            any(PromptListenerInvoker.class));
        verify(promptCacheHolder, never()).unsubscribePrompt("p1", "1.0.0", null);
    }
    
    @Test
    void unsubscribePromptWithNullListener()
        throws NoSuchFieldException, IllegalAccessException, NacosException {
        injectMocks();
        nacosAiService.unsubscribePrompt("p1", "1.0.0", null, null);
        verify(aiChangeNotifier, never()).deregisterListener(eq("p1"), eq("1.0.0"), isNull(),
            any(PromptListenerInvoker.class));
        verify(promptCacheHolder, never()).unsubscribePrompt("p1", "1.0.0", null);
    }
    
    @Test
    void unsubscribePromptWithBlankKey() {
        assertThrows(NacosApiException.class,
            () -> nacosAiService.unsubscribePrompt("", null, null, null));
    }
    
    @Test
    void shutdownInvokesAllChildShutdowns()
        throws NoSuchFieldException, IllegalAccessException, NacosException {
        injectMocks();
        nacosAiService.shutdown();
        nacosAiService.shutdown();
        verify(grpcClient).shutdown();
        verify(httpProxy).shutdown();
        verify(agentDiscoveryCacheHolder).shutdown();
        verify(agentEndpointPublicationManager).shutdown();
        verify(mcpEndpointPublicationManager).shutdown();
        verify(httpPublicationCoordinator).shutdown();
        verify(mcpServerCacheHolder).shutdown();
        verify(agentCardCacheHolder).shutdown();
        verify(promptCacheHolder).shutdown();
        verify(agentSpecCacheHolder).shutdown();
        verify(skillCacheHolder).shutdown();
        // null out so AfterEach doesn't run shutdown again
        nacosAiService = null;
    }
    
    @Test
    void publishAgentCopiesCallerRequestAndDelegates() throws Exception {
        injectMocks();
        AgentPublishRequest source = new AgentPublishRequest();
        source.setAgentName("agent-a");
        source.setVersion("1.0.0");
        source.setCallInterfaces(Collections.singletonList(new AgentCallInterface()));
        source.setTags(new ArrayList<String>(Collections.singletonList("assistant")));
        AgentVersionDetail expected = new AgentVersionDetail();
        when(agentTransportRouter.publishAgent(any(AgentPublishRequest.class)))
            .thenReturn(expected);
        
        assertEquals(expected, nacosAiService.agent().publishAgent(source));
        ArgumentCaptor<AgentPublishRequest> request =
            ArgumentCaptor.forClass(AgentPublishRequest.class);
        verify(agentTransportRouter).publishAgent(request.capture());
        assertNotNull(request.getValue());
        assertEquals("assistant", request.getValue().getTags().get(0));
        source.getTags().clear();
        assertEquals("assistant", request.getValue().getTags().get(0));
    }
    
    @Test
    void agentSearchAndDiscoverBindNamespaceAndDelegate() throws Exception {
        injectMocks();
        Page<AgentSummary> page = new Page<AgentSummary>();
        when(agentTransportRouter.searchAgents(eq(Constants.DEFAULT_NAMESPACE_ID),
            any(AgentSearchRequest.class))).thenReturn(page);
        AgentDiscoveryResult discoveryResult = new AgentDiscoveryResult();
        when(agentTransportRouter.discoverAgent(any(AgentDiscoveryRequest.class)))
            .thenReturn(discoveryResult);
        AgentSearchRequest search = new AgentSearchRequest();
        AgentReference reference = new AgentReference();
        reference.setAgentName("agent-a");
        
        assertEquals(page, nacosAiService.agent().searchAgents(search));
        assertEquals(discoveryResult, nacosAiService.agent().discoverAgent(reference));
        
        ArgumentCaptor<AgentSearchRequest> searchCaptor =
            ArgumentCaptor.forClass(AgentSearchRequest.class);
        verify(agentTransportRouter).searchAgents(eq(Constants.DEFAULT_NAMESPACE_ID),
            searchCaptor.capture());
        assertEquals(search.getAgentNameContains(), searchCaptor.getValue().getAgentNameContains());
        assertNotSame(search, searchCaptor.getValue());
        ArgumentCaptor<AgentDiscoveryRequest> discoveryCaptor =
            ArgumentCaptor.forClass(AgentDiscoveryRequest.class);
        verify(agentTransportRouter).discoverAgent(discoveryCaptor.capture());
        assertEquals(Constants.DEFAULT_NAMESPACE_ID,
            discoveryCaptor.getValue().getNamespaceId());
        assertEquals("agent-a",
            discoveryCaptor.getValue().getReference().getAgentName());
    }
    
    @Test
    void agentPollingSubscriptionDelegatesExactReferenceFilterAndListener() throws Exception {
        injectMocks();
        AgentReference reference = new AgentReference();
        reference.setAgentName("agent-a");
        AgentDiscoveryFilter filter = new AgentDiscoveryFilter();
        AbstractNacosAgentDiscoveryListener listener =
            new AbstractNacosAgentDiscoveryListener() {
                
                @Override
                public void onEvent(NacosAgentDiscoveryEvent event) {
                }
            };
        nacosAiService.agent().subscribeAgent(reference, filter, listener);
        nacosAiService.agent().unsubscribeAgent(reference, filter, listener);
        
        verify(agentDiscoveryCacheHolder).subscribeAndNotify(reference, filter, listener);
        verify(agentDiscoveryCacheHolder).unsubscribe(reference, filter, listener);
    }
    
    @Test
    @SuppressWarnings("unchecked")
    void completeAgentEndpointOperationsBindNamespaceBeforeDelegating() throws Exception {
        injectMocks();
        AgentEndpointRegistrationBatch registration = new AgentEndpointRegistrationBatch();
        registration.setAgentName("agent-a");
        registration.setRuntimeVersion("1.0.0");
        registration.setProtocol("a2a");
        registration.setEndpoints(Collections.emptyList());
        assertThrows(NacosException.class,
            () -> nacosAiService.agent().registerAgentEndpoints(registration));
        assertThrows(NacosException.class, () -> nacosAiService.agent()
            .deregisterAgentEndpoints("agent-a", "a2a", Collections.emptyList()));
        registration.setEndpoints(Collections.singletonList(endpoint("http://host/a")));
        List<Endpoint> removals = Collections.singletonList(endpoint("http://host/a"));
        nacosAiService.agent().registerAgentEndpoints(registration);
        nacosAiService.agent().deregisterAgentEndpoints("agent-a", "a2a", removals);
        ArgumentCaptor<AgentEndpointRegistrationBatch> registrationCaptor =
            ArgumentCaptor.forClass(AgentEndpointRegistrationBatch.class);
        verify(agentEndpointPublicationManager).register(eq(Constants.DEFAULT_NAMESPACE_ID),
            registrationCaptor.capture());
        ArgumentCaptor<List<Endpoint>> deregistrationCaptor = ArgumentCaptor.forClass(List.class);
        verify(agentEndpointPublicationManager).deregister(eq(Constants.DEFAULT_NAMESPACE_ID),
            eq("agent-a"), eq("a2a"), deregistrationCaptor.capture());
        assertNotSame(registration.getEndpoints(), registrationCaptor.getValue().getEndpoints());
        assertNotSame(removals, deregistrationCaptor.getValue());
        assertNotSame(removals.get(0), deregistrationCaptor.getValue().get(0));
    }
    
    @Test
    void constructorHttpTransportMode() throws NacosException {
        Properties properties = new Properties();
        properties.put(PropertyKeyConst.SERVER_ADDR, "127.0.0.1");
        properties.put(com.alibaba.nacos.api.ai.constant.AiConstants.AI_TRANSPORT_MODE,
            com.alibaba.nacos.api.ai.constant.AiConstants.AI_TRANSPORT_MODE_HTTP);
        NacosAiService aiService = null;
        int grpcClientIndex = grpcClientConstruction.constructed().size();
        try {
            aiService = new NacosAiService(properties);
            properties.setProperty(AiConstants.AI_PROMPT_TRANSPORT_MODE, "grpc");
            aiService.prompt().getPrompt("http-prompt");
            verify(httpProxyConstruction.constructed().get(grpcClientIndex))
                .queryPrompt("http-prompt", null, null, null);
            verify(grpcClientConstruction.constructed().get(grpcClientIndex), never()).start(any(),
                any());
            // A resolver fixed to legacy keeps gRPC even in HTTP mode; getters remain inert.
            aiService.agent().getAgentCard("a2a");
            aiService.getAgentCard("a2a");
            verify(grpcClientConstruction.constructed().get(grpcClientIndex)).start(any(), any());
            verify(grpcClientConstruction.constructed().get(grpcClientIndex), Mockito.times(2))
                .getAgentCard("a2a", "", "");
        } finally {
            if (aiService != null) {
                aiService.shutdown();
            }
        }
    }
    
    @Test
    void constructorAutoTransportStartsGrpcSynchronously() throws NacosException {
        Properties properties = new Properties();
        properties.put(PropertyKeyConst.SERVER_ADDR, "127.0.0.1");
        properties.put(AiConstants.AI_TRANSPORT_MODE, AiConstants.AI_TRANSPORT_MODE_AUTO);
        int grpcClientIndex = grpcClientConstruction.constructed().size();
        NacosAiService service = null;
        try {
            service = new NacosAiService(properties);
            verify(grpcClientConstruction.constructed().get(grpcClientIndex))
                .start(any(), any());
        } finally {
            if (service != null) {
                service.shutdown();
            }
        }
    }
    
    @Test
    void resourceOverridesInheritGlobalAndRejectEveryInvalidExplicitValue() throws Exception {
        String[] keys = {AiConstants.AI_MCP_TRANSPORT_MODE, AiConstants.AI_AGENT_TRANSPORT_MODE,
            AiConstants.AI_PROMPT_TRANSPORT_MODE, AiConstants.AI_SKILL_TRANSPORT_MODE,
            AiConstants.AI_AGENT_SPEC_TRANSPORT_MODE};
        for (String key : keys) {
            NacosClientProperties properties =
                NacosClientProperties.PROTOTYPE.derive(new Properties());
            assertEquals(AgentTransportMode.HTTP,
                NacosAiService.resolveResourceTransportMode(properties, key,
                    AgentTransportMode.HTTP));
            for (AgentTransportMode mode : AgentTransportMode.values()) {
                properties.setProperty(key, mode.getValue().toUpperCase(java.util.Locale.ROOT));
                assertEquals(mode, NacosAiService.resolveResourceTransportMode(properties, key,
                    AgentTransportMode.HTTP));
            }
            for (String value : new String[] {"", " ", " grpc ", "unknown"}) {
                Properties invalid = new Properties();
                invalid.setProperty(PropertyKeyConst.SERVER_ADDR, "127.0.0.1");
                invalid.setProperty(key, value);
                int count = grpcClientConstruction.constructed().size();
                NacosApiException failure =
                    assertThrows(NacosApiException.class, () -> new NacosAiService(invalid));
                assertEquals(NacosException.INVALID_PARAM, failure.getErrCode());
                assertTrue(failure.getErrMsg().contains(key));
                assertEquals(count, grpcClientConstruction.constructed().size());
            }
        }
        Properties invalidGlobal = new Properties();
        invalidGlobal.setProperty(AiConstants.AI_TRANSPORT_MODE, "invalid");
        for (String key : keys) {
            invalidGlobal.setProperty(key, "http");
        }
        assertThrows(NacosApiException.class, () -> new NacosAiService(invalidGlobal));
    }
    
    @Test
    void onlyHttpCapableResourcesDoNotStartGrpcForRequestedGrpc() throws Exception {
        Properties properties = new Properties();
        properties.setProperty(PropertyKeyConst.SERVER_ADDR, "127.0.0.1");
        properties.setProperty(AiConstants.AI_TRANSPORT_MODE, "http");
        properties.setProperty(AiConstants.AI_SKILL_TRANSPORT_MODE, "grpc");
        properties.setProperty(AiConstants.AI_AGENT_SPEC_TRANSPORT_MODE, "grpc");
        int count = grpcClientConstruction.constructed().size();
        NacosAiService service = new NacosAiService(properties);
        try {
            verify(grpcClientConstruction.constructed().get(count), never()).start(any(), any());
        } finally {
            service.shutdown();
        }
    }
    
    @Test
    void resourceOverridesChooseIndependentBindingsAndRemainFrozen() throws Exception {
        for (String global : new String[] {"grpc", "http"}) {
            String override = "grpc".equals(global) ? "http" : "grpc";
            Properties properties = new Properties();
            properties.setProperty(PropertyKeyConst.SERVER_ADDR, "127.0.0.1");
            properties.setProperty(AiConstants.AI_TRANSPORT_MODE, global);
            properties.setProperty(AiConstants.AI_AGENT_TRANSPORT_MODE, override);
            properties.setProperty(AiConstants.AI_PROMPT_TRANSPORT_MODE, override);
            int index = grpcClientConstruction.constructed().size();
            NacosAiService service = new NacosAiService(properties);
            try {
                AiGrpcClient grpc = grpcClientConstruction.constructed().get(index);
                AiHttpClientProxy http = httpProxyConstruction.constructed().get(index);
                properties.setProperty(AiConstants.AI_TRANSPORT_MODE, override);
                properties.setProperty(AiConstants.AI_AGENT_TRANSPORT_MODE, global);
                service.mcp().getMcpServer("mcp", "1.0.0");
                service.agent().searchAgents(new AgentSearchRequest());
                service.prompt().getPrompt("prompt");
                if ("grpc".equals(global)) {
                    verify(grpc).queryMcpServer("mcp", "1.0.0");
                    verify(http).searchAgents(eq(Constants.DEFAULT_NAMESPACE_ID), any());
                    verify(http).queryPrompt("prompt", null, null, null);
                    verify(http, never()).queryMcpServer(any(), any());
                    verify(grpc, never()).searchAgents(eq(Constants.DEFAULT_NAMESPACE_ID), any());
                } else {
                    verify(http).queryMcpServer("mcp", "1.0.0");
                    verify(grpc).searchAgents(eq(Constants.DEFAULT_NAMESPACE_ID), any());
                    verify(grpc).queryPrompt("prompt", null, null, null);
                    verify(grpc, never()).queryMcpServer(any(), any());
                    verify(http, never()).searchAgents(eq(Constants.DEFAULT_NAMESPACE_ID), any());
                }
                verify(grpc).start(any(), any());
            } finally {
                service.shutdown();
            }
        }
    }
    
    @Test
    void mcpReleaseWithResourcesDelegatesWithoutCreatingDraft() throws Exception {
        injectMocks();
        McpServerBasicInfo server = new McpServerBasicInfo();
        server.setName("mcp");
        ServerVersionDetail version = new ServerVersionDetail();
        version.setVersion("1.0.0");
        server.setVersionDetail(version);
        McpToolSpecification tools = new McpToolSpecification();
        McpResourceSpecification resources = new McpResourceSpecification();
        McpEndpointSpec endpoint = new McpEndpointSpec();
        when(mcpTransportRouter.releaseMcpServer(server, tools, resources, endpoint, false))
            .thenReturn("mcp-id");
        
        assertEquals("mcp-id", nacosAiService.releaseMcpServer(server, tools, resources, endpoint));
        verify(mcpTransportRouter).releaseMcpServer(server, tools, resources, endpoint, false);
    }
    
    @ParameterizedTest
    @ValueSource(ints = {404, 403})
    void mcpSubscriptionTreatsOnlyNotFoundAsAbsent(int code) throws Exception {
        injectMocks();
        AbstractNacosMcpServerListener listener =
            Mockito.mock(AbstractNacosMcpServerListener.class);
        NacosException failure = new NacosException(code, "query failed");
        when(mcpTransportRouter.queryMcpServer("mcp", "1.0.0")).thenThrow(failure);
        
        if (code == NacosException.NOT_FOUND) {
            when(aiChangeNotifier.isMcpServerSubscribed("mcp", "1.0.0")).thenReturn(true);
            assertNull(nacosAiService.mcp().subscribeMcpServer("mcp", "1.0.0", listener));
            verify(mcpServerCacheHolder).addMcpServerUpdateTask("mcp", "1.0.0");
        } else {
            assertSame(failure, assertThrows(NacosException.class,
                () -> nacosAiService.mcp().subscribeMcpServer("mcp", "1.0.0", listener)));
            verify(mcpServerCacheHolder, never()).addMcpServerUpdateTask("mcp", "1.0.0");
        }
        verify(aiChangeNotifier).registerListener(eq("mcp"), eq("1.0.0"),
            any(McpServerListenerInvoker.class));
        verifyNoInteractions(listener);
    }
    
    @ParameterizedTest
    @CsvSource({"false, false", "false, true", "true, false", "true, true"})
    void skillSubscriptionPreservesInitialResultThroughBothEntryPoints(boolean resourceEntry,
        boolean hasInitialResult) throws Exception {
        injectMocks();
        SkillService service = resourceEntry ? nacosAiService.skill() : nacosAiService;
        AbstractNacosSkillListener listener = Mockito.mock(AbstractNacosSkillListener.class);
        byte[] zip = hasInitialResult ? new byte[] {1, 2, 3} : null;
        SkillQueryResponse response = hasInitialResult
            ? new SkillQueryResponse(zip, "md5-1", "1.0.0") : null;
        when(skillCacheHolder.subscribeSkillWithResponse("skill", "1.0.0", "stable"))
            .thenReturn(response);
        
        assertSame(zip, service.subscribeSkill("skill", "1.0.0", "stable", listener));
        verify(aiChangeNotifier).registerListener(eq("skill"), eq("1.0.0"), eq("stable"),
            any(SkillListenerInvoker.class));
        if (hasInitialResult) {
            ArgumentCaptor<NacosSkillEvent> event = ArgumentCaptor.forClass(NacosSkillEvent.class);
            verify(listener).onEvent(event.capture());
            assertEquals("skill", event.getValue().getSkillName());
            assertSame(zip, event.getValue().getZipBytes());
            assertEquals("md5-1", event.getValue().getMd5());
            assertEquals("1.0.0", event.getValue().getResolvedVersion());
        } else {
            verifyNoInteractions(listener);
        }
    }
    
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void skillSubscriptionValidationIsIdenticalThroughBothEntryPoints(boolean resourceEntry)
        throws Exception {
        injectMocks();
        SkillService service = resourceEntry ? nacosAiService.skill() : nacosAiService;
        AbstractNacosSkillListener listener = Mockito.mock(AbstractNacosSkillListener.class);
        assertEquals(NacosException.INVALID_PARAM, assertThrows(NacosApiException.class,
            () -> service.subscribeSkill(" ", null, null, listener)).getErrCode());
        assertEquals(NacosException.INVALID_PARAM, assertThrows(NacosApiException.class,
            () -> service.subscribeSkill("skill", null, null, null)).getErrCode());
        assertEquals(NacosException.INVALID_PARAM, assertThrows(NacosApiException.class,
            () -> service.unsubscribeSkill(" ", null, null, listener)).getErrCode());
        service.unsubscribeSkill("skill", null, null, null);
        verifyNoInteractions(aiChangeNotifier, skillCacheHolder, listener);
    }
    
    @ParameterizedTest
    @CsvSource({"false, false", "false, true", "true, false", "true, true"})
    void skillUnsubscriptionRetainsCacheUntilLastListenerThroughBothEntryPoints(
        boolean resourceEntry,
        boolean remainingListeners) throws Exception {
        injectMocks();
        SkillService service = resourceEntry ? nacosAiService.skill() : nacosAiService;
        AbstractNacosSkillListener listener = Mockito.mock(AbstractNacosSkillListener.class);
        when(aiChangeNotifier.isSkillSubscribed("skill", "1.0.0", "stable"))
            .thenReturn(remainingListeners);
        
        service.unsubscribeSkill("skill", "1.0.0", "stable", listener);
        verify(aiChangeNotifier).deregisterListener(eq("skill"), eq("1.0.0"), eq("stable"),
            any(SkillListenerInvoker.class));
        if (remainingListeners) {
            verify(skillCacheHolder, never()).unsubscribeSkill("skill", "1.0.0", "stable");
        } else {
            verify(skillCacheHolder).unsubscribeSkill("skill", "1.0.0", "stable");
        }
    }
    
    @Test
    void subscriptionsDoNotRepeatAnEventDeliveredBeforeInitialReadReturns() throws Exception {
        injectMocks();
        McpServerDetailInfo mcp = new McpServerDetailInfo();
        AgentCardDetailInfo card = new AgentCardDetailInfo();
        AgentSpec spec = new AgentSpec();
        Prompt prompt = new Prompt("prompt", "1.0.0", "template");
        byte[] zip = {1, 2, 3};
        NacosMcpServerEvent mcpEvent = new NacosMcpServerEvent(mcp);
        NacosAgentCardEvent cardEvent = new NacosAgentCardEvent(card);
        NacosAgentSpecEvent specEvent = new NacosAgentSpecEvent("spec", spec);
        NacosPromptEvent promptEvent = new NacosPromptEvent("prompt", prompt);
        NacosSkillEvent skillEvent = new NacosSkillEvent("skill", zip, null, null);
        doAnswer(call -> {
            call.getArgument(2, McpServerListenerInvoker.class).invoke(mcpEvent);
            return null;
        }).when(aiChangeNotifier).registerListener(eq("mcp"), eq("1.0.0"),
            any(McpServerListenerInvoker.class));
        doAnswer(call -> {
            call.getArgument(2, AgentCardListenerInvoker.class).invoke(cardEvent);
            return null;
        }).when(aiChangeNotifier).registerListener(eq("agent"), eq("1.0.0"),
            any(AgentCardListenerInvoker.class));
        doAnswer(call -> {
            call.getArgument(1, AgentSpecListenerInvoker.class).invoke(specEvent);
            return null;
        }).when(aiChangeNotifier).registerListener(eq("spec"), any(AgentSpecListenerInvoker.class));
        doAnswer(call -> {
            call.getArgument(3, PromptListenerInvoker.class).invoke(promptEvent);
            return null;
        }).when(aiChangeNotifier).registerListener(eq("prompt"), eq("1.0.0"), isNull(),
            any(PromptListenerInvoker.class));
        doAnswer(call -> {
            call.getArgument(3, SkillListenerInvoker.class).invoke(skillEvent);
            return null;
        }).when(aiChangeNotifier).registerListener(eq("skill"), eq("1.0.0"), isNull(),
            any(SkillListenerInvoker.class));
        when(mcpServerCacheHolder.getMcpServer("mcp", "1.0.0")).thenReturn(mcp);
        when(grpcClient.subscribeAgentCard("agent", "1.0.0")).thenReturn(card);
        when(agentSpecCacheHolder.subscribeAgentSpec("spec")).thenReturn(spec);
        when(promptCacheHolder.subscribePrompt("prompt", "1.0.0", null)).thenReturn(prompt);
        when(skillCacheHolder.subscribeSkillWithResponse("skill", "1.0.0", null))
            .thenReturn(new SkillQueryResponse(zip, "md5-1", "1.0.0"));
        
        AbstractNacosMcpServerListener mcpListener =
            Mockito.mock(AbstractNacosMcpServerListener.class);
        AbstractNacosAgentCardListener cardListener =
            Mockito.mock(AbstractNacosAgentCardListener.class);
        AbstractNacosAgentSpecListener specListener =
            Mockito.mock(AbstractNacosAgentSpecListener.class);
        AbstractNacosPromptListener promptListener =
            Mockito.mock(AbstractNacosPromptListener.class);
        AbstractNacosSkillListener skillListener = Mockito.mock(AbstractNacosSkillListener.class);
        assertSame(mcp, nacosAiService.mcp().subscribeMcpServer("mcp", "1.0.0", mcpListener));
        assertSame(card, nacosAiService.agent().subscribeAgentCard("agent", "1.0.0", cardListener));
        assertSame(spec, nacosAiService.agentSpec().subscribeAgentSpec("spec", specListener));
        assertSame(prompt,
            nacosAiService.prompt().subscribePrompt("prompt", "1.0.0", null, promptListener));
        assertSame(zip,
            nacosAiService.skill().subscribeSkill("skill", "1.0.0", null, skillListener));
        
        verify(mcpListener).onEvent(any(NacosMcpServerEvent.class));
        verify(cardListener).onEvent(any(NacosAgentCardEvent.class));
        verify(specListener).onEvent(any(NacosAgentSpecEvent.class));
        verify(promptListener).onEvent(any(NacosPromptEvent.class));
        verify(skillListener).onEvent(any(NacosSkillEvent.class));
        verifyNoInteractions(mcpTransportRouter);
    }
    
    @Test
    void absentAgentAndAgentSpecKeepSubscriptionWithoutInitialEvent() throws Exception {
        injectMocks();
        AbstractNacosAgentCardListener cardListener =
            Mockito.mock(AbstractNacosAgentCardListener.class);
        AbstractNacosAgentSpecListener specListener =
            Mockito.mock(AbstractNacosAgentSpecListener.class);
        
        assertNull(nacosAiService.agent().subscribeAgentCard("agent", "1.0.0", cardListener));
        assertNull(nacosAiService.agentSpec().subscribeAgentSpec("spec", specListener));
        verify(aiChangeNotifier).registerListener(eq("agent"), eq("1.0.0"),
            any(AgentCardListenerInvoker.class));
        verify(aiChangeNotifier).registerListener(eq("spec"), any(AgentSpecListenerInvoker.class));
        verifyNoInteractions(cardListener, specListener);
    }
    
    private void injectMocks() throws NoSuchFieldException, IllegalAccessException {
        injectMocks(aiChangeNotifier);
    }
    
    private void injectMocks(AiChangeNotifier notifier)
        throws NoSuchFieldException, IllegalAccessException {
        try {
            lenient().when(grpcTransport.requireGrpcClient()).thenReturn(grpcClient);
        } catch (NacosException e) {
            throw new IllegalStateException(e);
        }
        Field field = NacosAiService.class.getDeclaredField("grpcClient");
        field.setAccessible(true);
        final AiGrpcClient autoBuildGrpcClient = (AiGrpcClient) field.get(nacosAiService);
        field.set(nacosAiService, grpcClient);
        field = NacosAiService.class.getDeclaredField("httpProxy");
        field.setAccessible(true);
        final AiHttpClientProxy autoBuildHttpProxy = (AiHttpClientProxy) field.get(nacosAiService);
        field.set(nacosAiService, httpProxy);
        field = NacosAiService.class.getDeclaredField("aiClientProxy");
        field.setAccessible(true);
        field.set(nacosAiService, aiClientProxy);
        field = NacosAiService.class.getDeclaredField("grpcTransport");
        field.setAccessible(true);
        field.set(nacosAiService, grpcTransport);
        field = NacosAiService.class.getDeclaredField("httpTransport");
        field.setAccessible(true);
        field.set(nacosAiService, httpTransport);
        field = NacosAiService.class.getDeclaredField("agentTransportRouter");
        field.setAccessible(true);
        field.set(nacosAiService, agentTransportRouter);
        field = NacosAiService.class.getDeclaredField("mcpTransportRouter");
        field.setAccessible(true);
        field.set(nacosAiService, mcpTransportRouter);
        field = NacosAiService.class.getDeclaredField("mcpServerCacheHolder");
        field.setAccessible(true);
        NacosMcpServerCacheHolder autoBuildCacheHolder =
            (NacosMcpServerCacheHolder) field.get(nacosAiService);
        field.set(nacosAiService, mcpServerCacheHolder);
        field = NacosAiService.class.getDeclaredField("agentCardCacheHolder");
        field.setAccessible(true);
        NacosAgentCardCacheHolder autoBuildAgentCacheHolder =
            (NacosAgentCardCacheHolder) field.get(nacosAiService);
        field.set(nacosAiService, agentCardCacheHolder);
        field = NacosAiService.class.getDeclaredField("promptCacheHolder");
        field.setAccessible(true);
        NacosPromptCacheHolder autoBuildPromptCacheHolder =
            (NacosPromptCacheHolder) field.get(nacosAiService);
        field.set(nacosAiService, promptCacheHolder);
        field = NacosAiService.class.getDeclaredField("agentSpecCacheHolder");
        field.setAccessible(true);
        NacosAgentSpecCacheHolder autoBuildAgentSpecCacheHolder =
            (NacosAgentSpecCacheHolder) field.get(nacosAiService);
        field.set(nacosAiService, agentSpecCacheHolder);
        field = NacosAiService.class.getDeclaredField("skillCacheHolder");
        field.setAccessible(true);
        NacosSkillCacheHolder autoBuildSkillCacheHolder =
            (NacosSkillCacheHolder) field.get(nacosAiService);
        field.set(nacosAiService, skillCacheHolder);
        field = NacosAiService.class.getDeclaredField("agentDiscoveryCacheHolder");
        field.setAccessible(true);
        NacosAgentDiscoveryCacheHolder autoBuildDiscoveryCacheHolder =
            (NacosAgentDiscoveryCacheHolder) field.get(nacosAiService);
        field.set(nacosAiService, agentDiscoveryCacheHolder);
        field = NacosAiService.class.getDeclaredField("agentEndpointPublicationManager");
        field.setAccessible(true);
        AgentEndpointPublicationManager autoBuildPublicationManager =
            (AgentEndpointPublicationManager) field.get(nacosAiService);
        field.set(nacosAiService, agentEndpointPublicationManager);
        field = NacosAiService.class.getDeclaredField("mcpEndpointPublicationManager");
        field.setAccessible(true);
        McpEndpointPublicationManager autoBuildMcpPublicationManager =
            (McpEndpointPublicationManager) field.get(nacosAiService);
        field.set(nacosAiService, mcpEndpointPublicationManager);
        field = NacosAiService.class.getDeclaredField("httpPublicationCoordinator");
        field.setAccessible(true);
        AiHttpPublicationCoordinator autoBuildHttpPublicationCoordinator =
            (AiHttpPublicationCoordinator) field.get(nacosAiService);
        field.set(nacosAiService, httpPublicationCoordinator);
        field = NacosAiService.class.getDeclaredField("aiChangeNotifier");
        field.setAccessible(true);
        field.set(nacosAiService, notifier);
        try {
            autoBuildGrpcClient.shutdown();
            autoBuildHttpProxy.shutdown();
            autoBuildCacheHolder.shutdown();
            autoBuildAgentCacheHolder.shutdown();
            autoBuildPromptCacheHolder.shutdown();
            autoBuildAgentSpecCacheHolder.shutdown();
            autoBuildSkillCacheHolder.shutdown();
            autoBuildDiscoveryCacheHolder.shutdown();
            autoBuildPublicationManager.shutdown();
            autoBuildMcpPublicationManager.shutdown();
            autoBuildHttpPublicationCoordinator.shutdown();
        } catch (NacosException ignored) {
        }
    }
    
    @ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(AbilityStatus.class)
    void discoveryCapabilityDelegatesWithoutSelectingA2a(AbilityStatus status) throws Exception {
        AgentCapabilityResolver capabilities = capabilityConstruction.constructed().get(0);
        when(capabilities.getDiscoveryCapability()).thenReturn(status);
        assertEquals(status, nacosAiService.getAgentDiscoveryCapability());
        verify(capabilities, never()).useRad();
    }
    
    @Test
    void supportedCapabilityDoesNotBypassMigrationAdmission() throws Exception {
        injectMocks();
        AgentCapabilityResolver capabilities = capabilityConstruction.constructed().get(0);
        when(capabilities.getDiscoveryCapability()).thenReturn(AbilityStatus.SUPPORTED);
        NacosException migration = new NacosException(50105, "AGENT_MIGRATION_IN_PROGRESS");
        when(agentTransportRouter.discoverAgent(any(AgentDiscoveryRequest.class)))
            .thenThrow(migration);
        AgentReference reference = new AgentReference();
        reference.setAgentName("agent");
        assertEquals(AbilityStatus.SUPPORTED, nacosAiService.getAgentDiscoveryCapability());
        assertSame(migration, assertThrows(NacosException.class,
            () -> nacosAiService.agent().discoverAgent(reference)));
        assertEquals(AbilityStatus.SUPPORTED, nacosAiService.getAgentDiscoveryCapability());
        verify(capabilities, never()).useRad();
        verifyNoInteractions(grpcClient);
    }
    
    @Test
    void discoveryCapabilityPreservesFailureAndRejectsAfterShutdown() throws Exception {
        AgentCapabilityResolver capabilities = capabilityConstruction.constructed().get(0);
        NacosException failure = new NacosException(403, "identity rejected");
        when(capabilities.getDiscoveryCapability()).thenThrow(failure);
        assertSame(failure, assertThrows(NacosException.class,
            nacosAiService::getAgentDiscoveryCapability));
        nacosAiService.shutdown();
        Mockito.clearInvocations(capabilities);
        assertEquals(NacosException.CLIENT_DISCONNECT, assertThrows(NacosException.class,
            nacosAiService::getAgentDiscoveryCapability).getErrCode());
        verifyNoInteractions(capabilities);
    }
    
    @Test
    void allLegacySignaturesShareRadAdaptersAcrossBothEntrypoints() throws Exception {
        injectMocks();
        AgentCapabilityResolver capabilities = capabilityConstruction.constructed().get(0);
        when(capabilities.useRad()).thenReturn(true);
        when(capabilities.current()).thenReturn(A2aModeSelector.Mode.RAD);
        A2aRadClientAdapter adapter = Mockito.mock(A2aRadClientAdapter.class);
        A2aRadWatchAdapter watch = Mockito.mock(A2aRadWatchAdapter.class);
        Field adapterField = NacosAiService.class.getDeclaredField("a2aRadClientAdapter");
        adapterField.setAccessible(true);
        adapterField.set(nacosAiService, adapter);
        Field watchField = NacosAiService.class.getDeclaredField("a2aRadWatchAdapter");
        watchField.setAccessible(true);
        watchField.set(nacosAiService, watch);
        AgentCard card = new AgentCard();
        card.setName("agent");
        card.setVersion("1.0.0");
        card.setUrl("http://127.0.0.1:8080");
        card.setProtocolVersion("0.3.0");
        card.setPreferredTransport("JSONRPC");
        AgentEndpoint endpoint = new AgentEndpoint();
        endpoint.setAddress("127.0.0.1");
        endpoint.setPort(8080);
        endpoint.setVersion("1.0.0");
        AbstractNacosAgentCardListener listener =
            Mockito.mock(AbstractNacosAgentCardListener.class);
        AgentCardDetailInfo detail = new AgentCardDetailInfo();
        when(adapter.getAgentCard(any(), any(), any())).thenReturn(detail);
        when(watch.subscribe(any(), any(), eq(listener))).thenReturn(detail);
        for (A2aService entry : Arrays.asList(nacosAiService, nacosAiService.agent())) {
            assertSame(detail, entry.getAgentCard("agent"));
            assertSame(detail, entry.getAgentCard("agent", "1.0.0"));
            assertSame(detail, entry.getAgentCard("agent", "1.0.0", "URL"));
            entry.releaseAgentCard(card);
            entry.releaseAgentCard(card, "URL");
            entry.releaseAgentCard(card, "SERVICE", true);
            entry.registerAgentEndpoint("agent", "1.0.0", "127.0.0.1", 8080);
            entry.registerAgentEndpoint("agent", "1.0.0", "127.0.0.1", 8080, "JSONRPC");
            entry.registerAgentEndpoint("agent", "1.0.0", "127.0.0.1", 8080, "JSONRPC", "/a2a");
            entry.registerAgentEndpoint("agent", "1.0.0", "127.0.0.1", 8080, "JSONRPC", "/a2a",
                true);
            entry.registerAgentEndpoint("agent", endpoint);
            entry.registerAgentEndpoint("agent", Collections.singletonList(endpoint));
            entry.deregisterAgentEndpoint("agent", "1.0.0", "127.0.0.1", 8080);
            entry.deregisterAgentEndpoint("agent", endpoint);
            assertSame(detail, entry.subscribeAgentCard("agent", listener));
            assertSame(detail, entry.subscribeAgentCard("agent", "1.0.0", listener));
            entry.unsubscribeAgentCard("agent", listener);
            entry.unsubscribeAgentCard("agent", "1.0.0", listener);
        }
        verify(adapter, Mockito.times(6)).getAgentCard(any(), any(), any());
        verify(adapter, Mockito.times(6)).releaseAgentCard(eq(card), any(), Mockito.anyBoolean());
        verify(agentEndpointPublicationManager, Mockito.times(12))
            .registerA2a(eq(Constants.DEFAULT_NAMESPACE_ID), eq("agent"), any());
        verify(agentEndpointPublicationManager, Mockito.times(4))
            .deregisterA2a(Constants.DEFAULT_NAMESPACE_ID, "agent", "1.0.0");
        verify(watch, Mockito.times(4)).subscribe(eq("agent"), any(), eq(listener));
        verify(watch, Mockito.times(4)).unsubscribe(eq("agent"), any(), eq(listener));
        verify(capabilities, Mockito.times(32)).useRad();
        verify(capabilities, Mockito.times(28)).requireRad(any());
        NacosException denied = new NacosException(NacosException.SERVER_NOT_IMPLEMENTED,
            "HTTP RAD is unavailable");
        Mockito.doThrow(denied).when(capabilities).requireRad("getAgentCard");
        assertSame(denied, assertThrows(NacosException.class,
            () -> nacosAiService.getAgentCard("agent")));
        verify(adapter, Mockito.times(6)).getAgentCard(any(), any(), any());
        verifyNoInteractions(grpcClient, httpProxy);
    }
    
    private void mockChildConstructions() {
        capabilityConstruction = Mockito.mockConstruction(AgentCapabilityResolver.class);
        grpcClientConstruction = Mockito.mockConstruction(AiGrpcClient.class);
        httpProxyConstruction = Mockito.mockConstruction(AiHttpClientProxy.class);
        mcpServerCacheHolderConstruction =
            Mockito.mockConstruction(NacosMcpServerCacheHolder.class);
        agentCardCacheHolderConstruction =
            Mockito.mockConstruction(NacosAgentCardCacheHolder.class);
        promptCacheHolderConstruction = Mockito.mockConstruction(NacosPromptCacheHolder.class);
        agentSpecCacheHolderConstruction =
            Mockito.mockConstruction(NacosAgentSpecCacheHolder.class);
        skillCacheHolderConstruction = Mockito.mockConstruction(NacosSkillCacheHolder.class);
    }
    
    private void closeMockedConstructions() {
        closeMockedConstruction(capabilityConstruction);
        closeMockedConstruction(skillCacheHolderConstruction);
        closeMockedConstruction(agentSpecCacheHolderConstruction);
        closeMockedConstruction(promptCacheHolderConstruction);
        closeMockedConstruction(agentCardCacheHolderConstruction);
        closeMockedConstruction(mcpServerCacheHolderConstruction);
        closeMockedConstruction(httpProxyConstruction);
        closeMockedConstruction(grpcClientConstruction);
    }
    
    private void closeMockedConstruction(MockedConstruction<?> construction) {
        if (construction != null) {
            construction.close();
        }
    }
    
    private Collection<AgentEndpoint> createTestEndpoints() {
        AgentEndpoint endpoint1 = new AgentEndpoint();
        endpoint1.setAddress("1.1.1.1");
        endpoint1.setPort(8080);
        endpoint1.setVersion("1.0.0");
        
        AgentEndpoint endpoint2 = new AgentEndpoint();
        endpoint2.setAddress("2.2.2.2");
        endpoint2.setPort(9090);
        endpoint2.setVersion("1.0.0");
        
        return Arrays.asList(endpoint1, endpoint2);
    }
    
    private com.alibaba.nacos.api.ai.model.agent.Endpoint endpoint(String uri) {
        com.alibaba.nacos.api.ai.model.agent.Endpoint result =
            new com.alibaba.nacos.api.ai.model.agent.Endpoint();
        result.setUri(uri);
        result.setTransport("jsonrpc");
        return result;
    }
    
    @Test
    void resourceDelegatesShareExistingStateAndLifecycle() throws Exception {
        injectMocks();
        org.junit.jupiter.api.Assertions.assertSame(nacosAiService.mcp(), nacosAiService.mcp());
        org.junit.jupiter.api.Assertions.assertSame(nacosAiService.agent(), nacosAiService.agent());
        org.junit.jupiter.api.Assertions.assertSame(nacosAiService.skill(), nacosAiService.skill());
        org.junit.jupiter.api.Assertions.assertSame(nacosAiService.agentSpec(),
            nacosAiService.agentSpec());
        org.junit.jupiter.api.Assertions.assertSame(nacosAiService.prompt(),
            nacosAiService.prompt());
        nacosAiService.mcp().getMcpServer("mcp", "1.0.0");
        nacosAiService.getMcpServer("mcp", "1.0.0");
        verify(mcpTransportRouter, org.mockito.Mockito.times(2)).queryMcpServer("mcp", "1.0.0");
        nacosAiService.agent().getAgentCard("agent");
        nacosAiService.getAgentCard("agent");
        verify(grpcClient, org.mockito.Mockito.times(2)).getAgentCard("agent", "", "");
    }
}
