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

package com.alibaba.nacos.test.sdk.ai;

import com.alibaba.nacos.api.PropertyKeyConst;
import com.alibaba.nacos.api.ai.AiService;
import com.alibaba.nacos.api.ability.constant.AbilityStatus;
import com.alibaba.nacos.api.ai.AgentTransportMode;
import com.alibaba.nacos.api.ai.model.agent.AgentReference;
import com.alibaba.nacos.api.ai.model.agent.AgentDiscoveryResult;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import com.alibaba.nacos.api.ai.constant.AiConstants;
import com.alibaba.nacos.api.ai.listener.AbstractNacosAgentCardListener;
import com.alibaba.nacos.api.ai.listener.AbstractNacosAgentSpecListener;
import com.alibaba.nacos.api.ai.listener.AbstractNacosMcpServerListener;
import com.alibaba.nacos.api.ai.listener.AbstractNacosPromptListener;
import com.alibaba.nacos.api.ai.listener.AbstractNacosSkillListener;
import com.alibaba.nacos.api.ai.listener.NacosAgentCardEvent;
import com.alibaba.nacos.api.ai.listener.NacosAgentSpecEvent;
import com.alibaba.nacos.api.ai.listener.NacosMcpServerEvent;
import com.alibaba.nacos.api.ai.listener.NacosPromptEvent;
import com.alibaba.nacos.api.ai.listener.NacosSkillEvent;
import com.alibaba.nacos.api.ai.model.a2a.AgentCapabilities;
import com.alibaba.nacos.api.ai.model.a2a.AgentCard;
import com.alibaba.nacos.api.ai.model.a2a.AgentCardDetailInfo;
import com.alibaba.nacos.api.ai.model.a2a.AgentEndpoint;
import com.alibaba.nacos.api.ai.model.a2a.AgentInterface;
import com.alibaba.nacos.api.ai.model.mcp.McpEndpointInfo;
import com.alibaba.nacos.api.ai.model.mcp.McpEndpointSpec;
import com.alibaba.nacos.api.ai.model.mcp.McpResourceSpecification;
import com.alibaba.nacos.api.ai.model.mcp.McpServerBasicInfo;
import com.alibaba.nacos.api.ai.model.mcp.McpServerDetailInfo;
import com.alibaba.nacos.api.ai.model.mcp.McpServerRemoteServiceConfig;
import com.alibaba.nacos.api.ai.model.mcp.McpServerVersionDetail;
import com.alibaba.nacos.api.ai.model.mcp.McpTool;
import com.alibaba.nacos.api.ai.model.mcp.McpToolSpecification;
import com.alibaba.nacos.api.ai.model.mcp.registry.ServerVersionDetail;
import com.alibaba.nacos.api.ai.model.skills.SkillInfo;
import com.alibaba.nacos.api.config.ConfigService;
import com.alibaba.nacos.api.common.Constants;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.utils.json.JsonUtils;
import com.alibaba.nacos.maintainer.client.ai.AgentMaintainerService;
import com.alibaba.nacos.maintainer.client.ai.AiMaintainerFactory;
import com.alibaba.nacos.maintainer.client.ai.McpMaintainerService;
import com.alibaba.nacos.maintainer.client.ai.SkillMaintainerService;
import com.alibaba.nacos.test.sdk.JavaSdkBaseITCase;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for Java SDK {@link AiService} and inherited A2A APIs.
 *
 * <p>The full scenario matrix and remaining gaps are recorded in
 * {@code test/java-sdk-test/JAVA_SDK_IT_SCENARIOS.md}.
 *
 * <p>Scenario coverage:
 * <ul>
 *     <li>Expected capability: release/query MCP server and A2A agent card through the
 *     public Java SDK factory, including current-value subscription callbacks, latest-version
 *     lookup, direct/ref MCP endpoint publication and registration, duplicate release behavior,
 *     A2A unsubscribe-stop behavior, single/batch/TLS A2A endpoint registration, and RAD capability
 *     queries followed by Discover and explicit A2A conversion across all three effective
 *     Agent transport modes.</li>
 *     <li>Listener behavior: an exception in one MCP change callback does not prevent another
 *     listener on the same subscription from receiving the changed endpoint.</li>
 *     <li>Boundary/validation: missing MCP, A2A, Prompt, Skill, AgentSpec, endpoint, and
 *     listener parameters throw controlled {@link NacosException} values; missing subscribed
 *     resources return nullable SDK shapes where the SDK defines them.</li>
 *     <li>Error handling: unsupported registration data, mismatched endpoint versions, missing
 *     labels, and missing downloadable resources are rejected by SDK validation or controlled
 *     SDK exceptions before becoming uncontrolled remote failures.</li>
 * </ul>
 *
 * @author xiweng.yy
 */
public class AiServiceJavaSdkITCase extends JavaSdkBaseITCase {

    private static final String MCP_SERVER_GROUP = "mcp-server";

    private static final String MCP_SERVER_VERSIONS_GROUP = "mcp-server-versions";

    private static final String MCP_SERVER_TOOL_GROUP = "mcp-tools";

    private static final String MCP_SERVER_RESOURCE_GROUP = "mcp-resources";

    private static final String LOCALHOST = "127.0.0.1";

    private static final String MCP_ENDPOINT_SPEC_ADDRESS = "address";

    private static final String MCP_ENDPOINT_SPEC_PORT = "port";

    private static final String MCP_ENDPOINT_SPEC_TRANSPORT_PROTOCOL = "transportProtocol";

    @ParameterizedTest
    @EnumSource(AgentTransportMode.class)
    void testDiscoveryCapabilityBeforeBusinessCallsAndAfterShutdown(AgentTransportMode mode)
        throws Exception {
        Properties properties = sdkProperties();
        // Query must follow the Agent override, independent of other resource defaults.
        properties.setProperty(AiConstants.AI_TRANSPORT_MODE,
            mode == AgentTransportMode.HTTP ? "grpc" : "http");
        properties.setProperty(AiConstants.AI_AGENT_TRANSPORT_MODE, mode.getValue());
        AiService service = createAiServiceWithoutReadiness(properties);
        waitUntil("RAD capability should become supported over " + mode,
            () -> service.getAgentDiscoveryCapability() == AbilityStatus.SUPPORTED);
        assertEquals(AbilityStatus.SUPPORTED, service.getAgentDiscoveryCapability());
        AgentMaintainerService maintainer = createAgentMaintainerService();
        String name = randomServiceName("capability-" + mode.getValue());
        addCleanup(() -> maintainer.deleteAgent(Constants.DEFAULT_NAMESPACE_ID, name));
        service.agent().releaseAgentCard(buildAgentCard(name, "1.0.0"),
            AiConstants.A2a.A2A_ENDPOINT_TYPE_URL, true);
        AgentReference reference = new AgentReference();
        reference.setAgentName(name);
        reference.setVersion("1.0.0");
        AgentDiscoveryResult discovered = service.agent().discoverAgent(reference);
        assertEquals(name, discovered.getAgentName());
        assertEquals("1.0.0", discovered.getVersion());
        AgentCard converted = service.agent().a2aConverter().convert(discovered);
        assertEquals(name, converted.getName());
        assertEquals("1.0.0", converted.getVersion());
        assertEquals("https://example.com:443/" + name + "/jsonrpc", converted.getUrl());
        assertEquals(name, service.getAgentCard(name, "1.0.0").getName());
        assertEquals(AbilityStatus.SUPPORTED, service.getAgentDiscoveryCapability());
        service.shutdown();
        assertEquals(NacosException.CLIENT_DISCONNECT, assertThrows(NacosException.class,
            service::getAgentDiscoveryCapability).getErrCode());
    }

