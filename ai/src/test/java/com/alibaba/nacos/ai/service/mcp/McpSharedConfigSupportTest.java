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
import com.alibaba.nacos.api.exception.api.NacosApiException;
import com.alibaba.nacos.api.model.v2.ErrorCode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class McpSharedConfigSupportTest {
    
    @Test
    void validateOptionalConfigAndClear() throws Exception {
        McpSharedConfigSupport.validate(null);
        McpSharedConfig clear = config("json", "  \n");
        McpSharedConfigSupport.validate(clear);
        assertNull(McpSharedConfigSupport.forStorage(clear));
        assertInvalid(config("json", null));
        assertInvalid(config(null, "{}"));
        assertInvalid(config("toml", ""));
    }
    
    @ParameterizedTest
    @ValueSource(strings = {"{", "{} {}", "[]", "null", "1", "{\"a\":1,\"a\":2}", "{\"a\":42,}"})
    void rejectInvalidJson(String content) {
        assertInvalid(config("json", content));
    }
    
    @ParameterizedTest
    @ValueSource(strings = {"- list", "a: [", "# empty", "a: 1\na: 2", "a: 1\n---\nb: 2",
        "a: !!java.lang.String value", "a: &a [*a]"})
    void rejectInvalidYaml(String content) {
        assertInvalid(config("yaml", content));
    }
    
    @Test
    void rejectMalformedDocumentsWithoutEchoingContent() {
        assertInvalid(config("yaml", "private-text: ["));
        assertInvalid(config("json", "{\"private-text\": }"));
    }
    
    private void assertInvalid(McpSharedConfig config) {
        NacosApiException error = assertThrows(NacosApiException.class,
            () -> McpSharedConfigSupport.validate(config));
        assertEquals(ErrorCode.PARAMETER_VALIDATE_ERROR.getCode(), error.getDetailErrCode());
        assertFalse(error.getErrMsg().contains("private-text"));
        assertNull(error.getCause());
    }
    
    private McpSharedConfig config(String format, String content) {
        McpSharedConfig config = new McpSharedConfig();
        config.setFormat(format);
        config.setContent(content);
        return config;
    }
}
