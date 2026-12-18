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

package com.alibaba.nacos.ai.service.resource;

import com.alibaba.nacos.ai.model.AiResource;
import com.alibaba.nacos.common.utils.StringUtils;

/**
 * Immutable CAS precondition context for {@link AiResourceManager} mutations.
 *
 * <p>Binds a write operation to the resource identity and working-pointer state observed by the
 * caller before entering {@link AiResourceManager}, preventing TOCTOU races across Skill, MCP,
 * Prompt, AgentSpec, and future AI resource types while remaining extensible via {@link Builder}.</p>
 *
 * @author nacos
 */
public final class AiResourceCasContext {
    
    /**
     * Working-version pointer slot observed on {@link ResourceVersionInfo}.
     */
    public enum WorkingPointer {
        
        /**
         * No working draft pointer was observed ({@code editingVersion} and
         * {@code reviewingVersion} were both blank).
         */
        NONE,
        
        /**
         * Target version was observed on {@code editingVersion}.
         */
        EDITING,
        
        /**
         * Target version was observed on {@code reviewingVersion} while {@code editingVersion} was
         * blank.
         */
        REVIEWING
    }
    
    private final Long expectedResourceId;
    
    private final Long expectedMetaVersion;
    
    private final String expectedWorkingVersion;
    
    private final WorkingPointer expectedWorkingPointer;
    
    private AiResourceCasContext(Builder builder) {
        this.expectedResourceId = builder.expectedResourceId;
        this.expectedMetaVersion = builder.expectedMetaVersion;
        this.expectedWorkingVersion = builder.expectedWorkingVersion;
        this.expectedWorkingPointer = builder.expectedWorkingPointer;
    }
    
    /**
     * Create a new {@link Builder}.
     *
     * @return builder instance
     */
    public static Builder builder() {
        return new Builder();
    }
    
    /**
     * Build a context capturing the resource ID and current draft pointer from an observed
     * {@link AiResource} and {@link ResourceVersionInfo} snapshot.
     *
     * @param meta observed resource metadata (may be {@code null})
     * @param info observed version info (may be {@code null})
     * @return immutable CAS context
     */
    public static AiResourceCasContext fromObservedDraft(AiResource meta,
        ResourceVersionInfo info) {
        Builder builder = builder();
        if (meta != null) {
            builder.expectedResourceId(meta.getId());
        }
        if (info != null) {
            if (StringUtils.isNotBlank(info.getEditingVersion())) {
                builder.expectedWorkingPointer(WorkingPointer.EDITING)
                    .expectedWorkingVersion(info.getEditingVersion());
            } else if (StringUtils.isNotBlank(info.getReviewingVersion())) {
                builder.expectedWorkingPointer(WorkingPointer.REVIEWING)
                    .expectedWorkingVersion(info.getReviewingVersion());
            } else {
                builder.expectedWorkingPointer(WorkingPointer.NONE);
            }
        } else {
            builder.expectedWorkingPointer(WorkingPointer.NONE);
        }
        return builder.build();
    }
    
    /**
     * Build a context bound to an observed editing draft version and resource ID.
     *
     * @param expectedResourceId     observed resource ID (may be {@code null})
     * @param expectedEditingVersion observed editing draft version
     * @return immutable CAS context
     */
    public static AiResourceCasContext forEditingDraft(Long expectedResourceId,
        String expectedEditingVersion) {
        return builder().expectedResourceId(expectedResourceId)
            .expectedWorkingPointer(StringUtils.isBlank(expectedEditingVersion)
                ? WorkingPointer.NONE : WorkingPointer.EDITING)
            .expectedWorkingVersion(expectedEditingVersion).build();
    }
    
    public Long getExpectedResourceId() {
        return expectedResourceId;
    }
    
    public Long getExpectedMetaVersion() {
        return expectedMetaVersion;
    }
    
    public String getExpectedWorkingVersion() {
        return expectedWorkingVersion;
    }
    
    public WorkingPointer getExpectedWorkingPointer() {
        return expectedWorkingPointer;
    }
    
    /**
     * Builder for {@link AiResourceCasContext}.
     */
    public static final class Builder {
        
        private Long expectedResourceId;
        
        private Long expectedMetaVersion;
        
        private String expectedWorkingVersion;
        
        private WorkingPointer expectedWorkingPointer;
        
        private Builder() {
        }
        
        public Builder expectedResourceId(Long expectedResourceId) {
            this.expectedResourceId = expectedResourceId;
            return this;
        }
        
        public Builder expectedMetaVersion(Long expectedMetaVersion) {
            this.expectedMetaVersion = expectedMetaVersion;
            return this;
        }
        
        public Builder expectedWorkingVersion(String expectedWorkingVersion) {
            this.expectedWorkingVersion = expectedWorkingVersion;
            return this;
        }
        
        public Builder expectedWorkingPointer(WorkingPointer expectedWorkingPointer) {
            this.expectedWorkingPointer = expectedWorkingPointer;
            return this;
        }
        
        public AiResourceCasContext build() {
            return new AiResourceCasContext(this);
        }
    }
}
