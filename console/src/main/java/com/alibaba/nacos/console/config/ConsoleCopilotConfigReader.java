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

package com.alibaba.nacos.console.config;

import com.alibaba.nacos.api.config.model.ConfigDetailInfo;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.common.utils.NamespaceUtil;
import com.alibaba.nacos.console.proxy.config.ConfigProxy;
import com.alibaba.nacos.copilot.config.CopilotAgentManager;
import com.alibaba.nacos.copilot.config.CopilotConfigStorage;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Points the Copilot runtime at the same configuration read path as the Console API.
 *
 * @author nacos
 */
@Component
public class ConsoleCopilotConfigReader implements SmartInitializingSingleton {
    
    private static final String CONFIG_DATA_ID = "copilot-config.json";
    
    private static final String CONFIG_GROUP = "nacos-copilot";
    
    private final ConfigProxy configProxy;
    
    private final CopilotConfigStorage configStorage;
    
    private final CopilotAgentManager agentManager;
    
    @Value("${nacos.copilot.config.namespace:public}")
    private String configNamespace;
    
    public ConsoleCopilotConfigReader(ConfigProxy configProxy, CopilotConfigStorage configStorage,
        CopilotAgentManager agentManager) {
        this.configProxy = configProxy;
        this.configStorage = configStorage;
        this.agentManager = agentManager;
    }
    
    @Override
    public void afterSingletonsInstantiated() {
        configStorage.registerConfigReader(this::readStoredConfig);
        agentManager.init();
    }
    
    private ConfigDetailInfo readStoredConfig() {
        try {
            return configProxy.getConfigDetail(CONFIG_DATA_ID, CONFIG_GROUP,
                NamespaceUtil.processNamespaceParameter(configNamespace));
        } catch (NacosException e) {
            throw new IllegalStateException("Failed to read stored Copilot configuration", e);
        }
    }
}
