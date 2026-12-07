/*
 * Copyright 1999-2025 Alibaba Group Holding Ltd.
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

import com.alibaba.nacos.ai.constant.AiResourceConstants;
import com.alibaba.nacos.ai.constant.Constants;
import com.alibaba.nacos.ai.event.SkillDownloadEvent;
import com.alibaba.nacos.ai.model.AiResource;
import com.alibaba.nacos.ai.model.AiResourceVersion;
import com.alibaba.nacos.api.ai.model.skills.BatchUploadItemResult;
import com.alibaba.nacos.api.ai.model.skills.BatchUploadResult;
import com.alibaba.nacos.ai.model.skills.SkillIndexManifest;
import com.alibaba.nacos.ai.pipeline.PublishPipelineExecutor;
import com.alibaba.nacos.api.ai.model.pipeline.PipelineExecutionResult;
import com.alibaba.nacos.api.ai.model.pipeline.PipelineExecutionStatus;
import com.alibaba.nacos.ai.service.VisibilityHelper;
import com.alibaba.nacos.ai.service.search.AiResourceIndexMaintenanceService;
import com.alibaba.nacos.ai.service.repository.AiResourcePersistService;
import com.alibaba.nacos.ai.service.repository.AiResourceVersionPersistService;
import com.alibaba.nacos.ai.service.repository.QueryCondition;
import com.alibaba.nacos.ai.service.resource.AiResourceManager;
import com.alibaba.nacos.ai.service.resource.ResourceVersionInfo;
import com.alibaba.nacos.ai.service.trace.AiResourceTraceService;
import com.alibaba.nacos.ai.storage.AiResourceStorageUtils;
import com.alibaba.nacos.ai.storage.NacosConfigAiResourceStorage;
import com.alibaba.nacos.ai.utils.AiResourceVersionStorageJsonUtil;
import com.alibaba.nacos.ai.utils.ExecutorUtils;
import com.alibaba.nacos.ai.utils.SkillContentDigestUtils;
import com.alibaba.nacos.ai.utils.SkillRequestUtil;
import com.alibaba.nacos.ai.utils.SkillZipParser;
import com.alibaba.nacos.api.ai.model.skills.Skill;
import com.alibaba.nacos.api.ai.model.skills.SkillInfo;
import com.alibaba.nacos.api.ai.model.skills.SkillMeta;
import com.alibaba.nacos.api.ai.model.skills.SkillSummary;
import com.alibaba.nacos.api.ai.model.skills.SkillUploadPrecheckResult;
import com.alibaba.nacos.api.ai.model.skills.SkillResource;
import com.alibaba.nacos.api.ai.model.skills.SkillUtils;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.exception.api.NacosApiException;
import com.alibaba.nacos.api.model.Page;
import com.alibaba.nacos.api.model.v2.ErrorCode;
import com.alibaba.nacos.common.paramcheck.AbstractParamChecker;
import com.alibaba.nacos.common.paramcheck.ParamCheckResponse;
import com.alibaba.nacos.common.paramcheck.ParamCheckerManager;
import com.alibaba.nacos.common.paramcheck.ParamInfo;
import com.alibaba.nacos.common.utils.JacksonUtils;
import com.alibaba.nacos.common.utils.StringUtils;
import com.alibaba.nacos.common.utils.VersionUtils;
import com.alibaba.nacos.core.paramcheck.ServerParamCheckConfig;
import com.alibaba.nacos.common.notify.NotifyCenter;
import com.alibaba.nacos.plugin.ai.pipeline.model.ResourceFileContent;
import com.alibaba.nacos.plugin.ai.pipeline.model.SkillPipelineContext;
import com.alibaba.nacos.plugin.ai.storage.AiResourceStorageRouter;
import com.alibaba.nacos.plugin.ai.storage.model.StorageKey;
import com.alibaba.nacos.plugin.visibility.constant.VisibilityConstants;
import com.alibaba.nacos.sys.env.EnvUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.regex.Pattern;

import static com.alibaba.nacos.ai.constant.Constants.Skills;

/**
 * Skill operation service implementation.
 *
 * <p>Manages the full lifecycle of skills: upload, bootstrap, draft/review/publish workflow, querying, and deletion.
 * Each skill consists of a SKILL.md file (markdown body with YAML front-matter) and optional resource files.
 * All file content is persisted through {@link AiResourceStorageRouter}, with metadata tracked via
 * {@link AiResourcePersistService} (meta row) and {@link AiResourceVersionPersistService} (version rows).
 * A {@link SkillIndexManifest} stored in Nacos config serves as a lightweight index for client-side discovery.</p>
 *
 * <p>Version lifecycle: Draft -> (Submit) -> Reviewing -> Reviewed -> (Publish) -> Online.
 * Pipeline rejected also moves to Reviewed and requires an explicit redraft before editing.
 * When no pipeline is configured, submit publishes directly to Online.</p>
 *
 * @author nacos
 */
@org.springframework.stereotype.Service
public class SkillOperationServiceImpl implements SkillOperationService {
    
    private static final Logger LOGGER = LoggerFactory.getLogger(SkillOperationServiceImpl.class);
    
    /**
     * Default storage provider for skills when system config is not specified.
     */
    private static final String STORAGE_PROVIDER_NACOS_CONFIG = "nacos_config";
    
    /**
     * System config key for skill storage provider.
     *
     * <p>Similar to Nacos datasource type selection, this allows choosing
     * different storage providers via service-level configuration.</p>
     */
    private static final String AUTO_PUBLISH_AFTER_REVIEW_ENABLED_KEY =
        "nacos.ai.skill.auto-publish-after-review.enabled";
    
    private static final String RESOURCE_TYPE_SKILL = "skill";
    
    private static final String DEFAULT_AUTHOR = "-";
    
    private static final String SKILL_MD_RESOURCE_NAME = "SKILL.md";
    
    private static final String META_JSON_RESOURCE_NAME = "_meta.json";
    
    private static final String DEFAULT_INITIAL_UPLOAD_VERSION = "0.0.1";
    
    private static final String FRONT_MATTER = "frontMatter";
    
    private static final String FRONT_MATTER_VERSION = "frontMatterVersion";
    
    private static final String FRONT_MATTER_TRUNCATED = "frontMatterTruncated";
    
    private static final int FRONT_MATTER_CUSTOM_FIELD_MAX_COUNT = 64;
    
    private static final int FRONT_MATTER_CUSTOM_KEY_MAX_BYTES = 128;
    
    private static final int FRONT_MATTER_CUSTOM_VALUE_MAX_CHARACTERS = 1024;
    
    private static final int FRONT_MATTER_CUSTOM_SNAPSHOT_MAX_BYTES = 16 * 1024;
    
    private static final String FRONT_MATTER_TRUNCATION_SUFFIX = "...";
    
    private static final String SCOPE_SKILL = "skill";
    
    private static final Pattern SHORT_SEMVER_VERSION_PATTERN =
        Pattern.compile("\\d+(\\.\\d+){0,2}");
    
    private final AiResourceStorageRouter storageRouter;
    
    private final AiResourcePersistService aiResourcePersistService;
    
    private final AiResourceVersionPersistService aiResourceVersionPersistService;
    
    private final PublishPipelineExecutor publishPipelineExecutor;
    
    private final SkillIndexManifestService manifestService;
    
    private final AiResourceManager resourceManager;
    
    private AiResourceIndexMaintenanceService resourceIndexMaintenanceService =
        AiResourceIndexMaintenanceService.NOOP;
    
    public SkillOperationServiceImpl(AiResourcePersistService aiResourcePersistService,
        AiResourceVersionPersistService aiResourceVersionPersistService,
        PublishPipelineExecutor publishPipelineExecutor,
        SkillIndexManifestService manifestService,
        AiResourceManager resourceManager) {
        this.storageRouter = AiResourceStorageRouter.getInstance();
        this.aiResourcePersistService = aiResourcePersistService;
        this.aiResourceVersionPersistService = aiResourceVersionPersistService;
        this.publishPipelineExecutor = publishPipelineExecutor;
        this.manifestService = manifestService;
        this.resourceManager = resourceManager;
    }
    
    @Autowired(required = false)
    public void setAiResourceIndexMaintenanceService(
        AiResourceIndexMaintenanceService resourceIndexMaintenanceService) {
        if (resourceIndexMaintenanceService != null) {
            this.resourceIndexMaintenanceService = resourceIndexMaintenanceService;
        }
    }
    
    /**
     * Upload a skill from a ZIP archive.
     *
     * <p>Flow: parse ZIP -> validate name -> resolve version -> check existing meta.
     * If overwrite=true, replaces the current editing draft or creates a new one.
     * If overwrite=false, fails when a working version (editing/reviewing) already exists.</p>
     */
    @Override
    public String uploadSkillFromZip(SkillUploadRequest request) throws NacosException {
        Skill skill = SkillZipParser.parseSkillFromZip(request.getZipBytes(),
            request.getNamespaceId());
        if (skill == null || StringUtils.isBlank(skill.getName())) {
            throw new NacosApiException(NacosException.INVALID_PARAM, ErrorCode.PARAMETER_MISSING,
                "Skill name is required");
        }
        List<UploadVersionCandidate> uploadVersions = resolveUploadVersionCandidates(skill,
            request.getTargetVersion());
        return doUploadSingleSkill(request.getNamespaceId(), skill, uploadVersions,
            request.isOverwrite(), request.getUploadAction(), request.getCommitMsg(),
            request.isAutoPublishIfNew());
    }
    
    @Override
    public List<SkillUploadPrecheckResult> precheckUploadSkillFromZip(String namespaceId,
        byte[] zipBytes) throws NacosException {
        SkillZipParser.MultiSkillParseResult parseResult =
            SkillZipParser.parseMultipleSkillsFromZip(zipBytes, namespaceId);
        List<SkillUploadPrecheckResult> results = new ArrayList<>(
            parseResult.getFailures().size() + parseResult.getSkills().size());
        for (SkillZipParser.ParseFailure failure : parseResult.getFailures()) {
            results.add(buildPrecheckParseFailureResult(namespaceId, failure));
        }
        for (Skill skill : parseResult.getSkills()) {
            try {
                results.add(precheckUploadSkill(namespaceId, skill,
                    parseResult.getEntryPath(skill)));
            } catch (NacosException e) {
                SkillUploadPrecheckResult failed = new SkillUploadPrecheckResult();
                failed.setNamespaceId(namespaceId);
                failed.setEntryPath(parseResult.getEntryPath(skill));
                failed.setSkillName(skill.getName());
                failed.setReason(e.getErrMsg());
                failed.setPrecheckCode(
                    SkillUploadPrecheckResult.PRECHECK_CODE_INVALID_SKILL);
                results.add(failed);
            }
        }
        return results;
    }
    
    private SkillUploadPrecheckResult buildPrecheckParseFailureResult(String namespaceId,
        SkillZipParser.ParseFailure failure) {
        SkillUploadPrecheckResult result = new SkillUploadPrecheckResult();
        result.setNamespaceId(namespaceId);
        result.setEntryPath(failure.getEntryPath());
        result.setReason(failure.getReason());
        result.setPrecheckCode(failure.getType() == SkillZipParser.ParseFailureType.NOT_A_SKILL
            ? SkillUploadPrecheckResult.PRECHECK_CODE_NOT_A_SKILL
            : SkillUploadPrecheckResult.PRECHECK_CODE_INVALID_SKILL);
        return result;
    }
    
