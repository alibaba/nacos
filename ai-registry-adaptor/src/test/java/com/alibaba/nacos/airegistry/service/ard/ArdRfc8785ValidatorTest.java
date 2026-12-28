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

package com.alibaba.nacos.airegistry.service.ard;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertThrows;

class ArdRfc8785ValidatorTest {
    
    @Test
    void rejectsInvalidInputBeforePublication() {
        ArdRfc8785Validator.validateJson("{\"id\":\"技能 😀\"}");
        for (String json : List.of("{\"x\":1,\"x\":2}", "{\"x\":\"\\ud800\"}",
            "{\"\\udfff\":1}", "[1e999]", "[NaN]", "[Infinity]")) {
            assertThrows(IllegalStateException.class, () -> ArdRfc8785Validator.validateJson(json));
        }
        assertThrows(IllegalStateException.class, () -> ArdRfc8785Validator.validate(
            Map.of("entries", List.of(Map.of("name", String.valueOf((char) 0xd800))))));
        assertThrows(IllegalStateException.class,
            () -> ArdRfc8785Validator.validate(List.of(Double.NaN)));
    }
}