    @Test
    public void testResourceAccessorsReuseServicesAndValidateThroughBothEntrypoints() throws Exception {
        AiService service = createAiService();
        org.junit.jupiter.api.Assertions.assertSame(service.mcp(), service.mcp());
        org.junit.jupiter.api.Assertions.assertSame(service.agent(), service.agent());
        org.junit.jupiter.api.Assertions.assertSame(service.skill(), service.skill());
        org.junit.jupiter.api.Assertions.assertSame(service.agentSpec(), service.agentSpec());
        org.junit.jupiter.api.Assertions.assertSame(service.prompt(), service.prompt());
        assertEquals(assertThrows(NacosException.class, () -> service.getMcpServer("")).getErrCode(),
                assertThrows(NacosException.class, () -> service.mcp().getMcpServer("")).getErrCode());
        assertEquals(assertThrows(NacosException.class, () -> service.getAgentCard("")).getErrCode(),
                assertThrows(NacosException.class, () -> service.agent().getAgentCard("")).getErrCode());
        assertEquals(assertThrows(NacosException.class, () -> service.downloadSkillZip("")).getErrCode(),
                assertThrows(NacosException.class, () -> service.skill().downloadSkillZip("")).getErrCode());
        assertEquals(assertThrows(NacosException.class, () -> service.loadAgentSpec("")).getErrCode(),
                assertThrows(NacosException.class, () -> service.agentSpec().loadAgentSpec("")).getErrCode());
        assertEquals(assertThrows(NacosException.class, () -> service.getPrompt("")).getErrCode(),
                assertThrows(NacosException.class, () -> service.prompt().getPrompt("")).getErrCode());
    }

    @Test
    public void testReleaseQueryAndSubscribeMcpServer() throws Exception {
        AiService aiService = createAiService();
        ConfigService configService = createConfigService();
        String mcpName = randomServiceName("mcp");
        String version = "1.0.0";

        String mcpId = aiService.releaseMcpServer(buildMcpServer(mcpName, version),
                buildMcpToolSpecification(mcpName), buildMcpResourceSpecification(mcpName));
        addCleanup(() -> cleanupMcpServer(configService, mcpId, version));

        McpServerDetailInfo detail = aiService.mcp().getMcpServer(mcpName, version);
        assertEquals(mcpId, detail.getId(), detail.toString());
        assertEquals(mcpName, detail.getName(), detail.toString());
        assertEquals(version, detail.getVersionDetail().getVersion(), detail.toString());
        assertNotNull(detail.getToolSpec(), detail.toString());
        assertNotNull(detail.getResourceSpec(), detail.toString());

        AtomicReference<McpServerDetailInfo> callback = new AtomicReference<>();
        AbstractNacosMcpServerListener listener = recordMcpDetails(callback);
        addCleanup(() -> aiService.mcp().unsubscribeMcpServer(mcpName, version, listener));
        McpServerDetailInfo subscribed = aiService.subscribeMcpServer(mcpName, version, listener);
        assertEquals(mcpId, subscribed.getId(), subscribed.toString());
        waitUntil("subscribe should invoke listener with current MCP detail",
                () -> callback.get() != null);
        assertEquals(mcpId, callback.get().getId(), callback.get().toString());
    }

    @Test
    public void testCachedLatestMcpResubscribeReceivesEndpointUpdate() throws Exception {
        AiService publisher = createAiService();
        Properties observerProperties = sdkProperties();
        observerProperties.setProperty(AiConstants.AI_MCP_SERVER_CACHE_UPDATE_INTERVAL, "1000");
        AiService observer = createAiService(observerProperties);
        McpMaintainerService maintainer = createMcpMaintainerService();
        String mcpName = randomServiceName("mcp-resubscribe");
        String version = "1.0.0";
        String exportPath = "/mcp/resubscribe";
        int endpointPort = randomPort();

        String mcpId = publisher.releaseMcpServer(
                buildRemoteMcpServer(mcpName, version, exportPath),
                buildMcpToolSpecification(mcpName));
        addCleanup(() -> maintainer.deleteMcpServer(Constants.DEFAULT_NAMESPACE_ID, mcpName,
                null, null));

        AtomicReference<McpServerDetailInfo> initialDetail = new AtomicReference<>();
        AbstractNacosMcpServerListener firstListener = recordMcpDetails(initialDetail);
        addCleanup(() -> observer.unsubscribeMcpServer(mcpName, firstListener));
        assertEquals(mcpId, observer.subscribeMcpServer(mcpName, firstListener).getId());
        waitUntil("first listener should receive the initial MCP detail",
                () -> initialDetail.get() != null);
        assertEquals(mcpId, initialDetail.get().getId());
        List<McpEndpointInfo> initialEndpoints = initialDetail.get().getBackendEndpoints();
        assertTrue(initialEndpoints == null || initialEndpoints.isEmpty(),
                "initial MCP detail should have no backend endpoints");
        observer.unsubscribeMcpServer(mcpName, firstListener);

        AtomicReference<McpServerDetailInfo> resubscribedDetail = new AtomicReference<>();
        AbstractNacosMcpServerListener nextListener = recordMcpDetails(resubscribedDetail);
        addCleanup(() -> observer.unsubscribeMcpServer(mcpName, nextListener));
        assertEquals(mcpId, observer.subscribeMcpServer(mcpName, nextListener).getId());
        waitUntil("new listener should receive the cached MCP detail",
                () -> resubscribedDetail.get() != null);
        assertEquals(mcpId, resubscribedDetail.get().getId());

        publisher.registerMcpServerEndpoint(mcpName, LOCALHOST, endpointPort, version);
        addCleanup(() -> publisher.deregisterMcpServerEndpoint(mcpName, LOCALHOST, endpointPort));
        waitUntil("registered MCP endpoint should be visible from direct query",
                () -> containsMcpEndpoint(observer.getMcpServer(mcpName), endpointPort,
                        exportPath, null));
        waitUntil("new listener should receive the MCP endpoint published after resubscribe",
                () -> containsMcpEndpoint(resubscribedDetail.get(), endpointPort, exportPath, null));
    }

