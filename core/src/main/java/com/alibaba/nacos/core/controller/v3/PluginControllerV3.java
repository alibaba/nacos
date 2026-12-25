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

package com.alibaba.nacos.core.controller.v3;

import com.alibaba.nacos.api.annotation.Since;
import com.alibaba.nacos.api.annotation.NacosApi;
import com.alibaba.nacos.api.common.ApiType;
import com.alibaba.nacos.api.common.NodeState;
import com.alibaba.nacos.api.exception.api.NacosApiException;
import com.alibaba.nacos.api.model.v2.ErrorCode;
import com.alibaba.nacos.api.model.v2.Result;
import com.alibaba.nacos.auth.annotation.Secured;
import com.alibaba.nacos.common.utils.JacksonUtils;
import com.alibaba.nacos.common.utils.StringUtils;
import com.alibaba.nacos.core.cluster.Member;
import com.alibaba.nacos.core.cluster.ServerMemberManager;
import com.alibaba.nacos.core.cluster.remote.ClusterRpcClientProxy;
import com.alibaba.nacos.core.cluster.remote.request.PluginAvailabilityRequest;
import com.alibaba.nacos.core.cluster.remote.response.PluginAvailabilityResponse;
import com.alibaba.nacos.core.plugin.PluginManager;
import com.alibaba.nacos.core.plugin.config.PluginConfigResolution;
import com.alibaba.nacos.core.plugin.model.PluginInfo;
import com.alibaba.nacos.core.plugin.model.vo.PluginDetailVO;
import com.alibaba.nacos.core.plugin.model.vo.PluginInfoVO;
import com.alibaba.nacos.core.utils.Commons;
import com.alibaba.nacos.plugin.auth.constant.ActionTypes;
import com.alibaba.nacos.plugin.auth.constant.SignType;
import com.fasterxml.jackson.core.type.TypeReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;

import static com.alibaba.nacos.core.utils.Commons.NACOS_ADMIN_CORE_CONTEXT_V3;

/**
 * Plugin Management V3 Controller.
 *
 * @author WangzJi
 */
@NacosApi
@RestController
@RequestMapping(NACOS_ADMIN_CORE_CONTEXT_V3 + "/plugin")
public class PluginControllerV3 {
    
    private static final Logger LOGGER = LoggerFactory.getLogger(PluginControllerV3.class);
    
    private final PluginManager unifiedPluginManager;
    
    private final ServerMemberManager memberManager;
    
    private final ClusterRpcClientProxy rpcClientProxy;
    
    public PluginControllerV3(PluginManager unifiedPluginManager,
        ServerMemberManager memberManager, ClusterRpcClientProxy rpcClientProxy) {
        this.unifiedPluginManager = unifiedPluginManager;
        this.memberManager = memberManager;
        this.rpcClientProxy = rpcClientProxy;
    }
    
    /**
     * Get plugin list.
     *
     * @param pluginType plugin type filter (optional)
     * @return plugin list
     */
    @Since("3.2.0")
    @GetMapping("/list")
    @Secured(resource = Commons.NACOS_ADMIN_CORE_CONTEXT_V3
        + "/plugin", action = ActionTypes.READ, signType = SignType.CONSOLE,
        apiType = ApiType.ADMIN_API)
    public Result<List<PluginInfoVO>> getPluginList(
        @RequestParam(value = "pluginType", required = false) String pluginType) {
        List<PluginInfo> plugins = unifiedPluginManager.listAllPlugins();
        
        if (StringUtils.isNotBlank(pluginType)) {
            plugins = plugins.stream().filter(p -> pluginType.equals(p.getPluginType().getType()))
                .toList();
        }
        
        List<PluginInfoVO> vos = plugins.stream().map(this::convertToVO).toList();
        
        return Result.success(vos);
    }
    
