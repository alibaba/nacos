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

import com.alibaba.nacos.ai.constant.AiResourceConstants;
import com.alibaba.nacos.ai.model.AiResource;
import com.alibaba.nacos.ai.model.AiResourceVersion;
import com.alibaba.nacos.ai.service.VisibilityHelper;
import com.alibaba.nacos.ai.service.resource.AiResourceManager;
import com.alibaba.nacos.ai.service.resource.NumberedDraftManager;
import com.alibaba.nacos.ai.service.resource.ResourceVersionInfo;
import com.alibaba.nacos.ai.service.skills.lifecycle.SkillDraftSupport;
import com.alibaba.nacos.ai.service.skills.lifecycle.context.SkillCreateDraftContext;
import com.alibaba.nacos.ai.service.skills.lifecycle.context.SkillDraftContext;
import com.alibaba.nacos.ai.service.skills.lifecycle.context.SkillPrecheckContext;
import com.alibaba.nacos.ai.service.skills.lifecycle.context.SkillPublishContext;
import com.alibaba.nacos.ai.service.skills.lifecycle.context.SkillUpdateDraftContext;
import com.alibaba.nacos.ai.service.skills.lifecycle.context.SkillUploadContext;
import com.alibaba.nacos.ai.service.skills.lifecycle.context.SkillUploadVersionCandidate;
import com.alibaba.nacos.ai.service.skills.lifecycle.context.SkillVersionDraftContext;
import com.alibaba.nacos.ai.service.skills.mode.SkillDraftMode;
import com.alibaba.nacos.ai.service.trace.AiResourceTraceService;
import com.alibaba.nacos.ai.storage.AiResourceStorageContext;
import com.alibaba.nacos.ai.storage.AiResourceStorageOperation;
import com.alibaba.nacos.ai.utils.AiResourceVersionStorageJsonUtil;
import com.alibaba.nacos.ai.utils.SkillContentDigestUtils;
import com.alibaba.nacos.api.ai.model.skills.Skill;
import com.alibaba.nacos.api.ai.model.skills.SkillUploadPrecheckResult;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.exception.api.NacosApiException;
import com.alibaba.nacos.api.model.v2.ErrorCode;
import com.alibaba.nacos.common.utils.StringUtils;
import com.alibaba.nacos.plugin.ai.pipeline.model.SkillPipelineContext;
import com.alibaba.nacos.sys.env.EnvUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;

/**
 * Default community {@link SkillDraftLifecycleHandler} implementing the standard versioned draft
 * lifecycle.
 *
 * <p>Each draft occupies a concrete version identifier ({@code x.y.z} or {@code vN}) and moves
 * through {@code draft -> reviewing -> reviewed -> online}.</p>
 *
 * @author nacos
 */
@Component
public class VersionedSkillDraftLifecycleHandler implements SkillDraftLifecycleHandler {
    
    private static final Logger LOGGER =
        LoggerFactory.getLogger(VersionedSkillDraftLifecycleHandler.class);
    
    private static final String RESOURCE_TYPE_SKILL = AiResourceConstants.RESOURCE_TYPE_SKILL;
    
    private static final String DEFAULT_AUTHOR = "-";
    
    private static final String AUTO_PUBLISH_AFTER_REVIEW_ENABLED_KEY =
        "nacos.ai.skill.auto-publish-after-review.enabled";
    
    @Override
    public SkillDraftMode mode() {
        return SkillDraftMode.VERSIONED;
    }
    