    @Test
    public void testMcpServerLatestDuplicateAndEndpointScenarios() throws Exception {
        AiService aiService = createAiService();
        ConfigService configService = createConfigService();
        String mcpName = randomServiceName("mcp-version");
        String firstVersion = "1.0.0";
        String secondVersion = "2.0.0";
        int endpointPort = randomPort();

        String mcpId = aiService.releaseMcpServer(buildMcpServer(mcpName, firstVersion),
                buildMcpToolSpecification(mcpName), buildMcpResourceSpecification(mcpName));
        addCleanup(() -> cleanupMcpServer(configService, mcpId, firstVersion));
        NacosException duplicate = assertThrows(NacosException.class,
                () -> aiService.releaseMcpServer(buildMcpServer(mcpName, firstVersion),
                        buildMcpToolSpecification(mcpName),
                        buildMcpResourceSpecification(mcpName)));
        assertNotNull(duplicate.getMessage(), duplicate.toString());

        String secondReleaseId = aiService.releaseMcpServer(buildMcpServer(mcpName, secondVersion),
                buildMcpToolSpecification(mcpName), buildMcpResourceSpecification(mcpName));
        addCleanup(() -> cleanupMcpServer(configService, mcpId, secondVersion));
        assertEquals(mcpId, secondReleaseId);

        McpServerDetailInfo latestPublished = aiService.getMcpServer(mcpName);
        assertEquals(firstVersion, latestPublished.getVersionDetail().getVersion(),
                latestPublished.toString());
        assertTrue(containsMcpVersion(latestPublished, firstVersion), latestPublished.toString());
        assertTrue(containsMcpVersion(latestPublished, secondVersion), latestPublished.toString());

        McpServerDetailInfo explicitSecondVersion = aiService.getMcpServer(mcpName, secondVersion);
        assertEquals(secondVersion, explicitSecondVersion.getVersionDetail().getVersion(),
                explicitSecondVersion.toString());

        NacosException unsupportedEndpoint = assertThrows(NacosException.class,
                () -> aiService.registerMcpServerEndpoint(mcpName, LOCALHOST, endpointPort,
                        secondVersion));
        assertNotNull(unsupportedEndpoint.getMessage(), unsupportedEndpoint.toString());
    }

    @Test
    public void testReleaseMcpServerWithDirectEndpointSpecification() throws Exception {
        AiService aiService = createAiService();
        ConfigService configService = createConfigService();
        String mcpName = randomServiceName("mcp-direct");
        String version = "1.0.0";
        String exportPath = "/mcp/sse";
        int publishedPort = randomPort();

        String mcpId = aiService.releaseMcpServer(
                buildRemoteMcpServer(mcpName, version, exportPath),
                buildMcpToolSpecification(mcpName), buildMcpResourceSpecification(mcpName),
                buildDirectMcpEndpointSpec(publishedPort, AiConstants.Mcp.MCP_PROTOCOL_SSE));
        addCleanup(() -> cleanupMcpServer(configService, mcpId, version));

        McpServerDetailInfo detail = aiService.getMcpServer(mcpName, version);
        assertEquals(mcpId, detail.getId(), detail.toString());
        assertEquals(AiConstants.Mcp.MCP_PROTOCOL_SSE, detail.getProtocol(), detail.toString());
        assertNotNull(detail.getRemoteServerConfig(), detail.toString());
        assertNotNull(detail.getRemoteServerConfig().getServiceRef(), detail.toString());
        assertEquals(mcpName + "::" + version,
                detail.getRemoteServerConfig().getServiceRef().getServiceName(),
                detail.toString());
        assertTrue(containsMcpEndpoint(detail, publishedPort, exportPath,
                AiConstants.Mcp.MCP_PROTOCOL_SSE), detail.toString());
    }

    @Test
    public void testMcpReleaseDraftChoiceOverGrpc() throws Exception {
        AiService aiService = createAiService();
        McpMaintainerService maintainer = createMcpMaintainerService();
        String onlineName = randomServiceName("mcp-grpc-explicit-false");

        String onlineId = aiService.releaseMcpServer(buildMcpServer(onlineName, "1.0.0"),
                buildMcpToolSpecification(onlineName), buildMcpResourceSpecification(onlineName),
                null, false);
        assertNotNull(onlineId);
        addCleanup(() -> maintainer.deleteMcpServer(Constants.DEFAULT_NAMESPACE_ID, onlineName,
                null, null));
        assertEquals("1.0.0",
                aiService.getMcpServer(onlineName).getVersionDetail().getVersion());

        String draftName = randomServiceName("mcp-grpc-draft");
        String draftId = aiService.releaseMcpServer(buildMcpServer(draftName, "1.0.0"),
                buildMcpToolSpecification(draftName), buildMcpResourceSpecification(draftName),
                null, true);
        assertNotNull(draftId);
        addCleanup(() -> maintainer.deleteMcpServer(Constants.DEFAULT_NAMESPACE_ID, draftName,
                null, null));
        McpServerVersionDetail draft = maintainer.getMcpServerVersion(draftName, "1.0.0");
        assertEquals("draft", draft.getStatus(), draft.toString());
        NacosException notServing = assertThrows(NacosException.class,
                () -> aiService.getMcpServer(draftName, "1.0.0"));
        assertEquals(NacosException.NOT_FOUND, notServing.getErrCode(), notServing.toString());
    }

