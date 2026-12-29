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

package com.alibaba.nacos.ai.service.search;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AiResourceSearchPathTest {
    
    @Test
    void selectsOnlyStringNodesWithoutFlatteningOrCoercion() {
        Map<String, Object> tree = Map.of("tags", List.of("a", 1, true, List.of("b")),
            "claims", List.of(Map.of("Type", "x"), Map.of("name", "y")));
        assertEquals(List.of(), AiResourceSearchPath.strings(tree, List.of("tags")));
        assertEquals(List.of("a"), AiResourceSearchPath.strings(tree, Arrays.asList("tags", null)));
        assertEquals(List.of("b"),
            AiResourceSearchPath.strings(tree, Arrays.asList("tags", null, null)));
        assertEquals(List.of("x"),
            AiResourceSearchPath.strings(tree, Arrays.asList("claims", null, "Type")));
        assertEquals(List.of(),
            AiResourceSearchPath.strings(tree, Arrays.asList("claims", null, "type")));
        assertEquals(List.of("y"),
            AiResourceSearchPath.strings(tree, Arrays.asList("claims", null, "name")));
        assertEquals(List.of("x", "y"),
            AiResourceSearchPath.strings(tree, Arrays.asList("claims", null, null)));
    }
}