    /**
     * Get plugin detail.
     *
     * @param pluginType plugin type
     * @param pluginName plugin name
     * @return plugin detail
     */
    @Since("3.2.0")
    @GetMapping("/detail")
    @Secured(resource = Commons.NACOS_ADMIN_CORE_CONTEXT_V3
        + "/plugin", action = ActionTypes.READ, signType = SignType.CONSOLE,
        apiType = ApiType.ADMIN_API)
    public Result<PluginDetailVO> getPluginDetail(@RequestParam("pluginType") String pluginType,
        @RequestParam("pluginName") String pluginName) throws NacosApiException {
        
        String pluginId = pluginType + ":" + pluginName;
        PluginInfo pluginInfo = unifiedPluginManager.getPlugin(pluginId).orElseThrow(
            () -> new NacosApiException(HttpStatus.NOT_FOUND.value(), ErrorCode.RESOURCE_NOT_FOUND,
                "Plugin not found: " + pluginId));
        
        PluginDetailVO detailVO = convertToDetailVO(pluginInfo);
        return Result.success(detailVO);
    }
    
    /**
     * Enable or disable plugin.
     *
     * @param pluginType plugin type
     * @param pluginName plugin name
     * @param enabled    enable or disable
     * @param localOnly  whether only apply to local node
     * @return success result
     */
    @Since("3.2.0")
    @PutMapping("/status")
    @Secured(resource = Commons.NACOS_ADMIN_CORE_CONTEXT_V3
        + "/plugin", action = ActionTypes.WRITE, signType = SignType.CONSOLE,
        apiType = ApiType.ADMIN_API)
    public Result<String> updatePluginStatus(@RequestParam("pluginType") String pluginType,
        @RequestParam("pluginName") String pluginName, @RequestParam("enabled") boolean enabled,
        @RequestParam(value = "localOnly", defaultValue = "false") boolean localOnly)
        throws NacosApiException {
        validatePluginIdentifier(pluginType, pluginName);
        String pluginId = pluginType + ":" + pluginName;
        unifiedPluginManager.setPluginEnabled(pluginId, enabled, localOnly);
        return Result.success("Plugin status updated successfully");
    }
    
    /**
     * Update plugin configuration.
     *
     * @param pluginType plugin type
     * @param pluginName plugin name
     * @param configJson plugin configuration as JSON string
     * @param localOnly  whether only apply to local node
     * @return success result
     */
    @Since("3.2.0")
    @PutMapping("/config")
    @Secured(resource = Commons.NACOS_ADMIN_CORE_CONTEXT_V3
        + "/plugin", action = ActionTypes.WRITE, signType = SignType.CONSOLE,
        apiType = ApiType.ADMIN_API)
    public Result<String> updatePluginConfig(@RequestParam("pluginType") String pluginType,
        @RequestParam("pluginName") String pluginName, @RequestParam("config") String configJson,
        @RequestParam(value = "localOnly", defaultValue = "false") boolean localOnly)
        throws NacosApiException {
        validatePluginIdentifier(pluginType, pluginName);
        Map<String, String> config =
            JacksonUtils.toObj(configJson, new TypeReference<Map<String, String>>() {
            });
        if (config == null) {
            throw new NacosApiException(HttpStatus.BAD_REQUEST.value(),
                ErrorCode.PARAMETER_VALIDATE_ERROR,
                "Plugin configuration is required");
        }
        String pluginId = pluginType + ":" + pluginName;
        unifiedPluginManager.updatePluginConfig(pluginId, config, localOnly);
        return Result.success("Plugin configuration updated successfully");
    }
    
    /**
     * Get plugin availability across cluster nodes.
     *
     * <p>The maintainer client and the independently deployed console call this
     * endpoint to render node availability; without it the remote console
     * receives a 404 for every plugin detail view.
     *
     * @param pluginType plugin type
     * @param pluginName plugin name
     * @return node address to availability map
     */
    @Since("3.2.0")
    @GetMapping("/availability")
    @Secured(resource = Commons.NACOS_ADMIN_CORE_CONTEXT_V3
        + "/plugin", action = ActionTypes.READ, signType = SignType.CONSOLE,
        apiType = ApiType.ADMIN_API)
    public Result<Map<String, Boolean>> getPluginAvailability(
        @RequestParam("pluginType") String pluginType,
        @RequestParam("pluginName") String pluginName) throws NacosApiException {
        validatePluginIdentifier(pluginType, pluginName);
        String pluginId = pluginType + ":" + pluginName;
        if (!unifiedPluginManager.isPluginAvailable(pluginId)) {
            throw new NacosApiException(HttpStatus.NOT_FOUND.value(), ErrorCode.RESOURCE_NOT_FOUND,
                "Plugin not found: " + pluginId);
        }
        Collection<Member> members = memberManager.allMembers();
        Map<String, Boolean> nodeAvailability = new ConcurrentHashMap<>(members.size());
        List<CompletableFuture<Void>> futures = members.stream()
            .map(member -> CompletableFuture.runAsync(() -> nodeAvailability.put(
                member.getAddress(), checkMemberPluginAvailability(member, pluginId))))
            .collect(Collectors.toList());
        awaitCompletion(futures);
        return Result.success(nodeAvailability);
    }
    
