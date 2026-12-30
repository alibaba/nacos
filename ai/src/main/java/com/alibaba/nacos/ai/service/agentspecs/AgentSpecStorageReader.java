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

package com.alibaba.nacos.ai.service.agentspecs;

import com.alibaba.nacos.ai.storage.NacosConfigAiResourceStorage;
import com.alibaba.nacos.ai.utils.AiResourceArchiveCodec;
import com.alibaba.nacos.ai.utils.AiResourceVersionStorageJsonUtil;
import com.alibaba.nacos.api.ai.model.agentspecs.AgentSpec;
import com.alibaba.nacos.api.ai.model.agentspecs.AgentSpecResource;
import com.alibaba.nacos.api.ai.model.agentspecs.AgentSpecUtils;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.exception.api.NacosApiException;
import com.alibaba.nacos.api.model.v2.ErrorCode;
import com.alibaba.nacos.common.utils.JacksonUtils;
import com.alibaba.nacos.common.utils.StringUtils;
import com.alibaba.nacos.plugin.ai.storage.AiResourceStorageRouter;
import com.alibaba.nacos.plugin.ai.storage.model.StorageKey;
import com.fasterxml.jackson.core.type.TypeReference;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads canonical AgentSpec version packages from their persisted storage provider.
 *
 * @author Nacos
 */
@Service
public class AgentSpecStorageReader {
    
    private static final String DEFAULT_PROVIDER = NacosConfigAiResourceStorage.TYPE;
    
    private final AiResourceStorageRouter storageRouter;
    
    public AgentSpecStorageReader() {
        this(AiResourceStorageRouter.getInstance());
    }
    
    AgentSpecStorageReader(AiResourceStorageRouter storageRouter) {
        this.storageRouter = storageRouter;
    }
    
    /**
     * Load one complete AgentSpec package without applying request visibility.
     *
     * @param namespaceId namespace identifier
     * @param agentSpecName AgentSpec name
     * @param version exact version
     * @param storageJson persisted storage descriptor
     * @return complete AgentSpec package
     * @throws NacosException when the canonical package is unavailable
     */
    public AgentSpec read(String namespaceId, String agentSpecName, String version,
        String storageJson) throws NacosException {
        return load(namespaceId, agentSpecName, version, storageJson, false, false);
    }
    
    /**
     * Fail before a review or fork if any referenced file is absent.
     */
    public AgentSpec readComplete(String namespaceId, String agentSpecName, String version,
        String storageJson) throws NacosException {
        return load(namespaceId, agentSpecName, version, storageJson, false, true);
    }
    
    /**
     * Read only the manifest, including the first entry of a bundle.
     */
    public AgentSpec readMeta(String namespaceId, String agentSpecName, String version,
        String storageJson) throws NacosException {
        return load(namespaceId, agentSpecName, version, storageJson, true, false);
    }
    