    @Test
    public void testRegisterMcpServerEndpointForRemoteRefServer() throws Exception {
        AiService aiService = createAiService();
        ConfigService configService = createConfigService();
        String mcpName = randomServiceName("mcp-ref-endpoint");
        String version = "1.0.0";
        String exportPath = "/mcp/ref";
        int registeredPort = randomPort();

        String mcpId = aiService.releaseMcpServer(
                buildRemoteMcpServer(mcpName, version, exportPath),
                buildMcpToolSpecification(mcpName), buildMcpResourceSpecification(mcpName));
        addCleanup(() -> cleanupMcpServer(configService, mcpId, version));
        McpServerDetailInfo detail = aiService.getMcpServer(mcpName, version);
        assertEquals(mcpName + "::" + version,
                detail.getRemoteServerConfig().getServiceRef().getServiceName(),
                detail.toString());

        addCleanup(() -> aiService.deregisterMcpServerEndpoint(mcpName, LOCALHOST,
                registeredPort));
        aiService.registerMcpServerEndpoint(mcpName, LOCALHOST, registeredPort, version);
        waitUntil("registered MCP endpoint should be visible from query",
                () -> containsMcpEndpoint(aiService.getMcpServer(mcpName, version),
                        registeredPort, exportPath, null));
        McpServerDetailInfo registeredDetail = aiService.getMcpServer(mcpName, version);
        assertTrue(containsMcpEndpoint(registeredDetail, registeredPort, exportPath, null),
                registeredDetail.toString());

        aiService.deregisterMcpServerEndpoint(mcpName, LOCALHOST, registeredPort);
        waitUntil("deregistered MCP endpoint should disappear from query",
                () -> !containsMcpEndpoint(aiService.getMcpServer(mcpName, version),
                        registeredPort, exportPath, null));

        int latestOverloadPort = randomPort();
        addCleanup(() -> aiService.deregisterMcpServerEndpoint(mcpName, LOCALHOST,
                latestOverloadPort));
        aiService.registerMcpServerEndpoint(mcpName, LOCALHOST, latestOverloadPort);
        waitUntil("latest MCP endpoint overload should be visible from query",
                () -> containsMcpEndpoint(aiService.getMcpServer(mcpName), latestOverloadPort,
                        exportPath, null));
        aiService.deregisterMcpServerEndpoint(mcpName, LOCALHOST, latestOverloadPort);
        waitUntil("latest MCP endpoint overload should disappear after deregister",
                () -> !containsMcpEndpoint(aiService.getMcpServer(mcpName), latestOverloadPort,
                        exportPath, null));

        NacosException missingMcp = assertThrows(NacosException.class,
                () -> aiService.registerMcpServerEndpoint(randomServiceName("missing-mcp"),
                        LOCALHOST, randomPort()));
        assertEquals(NacosException.NOT_FOUND, missingMcp.getErrCode(), missingMcp.toString());
    }

    @Test
    public void testMcpChangeDeliversToOtherListenerWhenFirstCallbackThrows() throws Exception {
        Properties properties = sdkProperties();
        properties.setProperty(AiConstants.AI_MCP_SERVER_CACHE_UPDATE_INTERVAL, "500");
        AiService aiService = createAiService(properties);
        McpMaintainerService maintainer = createMcpMaintainerService();
        String mcpName = randomServiceName("mcp-listener-isolation");
        String version = "1.0.0";
        String exportPath = "/mcp/ref";
        int registeredPort = randomPort();

        String mcpId = aiService.releaseMcpServer(
                buildRemoteMcpServer(mcpName, version, exportPath),
                buildMcpToolSpecification(mcpName), buildMcpResourceSpecification(mcpName));
        addCleanup(() -> maintainer.deleteMcpServer(Constants.DEFAULT_NAMESPACE_ID, mcpName,
                null, null));
        addCleanup(() -> aiService.deregisterMcpServerEndpoint(mcpName, LOCALHOST, registeredPort));

        AtomicReference<NacosMcpServerEvent> failedEvent = new AtomicReference<>();

        class ChangeListener extends AbstractNacosMcpServerListener {

            private final AtomicReference<McpServerDetailInfo> initialSnapshot =
                    new AtomicReference<>();

            private final AtomicReference<NacosMcpServerEvent> receivedChange =
                    new AtomicReference<>();

            @Override
            public void onEvent(NacosMcpServerEvent event) {
                McpServerDetailInfo detail = event.getMcpServerDetailInfo();
                if (!containsMcpEndpoint(detail, registeredPort, exportPath, null)) {
                    initialSnapshot.compareAndSet(null, detail);
                    return;
                }
                if (failedEvent.compareAndSet(null, event)) {
                    receivedChange.set(event);
                    throw new IllegalStateException("Intentional MCP listener failure");
                }
                if (failedEvent.get() == event) {
                    receivedChange.set(event);
                }
            }
        }

        ChangeListener firstListener = new ChangeListener();
        ChangeListener secondListener = new ChangeListener();
        addCleanup(() -> aiService.unsubscribeMcpServer(mcpName, firstListener));
        addCleanup(() -> aiService.unsubscribeMcpServer(mcpName, secondListener));
        aiService.subscribeMcpServer(mcpName, firstListener);
        aiService.subscribeMcpServer(mcpName, secondListener);
        waitUntil("both latest listeners should receive the initial MCP snapshot",
                () -> firstListener.initialSnapshot.get() != null
                        && secondListener.initialSnapshot.get() != null);
        assertEquals(mcpId, firstListener.initialSnapshot.get().getId());
        assertEquals(mcpId, secondListener.initialSnapshot.get().getId());

        aiService.registerMcpServerEndpoint(mcpName, LOCALHOST, registeredPort, version);
        waitUntil("registered MCP endpoint should be visible from query",
                () -> containsMcpEndpoint(aiService.getMcpServer(mcpName),
                        registeredPort, exportPath, null));
        waitUntil("one listener should throw for the changed MCP endpoint",
                () -> failedEvent.get() != null);
        waitUntil("both MCP listeners should receive the same change event despite the exception",
                () -> firstListener.receivedChange.get() == failedEvent.get()
                        && secondListener.receivedChange.get() == failedEvent.get());
    }

    @Test
    public void testMissingMcpSubscriptionReturnsNullableShape() throws Exception {
        AiService aiService = createAiService();
        String missingName = randomServiceName("missing-mcp");
        AbstractNacosMcpServerListener listener = new AbstractNacosMcpServerListener() {
            @Override
            public void onEvent(NacosMcpServerEvent event) {
            }
        };
        addCleanup(() -> aiService.unsubscribeMcpServer(missingName, listener));

        assertNull(aiService.subscribeMcpServer(missingName, listener));
        NacosException missing = assertThrows(NacosException.class,
                () -> aiService.getMcpServer(missingName));
        assertEquals(NacosException.NOT_FOUND, missing.getErrCode(), missing.toString());
    }

    @Test
    public void testReleaseQueryAndSubscribeAgentCard() throws Exception {
        AiService aiService = createAiService();
        AgentMaintainerService maintainer = createAgentMaintainerService();
        String agentName = randomServiceName("agent");
        String version = "1.0.0";

        aiService.releaseAgentCard(buildAgentCard(agentName, version),
                AiConstants.A2a.A2A_ENDPOINT_TYPE_URL, true);
        addCleanup(() -> maintainer.deleteAgent(Constants.DEFAULT_NAMESPACE_ID, agentName));

        AgentCardDetailInfo detail = aiService.agent().getAgentCard(agentName, version,
                AiConstants.A2a.A2A_ENDPOINT_TYPE_URL);
        assertEquals(agentName, detail.getName(), detail.toString());
        assertEquals(version, detail.getVersion(), detail.toString());
        assertEquals(AiConstants.A2a.A2A_ENDPOINT_TYPE_URL, detail.getRegistrationType(),
                detail.toString());
        assertNull(detail.isLatestVersion(), detail.toString());

        AtomicReference<AgentCardDetailInfo> callback = new AtomicReference<>();
        AbstractNacosAgentCardListener listener = new AbstractNacosAgentCardListener() {
            @Override
            public void onEvent(NacosAgentCardEvent event) {
                callback.set(event.getAgentCard());
            }
        };
        addCleanup(() -> aiService.unsubscribeAgentCard(agentName, version, listener));
        AgentCardDetailInfo subscribed = aiService.subscribeAgentCard(agentName, version, listener);
        assertEquals(agentName, subscribed.getName(), subscribed.toString());
        waitUntil("subscribe should invoke listener with current agent card",
                () -> callback.get() != null);
        assertEquals(agentName, callback.get().getName(), callback.get().toString());
    }

