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

package com.alibaba.nacos.ai.storage;

import com.alibaba.nacos.ai.constant.Constants;
import com.alibaba.nacos.api.ai.utils.AgentValidationUtils;
import com.alibaba.nacos.common.utils.StringUtils;
import com.alibaba.nacos.plugin.ai.storage.model.StorageKey;

import static com.alibaba.nacos.ai.storage.NacosConfigAiResourceStorage.RESOURCE_TYPE_AGENTSPEC;
import static com.alibaba.nacos.ai.storage.NacosConfigAiResourceStorage.RESOURCE_TYPE_PROMPT;
import static com.alibaba.nacos.ai.storage.NacosConfigAiResourceStorage.RESOURCE_TYPE_SKILL;

/**
 * Parses the logical keys shared by AI storage providers before backend-specific encoding.
 */
public final class AiResourceStorageKeyParser {
    
    static final String AGENT_VERSION_GROUP = "agent-version";
    
    private static final String AGENT_VERSION_DATA_ID_PREFIX = "agent__";
    
    private static final String AGENT_VERSION_DATA_ID_SEPARATOR = "__";
    
    private static final String AGENT_VERSION_DATA_ID_SUFFIX = ".json";
    
    private static final int MAX_ENCODED_AGENT_ID_LENGTH = 260;
    
    private AiResourceStorageKeyParser() {
    }
    
    /**
     * Parse legacy Skill and typed version keys, or an Agent/MCP group and opaque data ID.
     */
    public static KeyParts parse(StorageKey storageKey) {
        if (storageKey == null || StringUtils.isBlank(storageKey.getKey())) {
            throw new IllegalArgumentException("StorageKey.key is blank");
        }
        KeyParts mcpParts = parseMcpStorageKey(storageKey.getKey());
        if (mcpParts != null) {
            return mcpParts;
        }
        String[] agentVersionParts = storageKey.getKey().split(":", -1);
        if (agentVersionParts.length == 3 && AGENT_VERSION_GROUP.equals(agentVersionParts[1])
            && agentVersionParts[2].startsWith(AGENT_VERSION_DATA_ID_PREFIX)) {
            String namespaceId = agentVersionParts[0];
            String dataId = agentVersionParts[2];
            AgentValidationUtils.validateNamespaceId(namespaceId);
            validateAgentVersionDataId(dataId);
            return new KeyParts(namespaceId, null, null, null, AGENT_VERSION_GROUP, dataId);
        }
        String[] parts = storageKey.getKey().split(":", 5);
        if (parts.length == 5 && !StringUtils.isBlank(parts[0]) && !StringUtils.isBlank(parts[1])
            && !StringUtils.isBlank(parts[2]) && !StringUtils.isBlank(parts[3])
            && !StringUtils.isBlank(parts[4])) {
            // 5-part typed format: namespaceId:resourceType:name:version:filePath
            String namespaceId = parts[0];
            String resourceType = parts[1];
            String name = parts[2];
            String version = parts[3];
            String filePath = parts[4];
            if (!RESOURCE_TYPE_AGENTSPEC.equals(resourceType)
                && !RESOURCE_TYPE_SKILL.equals(resourceType)
                && !RESOURCE_TYPE_PROMPT.equals(resourceType)) {
                throw new IllegalArgumentException("Unknown resource type: " + resourceType);
            }
            return new KeyParts(namespaceId, resourceType, name, version, null, filePath);
        }
        // Fall back to legacy 4-part format (Skill): namespaceId:name:version:filePath
        String[] legacyParts = storageKey.getKey().split(":", 4);
        // parts[2] (version) may be blank for manifest keys
        if (legacyParts.length != 4 || StringUtils.isBlank(legacyParts[0])
            || StringUtils.isBlank(legacyParts[1])
            || StringUtils.isBlank(legacyParts[3])) {
            throw new IllegalArgumentException(
                "Invalid StorageKey.key, expected namespaceId:name:version:filePath or "
                    + "namespaceId:resourceType:name:version:filePath, got: "
                    + storageKey.getKey());
        }
        String namespaceId = legacyParts[0];
        String skillName = legacyParts[1];
        String version = legacyParts[2];
        String filePath = legacyParts[3];
        return new KeyParts(namespaceId, RESOURCE_TYPE_SKILL, skillName, version, null, filePath);
    }
    