    /**
     * Precheck a single parsed skill from the uploaded ZIP.
     */
    private SkillUploadPrecheckResult precheckUploadSkill(String namespaceId, Skill skill,
        String entryPath) throws NacosException {
        String name = StringUtils.trim(skill.getName());
        if (StringUtils.isBlank(name)) {
            throw new NacosApiException(NacosException.INVALID_PARAM, ErrorCode.PARAMETER_MISSING,
                "Skill name is required");
        }
        validateSkillNameByParamChecker(name);
        List<UploadVersionCandidate> uploadVersions =
            resolveUploadVersionCandidates(skill, null);
        UploadVersionCandidate parsedVersion = resolvePrimaryUploadVersionCandidate(uploadVersions);
        
        SkillUploadPrecheckResult result = new SkillUploadPrecheckResult();
        result.setNamespaceId(namespaceId);
        result.setEntryPath(entryPath);
        result.setSkillName(name);
        result.setParsedVersion(parsedVersion.resolveDisplayVersion(null));
        
        AiResource meta = resourceManager.findMeta(namespaceId, name, RESOURCE_TYPE_SKILL);
        if (meta == null) {
            UploadVersionCandidate uploadVersion = resolveFirstAvailableUploadVersionCandidate(
                uploadVersions, Collections.emptyList(), null);
            String resolvedTargetVersion = resolveNewUploadVersion(uploadVersion);
            fillPrecheckVersion(result, parsedVersion, resolvedTargetVersion);
            result.setExists(false);
            result.setPrecheckCode(resolveVersionPrecheckCode(result));
            return result;
        }
        
        result.setExists(true);
        result.setOwner(meta.getOwner());
        try {
            checkWritableUploadResource(meta);
        } catch (NacosException e) {
            if (e.getErrCode() != NacosException.NO_RIGHT) {
                throw e;
            }
            result.setPrecheckCode(SkillUploadPrecheckResult.PRECHECK_CODE_NO_PERMISSION);
            return result;
        }
        
        ResourceVersionInfo info = AiResourceManager.requireVersionInfo(meta);
        result.setMaxPublishedVersion(resourceManager.resolveMaxPublishedVersion(
            namespaceId, name, RESOURCE_TYPE_SKILL));
        String editing = info.getEditingVersion();
        String reviewing = info.getReviewingVersion();
        List<String> existingVersions = resourceManager.listExistingVersions(
            namespaceId, name, RESOURCE_TYPE_SKILL);
        UploadVersionCandidate uploadVersion = resolveFirstAvailableUploadVersionCandidate(
            uploadVersions, existingVersions, editing);
        String resolvedTargetVersion = resolvePrecheckTargetVersion(uploadVersion, existingVersions,
            editing);
        fillPrecheckVersion(result, parsedVersion, resolvedTargetVersion);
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
    
    /**
     * Batch upload multiple skills from a single zip archive using best-effort strategy.
     */
    @Override
    public BatchUploadResult batchUploadSkillsFromZip(String namespaceId, byte[] zipBytes,
        boolean overwrite)
        throws NacosException {
        SkillZipParser.MultiSkillParseResult parseResult =
            SkillZipParser.parseMultipleSkillsFromZip(zipBytes, namespaceId);
        BatchUploadResult result = new BatchUploadResult();
        
        // Record parse failures from invalid skill folders
        for (SkillZipParser.ParseFailure failure : parseResult.getFailures()) {
            result.addResult(BatchUploadItemResult.failure(failure.getFolder(),
                failure.getType() == SkillZipParser.ParseFailureType.NOT_A_SKILL
                    ? SkillUploadPrecheckResult.PRECHECK_CODE_NOT_A_SKILL
                    : SkillUploadPrecheckResult.PRECHECK_CODE_INVALID_SKILL,
                failure.getReason()));
        }
        
        for (Skill skill : parseResult.getSkills()) {
            String skillName = skill.getName();
            try {
                if (StringUtils.isBlank(skillName)) {
                    result.addResult(BatchUploadItemResult.failure("unknown",
                        SkillUploadPrecheckResult.PRECHECK_CODE_INVALID_SKILL,
                        "Skill name is required in YAML front matter"));
                    continue;
                }
                List<UploadVersionCandidate> uploadVersions =
                    resolveUploadVersionCandidates(skill, null);
                doUploadSingleSkill(namespaceId, skill, uploadVersions, overwrite, null, null,
                    false);
                result.addResult(BatchUploadItemResult.success(skillName));
            } catch (Exception e) {
                LOGGER.warn("Batch upload failed for skill [{}]: {}", skillName, e.getMessage());
                String owner = null;
                if (e instanceof NacosException
                    && ((NacosException) e).getErrCode() == NacosException.NO_RIGHT
                    && StringUtils.isNotBlank(skillName)) {
                    AiResource meta = resourceManager.findMeta(namespaceId, skillName,
                        RESOURCE_TYPE_SKILL);
                    if (meta != null) {
                        owner = meta.getOwner();
                    }
                }
                result.addResult(BatchUploadItemResult.failure(
                    skillName != null ? skillName : "unknown",
                    resolveBatchUploadErrorCode(e), resolveBatchUploadErrorMessage(e), owner));
            }
        }
        return result;
    }
    
    private static String resolveBatchUploadErrorCode(Exception exception) {
        if (exception instanceof NacosException
            && ((NacosException) exception).getErrCode() == NacosException.NO_RIGHT) {
            return SkillUploadPrecheckResult.PRECHECK_CODE_NO_PERMISSION;
        }
        return BatchUploadItemResult.ERROR_CODE_UPLOAD_FAILED;
    }
    
    private static String resolveBatchUploadErrorMessage(Exception exception) {
        if (exception instanceof NacosException) {
            return ((NacosException) exception).getErrMsg();
        }
        return exception.getMessage();
    }
    
    /**
     * Core logic for uploading a single skill: validate, check meta, create/overwrite draft, log.
     */
    private String doUploadSingleSkill(String namespaceId, Skill skill,
        List<UploadVersionCandidate> uploadVersions,
        boolean overwrite, String uploadAction, String commitMsg, boolean autoPublishIfNew)
        throws NacosException {
        String name = skill.getName();
        validateSkillNameByParamChecker(name);
        
        AiResource meta = resourceManager.findMeta(namespaceId, name, RESOURCE_TYPE_SKILL);
        if (meta != null) {
            checkWritableUploadResource(meta);
        }
        String targetVersion = resolveUploadTargetVersion(namespaceId, name, meta, uploadVersions);
        String result;
        if (StringUtils.isBlank(uploadAction)) {
            if (overwrite) {
                result = overwriteUploadedSkill(namespaceId, skill, targetVersion, meta, false,
                    commitMsg);
            } else {
                result = createUploadedSkillDraft(namespaceId, skill, targetVersion, meta,
                    commitMsg);
            }
        } else if (SkillUploadPrecheckResult.ACTION_CREATE_DRAFT.equals(uploadAction)) {
            result = createUploadedSkillDraft(namespaceId, skill, targetVersion, meta, commitMsg);
        } else if (SkillUploadPrecheckResult.ACTION_OVERWRITE_DRAFT.equals(uploadAction)) {
            result = overwriteUploadedSkill(namespaceId, skill, targetVersion, meta, true,
                commitMsg);
        } else if (SkillUploadPrecheckResult.ACTION_DELETE_DRAFT_AND_CREATE.equals(uploadAction)) {
            result = overwriteUploadedSkill(namespaceId, skill, targetVersion, meta, true,
                commitMsg);
        } else {
            throw new NacosApiException(NacosException.INVALID_PARAM,
                ErrorCode.PARAMETER_VALIDATE_ERROR, "Unsupported uploadAction: " + uploadAction);
        }
        if (meta == null && autoPublishIfNew) {
            forcePublish(namespaceId, name, targetVersion, true);
        }
        return result;
    }
    
    private void checkWritableUploadResource(AiResource meta) throws NacosException {
        try {
            VisibilityHelper.checkWritableResource(meta);
        } catch (NacosException e) {
            if (e.getErrCode() != NacosException.NO_RIGHT || StringUtils.isBlank(meta.getOwner())) {
                throw e;
            }
            throw new NacosApiException(NacosException.NO_RIGHT, ErrorCode.ACCESS_DENIED,
                e.getErrMsg() + ", owner: " + meta.getOwner());
        }
    }
    
    /**
     * Bootstrap a built-in skill from a ZIP archive (delegates to the overload with null source).
     */
    @Override
    public void bootstrapSkillFromZip(String namespaceId, byte[] zipBytes) throws NacosException {
        bootstrapSkillFromZip(namespaceId, zipBytes, null);
    }
    
    /**
     * Bootstrap a built-in skill from a ZIP archive. Skips if the skill already exists.
     *
     * <p>Unlike upload, this directly writes storage and creates a published meta + version
     * in one step (no draft/review workflow), and also initializes the index manifest.</p>
     */
    @Override
    public void bootstrapSkillFromZip(String namespaceId, byte[] zipBytes, String from)
        throws NacosException {
        // Step 1: Parse ZIP and validate
        Skill skill = SkillZipParser.parseSkillFromZip(zipBytes, namespaceId);
        if (skill == null || StringUtils.isBlank(skill.getName())) {
            throw new NacosApiException(NacosException.INVALID_PARAM, ErrorCode.PARAMETER_MISSING,
                "Skill name is required");
        }
        validateSkillNameByParamChecker(skill.getName());
        String skillName = skill.getName();
        // Step 2: Skip if already exists, don't overwrite user-customized content
        if (resourceManager.findMeta(namespaceId, skillName, RESOURCE_TYPE_SKILL) != null) {
            LOGGER.info("Skip built-in skill bootstrap because skill already exists: {}",
                skillName);
            return;
        }
        
        // Step 3: Write to storage (unlike upload, bootstrap skips draft workflow and writes directly)
        String version = resolveFinalUploadVersion(namespaceId, skillName,
            resolveUploadVersion(skill.getSkillMd(), null, null));
        // Normalize frontmatter before writing (bootstrap = first create)
        SkillRequestUtil.normalizeSkillFrontmatter(skill, skillName, version, true);
        String provider = resolveSkillStorageProvider();
        List<String> files = writeSkillToStorage(namespaceId, skill, version, provider);
        
        // Step 4: Insert meta + version rows with status directly set to online (published)
        String storageJson = buildStorageJson(namespaceId, skillName, version, files,
            SkillContentDigestUtils.computeContentMd5(skill), provider, skill.getSkillMd());
        resourceManager.insertBootstrapMeta(namespaceId, skillName, RESOURCE_TYPE_SKILL,
            skill.getDescription(), null, DEFAULT_AUTHOR, from, version, storageJson);
        
        // Step 5: Initialize index manifest for client discovery
        SkillIndexManifest manifest = new SkillIndexManifest();
        Map<String, String> manifestLabels = new HashMap<>(4);
        manifestLabels.put(AiResourceConstants.LABEL_LATEST, version);
        manifest.setLabels(manifestLabels);
        Map<String, List<String>> versions = new HashMap<>(4);
        versions.put(version, files);
        manifest.setVersions(versions);
        manifestService.write(namespaceId, skillName, manifest);
        refreshFrontMatter(namespaceId, skillName, version);
        scheduleSkillIndexMaintenance(namespaceId, skillName);
    }
    
    private String createUploadedSkillDraft(String namespaceId, Skill skill, String uploadVersion,
        AiResource meta, String commitMsg) throws NacosException {
        String name = skill.getName();
        if (meta == null) {
            createDraftWithSkill(namespaceId, skill, uploadVersion, null, true, commitMsg);
            AiResourceTraceService.logSuccess(RESOURCE_TYPE_SKILL, name, uploadVersion,
                AiResourceTraceService.OP_UPLOAD,
                VisibilityHelper.resolveCurrentIdentity(), VisibilityHelper.resolveClientIp());
            return name;
        }
        
        checkWritableUploadResource(meta);
        ResourceVersionInfo info = AiResourceManager.requireVersionInfo(meta);
        AiResourceManager.ensureNoWorkingVersion(info, "upload");
        
        String newVersion = resolveFinalUploadVersion(namespaceId, name, uploadVersion);
        createDraftWithSkill(namespaceId, skill, newVersion, meta, false, commitMsg);
        AiResourceTraceService.logSuccess(RESOURCE_TYPE_SKILL, name, newVersion,
            AiResourceTraceService.OP_UPLOAD,
            VisibilityHelper.resolveCurrentIdentity(), VisibilityHelper.resolveClientIp());
        return name;
    }
    
    /**
     * Handle overwrite upload. If an editing draft exists, keep its version for lower or equal
     * upload versions, or replace it with the uploaded version when that version can legally become
     * the new draft version.
     */
    private String overwriteUploadedSkill(String namespaceId, Skill skill, String uploadVersion,
        AiResource meta, boolean requireEditingDraft, String commitMsg)
        throws NacosException {
        String name = skill.getName();
        // No meta record = brand-new skill, create directly
        if (meta == null) {
            if (requireEditingDraft) {
                throw new NacosApiException(NacosException.CONFLICT, ErrorCode.RESOURCE_CONFLICT,
                    "No editing draft to overwrite: " + name);
            }
            createDraftWithSkill(namespaceId, skill, uploadVersion, null, true, commitMsg);
            return name;
        }
        
        checkWritableUploadResource(meta);
        ResourceVersionInfo info = AiResourceManager.requireVersionInfo(meta);
        ensureNoReviewingVersion(info, "overwrite upload");
        String editing = info.getEditingVersion();
        if (StringUtils.isNotBlank(editing)) {
            String targetVersion = resolveOverwriteDraftVersion(namespaceId, name, uploadVersion,
                editing);
            if (editing.equals(targetVersion)) {
                overwriteEditingDraft(namespaceId, skill, meta, editing, commitMsg);
                return name;
            }
            deleteDraftAndCreateUploadedSkill(namespaceId, skill, targetVersion, meta, commitMsg);
            return name;
        }
        
        if (requireEditingDraft) {
            throw new NacosApiException(NacosException.CONFLICT, ErrorCode.RESOURCE_CONFLICT,
                "No editing draft to overwrite: " + name);
        }
        
        // No editing draft: assign new version number and create new draft
        String newVersion = resolveFinalUploadVersion(namespaceId, name, uploadVersion);
        createDraftWithSkill(namespaceId, skill, newVersion, meta, false, commitMsg);
        return name;
    }
    
    private String deleteDraftAndCreateUploadedSkill(String namespaceId, Skill skill,
        String targetVersion, AiResource meta, String commitMsg) throws NacosException {
        String name = skill.getName();
        if (meta == null) {
            throw new NacosApiException(NacosException.CONFLICT, ErrorCode.RESOURCE_CONFLICT,
                "No editing draft to delete: " + name);
        }
        checkWritableUploadResource(meta);
        ResourceVersionInfo info = AiResourceManager.requireVersionInfo(meta);
        ensureNoReviewingVersion(info, "replace upload draft");
        if (StringUtils.isBlank(info.getEditingVersion())) {
            throw new NacosApiException(NacosException.CONFLICT, ErrorCode.RESOURCE_CONFLICT,
                "No editing draft to delete: " + name);
        }
        resourceManager.doDeleteDraft(namespaceId, name, RESOURCE_TYPE_SKILL,
            v -> deleteSkillStorageForVersion(namespaceId, name, v.getVersion(), v.getStorage()));
        AiResource latestMeta = resourceManager.findMeta(namespaceId, name, RESOURCE_TYPE_SKILL);
        if (latestMeta == null) {
            throw new NacosApiException(NacosException.NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND,
                "Skill not found after deleting draft: " + name);
        }
        createDraftWithSkill(namespaceId, skill, targetVersion, latestMeta, false, commitMsg);
        return name;
    }
    
    private static void ensureNoReviewingVersion(ResourceVersionInfo info, String action)
        throws NacosApiException {
        if (info != null && StringUtils.isNotBlank(info.getReviewingVersion())) {
            throw new NacosApiException(NacosException.CONFLICT, ErrorCode.RESOURCE_CONFLICT,
                "There is already a reviewing version: " + info.getReviewingVersion()
                    + ", cannot " + action);
        }
    }
    
    /**
     * Resolve the upload version for strict call sites.
     * Priority: SKILL.md YAML front-matter (version / metadata.version) -> meta.json in ZIP -> user-specified targetVersion -> default "0.0.1".
     * Strict callers still reject non-{@code x.y.z}/{@code vN} versions before storage.
     */
    private String resolveUploadVersion(String skillMd, byte[] zipBytes, String targetVersion)
        throws NacosApiException {
        return resolveStrictUploadVersionCandidate(skillMd, zipBytes, targetVersion).getVersion();
    }
    
    private UploadVersionCandidate resolveStrictUploadVersionCandidate(String skillMd,
        byte[] zipBytes,
        String targetVersion) throws NacosApiException {
        String versionFromSkillMd = resolveVersionFromSkillMd(skillMd);
        if (StringUtils.isNotBlank(versionFromSkillMd)) {
            return new UploadVersionCandidate(
                validateUploadVersionFormat(versionFromSkillMd, "SKILL.md frontmatter"),
                "SKILL.md frontmatter");
        }
        String versionFromMetaJson = SkillZipParser.resolveVersionFromZip(zipBytes);
        if (StringUtils.isNotBlank(versionFromMetaJson)) {
            return new UploadVersionCandidate(
                validateUploadVersionFormat(versionFromMetaJson, "_meta.json"),
                "_meta.json");
        }
        if (StringUtils.isNotBlank(targetVersion)) {
            return new UploadVersionCandidate(
                validateUploadVersionFormat(targetVersion.trim(), "targetVersion parameter"),
                "targetVersion parameter");
        }
        return new UploadVersionCandidate(DEFAULT_INITIAL_UPLOAD_VERSION, "default");
    }
    
    private List<UploadVersionCandidate> resolveUploadVersionCandidates(Skill skill,
        String targetVersion) {
        List<UploadVersionCandidate> candidates = new ArrayList<>(4);
        Map<String, String> yaml =
            SkillZipParser.parseYamlFrontMatterFromMarkdown(skill.getSkillMd());
        if (yaml != null) {
            addUploadVersionCandidate(candidates, yaml.get("version"), "SKILL.md version");
            addUploadVersionCandidate(candidates, yaml.get("metadata.version"),
                "SKILL.md metadata.version");
        }
        addUploadVersionCandidate(candidates, resolveVersionFromSkillMetaJson(skill),
            "_meta.json");
        addUploadVersionCandidate(candidates, targetVersion, "targetVersion parameter");
        return candidates;
    }
    
    private static void addUploadVersionCandidate(List<UploadVersionCandidate> candidates,
        String version, String source) {
        if (StringUtils.isNotBlank(version)) {
            candidates.add(buildLenientUploadVersionCandidate(version, source));
        }
    }
    
    private static UploadVersionCandidate resolvePrimaryUploadVersionCandidate(
        List<UploadVersionCandidate> candidates) {
        return candidates.isEmpty() ? UploadVersionCandidate.empty() : candidates.get(0);
    }
    
    private static UploadVersionCandidate resolveFirstAvailableUploadVersionCandidate(
        List<UploadVersionCandidate> candidates, List<String> existingVersions,
        String editingVersion) {
        for (UploadVersionCandidate candidate : candidates) {
            if (!candidate.hasValidVersion()) {
                continue;
            }
            String version = candidate.getVersion();
            if (StringUtils.equals(version, editingVersion)) {
                return candidate;
            }
            if (existingVersions.contains(version)) {
                continue;
            }
            if (StringUtils.isNotBlank(editingVersion)
                && !VersionUtils.isGreaterVersion(version, editingVersion)) {
                continue;
            }
            return candidate;
        }
        return UploadVersionCandidate.empty();
    }
    
    private String resolveVersionFromSkillMetaJson(Skill skill) {
        if (skill.getResource() == null) {
            return null;
        }
        String resourceId = SkillUtils.generateResourceId("", META_JSON_RESOURCE_NAME);
        SkillResource metaResource = skill.getResource().get(resourceId);
        if (metaResource == null || StringUtils.isBlank(metaResource.getContent())) {
            return null;
        }
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> meta = JacksonUtils.toObj(metaResource.getContent(), Map.class);
            Object version = meta == null ? null : meta.get("version");
            return version == null ? null : StringUtils.trim(String.valueOf(version));
        } catch (Exception e) {
            LOGGER.warn("Failed to resolve version from skill _meta.json: {}", e.getMessage());
            return null;
        }
    }
    