    @Test
    public void testAgentCardDuplicateReleaseKeepsExistingVersion() throws Exception {
        AiService aiService = createAiService();
        AgentMaintainerService maintainer = createAgentMaintainerService();
        String agentName = randomServiceName("agent-duplicate");
        String version = "1.0.0";

        aiService.releaseAgentCard(buildAgentCard(agentName, version),
                AiConstants.A2a.A2A_ENDPOINT_TYPE_URL, true);
        addCleanup(() -> maintainer.deleteAgent(Constants.DEFAULT_NAMESPACE_ID, agentName));
        AgentCard duplicate = buildAgentCard(agentName, version);
        duplicate.setDescription("Duplicate release should not overwrite existing card");
        aiService.releaseAgentCard(duplicate, AiConstants.A2a.A2A_ENDPOINT_TYPE_URL, false);

        AgentCardDetailInfo detail = aiService.getAgentCard(agentName, version,
                AiConstants.A2a.A2A_ENDPOINT_TYPE_URL);
        assertEquals(agentName, detail.getName(), detail.toString());
        assertEquals(version, detail.getVersion(), detail.toString());
        assertEquals("Java SDK IT agent", detail.getDescription(), detail.toString());
        assertNull(detail.isLatestVersion(), detail.toString());
    }

    @Test
    public void testAgentCardLatestVersionAndEndpointScenarios() throws Exception {
        AiService aiService = createAiService();
        AgentMaintainerService maintainer = createAgentMaintainerService();
        String agentName = randomServiceName("agent-version");
        String firstVersion = "1.0.0";
        String secondVersion = "2.0.0";
        String thirdVersion = "3.0.0";

        aiService.releaseAgentCard(buildAgentCard(agentName, firstVersion),
                AiConstants.A2a.A2A_ENDPOINT_TYPE_URL, true);
        addCleanup(() -> maintainer.deleteAgent(Constants.DEFAULT_NAMESPACE_ID, agentName));
        aiService.releaseAgentCard(buildAgentCard(agentName, secondVersion),
                AiConstants.A2a.A2A_ENDPOINT_TYPE_URL, false);
        assertEquals(firstVersion, aiService.getAgentCard(agentName).getVersion());
        assertEquals("draft", maintainer.getAgentVersion(agentName, secondVersion).getStatus());
        assertThrows(NacosException.class, () -> aiService.getAgentCard(agentName, secondVersion));

        aiService.releaseAgentCard(buildAgentCard(agentName, secondVersion),
                AiConstants.A2a.A2A_ENDPOINT_TYPE_URL, true);
        assertEquals(secondVersion, aiService.getAgentCard(agentName).getVersion());
        aiService.releaseAgentCard(buildAgentCard(agentName, thirdVersion),
                AiConstants.A2a.A2A_ENDPOINT_TYPE_URL, true);
        assertEquals(thirdVersion, aiService.getAgentCard(agentName).getVersion());

        AgentEndpoint endpoint = buildAgentEndpoint(thirdVersion);
        addCleanup(() -> aiService.deregisterAgentEndpoint(agentName, endpoint));
        aiService.registerAgentEndpoint(agentName, endpoint);
        AgentCardDetailInfo serviceDetail = aiService.getAgentCard(agentName, thirdVersion,
                AiConstants.A2a.A2A_ENDPOINT_TYPE_SERVICE);
        assertEquals(agentName, serviceDetail.getName(), serviceDetail.toString());
        assertEquals(AiConstants.A2a.A2A_ENDPOINT_TYPE_URL, serviceDetail.getRegistrationType(),
                serviceDetail.toString());
        aiService.deregisterAgentEndpoint(agentName, endpoint);
    }

    @Test
    public void testAgentCardBatchEndpointOverwritesSingleEndpoint() throws Exception {
        AiService aiService = createAiService();
        AgentMaintainerService maintainer = createAgentMaintainerService();
        String agentName = randomServiceName("agent-batch-endpoint");
        String version = "1.0.0";

        aiService.releaseAgentCard(buildAgentCard(agentName, version),
                AiConstants.A2a.A2A_ENDPOINT_TYPE_URL, true);
        addCleanup(() -> maintainer.deleteAgent(Constants.DEFAULT_NAMESPACE_ID, agentName));

        AgentEndpoint singleEndpoint = buildAgentEndpoint(version, randomPort(),
                "/a2a-single", null);
        addCleanup(() -> aiService.deregisterAgentEndpoint(agentName, singleEndpoint));
        aiService.registerAgentEndpoint(agentName, singleEndpoint);
        waitUntil("single A2A endpoint should be visible from SERVICE query",
                () -> containsAgentInterface(
                        aiService.getAgentCard(agentName, version,
                                AiConstants.A2a.A2A_ENDPOINT_TYPE_SERVICE),
                        singleEndpoint));

        AgentEndpoint batchEndpoint = buildAgentEndpoint(version, randomPort(),
                "/a2a-batch", "mode=batch");
        AgentEndpoint secondBatchEndpoint = buildAgentEndpoint(version, randomPort(),
                "/a2a-batch-second", null);
        addCleanup(() -> aiService.deregisterAgentEndpoint(agentName, batchEndpoint));
        addCleanup(() -> aiService.deregisterAgentEndpoint(agentName, secondBatchEndpoint));
        aiService.registerAgentEndpoint(agentName,
                Arrays.asList(batchEndpoint, secondBatchEndpoint));

        waitUntil("batch A2A endpoints should overwrite single endpoint",
                () -> {
                    AgentCardDetailInfo detail = aiService.getAgentCard(agentName, version,
                            AiConstants.A2a.A2A_ENDPOINT_TYPE_SERVICE);
                    return !containsAgentInterface(detail, singleEndpoint)
                            && containsAgentInterface(detail, batchEndpoint)
                            && containsAgentInterface(detail, secondBatchEndpoint);
                });
        AgentCardDetailInfo batchDetail = aiService.getAgentCard(agentName, version,
                AiConstants.A2a.A2A_ENDPOINT_TYPE_SERVICE);
        assertTrue(!containsAgentInterface(batchDetail, singleEndpoint),
                batchDetail.toString());
        assertTrue(containsAgentInterface(batchDetail, batchEndpoint), batchDetail.toString());
        assertTrue(containsAgentInterface(batchDetail, secondBatchEndpoint),
                batchDetail.toString());
        assertEquals(AiConstants.A2a.A2A_ENDPOINT_DEFAULT_TRANSPORT,
                batchDetail.getPreferredTransport(), batchDetail.toString());
    }