    private static KeyParts parseMcpStorageKey(String key) {
        int namespaceSeparator = key.indexOf(':');
        if (namespaceSeparator < 0) {
            return null;
        }
        int groupSeparator = key.indexOf(':', namespaceSeparator + 1);
        if (groupSeparator < 0) {
            return null;
        }
        String group = key.substring(namespaceSeparator + 1, groupSeparator);
        if (!isMcpStorageGroup(group)) {
            return null;
        }
        String namespaceId = key.substring(0, namespaceSeparator);
        String dataId = key.substring(groupSeparator + 1);
        if (!isMcpStorageDataId(group, dataId)) {
            return null;
        }
        AgentValidationUtils.validateNamespaceId(namespaceId);
        return new KeyParts(namespaceId, null, null, null, group, dataId);
    }
    
    private static boolean isMcpStorageDataId(String group, String dataId) {
        String suffix;
        if (Constants.MCP_SERVER_GROUP.equals(group)) {
            suffix = Constants.MCP_SERVER_SPEC_DATA_ID_SUFFIX;
        } else if (Constants.MCP_SERVER_TOOL_GROUP.equals(group)) {
            suffix = Constants.MCP_SERVER_TOOL_DATA_ID_SUFFIX;
        } else {
            suffix = Constants.MCP_SERVER_RESOURCE_DATA_ID_SUFFIX;
        }
        return dataId.length() > suffix.length() && dataId.endsWith(suffix);
    }
    
    static boolean isMcpStorageGroup(String group) {
        return Constants.MCP_SERVER_GROUP.equals(group)
            || Constants.MCP_SERVER_TOOL_GROUP.equals(group)
            || Constants.MCP_SERVER_RESOURCE_GROUP.equals(group);
    }
    
    private static void validateAgentVersionDataId(String dataId) {
        if (dataId == null || !dataId.startsWith(AGENT_VERSION_DATA_ID_PREFIX)
            || !dataId.endsWith(AGENT_VERSION_DATA_ID_SUFFIX)) {
            throw new IllegalArgumentException("Invalid Agent Version dataId: " + dataId);
        }
        int separatorIndex = dataId.indexOf(AGENT_VERSION_DATA_ID_SEPARATOR,
            AGENT_VERSION_DATA_ID_PREFIX.length());
        if (separatorIndex < 0) {
            throw new IllegalArgumentException("Invalid Agent Version dataId: " + dataId);
        }
        String encodedAgentId = dataId.substring(AGENT_VERSION_DATA_ID_PREFIX.length(),
            separatorIndex);
        String version = dataId.substring(separatorIndex + AGENT_VERSION_DATA_ID_SEPARATOR.length(),
            dataId.length() - AGENT_VERSION_DATA_ID_SUFFIX.length());
        validateEncodedAgentId(encodedAgentId);
        AgentValidationUtils.validateVersion(version);
    }
    
    private static void validateEncodedAgentId(String encodedAgentId) {
        if (StringUtils.isBlank(encodedAgentId)
            || encodedAgentId.length() > MAX_ENCODED_AGENT_ID_LENGTH) {
            throw new IllegalArgumentException("Invalid encodedAgentId: " + encodedAgentId);
        }
        for (int i = 0; i < encodedAgentId.length(); i++) {
            char current = encodedAgentId.charAt(i);
            boolean asciiLetterOrDigit = current >= 'A' && current <= 'Z'
                || current >= 'a' && current <= 'z'
                || current >= '0' && current <= '9';
            if (!asciiLetterOrDigit && current != '-') {
                throw new IllegalArgumentException("Invalid encodedAgentId: " + encodedAgentId);
            }
        }
    }
    
    /**
     * For group keys only namespaceId, group and dataId are set. For version keys dataId is
     * the relative file path and group is unset.
     */
    public record KeyParts(String namespaceId, String resourceType, String name, String version,
        String group, String dataId) {
    }
}
