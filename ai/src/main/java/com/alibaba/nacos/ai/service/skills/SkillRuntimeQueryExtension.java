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
import com.alibaba.nacos.ai.model.skills.SkillIndexManifest;
import com.alibaba.nacos.ai.service.repository.AiResourceVersionPersistService;
import com.alibaba.nacos.ai.service.resource.AiResourceManager;
import com.alibaba.nacos.ai.service.skills.lifecycle.SkillDraftSupport;
import com.alibaba.nacos.api.ai.model.skills.Skill;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.exception.api.NacosApiException;

/**
 * Stateless runtime query and manifest projection extension SPI for client-facing skill queries.
 *
 * <p>Community Nacos uses {@link #NOOP}, serving only formally published versions indexed in
 * {@link SkillIndexManifest}.</p>
 *
 * @author nacos
 */
public interface SkillRuntimeQueryExtension {
    
    /**
     * Default no-op runtime query extension.
     */
    SkillRuntimeQueryExtension NOOP = new SkillRuntimeQueryExtension() {
    };
    
    /**
     * Validate an explicit {@code version} parameter on client query endpoints.
     *
     * @param version explicit version parameter, may be null/blank
     * @throws NacosApiException if the version parameter is forbidden
     */
    default void validateQueryVersion(String version) throws NacosApiException {
    }
    
    /**
     * Attempt to resolve an extension-managed version from the index manifest before standard label
     * lookup runs.
     *
     * @param manifest queried index manifest
     * @param version  explicit version parameter, may be blank
     * @param label    requested label, may be blank
     * @return resolved version identifier, or {@code null} to fall back to standard manifest lookup
     */
    default String resolveManifestVersion(SkillIndexManifest manifest, String version,
        String label) {
        return null;
    }
    
    /**
     * Return whether {@code resolvedVersion} represents a queryable extension entry on the manifest
     * that is stored outside {@link SkillIndexManifest#getVersions()}.
     *
     * @param manifest        index manifest
     * @param resolvedVersion resolved version identifier
     * @return true if queryable via extension entry
     */
    default boolean isQueryableManifestExtension(SkillIndexManifest manifest,
        String resolvedVersion) {
        return false;
    }
    
    /**
     * Return whether the manifest carries extension-specific queryable content even when
     * {@link SkillIndexManifest#getVersions()} is empty.
     *
     * @param manifest index manifest
     * @return true if manifest should be persisted even with no formal online versions
     */
    default boolean hasExtensionManifestContent(SkillIndexManifest manifest) {
        return false;
    }
    
    /**
     * Enrich a rebuilt manifest during skill index refresh (for example when a skill is re-enabled).
     *
     * @param namespaceId namespace ID
     * @param skillName   skill name
     * @param manifest    newly built manifest to enrich
     * @param support     shared atomic support callbacks
     * @throws NacosException if enrichment fails
     */
    default void onRefreshManifest(String namespaceId, String skillName,
        SkillIndexManifest manifest, SkillDraftSupport support) throws NacosException {
    }
    
    /**
     * Fallback version resolution used by client listener queries when manifest lookup alone does
     * not cover an extension-managed label.
     *
     * @param namespaceId           namespace ID
     * @param skillName             skill name
     * @param version               requested version
     * @param label                 requested label
     * @param resourceManager       resource manager, may be null in minimal unit tests
     * @param versionPersistService version persist service
     * @return resolved version identifier, or {@code null} if not applicable
     * @throws NacosException if access/state check fails
     */
    default String resolveClientFallbackVersion(String namespaceId, String skillName,
        String version, String label, AiResourceManager resourceManager,
        AiResourceVersionPersistService versionPersistService) throws NacosException {
        return null;
    }
    
    /**
     * Optionally load skill content directly during {@code querySkill} without requiring a manifest
     * hit (for example when querying a mutable extension draft by label).
     *
     * @param namespaceId namespace ID
     * @param skillName   skill name
     * @param version     requested version
     * @param label       requested label
     * @param meta        verified readable resource meta
     * @param support     shared atomic support callbacks
     * @return loaded skill if handled directly, or {@code null} to continue standard manifest flow
     * @throws NacosException if direct load fails
     */
    default Skill loadDirectIfApplicable(String namespaceId, String skillName, String version,
        String label, AiResource meta, SkillDraftSupport support) throws NacosException {
        return null;
    }
    
    /**
     * Resolve the effective MD5 returned on a client listener query after loading the skill.
     *
     * @param resolvedVersion resolved version identifier
     * @param storedMd5       persisted content MD5 from storage JSON, may be null
     * @param loadedSkill     loaded skill payload
     * @return effective content MD5, or null/blank to trigger legacy backfill when permitted
     */
    default String resolveEffectiveMd5(String resolvedVersion, String storedMd5,
        Skill loadedSkill) {
        return storedMd5;
    }
    
    /**
     * Return whether legacy MD5 backfill should run when effective MD5 is blank.
     *
     * @param resolvedVersion resolved version identifier
     * @return true to allow backfill
     */
    default boolean shouldBackfillMd5(String resolvedVersion) {
        return true;
    }
}
