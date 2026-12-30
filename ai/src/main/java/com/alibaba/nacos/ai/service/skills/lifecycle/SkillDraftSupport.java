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

import com.alibaba.nacos.ai.model.AiResource;
import com.alibaba.nacos.ai.model.AiResourceVersion;
import com.alibaba.nacos.ai.pipeline.PublishPipelineExecutor;
import com.alibaba.nacos.ai.service.resource.AiResourceManager;
import com.alibaba.nacos.ai.service.skills.SkillIndexManifestService;
import com.alibaba.nacos.ai.service.skills.SkillModelExtension;
import com.alibaba.nacos.ai.service.skills.lifecycle.context.SkillUploadVersionCandidate;
import com.alibaba.nacos.ai.storage.AiResourceStorageContext;
import com.alibaba.nacos.api.ai.model.skills.Skill;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.exception.api.NacosApiException;
import com.alibaba.nacos.plugin.ai.pipeline.model.ResourceFileContent;

import java.util.List;

/**
 * Pure atomic support capabilities exposed to
 * {@link com.alibaba.nacos.ai.service.skills.lifecycle.handler.SkillDraftLifecycleHandler} and
 * {@link com.alibaba.nacos.ai.service.skills.SkillRuntimeQueryExtension} implementations without
 * coupling them to any concrete service class.
 *
 * @author nacos
 */
public interface SkillDraftSupport {
    
    /**
     * Return the shared resource manager.
     *
     * @return {@link AiResourceManager}
     */
    AiResourceManager resourceManager();
    
    /**
     * Return the publish pipeline executor.
     *
     * @return {@link PublishPipelineExecutor}
     */
    PublishPipelineExecutor publishPipelineExecutor();
    
    /**
     * Return the skill index manifest service.
     *
     * @return {@link SkillIndexManifestService}
     */
    SkillIndexManifestService manifestService();
    
    /**
     * Return the active governance extension.
     *
     * @return {@link SkillDraftGovernanceExtension}
     */
    SkillDraftGovernanceExtension governanceExtension();
    
    /**
     * Return the active model extension.
     *
     * @return {@link SkillModelExtension}
     */
    SkillModelExtension modelExtension();
    
    /**
     * Resolve the default storage provider for newly written skill files.
     *
     * @return storage provider name
     */
    String resolveStorageProvider();
    
    /**
     * Select a provider once for a new write. Existing implementations retain their default.
     */
    default String resolveStorageProvider(AiResourceStorageContext context) {
        return resolveStorageProvider();
    }
    
    /**
     * Parse the storage provider from a persisted version storage JSON descriptor.
     *
     * @param storageJson storage JSON
     * @return storage provider name
     */
    String parseStorageProvider(String storageJson);
    
    /**
     * Parse the stored file paths from a persisted version storage JSON descriptor.
     *
     * @param storageJson storage JSON
     * @return file path list, or null if absent/unreadable
     */
    List<String> parseStorageFiles(String storageJson);
    
    /**
     * Build a canonical version storage JSON descriptor including normalized resource metadata.
     *
     * @param namespaceId namespace ID
     * @param skill       skill payload (including normalized resource metadata)
     * @param version     logical version
     * @param files       stored file paths
     * @param contentMd5  computed skill content MD5
     * @param provider    storage provider
     * @return serialized storage JSON
     */
    String buildStorageJson(String namespaceId, Skill skill, String version, List<String> files,
        String contentMd5, String provider);
    
    /**
     * Persist all files of a skill under the specified version and provider.
     *
     * @param namespaceId namespace ID
     * @param skill       skill content
     * @param version     storage version key
     * @param provider    storage provider
     * @return list of stored file paths
     * @throws NacosException if storage write fails
     */
    List<String> writeSkillToStorage(String namespaceId, Skill skill, String version,
        String provider) throws NacosException;
    
    /**
     * Whether the selected provider opts into bundles for new numbered versions.
     */
    default boolean useArchive(String provider) {
        return false;
    }
    
    /**
     * Write one immutable archive to a binary provider and return its complete storage descriptor.
     */
    default String writeSkillArchiveToStorage(String namespaceId, Skill skill, String version,
        String provider) throws NacosException {
        throw new NacosException(NacosException.SERVER_ERROR,
            "Skill archive writes are unsupported");
    }
    
