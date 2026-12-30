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
 * Target of a storage decision.
 *
 * @param namespaceId namespace of the target resource
 * @param resourceType target resource type
 * @param resourceName target resource name
 * @param version target logical version
 * @param currentProvider provider persisted for the target version on overwrite or migration,
 *     or {@code null} for a new resource or version, including a fork
 * @param operation write operation determined by the caller
 * @param lifecycleMode mode of the handler performing the write, including delegated writes,
 *     or {@code null} for resources without lifecycle modes
 */
public record AiResourceStorageContext(String namespaceId, String resourceType, String resourceName,
    String version, String currentProvider, AiResourceStorageOperation operation,
    String lifecycleMode) {
}
