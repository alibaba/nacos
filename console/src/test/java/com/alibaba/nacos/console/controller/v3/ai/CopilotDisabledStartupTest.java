/*
 * Copyright 1999-2026 Alibaba Group Holding Ltd.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.alibaba.nacos.console.controller.v3.ai;

import com.alibaba.nacos.console.proxy.config.ConfigProxy;
import com.alibaba.nacos.copilot.config.CopilotAgentManager;
import com.alibaba.nacos.copilot.config.CopilotConfiguration;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Verifies that the unconditional Copilot console controller can start while Copilot is disabled
 * or its deployment flag is invalid.
 *
 * @author nacos
 */
class CopilotDisabledStartupTest {
    
    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
        .withUserConfiguration(CopilotConfiguration.class, ConsoleCopilotConfigController.class)
        .withBean(ConfigProxy.class, () -> Mockito.mock(ConfigProxy.class))
        .withPropertyValues("nacos.deployment.type=merged");
    
    @ParameterizedTest
    @ValueSource(strings = {"false", ""})
    void controllerStartsWhenCopilotDisabled(String enabled) {
        contextRunner.withPropertyValues("nacos.copilot.enabled=" + enabled).run(context -> {
            assertNull(context.getStartupFailure(), String.valueOf(context.getStartupFailure()));
            assertNotNull(context.getBean(CopilotAgentManager.class));
            assertNotNull(context.getBean(ConsoleCopilotConfigController.class));
        });
    }
}
