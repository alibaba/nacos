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

package com.alibaba.nacos.ai.service.skills.lifecycle;

import com.alibaba.nacos.api.ai.model.skills.Skill;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.exception.api.NacosApiException;
import com.alibaba.nacos.plugin.ai.storage.model.StorageKey;

import java.util.List;
import java.util.Map;

/**
 * Cross-cutting governance hook SPI for skill draft validation, frontmatter handling, storage
 * resolution, and pipeline context preparation.
 *
 * <p>Community Nacos uses {@link #NOOP}, which adds no extra restrictions or side effects.</p>
 *
 * @author nacos
 */
public interface SkillDraftGovernanceExtension {
    
    /**
     * Default no-op governance extension.
     */
    SkillDraftGovernanceExtension NOOP = new SkillDraftGovernanceExtension() {
    };
    
    /**
     * Validate an external version parameter at public operation boundaries (e.g. rejecting reserved
     * internal identifiers).
     *
     * @param version external version parameter, may be null/blank
     * @throws NacosApiException if the version parameter is forbidden
     */
    default void validateExternalVersion(String version) throws NacosApiException {
    }
    
    /**
     * Optionally sanitize an upload request's {@code targetVersion} before resolving candidates.
     *
     * @param targetVersion raw requested target version
     * @return sanitized target version
     */
    default String sanitizeUploadTargetVersion(String targetVersion) {
        return targetVersion;
    }
    
    /**
     * Return whether an upload version candidate should be silently skipped before validation.
     *
     * @param rawVersion raw candidate version string
     * @return true to drop the candidate
     */
    default boolean shouldSkipUploadVersionCandidate(String rawVersion) {
        return false;
    }
    
    /**
     * Validate requested label updates against existing labels.
     *
     * @param existingLabels current persisted labels, may be null
     * @param newLabels      requested labels, may be null
     * @throws NacosApiException if a reserved label or target version is violated
     */
    default void validateLabels(Map<String, String> existingLabels, Map<String, String> newLabels)
        throws NacosApiException {
    }
    
    /**
     * Optionally handle YAML frontmatter normalization for a resolved version.
     *
     * @param skill             skill object (modified in-place)
     * @param authoritativeName canonical skill name
     * @param resolvedVersion   resolved version identifier
     * @param isFirstCreate     whether this is the first creation
     * @return {@code true} if normalization was handled by this extension; {@code false} to run
     *         standard baseline normalization
     */
    default boolean normalizeFrontmatter(Skill skill, String authoritativeName,
        String resolvedVersion, boolean isFirstCreate) {
        return false;
    }
    
    /**
     * Resolve the physical storage version key from a persisted storage JSON descriptor.
     *
     * @param logicalVersion logical version identifier
     * @param storageJson    persisted storage JSON descriptor
     * @return physical storage version key
     */
    default String resolvePhysicalStorageVersion(String logicalVersion, String storageJson) {
        return logicalVersion;
    }
    
    /**
     * Optional hook invoked right after reading a single file from storage and before deciding
     * whether to skip a missing ({@code null}) payload.
     *
     * <p>Community Nacos uses a no-op default and keeps its legacy skip behavior when
     * {@code content} is {@code null}. Extensions requiring strict file-completeness checks may
     * throw {@link NacosException} with {@link NacosException#NOT_FOUND} so callers can either fail
     * fast or trigger {@link #recoverOnStorageFileNotFound}.</p>
     *
     * @param storageKey storage key that was read
     * @param content    raw file bytes returned by storage, may be {@code null} or empty
     * @throws NacosException if validation fails
     */
    default void validateStorageFile(StorageKey storageKey, byte[] content) throws NacosException {
    }
    
    /**
     * Optional recovery hook when loading a skill version's storage files fails with NOT_FOUND.
     *
     * @param namespaceId       namespace ID
     * @param skillName         skill name
     * @param logicalVersion    logical version being loaded
     * @param failedStorageJson storage JSON that failed to load
     * @param cause             original NOT_FOUND exception
     * @param loader            callback to reload from refreshed storage metadata
     * @return recovered skill
     * @throws NacosException rethrows {@code cause} if recovery is not applicable or fails
     */
    default Skill recoverOnStorageFileNotFound(String namespaceId, String skillName,
        String logicalVersion, String failedStorageJson, NacosException cause,
        SkillStorageLoader loader) throws NacosException {
        throw cause;
    }
    
    /**
     * Optional hook invoked right before checking publish pipeline availability for a namespace.
     *
     * @param namespaceId namespace ID
     */
    default void beforePipelineAvailabilityCheck(String namespaceId) {
    }
    
    /**
     * Callback used by {@link #recoverOnStorageFileNotFound} to reload files from storage.
     */
    @FunctionalInterface
    interface SkillStorageLoader {
        
        /**
         * Load skill files from storage.
         *
         * @param physicalVersion physical storage version key
         * @param provider        storage provider
         * @param files           file paths to read
         * @param storageJson     refreshed storage JSON descriptor
         * @return loaded skill
         * @throws NacosException if loading fails
         */
        Skill load(String physicalVersion, String provider, List<String> files, String storageJson)
            throws NacosException;
    }
}
