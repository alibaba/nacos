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

import com.alibaba.nacos.api.config.model.ConfigBasicInfo;
import com.alibaba.nacos.api.config.model.ConfigCloneInfo;
import com.alibaba.nacos.api.config.model.ConfigDetailInfo;
import com.alibaba.nacos.api.config.model.ConfigGrayInfo;
import com.alibaba.nacos.api.config.model.ConfigHistoryBasicInfo;
import com.alibaba.nacos.api.config.model.ConfigHistoryDetailInfo;
import com.alibaba.nacos.api.config.model.ConfigListenerInfo;
import com.alibaba.nacos.api.config.model.SameConfigPolicy;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.model.Page;
import com.alibaba.nacos.api.model.v2.ErrorCode;
import com.alibaba.nacos.api.model.v2.Result;
import com.alibaba.nacos.api.utils.json.JsonUtils;
import com.alibaba.nacos.api.utils.json.NacosTypeReference;
import com.alibaba.nacos.common.http.HttpRestResult;
import com.alibaba.nacos.common.http.param.Query;
import com.alibaba.nacos.common.utils.HttpMethod;
import com.alibaba.nacos.common.utils.StringUtils;
import com.alibaba.nacos.maintainer.client.constants.Constants;
import com.alibaba.nacos.maintainer.client.core.AbstractCoreMaintainerService;
import com.alibaba.nacos.maintainer.client.model.HttpRequest;
import com.alibaba.nacos.plugin.auth.api.RequestResource;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import static com.alibaba.nacos.api.common.Constants.DEFAULT_NAMESPACE_ID;

/**
 * Configuration management.
 *
 * @author Nacos
 */
