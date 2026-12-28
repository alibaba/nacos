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

import com.alibaba.nacos.common.utils.StringUtils;

import java.util.Locale;
import java.util.Objects;

/**
 * Open value object identifying a skill draft lifecycle mode.
 *
 * <p>Community Nacos provides the built-in {@link #VERSIONED} mode. Extensions may register
 * additional modes by name via {@link SkillDraftMode#of(String)} together with matching
 * {@link SkillDraftModeDecider} and
 * {@link com.alibaba.nacos.ai.service.skills.lifecycle.handler.SkillDraftLifecycleHandler}
 * beans.</p>
 *
 * @author nacos
 */
public final class SkillDraftMode {
    
    /**
     * Default community draft mode: each draft occupies a formal version identifier.
     */
    public static final SkillDraftMode VERSIONED = new SkillDraftMode("VERSIONED");
    
    private final String name;
    
    private SkillDraftMode(String name) {
        this.name = name;
    }
    
    /**
     * Resolve a normalized {@link SkillDraftMode} instance by name.
     *
     * @param name non-blank mode name (case-insensitive, normalized to upper-case)
     * @return draft mode value object
     */
    public static SkillDraftMode of(String name) {
        if (StringUtils.isBlank(name)) {
            throw new IllegalArgumentException("Skill draft mode name must not be blank");
        }
        String normalized = name.trim().toUpperCase(Locale.ROOT);
        if (VERSIONED.name.equals(normalized)) {
            return VERSIONED;
        }
        return new SkillDraftMode(normalized);
    }
    
    /**
     * Return the canonical upper-case mode name.
     *
     * @return mode name
     */
    public String name() {
        return name;
    }
    
    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof SkillDraftMode)) {
            return false;
        }
        SkillDraftMode that = (SkillDraftMode) o;
        return Objects.equals(name, that.name);
    }
    
    @Override
    public int hashCode() {
        return Objects.hash(name);
    }
    
    @Override
    public String toString() {
        return name;
    }
}
