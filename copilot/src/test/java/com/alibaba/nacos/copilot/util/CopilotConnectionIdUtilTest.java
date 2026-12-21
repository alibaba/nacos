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

package com.alibaba.nacos.copilot.util;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Test for canonical Copilot connection IDs.
 *
 * @author nacos
 */
class CopilotConnectionIdUtilTest {
    
    @ParameterizedTest
    @CsvSource({"Prod-Qwen,prodqwen", "PROD-QWEN,prodqwen", "prod_qwen,prodqwen",
        "prodqwen,prodqwen", "'  Prod_Qwen-2  ',prodqwen2", "'-_A_1-',a1", "123,123"})
    void testAcceptedSpellingsHaveOneCanonicalId(String input, String expected) {
        assertTrue(CopilotConnectionIdUtil.isValid(input));
        assertEquals(expected, CopilotConnectionIdUtil.normalize(input));
        assertEquals(expected, CopilotConnectionIdUtil.normalize(expected));
    }
    
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t\n"})
    void testBlankInputsClearSelection(String input) {
        assertFalse(CopilotConnectionIdUtil.isValid(input));
        assertNull(CopilotConnectionIdUtil.normalize(input));
    }
    
    @ParameterizedTest
    @ValueSource(strings = {"-", "_", "-_", "___", "prod.qwen", "prod$qwen",
        "prod qwen", "prod/qwen", "生产", "生产qwen", "Pröd-Qwen", "prod@qwen",
        "  prod.qwen  "})
    void testInvalidNonblankInputsRemainDiagnosticDeclarations(String input) {
        assertFalse(CopilotConnectionIdUtil.isValid(input));
        assertEquals(input.trim(), CopilotConnectionIdUtil.normalize(input));
    }
}
