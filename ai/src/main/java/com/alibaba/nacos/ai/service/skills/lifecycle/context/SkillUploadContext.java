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
import com.alibaba.nacos.api.ai.model.skills.Skill;

import java.util.List;

/**
 * Context passed to
 * {@link com.alibaba.nacos.ai.service.skills.lifecycle.handler.SkillPackageDraftHandler#uploadSkill}.
 *
 * @author nacos
 */
public final class SkillUploadContext extends SkillDraftContext {
    
    private final Skill skill;
    
    private final List<SkillUploadVersionCandidate> uploadVersions;
    
    private final boolean overwrite;
    
    private final String uploadAction;
    
    private final String commitMsg;
    
    private final boolean autoPublishIfNew;
    
    public SkillUploadContext(String namespaceId, Skill skill, AiResource meta,
        ResourceVersionInfo versionInfo, List<SkillUploadVersionCandidate> uploadVersions,
        boolean overwrite, String uploadAction, String commitMsg, boolean autoPublishIfNew) {
        super(namespaceId, skill == null ? null : skill.getName(), meta, versionInfo);
        this.skill = skill;
        this.uploadVersions = uploadVersions;
        this.overwrite = overwrite;
        this.uploadAction = uploadAction;
        this.commitMsg = commitMsg;
        this.autoPublishIfNew = autoPublishIfNew;
    }
    
    public Skill getSkill() {
        return skill;
    }
    
    public List<SkillUploadVersionCandidate> getUploadVersions() {
        return uploadVersions;
    }
    
    public boolean isOverwrite() {
        return overwrite;
    }
    
    public String getUploadAction() {
        return uploadAction;
    }
    
    public String getCommitMsg() {
        return commitMsg;
    }
    
    public boolean isAutoPublishIfNew() {
        return autoPublishIfNew;
    }
}
