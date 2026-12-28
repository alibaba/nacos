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
 * {@link com.alibaba.nacos.ai.service.skills.lifecycle.handler.SkillUpdateDraftHandler#createDraft}.
 *
 * @author nacos
 */
public final class SkillCreateDraftContext extends SkillDraftContext {
    
    private final String basedOnVersion;
    
    private final String targetVersion;
    
    private final Skill initialContent;
    
    private final String commitMsg;
    
    public SkillCreateDraftContext(String namespaceId, String skillName, String basedOnVersion,
        String targetVersion, Skill initialContent, String commitMsg, AiResource meta,
        ResourceVersionInfo versionInfo) {
        super(namespaceId, skillName, meta, versionInfo);
        this.basedOnVersion = basedOnVersion;
        this.targetVersion = targetVersion;
        this.initialContent = initialContent;
        this.commitMsg = commitMsg;
    }
    
    public String getBasedOnVersion() {
        return basedOnVersion;
    }
    
    public String getTargetVersion() {
        return targetVersion;
    }
    
    public Skill getInitialContent() {
        return initialContent;
    }
    
    public String getCommitMsg() {
        return commitMsg;
    }
}
