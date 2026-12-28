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

package com.alibaba.nacos.ai.service.skills.lifecycle.handler;

import com.alibaba.nacos.ai.service.skills.lifecycle.SkillDraftSupport;
import com.alibaba.nacos.ai.service.skills.lifecycle.context.SkillCreateDraftContext;
import com.alibaba.nacos.ai.service.skills.lifecycle.context.SkillDraftContext;
import com.alibaba.nacos.ai.service.skills.lifecycle.context.SkillUpdateDraftContext;
import com.alibaba.nacos.api.exception.NacosException;

/**
 * Narrow handler interface covering draft creation, update, and deletion operations.
 *
 * <p>Scoped to the Update operation family so future decomposition of skill operations into
 * dedicated sub-services only depends on the narrow contract it needs.</p>
 *
 * @author nacos
 */
public interface SkillUpdateDraftHandler {
    
    /**
     * Create a new draft for a brand-new or existing skill.
     *
     * @param context create-draft context
     * @param support shared atomic support callbacks
     * @return created draft version identifier
     * @throws NacosException if creation fails
     */
    String createDraft(SkillCreateDraftContext context, SkillDraftSupport support)
        throws NacosException;
    
    /**
     * Update the content of the current editable draft.
     *
     * @param context update-draft context
     * @param support shared atomic support callbacks
     * @throws NacosException if update fails
     */
    void updateDraft(SkillUpdateDraftContext context, SkillDraftSupport support)
        throws NacosException;
    
    /**
     * Delete the current draft if permitted by this draft mode.
     *
     * @param context delete-draft context
     * @param support shared atomic support callbacks
     * @throws NacosException if deletion is forbidden or fails
     */
    void deleteDraft(SkillDraftContext context, SkillDraftSupport support) throws NacosException;
}
