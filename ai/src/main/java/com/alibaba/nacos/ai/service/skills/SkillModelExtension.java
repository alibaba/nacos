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

package com.alibaba.nacos.ai.service.skills;

import com.alibaba.nacos.ai.model.AiResource;
import com.alibaba.nacos.ai.model.AiResourceVersion;
import com.alibaba.nacos.ai.model.skills.SkillIndexManifest;
import com.alibaba.nacos.ai.service.resource.AiResourceManager;
import com.alibaba.nacos.ai.service.resource.ResourceVersionInfo;
import com.alibaba.nacos.ai.service.skills.mode.SkillDraftMode;
import com.alibaba.nacos.api.ai.model.skills.SkillMeta;
import com.alibaba.nacos.api.ai.model.skills.SkillSummary;
import com.alibaba.nacos.api.ai.model.skills.SkillUploadPrecheckResult;

/**
 * Factory and decorator SPI for creating and enriching skill DTOs and index manifests.
 *
 * <p>Community Nacos uses {@link #DEFAULT}, which produces standard {@link SkillMeta},
 * {@link SkillSummary}, {@link SkillUploadPrecheckResult}, and {@link SkillIndexManifest} instances.
 * Extensions may return strong-typed subclasses serialized flat by Jackson while keeping community
 * API DTO schemas closed and untouched.</p>
 *
 * @author nacos
 */
public interface SkillModelExtension {
    
    /**
     * Default community implementation returning base model types without extra fields.
     */
    SkillModelExtension DEFAULT = new SkillModelExtension() {
    };
    
    /**
     * Instantiate a {@link SkillMeta} (or subclass) for detail responses.
     *
     * @param meta        resource metadata row
     * @param versionInfo parsed version info
     * @param mode        resolved draft mode
     * @return new {@link SkillMeta} instance
     */
    default SkillMeta createSkillMeta(AiResource meta, ResourceVersionInfo versionInfo,
        SkillDraftMode mode) {
        return new SkillMeta();
    }
    
    /**
     * Populate extension-specific fields on a {@link SkillMeta} detail response.
     *
     * @param detail      target detail DTO
     * @param meta        resource metadata row
     * @param versionInfo parsed version info
     * @param mode        resolved draft mode
     */
    default void decorateSkillMeta(SkillMeta detail, AiResource meta,
        ResourceVersionInfo versionInfo, SkillDraftMode mode) {
    }
    
    /**
     * Instantiate a {@link SkillMeta.SkillVersionSummary} (or subclass) for version summaries.
     *
     * @param version resource version row
     * @param mode    resolved draft mode
     * @return new version summary instance
     */
    default SkillMeta.SkillVersionSummary createSkillVersionSummary(AiResourceVersion version,
        SkillDraftMode mode) {
        return new SkillMeta.SkillVersionSummary();
    }
    
    /**
     * Populate extension-specific fields on a version summary entry.
     *
     * @param summary target version summary DTO
     * @param version resource version row
     * @param mode    resolved draft mode
     */
    default void decorateSkillVersionSummary(SkillMeta.SkillVersionSummary summary,
        AiResourceVersion version, SkillDraftMode mode) {
    }
    
    /**
     * Instantiate a {@link SkillSummary} (or subclass) for list responses.
     *
     * @param meta        resource metadata row
     * @param versionInfo parsed version info, may be null
     * @param mode        resolved draft mode
     * @return new {@link SkillSummary} instance
     */
    default SkillSummary createSkillSummary(AiResource meta, ResourceVersionInfo versionInfo,
        SkillDraftMode mode) {
        return new SkillSummary();
    }
    
    /**
     * Populate extension-specific fields on a {@link SkillSummary} list entry.
     *
     * @param summary     target summary DTO
     * @param meta        resource metadata row
     * @param versionInfo parsed version info, may be null
     * @param mode        resolved draft mode
     */
    default void decorateSkillSummary(SkillSummary summary, AiResource meta,
        ResourceVersionInfo versionInfo, SkillDraftMode mode) {
    }
    
    /**
     * Instantiate a {@link SkillUploadPrecheckResult} (or subclass) for upload precheck responses.
     *
     * @param namespaceId namespace ID
     * @param skillName   skill name
     * @param meta        existing resource meta, or null for new skill
     * @param versionInfo parsed version info, or null for new skill
     * @param mode        resolved draft mode, may be null when precheck stops before mode resolution
     * @return new precheck result instance
     */
    default SkillUploadPrecheckResult createUploadPrecheckResult(String namespaceId,
        String skillName, AiResource meta, ResourceVersionInfo versionInfo,
        SkillDraftMode mode) {
        return new SkillUploadPrecheckResult();
    }
    
    /**
     * Populate extension-specific fields on a {@link SkillUploadPrecheckResult}.
     *
     * @param result          target precheck result DTO
     * @param namespaceId     namespace ID
     * @param skillName       skill name
     * @param meta            existing resource meta, or null for new skill
     * @param versionInfo     parsed version info, or null for new skill
     * @param mode            resolved draft mode
     * @param resourceManager resource manager for optional state lookup
     */
    default void decorateUploadPrecheckResult(SkillUploadPrecheckResult result, String namespaceId,
        String skillName, AiResource meta, ResourceVersionInfo versionInfo, SkillDraftMode mode,
        AiResourceManager resourceManager) {
    }
    
    /**
     * Target manifest class used when deserializing {@code skill_index.json}.
     *
     * @return manifest class (defaults to {@link SkillIndexManifest})
     */
    default Class<? extends SkillIndexManifest> manifestClass() {
        return SkillIndexManifest.class;
    }
    
    /**
     * Instantiate an empty {@link SkillIndexManifest} (or subclass) when initializing manifests.
     *
     * @return new manifest instance
     */
    default SkillIndexManifest createManifest() {
        return new SkillIndexManifest();
    }
}
