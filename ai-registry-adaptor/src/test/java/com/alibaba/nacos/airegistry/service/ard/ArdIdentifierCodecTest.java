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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ArdIdentifierCodecTest {
    
    @Test
    void preservesLogicalComponentsAndOnlyDerivesAuthorizedPublishers() {
        List<String> names = List.of("A", "a", "a/b", "a:b", "技能 😀");
        assertEquals(names.size(), names.stream().map(name -> ArdIdentifierCodec.published(
            "Example.COM", "public", name, "skill")).distinct().count());
        for (String name : names) {
            assertEquals(name, ArdIdentifierCodec.decode(ArdIdentifierCodec.encode(name)));
            String id = ArdIdentifierCodec.published("Example.COM", "public", name, "skill");
            assertEquals("example.com", ArdIdentifierCodec.publisher(id));
        }
        assertThrows(IllegalArgumentException.class, () -> ArdIdentifierCodec.decode("a"));
        assertThrows(IllegalArgumentException.class, () -> ArdIdentifierCodec.decode("n1__w"));
        for (String id : List.of("urn:air:localhost:nacos", "urn:air:example.com:ns:agent:name",
            "urn:air:example.com:%zz", "urn:nacos:ard:n1_bmFjb3M:registry",
            "urn:air:127.0.0.1:x")) {
            assertNull(ArdIdentifierCodec.publisher(id));
        }
    }
}