public class NacosConfigMaintainerServiceImpl extends AbstractCoreMaintainerService
    implements ConfigMaintainerService {
    
    public NacosConfigMaintainerServiceImpl(Properties properties) throws NacosException {
        super(properties);
    }
    
    @Override
    public ConfigDetailInfo getConfig(String dataId, String groupName, String namespaceId)
        throws NacosException {
        Map<String, String> params = new HashMap<>(8);
        params.put("dataId", dataId);
        params.put("groupName", groupName);
        params.put("namespaceId", namespaceId);
        RequestResource resource = buildRequestResource(namespaceId, groupName, dataId);
        HttpRequest httpRequest = buildRequestWithResource(resource).setHttpMethod(HttpMethod.GET)
            .setPath(Constants.AdminApiPath.CONFIG_ADMIN_PATH).setParamValue(params).build();
        HttpRestResult<String> httpRestResult =
            getClientHttpProxy().executeSyncHttpRequest(httpRequest);
        Result<ConfigDetailInfo> result = JsonUtils.toObj(httpRestResult.getData(),
            new NacosTypeReference<Result<ConfigDetailInfo>>() {
            });
        return result.getData();
    }
    
    @Override
    public boolean publishConfig(String dataId, String groupName, String namespaceId,
        String content, String appName,
        String srcUser, String configTags, String desc, String type) throws NacosException {
        return doPublishConfig(dataId, groupName, namespaceId, content, appName, srcUser,
            configTags, desc, type, null, null, null);
    }
    
    @Override
    public boolean publishConfig(String dataId, String groupName, String namespaceId,
        String content, String appName, String srcUser, String configTags, String desc,
        String type, String changeMessage) throws NacosException {
        return doPublishConfig(dataId, groupName, namespaceId, content, appName, srcUser,
            configTags, desc, type, null, changeMessage, null);
    }
    
    @Override
    public boolean publishConfig(String dataId, String groupName, String namespaceId,
        String content, String appName, String srcUser, String configTags, String desc,
        String type, String changeMessage, String casMd5)
        throws NacosException {
        return doPublishConfig(dataId, groupName, namespaceId, content, appName, srcUser,
            configTags, desc, type, null, changeMessage, casMd5);
    }
    
    @Override
    public boolean updateConfigMetadata(String dataId, String groupName, String namespaceId,
        String description,
        String configTags) throws NacosException {
        Map<String, String> params = new HashMap<>(8);
        params.put("dataId", dataId);
        params.put("groupName", groupName);
        params.put("namespaceId", namespaceId);
        params.put("desc", description);
        params.put("configTags", configTags);
        RequestResource resource = buildRequestResource(namespaceId, groupName, dataId);
        HttpRequest.Builder builder = buildRequestWithResource(resource)
            .setHttpMethod(HttpMethod.PUT)
            .setPath(Constants.AdminApiPath.CONFIG_ADMIN_PATH + "/metadata").setParamValue(params);
        HttpRequest httpRequest = builder.build();
        HttpRestResult<String> httpRestResult =
            getClientHttpProxy().executeSyncHttpRequest(httpRequest);
        Result<Boolean> result =
            JsonUtils.toObj(httpRestResult.getData(), new NacosTypeReference<Result<Boolean>>() {
            });
        return unwrapBooleanResult(result);
    }
    
    @Override
    public boolean publishBetaConfig(String dataId, String groupName, String namespaceId,
        String content,
        String appName, String srcUser, String configTags, String desc, String type, String betaIps)
        throws NacosException {
        if (StringUtils.isBlank(betaIps)) {
            throw new NacosException(NacosException.INVALID_PARAM,
                "betaIps is empty, not publish beta configuration, please use `publishConfig` directly");
        }
        return doPublishConfig(dataId, groupName, namespaceId, content, appName, srcUser,
            configTags, desc, type,
            betaIps, null, null);
    }
    
    private boolean doPublishConfig(String dataId, String groupName, String namespaceId,
        String content, String appName,
        String srcUser, String configTags, String desc, String type, String betaIps,
        String changeMessage, String casMd5)
        throws NacosException {
        if (changeMessage != null
            && changeMessage.codePointCount(0, changeMessage.length()) > 512) {
            throw new NacosException(NacosException.INVALID_PARAM,
                "changeMessage must not exceed 512 Unicode code points");
        }
        Map<String, String> params = new HashMap<>(8);
        params.put("dataId", dataId);
        params.put("groupName", groupName);
        params.put("namespaceId", namespaceId);
        params.put("content", content);
        if (changeMessage != null) {
            params.put("changeMessage", changeMessage);
        }
        params.put("appName", appName);
        params.put("srcUser", srcUser);
        params.put("configTags", configTags);
        params.put("desc", desc);
        params.put("type", type);
        String path = Constants.AdminApiPath.CONFIG_ADMIN_PATH;
        if (StringUtils.isBlank(betaIps)) {
            Query query = Query.newInstance();
            if (StringUtils.EMPTY.equals(configTags)) {
                query.addParam("configTags", configTags);
                params.remove("configTags");
            }
            if (StringUtils.EMPTY.equals(desc)) {
                query.addParam("desc", desc);
                params.remove("desc");
            }
            if (!query.isEmpty()) {
                path += "?" + query.toQueryUrl();
            }
        }
        RequestResource resource = buildRequestResource(namespaceId, groupName, dataId);
        HttpRequest.Builder builder =
            buildRequestWithResource(resource).setHttpMethod(HttpMethod.POST)
                .setPath(path).setParamValue(params);
        if (StringUtils.isNotBlank(betaIps)) {
            Map<String, String> headers = Collections.singletonMap("betaIps", betaIps);
            builder.addHeader(headers);
        } else if (StringUtils.isNotBlank(casMd5)) {
            builder.addHeader(Collections.singletonMap("casMd5", casMd5));
        }
        HttpRequest httpRequest = builder.build();
        HttpRestResult<String> httpRestResult =
            getClientHttpProxy().executeSyncHttpRequest(httpRequest);
        Result<Boolean> result =
            JsonUtils.toObj(httpRestResult.getData(), new NacosTypeReference<Result<Boolean>>() {
            });
        return unwrapBooleanResult(result);
    }
    
    @Override
    public boolean deleteConfig(String dataId, String groupName, String namespaceId)
        throws NacosException {
        Map<String, String> params = new HashMap<>(8);
        params.put("dataId", dataId);
        params.put("groupName", groupName);
        params.put("namespaceId", namespaceId);
        RequestResource resource = buildRequestResource(namespaceId, groupName, dataId);
        HttpRequest httpRequest =
            buildRequestWithResource(resource).setHttpMethod(HttpMethod.DELETE)
                .setPath(Constants.AdminApiPath.CONFIG_ADMIN_PATH).setParamValue(params).build();
        HttpRestResult<String> httpRestResult =
            getClientHttpProxy().executeSyncHttpRequest(httpRequest);
        Result<Boolean> result =
            JsonUtils.toObj(httpRestResult.getData(), new NacosTypeReference<Result<Boolean>>() {
            });
        return unwrapBooleanResult(result);
    }
    
    @Override
    public boolean deleteConfigs(List<Long> ids, String namespaceId) throws NacosException {
        String requestNamespaceId = StringUtils.isBlank(namespaceId)
            ? DEFAULT_NAMESPACE_ID : namespaceId;
        Map<String, String> params = new HashMap<>(8);
        StringBuilder idStr = new StringBuilder();
        for (Long id : ids) {
            if (idStr.length() > 0) {
                idStr.append(",");
            }
            idStr.append(id);
        }
        params.put("ids", idStr.toString());
        params.put("namespaceId", requestNamespaceId);
        RequestResource resource = buildRequestResource(requestNamespaceId, StringUtils.EMPTY,
            StringUtils.EMPTY);
        HttpRequest httpRequest =
            buildRequestWithResource(resource).setHttpMethod(HttpMethod.DELETE)
                .setPath(Constants.AdminApiPath.CONFIG_ADMIN_PATH + "/batch").setParamValue(params)
                .build();
        HttpRestResult<String> httpRestResult =
            getClientHttpProxy().executeSyncHttpRequest(httpRequest);
        Result<Boolean> result =
            JsonUtils.toObj(httpRestResult.getData(), new NacosTypeReference<Result<Boolean>>() {
            });
        return unwrapBooleanResult(result);
    }
    
    @Override
    public Page<ConfigBasicInfo> searchConfigByDetails(String dataId, String groupName,
        String namespaceId,
        String search, String configDetail, String type, String configTags, String appName,
        int pageNo,
        int pageSize) throws NacosException {
        Map<String, String> params = new HashMap<>(8);
        params.put("dataId", dataId);
        params.put("groupName", groupName);
        params.put("namespaceId", namespaceId);
        params.put("search", search);
        params.put("configDetail", configDetail);
        params.put("type", type);
        params.put("configTags", configTags);
        params.put("appName", appName);
        params.put("pageNo", String.valueOf(pageNo));
        params.put("pageSize", String.valueOf(pageSize));
        RequestResource resource = buildRequestResource(namespaceId, groupName, dataId);
        HttpRequest httpRequest = buildRequestWithResource(resource).setHttpMethod(HttpMethod.GET)
            .setPath(Constants.AdminApiPath.CONFIG_ADMIN_PATH + "/list").setParamValue(params)
            .build();
        HttpRestResult<String> httpRestResult =
            getClientHttpProxy().executeSyncHttpRequest(httpRequest);
        Result<Page<ConfigBasicInfo>> result = JsonUtils.toObj(httpRestResult.getData(),
            new NacosTypeReference<Result<Page<ConfigBasicInfo>>>() {
            });
        return result.getData();
    }
    
    @Override
    public ConfigListenerInfo getListeners(String dataId, String groupName, String namespaceId,
        boolean aggregation)
        throws NacosException {
        Map<String, String> params = new HashMap<>(8);
        params.put("dataId", dataId);
        params.put("groupName", groupName);
        params.put("namespaceId", namespaceId);
        params.put("aggregation", String.valueOf(aggregation));
        RequestResource resource = buildRequestResource(namespaceId, groupName, dataId);
        HttpRequest httpRequest = buildRequestWithResource(resource).setHttpMethod(HttpMethod.GET)
            .setPath(Constants.AdminApiPath.CONFIG_ADMIN_PATH + "/listener").setParamValue(params)
            .build();
        HttpRestResult<String> httpRestResult =
            getClientHttpProxy().executeSyncHttpRequest(httpRequest);
        Result<ConfigListenerInfo> result = JsonUtils.toObj(httpRestResult.getData(),
            new NacosTypeReference<Result<ConfigListenerInfo>>() {
            });
        return result.getData();
    }
    
    @Override
    public boolean stopBeta(String dataId, String groupName, String namespaceId)
        throws NacosException {
        Map<String, String> params = new HashMap<>(8);
        params.put("dataId", dataId);
        params.put("groupName", groupName);
        params.put("namespaceId", namespaceId);
        RequestResource resource = buildRequestResource(namespaceId, groupName, dataId);
        HttpRequest httpRequest =
            buildRequestWithResource(resource).setHttpMethod(HttpMethod.DELETE)
                .setPath(Constants.AdminApiPath.CONFIG_ADMIN_PATH + "/beta").setParamValue(params)
                .build();
        HttpRestResult<String> httpRestResult =
            getClientHttpProxy().executeSyncHttpRequest(httpRequest);
        Result<Boolean> result =
            JsonUtils.toObj(httpRestResult.getData(), new NacosTypeReference<Result<Boolean>>() {
            });
        return unwrapBooleanResult(result);
    }
    
    @Override
    public ConfigGrayInfo queryBeta(String dataId, String groupName, String namespaceId)
        throws NacosException {
        Map<String, String> params = new HashMap<>(8);
        params.put("dataId", dataId);
        params.put("groupName", groupName);
        params.put("namespaceId", namespaceId);
        RequestResource resource = buildRequestResource(namespaceId, groupName, dataId);
        HttpRequest httpRequest = buildRequestWithResource(resource).setHttpMethod(HttpMethod.GET)
            .setPath(Constants.AdminApiPath.CONFIG_ADMIN_PATH + "/beta").setParamValue(params)
            .build();
        HttpRestResult<String> httpRestResult =
            getClientHttpProxy().executeSyncHttpRequest(httpRequest);
        Result<ConfigGrayInfo> result = JsonUtils.toObj(httpRestResult.getData(),
            new NacosTypeReference<Result<ConfigGrayInfo>>() {
            });
        return result.getData();
    }
    
    private static boolean unwrapBooleanResult(Result<Boolean> result) throws NacosException {
        if (result == null) {
            throw new NacosException(NacosException.SERVER_ERROR, "empty Result");
        }
        if (!ErrorCode.SUCCESS.getCode().equals(result.getCode())) {
            String message =
                StringUtils.isNotBlank(result.getMessage()) ? result.getMessage()
                    : "request failed";
            throw new NacosException(NacosException.SERVER_ERROR, message);
        }
        if (result.getData() == null) {
            throw new NacosException(NacosException.SERVER_ERROR, "empty boolean result data");
        }
        return result.getData();
    }
    
    @Override
    public Map<String, Object> cloneConfig(String namespaceId, List<ConfigCloneInfo> cloneInfos,
        String srcUser,
        SameConfigPolicy policy) throws NacosException {
        return cloneConfig(namespaceId, namespaceId, cloneInfos, srcUser, policy);
    }
    
    @Override
    public Map<String, Object> cloneConfig(String sourceNamespaceId, String targetNamespaceId,
        List<ConfigCloneInfo> cloneInfos, String srcUser, SameConfigPolicy policy)
        throws NacosException {
        return cloneConfigWithResult(sourceNamespaceId, targetNamespaceId, cloneInfos, srcUser,
            policy).getData();
    }
    
    @Override
    public Result<Map<String, Object>> cloneConfigWithResult(String sourceNamespaceId,
        String targetNamespaceId, List<ConfigCloneInfo> cloneInfos, String srcUser,
        SameConfigPolicy policy) throws NacosException {
        String requestSourceNamespaceId = StringUtils.isBlank(sourceNamespaceId)
            ? DEFAULT_NAMESPACE_ID : sourceNamespaceId;
        String requestTargetNamespaceId = StringUtils.isBlank(targetNamespaceId)
            ? DEFAULT_NAMESPACE_ID : targetNamespaceId;
        Map<String, String> params = new HashMap<>(8);
        params.put("namespaceId", requestTargetNamespaceId);
        params.put("sourceNamespaceId", requestSourceNamespaceId);
        params.put("srcUser", srcUser);
        params.put("policy", policy.toString());
        RequestResource resource =
            buildRequestResource(requestTargetNamespaceId, StringUtils.EMPTY, StringUtils.EMPTY);
        HttpRequest httpRequest = buildRequestWithResource(resource).setHttpMethod(HttpMethod.POST)
            .setPath(Constants.AdminApiPath.CONFIG_ADMIN_PATH + "/clone").setParamValue(params)
            .setBody(JsonUtils.toJson(cloneInfos)).build();
        HttpRestResult<String> httpRestResult =
            getClientHttpProxy().executeSyncHttpRequest(httpRequest);
        return JsonUtils.toObj(httpRestResult.getData(),
            new NacosTypeReference<Result<Map<String, Object>>>() {
            });
    }
    
    @Override
    public Page<ConfigHistoryBasicInfo> listConfigHistory(String dataId, String groupName,
        String namespaceId,
        int pageNo, int pageSize) throws NacosException {
        Map<String, String> params = new HashMap<>(8);
        params.put("dataId", dataId);
        params.put("groupName", groupName);
        params.put("namespaceId", namespaceId);
        params.put("pageNo", String.valueOf(pageNo));
        params.put("pageSize", String.valueOf(pageSize));
        RequestResource resource = buildRequestResource(namespaceId, groupName, dataId);
        HttpRequest httpRequest = buildRequestWithResource(resource).setHttpMethod(HttpMethod.GET)
            .setPath(Constants.AdminApiPath.CONFIG_HISTORY_ADMIN_PATH + "/list")
            .setParamValue(params).build();
        HttpRestResult<String> httpRestResult =
            getClientHttpProxy().executeSyncHttpRequest(httpRequest);
        Result<Page<ConfigHistoryBasicInfo>> result = JsonUtils.toObj(httpRestResult.getData(),
            new NacosTypeReference<Result<Page<ConfigHistoryBasicInfo>>>() {
            });
        return result.getData();
    }
    
    @Override
    public ConfigHistoryDetailInfo getConfigHistoryInfo(String dataId, String groupName,
        String namespaceId, Long nid)
        throws NacosException {
        Map<String, String> params = new HashMap<>(8);
        params.put("dataId", dataId);
        params.put("groupName", groupName);
        params.put("namespaceId", namespaceId);
        params.put("nid", String.valueOf(nid));
        RequestResource resource = buildRequestResource(namespaceId, groupName, dataId);
        HttpRequest httpRequest = buildRequestWithResource(resource).setHttpMethod(HttpMethod.GET)
            .setPath(Constants.AdminApiPath.CONFIG_HISTORY_ADMIN_PATH).setParamValue(params)
            .build();
        HttpRestResult<String> httpRestResult =
            getClientHttpProxy().executeSyncHttpRequest(httpRequest);
        Result<ConfigHistoryDetailInfo> result = JsonUtils.toObj(httpRestResult.getData(),
            new NacosTypeReference<Result<ConfigHistoryDetailInfo>>() {
            });
        return result.getData();
    }
    
    @Override
    public ConfigHistoryDetailInfo getPreviousConfigHistoryInfo(String dataId, String groupName,
        String namespaceId,
        Long id) throws NacosException {
        Map<String, String> params = new HashMap<>(8);
        params.put("dataId", dataId);
        params.put("groupName", groupName);
        params.put("namespaceId", namespaceId);
        params.put("id", String.valueOf(id));
        RequestResource resource = buildRequestResource(namespaceId, groupName, dataId);
        HttpRequest httpRequest = buildRequestWithResource(resource).setHttpMethod(HttpMethod.GET)
            .setPath(Constants.AdminApiPath.CONFIG_HISTORY_ADMIN_PATH + "/previous")
            .setParamValue(params).build();
        HttpRestResult<String> httpRestResult =
            getClientHttpProxy().executeSyncHttpRequest(httpRequest);
        Result<ConfigHistoryDetailInfo> result = JsonUtils.toObj(httpRestResult.getData(),
            new NacosTypeReference<Result<ConfigHistoryDetailInfo>>() {
            });
        return result.getData();
    }
    
    @Override
    public List<ConfigBasicInfo> getConfigListByNamespace(String namespaceId)
        throws NacosException {
        Map<String, String> params = new HashMap<>(8);
        params.put("namespaceId", namespaceId);
        RequestResource resource =
            buildRequestResource(namespaceId, StringUtils.EMPTY, StringUtils.EMPTY);
        HttpRequest httpRequest = buildRequestWithResource(resource).setHttpMethod(HttpMethod.GET)
            .setPath(Constants.AdminApiPath.CONFIG_HISTORY_ADMIN_PATH + "/configs")
            .setParamValue(params).build();
        HttpRestResult<String> httpRestResult =
            getClientHttpProxy().executeSyncHttpRequest(httpRequest);
        Result<List<ConfigBasicInfo>> result = JsonUtils.toObj(httpRestResult.getData(),
            new NacosTypeReference<Result<List<ConfigBasicInfo>>>() {
            });
        return result.getData();
    }
    
    @Override
    public String updateLocalCacheFromStore() throws NacosException {
        HttpRequest httpRequest = buildRequestWithResource().setHttpMethod(HttpMethod.POST)
            .setPath(Constants.AdminApiPath.CONFIG_OPS_ADMIN_PATH + "/localCache").build();
        HttpRestResult<String> httpRestResult =
            getClientHttpProxy().executeSyncHttpRequest(httpRequest);
        Result<String> result =
            JsonUtils.toObj(httpRestResult.getData(), new NacosTypeReference<Result<String>>() {
            });
        return result.getData();
    }
    
    @Override
    public String setLogLevel(String logName, String logLevel) throws NacosException {
        Map<String, String> params = new HashMap<>(8);
        params.put("logName", logName);
        params.put("logLevel", logLevel);
        
        HttpRequest httpRequest = buildRequestWithResource().setHttpMethod(HttpMethod.PUT)
            .setPath(Constants.AdminApiPath.CONFIG_OPS_ADMIN_PATH + "/log").setParamValue(params)
            .build();
        HttpRestResult<String> httpRestResult =
            getClientHttpProxy().executeSyncHttpRequest(httpRequest);
        Result<String> result =
            JsonUtils.toObj(httpRestResult.getData(), new NacosTypeReference<Result<String>>() {
            });
        return result.getData();
    }
    
    @Override
    public ConfigListenerInfo getAllSubClientConfigByIp(String ip, boolean all, String namespaceId,
        boolean aggregation)
        throws NacosException {
        Map<String, String> params = new HashMap<>(8);
        params.put("ip", ip);
        params.put("all", String.valueOf(all));
        params.put("namespaceId", namespaceId);
        params.put("aggregation", String.valueOf(aggregation));
        RequestResource resource =
            buildRequestResource(namespaceId, StringUtils.EMPTY, StringUtils.EMPTY);
        HttpRequest httpRequest = buildRequestWithResource(resource).setHttpMethod(HttpMethod.GET)
            .setPath(Constants.AdminApiPath.CONFIG_LISTENER_ADMIN_PATH).setParamValue(params)
            .build();
        HttpRestResult<String> httpRestResult =
            getClientHttpProxy().executeSyncHttpRequest(httpRequest);
        Result<ConfigListenerInfo> result = JsonUtils.toObj(httpRestResult.getData(),
            new NacosTypeReference<Result<ConfigListenerInfo>>() {
            });
        return result.getData();
    }
    
    private HttpRequest.Builder buildRequestWithResource() {
        return new HttpRequest.Builder().setResource(
            RequestResource.configBuilder().setGroup(StringUtils.EMPTY).build());
    }
    
    private HttpRequest.Builder buildRequestWithResource(RequestResource resource) {
        return new HttpRequest.Builder().setResource(resource);
    }
    
    private RequestResource buildRequestResource(String namespaceId, String groupName,
        String dataId) {
        RequestResource.Builder builder = RequestResource.configBuilder();
        builder.setNamespace(namespaceId);
        builder.setGroup(groupName);
        builder.setResource(dataId);
        return builder.build();
    }
}
