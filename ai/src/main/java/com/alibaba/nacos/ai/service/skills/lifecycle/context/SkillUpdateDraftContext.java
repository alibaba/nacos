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

/**
 * Context passed to
 * {@link com.alibaba.nacos.ai.service.skills.lifecycle.handler.SkillUpdateDraftHandler#updateDraft}.
 *
 * @author nacos
 */
public final class SkillUpdateDraftContext extends SkillDraftContext {
    
    private final Skill draftSkill;
    
    private final String commitMsg;
    
    public SkillUpdateDraftContext(String namespaceId, Skill draftSkill, String commitMsg,
        AiResource meta, ResourceVersionInfo versionInfo) {
        super(namespaceId, draftSkill == null ? null : draftSkill.getName(), meta, versionInfo);
        this.draftSkill = draftSkill;
        this.commitMsg = commitMsg;
    }
    
    public Skill getDraftSkill() {
        return draftSkill;
    }
    
    public String getCommitMsg() {
        return commitMsg;
    }
}
