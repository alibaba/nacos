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
import com.alibaba.nacos.ai.service.skills.lifecycle.context.SkillPrecheckContext;
import com.alibaba.nacos.ai.service.skills.lifecycle.context.SkillUploadContext;
import com.alibaba.nacos.api.ai.model.skills.SkillUploadPrecheckResult;
import com.alibaba.nacos.api.exception.NacosException;

/**
 * Narrow handler interface covering ZIP upload precheck and import operations.
 *
 * <p>Scoped to the Package operation family so future decomposition of skill operations into
 * dedicated sub-services only depends on the narrow contract it needs.</p>
 *
 * @author nacos
 */
public interface SkillPackageDraftHandler {
    
    /**
     * Populate version and status decisions on the upload precheck result for a parsed skill.
     *
     * @param context precheck context containing the initialized result DTO
     * @param support shared atomic support callbacks
     * @return populated precheck result
     * @throws NacosException if precheck fails
     */
    SkillUploadPrecheckResult precheckUpload(SkillPrecheckContext context,
        SkillDraftSupport support) throws NacosException;
    
    /**
     * Upload a single parsed skill according to this draft mode's rules.
     *
     * @param context upload context
     * @param support shared atomic support callbacks
     * @return uploaded skill name
     * @throws NacosException if upload fails
     */
    String uploadSkill(SkillUploadContext context, SkillDraftSupport support) throws NacosException;
}