    @Override
    public SkillUploadPrecheckResult precheckUpload(SkillPrecheckContext context,
        SkillDraftSupport support) throws NacosException {
        SkillUploadPrecheckResult result = context.getResult();
        AiResource meta = context.getMeta();
        if (meta == null) {
            result.setExists(false);
            SkillUploadVersionCandidate uploadVersion =
                support.resolveFirstAvailableUploadVersionCandidate(context.getUploadVersions(),
                    Collections.emptyList(), null);
            String resolvedTargetVersion = support.resolveNewUploadVersion(uploadVersion);
            fillPrecheckVersion(result, context.getPrimaryCandidate(), resolvedTargetVersion);
            result.setPrecheckCode(resolveVersionPrecheckCode(result));
            return result;
        }
        
        ResourceVersionInfo info = context.getVersionInfo();
        String namespaceId = context.getNamespaceId();
        String skillName = context.getSkillName();
        result.setMaxPublishedVersion(support.resourceManager()
            .resolveMaxPublishedVersion(namespaceId, skillName, RESOURCE_TYPE_SKILL));
        String editing = info.getEditingVersion();
        String reviewing = info.getReviewingVersion();
        List<String> existingVersions = support.resourceManager()
            .listExistingVersions(namespaceId, skillName, RESOURCE_TYPE_SKILL);
        SkillUploadVersionCandidate uploadVersion =
            support.resolveFirstAvailableUploadVersionCandidate(context.getUploadVersions(),
                existingVersions, editing);
        fillPrecheckVersion(result, context.getPrimaryCandidate(),
            support.resolvePrecheckTargetVersion(uploadVersion, existingVersions, editing));
        result.setEditingVersion(editing);
        result.setReviewingVersion(reviewing);
        
        if (StringUtils.isNotBlank(reviewing)) {
            result.setPrecheckCode(SkillUploadPrecheckResult.PRECHECK_CODE_REVIEWING_EXISTS);
            return result;
        }
        if (StringUtils.isNotBlank(editing)) {
            result.setPrecheckCode(SkillUploadPrecheckResult.PRECHECK_CODE_DRAFT_EXISTS);
            return result;
        }
        result.setPrecheckCode(resolveVersionPrecheckCode(result));
        return result;
    }
    
    @Override
    public String uploadSkill(SkillUploadContext context, SkillDraftSupport support)
        throws NacosException {
        String namespaceId = context.getNamespaceId();
        Skill skill = context.getSkill();
        String name = context.getSkillName();
        AiResource meta = context.getMeta();
        String targetVersion = support.resolveUploadTargetVersion(namespaceId, name, meta,
            context.getUploadVersions());
        String uploadAction = context.getUploadAction();
        String commitMsg = context.getCommitMsg();
        String result;
        if (StringUtils.isBlank(uploadAction)) {
            if (context.isOverwrite()) {
                result = overwriteUploadedSkill(namespaceId, skill, targetVersion, meta, false,
                    commitMsg, support);
            } else {
                result = createUploadedSkillDraft(namespaceId, skill, targetVersion, meta,
                    commitMsg, support);
            }
        } else if (SkillUploadPrecheckResult.ACTION_CREATE_DRAFT.equals(uploadAction)) {
            result = createUploadedSkillDraft(namespaceId, skill, targetVersion, meta, commitMsg,
                support);
        } else if (SkillUploadPrecheckResult.ACTION_OVERWRITE_DRAFT.equals(uploadAction)) {
            result = overwriteUploadedSkill(namespaceId, skill, targetVersion, meta, true,
                commitMsg, support);
        } else if (SkillUploadPrecheckResult.ACTION_DELETE_DRAFT_AND_CREATE.equals(uploadAction)) {
            result = overwriteUploadedSkill(namespaceId, skill, targetVersion, meta, true,
                commitMsg, support);
        } else {
            throw new NacosApiException(NacosException.INVALID_PARAM,
                ErrorCode.PARAMETER_VALIDATE_ERROR, "Unsupported uploadAction: " + uploadAction);
        }
        if (meta == null && context.isAutoPublishIfNew()) {
            support.forcePublishVersion(namespaceId, name, targetVersion, commitMsg);
        }
        return result;
    }
    