    private boolean checkMemberPluginAvailability(Member member, String pluginId) {
        if (memberManager.getSelf().equals(member)) {
            return unifiedPluginManager.isPluginAvailable(pluginId);
        }
        if (!NodeState.UP.equals(member.getState())) {
            return false;
        }
        try {
            PluginAvailabilityRequest request = new PluginAvailabilityRequest();
            request.setPluginId(pluginId);
            PluginAvailabilityResponse response =
                (PluginAvailabilityResponse) rpcClientProxy.sendRequest(member, request);
            if (response == null) {
                LOGGER.warn(
                    "Received null response when querying plugin {} availability from node {}",
                    pluginId, member.getAddress());
                return false;
            }
            return response.isAvailable();
        } catch (Exception e) {
            LOGGER.warn("Failed to query plugin {} availability from node {}: {}",
                pluginId, member.getAddress(), e.getMessage());
            return false;
        }
    }
    
    private void awaitCompletion(List<CompletableFuture<Void>> futures) {
        try {
            CompletableFuture.allOf(futures.toArray(new CompletableFuture[0]))
                .get(5, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            LOGGER.warn("Timeout waiting for plugin availability responses from some nodes");
        } catch (Exception e) {
            LOGGER.error("Error collecting plugin availability from cluster", e);
        }
    }
    
    private void validatePluginIdentifier(String pluginType, String pluginName)
        throws NacosApiException {
        if (StringUtils.isBlank(pluginType) || StringUtils.isBlank(pluginName)) {
            throw new NacosApiException(HttpStatus.BAD_REQUEST.value(),
                ErrorCode.PARAMETER_VALIDATE_ERROR,
                "Plugin type and name are required");
        }
    }
    
    private PluginInfoVO convertToVO(PluginInfo pluginInfo) {
        PluginInfoVO vo = new PluginInfoVO();
        vo.setPluginId(pluginInfo.getPluginId());
        vo.setPluginType(pluginInfo.getPluginType().getType());
        vo.setPluginName(pluginInfo.getPluginName());
        vo.setEnabled(pluginInfo.isEnabled());
        vo.setCritical(pluginInfo.isCritical());
        vo.setConfigurable(pluginInfo.isConfigurable());
        vo.setTypeCritical(pluginInfo.getPluginType().isCritical());
        vo.setExecutionMode(pluginInfo.getPluginType().getExecutionMode().name());
        vo.setExclusive(pluginInfo.getPluginType().isExclusive());
        return vo;
    }
    
    private PluginDetailVO convertToDetailVO(PluginInfo pluginInfo) {
        PluginDetailVO vo = new PluginDetailVO();
        vo.setPluginId(pluginInfo.getPluginId());
        vo.setPluginType(pluginInfo.getPluginType().getType());
        vo.setPluginName(pluginInfo.getPluginName());
        vo.setEnabled(pluginInfo.isEnabled());
        vo.setCritical(pluginInfo.isCritical());
        vo.setConfigurable(pluginInfo.isConfigurable());
        vo.setTypeCritical(pluginInfo.getPluginType().isCritical());
        vo.setExecutionMode(pluginInfo.getPluginType().getExecutionMode().name());
        vo.setExclusive(pluginInfo.getPluginType().isExclusive());
        PluginConfigResolution resolution = unifiedPluginManager.resolvePluginConfig(pluginInfo);
        if (resolution == null) {
            vo.setConfig(pluginInfo.getConfig());
        } else {
            vo.setConfig(resolution.getConfig());
            vo.setConfigValueMetas(resolution.getValueMetas());
        }
        vo.setConfigDefinitions(pluginInfo.getConfigDefinitions());
        return vo;
    }
}
