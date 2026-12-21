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
 * Base context shared by skill draft lifecycle operations, carrying resource identity and current
 * metadata state.
 *
 * <p>Operations that need no extra parameters (such as {@code deleteDraft}) use this class
 * directly; other operations subclass it with only their operation-specific fields.</p>
 *
 * @author nacos
 */
public class SkillDraftContext {
    
    private final String namespaceId;
    
    private final String skillName;
    
    private final AiResource meta;
    
    private final ResourceVersionInfo versionInfo;
    
    public SkillDraftContext(String namespaceId, String skillName, AiResource meta,
        ResourceVersionInfo versionInfo) {
        this.namespaceId = namespaceId;
        this.skillName = skillName;
        this.meta = meta;
        this.versionInfo = versionInfo;
    }
    
    public String getNamespaceId() {
        return namespaceId;
    }
    
    public String getSkillName() {
        return skillName;
    }
    
    public AiResource getMeta() {
        return meta;
    }
    
    public ResourceVersionInfo getVersionInfo() {
        return versionInfo;
    }
}