    @Test
    public void testAgentEndpointTlsQueryAndMissingCardBoundaries() throws Exception {
        AiService aiService = createAiService();
        AgentMaintainerService maintainer = createAgentMaintainerService();
        String agentName = randomServiceName("agent-tls-endpoint");
        String version = "1.0.0";

        aiService.releaseAgentCard(buildAgentCard(agentName, version),
                AiConstants.A2a.A2A_ENDPOINT_TYPE_URL, true);
        addCleanup(() -> maintainer.deleteAgent(Constants.DEFAULT_NAMESPACE_ID, agentName));

        AgentEndpoint endpoint = buildAgentEndpoint(version, randomPort(), "a2a-tls",
                "mode=tls");
        endpoint.setSupportTls(true);
        addCleanup(() -> aiService.deregisterAgentEndpoint(agentName, endpoint));
        aiService.registerAgentEndpoint(agentName, endpoint);
        waitUntil("TLS A2A endpoint should be visible from SERVICE query",
                () -> containsAgentInterface(
                        aiService.getAgentCard(agentName, version,
                                AiConstants.A2a.A2A_ENDPOINT_TYPE_SERVICE),
                        endpoint));

        AgentCardDetailInfo detail = aiService.getAgentCard(agentName, version,
                AiConstants.A2a.A2A_ENDPOINT_TYPE_SERVICE);
        assertTrue(containsAgentInterface(detail, endpoint), detail.toString());

        NacosException missingCard = assertThrows(NacosException.class,
                () -> aiService.getAgentCard(randomServiceName("missing-agent-get")));
        assertEquals(NacosException.NOT_FOUND, missingCard.getErrCode(), missingCard.toString());
    }

    @Test
    public void testAgentCardUnsubscribeStopsLaterCallbacks() throws Exception {
        AiService aiService = createAiService();
        AgentMaintainerService maintainer = createAgentMaintainerService();
        String agentName = randomServiceName("agent-unsubscribe");
        String firstVersion = "1.0.0";
        String secondVersion = "2.0.0";

        aiService.releaseAgentCard(buildAgentCard(agentName, firstVersion),
                AiConstants.A2a.A2A_ENDPOINT_TYPE_URL, true);
        addCleanup(() -> maintainer.deleteAgent(Constants.DEFAULT_NAMESPACE_ID, agentName));

        CountDownLatch activeLatch = new CountDownLatch(1);
        CountDownLatch stoppedLatch = new CountDownLatch(1);
        AbstractNacosAgentCardListener activeListener = newVersionLatchListener(secondVersion,
                activeLatch);
        AbstractNacosAgentCardListener stoppedListener = newVersionLatchListener(secondVersion,
                stoppedLatch);
        addCleanup(() -> aiService.unsubscribeAgentCard(agentName, activeListener));
        addCleanup(() -> aiService.unsubscribeAgentCard(agentName, stoppedListener));

        assertEquals(firstVersion, aiService.subscribeAgentCard(agentName, activeListener)
                .getVersion());
        assertEquals(firstVersion, aiService.subscribeAgentCard(agentName, stoppedListener)
                .getVersion());
        aiService.unsubscribeAgentCard(agentName, stoppedListener);

        aiService.releaseAgentCard(buildAgentCard(agentName, secondVersion),
                AiConstants.A2a.A2A_ENDPOINT_TYPE_URL, true);

        assertTrue(activeLatch.await(10, TimeUnit.SECONDS),
                "active listener should receive the new latest agent card");
        assertFalse(stoppedLatch.await(2, TimeUnit.SECONDS),
                "unsubscribed listener should not receive later agent card changes");
    }

    @Test
    public void testMissingAiSubscriptionResourcesReturnNullableShapes() throws Exception {
        AiService aiService = createAiService();
        String agentName = randomServiceName("missing-agent");
        String promptKey = randomServiceName("missing-prompt");
        String skillName = randomServiceName("missing-skill");
        String agentSpecName = randomServiceName("missing-agentspec");
        AbstractNacosAgentCardListener agentCardListener = new AbstractNacosAgentCardListener() {
            @Override
            public void onEvent(NacosAgentCardEvent event) {
            }
        };
        AbstractNacosPromptListener promptListener = new AbstractNacosPromptListener() {
            @Override
            public void onEvent(NacosPromptEvent event) {
            }
        };
        AbstractNacosSkillListener skillListener = new AbstractNacosSkillListener() {
            @Override
            public void onEvent(NacosSkillEvent event) {
            }
        };
        AbstractNacosAgentSpecListener agentSpecListener = new AbstractNacosAgentSpecListener() {
            @Override
            public void onEvent(NacosAgentSpecEvent event) {
            }
        };
        addCleanup(() -> aiService.unsubscribeAgentCard(agentName, agentCardListener));
        addCleanup(() -> aiService.unsubscribePrompt(promptKey, null, null, promptListener));
        addCleanup(() -> aiService.unsubscribeSkill(skillName, null, null, skillListener));
        addCleanup(() -> aiService.unsubscribeAgentSpec(agentSpecName, agentSpecListener));

        assertNull(aiService.subscribeAgentCard(agentName, agentCardListener));
        assertNull(aiService.subscribePrompt(promptKey, null, null, promptListener));
        assertNull(aiService.subscribeSkill(skillName, null, null, skillListener));
        assertNull(aiService.loadAgentSpec(agentSpecName));
        assertNull(aiService.subscribeAgentSpec(agentSpecName, agentSpecListener));
        assertThrows(NacosException.class, () -> aiService.downloadSkillZip(skillName));
        assertThrows(NacosException.class, () -> aiService.getSkillInfo(skillName));
    }
    