    @Override
    public String createDraft(SkillCreateDraftContext context, SkillDraftSupport support)
        throws NacosException {
        String namespaceId = context.getNamespaceId();
        String name = context.getSkillName();
        String basedOnVersion = context.getBasedOnVersion();
        String targetVersion = context.getTargetVersion();
        Skill initialContent = context.getInitialContent();
        String commitMsg = context.getCommitMsg();
        AiResource meta = context.getMeta();
        
        support.governanceExtension().validateExternalVersion(targetVersion);
        
        if (meta == null) {
            if (StringUtils.isNotBlank(basedOnVersion)) {
                throw new NacosApiException(NacosException.NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND,
                    "Skill not found: " + name
                        + ", cannot use basedOnVersion for a brand-new skill");
            }
            if (initialContent == null) {
                throw new NacosApiException(NacosException.INVALID_PARAM,
                    ErrorCode.PARAMETER_MISSING,
                    "skillCard is required when creating a brand-new skill draft");
            }
            support.checkSkillNameForWrite(name, null);
            String version = StringUtils.isBlank(targetVersion)
                ? support.resolveFinalUploadVersion(namespaceId, name,
                    support.resolveStrictUploadVersion(initialContent.getSkillMd(), null,
                        null))
                : support.resolveSpecifiedDraftVersion(namespaceId, name, targetVersion, null,
                    null);
            createVersionedDraftWithSkill(namespaceId, initialContent, version, null, true,
                commitMsg, support);
            AiResourceTraceService.logSuccess(RESOURCE_TYPE_SKILL, name, version,
                AiResourceTraceService.OP_CREATE_DRAFT,
                VisibilityHelper.resolveCurrentIdentity(), VisibilityHelper.resolveClientIp());
            return version;
        }
        
        VisibilityHelper.checkWritableResource(meta);
        support.requireSameSkillName(meta.getName(), name);
        ResourceVersionInfo info = context.getVersionInfo() != null ? context.getVersionInfo()
            : AiResourceManager.requireVersionInfo(meta);
        AiResourceManager.ensureNoWorkingVersion(info, "create draft");
        
        String base = support.resourceManager()
            .resolveBaseVersion(namespaceId, name, RESOURCE_TYPE_SKILL, meta, basedOnVersion);
        String newVersion = support.resolveSpecifiedDraftVersion(namespaceId, name, targetVersion,
            basedOnVersion, base);
        
        if (StringUtils.isBlank(base)) {
            if (initialContent == null) {
                throw new NacosApiException(NacosException.INVALID_PARAM,
                    ErrorCode.PARAMETER_MISSING,
                    "skillCard is required when no published version exists to fork from");
            }
            createVersionedDraftWithSkill(namespaceId, initialContent, newVersion, meta, false,
                commitMsg, support);
        } else {
            if (initialContent != null) {
                throw new NacosApiException(NacosException.INVALID_PARAM,
                    ErrorCode.PARAMETER_VALIDATE_ERROR,
                    "skillCard must not be set when creating a draft from an existing version; "
                        + "omit it to fork, then use PUT /draft to edit");
            }
            AiResourceVersion baseVersionRow = support.resourceManager()
                .findVersion(namespaceId, name, RESOURCE_TYPE_SKILL, base);
            Skill baseSkill = support.loadSkillFromStorage(namespaceId, name, base,
                baseVersionRow != null ? baseVersionRow.getStorage() : null, false);
            String provider = resolveNewStorageProvider(namespaceId, name, newVersion,
                AiResourceStorageOperation.CREATE_VERSION, support);
            persistVersionedDraft(namespaceId, baseSkill, newVersion, meta, null, provider,
                commitMsg, support);
        }
        AiResourceTraceService.logSuccess(RESOURCE_TYPE_SKILL, name, newVersion,
            AiResourceTraceService.OP_CREATE_DRAFT,
            VisibilityHelper.resolveCurrentIdentity(), VisibilityHelper.resolveClientIp());
        return newVersion;
    }
    
    @Override
    public void updateDraft(SkillUpdateDraftContext context, SkillDraftSupport support)
        throws NacosException {
        String namespaceId = context.getNamespaceId();
        Skill draftSkill = context.getDraftSkill();
        String name = context.getSkillName();
        AiResource meta = context.getMeta();
        ResourceVersionInfo info = context.getVersionInfo();
        String editing = info.getEditingVersion();
        if (StringUtils.isBlank(editing)) {
            throw new NacosApiException(NacosException.NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND,
                "No editing draft exists for skill: " + name);
        }
        overwriteEditingDraft(namespaceId, draftSkill, meta, editing, context.getCommitMsg(),
            support);
        AiResourceTraceService.logSuccess(RESOURCE_TYPE_SKILL, name, editing,
            AiResourceTraceService.OP_UPDATE_DRAFT,
            VisibilityHelper.resolveCurrentIdentity(), VisibilityHelper.resolveClientIp());
    }
    
    @Override
    public void deleteDraft(SkillDraftContext context, SkillDraftSupport support)
        throws NacosException {
        String namespaceId = context.getNamespaceId();
        String name = context.getSkillName();
        if (context.getMeta() == null) {
            return;
        }
        support.resourceManager().numberedDrafts().delete(context.getMeta(),
            v -> support.deleteStoredSkillVersion(namespaceId, name, v.getVersion(),
                v.getStorage()));
        support.refreshFrontMatter(namespaceId, name, null);
    }
    
