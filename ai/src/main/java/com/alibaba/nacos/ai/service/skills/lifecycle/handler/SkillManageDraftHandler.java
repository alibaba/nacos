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
import com.alibaba.nacos.ai.service.skills.lifecycle.context.SkillPublishContext;
import com.alibaba.nacos.ai.service.skills.lifecycle.context.SkillVersionDraftContext;
import com.alibaba.nacos.api.exception.NacosException;

/**
 * Narrow handler interface covering review submission, publishing, and redrafting operations.
 *
 * <p>Scoped to the Manage operation family so future decomposition of skill operations into
 * dedicated sub-services only depends on the narrow contract it needs.</p>
 *
 * @author nacos
 */
public interface SkillManageDraftHandler {
    
    /**
     * Submit a draft or reviewed version for review/publish.
     *
     * @param context submit context
     * @param support shared atomic support callbacks
     * @return submitted version identifier
     * @throws NacosException if submit fails
     */
    String submit(SkillVersionDraftContext context, SkillDraftSupport support)
        throws NacosException;
    
    /**
     * Publish or force-publish a version according to this draft mode's rules.
     *
     * @param context publish context
     * @param support shared atomic support callbacks
     * @throws NacosException if publish fails
     */
    void publish(SkillPublishContext context, SkillDraftSupport support) throws NacosException;
    
    /**
     * Transition a reviewed or reviewing version back to editable draft state.
     *
     * @param context redraft context
     * @param support shared atomic support callbacks
     * @throws NacosException if redraft fails
     */
    void redraft(SkillVersionDraftContext context, SkillDraftSupport support) throws NacosException;
}
