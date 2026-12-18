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

package com.alibaba.nacos.ai.service.skills.mode;

import com.alibaba.nacos.ai.service.resource.ResourceVersionInfo;

/**
 * Inputs available to a {@link SkillDraftModeDecider} when resolving a skill's draft mode.
 *
 * @author nacos
 */
public final class SkillDraftModeContext {
    
    private final String namespaceId;
    
    private final String skillName;
    
    private final ResourceVersionInfo versionInfo;
    
    private final String resourceExt;
    
    private SkillDraftModeContext(String namespaceId, String skillName,
        ResourceVersionInfo versionInfo, String resourceExt) {
        this.namespaceId = namespaceId;
        this.skillName = skillName;
        this.versionInfo = versionInfo;
        this.resourceExt = resourceExt;
    }
    
    /**
     * Create a draft mode decision context.
     *
     * @param namespaceId namespace ID
     * @param skillName   skill name
     * @param versionInfo parsed version info, may be null for a new skill
     * @param resourceExt raw resource {@code ext} JSON, may be null
     * @return context instance
     */
    public static SkillDraftModeContext of(String namespaceId, String skillName,
        ResourceVersionInfo versionInfo, String resourceExt) {
        return new SkillDraftModeContext(namespaceId, skillName, versionInfo, resourceExt);
    }
    
    public String getNamespaceId() {
        return namespaceId;
    }
    
    public String getSkillName() {
        return skillName;
    }
    
    public ResourceVersionInfo getVersionInfo() {
        return versionInfo;
    }
    
    public String getResourceExt() {
        return resourceExt;
    }
}
