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

/**
 * Extension point for deciding which {@link SkillDraftMode} governs a skill operation.
 *
 * <p>Deciders are evaluated in ascending {@link #order()} order; the first non-null result wins.
 * When no decider returns a mode, {@link SkillDraftMode#VERSIONED} is used.</p>
 *
 * @author nacos
 */
public interface SkillDraftModeDecider {
    
    /**
     * Decide the draft mode for the given skill context, or return {@code null} to delegate to the
     * next decider.
     *
     * @param context skill draft mode context
     * @return decided mode, or {@code null} to abstain
     */
    SkillDraftMode decide(SkillDraftModeContext context);
    
    /**
     * Priority order of this decider. Smaller values run earlier.
     *
     * @return order value
     */
    default int order() {
        return 0;
    }
}
