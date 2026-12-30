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

package com.alibaba.nacos.ai.storage;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.fail;

class AiResourceStorageProviderRouterTest {
    
    private final AiResourceStorageContext context = new AiResourceStorageContext("ns", "skill",
        "example", "v1", null, AiResourceStorageOperation.CREATE_RESOURCE, null);
    
    @Test
    void firstNonBlankDecisionWinsInAscendingOrder() {
        AtomicInteger calls = new AtomicInteger();
        AiResourceStorageProviderDecider first = new AiResourceStorageProviderDecider() {
            
            @Override
            public int order() {
                return -1;
            }
            
            @Override
            public String decide(AiResourceStorageContext target) {
                assertSame(context, target);
                calls.incrementAndGet();
                return " external ";
            }
        };
        AiResourceStorageProviderRouter router = new AiResourceStorageProviderRouter(
            List.of(ignored -> fail("unexpected second decision"), first));
        assertEquals("external", router.resolve(context, "configured"));
        assertEquals(1, calls.get());
    }
    
    @Test
    void missingPoliciesAreIgnored() {
        assertEquals("configured", new AiResourceStorageProviderRouter(null)
            .resolve(context, "configured"));
        AiResourceStorageProviderRouter router = new AiResourceStorageProviderRouter(
            Arrays.asList(null, ignored -> "external"));
        assertEquals("external", router.resolve(context, "configured"));
    }
    
    @Test
    void abstainingPoliciesPreserveTheBusinessDefault() {
        assertEquals("configured", new AiResourceStorageProviderRouter(List.of())
            .resolve(context, "configured"));
        assertEquals("current", new AiResourceStorageProviderRouter(List.of(
            ignored -> null, ignored -> " ")).resolve(context, "current"));
    }
}