    /**
     * Remove files present in a previous draft descriptor that are absent from the replacement.
     *
     * @param namespaceId         namespace ID
     * @param skillName           skill name
     * @param version             logical draft version
     * @param previousStorageJson previous storage JSON descriptor
     * @param provider            storage provider
     * @param retainedFiles       files written by the replacement
     * @throws NacosException if file deletion fails
     */
    void deleteRemovedSkillStorageFiles(String namespaceId, String skillName, String version,
        String previousStorageJson, String provider, List<String> retainedFiles)
        throws NacosException;
    
    /**
     * Delete all storage files associated with a stored skill version.
     *
     * @param namespaceId namespace ID
     * @param skillName   skill name
     * @param version     logical version
     * @param storageJson storage JSON descriptor
     * @throws NacosException if storage deletion fails
     */
    void deleteStoredSkillVersion(String namespaceId, String skillName, String version,
        String storageJson) throws NacosException;
    
    /**
     * Load a skill from storage using its persisted storage JSON descriptor.
     *
     * @param namespaceId namespace ID
     * @param skillName   skill name
     * @param version     logical version
     * @param storageJson storage JSON descriptor
     * @return loaded skill
     * @throws NacosException if loading fails
     */
    Skill loadSkillFromStorage(String namespaceId, String skillName, String version,
        String storageJson) throws NacosException;
    
    /**
     * Pass false for revision-bound reads to bypass archive caches and disable missing-file recovery.
     */
    default Skill loadSkillFromStorage(String namespaceId, String skillName, String version,
        String storageJson, boolean allowCache) throws NacosException {
        return loadSkillFromStorage(namespaceId, skillName, version, storageJson);
    }
    
    /**
     * Normalize SKILL.md YAML frontmatter using the active governance extension and baseline rules.
     *
     * @param skill             skill object (modified in-place)
     * @param authoritativeName canonical skill name
     * @param resolvedVersion   resolved version string
     * @param isFirstCreate     whether this is the first creation of the skill
     */
    void normalizeFrontmatter(Skill skill, String authoritativeName, String resolvedVersion,
        boolean isFirstCreate);
    
    /**
     * Assert that two skill names match identically.
     *
     * @param expected expected name
     * @param actual   actual name
     * @throws NacosApiException if names do not match
     */
    void requireSameSkillName(String expected, String actual) throws NacosApiException;
    
    /**
     * Validate a skill name for a write operation against active parameter check rules.
     *
     * @param skillName skill name
     * @param existing  existing meta row, or null for creation
     * @throws NacosApiException if validation fails
     */
    void checkSkillNameForWrite(String skillName, AiResource existing) throws NacosApiException;
    
    /**
     * Verify the current requester has write permission to upload/overwrite an existing resource.
     *
     * @param meta existing resource meta
     * @throws NacosException if access is denied
     */
    void checkWritableUploadResource(AiResource meta) throws NacosException;
    
    /**
     * Build publish-pipeline file descriptors from a skill.
     *
     * @param skill skill content
     * @return pipeline file list
     */
    List<ResourceFileContent> buildPipelineFiles(Skill skill);
    
    /**
     * Update the index manifest for a newly published formal version and schedule index maintenance.
     *
     * @param namespaceId namespace ID
     * @param skillName   skill name
     * @param version     published version
     * @param published   persisted published version row
     * @throws NacosException if manifest update fails
     */
    void updateFormalVersionManifest(String namespaceId, String skillName, String version,
        AiResourceVersion published) throws NacosException;
    
    /**
     * Best-effort rebuild of the skill index manifest from database state.
     *
     * @param namespaceId namespace ID
     * @param skillName   skill name
     */
    void refreshSkillIndexManifest(String namespaceId, String skillName);
    
    /**
     * Schedule asynchronous search index maintenance for a skill.
     *
     * @param namespaceId namespace ID
     * @param skillName   skill name
     */
    void scheduleSkillIndexMaintenance(String namespaceId, String skillName);
    
    /**
     * Best-effort refresh of cached display frontmatter and description on the skill metadata row.
     *
     * @param namespaceId    namespace ID
     * @param skillName      skill name
     * @param changedVersion version whose content changed, or {@code null} when lifecycle pointers
     *                       or labels changed
     */
    default void refreshFrontMatter(String namespaceId, String skillName, String changedVersion) {
    }
    