    @Override
    public String submit(SkillVersionDraftContext context, SkillDraftSupport support)
        throws NacosException {
        String namespaceId = context.getNamespaceId();
        String name = context.getSkillName();
        AiResource meta = context.getMeta();
        ResourceVersionInfo info = context.getVersionInfo();
        
        support.governanceExtension().validateExternalVersion(context.getVersion());
        String target = support.resourceManager()
            .resolveSubmitTarget(info, context.getVersion(), RESOURCE_TYPE_SKILL, name);
        AiResourceVersion versionRow = support.resourceManager()
            .requireSubmitVersion(namespaceId, name, RESOURCE_TYPE_SKILL, target);
        if (NumberedDraftManager.activeReview(versionRow)) {
            support.refreshFrontMatter(namespaceId, name, null);
            return target;
        }
        
        Skill skill = support.loadSkillFromStorage(namespaceId, name, target,
            versionRow.getStorage(), false);
        SkillPipelineContext pipelineCtx = new SkillPipelineContext();
        pipelineCtx.setNamespaceId(namespaceId);
        pipelineCtx.setResourceName(name);
        pipelineCtx.setVersion(target);
        pipelineCtx.setFiles(support.buildPipelineFiles(skill));
        
        support.governanceExtension().beforePipelineAvailabilityCheck(namespaceId);
        support.resourceManager().numberedDrafts().submit(meta, versionRow, pipelineCtx,
            support.publishPipelineExecutor(),
            () -> EnvUtil.getProperty(AUTO_PUBLISH_AFTER_REVIEW_ENABLED_KEY, Boolean.class, false),
            published -> support.updateFormalVersionManifest(namespaceId, name, target, published));
        support.refreshFrontMatter(namespaceId, name, null);
        return target;
    }
    
    @Override
    public void publish(SkillPublishContext context, SkillDraftSupport support)
        throws NacosException {
        String namespaceId = context.getNamespaceId();
        String name = context.getSkillName();
        String version = context.getVersion();
        support.governanceExtension().validateExternalVersion(version);
        AiResourceVersion published = support.resourceManager().numberedDrafts().publish(
            namespaceId, name, RESOURCE_TYPE_SKILL, version, context.isForce());
        support.updateFormalVersionManifest(namespaceId, name, version, published);
    }
    
    @Override
    public void redraft(SkillVersionDraftContext context, SkillDraftSupport support)
        throws NacosException {
        String version = context.getVersion();
        if (StringUtils.isBlank(version)) {
            throw new NacosApiException(NacosException.INVALID_PARAM, ErrorCode.PARAMETER_MISSING,
                "Request parameter `version` should not be blank.");
        }
        support.resourceManager().numberedDrafts().redraft(context.getNamespaceId(),
            context.getSkillName(),
            RESOURCE_TYPE_SKILL, version);
        support.refreshFrontMatter(context.getNamespaceId(), context.getSkillName(), null);
    }
    
    @Override
    public String resolveReadVersion(String requestedVersion, ResourceVersionInfo versionInfo) {
        return requestedVersion;
    }
    
    /**
     * Overwrite an existing versioned editing draft in place, cleaning up removed resource files.
     *
     * @param namespaceId namespace ID
     * @param skill       replacement skill content
     * @param meta        existing resource meta
     * @param editing     editing draft version
     * @param commitMsg   optional commit message
     * @param support     shared atomic support callbacks
     * @throws NacosException if update fails
     */
    public void overwriteEditingDraft(String namespaceId, Skill skill, AiResource meta,
        String editing, String commitMsg, SkillDraftSupport support) throws NacosException {
        String name = skill.getName();
        AiResourceVersion draftVersion = support.resourceManager()
            .requireDraftVersion(namespaceId, name, RESOURCE_TYPE_SKILL, editing);
        support.normalizeFrontmatter(skill, name, editing, false);
        String provider = support.parseStorageProvider(draftVersion.getStorage());
        persistVersionedDraft(namespaceId, skill, editing, meta, draftVersion, provider,
            commitMsg, support);
    }
    
