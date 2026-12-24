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

package com.alibaba.nacos.airegistry.config;

import com.alibaba.nacos.airegistry.controller.McpRegistryController;
import com.alibaba.nacos.core.auth.AuthConfig;
import com.alibaba.nacos.core.code.ControllerMethodsCache;
import com.alibaba.nacos.core.context.remote.HttpRequestContextConfig;
import jakarta.annotation.PostConstruct;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import java.util.Set;

/**
 * Registers request authentication and request-context filters for MCP Registry endpoints.
 *
 * @author nacos
 */
@Configuration
@ConditionalOnProperty(name = "nacos.ai.mcp.registry.enabled", havingValue = "true")
@Import({AuthConfig.class, HttpRequestContextConfig.class})
public class McpRegistryWebConfiguration {
    
    private final ControllerMethodsCache methodsCache;
    
    public McpRegistryWebConfiguration(ControllerMethodsCache methodsCache) {
        this.methodsCache = methodsCache;
    }
    
    @PostConstruct
    public void init() {
        methodsCache.initClassMethod(Set.of(McpRegistryController.class));
    }
}
