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

import io.agentscope.core.model.transport.HttpRequest;
import io.agentscope.core.model.transport.HttpTransportException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Test for CopilotHttpTransport.
 *
 * @author nacos
 */
class CopilotHttpTransportTest {
    
    private final CopilotHttpTransport transport = new CopilotHttpTransport(
        new CopilotOutboundAddressPolicy(() -> "", host -> {
            throw new IllegalStateException("unexpected resolution of " + host);
        }));
    
    @Test
    void testLegacyPrivateLiteralIsRejectedBeforeConnecting() {
        HttpRequest request = new HttpRequest.Builder()
            .url("https://127.1:1/")
            .method("GET")
            .build();
        
        HttpTransportException failure =
            assertThrows(HttpTransportException.class, () -> transport.execute(request));
        
        assertTrue(failure.getMessage().contains("private or local"), failure.getMessage());
    }
    
    @Test
    void testPlainHttpIsRejectedBeforeConnecting() {
        HttpRequest request = new HttpRequest.Builder()
            .url("http://llm.example.com/")
            .method("GET")
            .build();
        
        HttpTransportException failure =
            assertThrows(HttpTransportException.class, () -> transport.execute(request));
        
        assertTrue(failure.getMessage().contains("https"), failure.getMessage());
    }
}