    private String createUploadedSkillDraft(String namespaceId, Skill skill, String uploadVersion,
        AiResource meta, String commitMsg, SkillDraftSupport support) throws NacosException {
        String name = skill.getName();
        if (meta == null) {
            createVersionedDraftWithSkill(namespaceId, skill, uploadVersion, null, true, commitMsg,
                support);
            AiResourceTraceService.logSuccess(RESOURCE_TYPE_SKILL, name, uploadVersion,
                AiResourceTraceService.OP_UPLOAD,
                VisibilityHelper.resolveCurrentIdentity(), VisibilityHelper.resolveClientIp());
            return name;
        }
        
        support.checkWritableUploadResource(meta);
        ResourceVersionInfo info = AiResourceManager.requireVersionInfo(meta);
        AiResourceManager.ensureNoWorkingVersion(info, "upload");
        
        String newVersion = support.resolveFinalUploadVersion(namespaceId, name, uploadVersion);
        createVersionedDraftWithSkill(namespaceId, skill, newVersion, meta, false, commitMsg,
            support);
        AiResourceTraceService.logSuccess(RESOURCE_TYPE_SKILL, name, newVersion,
            AiResourceTraceService.OP_UPLOAD,
            VisibilityHelper.resolveCurrentIdentity(), VisibilityHelper.resolveClientIp());
        return name;
    }
    
    private String overwriteUploadedSkill(String namespaceId, Skill skill, String uploadVersion,
        AiResource meta, boolean requireEditingDraft, String commitMsg,
        SkillDraftSupport support) throws NacosException {
        String name = skill.getName();
        if (meta == null) {
            if (requireEditingDraft) {
                throw new NacosApiException(NacosException.CONFLICT, ErrorCode.RESOURCE_CONFLICT,
                    "No editing draft to overwrite: " + name);
            }
            createVersionedDraftWithSkill(namespaceId, skill, uploadVersion, null, true, commitMsg,
                support);
            AiResourceTraceService.logSuccess(RESOURCE_TYPE_SKILL, name, uploadVersion,
                AiResourceTraceService.OP_UPLOAD,
                VisibilityHelper.resolveCurrentIdentity(), VisibilityHelper.resolveClientIp());
            return name;
        }
        
        support.checkWritableUploadResource(meta);
        ResourceVersionInfo info = AiResourceManager.requireVersionInfo(meta);
        ensureNoReviewingVersion(info, "overwrite upload");
        String editing = info.getEditingVersion();
        if (StringUtils.isNotBlank(editing)) {
            String targetVersion = support.resolveOverwriteDraftVersion(namespaceId, name,
                uploadVersion, editing);
            if (editing.equals(targetVersion)) {
                overwriteEditingDraft(namespaceId, skill, meta, editing, commitMsg, support);
                AiResourceTraceService.logSuccess(RESOURCE_TYPE_SKILL, name, editing,
                    AiResourceTraceService.OP_UPLOAD,
                    VisibilityHelper.resolveCurrentIdentity(),
                    VisibilityHelper.resolveClientIp());
                return name;
            }
            replaceUploadedDraft(namespaceId, skill, meta, editing,
                targetVersion, commitMsg, support);
            AiResourceTraceService.logSuccess(RESOURCE_TYPE_SKILL, name, targetVersion,
                AiResourceTraceService.OP_UPLOAD,
                VisibilityHelper.resolveCurrentIdentity(), VisibilityHelper.resolveClientIp());
            return name;
        }
        
        if (requireEditingDraft) {
            throw new NacosApiException(NacosException.CONFLICT, ErrorCode.RESOURCE_CONFLICT,
                "No editing draft to overwrite: " + name);
        }
        
        String newVersion = support.resolveFinalUploadVersion(namespaceId, name, uploadVersion);
        createVersionedDraftWithSkill(namespaceId, skill, newVersion, meta, false, commitMsg,
            support);
        AiResourceTraceService.logSuccess(RESOURCE_TYPE_SKILL, name, newVersion,
            AiResourceTraceService.OP_UPLOAD,
            VisibilityHelper.resolveCurrentIdentity(), VisibilityHelper.resolveClientIp());
        return name;
    }
    
    private void replaceUploadedDraft(String namespaceId, Skill skill, AiResource meta,
        String editing, String targetVersion, String commitMsg, SkillDraftSupport support)
        throws NacosException {
        String name = skill.getName();
        String provider = resolveNewStorageProvider(namespaceId, name, targetVersion,
            AiResourceStorageOperation.CREATE_VERSION, support);
        AiResourceVersion previous = support.resourceManager()
            .requireDraftVersion(namespaceId, name, RESOURCE_TYPE_SKILL, editing);
        support.normalizeFrontmatter(skill, name, targetVersion, false);
        support.requireSameSkillName(name, skill.getName());
        persistVersionedDraft(namespaceId, skill, targetVersion, meta, previous, provider,
            commitMsg, support);
    }
    
