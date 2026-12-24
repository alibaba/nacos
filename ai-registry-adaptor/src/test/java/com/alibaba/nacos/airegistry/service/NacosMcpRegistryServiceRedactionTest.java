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

package com.alibaba.nacos.airegistry.service;

import com.alibaba.nacos.api.ai.model.mcp.registry.Input;
import com.alibaba.nacos.api.ai.model.mcp.registry.KeyValueInput;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests redaction of MCP registry credentials.
 *
 * @author nacos
 */
class NacosMcpRegistryServiceRedactionTest {
    
    private final NacosMcpRegistryService service = new NacosMcpRegistryService(null, null);
    
    @Test
    void shouldRedactSensitiveHeaderAndEnvironmentValues() {
        assertRedacted(keyValue("Authorization", "Bearer secret"));
        assertRedacted(keyValue("X-API-Key", "key"));
        assertRedacted(keyValue("OPENAI_API_KEY", "sk"));
        assertRedacted(keyValue("DATABASE_URL", "postgres://user:pass@host/db"));
        KeyValueInput secretFlag = keyValue("CustomValue", "secret");
        secretFlag.setIsSecret(Boolean.TRUE);
        assertRedacted(secretFlag);
        KeyValueInput normal = keyValue("Accept", "application/json");
        KeyValueInput redacted = (KeyValueInput) reflectionRedact(normal);
        assertEquals("application/json", redacted.getValue());
        assertFalse(Boolean.TRUE.equals(redacted.getIsSecret()));
        KeyValueInput maxTokens = (KeyValueInput) reflectionRedact(keyValue("MAX_TOKENS", "128"));
        assertEquals("128", maxTokens.getValue());
    }
    
    @Test
    void shouldRedactSensitiveVariableValues() {
        KeyValueInput input = keyValue("Request", "plain");
        java.util.Map<String, Input> variables = new java.util.LinkedHashMap<>();
        Input tokenVariable = new Input();
        tokenVariable.setValue("token-value");
        variables.put("API_TOKEN", tokenVariable);
        Input plainVariable = new Input();
        plainVariable.setValue("plain-value");
        variables.put("PUBLIC_HOST", plainVariable);
        input.setVariables(variables);
        KeyValueInput redacted = (KeyValueInput) reflectionRedact(input);
        assertEquals("plain", redacted.getValue());
        assertEquals("******", redacted.getVariables().get("API_TOKEN").getValue());
        assertTrue(redacted.getVariables().get("API_TOKEN").getIsSecret());
        assertEquals("plain-value", redacted.getVariables().get("PUBLIC_HOST").getValue());
    }
    
    private void assertRedacted(KeyValueInput input) {
        KeyValueInput redacted = (KeyValueInput) reflectionRedact(input);
        assertEquals("******", redacted.getValue());
        assertTrue(Boolean.TRUE.equals(redacted.getIsSecret()));
    }
    
    private Object reflectionRedact(KeyValueInput input) {
        return ReflectionTestUtils.invokeMethod(service, "redactInput", input);
    }
    
    private KeyValueInput keyValue(String name, String value) {
        KeyValueInput input = new KeyValueInput();
        input.setName(name);
        input.setValue(value);
        return input;
    }
}