    @Test
    public void testSkillInfoQueryVariants() throws Exception {
        AiService aiService = createAiService();
        SkillMaintainerService maintainer = createSkillMaintainerService();
        String namespaceId = Constants.DEFAULT_NAMESPACE_ID;
        String skillName = randomServiceName("skill-info");
        addCleanup(() -> maintainer.deleteSkill(namespaceId, skillName));
        maintainer.createDraft(namespaceId, skillName, null, "1.0.0",
                buildSkillCard(skillName, "Use the v1 skill body."), "create v1");
        assertTrue(maintainer.forcePublish(namespaceId, skillName, "1.0.0", true));
        grantClientReadVisibility(namespaceId, "skill", skillName);
        maintainer.createDraft(namespaceId, skillName, "1.0.0", "2.0.0", null, "fork v2");
        assertTrue(maintainer.forcePublish(namespaceId, skillName, "2.0.0", true));
        assertTrue(maintainer.updateLabels(namespaceId, skillName, "{\"stable\":\"1.0.0\"}"));
        
        SkillInfo latest = aiService.getSkillInfo(skillName);
        assertEquals("2.0.0", latest.getVersion());
        assertEquals(skillName, latest.getName());
        assertEquals("Java SDK IT skill", latest.getDescription());
        assertTrue(latest.isEnable());
        assertEquals("1.0.0", latest.getLabels().get("stable"));
        assertEquals("2.0.0", latest.getFrontMatter().get("version"));
        
        SkillInfo byVersion = aiService.getSkillInfoByVersion(skillName, "1.0.0");
        assertEquals("1.0.0", byVersion.getVersion());
        assertNull(byVersion.getFrontMatter());
        
        SkillInfo byLabel = aiService.skill().getSkillInfoByLabel(skillName, "stable");
        assertEquals("1.0.0", byLabel.getVersion());
        assertNull(byLabel.getFrontMatter());
        
        // Description and update time are resource-level, so equality must keep the resolved
        // version: deduplication has to retain latest (2.0.0) and the anchored 1.0.0 separately,
        // while two queries that resolve to the same version stay interchangeable.
        assertNotEquals(latest, byVersion);
        assertEquals(byVersion, byLabel);
        Set<SkillInfo> distinctVersions = new HashSet<>(Arrays.asList(latest, byVersion, byLabel));
        assertEquals(2, distinctVersions.size());
    }

    @Test
    public void testInvalidAiParametersThrowNacosException() throws Exception {
        AiService aiService = createAiService();
        String name = randomServiceName("invalid-ai");

        assertInvalidParam(() -> aiService.getMcpServer(""));
        assertInvalidParam(() -> aiService.releaseMcpServer(null, new McpToolSpecification()));
        assertInvalidParam(() -> aiService.releaseMcpServer(new McpServerBasicInfo(),
                new McpToolSpecification()));
        assertInvalidParam(() -> aiService.subscribeMcpServer(name, null));

        assertInvalidParam(() -> aiService.getAgentCard(""));
        assertInvalidParam(() -> aiService.releaseAgentCard(null));
        assertInvalidParam(() -> aiService.releaseAgentCard(buildInvalidAgentCard(name)));
        assertInvalidParam(() -> aiService.registerAgentEndpoint("", buildAgentEndpoint()));
        assertInvalidParam(() -> aiService.registerAgentEndpoint(name, new AgentEndpoint()));
        assertInvalidParam(() -> aiService.subscribeAgentCard(name, null));
        assertInvalidParam(() -> aiService.registerAgentEndpoint(name, Collections.emptyList()));
        assertInvalidParam(() -> aiService.registerAgentEndpoint(name,
                Arrays.asList(buildAgentEndpoint("1.0.0"), buildAgentEndpoint("2.0.0"))));
        assertInvalidParam(() -> aiService.registerMcpServerEndpoint(name, "", randomPort()));
        assertInvalidParam(() -> aiService.registerMcpServerEndpoint(name, LOCALHOST, -1));

        assertInvalidParam(() -> aiService.getPrompt(""));
        assertInvalidParam(() -> aiService.getPromptByLabel(name, ""));
        assertInvalidParam(() -> aiService.subscribePrompt(name, null, null, null));

        assertInvalidParam(() -> aiService.downloadSkillZip(""));
        assertInvalidParam(() -> aiService.getSkillInfo(""));
        assertInvalidParam(() -> aiService.getSkillInfoByVersion("", "1.0.0"));
        assertInvalidParam(() -> aiService.getSkillInfoByLabel(name, ""));
        assertInvalidParam(() -> aiService.subscribeSkill(name, null, null, null));

        assertInvalidParam(() -> aiService.loadAgentSpec(""));
        assertInvalidParam(() -> aiService.subscribeAgentSpec(name, null));
    }

    private void assertInvalidParam(CheckedRunnable runnable) {
        NacosException exception = assertThrows(NacosException.class, runnable::run);
        assertEquals(NacosException.INVALID_PARAM, exception.getErrCode(), exception.toString());
    }



    private McpServerBasicInfo buildMcpServer(String mcpName, String version) {
        McpServerBasicInfo result = new McpServerBasicInfo();
        result.setName(mcpName);
        result.setProtocol(AiConstants.Mcp.MCP_PROTOCOL_STDIO);
        result.setDescription("Java SDK IT MCP server");
        result.setVersion(version);
        ServerVersionDetail versionDetail = new ServerVersionDetail();
        versionDetail.setVersion(version);
        result.setVersionDetail(versionDetail);
        return result;
    }

    private McpServerBasicInfo buildRemoteMcpServer(String mcpName, String version,
            String exportPath) {
        McpServerBasicInfo result = buildMcpServer(mcpName, version);
        result.setProtocol(AiConstants.Mcp.MCP_PROTOCOL_SSE);
        result.setFrontProtocol(AiConstants.Mcp.MCP_PROTOCOL_SSE);
        McpServerRemoteServiceConfig remoteServerConfig = new McpServerRemoteServiceConfig();
        remoteServerConfig.setExportPath(exportPath);
        remoteServerConfig.setFrontEndpointConfigList(Collections.emptyList());
        result.setRemoteServerConfig(remoteServerConfig);
        return result;
    }

    private McpEndpointSpec buildDirectMcpEndpointSpec(int port, String transportProtocol) {
        McpEndpointSpec result = new McpEndpointSpec();
        result.setType(AiConstants.Mcp.MCP_ENDPOINT_TYPE_DIRECT);
        result.getData().put(MCP_ENDPOINT_SPEC_ADDRESS, LOCALHOST);
        result.getData().put(MCP_ENDPOINT_SPEC_PORT, String.valueOf(port));
        result.getData().put(MCP_ENDPOINT_SPEC_TRANSPORT_PROTOCOL, transportProtocol);
        return result;
    }

    private McpToolSpecification buildMcpToolSpecification(String mcpName) {
        McpTool tool = new McpTool();
        tool.setName("tool_" + mcpName.replace('-', '_'));
        tool.setDescription("Echo text for Java SDK IT");
        tool.setInputSchema(Collections.singletonMap("type", "object"));
        McpToolSpecification result = new McpToolSpecification();
        result.setTools(Collections.singletonList(tool));
        return result;
    }

