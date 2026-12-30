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

import com.alibaba.nacos.common.utils.StringUtils;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Selects one provider per write. Plugin availability is checked by the storage router.
 */
@Component
public class AiResourceStorageProviderRouter {
    
    private final List<AiResourceStorageProviderDecider> deciders;
    
    public AiResourceStorageProviderRouter(List<AiResourceStorageProviderDecider> deciders) {
        this.deciders = deciders == null ? List.of() : deciders.stream()
            .filter(Objects::nonNull)
            .sorted(Comparator.comparingInt(AiResourceStorageProviderDecider::order)).toList();
    }
    
    /**
     * Resolve the first non-blank decision or use the caller's default provider.
     */
    public String resolve(AiResourceStorageContext context, String defaultProvider) {
        for (AiResourceStorageProviderDecider decider : deciders) {
            String provider = decider.decide(context);
            if (StringUtils.isNotBlank(provider)) {
                return provider.trim();
            }
        }
        return defaultProvider;
    }
    
    /**
     * Existing descriptors determine their own format. Config only supports text.
     */
    public boolean useArchive(String provider) {
        return !NacosConfigAiResourceStorage.TYPE.equals(provider)
            && deciders.stream().anyMatch(policy -> policy.useArchive(provider));
    }
}