    private void createVersionedDraftWithSkill(String namespaceId, Skill skill, String version,
        AiResource existedMeta, boolean isNewSkill, String commitMsg, SkillDraftSupport support)
        throws NacosException {
        AiResourceStorageOperation operation = isNewSkill
            ? AiResourceStorageOperation.CREATE_RESOURCE
            : AiResourceStorageOperation.CREATE_VERSION;
        String provider = resolveNewStorageProvider(namespaceId, skill.getName(), version,
            operation, support);
        String name = skill.getName();
        support.normalizeFrontmatter(skill, name, version, isNewSkill);
        support.requireSameSkillName(name, skill.getName());
        persistVersionedDraft(namespaceId, skill, version, existedMeta, null, provider, commitMsg,
            support);
    }
    
    private String resolveNewStorageProvider(String namespaceId, String name, String version,
        AiResourceStorageOperation operation, SkillDraftSupport support) {
        AiResourceStorageContext context = new AiResourceStorageContext(namespaceId,
            RESOURCE_TYPE_SKILL, name, version, null, operation, mode().name());
        String provider;
        try {
            provider = support.resolveStorageProvider(context);
        } catch (RuntimeException e) {
            LOGGER.warn("Skill storage selection failed, namespace={}, skill={}, version={}, "
                + "mode={}, operation={}, cause={}", namespaceId, name, version,
                context.lifecycleMode(), operation, e.getClass().getSimpleName());
            throw e;
        }
        LOGGER.info("Selected Skill storage provider, namespace={}, skill={}, version={}, "
            + "mode={}, operation={}, provider={}", namespaceId, name, version,
            context.lifecycleMode(), operation, provider);
        return provider;
    }
    
    private void persistVersionedDraft(String namespaceId, Skill skill, String version,
        AiResource meta, AiResourceVersion previous, String provider, String commitMsg,
        SkillDraftSupport support) throws NacosException {
        String name = skill.getName();
        boolean overwrite = previous != null && version.equals(previous.getVersion());
        boolean archive =
            overwrite ? AiResourceVersionStorageJsonUtil.hasArchive(previous.getStorage())
                : support.useArchive(provider);
        AiResourceVersion next =
            NumberedDraftManager.target(namespaceId, name, RESOURCE_TYPE_SKILL, version);
        String user = VisibilityHelper.resolveCurrentIdentity();
        next.setAuthor(StringUtils.isBlank(user) ? DEFAULT_AUTHOR : user);
        next.setDesc(StringUtils.isNotBlank(commitMsg) ? commitMsg : overwrite ? null : "");
        if (archive) {
            next.setStorage(
                support.writeSkillArchiveToStorage(namespaceId, skill, version, provider));
        }
        support.resourceManager().numberedDrafts().save(meta, previous, next,
            meta == null ? skill.getDescription() : null, null, archive ? null : () -> {
                List<String> files =
                    support.writeSkillToStorage(namespaceId, skill, version, provider);
                if (overwrite) {
                    support.deleteRemovedSkillStorageFiles(namespaceId, name, version,
                        previous.getStorage(), provider, files);
                }
                return support.buildStorageJson(namespaceId, skill, version, files,
                    SkillContentDigestUtils.computeContentMd5(skill), provider);
            },
            row -> support.deleteStoredSkillVersion(namespaceId, name, row.getVersion(),
                row.getStorage()));
        support.refreshFrontMatter(namespaceId, name, version);
    }
    
    private static void ensureNoReviewingVersion(ResourceVersionInfo info, String action)
        throws NacosApiException {
        if (StringUtils.isNotBlank(info.getReviewingVersion())) {
            throw new NacosApiException(NacosException.CONFLICT, ErrorCode.RESOURCE_CONFLICT,
                "There is already a reviewing version: " + info.getReviewingVersion()
                    + ", cannot " + action);
        }
    }
    
    private static void fillPrecheckVersion(SkillUploadPrecheckResult result,
        SkillUploadVersionCandidate uploadVersion, String targetVersion) {
        result.setParsedVersion(uploadVersion.resolveDisplayVersion(targetVersion));
        result.setTargetVersion(targetVersion);
    }
    
    private static String resolveVersionPrecheckCode(SkillUploadPrecheckResult result) {
        return StringUtils.equals(result.getParsedVersion(), result.getTargetVersion())
            ? SkillUploadPrecheckResult.PRECHECK_CODE_READY
            : SkillUploadPrecheckResult.PRECHECK_CODE_VERSION_ADJUSTED;
    }
}
