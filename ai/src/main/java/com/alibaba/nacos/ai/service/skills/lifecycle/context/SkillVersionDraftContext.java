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

package com.alibaba.nacos.ai.service.skills.lifecycle.context;

import com.alibaba.nacos.ai.model.AiResource;
import com.alibaba.nacos.ai.service.resource.ResourceVersionInfo;

/**
 * Context for version-scoped lifecycle operations ({@code submit}, {@code redraft}, and base for
 * {@link SkillPublishContext}).
 *
 * @author nacos
 */
public class SkillVersionDraftContext extends SkillDraftContext {
    
    private final String version;
    
    public SkillVersionDraftContext(String namespaceId, String skillName, String version,
        AiResource meta, ResourceVersionInfo versionInfo) {
        super(namespaceId, skillName, meta, versionInfo);
        this.version = version;
    }
    
    public String getVersion() {
        return version;
    }
}