    private AgentSpec load(String namespaceId, String agentSpecName, String version,
        String storageJson, boolean metaOnly, boolean requireComplete) throws NacosException {
        Map<String, Object> descriptor = descriptor(storageJson);
        String provider =
            provider(descriptor);
        boolean archived = AiResourceVersionStorageJsonUtil.isArchive(descriptor);
        String main = AgentSpecUtils.AGENTSPEC_MAIN_DATA_ID;
        String file =
            archived ? AiResourceVersionStorageJsonUtil.requireArchiveFile(descriptor) : main;
        StorageKey key = buildKey(provider, namespaceId, agentSpecName, version, file);
        byte[] bytes = storageRouter.route(key).get(key);
        if (bytes == null) {
            throw new NacosApiException(NacosException.NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND,
                "AgentSpec not found: " + agentSpecName + "@" + version);
        }
        Map<String, byte[]> entries = null;
        if (archived) {
            if (metaOnly) {
                bytes = AiResourceArchiveCodec.AGENT_SPEC.readMain(bytes);
            } else {
                entries = AiResourceArchiveCodec.AGENT_SPEC.decode(bytes,
                    AiResourceVersionStorageJsonUtil.requireFiles(storageJson));
                bytes = entries.get(main);
            }
        }
        AgentSpecMainConfig config = JacksonUtils.toObj(new String(bytes, StandardCharsets.UTF_8),
            AgentSpecMainConfig.class);
        AgentSpec result = toAgentSpec(namespaceId, config);
        Map<String, AgentSpecResource> resources = new HashMap<>();
        if (config.getResources() != null) {
            for (AgentSpecResourceRef ref : config.getResources()) {
                if (ref == null) {
                    if (archived || requireComplete) {
                        throw new NacosException(NacosException.SERVER_ERROR,
                            "Invalid AgentSpec resource reference");
                    }
                    continue;
                }
                String id = AgentSpecUtils.generateResourceId(ref.getType(), ref.getName());
                AgentSpecResource resource;
                if (metaOnly) {
                    resource = new AgentSpecResource();
                    resource.setName(ref.getName());
                    resource.setType(ref.getType());
                } else {
                    String path = NacosConfigAiResourceStorage.getAgentSpecResourceFilePath(
                        ref.getType(), ref.getName());
                    StorageKey resourceKey =
                        buildKey(provider, namespaceId, agentSpecName, version, path);
                    byte[] content =
                        entries == null ? storageRouter.route(resourceKey).get(resourceKey)
                            : entries.get(path);
                    if (content == null) {
                        if (archived || requireComplete) {
                            throw new NacosApiException(NacosException.NOT_FOUND,
                                ErrorCode.RESOURCE_NOT_FOUND,
                                "Missing AgentSpec resource: " + agentSpecName + "@" + version + "/"
                                    + path);
                        }
                        continue;
                    }
                    resource = JacksonUtils.toObj(new String(content, StandardCharsets.UTF_8),
                        AgentSpecResource.class);
                    if (archived && (resource == null || !id.equals(
                        AgentSpecUtils.generateResourceId(resource.getType(),
                            resource.getName())))) {
                        throw new NacosException(NacosException.SERVER_ERROR,
                            "AgentSpec archive resource mismatch");
                    }
                }
                resources.put(id, resource);
            }
        }
        if (entries != null && entries.size() != resources.size() + 1) {
            throw new NacosException(NacosException.SERVER_ERROR,
                "AgentSpec archive manifest mismatch");
        }
        result.setResource(resources);
        return result;
    }
    
    private StorageKey buildKey(String provider, String namespaceId, String agentSpecName,
        String version, String path) {
        return NacosConfigAiResourceStorage.buildStorageKey(provider, namespaceId,
            NacosConfigAiResourceStorage.RESOURCE_TYPE_AGENTSPEC, agentSpecName, version, path);
    }
    
    private AgentSpec toAgentSpec(String namespaceId, AgentSpecMainConfig mainConfig) {
        AgentSpec result = new AgentSpec();
        result.setNamespaceId(namespaceId);
        result.setName(mainConfig.getName());
        result.setDescription(mainConfig.getDescription());
        result.setContent(mainConfig.getContent());
        return result;
    }
    
    static String provider(Map<String, Object> descriptor) {
        return descriptor.get("provider") instanceof String value && StringUtils.isNotBlank(value)
            ? value.trim() : DEFAULT_PROVIDER;
    }
    
    static Map<String, Object> descriptor(String storageJson) {
        if (StringUtils.isNotBlank(storageJson)) {
            try {
                Map<String, Object> storage = JacksonUtils.toObj(storageJson,
                    new TypeReference<Map<String, Object>>() {
                    });
                if (storage != null) {
                    return storage;
                }
            } catch (Exception e) {
                // Historical non-JSON descriptors use per-file Config storage.
                org.slf4j.LoggerFactory.getLogger(AgentSpecStorageReader.class)
                    .debug("Reading a legacy AgentSpec descriptor from Config", e);
            }
        }
        return Map.of();
    }
    
    private static class AgentSpecMainConfig {
        
        private String name;
        
        private String description;
        
        private String content;
        
        private List<AgentSpecResourceRef> resources;
        
        public String getName() {
            return name;
        }
        
        public void setName(String name) {
            this.name = name;
        }
        
        public String getDescription() {
            return description;
        }
        
        public void setDescription(String description) {
            this.description = description;
        }
        
        public String getContent() {
            return content;
        }
        
        public void setContent(String content) {
            this.content = content;
        }
        
        public List<AgentSpecResourceRef> getResources() {
            return resources;
        }
        
        public void setResources(List<AgentSpecResourceRef> resources) {
            this.resources = resources;
        }
    }
    
    private static class AgentSpecResourceRef {
        
        private String name;
        
        private String type;
        
        public String getName() {
            return name;
        }
        
        public void setName(String name) {
            this.name = name;
        }
        
        public String getType() {
            return type;
        }
        
        public void setType(String type) {
            this.type = type;
        }
    }
}