    private McpResourceSpecification buildMcpResourceSpecification(String mcpName) {
        LinkedHashMap<String, Object> resource = new LinkedHashMap<>();
        resource.put("name", "resource_" + mcpName.replace('-', '_'));
        resource.put("uri", "file:///tmp/" + mcpName + ".txt");
        resource.put("description", "Java SDK IT resource");
        resource.put("mimeType", "text/plain");
        McpResourceSpecification result = new McpResourceSpecification();
        result.setResources(Collections.singletonList(resource));
        return result;
    }

    private AgentCard buildAgentCard(String agentName, String version) {
        AgentInterface jsonRpc = new AgentInterface();
        jsonRpc.setUrl("https://example.com/" + agentName + "/jsonrpc");
        jsonRpc.setProtocolBinding(AiConstants.A2a.A2A_ENDPOINT_DEFAULT_TRANSPORT);
        jsonRpc.setProtocolVersion("1.0");

        AgentCapabilities capabilities = new AgentCapabilities();
        capabilities.setStreaming(true);
        capabilities.setExtendedAgentCard(true);

        AgentCard result = new AgentCard();
        result.setName(agentName);
        result.setVersion(version);
        result.setDescription("Java SDK IT agent");
        result.setSupportedInterfaces(Collections.singletonList(jsonRpc));
        result.setCapabilities(capabilities);
        return result;
    }

    private AgentCard buildInvalidAgentCard(String agentName) {
        AgentCard result = new AgentCard();
        result.setName(agentName);
        result.setVersion("1.0.0");
        return result;
    }

    private AgentEndpoint buildAgentEndpoint() {
        return buildAgentEndpoint("1.0.0");
    }

    private AgentEndpoint buildAgentEndpoint(String version) {
        return buildAgentEndpoint(version, randomPort(), "/a2a", null);
    }

    private AgentEndpoint buildAgentEndpoint(String version, int port, String path, String query) {
        AgentEndpoint result = new AgentEndpoint();
        result.setVersion(version);
        result.setAddress(LOCALHOST);
        result.setPort(port);
        result.setTransport(AiConstants.A2a.A2A_ENDPOINT_DEFAULT_TRANSPORT);
        result.setProtocolVersion("1.0");
        result.setPath(path);
        result.setQuery(query);
        return result;
    }

    private AbstractNacosAgentCardListener newVersionLatchListener(String version,
            CountDownLatch latch) {
        return new AbstractNacosAgentCardListener() {
            @Override
            public void onEvent(NacosAgentCardEvent event) {
                AgentCardDetailInfo agentCard = event.getAgentCard();
                if (null != agentCard && version.equals(agentCard.getVersion())) {
                    latch.countDown();
                }
            }
        };
    }

    private AbstractNacosMcpServerListener recordMcpDetails(
            AtomicReference<McpServerDetailInfo> detail) {
        return new AbstractNacosMcpServerListener() {
            @Override
            public void onEvent(NacosMcpServerEvent event) {
                detail.set(event.getMcpServerDetailInfo());
            }
        };
    }

    private boolean containsMcpVersion(McpServerDetailInfo detail, String version) {
        List<ServerVersionDetail> versions = detail.getAllVersions();
        return null != versions && versions.stream()
                .anyMatch(each -> version.equals(each.getVersion()));
    }

    private boolean containsMcpEndpoint(McpServerDetailInfo detail, int port, String path,
            String protocol) {
        List<McpEndpointInfo> endpoints = detail.getBackendEndpoints();
        return null != endpoints && endpoints.stream()
                .anyMatch(each -> LOCALHOST.equals(each.getAddress()) && port == each.getPort()
                        && path.equals(each.getPath())
                        && Objects.equals(protocol, each.getProtocol()));
    }

    private boolean containsAgentInterface(AgentCardDetailInfo detail, AgentEndpoint endpoint) {
        List<AgentInterface> interfaces = detail.getAdditionalInterfaces();
        return null != interfaces && interfaces.stream()
                .anyMatch(each -> expectedAgentEndpointUrl(endpoint).equals(each.getUrl())
                        && endpoint.getTransport().equals(each.getProtocolBinding())
                        && endpoint.getProtocolVersion().equals(each.getProtocolVersion()));
    }

    private String expectedAgentEndpointUrl(AgentEndpoint endpoint) {
        String protocol = endpoint.isSupportTls() ? "https" : "http";
        StringBuilder result = new StringBuilder(protocol).append("://").append(endpoint.getAddress())
                .append(":").append(endpoint.getPort());
        if (null != endpoint.getPath()) {
            result.append(endpoint.getPath().startsWith("/") ? endpoint.getPath()
                    : "/" + endpoint.getPath());
        }
        if (null != endpoint.getQuery()) {
            result.append("?").append(endpoint.getQuery());
        }
        return result.toString();
    }

    private AgentMaintainerService createAgentMaintainerService() throws NacosException {
        Properties properties = maintainerProperties();
        properties.setProperty(PropertyKeyConst.CONTEXT_PATH, "/nacos");
        return AiMaintainerFactory.createAiMaintainerService(properties).agent();
    }

    private McpMaintainerService createMcpMaintainerService() throws NacosException {
        Properties properties = maintainerProperties();
        properties.setProperty(PropertyKeyConst.CONTEXT_PATH, "/nacos");
        return AiMaintainerFactory.createAiMaintainerService(properties).mcp();
    }
    
    private SkillMaintainerService createSkillMaintainerService() throws NacosException {
        Properties properties = maintainerProperties();
        properties.setProperty(PropertyKeyConst.CONTEXT_PATH, "/nacos");
        return AiMaintainerFactory.createAiMaintainerService(properties).skill();
    }
    
    private String buildSkillCard(String skillName, String body) {
        Map<String, Object> card = new LinkedHashMap<>();
        card.put("name", skillName);
        card.put("description", "Java SDK IT skill");
        card.put("skillMd", "---\nname: " + skillName
                + "\ndescription: Java SDK IT skill\n---\n\n" + body);
        return JsonUtils.toJson(card);
    }

    private void cleanupMcpServer(ConfigService configService, String mcpId, String version)
            throws NacosException {
        configService.removeConfig(mcpId + "-" + version + "-mcp-server.json", MCP_SERVER_GROUP);
        configService.removeConfig(mcpId + "-mcp-versions.json", MCP_SERVER_VERSIONS_GROUP);
        configService.removeConfig(mcpId + "-" + version + "-mcp-tools.json",
                MCP_SERVER_TOOL_GROUP);
        configService.removeConfig(mcpId + "-" + version + "-mcp-resources.json",
                MCP_SERVER_RESOURCE_GROUP);
    }

    @FunctionalInterface
    private interface CheckedRunnable {

        void run() throws Exception;
    }
}