    private static String validateUploadVersionFormat(String version, String source)
        throws NacosApiException {
        if (!VersionUtils.isSupportedVersionFormat(version)) {
            throw new NacosApiException(NacosException.INVALID_PARAM,
                ErrorCode.PARAMETER_VALIDATE_ERROR,
                "Invalid version from " + source + ": '" + version
                    + "', expected x.y.z or vN");
        }
        return version;
    }
    
    private static UploadVersionCandidate buildLenientUploadVersionCandidate(String version,
        String source) {
        String candidate = StringUtils.trim(version);
        if (VersionUtils.isSupportedVersionFormat(candidate)) {
            return new UploadVersionCandidate(candidate, source);
        }
        String normalizedVersion = normalizeShortSemverVersion(candidate);
        if (normalizedVersion != null) {
            return UploadVersionCandidate.normalized(normalizedVersion, source, candidate);
        }
        return UploadVersionCandidate.invalid(candidate, source);
    }
    
    private static String normalizeShortSemverVersion(String version) {
        if (StringUtils.isBlank(version) || !SHORT_SEMVER_VERSION_PATTERN.matcher(version)
            .matches()) {
            return null;
        }
        String[] parts = version.split("\\.");
        if (parts.length == 1) {
            return parts[0] + ".0.0";
        }
        if (parts.length == 2) {
            return parts[0] + "." + parts[1] + ".0";
        }
        return version;
    }
    
    /**
     * Extract version string from SKILL.md YAML front-matter ("version" or "metadata.version" key).
     */
    private static String resolveVersionFromSkillMd(String skillMd) {
        if (StringUtils.isBlank(skillMd)) {
            return null;
        }
        Map<String, String> yaml = SkillZipParser.parseYamlFrontMatterFromMarkdown(skillMd);
        if (yaml == null || yaml.isEmpty()) {
            return null;
        }
        String version = yaml.get("version");
        if (StringUtils.isBlank(version)) {
            version = yaml.get("metadata.version");
        }
        return StringUtils.isBlank(version) ? null : version.trim();
    }
    
    /**
     * Ensure the candidate version doesn't collide with existing versions.
     * If collision occurs, bump to next patch version based on the max existing semver.
     */
    private String resolveFinalUploadVersion(String namespaceId, String skillName,
        String candidateVersion) throws NacosException {
        List<String> existingVersions =
            resourceManager.listExistingVersions(namespaceId, skillName, RESOURCE_TYPE_SKILL);
        return resolveFinalUploadVersion(existingVersions, candidateVersion);
    }
    
    private String resolveFinalUploadVersion(List<String> existingVersions,
        String candidateVersion) {
        if (existingVersions.isEmpty()) {
            return candidateVersion;
        }
        String maxSemver = VersionUtils.maxSemver(existingVersions);
        boolean candidateExists = existingVersions.contains(candidateVersion);
        // Candidate version already taken -> bump patch based on current max semver
        if (candidateExists) {
            return VersionUtils.nextSemverPatch(maxSemver == null ? candidateVersion : maxSemver);
        }
        // Candidate version equals max semver (edge case not in list) -> bump patch as well
        if (maxSemver != null
            && VersionUtils.compareSemverVersion(candidateVersion, maxSemver) == 0) {
            return VersionUtils.nextSemverPatch(maxSemver);
        }
        return candidateVersion;
    }
    
    private String resolveUploadTargetVersion(String namespaceId, String skillName, AiResource meta,
        List<UploadVersionCandidate> uploadVersions) throws NacosException {
        if (meta == null) {
            UploadVersionCandidate uploadVersion = resolveFirstAvailableUploadVersionCandidate(
                uploadVersions, Collections.emptyList(), null);
            return resolveNewUploadVersion(uploadVersion);
        }
        ResourceVersionInfo info = AiResourceManager.requireVersionInfo(meta);
        String editing = info.getEditingVersion();
        List<String> existingVersions =
            resourceManager.listExistingVersions(namespaceId, skillName, RESOURCE_TYPE_SKILL);
        UploadVersionCandidate uploadVersion = resolveFirstAvailableUploadVersionCandidate(
            uploadVersions, existingVersions, editing);
        if (uploadVersion.hasValidVersion()) {
            return uploadVersion.getVersion();
        }
        if (StringUtils.isNotBlank(editing)) {
            return editing;
        }
        return resolveNextDraftVersion(existingVersions);
    }
    
    private String resolveNewUploadVersion(UploadVersionCandidate uploadVersion) {
        return uploadVersion.hasValidVersion() ? uploadVersion.getVersion()
            : DEFAULT_INITIAL_UPLOAD_VERSION;
    }
    
    private String resolvePrecheckTargetVersion(UploadVersionCandidate uploadVersion,
        List<String> existingVersions, String editingVersion) {
        if (StringUtils.isNotBlank(editingVersion)) {
            return uploadVersion.hasValidVersion()
                ? resolveOverwriteDraftVersion(existingVersions, uploadVersion.getVersion(),
                    editingVersion)
                : editingVersion;
        }
        return uploadVersion.hasValidVersion()
            ? resolveFinalUploadVersion(existingVersions, uploadVersion.getVersion())
            : resolveNextDraftVersion(existingVersions);
    }
    
    private void fillPrecheckVersion(SkillUploadPrecheckResult result,
        UploadVersionCandidate uploadVersion, String targetVersion) {
        result.setParsedVersion(uploadVersion.resolveDisplayVersion(targetVersion));
        result.setTargetVersion(targetVersion);
    }
    
    private String resolveVersionPrecheckCode(SkillUploadPrecheckResult result) {
        return StringUtils.equals(result.getParsedVersion(), result.getTargetVersion())
            ? SkillUploadPrecheckResult.PRECHECK_CODE_READY
            : SkillUploadPrecheckResult.PRECHECK_CODE_VERSION_ADJUSTED;
    }
    
    private String resolveUploadVersionAfterDeletingDraft(List<String> existingVersions,
        String candidateVersion, String editingVersion) {
        List<String> versionsAfterDeletingDraft = new ArrayList<>(existingVersions.size());
        for (String version : existingVersions) {
            if (!editingVersion.equals(version)) {
                versionsAfterDeletingDraft.add(version);
            }
        }
        return resolveFinalUploadVersion(versionsAfterDeletingDraft, candidateVersion);
    }
    
    private String resolveOverwriteDraftVersion(String namespaceId, String skillName,
        String candidateVersion, String editingVersion) throws NacosException {
        List<String> existingVersions =
            resourceManager.listExistingVersions(namespaceId, skillName, RESOURCE_TYPE_SKILL);
        return resolveOverwriteDraftVersion(existingVersions, candidateVersion, editingVersion);
    }
    
    private String resolveOverwriteDraftVersion(List<String> existingVersions,
        String candidateVersion, String editingVersion) {
        if (!VersionUtils.isGreaterVersion(candidateVersion, editingVersion)) {
            return editingVersion;
        }
        return resolveUploadVersionAfterDeletingDraft(existingVersions, candidateVersion,
            editingVersion);
    }
    
    /**
     * Resolve the next draft version number. Tries semver patch bump first, falls back to legacy vN format.
     */
    private String resolveNextDraftVersion(String namespaceId, String skillName)
        throws NacosException {
        List<String> existingVersions =
            resourceManager.listExistingVersions(namespaceId, skillName, RESOURCE_TYPE_SKILL);
        return resolveNextDraftVersion(existingVersions);
    }
    
    private String resolveNextDraftVersion(List<String> existingVersions) {
        String maxSemver = VersionUtils.maxSemver(existingVersions);
        if (StringUtils.isNotBlank(maxSemver)) {
            return VersionUtils.nextSemverPatch(maxSemver);
        }
        int maxLegacy = VersionUtils.maxVNumber(existingVersions);
        if (maxLegacy > 0) {
            return "v" + (maxLegacy + 1);
        }
        return DEFAULT_INITIAL_UPLOAD_VERSION;
    }
    
