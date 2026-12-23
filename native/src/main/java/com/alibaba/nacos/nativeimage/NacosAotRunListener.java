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

package com.alibaba.nacos.nativeimage;

import com.alibaba.nacos.NacosServerBasicApplication;
import com.alibaba.nacos.NacosServerWebApplication;
import com.alibaba.nacos.airegistry.NacosAiRegistry;
import com.alibaba.nacos.console.NacosConsole;
import com.alibaba.nacos.core.listener.startup.NacosStartUp;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.SpringApplicationRunListener;
import org.springframework.core.Ordered;

import java.util.Set;

/**
 * Selects the generated AOT initializer for each Nacos application context.
 */
public class NacosAotRunListener implements SpringApplicationRunListener, Ordered {
    
    public NacosAotRunListener(SpringApplication application, String[] args) {
        String phase = phase(application.getAllSources());
        if (phase != null) {
            NacosAotInitializer.configure(application, phase);
        }
    }
    
    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
    
    static String phase(Set<Object> sources) {
        if (sources.contains(NacosServerBasicApplication.class)) {
            return NacosStartUp.CORE_START_UP_PHASE;
        }
        if (sources.contains(NacosServerWebApplication.class)) {
            return NacosStartUp.WEB_START_UP_PHASE;
        }
        if (sources.contains(NacosConsole.class)) {
            return NacosStartUp.CONSOLE_START_UP_PHASE;
        }
        if (sources.contains(NacosAiRegistry.class)) {
            return NacosStartUp.AI_REGISTRY_START_UP_PHASE;
        }
        return null;
    }
}
