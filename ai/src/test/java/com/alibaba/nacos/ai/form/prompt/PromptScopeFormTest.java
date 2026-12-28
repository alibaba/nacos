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

package com.alibaba.nacos.ai.form.prompt;

import com.alibaba.nacos.api.exception.api.NacosApiException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PromptScopeFormTest {
    
    @Test
    void validateShouldPassForBuiltInScopes() {
        PromptScopeForm form = new PromptScopeForm();
        form.setPromptKey("prompt-a");
        form.setScope("PUBLIC");
        assertDoesNotThrow(form::validate);
        form.setScope("PRIVATE");
        assertDoesNotThrow(form::validate);
    }
    
    @Test
    void validateShouldRejectMissingScope() {
        PromptScopeForm form = new PromptScopeForm();
        form.setPromptKey("prompt-a");
        assertThrows(NacosApiException.class, form::validate);
    }
    
    @Test
    void validateShouldRejectUnknownScope() {
        PromptScopeForm form = new PromptScopeForm();
        form.setPromptKey("prompt-a");
        form.setScope("SHARED");
        assertThrows(NacosApiException.class, form::validate);
    }
}