    /**
     * Resolve strict upload version from SKILL.md frontmatter, optional ZIP bytes, or targetVersion.
     *
     * @param skillMd       SKILL.md content
     * @param zipBytes      optional ZIP bytes
     * @param targetVersion optional targetVersion parameter
     * @return validated version string
     * @throws NacosApiException if explicit version has invalid format
     */
    String resolveStrictUploadVersion(String skillMd, byte[] zipBytes, String targetVersion)
        throws NacosApiException;
    
    /**
     * Resolve a non-colliding upload version against existing versions in DB.
     *
     * @param namespaceId      namespace ID
     * @param skillName        skill name
     * @param candidateVersion candidate version
     * @return non-colliding version
     * @throws NacosException if lookup fails
     */
    String resolveFinalUploadVersion(String namespaceId, String skillName, String candidateVersion)
        throws NacosException;
    
    /**
     * Resolve a non-colliding upload version against a supplied list of existing versions.
     *
     * @param existingVersions existing version strings
     * @param candidateVersion candidate version
     * @return non-colliding version
     */
    String resolveFinalUploadVersion(List<String> existingVersions, String candidateVersion);
    
    /**
     * Resolve target upload version for a skill upload.
     *
     * @param namespaceId    namespace ID
     * @param skillName      skill name
     * @param meta           existing meta, or null for new skill
     * @param uploadVersions parsed upload version candidates
     * @return target version
     * @throws NacosException if lookup fails
     */
    String resolveUploadTargetVersion(String namespaceId, String skillName, AiResource meta,
        List<SkillUploadVersionCandidate> uploadVersions) throws NacosException;
    
    /**
     * Select the first usable upload version candidate.
     *
     * @param candidates       parsed candidates
     * @param existingVersions existing versions
     * @param editingVersion   current editing version, may be null
     * @return first available candidate or empty candidate
     */
    SkillUploadVersionCandidate resolveFirstAvailableUploadVersionCandidate(
        List<SkillUploadVersionCandidate> candidates, List<String> existingVersions,
        String editingVersion);
    
    /**
     * Resolve initial upload version for a brand-new skill from a candidate.
     *
     * @param candidate selected candidate
     * @return version string
     */
    String resolveNewUploadVersion(SkillUploadVersionCandidate candidate);
    
    /**
     * Resolve precheck target version for an existing skill.
     *
     * @param candidate        selected candidate
     * @param existingVersions existing versions
     * @param editingVersion   current editing version, may be null
     * @return target version
     */
    String resolvePrecheckTargetVersion(SkillUploadVersionCandidate candidate,
        List<String> existingVersions, String editingVersion);
    
    /**
     * Resolve draft version to use when overwriting an existing editing draft.
     *
     * @param namespaceId      namespace ID
     * @param skillName        skill name
     * @param candidateVersion uploaded candidate version
     * @param editingVersion   current editing draft version
     * @return version to keep or replace with
     * @throws NacosException if lookup fails
     */
    String resolveOverwriteDraftVersion(String namespaceId, String skillName,
        String candidateVersion, String editingVersion) throws NacosException;
    
    /**
     * Resolve a user-specified or auto-bumped target version for draft creation.
     *
     * @param namespaceId    namespace ID
     * @param skillName      skill name
     * @param targetVersion  optional requested target version
     * @param basedOnVersion optional requested base version
     * @param baseVersion    resolved base version
     * @return resolved draft version
     * @throws NacosException if validation or lookup fails
     */
    String resolveSpecifiedDraftVersion(String namespaceId, String skillName, String targetVersion,
        String basedOnVersion, String baseVersion) throws NacosException;
    
    /**
     * System-level publish triggered after review auto-approval.
     *
     * @param namespaceId namespace ID
     * @param skillName   skill name
     * @param version     approved version
     * @throws NacosException if publish fails
     */
    void publishApprovedBySystem(String namespaceId, String skillName, String version)
        throws NacosException;
    
    /**
     * Force-publish a skill version via the operation service entry point.
     *
     * @param namespaceId namespace ID
     * @param skillName   skill name
     * @param version     target version
     * @param commitMsg   optional commit message
     * @throws NacosException if publish fails
     */
    void forcePublishVersion(String namespaceId, String skillName, String version, String commitMsg)
        throws NacosException;
}
