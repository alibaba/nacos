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

package com.alibaba.nacos.maintainer.client.ai;

import com.alibaba.nacos.api.ai.model.skills.SkillMeta;
import com.alibaba.nacos.api.ai.model.skills.SkillSummary;
import com.alibaba.nacos.api.ai.model.skills.SkillUploadPrecheckResult;

/**
 * SPI for resolving concrete deserialization target types for Skill maintainer HTTP responses.
 *
 * <p>Registered via {@code META-INF/services/com.alibaba.nacos.maintainer.client.ai.SkillMaintainerModelResolver}
 * and loaded by {@link com.alibaba.nacos.common.spi.NacosServiceLoader}. Extensions may supply
 * subclasses of {@link SkillMeta}, {@link SkillSummary}, and {@link SkillUploadPrecheckResult} so
 * split Console deployments preserve extension fields without modifying community API DTOs.</p>
 *
 * @author nacos
 */
public interface SkillMaintainerModelResolver {
    
    /**
     * Default resolver returning the standard community DTO classes.
     */
    SkillMaintainerModelResolver DEFAULT = new SkillMaintainerModelResolver() {
    };
    
    /**
     * Target class for {@link SkillMaintainerService#getSkillMeta}.
     *
     * @return concrete {@link SkillMeta} class
     */
    default Class<? extends SkillMeta> skillMetaClass() {
        return SkillMeta.class;
    }
    
    /**
     * Target element class for {@link SkillMaintainerService#listSkills}.
     *
     * @return concrete {@link SkillSummary} class
     */
    default Class<? extends SkillSummary> skillSummaryClass() {
        return SkillSummary.class;
    }
    
    /**
     * Target element class for {@link SkillMaintainerService#precheckUploadSkillFromZip}.
     *
     * @return concrete {@link SkillUploadPrecheckResult} class
     */
    default Class<? extends SkillUploadPrecheckResult> skillUploadPrecheckResultClass() {
        return SkillUploadPrecheckResult.class;
    }
    
    /**
     * Priority order when multiple resolvers are present on the classpath. Smaller values take
     * precedence.
     *
     * @return priority order
     */
    default int order() {
        return 0;
    }
}