    /**
     * Resolve a user-specified target version for draft creation.
     * Validates format, checks for conflicts with existing versions, and ensures it's greater than the base version.
     * Falls back to {@link #resolveNextDraftVersion} if targetVersion is blank.
     */
    private String resolveSpecifiedDraftVersion(String namespaceId, String skillName,
        String targetVersion,
        String basedOnVersion, String baseVersion) throws NacosException {
        if (StringUtils.isBlank(targetVersion)) {
            return resolveNextDraftVersion(namespaceId, skillName);
        }
        String candidate = targetVersion.trim();
        if (!VersionUtils.isSupportedVersionFormat(candidate)) {
            throw new NacosApiException(NacosException.INVALID_PARAM,
                ErrorCode.PARAMETER_VALIDATE_ERROR,
                "Invalid targetVersion format: " + candidate + ", expected x.y.z or vN");
        }
        List<String> existingVersions =
            resourceManager.listExistingVersions(namespaceId, skillName, RESOURCE_TYPE_SKILL);
        if (existingVersions.contains(candidate)) {
            throw new NacosApiException(NacosException.CONFLICT, ErrorCode.RESOURCE_CONFLICT,
                "targetVersion already exists: " + candidate);
        }
        if (StringUtils.isNotBlank(basedOnVersion) && StringUtils.isNotBlank(baseVersion)) {
            boolean isGreater = VersionUtils.isGreaterVersion(candidate, baseVersion);
            if (!isGreater) {
                throw new NacosApiException(NacosException.INVALID_PARAM,
                    ErrorCode.PARAMETER_VALIDATE_ERROR,
                    "targetVersion must be greater than basedOnVersion, basedOnVersion="
                        + baseVersion
                        + ", targetVersion=" + candidate);
            }
        }
        return candidate;
    }
    
    /**
     * Overwrite an existing editing draft's storage content and update meta description.
     */
    private void overwriteEditingDraft(String namespaceId, Skill skill, AiResource meta,
        String editing, String commitMsg)
        throws NacosException {
        AiResourceVersion draftVersion = resourceManager.requireDraftVersion(namespaceId,
            skill.getName(), RESOURCE_TYPE_SKILL, editing);
        // Normalize frontmatter before writing (overwrite = existing skill, not first create)
        SkillRequestUtil.normalizeSkillFrontmatter(skill, skill.getName(), editing, false);
        String provider = parseStorageProvider(draftVersion.getStorage());
        List<String> files = writeSkillToStorage(namespaceId, skill, editing, provider);
        deleteRemovedSkillStorageFiles(namespaceId, skill.getName(), editing,
            draftVersion.getStorage(), provider, files);
        String storageJson = buildStorageJson(namespaceId, skill.getName(), editing, files,
            SkillContentDigestUtils.computeContentMd5(skill), provider, skill.getSkillMd());
        if (StringUtils.isNotBlank(commitMsg)) {
            resourceManager.updateVersionStorageAndDesc(namespaceId, skill.getName(),
                RESOURCE_TYPE_SKILL, editing, storageJson, commitMsg);
        } else {
            resourceManager.updateVersionStorage(namespaceId, skill.getName(),
                RESOURCE_TYPE_SKILL, editing, storageJson);
        }
        refreshFrontMatter(namespaceId, skill.getName(), editing);
    }
    
    /**
     * Get skill detail metadata including all version summaries, labels, and online count.
     */
    @Override
    public SkillMeta getSkillDetail(String namespaceId, String skillName) throws NacosException {
        // Step 1: Find meta and verify read permission
        AiResource meta = resourceManager.findMeta(namespaceId, skillName, RESOURCE_TYPE_SKILL);
        if (meta == null) {
            throw new NacosApiException(NacosException.NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND,
                "Skill not found: " + skillName);
        }
        resourceManager.ensureReadableOrNotFound(meta, "Skill not found: " + skillName);
        ResourceVersionInfo versionInfo = AiResourceManager.requireVersionInfo(meta);
        
        // Step 2: Load all version rows and assemble version summary list
        Page<AiResourceVersion> versionPage = resourceManager.listVersions(namespaceId, skillName,
            RESOURCE_TYPE_SKILL, null, 1, 200);
        List<SkillMeta.SkillVersionSummary> versionSummaries = new ArrayList<>();
        if (versionPage != null && versionPage.getPageItems() != null) {
            for (AiResourceVersion v : versionPage.getPageItems()) {
                if (v == null) {
                    continue;
                }
                SkillMeta.SkillVersionSummary summary = new SkillMeta.SkillVersionSummary();
                summary.setVersion(v.getVersion());
                summary.setStatus(v.getStatus());
                summary.setAuthor(v.getAuthor());
                summary.setCommitMsg(v.getDesc());
                summary.setCreateTime(v.getGmtCreate() == null ? null : v.getGmtCreate().getTime());
                summary.setUpdateTime(
                    v.getGmtModified() == null ? null : v.getGmtModified().getTime());
                summary.setPublishPipelineInfo(v.getPublishPipelineInfo());
                summary.setDownloadCount(v.getDownloadCount());
                versionSummaries.add(summary);
            }
        }
        
        // Step 3: Merge meta info and version list into SkillMeta detail response
        SkillMeta detail = new SkillMeta();
        detail.setNamespaceId(namespaceId);
        detail.setName(skillName);
        detail.setDescription(meta.getDesc());
        applyDisplayFrontMatter(detail, meta);
        detail.setOwner(meta.getOwner());
        detail.setEnable(AiResourceConstants.META_STATUS_ENABLE.equalsIgnoreCase(meta.getStatus()));
        detail.setBizTags(meta.getBizTags());
        detail.setFrom(meta.getFrom());
        detail.setEditingVersion(versionInfo.getEditingVersion());
        detail.setReviewingVersion(versionInfo.getReviewingVersion());
        detail.setLabels(versionInfo.getLabels());
        detail.setScope(AiResourceManager.resolveScope(meta));
        detail.setOnlineCnt(versionInfo.getOnlineCnt());
        detail
            .setUpdateTime(meta.getGmtModified() == null ? null : meta.getGmtModified().getTime());
        detail.setVersions(versionSummaries);
        detail.setDownloadCount(meta.getDownloadCount());
        detail.setWritable(VisibilityHelper.canWriteResource(meta));
        return detail;
    }
    
    /**
     * Get the full content of a specific skill version by reading its files from storage.
     */
    @Override
    public Skill getSkillVersionDetail(String namespaceId, String skillName, String version)
        throws NacosException {
        AiResource meta = resourceManager.findMeta(namespaceId, skillName, RESOURCE_TYPE_SKILL);
        if (meta == null) {
            throw new NacosApiException(NacosException.NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND,
                "Skill not found: " + skillName);
        }
        resourceManager.ensureReadableOrNotFound(meta, "Skill not found: " + skillName);
        if (StringUtils.isBlank(version)) {
            throw new NacosApiException(NacosException.INVALID_PARAM, ErrorCode.PARAMETER_MISSING,
                "Version is required for skill version detail");
        }
        AiResourceVersion versionRow = resourceManager.findVersion(namespaceId, skillName,
            RESOURCE_TYPE_SKILL, version);
        if (versionRow == null) {
            throw new NacosApiException(NacosException.NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND,
                "Skill version not found: " + skillName + "@" + version);
        }
        return loadSkillFromStorage(namespaceId, skillName, version, versionRow.getStorage());
    }
    
    /**
     * Download a specific skill version (same as getVersionDetail but also publishes a download event for metrics).
     */
    @Override
    public Skill downloadSkillVersion(String namespaceId, String skillName, String version)
        throws NacosException {
        Skill skill = getSkillVersionDetail(namespaceId, skillName, version);
        NotifyCenter.publishEvent(
            new SkillDownloadEvent(namespaceId, skillName, RESOURCE_TYPE_SKILL, version));
        return skill;
    }
    
    /**
     * Delete a skill entirely. Order: index manifest -> meta + all version rows -> storage files.
     * Deleting index manifest first cuts off client discovery immediately.
     */
    @Override
    public void deleteSkill(String namespaceId, String skillName) throws NacosException {
        AiResource meta = resourceManager.findMeta(namespaceId, skillName, RESOURCE_TYPE_SKILL);
        if (meta == null) {
            return;
        }
        VisibilityHelper.checkWritableResource(meta);
        
        // Delete in strict reverse order of creation (storage -> version -> meta -> index):
        // 1) index config first: cut off client discovery immediately
        manifestService.delete(namespaceId, skillName);
        
        // 2) meta, version rows, and storage files
        resourceManager.deleteResourceWithVersions(namespaceId, skillName, RESOURCE_TYPE_SKILL,
            v -> deleteSkillStorageForVersion(namespaceId, skillName, v.getVersion(),
                v.getStorage()));
        scheduleSkillIndexMaintenance(namespaceId, skillName);
    }
    
    @Override
    public Page<SkillSummary> listSkills(String namespaceId, String skillName, String search,
        int pageNo,
        int pageSize) throws NacosException {
        return listSkills(namespaceId, skillName, search, null, pageNo, pageSize);
    }
    
    @Override
    public Page<SkillSummary> listSkills(String namespaceId, String skillName, String search,
        String orderBy,
        int pageNo, int pageSize) throws NacosException {
        return listSkills(namespaceId, skillName, search, orderBy, null, null, pageNo, pageSize);
    }
    
    /**
     * List skills with optional name filter, ordering, owner/scope/bizTag filter, and pagination.
     * Supports both accurate and fuzzy name matching.
     */
    @Override
    public Page<SkillSummary> listSkills(String namespaceId, String skillName, String search,
        String orderBy,
        String owner, String scope, String bizTag, int pageNo, int pageSize) throws NacosException {
        // Step 1: Build name matching condition: exact match or fuzzy match (with wildcards)
        String nameLike = null;
        if (StringUtils.isNotBlank(skillName)) {
            if (Skills.SEARCH_ACCURATE.equalsIgnoreCase(search)) {
                nameLike = skillName;
            } else {
                nameLike = resourceManager.generateLikeArgument(
                    Constants.ALL_PATTERN + skillName + Constants.ALL_PATTERN);
            }
        }
        
        // Step 2: Assemble query conditions (with visibility filtering) and execute paginated query
        String bizTagsLike = StringUtils.isBlank(bizTag) ? null
            : resourceManager
                .generateLikeArgument(Constants.ALL_PATTERN + bizTag + Constants.ALL_PATTERN);
        QueryCondition queryCondition =
            resourceManager.buildQueryCondition(namespaceId, RESOURCE_TYPE_SKILL, nameLike,
                bizTagsLike, scope, owner, VisibilityConstants.ACTION_READ);
        queryCondition.setOrderBy(orderBy);
        if (queryCondition.isAlwaysEmpty()) {
            return AiResourceManager.buildEmptyPage(pageNo);
        }
        Page<AiResource> metaPage = resourceManager.listMeta(queryCondition, pageNo, pageSize);
        // Step 3: Convert meta rows to SkillSummary (with version labels, editing/reviewing status, etc.)
        List<AiResource> filtered =
            metaPage == null || metaPage.getPageItems() == null ? new ArrayList<>()
                : metaPage.getPageItems();
        List<SkillSummary> items = new ArrayList<>();
        for (AiResource meta : filtered) {
            if (meta == null) {
                continue;
            }
            SkillSummary item = new SkillSummary();
            item.setNamespaceId(namespaceId);
            item.setName(meta.getName());
            item.setDescription(meta.getDesc());
            applyDisplayFrontMatter(item, meta);
            item.setOwner(meta.getOwner());
            item.setEnable(
                AiResourceConstants.META_STATUS_ENABLE.equalsIgnoreCase(meta.getStatus()));
            item.setBizTags(meta.getBizTags());
            item.setFrom(meta.getFrom());
            item.setScope(AiResourceManager.resolveScope(meta));
            item.setUpdateTime(
                meta.getGmtModified() == null ? null : meta.getGmtModified().getTime());
            item.setDownloadCount(meta.getDownloadCount());
            item.setWritable(VisibilityHelper.canWriteResource(meta));
            ResourceVersionInfo versionInfo =
                AiResourceManager.parseVersionInfo(meta.getVersionInfo());
            if (versionInfo != null) {
                item.setLabels(versionInfo.getLabels());
                item.setEditingVersion(versionInfo.getEditingVersion());
                item.setReviewingVersion(versionInfo.getReviewingVersion());
                item.setOnlineCnt(versionInfo.getOnlineCnt());
            }
            items.add(item);
        }
        
        return AiResourceManager.buildPageResult(items, metaPage, pageNo);
    }
    
