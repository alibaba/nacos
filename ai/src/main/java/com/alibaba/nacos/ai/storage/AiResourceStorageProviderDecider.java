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

/**
 * Optional policy for selecting a storage provider before a resource write.
 */
@FunctionalInterface
public interface AiResourceStorageProviderDecider {
    
    /**
     * Return a provider name or null to defer to the next policy.
     */
    String decide(AiResourceStorageContext context);
    
    /**
     * Explicitly opt a binary provider into immutable bundles for new numbered versions.
     * Existing providers keep their per-file layout by default.
     */
    default boolean useArchive(String provider) {
        return false;
    }
    
    /**
     * Lower values run first.
     */
    default int order() {
        return 0;
    }
}
