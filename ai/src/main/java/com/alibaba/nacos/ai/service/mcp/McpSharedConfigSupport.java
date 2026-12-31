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

package com.alibaba.nacos.ai.service.mcp;

import com.alibaba.nacos.api.ai.model.mcp.McpSharedConfig;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.exception.api.NacosApiException;
import com.alibaba.nacos.api.model.v2.ErrorCode;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;

import java.io.IOException;
import java.util.Map;

/**
 * Validates shared settings without converting the text stored in the server definition.
 */
final class McpSharedConfigSupport {
    
    private static final JsonFactory JSON = new JsonFactory()
        .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
    
    private McpSharedConfigSupport() {
    }
    
    static void validate(McpSharedConfig config) throws NacosApiException {
        if (config == null) {
            return;
        }
        String content = config.getContent();
        if (content == null) {
            throw invalid("content is required");
        }
        boolean json = "json".equals(config.getFormat());
        if (!json && !"yaml".equals(config.getFormat())) {
            throw invalid("format must be json or yaml");
        }
        if (content.isBlank()) {
            return;
        }
        try {
            if (json ? isJsonObject(content) : isYamlMapping(content)) {
                return;
            }
        } catch (IOException | YAMLException | IllegalArgumentException ignored) {
            // Parser diagnostics may contain the original business configuration.
        }
        throw invalid(json ? "content must be a single JSON object with unique keys"
            : "content must be a single YAML mapping with unique keys");
    }
    
    static McpSharedConfig forStorage(McpSharedConfig config) {
        return config != null && config.getContent().isBlank() ? null : config;
    }
    
    private static boolean isJsonObject(String content) throws IOException {
        try (JsonParser parser = JSON.createParser(content)) {
            if (parser.nextToken() != JsonToken.START_OBJECT) {
                return false;
            }
            parser.skipChildren();
            return parser.nextToken() == null;
        }
    }
    
    private static boolean isYamlMapping(String content) {
        LoaderOptions options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        options.setMaxAliasesForCollections(0);
        return new Yaml(new SafeConstructor(options)).load(content) instanceof Map;
    }
    
    private static NacosApiException invalid(String reason) {
        return new NacosApiException(NacosException.INVALID_PARAM,
            ErrorCode.PARAMETER_VALIDATE_ERROR, "serverSpecification.sharedConfig." + reason);
    }
}