    /**
     * Create a new draft version for an existing or brand-new skill.
     *
     * <p>For brand-new skills, initialContent (skillCard) is required.
     * For existing skills, if basedOnVersion is specified, copies content from that version;
     * otherwise resolves the latest/base version to fork from. Ensures no other working version exists.</p>
     *
     * @return the newly created draft version string
     */
    @Override
    public String createDraft(String namespaceId, String name, String basedOnVersion,
        String targetVersion,
        Skill initialContent, String commitMsg)
        throws NacosException {
        AiResource meta = resourceManager.findMeta(namespaceId, name, RESOURCE_TYPE_SKILL);
        
        // ---- Case A: Brand-new skill (meta does not exist) ----
        if (meta == null) {
            // Brand-new skill does not support basedOnVersion (no existing version to fork from)
            if (StringUtils.isNotBlank(basedOnVersion)) {
                throw new NacosApiException(NacosException.NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND,
                    "Skill not found: " + name
                        + ", cannot use basedOnVersion for a brand-new skill");
            }
            // Brand-new skill requires initial content
            if (initialContent == null) {
                throw new NacosApiException(NacosException.INVALID_PARAM,
                    ErrorCode.PARAMETER_MISSING,
                    "skillCard is required when creating a brand-new skill draft");
            }
            String version = StringUtils.isBlank(targetVersion)
                ? resolveFinalUploadVersion(namespaceId, name,
                    resolveUploadVersion(initialContent.getSkillMd(), null, null))
                : resolveSpecifiedDraftVersion(namespaceId, name, targetVersion, null, null);
            createDraftWithSkill(namespaceId, initialContent, version, null, true, commitMsg);
            AiResourceTraceService.logSuccess(RESOURCE_TYPE_SKILL, name, version,
                AiResourceTraceService.OP_CREATE_DRAFT,
                VisibilityHelper.resolveCurrentIdentity(), VisibilityHelper.resolveClientIp());
            return version;
        }
        
        // ---- Case B: Existing skill (fork from existing version or provide new content) ----
        VisibilityHelper.checkWritableResource(meta);
        ResourceVersionInfo info = AiResourceManager.requireVersionInfo(meta);
        // Ensure no version is currently being edited or reviewed
        AiResourceManager.ensureNoWorkingVersion(info, "create draft");
        
        // Resolve base version: priority basedOnVersion param > latest label > max semver > max vN
        String base = resourceManager.resolveBaseVersion(namespaceId, name, RESOURCE_TYPE_SKILL,
            meta, basedOnVersion);
        String newVersion =
            resolveSpecifiedDraftVersion(namespaceId, name, targetVersion, basedOnVersion, base);
        
        if (StringUtils.isBlank(base)) {
            // No existing version to fork from -> initial content is required
            if (initialContent == null) {
                throw new NacosApiException(NacosException.INVALID_PARAM,
                    ErrorCode.PARAMETER_MISSING,
                    "skillCard is required when no published version exists to fork from");
            }
            createDraftWithSkill(namespaceId, initialContent, newVersion, meta, false, commitMsg);
        } else {
            // Forking from existing version -> initialContent must not be set (fork first, then use PUT /draft to edit)
            if (initialContent != null) {
                throw new NacosApiException(NacosException.INVALID_PARAM,
                    ErrorCode.PARAMETER_VALIDATE_ERROR,
                    "skillCard must not be set when creating a draft from an existing version; omit it to fork, then use PUT /draft to edit");
            }
            // Step 1: Read content from base version and copy to new version's storage path
            AiResourceVersion baseVersionRow = resourceManager.findVersion(namespaceId, name,
                RESOURCE_TYPE_SKILL, base);
            Skill baseSkill = loadSkillFromStorage(namespaceId, name, base,
                baseVersionRow != null ? baseVersionRow.getStorage() : null);
            String provider = resolveSkillStorageProvider();
            List<String> files = writeSkillToStorage(namespaceId, baseSkill, newVersion, provider);
            
            // Step 2: Insert draft version row
            String currentUser = VisibilityHelper.resolveCurrentIdentity();
            String versionDesc = StringUtils.isNotBlank(commitMsg) ? commitMsg : "";
            resourceManager.insertVersionRow(namespaceId, name, RESOURCE_TYPE_SKILL,
                StringUtils.isBlank(currentUser) ? DEFAULT_AUTHOR : currentUser,
                AiResourceConstants.VERSION_STATUS_DRAFT, newVersion, versionDesc,
                buildStorageJson(namespaceId, name, newVersion, files,
                    SkillContentDigestUtils.computeContentMd5(baseSkill), provider,
                    baseSkill.getSkillMd()));
            
            // Step 3: Update meta's editingVersion pointer
            resourceManager.markEditingVersionCas(namespaceId, meta, info, newVersion,
                "create draft");
            refreshFrontMatter(namespaceId, name, newVersion);
        }
        AiResourceTraceService.logSuccess(RESOURCE_TYPE_SKILL, name, newVersion,
            AiResourceTraceService.OP_CREATE_DRAFT,
            VisibilityHelper.resolveCurrentIdentity(), VisibilityHelper.resolveClientIp());
        return newVersion;
    }
    
    /**
     * Update the content of an existing editing draft. Validates required fields,
     * writes updated files to storage, and bumps the meta description.
     */
    @Override
    public void updateDraft(String namespaceId, Skill draftSkill, String commitMsg)
        throws NacosException {
        // Step 1: Validate parameters
        if (draftSkill == null || StringUtils.isBlank(draftSkill.getName())) {
            throw new NacosApiException(NacosException.INVALID_PARAM, ErrorCode.PARAMETER_MISSING,
                "Skill name is required");
        }
        if (StringUtils.isBlank(draftSkill.getDescription())) {
            throw new NacosApiException(NacosException.INVALID_PARAM, ErrorCode.PARAMETER_MISSING,
                "Skill description is required");
        }
        SkillRequestUtil.validateSkillMarkdownBody("skillMd", draftSkill.getSkillMd());
        // Step 2: Confirm meta exists, has write permission, and has an editing draft
        String name = draftSkill.getName();
        AiResource meta = resourceManager.requireMeta(namespaceId, name, RESOURCE_TYPE_SKILL);
        VisibilityHelper.checkWritableResource(meta);
        ResourceVersionInfo info = AiResourceManager.requireVersionInfo(meta);
        String editing = info.getEditingVersion();
        if (StringUtils.isBlank(editing)) {
            throw new NacosApiException(NacosException.NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND,
                "No editing draft exists for skill: " + name);
        }
        AiResourceVersion draftVersion = resourceManager.requireDraftVersion(namespaceId, name,
            RESOURCE_TYPE_SKILL, editing);
        
        // Normalize frontmatter before writing to storage (editing = existing skill, not first create)
        SkillRequestUtil.normalizeSkillFrontmatter(draftSkill, name, editing, false);
        
        // Step 3: Overwrite storage files and refresh metadata for the selected display version
        String provider = parseStorageProvider(draftVersion.getStorage());
        List<String> files = writeSkillToStorage(namespaceId, draftSkill, editing, provider);
        deleteRemovedSkillStorageFiles(namespaceId, name, editing, draftVersion.getStorage(),
            provider, files);
        String storageJson = buildStorageJson(namespaceId, name, editing, files,
            SkillContentDigestUtils.computeContentMd5(draftSkill), provider,
            draftSkill.getSkillMd());
        if (StringUtils.isNotBlank(commitMsg)) {
            resourceManager.updateVersionStorageAndDesc(namespaceId, name, RESOURCE_TYPE_SKILL,
                editing,
                storageJson, commitMsg);
        } else {
            resourceManager.updateVersionStorage(namespaceId, name, RESOURCE_TYPE_SKILL, editing,
                storageJson);
        }
        refreshFrontMatter(namespaceId, name, editing);
        AiResourceTraceService.logSuccess(RESOURCE_TYPE_SKILL, name, editing,
            AiResourceTraceService.OP_UPDATE_DRAFT,
            VisibilityHelper.resolveCurrentIdentity(), VisibilityHelper.resolveClientIp());
    }
    
    /**
     * Delete the current editing draft. Clears the editingVersion pointer in meta first,
     * then removes the version row and its storage files.
     */
    @Override
    public void deleteDraft(String namespaceId, String name) throws NacosException {
        resourceManager.doDeleteDraft(namespaceId, name, RESOURCE_TYPE_SKILL,
            v -> deleteSkillStorageForVersion(namespaceId, name, v.getVersion(),
                v.getStorage()));
        refreshFrontMatter(namespaceId, name, null);
    }
    
    /**
     * Submit a draft or reviewed version for review and publish.
     *
     * <p>Flow: resolve target version -> move status to "reviewing" ->
     * check if a publish pipeline is available. If pipeline is available, run it asynchronously;
     * otherwise publish directly.</p>
     */
    @Override
    public String submit(String namespaceId, String name, String version) throws NacosException {
        // Step 1: Verify meta exists and has write permission
        AiResource meta = resourceManager.requireMeta(namespaceId, name, RESOURCE_TYPE_SKILL);
        VisibilityHelper.checkWritableResource(meta);
        ResourceVersionInfo info = AiResourceManager.requireVersionInfo(meta);
        
        // Step 2: Determine the target version to submit (prefer explicit version, otherwise infer from editing/reviewing)
        String target =
            resourceManager.resolveSubmitTarget(info, version, RESOURCE_TYPE_SKILL, name);
        
        AiResourceVersion v =
            resourceManager.prepareSubmitVersion(namespaceId, name, RESOURCE_TYPE_SKILL, target);
        final String finalTarget = target;
        
        // Step 3: If the version is still being reviewed, submit is idempotent.
        if (AiResourceManager.isReviewingVersion(v)) {
            refreshFrontMatter(namespaceId, name, null);
            return finalTarget;
        }
        
        // Step 4: Move draft or reviewed version status to reviewing.
        resourceManager.moveToReviewing(namespaceId, name, RESOURCE_TYPE_SKILL, finalTarget, meta,
            info);
        refreshFrontMatter(namespaceId, name, null);
        
        // Step 5: Build pipeline context (containing SKILL.md and all resource files)
        Skill skill = loadSkillFromStorage(namespaceId, name, finalTarget, v.getStorage());
        SkillPipelineContext ctx = new SkillPipelineContext();
        ctx.setNamespaceId(namespaceId);
        ctx.setResourceName(name);
        ctx.setVersion(finalTarget);
        ctx.setFiles(buildPipelineFiles(skill));
        
        // Step 6: Check if a publish pipeline is available
        if (!publishPipelineExecutor.isPipelineAvailable(ctx.getResourceType())) {
            // No pipeline available -> skip review and publish directly
            if (StringUtils.isNotBlank(v.getPublishPipelineInfo())) {
                resourceManager.clearPipelineInfo(namespaceId, name, RESOURCE_TYPE_SKILL,
                    finalTarget);
            }
            publish(namespaceId, name, finalTarget, true);
            return finalTarget;
        }
        
        // Step 7: Run pipeline asynchronously; fall back to direct publish if startup fails
        if (!resourceManager.runPipelineExecution(namespaceId, name, RESOURCE_TYPE_SKILL,
            finalTarget,
            ctx, publishPipelineExecutor,
            r -> onSkillPipelineComplete(namespaceId, name, finalTarget, r))) {
            publish(namespaceId, name, finalTarget, true);
        }
        
        return finalTarget;
    }
    
    private void onSkillPipelineComplete(String namespaceId, String name, String version,
        PipelineExecutionResult result) {
        resourceManager.onPipelineComplete(namespaceId, name, RESOURCE_TYPE_SKILL, version, result);
        if (result == null || result.getStatus() != PipelineExecutionStatus.APPROVED) {
            return;
        }
        if (!EnvUtil.getProperty(AUTO_PUBLISH_AFTER_REVIEW_ENABLED_KEY, Boolean.class, false)) {
            return;
        }
        try {
            publishApprovedBySystem(namespaceId, name, version);
        } catch (Throwable ex) {
            LOGGER.error("Failed to auto publish approved skill {}@{}", name, version, ex);
        }
    }
    
    private void publishApprovedBySystem(String namespaceId, String name, String version)
        throws NacosException {
        AiResourceVersion v =
            resourceManager.doSystemPublish(namespaceId, name, RESOURCE_TYPE_SKILL, version, true);
        SkillIndexManifest manifest = manifestService.loadForUpdate(namespaceId, name);
        manifest.getVersions().put(version, parseStorageFiles(v.getStorage()));
        manifest.getLabels().put(AiResourceConstants.LABEL_LATEST, version);
        manifestService.write(namespaceId, name, manifest);
        refreshFrontMatter(namespaceId, name, null);
        scheduleSkillIndexMaintenance(namespaceId, name);
    }
    
    /**
     * Publish a version: update version status to online and write the version into the index manifest.
     */
    @Override
    public void publish(String namespaceId, String name, String version, boolean updateLatestLabel)
        throws NacosException {
        // Step 1: Update version status to online, clear reviewing pointer in meta
        AiResourceVersion v =
            resourceManager.doPublish(namespaceId, name, RESOURCE_TYPE_SKILL, version, true);
        
        // Step 2: Write version's file list to index manifest (for client discovery)
        SkillIndexManifest manifest = manifestService.loadForUpdate(namespaceId, name);
        manifest.getVersions().put(version, parseStorageFiles(v.getStorage()));
        manifest.getLabels().put(AiResourceConstants.LABEL_LATEST, version);
        manifestService.write(namespaceId, name, manifest);
        refreshFrontMatter(namespaceId, name, null);
        scheduleSkillIndexMaintenance(namespaceId, name);
    }
    
