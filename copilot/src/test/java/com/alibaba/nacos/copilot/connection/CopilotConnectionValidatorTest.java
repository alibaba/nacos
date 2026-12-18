/*
 * Copyright 1999-2025 Alibaba Group Holding Ltd.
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

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Test for CopilotConnectionValidator.
 *
 * @author nacos
 */
class CopilotConnectionValidatorTest {
    
    private final CopilotConnectionValidator validator = new CopilotConnectionValidator();
    
    @Test
    void testMissingProviderIdIsInvalid() {
        CopilotModelConnection connection = CopilotModelConnection.builder()
            .name("broken")
            .model("qwen-max")
            .build();
        
        CopilotModelConnection validated = validator.validate(connection);
        
        assertFalse(validated.isConfigValid());
        assertTrue(validated.getInvalidReason().contains("providerId"));
    }
    
    @Test
    void testMissingModelIsInvalid() {
        CopilotModelConnection connection = CopilotModelConnection.builder()
            .name("broken")
            .providerId("dashscope")
            .build();
        
        CopilotModelConnection validated = validator.validate(connection);
        
        assertFalse(validated.isConfigValid());
        assertTrue(validated.getInvalidReason().contains("model"));
    }
    
    @Test
    void testLegacyConnectionWithoutApiKeyIsAValidDeclaration() {
        CopilotModelConnection connection = CopilotModelConnection.builder()
            .name("legacy")
            .providerId("dashscope")
            .model("qwen-max")
            .source(ConnectionSource.LEGACY)
            .build();
        
        CopilotModelConnection validated = validator.validate(connection);
        
        assertTrue(validated.isConfigValid());
        assertNull(validated.getInvalidReason());
    }
    
    @Test
    void testDisabledConnectionIsAValidDeclaration() {
        CopilotModelConnection connection = CopilotModelConnection.builder()
            .name("prod-qwen")
            .providerId("dashscope")
            .model("qwen-max")
            .enabled(false)
            .source(ConnectionSource.DEPLOYMENT)
            .build();
        
        CopilotModelConnection validated = validator.validate(connection);
        
        assertTrue(validated.isConfigValid());
    }
    
    @Test
    void testExplicitlyClearedDeploymentApiKeyIsAValidDeclaration() {
        CopilotModelConnection connection = CopilotModelConnection.builder()
            .name("prod-qwen")
            .providerId("dashscope")
            .model("qwen-max")
            .apiKey("")
            .source(ConnectionSource.DEPLOYMENT)
            .build();
        
        CopilotModelConnection validated = validator.validate(connection);
        
        assertTrue(validated.isConfigValid());
    }
    
    @Test
    void testUnresolvableProviderIsAValidDeclaration() {
        CopilotModelConnection connection = CopilotModelConnection.builder()
            .name("prod-openai")
            .providerId("openai")
            .model("gpt-4")
            .apiKey("key")
            .source(ConnectionSource.DEPLOYMENT)
            .build();
        
        CopilotModelConnection validated = validator.validate(connection);
        
        assertTrue(validated.isConfigValid());
    }
    
    @Test
    void testPreMarkedInvalidConnectionKeepsItsReason() {
        CopilotModelConnection connection = CopilotModelConnection.builder()
            .name("broken")
            .source(ConnectionSource.DEPLOYMENT)
            .priority(10)
            .configValid(false)
            .invalidReason("invalid declaration: stream must be a boolean")
            .build();
        
        CopilotModelConnection validated = validator.validate(connection);
        
        assertSame(connection, validated);
        assertFalse(validated.isConfigValid());
        assertEquals("invalid declaration: stream must be a boolean", validated.getInvalidReason());
    }
    
    @Test
    void testPreMarkedInvalidConnectionWithoutReasonIsRevalidated() {
        CopilotModelConnection connection = CopilotModelConnection.builder()
            .name("prod-qwen")
            .providerId("dashscope")
            .model("qwen-max")
            .configValid(false)
            .invalidReason("   ")
            .build();
        
        CopilotModelConnection validated = validator.validate(connection);
        
        assertTrue(validated.isConfigValid());
        assertNull(validated.getInvalidReason());
    }
    
    @Test
    void testBaseUrlWithoutHostIsInvalid() {
        CopilotModelConnection validated = validator.validate(
            deploymentConnection("https:///v1"));
        
        assertFalse(validated.isConfigValid());
        assertTrue(validated.getInvalidReason().contains("scheme and a host"));
    }
    
    @Test
    void testHttpBaseUrlIsAValidDeclaration() {
        CopilotModelConnection validated = validator.validate(
            deploymentConnection("http://llm.example.com"));
        
        assertTrue(validated.isConfigValid());
        assertNull(validated.getInvalidReason());
    }
    
    @Test
    void testHttpsBaseUrlIsAValidDeclaration() {
        CopilotModelConnection validated = validator.validate(
            deploymentConnection("https://llm.example.com/v1"));
        
        assertTrue(validated.isConfigValid());
    }
    
    @Test
    void testMalformedBaseUrlIsInvalid() {
        CopilotModelConnection validated = validator.validate(
            deploymentConnection("not a url"));
        
        assertFalse(validated.isConfigValid());
        assertTrue(validated.getInvalidReason().contains("valid URI"));
    }
    
    @Test
    void testBaseUrlWithoutSchemeIsInvalid() {
        CopilotModelConnection validated = validator.validate(
            deploymentConnection("llm.example.com/v1"));
        
        assertFalse(validated.isConfigValid());
        assertTrue(validated.getInvalidReason().contains("scheme"));
    }
    
    private CopilotModelConnection deploymentConnection(String baseUrl) {
        return CopilotModelConnection.builder()
            .name("prod-qwen")
            .providerId("dashscope")
            .model("qwen-max")
            .apiKey("key")
            .baseUrl(baseUrl)
            .source(ConnectionSource.DEPLOYMENT)
            .build();
    }
}
