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
import com.alibaba.nacos.ai.service.skills.mode.SkillDraftMode;
import com.alibaba.nacos.api.ai.model.skills.Skill;
import com.alibaba.nacos.api.ai.model.skills.SkillUploadPrecheckResult;

import java.util.List;

/**
 * Context passed to
 * {@link com.alibaba.nacos.ai.service.skills.lifecycle.handler.SkillPackageDraftHandler#precheckUpload}.
 *
 * @author nacos
 */
public final class SkillPrecheckContext extends SkillDraftContext {
    
    private final String entryPath;
    
    private final Skill skill;
    
    private final List<SkillUploadVersionCandidate> uploadVersions;
    
    private final SkillUploadVersionCandidate primaryCandidate;
    
    private final SkillDraftMode resolvedMode;
    
    private final SkillUploadPrecheckResult result;
    
    public SkillPrecheckContext(String namespaceId, String skillName, String entryPath, Skill skill,
        AiResource meta, ResourceVersionInfo versionInfo,
        List<SkillUploadVersionCandidate> uploadVersions,
        SkillUploadVersionCandidate primaryCandidate, SkillDraftMode resolvedMode,
        SkillUploadPrecheckResult result) {
        super(namespaceId, skillName, meta, versionInfo);
        this.entryPath = entryPath;
        this.skill = skill;
        this.uploadVersions = uploadVersions;
        this.primaryCandidate = primaryCandidate;
        this.resolvedMode = resolvedMode;
        this.result = result;
    }
    
    public String getEntryPath() {
        return entryPath;
    }
    
    public Skill getSkill() {
        return skill;
    }
    
    public List<SkillUploadVersionCandidate> getUploadVersions() {
        return uploadVersions;
    }
    
    public SkillUploadVersionCandidate getPrimaryCandidate() {
        return primaryCandidate;
    }
    
    public SkillDraftMode getResolvedMode() {
        return resolvedMode;
    }
    
    public SkillUploadPrecheckResult getResult() {
        return result;
    }
}