    /**
     * Force-publish a draft, reviewing, or reviewed version. Same manifest update as {@link #publish}.
     */
    @Override
    public void forcePublish(String namespaceId, String name, String version,
        boolean updateLatestLabel) throws NacosException {
        AiResourceVersion v =
            resourceManager.doForcePublish(namespaceId, name, RESOURCE_TYPE_SKILL, version, true);
        
        SkillIndexManifest manifest = manifestService.loadForUpdate(namespaceId, name);
        manifest.getVersions().put(version, parseStorageFiles(v.getStorage()));
        manifest.getLabels().put(AiResourceConstants.LABEL_LATEST, version);
        manifestService.write(namespaceId, name, manifest);
        refreshFrontMatter(namespaceId, name, null);
        scheduleSkillIndexMaintenance(namespaceId, name);
    }
    
    @Override
    public void redraft(String namespaceId, String name, String version) throws NacosException {
        resourceManager.doRedraft(namespaceId, name, RESOURCE_TYPE_SKILL, version);
        refreshFrontMatter(namespaceId, name, null);
    }
    
    /**
     * Update custom version labels for a skill. Syncs both meta versionInfo and index manifest.
     */
    @Override
    public void updateLabels(String namespaceId, String name, Map<String, String> labels)
        throws NacosException {
        Map<String, String> effectiveLabels =
            resourceManager.validateAndUpdateLabels(namespaceId, name, RESOURCE_TYPE_SKILL, labels);
        
        SkillIndexManifest manifest = manifestService.query(namespaceId, name);
        if (manifest != null) {
            manifest.setLabels(new LinkedHashMap<>(effectiveLabels));
            manifestService.write(namespaceId, name, manifest);
        }
        scheduleSkillIndexMaintenance(namespaceId, name);
    }
    
    /**
     * Update business tags on the skill meta.
     */
    @Override
    public void updateBizTags(String namespaceId, String name, String bizTags)
        throws NacosException {
        AiResource meta = resourceManager.requireMeta(namespaceId, name, RESOURCE_TYPE_SKILL);
        VisibilityHelper.checkWritableResource(meta);
        resourceManager.updateBizTagsCas(namespaceId, meta, bizTags);
        AiResourceTraceService.logSuccess(RESOURCE_TYPE_SKILL, name, null,
            AiResourceTraceService.OP_UPDATE_BIZ_TAGS,
            VisibilityHelper.resolveCurrentIdentity(), VisibilityHelper.resolveClientIp());
        scheduleSkillIndexMaintenance(namespaceId, name);
    }
    
    /**
     * Toggle online/offline status at either skill scope (enable/disable the entire skill)
     * or version scope (toggle a specific version's online status).
     *
     * <p>Skill-scope online: rebuilds the index manifest from all online versions.
     * Skill-scope offline: deletes the index manifest entirely.
     * Version-scope: adds/removes the specific version entry from the manifest.</p>
     */
    @Override
    public void changeOnlineStatus(String namespaceId, String name, String scope, String version,
        boolean online)
        throws NacosException {
        AiResource meta = resourceManager.requireMeta(namespaceId, name, RESOURCE_TYPE_SKILL);
        VisibilityHelper.checkWritableResource(meta);
        ResourceVersionInfo info = AiResourceManager.requireVersionInfo(meta);
        
        // Determine operation scope: skill scope (enable/disable entire skill) vs version scope (toggle single version)
        boolean skillScope = SCOPE_SKILL.equalsIgnoreCase(scope) || StringUtils.isBlank(version);
        if (skillScope) {
            // Enable/disable entire skill: update meta status
            resourceManager.metaEnableDisable(namespaceId, meta, online);
            if (online) {
                // On re-enable: rebuild index manifest from all online versions in DB
                refreshSkillIndexManifest(namespaceId, name);
                scheduleSkillIndexMaintenance(namespaceId, name);
            } else {
                // On disable: delete index manifest so clients can no longer discover it
                manifestService.delete(namespaceId, name);
                scheduleSkillIndexMaintenance(namespaceId, name);
            }
            return;
        }
        
        // Single version toggle: switch version status and sync index manifest
        String lastOfflineDescription = null;
        if (!online) {
            AiResourceVersion source = resourceManager.findVersion(namespaceId, name,
                RESOURCE_TYPE_SKILL, version);
            if (source != null
                && AiResourceConstants.VERSION_STATUS_ONLINE.equalsIgnoreCase(source.getStatus())) {
                Map<String, String> frontMatter =
                    readFrontMatter(parseMetadata(source.getStorage()));
                lastOfflineDescription =
                    frontMatter == null ? null : frontMatter.get("description");
                if (lastOfflineDescription == null) {
                    LOGGER.warn(
                        "Cannot retain Skill description on offline: version frontmatter description "
                            + "unavailable, namespace [{}], skill [{}], version [{}]; retaining metadata",
                        namespaceId, name, version);
                }
            }
        }
        AiResourceVersion v = resourceManager.toggleVersionOnlineStatus(namespaceId, meta, info,
            version, online, lastOfflineDescription);
        if (v == null) {
            refreshFrontMatter(namespaceId, name, null);
            return;
        }
        
        if (online) {
            // Going online: add this version's file list to manifest
            List<String> files = parseStorageFiles(v.getStorage());
            if (files != null && !files.isEmpty()) {
                SkillIndexManifest manifest = manifestService.loadForUpdate(namespaceId, name);
                manifest.getVersions().put(version, files);
                manifest.setLabels(new LinkedHashMap<>(info.getLabels()));
                manifestService.write(namespaceId, name, manifest);
                scheduleSkillIndexMaintenance(namespaceId, name);
            }
        } else {
            // Going offline: remove this version from manifest
            SkillIndexManifest manifest = manifestService.query(namespaceId, name);
            if (manifest != null && manifest.getVersions() != null) {
                manifest.getVersions().remove(version);
                manifest.setLabels(new LinkedHashMap<>(info.getLabels()));
                manifestService.write(namespaceId, name, manifest);
            }
            scheduleSkillIndexMaintenance(namespaceId, name);
        }
        refreshFrontMatter(namespaceId, name, null);
    }
    
    /**
     * Update the visibility scope of a skill.
     */
    @Override
    public void updateScope(String namespaceId, String name, String scope) throws NacosException {
        resourceManager.doUpdateScope(namespaceId, name, RESOURCE_TYPE_SKILL, scope);
        scheduleSkillIndexMaintenance(namespaceId, name);
    }
    
    private void scheduleSkillIndexMaintenance(String namespaceId, String name) {
        resourceIndexMaintenanceService.schedule(namespaceId, RESOURCE_TYPE_SKILL, name);
    }
    
    /**
     * Query a skill for client consumption. Resolves the target version via explicit version, label, or manifest,
     * loads the skill content from the version's persisted storage descriptor, and publishes a download event.
     */
    @Override
    public Skill querySkill(String namespaceId, String name, String version, String label)
        throws NacosException {
        // Step 1: Verify meta exists and is readable
        AiResource meta = resourceManager.findMeta(namespaceId, name, RESOURCE_TYPE_SKILL);
        if (meta == null) {
            throw new NacosApiException(NacosException.NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND,
                "Skill not found: " + name);
        }
        resourceManager.ensureReadableOrNotFound(meta, "Skill not found: " + name);
        // Step 2: Find available versions from index manifest
        SkillIndexManifest manifest = manifestService.query(namespaceId, name);
        if (manifest == null || manifest.getVersions() == null
            || manifest.getVersions().isEmpty()) {
            throw new NacosApiException(NacosException.NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND,
                "Skill not found: " + name);
        }
        
        // Step 3: Resolve actual version from version/label params (labels like "latest" are looked up in manifest)
        String resolved = SkillIndexManifestService.resolveVersion(manifest, version, label);
        if (StringUtils.isBlank(resolved)) {
            throw new NacosApiException(NacosException.NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND,
                "Skill version not found: " + name);
        }
        
        // Step 4: Verify the version is indexed, then read using its persisted storage descriptor
        List<String> files = manifest.getVersions().get(resolved);
        if (files == null || files.isEmpty()) {
            throw new NacosApiException(NacosException.NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND,
                "Skill version not found: " + name + "@" + resolved);
        }
        AiResourceVersion versionRow = resourceManager.findVersion(namespaceId, name,
            RESOURCE_TYPE_SKILL, resolved);
        if (versionRow == null) {
            throw new NacosApiException(NacosException.NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND,
                "Skill version not found: " + name + "@" + resolved);
        }
        
        Skill skill = loadSkillFromStorage(namespaceId, name, resolved, versionRow.getStorage());
        // Step 5: Publish download event for download count tracking
        NotifyCenter.publishEvent(
            new SkillDownloadEvent(namespaceId, name, RESOURCE_TYPE_SKILL, resolved));
        return skill;
    }
    
    /**
     * Get runtime metadata of one online skill version without loading any skill package file.
     */
    @Override
    public SkillInfo getSkillInfo(String namespaceId, String skillName, String version,
        String label) throws NacosException {
        // Step 1: Verify meta exists and is readable
        AiResource meta = resourceManager.findMeta(namespaceId, skillName, RESOURCE_TYPE_SKILL);
        if (meta == null) {
            throw new NacosApiException(NacosException.NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND,
                "Skill not found: " + skillName);
        }
        resourceManager.ensureReadableOrNotFound(meta, "Skill not found: " + skillName);
        
        // Step 2: Resolve the target version from the client index manifest only. The
        // manifest lists downloadable online versions, so metadata never advertises a
        // version that cannot be downloaded. No version row or storage content is read.
        SkillIndexManifest manifest = manifestService.query(namespaceId, skillName);
        if (manifest == null || manifest.getVersions() == null
            || manifest.getVersions().isEmpty()) {
            throw new NacosApiException(NacosException.NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND,
                "Skill not found: " + skillName);
        }
        String resolved = SkillIndexManifestService.resolveVersion(manifest, version, label);
        if (StringUtils.isBlank(resolved)) {
            throw new NacosApiException(NacosException.NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND,
                "Skill version not found: " + skillName);
        }
        List<String> files = manifest.getVersions().get(resolved);
        if (files == null || files.isEmpty()) {
            throw new NacosApiException(NacosException.NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND,
                "Skill version not found: " + skillName + "@" + resolved);
        }
        
        // Step 3: Assemble runtime metadata from the resource row and the resolved version token.
        // Labels come from the manifest because it is the routing source used to resolve the
        // version above.
        SkillInfo info = new SkillInfo();
        info.setNamespaceId(namespaceId);
        info.setName(skillName);
        info.setDescription(meta.getDesc());
        info.setVersion(resolved);
        info.setEnable(AiResourceConstants.META_STATUS_ENABLE.equalsIgnoreCase(meta.getStatus()));
        info.setLabels(manifest.getLabels());
        info.setUpdateTime(meta.getGmtModified() == null ? null : meta.getGmtModified().getTime());
        applyDisplayFrontMatter(info, meta, resolved);
        return info;
    }
    
    // ========== Private methods ==========
    
    /**
     * Core draft creation logic shared by upload, overwrite, and createDraft flows.
     * Steps: 1) write all resource files to storage, 2) insert a draft version row,
     * 3) create or update the meta row with editingVersion pointer.
     */
    private void createDraftWithSkill(String namespaceId, Skill skill, String version,
        AiResource existedMeta,
        boolean isNewSkill) throws NacosException {
        createDraftWithSkill(namespaceId, skill, version, existedMeta, isNewSkill, null);
    }
    
    private void createDraftWithSkill(String namespaceId, Skill skill, String version,
        AiResource existedMeta,
        boolean isNewSkill, String commitMsg) throws NacosException {
        String skillName = skill.getName();
        String currentUser = VisibilityHelper.resolveCurrentIdentity();
        
        // Normalize frontmatter before writing to storage
        SkillRequestUtil.normalizeSkillFrontmatter(skill, skillName, version, existedMeta == null);
        
        // 1) write all resources (including SKILL.md) to storage
        String provider = resolveSkillStorageProvider();
        List<String> files = writeSkillToStorage(namespaceId, skill, version, provider);
        
        // 2) insert draft version row
        String versionDesc = StringUtils.isNotBlank(commitMsg) ? commitMsg : "";
        resourceManager.insertVersionRow(namespaceId, skillName, RESOURCE_TYPE_SKILL,
            StringUtils.isBlank(currentUser) ? DEFAULT_AUTHOR : currentUser,
            AiResourceConstants.VERSION_STATUS_DRAFT, version, versionDesc,
            buildStorageJson(namespaceId, skillName, version, files,
                SkillContentDigestUtils.computeContentMd5(skill), provider, skill.getSkillMd()));
        
        // 3) create or update meta for editingVersion
        resourceManager.initOrUpdateMetaForDraft(namespaceId, skillName, RESOURCE_TYPE_SKILL,
            isNewSkill ? skill.getDescription() : null, null, version, existedMeta, isNewSkill);
        refreshFrontMatter(namespaceId, skillName, version);
    }
    
    /**
     * Resolve the storage provider from system config. Defaults to "nacos_config".
     */
    private static String resolveSkillStorageProvider() {
        return AiResourceStorageUtils.resolveProvider(Skills.SKILL_STORAGE_PROVIDER_CONFIG_KEY,
            STORAGE_PROVIDER_NACOS_CONFIG);
    }
    
