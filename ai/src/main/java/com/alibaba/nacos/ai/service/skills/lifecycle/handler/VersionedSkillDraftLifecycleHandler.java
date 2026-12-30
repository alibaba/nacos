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
import com.alibaba.nacos.ai.service.resource.AiResourceCasContext;
import com.alibaba.nacos.ai.service.resource.AiResourceManager;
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
import com.alibaba.nacos.ai.utils.SkillContentDigestUtils;
import com.alibaba.nacos.api.ai.model.pipeline.PipelineExecutionResult;
import com.alibaba.nacos.api.ai.model.pipeline.PipelineExecutionStatus;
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
            List<String> files = support.writeSkillToStorage(namespaceId, baseSkill, newVersion,
                provider);
            
            String currentUser = VisibilityHelper.resolveCurrentIdentity();
            String versionDesc = StringUtils.isNotBlank(commitMsg) ? commitMsg : "";
            support.resourceManager().insertVersionRow(namespaceId, name, RESOURCE_TYPE_SKILL,
                StringUtils.isBlank(currentUser) ? DEFAULT_AUTHOR : currentUser,
                AiResourceConstants.VERSION_STATUS_DRAFT, newVersion, versionDesc,
                support.buildStorageJson(namespaceId, baseSkill, newVersion, files,
                    SkillContentDigestUtils.computeContentMd5(baseSkill), provider));
            support.resourceManager()
                .markEditingVersionCas(namespaceId, meta, info, newVersion, "create draft");
            support.refreshFrontMatter(namespaceId, name, newVersion);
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
        AiResource meta = context.getMeta();
        ResourceVersionInfo info = context.getVersionInfo();
        if (info == null && meta != null) {
            info = AiResourceManager.requireVersionInfo(meta);
        }
        AiResourceCasContext casContext = AiResourceCasContext.fromObservedDraft(meta, info);
        support.resourceManager().doDeleteDraft(namespaceId, name, RESOURCE_TYPE_SKILL, casContext,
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
            .prepareSubmitVersion(namespaceId, name, RESOURCE_TYPE_SKILL, target);
        if (AiResourceManager.isReviewingVersion(versionRow)) {
            support.refreshFrontMatter(namespaceId, name, null);
            return target;
        }
        
        support.resourceManager()
            .moveToReviewing(namespaceId, name, RESOURCE_TYPE_SKILL, target, meta, info);
        support.refreshFrontMatter(namespaceId, name, null);
        
        Skill skill = support.loadSkillFromStorage(namespaceId, name, target,
            versionRow.getStorage(), false);
        SkillPipelineContext pipelineCtx = new SkillPipelineContext();
        pipelineCtx.setNamespaceId(namespaceId);
        pipelineCtx.setResourceName(name);
        pipelineCtx.setVersion(target);
        pipelineCtx.setFiles(support.buildPipelineFiles(skill));
        
        support.governanceExtension().beforePipelineAvailabilityCheck(namespaceId);
        if (!support.publishPipelineExecutor().isPipelineAvailable(pipelineCtx.getResourceType())) {
            if (StringUtils.isNotBlank(versionRow.getPublishPipelineInfo())) {
                support.resourceManager()
                    .clearPipelineInfo(namespaceId, name, RESOURCE_TYPE_SKILL, target);
            }
            publish(new SkillPublishContext(namespaceId, name, target, false, null, meta, info),
                support);
            return target;
        }
        
        if (!support.resourceManager().runPipelineExecution(namespaceId, name, RESOURCE_TYPE_SKILL,
            target, pipelineCtx, support.publishPipelineExecutor(),
            r -> onSkillPipelineComplete(namespaceId, name, target, r, support))) {
            publish(new SkillPublishContext(namespaceId, name, target, false, null, meta, info),
                support);
        }
        return target;
    }
    
    @Override
    public void publish(SkillPublishContext context, SkillDraftSupport support)
        throws NacosException {
        String namespaceId = context.getNamespaceId();
        String name = context.getSkillName();
        String version = context.getVersion();
        support.governanceExtension().validateExternalVersion(version);
        AiResourceVersion published;
        if (context.isForce()) {
            published = support.resourceManager()
                .doForcePublish(namespaceId, name, RESOURCE_TYPE_SKILL, version, true);
        } else {
            published = support.resourceManager()
                .doPublish(namespaceId, name, RESOURCE_TYPE_SKILL, version, true);
        }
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
        support.resourceManager().doRedraft(context.getNamespaceId(), context.getSkillName(),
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
        List<String> files = support.writeSkillToStorage(namespaceId, skill, editing, provider);
        support.deleteRemovedSkillStorageFiles(namespaceId, name, editing,
            draftVersion.getStorage(), provider, files);
        String storageJson = support.buildStorageJson(namespaceId, skill, editing, files,
            SkillContentDigestUtils.computeContentMd5(skill), provider);
        if (StringUtils.isNotBlank(commitMsg)) {
            support.resourceManager().updateVersionStorageAndDesc(namespaceId, name,
                RESOURCE_TYPE_SKILL, editing, storageJson, commitMsg);
        } else {
            support.resourceManager().updateVersionStorage(namespaceId, name, RESOURCE_TYPE_SKILL,
                editing, storageJson);
        }
        support.refreshFrontMatter(namespaceId, name, editing);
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
            deleteDraftAndCreateUploadedSkill(namespaceId, skill, meta.getId(), editing,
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
    
    private String deleteDraftAndCreateUploadedSkill(String namespaceId, Skill skill,
        Long expectedResourceId, String expectedEditingVersion, String targetVersion,
        String commitMsg, SkillDraftSupport support)
        throws NacosException {
        String name = skill.getName();
        // A policy failure must leave the editing draft intact.
        String provider = resolveNewStorageProvider(namespaceId, name, targetVersion,
            AiResourceStorageOperation.CREATE_VERSION, support);
        AiResourceCasContext casContext =
            AiResourceCasContext.forEditingDraft(expectedResourceId, expectedEditingVersion);
        support.resourceManager().doDeleteDraft(namespaceId, name, RESOURCE_TYPE_SKILL, casContext,
            v -> support.deleteStoredSkillVersion(namespaceId, name, v.getVersion(),
                v.getStorage()));
        AiResource latestMeta = support.resourceManager()
            .findMeta(namespaceId, name, RESOURCE_TYPE_SKILL);
        if (latestMeta == null) {
            throw new NacosApiException(NacosException.NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND,
                "Skill not found after deleting draft: " + name);
        }
        persistVersionedDraft(namespaceId, skill, targetVersion, latestMeta, provider,
            commitMsg, support);
        return name;
    }
    
    private void createVersionedDraftWithSkill(String namespaceId, Skill skill, String version,
        AiResource existedMeta, boolean isNewSkill, String commitMsg, SkillDraftSupport support)
        throws NacosException {
        AiResourceStorageOperation operation = isNewSkill
            ? AiResourceStorageOperation.CREATE_RESOURCE
            : AiResourceStorageOperation.CREATE_VERSION;
        String provider = resolveNewStorageProvider(namespaceId, skill.getName(), version,
            operation, support);
        persistVersionedDraft(namespaceId, skill, version, existedMeta, provider, commitMsg,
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
        AiResource existedMeta, String provider, String commitMsg, SkillDraftSupport support)
        throws NacosException {
        String skillName = skill.getName();
        boolean isNewSkill = existedMeta == null;
        String currentUser = VisibilityHelper.resolveCurrentIdentity();
        
        support.normalizeFrontmatter(skill, skillName, version, isNewSkill);
        support.requireSameSkillName(skillName, skill.getName());
        
        List<String> files = support.writeSkillToStorage(namespaceId, skill, version, provider);
        
        String versionDesc = StringUtils.isNotBlank(commitMsg) ? commitMsg : "";
        support.resourceManager().insertVersionRow(namespaceId, skillName, RESOURCE_TYPE_SKILL,
            StringUtils.isBlank(currentUser) ? DEFAULT_AUTHOR : currentUser,
            AiResourceConstants.VERSION_STATUS_DRAFT, version, versionDesc,
            support.buildStorageJson(namespaceId, skill, version, files,
                SkillContentDigestUtils.computeContentMd5(skill), provider));
        
        support.resourceManager().initOrUpdateMetaForDraft(namespaceId, skillName,
            RESOURCE_TYPE_SKILL, isNewSkill ? skill.getDescription() : null, null, version,
            existedMeta, isNewSkill);
        support.refreshFrontMatter(namespaceId, skillName, version);
    }
    
    private void onSkillPipelineComplete(String namespaceId, String name, String version,
        PipelineExecutionResult result, SkillDraftSupport support) {
        support.resourceManager()
            .onPipelineComplete(namespaceId, name, RESOURCE_TYPE_SKILL, version, result);
        if (result == null || result.getStatus() != PipelineExecutionStatus.APPROVED) {
            return;
        }
        if (!EnvUtil.getProperty(AUTO_PUBLISH_AFTER_REVIEW_ENABLED_KEY, Boolean.class, false)) {
            return;
        }
        try {
            support.publishApprovedBySystem(namespaceId, name, version);
        } catch (Throwable ex) {
            LOGGER.error("Failed to auto publish approved skill {}@{}", name, version, ex);
        }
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
