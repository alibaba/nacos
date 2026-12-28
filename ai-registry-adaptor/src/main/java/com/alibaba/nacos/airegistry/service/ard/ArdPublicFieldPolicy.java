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

package com.alibaba.nacos.airegistry.service.ard;

import com.alibaba.nacos.ai.model.search.AiResourceSearchResult;
import com.alibaba.nacos.ai.service.search.AiResourceSearchPath;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Public discovery metadata is independent of index control fields and representation selection. */
final class ArdPublicFieldPolicy {
    
    static final Set<String> TERMS = Set.of("type", "displayName", "description", "tags",
        "capabilities", "representativeQueries", "version", "metadata", "publisher", "source",
        "updatedAt", "identifier", "url", "data", "digest", "trustManifests");
    
    static final Set<String> METADATA = Set.of("namespaceId", "resourceType", "resourceName",
        "resourceVersion", "scope", "entrypoint", "mcpName", "mcpServerId", "protocol",
        "frontProtocol", "enabled", "status", "websiteUrl", "iconUrl", "provider", "owner",
        "contentDigest", "inputTypes", "outputTypes", "sideEffects", "riskLevel", "notFor",
        "createdAt");
    
    private ArdPublicFieldPolicy() {
    }
    
    static Map<String, Object> metadata(AiResourceSearchResult item) {
        Map<String, Object> fields = new LinkedHashMap<>();
        item.getMetadata().forEach((name, value) -> {
            if (METADATA.contains(name) && (value == null || value instanceof String
                || value instanceof Number || value instanceof Boolean)) {
                fields.put(name, value);
            }
        });
        if (item.getGmtCreate() != null) {
            fields.put("createdAt", item.getGmtCreate().toInstant().toString());
        }
        return fields;
    }
    
    static List<String> values(ArdFilterPath path, Object value) {
        if (path.selectors() == null && value instanceof List<?> array) {
            return array.stream().filter(String.class::isInstance).map(String.class::cast).toList();
        }
        return AiResourceSearchPath.strings(value,
            path.selectors() == null ? List.of() : path.selectors());
    }
}
