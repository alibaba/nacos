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

import com.alibaba.nacos.api.exception.NacosException;
import io.agentscope.core.model.transport.HttpTransportException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Test for CopilotFailureSummary.
 *
 * @author nacos
 */
class CopilotFailureSummaryTest {
    
    @Test
    void testDescribeKeepsStatusCodeWithoutResponseBody() {
        HttpTransportException failure =
            new HttpTransportException("request failed", 401, "{\"key\":\"sk-sensitive\"}");
        
        assertEquals("HTTP 401", CopilotFailureSummary.describe(failure));
    }
    
    @Test
    void testDescribeFindsWrappedTransportFailure() {
        RuntimeException failure = new RuntimeException("wrapper",
            new HttpTransportException("request failed", 503, "upstream body"));
        
        assertEquals("HTTP 503", CopilotFailureSummary.describe(failure));
    }
    
    @Test
    void testDescribeWithoutStatusCode() {
        assertEquals("HTTP transport failure",
            CopilotFailureSummary.describe(new HttpTransportException("connect failed")));
    }
    
    @Test
    void testDescribeFallsBackToExceptionType() {
        String description =
            CopilotFailureSummary.describe(new IllegalStateException("raw upstream body"));
        
        assertEquals("IllegalStateException", description);
        assertFalse(description.contains("raw upstream body"));
    }
    
    @Test
    void testDescribeHandlesNull() {
        assertEquals("unknown failure", CopilotFailureSummary.describe(null));
    }
    
    @Test
    void testUserMessageKeepsLocalConfigurationError() {
        NacosException failure =
            new NacosException(NacosException.INVALID_PARAM, "AI is not configured");
        
        assertEquals("AI is not configured", CopilotFailureSummary.userMessage(failure));
    }
    
    @Test
    void testUserMessageHidesLocalErrorWithoutMessage() {
        NacosException failure = new NacosException(NacosException.INVALID_PARAM, "   ");
        
        String message = CopilotFailureSummary.userMessage(failure);
        
        assertTrue(message.contains("请求失败"));
        assertFalse(message.contains("   "));
    }
    
    @Test
    void testUserMessageHidesUpstreamFailure() {
        HttpTransportException failure = new HttpTransportException("request failed", 429,
            "{\"error\":\"upstream detail\"}");
        
        String message = CopilotFailureSummary.userMessage(failure);
        
        assertTrue(message.contains("请求失败"));
        assertFalse(message.contains("upstream detail"));
    }
}
