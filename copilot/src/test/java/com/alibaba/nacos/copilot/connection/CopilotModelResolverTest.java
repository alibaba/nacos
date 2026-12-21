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

package com.alibaba.nacos.copilot.connection;

import io.agentscope.core.model.Model;
import io.agentscope.core.model.ModelCreationContext;
import io.agentscope.core.model.ModelRegistry;
import io.agentscope.core.model.transport.HttpTransport;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;

/**
 * Test for CopilotModelResolver.
 *
 * @author nacos
 */
class CopilotModelResolverTest {
    
    @Test
    void testResolveForwardsGuardedTransportIntoTheCreationContext() {
        CopilotHttpTransport transport = mock(CopilotHttpTransport.class);
        CopilotModelResolver resolver = new CopilotModelResolver(transport);
        CopilotModelConnection connection = CopilotModelConnection.builder()
            .name("prod-qwen")
            .providerId("dashscope")
            .model("qwen-max")
            .apiKey("key")
            .build();
        Model expected = mock(Model.class);
        try (MockedStatic<ModelRegistry> registry = mockStatic(ModelRegistry.class)) {
            registry.when(() -> ModelRegistry.resolve(eq("dashscope:qwen-max"), any()))
                .thenReturn(expected);
            
            assertSame(expected, resolver.resolve(connection));
            
            ArgumentCaptor<ModelCreationContext> context =
                ArgumentCaptor.forClass(ModelCreationContext.class);
            registry.verify(() -> ModelRegistry.resolve(eq("dashscope:qwen-max"),
                context.capture()));
            assertSame(transport, context.getValue().component(HttpTransport.class));
        }
    }
}