    /**
     * Build storage metadata JSON for version row (provider + scope + file list + optional contentMd5).
     *
     * @param contentMd5 published content MD5; may be {@code null} or blank when the caller does not
     *                   yet need to persist the listener-related fingerprint
     */
    private static String buildStorageJson(String namespaceId, String skillName, String version,
        List<String> files, String contentMd5, String provider, String skillMd) {
        Map<String, Object> json = new LinkedHashMap<>(8);
        json.put("provider", provider);
        json.put("scope", namespaceId + ":" + skillName + ":" + version);
        json.put("files", files);
        json.put(FRONT_MATTER, SkillZipParser.parseYamlFrontMatterFromMarkdown(skillMd));
        if (StringUtils.isNotBlank(contentMd5)) {
            json.put(com.alibaba.nacos.ai.constant.Constants.Skills.STORAGE_KEY_CONTENT_MD5,
                contentMd5);
        }
        return JacksonUtils.toJson(json);
    }
    
    /**
     * Best-effort refresh of display metadata, re-resolving the version on every CAS attempt.
     * Content writes pass their version so editing a draft never reloads an unchanged latest.
     * Historical descriptors have no frontmatter and are deliberately not repaired from storage.
     * A refresh failure must not override an already completed lifecycle operation.
     */
    private void refreshFrontMatter(String namespaceId, String name, String changedVersion) {
        try {
            for (int attempt =
                0; attempt < AiResourceConstants.MAX_WORKING_VERSION_RETRY; attempt++) {
                AiResource meta = resourceManager.findMeta(namespaceId, name, RESOURCE_TYPE_SKILL);
                if (meta == null) {
                    LOGGER.debug(
                        "Skip Skill display metadata refresh: resource missing, namespace [{}], skill [{}]",
                        namespaceId, name);
                    return;
                }
                String displayVersion = resolveDisplayVersion(meta);
                Map<String, Object> ext = parseMetadata(meta.getExt());
                if (changedVersion != null && !changedVersion.equals(displayVersion)) {
                    LOGGER.debug("Skip Skill display metadata refresh for non-display content: "
                        + "namespace [{}], skill [{}], changed version [{}], display version [{}]",
                        namespaceId, name, changedVersion, displayVersion);
                    return;
                }
                AiResourceVersion source = displayVersion == null ? null
                    : resourceManager.findVersion(namespaceId, name, RESOURCE_TYPE_SKILL,
                        displayVersion);
                Map<String, String> frontMatter = source == null ? null
                    : readFrontMatter(parseMetadata(source.getStorage()));
                String description = frontMatter == null ? null : frontMatter.get("description");
                if (description == null) {
                    description = meta.getDesc();
                    if (displayVersion != null) {
                        LOGGER.warn(
                            "Cannot synchronize Skill description: version frontmatter description "
                                + "unavailable, namespace [{}], skill [{}], version [{}]; retaining metadata",
                            namespaceId, name,
                            displayVersion);
                    }
                }
                Map<String, Object> updatedExt = new LinkedHashMap<>(ext);
                updatedExt.remove(FRONT_MATTER);
                updatedExt.remove(FRONT_MATTER_VERSION);
                updatedExt.remove(FRONT_MATTER_TRUNCATED);
                if (displayVersion != null && frontMatter != null) {
                    FrontMatterSnapshot snapshot = buildFrontMatterSnapshot(frontMatter);
                    updatedExt.put(FRONT_MATTER, snapshot.customFields);
                    updatedExt.put(FRONT_MATTER_VERSION, displayVersion);
                    updatedExt.put(FRONT_MATTER_TRUNCATED, snapshot.truncated);
                }
                if (ext.equals(updatedExt) && Objects.equals(meta.getDesc(), description)) {
                    return;
                }
                AiResource update = new AiResource();
                update.setStatus(meta.getStatus());
                update.setDesc(description);
                update.setBizTags(meta.getBizTags());
                update.setVersionInfo(meta.getVersionInfo());
                update.setExt(updatedExt.isEmpty() ? null : JacksonUtils.toJson(updatedExt));
                if (meta.getMetaVersion() != null
                    && aiResourcePersistService.updateMetaCas(namespaceId, name,
                        RESOURCE_TYPE_SKILL, meta.getMetaVersion(), update)) {
                    LOGGER.debug("Refreshed Skill display metadata: namespace [{}], skill [{}], "
                        + "display version [{}], description version [{}]", namespaceId, name,
                        displayVersion, source == null ? null : source.getVersion());
                    return;
                }
            }
            LOGGER.warn("Failed to refresh Skill display metadata for namespace [{}], "
                + "skill [{}] after {} CAS retries", namespaceId, name,
                AiResourceConstants.MAX_WORKING_VERSION_RETRY);
        } catch (Exception e) {
            LOGGER.warn("Failed to refresh Skill display metadata for namespace [{}], "
                + "skill [{}]", namespaceId, name, e);
        }
    }
    
    private static String resolveDisplayVersion(AiResource meta) {
        ResourceVersionInfo info = AiResourceManager.parseVersionInfo(meta.getVersionInfo());
        if (info == null) {
            return null;
        }
        String latest = info.getLabels() == null ? null
            : info.getLabels().get(AiResourceConstants.LABEL_LATEST);
        if (StringUtils.isNotBlank(latest)) {
            return latest;
        }
        return StringUtils.isNotBlank(info.getEditingVersion()) ? info.getEditingVersion()
            : info.getReviewingVersion();
    }
    
    private static void applyDisplayFrontMatter(SkillSummary summary, AiResource meta) {
        FrontMatterProjection projection = resolveDisplayFrontMatter(meta, summary.getName(),
            summary.getDescription(), null);
        if (projection == null) {
            return;
        }
        summary.setFrontMatter(projection.frontMatter);
        summary.setFrontMatterTruncated(projection.truncated);
    }
    
    private static void applyDisplayFrontMatter(SkillInfo info, AiResource meta,
        String resolvedVersion) {
        FrontMatterProjection projection = resolveDisplayFrontMatter(meta, info.getName(),
            info.getDescription(), resolvedVersion);
        if (projection == null) {
            return;
        }
        info.setFrontMatter(projection.frontMatter);
        info.setFrontMatterTruncated(projection.truncated);
    }
    
    /**
     * Build the bounded display frontmatter projection. Returns {@code null} when the display
     * version is unavailable, when the requested version is not the display version, or when the
     * cached snapshot is missing or stale. This path never reads version rows or package storage.
     */
    private static FrontMatterProjection resolveDisplayFrontMatter(AiResource meta, String name,
        String description, String expectedVersion) {
        String displayVersion = resolveDisplayVersion(meta);
        if (displayVersion == null
            || (expectedVersion != null && !displayVersion.equals(expectedVersion))) {
            return null;
        }
        Map<String, Object> ext = parseMetadata(meta.getExt());
        if (!Objects.equals(displayVersion, ext.get(FRONT_MATTER_VERSION))) {
            return null;
        }
        Map<String, String> customFields = readFrontMatter(ext);
        if (customFields == null) {
            return null;
        }
        Map<String, String> frontMatter = new LinkedHashMap<>(customFields.size() + 3);
        frontMatter.put("name", name);
        frontMatter.put("description", description);
        frontMatter.put("version", displayVersion);
        customFields.forEach((key, value) -> {
            if (!isReservedFrontMatterField(key)) {
                frontMatter.put(key, value);
            }
        });
        return new FrontMatterProjection(frontMatter,
            Boolean.TRUE.equals(ext.get(FRONT_MATTER_TRUNCATED)));
    }
    
    private static final class FrontMatterProjection {
        
        private final Map<String, String> frontMatter;
        
        private final Boolean truncated;
        
        private FrontMatterProjection(Map<String, String> frontMatter, Boolean truncated) {
            this.frontMatter = frontMatter;
            this.truncated = truncated;
        }
    }
    
    private static FrontMatterSnapshot buildFrontMatterSnapshot(
        Map<String, String> frontMatter) {
        List<Map.Entry<String, String>> entries = new ArrayList<>(frontMatter.size());
        frontMatter.entrySet().forEach(entry -> {
            if (!isReservedFrontMatterField(entry.getKey())) {
                entries.add(entry);
            }
        });
        entries.sort((left, right) -> Integer.compare(frontMatterPriority(left.getKey()),
            frontMatterPriority(right.getKey())));
        Map<String, String> customFields = new LinkedHashMap<>();
        boolean truncated = false;
        for (Map.Entry<String, String> entry : entries) {
            if (customFields.size() >= FRONT_MATTER_CUSTOM_FIELD_MAX_COUNT) {
                truncated = true;
                break;
            }
            String key = entry.getKey();
            if (key.getBytes(StandardCharsets.UTF_8).length > FRONT_MATTER_CUSTOM_KEY_MAX_BYTES) {
                truncated = true;
                continue;
            }
            String value = truncateFrontMatterValue(entry.getValue());
            if (!value.equals(entry.getValue())) {
                truncated = true;
            }
            customFields.put(key, value);
            if (JacksonUtils.toJson(customFields)
                .getBytes(StandardCharsets.UTF_8).length > FRONT_MATTER_CUSTOM_SNAPSHOT_MAX_BYTES) {
                customFields.remove(key);
                truncated = true;
                break;
            }
        }
        return new FrontMatterSnapshot(customFields, truncated);
    }
    
    private static String truncateFrontMatterValue(String value) {
        int characterCount = value.codePointCount(0, value.length());
        if (characterCount <= FRONT_MATTER_CUSTOM_VALUE_MAX_CHARACTERS) {
            return value;
        }
        int retainedCharacters = FRONT_MATTER_CUSTOM_VALUE_MAX_CHARACTERS
            - FRONT_MATTER_TRUNCATION_SUFFIX.length();
        int endIndex = value.offsetByCodePoints(0, retainedCharacters);
        return value.substring(0, endIndex) + FRONT_MATTER_TRUNCATION_SUFFIX;
    }
    
    private static int frontMatterPriority(String key) {
        if ("alias".equals(key)) {
            return 0;
        }
        if ("license".equals(key)) {
            return 1;
        }
        if ("compatibility".equals(key)) {
            return 2;
        }
        if ("allowed-tools".equals(key)) {
            return 3;
        }
        return key.startsWith("metadata.") ? 4 : 5;
    }
    
    private static boolean isReservedFrontMatterField(String key) {
        return "name".equals(key) || "description".equals(key) || "version".equals(key);
    }
    
    private static Map<String, String> readFrontMatter(Map<String, Object> metadata) {
        Object value = metadata.get(FRONT_MATTER);
        if (!(value instanceof Map)) {
            return null;
        }
        Map<String, String> result = new LinkedHashMap<>();
        ((Map<?, ?>) value).forEach((key, item) -> {
            if (key != null && item != null) {
                result.put(String.valueOf(key), String.valueOf(item));
            }
        });
        return result;
    }
    
    private static final class FrontMatterSnapshot {
        
        private final Map<String, String> customFields;
        
        private final boolean truncated;
        
        private FrontMatterSnapshot(Map<String, String> customFields, boolean truncated) {
            this.customFields = customFields;
            this.truncated = truncated;
        }
    }
    
    @SuppressWarnings("unchecked")
    private static Map<String, Object> parseMetadata(String json) {
        if (StringUtils.isBlank(json)) {
            return new LinkedHashMap<>();
        }
        try {
            Map<String, Object> result = JacksonUtils.toObj(json, Map.class);
            return result == null ? new LinkedHashMap<>() : result;
        } catch (Exception ignored) {
            return new LinkedHashMap<>();
        }
    }
    
    /**
     * Parse the file path list from storage JSON.
     */
    @SuppressWarnings("unchecked")
    private static List<String> parseStorageFiles(String storageJson) {
        if (StringUtils.isBlank(storageJson)) {
            return null;
        }
        try {
            Map<String, Object> map = JacksonUtils.toObj(storageJson, Map.class);
            Object files = map.get("files");
            if (files instanceof List) {
                return (List<String>) files;
            }
        } catch (Exception ignored) {
        }
        return null;
    }
    
    /**
     * Parse the provider persisted with a version. Historical descriptors without a provider belong to
     * nacos_config, regardless of the provider selected for new writes.
     */
    private static String parseStorageProvider(String storageJson) {
        if (StringUtils.isNotBlank(storageJson)) {
            try {
                Map<String, Object> map = JacksonUtils.toObj(storageJson, Map.class);
                Object provider = map.get("provider");
                if (provider instanceof String && StringUtils.isNotBlank((String) provider)) {
                    return ((String) provider).trim();
                }
            } catch (Exception ignored) {
            }
        }
        return STORAGE_PROVIDER_NACOS_CONFIG;
    }
    
    /**
     * Refresh skill index manifest from current DB state (used when skill is re-enabled).
     * Rebuilds manifest with all online versions and labels from meta.
     * Best-effort: failures are logged but not propagated.
     */
    private void refreshSkillIndexManifest(String namespaceId, String name) {
        try {
            AiResource meta = resourceManager.findMeta(namespaceId, name, RESOURCE_TYPE_SKILL);
            if (meta == null) {
                return;
            }
            ResourceVersionInfo vInfo = AiResourceManager.parseVersionInfo(meta.getVersionInfo());
            
            // Step 1: Copy labels from meta (e.g., latest tag)
            SkillIndexManifest manifest = new SkillIndexManifest();
            manifest.setLabels(vInfo != null && vInfo.getLabels() != null
                ? new HashMap<>(vInfo.getLabels()) : new HashMap<>(4));
            manifest.setVersions(new HashMap<>(4));
            
            // Step 2: Iterate all version rows, collect online versions and their file lists
            Page<AiResourceVersion> versionPage = resourceManager.listVersions(namespaceId, name,
                RESOURCE_TYPE_SKILL, null, 1, 200);
            if (versionPage != null && versionPage.getPageItems() != null) {
                for (AiResourceVersion v : versionPage.getPageItems()) {
                    if (v == null || !AiResourceConstants.VERSION_STATUS_ONLINE
                        .equalsIgnoreCase(v.getStatus())) {
                        continue;
                    }
                    List<String> files = parseStorageFiles(v.getStorage());
                    if (files != null && !files.isEmpty()) {
                        manifest.getVersions().put(v.getVersion(), files);
                    }
                }
            }
            
            // Step 3: Only write manifest when online versions exist
            if (!manifest.getVersions().isEmpty()) {
                manifestService.write(namespaceId, name, manifest);
            }
        } catch (Exception e) {
            LOGGER.warn("Failed to refresh skill index manifest for {}: {}", name, e.getMessage());
        }
    }
    
    /**
     * Validate skill name using the configured parameter checker (e.g., character set, length).
     */
    private void validateSkillNameByParamChecker(String skillName) throws NacosApiException {
        ParamInfo paramInfo = new ParamInfo();
        paramInfo.setSkillName(skillName);
        String checkerType = ServerParamCheckConfig.getInstance().getActiveParamChecker();
        AbstractParamChecker paramChecker =
            ParamCheckerManager.getInstance().getParamChecker(checkerType);
        ParamCheckResponse response =
            paramChecker.checkParamInfoList(Collections.singletonList(paramInfo));
        if (!response.isSuccess()) {
            throw new NacosApiException(NacosException.INVALID_PARAM,
                ErrorCode.PARAMETER_VALIDATE_ERROR,
                response.getMessage());
        }
    }
    
    /**
     * Write all skill files to storage as raw file contents (no JSON envelope).
     *
     * @return list of stored file paths (for use in buildStorageJson)
     */
    private List<String> writeSkillToStorage(String namespaceId, Skill skill, String version,
        String provider) throws NacosException {
        String skillName = skill.getName();
        List<String> files = new ArrayList<>();
        
        // Save concurrently to reduce latency when skill has multiple resource files.
        Executor executor = ExecutorUtils.getSkillStorageIoExecutor();
        List<CompletableFuture<Void>> tasks = new ArrayList<>();
        
        // 1) Store SKILL.md as raw markdown content
        String mdPath = SKILL_MD_RESOURCE_NAME;
        byte[] mdBytes =
            (skill.getSkillMd() == null ? "" : skill.getSkillMd()).getBytes(StandardCharsets.UTF_8);
        StorageKey mdKey =
            NacosConfigAiResourceStorage.buildStorageKey(provider, namespaceId, skillName, version,
                mdPath);
        files.add(mdPath);
        tasks.add(CompletableFuture.runAsync(() -> {
            try {
                storageRouter.route(mdKey).save(mdKey, mdBytes);
            } catch (NacosException e) {
                throw new CompletionException(e);
            }
        }, executor));
        
        // 2) Store each resource file as raw content
        if (skill.getResource() != null && !skill.getResource().isEmpty()) {
            for (Map.Entry<String, SkillResource> entry : skill.getResource().entrySet()) {
                SkillResource resource = entry.getValue();
                if (resource == null) {
                    continue;
                }
                String path = buildResourceFilePath(resource);
                byte[] content = (resource.getContent() == null ? "" : resource.getContent())
                    .getBytes(StandardCharsets.UTF_8);
                StorageKey resourceKey =
                    NacosConfigAiResourceStorage.buildStorageKey(provider, namespaceId, skillName,
                        version, path);
                files.add(path);
                tasks.add(CompletableFuture.runAsync(() -> {
                    try {
                        storageRouter.route(resourceKey).save(resourceKey, content);
                    } catch (NacosException e) {
                        throw new CompletionException(e);
                    }
                }, executor));
            }
        }
        
        try {
            CompletableFuture.allOf(tasks.toArray(new CompletableFuture[0])).join();
        } catch (CompletionException ex) {
            Throwable cause = ex.getCause();
            if (cause instanceof NacosException) {
                throw (NacosException) cause;
            }
            throw ex;
        }
        
        return files;
    }
    
    /**
     * Build pipeline file representations from a Skill for use by the publish pipeline executor.
     * Includes SKILL.md and all resource files.
     */
    private static List<ResourceFileContent> buildPipelineFiles(Skill skill) {
        List<ResourceFileContent> files = new ArrayList<>();
        ResourceFileContent skillMd = new ResourceFileContent();
        skillMd.setFilePath("SKILL.md");
        skillMd.setContent(skill.getSkillMd());
        files.add(skillMd);
        if (skill.getResource() != null && !skill.getResource().isEmpty()) {
            for (SkillResource r : skill.getResource().values()) {
                if (r == null) {
                    continue;
                }
                ResourceFileContent f = new ResourceFileContent();
                f.setFilePath(buildResourcePath(skill.getName(), r));
                f.setContent(r.getContent());
                files.add(f);
            }
        }
        return files;
    }
    
    private static String buildResourcePath(String skillName, SkillResource r) {
        String type = r.getType();
        if (StringUtils.isBlank(type)) {
            return skillName + "/" + r.getName();
        }
        return skillName + "/" + type + "/" + r.getName();
    }
    
    /**
     * Load skill from storage by reading all resource files listed in storageJson.
     * SKILL.md content provides name/description and markdown body; others populate the resource map.
     */
    private Skill loadSkillFromStorage(String namespaceId, String skillName, String version,
        String storageJson)
        throws NacosException {
        List<String> files = parseStorageFiles(storageJson);
        if (files == null || files.isEmpty()) {
            throw new NacosApiException(NacosException.NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND,
                "No files found in storage for skill: " + skillName + "@" + version);
        }
        return loadSkillFromFiles(namespaceId, skillName, version,
            parseStorageProvider(storageJson), files);
    }
    
    /**
     * Load skill from storage by reading all files from the given file list.
     * SKILL.md content provides name/description and markdown body; others populate the resource map.
     */
    private Skill loadSkillFromFiles(String namespaceId, String skillName, String version,
        String provider, List<String> files)
        throws NacosException {
        Skill skill = new Skill();
        skill.setNamespaceId(namespaceId);
        Map<String, SkillResource> resourceMap = new HashMap<>(files.size());
        
        // Read storage files one by one, handle differently based on filename:
        for (String filePath : files) {
            StorageKey key = NacosConfigAiResourceStorage.buildStorageKey(provider, namespaceId,
                skillName, version,
                filePath);
            byte[] bytes = storageRouter.route(key).get(key);
            if (bytes == null) {
                continue;
            }
            String fileContent = new String(bytes, StandardCharsets.UTF_8);
            if (SKILL_MD_RESOURCE_NAME.equals(filePath)) {
                // SKILL.md: set as markdown body, extract name/description from YAML front-matter
                skill.setSkillMd(fileContent);
                parseSkillBaseInfoFromSkillMd(fileContent, skill);
            } else {
                // Other files: add as resource files to the resource map
                SkillResource resource = buildResourceFromStoredFile(filePath, fileContent);
                String resourceId =
                    SkillUtils.generateResourceId(resource.getType(), resource.getName());
                resourceMap.put(resourceId, resource);
            }
        }
        
        skill.setResource(resourceMap);
        return skill;
    }
    
    /**
     * Build a storage-relative file path for a resource: "{type}/{name}" or just "{name}" if type is blank.
     */
    private static String buildResourceFilePath(SkillResource resource) {
        String type = resource.getType();
        if (StringUtils.isBlank(type)) {
            return resource.getName();
        }
        return type + "/" + resource.getName();
    }
    
    /**
     * Reconstruct a SkillResource from a stored file path and its raw content.
     * Splits the path into type/name and detects binary encoding.
     */
    private static SkillResource buildResourceFromStoredFile(String filePath, String content) {
        SkillResource resource = new SkillResource();
        int idx = filePath.lastIndexOf('/');
        String type = idx > 0 ? filePath.substring(0, idx) : "";
        String name = idx >= 0 ? filePath.substring(idx + 1) : filePath;
        resource.setType(type);
        resource.setName(name);
        resource.setContent(content);
        if (isBinaryResource(name)) {
            Map<String, Object> metadata = new HashMap<>(2);
            metadata.put(SkillZipParser.METADATA_ENCODING, SkillZipParser.METADATA_ENCODING_BASE64);
            resource.setMetadata(metadata);
        }
        return resource;
    }
    
    private static boolean isBinaryResource(String fileName) {
        return SkillZipParser.isBinaryResource(fileName);
    }
    
    /**
     * Extract name and description from SKILL.md YAML front-matter and populate the Skill object.
     */
    private static void parseSkillBaseInfoFromSkillMd(String markdown, Skill skill) {
        if (StringUtils.isBlank(markdown) || skill == null) {
            return;
        }
        Map<String, String> frontMatter = SkillZipParser.parseYamlFrontMatterFromMarkdown(markdown);
        if (frontMatter.containsKey("name")) {
            skill.setName(frontMatter.get("name"));
        }
        if (frontMatter.containsKey("description")) {
            skill.setDescription(frontMatter.get("description"));
        }
    }
    
    /**
     * Delete all storage files for a given skill version using the file list from storageJson.
     */
    private void deleteSkillStorageForVersion(String namespaceId, String skillName, String version,
        String storageJson)
        throws NacosException {
        List<String> files = AiResourceVersionStorageJsonUtil.requireFiles(storageJson);
        String provider = AiResourceVersionStorageJsonUtil.resolveProvider(storageJson,
            STORAGE_PROVIDER_NACOS_CONFIG);
        deleteSkillStorageFiles(namespaceId, skillName, version, provider, files);
    }
    
    /**
     * Delete files that were present in the previous draft but omitted from its replacement.
     */
    private void deleteRemovedSkillStorageFiles(String namespaceId, String skillName,
        String version,
        String storageJson, String provider, List<String> retainedFiles) throws NacosException {
        List<String> previousFiles = parseStorageFiles(storageJson);
        if (previousFiles == null || previousFiles.isEmpty()) {
            return;
        }
        Set<String> retainedFileSet = new HashSet<>(retainedFiles);
        List<String> removedFiles = new ArrayList<>();
        for (String filePath : previousFiles) {
            if (!retainedFileSet.contains(filePath)) {
                removedFiles.add(filePath);
            }
        }
        deleteSkillStorageFiles(namespaceId, skillName, version, provider, removedFiles);
    }
    
    private void deleteSkillStorageFiles(String namespaceId, String skillName, String version,
        String provider, List<String> files) throws NacosException {
        NacosException firstFailure = null;
        for (String filePath : files) {
            try {
                StorageKey key = NacosConfigAiResourceStorage.buildStorageKey(provider,
                    namespaceId, skillName, version, filePath);
                storageRouter.route(key).delete(key);
            } catch (Exception e) {
                NacosException failure = e instanceof NacosException ? (NacosException) e
                    : new NacosException(NacosException.SERVER_ERROR,
                        "Failed to delete Skill storage: " + skillName + '@' + version, e);
                if (firstFailure == null) {
                    firstFailure = failure;
                } else {
                    firstFailure.addSuppressed(failure);
                }
            }
        }
        if (firstFailure != null) {
            throw firstFailure;
        }
    }
    
    private static class UploadVersionCandidate {
        
        private final String version;
        
        private final String source;
        
        private final String rawVersion;
        
        UploadVersionCandidate(String version, String source) {
            this.version = version;
            this.source = source;
            this.rawVersion = version;
        }
        
        private UploadVersionCandidate(String version, String source, String rawVersion) {
            this.version = version;
            this.source = source;
            this.rawVersion = rawVersion;
        }
        
        static UploadVersionCandidate invalid(String rawVersion, String source) {
            return new UploadVersionCandidate(null, source, rawVersion);
        }
        
        static UploadVersionCandidate normalized(String version, String source,
            String rawVersion) {
            return new UploadVersionCandidate(version, source, rawVersion);
        }
        
        static UploadVersionCandidate empty() {
            return new UploadVersionCandidate(null, "default", null);
        }
        
        String getVersion() {
            return version;
        }
        
        String getSource() {
            return source;
        }
        
        String getRawVersion() {
            return rawVersion;
        }
        
        boolean hasValidVersion() {
            return StringUtils.isNotBlank(version);
        }
        
        String resolveDisplayVersion(String targetVersion) {
            if (StringUtils.isNotBlank(rawVersion)) {
                return rawVersion;
            }
            if (StringUtils.isNotBlank(version)) {
                return version;
            }
            return targetVersion;
        }
    }
    
}
