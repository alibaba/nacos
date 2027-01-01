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
import com.alibaba.nacos.ai.model.skills.SkillIndexManifest;
import com.alibaba.nacos.ai.pipeline.PublishPipelineExecutor;
import com.alibaba.nacos.ai.service.VisibilityHelper;
import com.alibaba.nacos.ai.service.repository.AiResourcePersistService;
import com.alibaba.nacos.ai.service.repository.AiResourceVersionPersistService;
import com.alibaba.nacos.ai.service.repository.QueryCondition;
import com.alibaba.nacos.ai.service.resource.AiResourceManager;
import com.alibaba.nacos.ai.service.resource.ResourceVersionInfo;
import com.alibaba.nacos.ai.service.search.AiResourceIndexMaintenanceService;
import com.alibaba.nacos.ai.service.skills.lifecycle.SkillDraftGovernanceExtension;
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
import com.alibaba.nacos.ai.service.skills.mode.SkillDraftModeContext;
import com.alibaba.nacos.ai.service.skills.mode.SkillDraftModeRouter;
import com.alibaba.nacos.ai.service.trace.AiResourceTraceService;
import com.alibaba.nacos.ai.storage.AiResourceStorageContext;
import com.alibaba.nacos.ai.storage.AiResourceStorageProviderRouter;
import com.alibaba.nacos.ai.storage.AiResourceStorageUtils;
import com.alibaba.nacos.ai.storage.NacosConfigAiResourceStorage;
import com.alibaba.nacos.ai.utils.AiResourceVersionStorageJsonUtil;
import com.alibaba.nacos.ai.utils.ExecutorUtils;
import com.alibaba.nacos.ai.utils.ResourceContentEncoder;
import com.alibaba.nacos.ai.utils.SkillArchiveCodec;
import com.alibaba.nacos.ai.utils.SkillContentDigestUtils;
import com.alibaba.nacos.ai.utils.SkillRequestUtil;
import com.alibaba.nacos.ai.utils.SkillZipParser;
import com.alibaba.nacos.api.ai.model.skills.BatchUploadItemResult;
import com.alibaba.nacos.api.ai.model.skills.BatchUploadResult;
import com.alibaba.nacos.api.ai.model.skills.Skill;
import com.alibaba.nacos.api.ai.model.skills.SkillInfo;
import com.alibaba.nacos.api.ai.model.skills.SkillMeta;
import com.alibaba.nacos.api.ai.model.skills.SkillResource;
import com.alibaba.nacos.api.ai.model.skills.SkillSummary;
import com.alibaba.nacos.api.ai.model.skills.SkillUploadPrecheckResult;
import com.alibaba.nacos.api.ai.model.skills.SkillUtils;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.exception.api.NacosApiException;
import com.alibaba.nacos.api.model.Page;
import com.alibaba.nacos.api.model.v2.ErrorCode;
import com.alibaba.nacos.common.notify.NotifyCenter;
import com.alibaba.nacos.common.paramcheck.AbstractParamChecker;
import com.alibaba.nacos.common.paramcheck.ParamCheckResponse;
import com.alibaba.nacos.common.paramcheck.ParamCheckerManager;
import com.alibaba.nacos.common.paramcheck.ParamInfo;
import com.alibaba.nacos.common.utils.CollectionUtils;
import com.alibaba.nacos.common.utils.JacksonUtils;
import com.alibaba.nacos.common.utils.StringUtils;
import com.alibaba.nacos.common.utils.VersionUtils;
import com.alibaba.nacos.core.paramcheck.ServerParamCheckConfig;
import com.alibaba.nacos.plugin.ai.pipeline.model.ResourceFileContent;
import com.alibaba.nacos.plugin.ai.storage.AiResourceStorageRouter;
import com.alibaba.nacos.plugin.ai.storage.model.StorageKey;
import com.alibaba.nacos.plugin.visibility.constant.VisibilityConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;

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
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.regex.Pattern;

import static com.alibaba.nacos.ai.constant.Constants.Skills;

/**
 * Skill operation service implementation.
 *
 * <p>Manages the full lifecycle of skills: upload, bootstrap, draft/review/publish workflow,
 * querying, and deletion. Each skill consists of a SKILL.md file (markdown body with YAML
 * front-matter) and optional resource files. All file content is persisted through
 * {@link AiResourceStorageRouter}, with metadata tracked via {@link AiResourcePersistService}
 * (meta row) and {@link AiResourceVersionPersistService} (version rows). A
 * {@link SkillIndexManifest} stored in Nacos config serves as a lightweight index for client-side
 * discovery.</p>
 *
 * <p>Draft lifecycle rules, DTO/manifest model extensions, governance hooks, and runtime query
 * extensions are delegated to the SPIs under {@code com.alibaba.nacos.ai.service.skills}
 * ({@code mode} and {@code lifecycle} subpackages).</p>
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
    
    private static final String RESOURCE_TYPE_SKILL = "skill";
    
    private static final String DEFAULT_AUTHOR = "-";
    
    private static final String SKILL_MD_RESOURCE_NAME = "SKILL.md";
    
    private static final String META_JSON_RESOURCE_NAME = "_meta.json";
    
    private static final String DEFAULT_INITIAL_UPLOAD_VERSION = "0.0.1";
    
    private static final String RESOURCE_METADATA = "resourceMetadata";
    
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
    
    // Remove only standalone "." directories. Leave unsafe paths for the codec to reject.
    private static final Pattern ARCHIVE_DOT_DIRECTORY = Pattern.compile("(^|/)(?:\\./)+");
    
    private final AiResourceStorageRouter storageRouter;
    
    private final AiResourcePersistService aiResourcePersistService;
    
    private final AiResourceVersionPersistService aiResourceVersionPersistService;
    
    private final PublishPipelineExecutor publishPipelineExecutor;
    
    private final SkillIndexManifestService manifestService;
    
    private final AiResourceManager resourceManager;
    
    private final SkillDraftModeRouter draftModeRouter;
    
    private final SkillModelExtension modelExtension;
    
    private final SkillDraftGovernanceExtension governanceExtension;
    
    private final SkillRuntimeQueryExtension runtimeQueryExtension;
    
    private final SkillDraftSupport draftSupport;
    
    private AiResourceStorageProviderRouter providerRouter =
        new AiResourceStorageProviderRouter(Collections.emptyList());
    
    private SkillArchiveContentReader archiveReader;
    
    private AiResourceIndexMaintenanceService resourceIndexMaintenanceService =
        AiResourceIndexMaintenanceService.NOOP;
    
    public SkillOperationServiceImpl(AiResourcePersistService aiResourcePersistService,
        AiResourceVersionPersistService aiResourceVersionPersistService,
        PublishPipelineExecutor publishPipelineExecutor,
        SkillIndexManifestService manifestService, AiResourceManager resourceManager) {
        this(aiResourcePersistService, aiResourceVersionPersistService, publishPipelineExecutor,
            manifestService, resourceManager, SkillDraftModeRouter.createDefault(),
            SkillModelExtension.DEFAULT, SkillDraftGovernanceExtension.NOOP,
            SkillRuntimeQueryExtension.NOOP);
    }
    
    @Autowired
    public SkillOperationServiceImpl(AiResourcePersistService aiResourcePersistService,
        AiResourceVersionPersistService aiResourceVersionPersistService,
        PublishPipelineExecutor publishPipelineExecutor,
        SkillIndexManifestService manifestService, AiResourceManager resourceManager,
        ObjectProvider<SkillDraftModeRouter> draftModeRouterProvider,
        ObjectProvider<SkillModelExtension> modelExtensionProvider,
        ObjectProvider<SkillDraftGovernanceExtension> governanceExtensionProvider,
        ObjectProvider<SkillRuntimeQueryExtension> runtimeQueryExtensionProvider) {
        this(aiResourcePersistService, aiResourceVersionPersistService, publishPipelineExecutor,
            manifestService, resourceManager,
            draftModeRouterProvider == null ? SkillDraftModeRouter.createDefault()
                : draftModeRouterProvider
                    .getIfAvailable(SkillDraftModeRouter::createDefault),
            modelExtensionProvider == null ? SkillModelExtension.DEFAULT
                : modelExtensionProvider.getIfAvailable(() -> SkillModelExtension.DEFAULT),
            governanceExtensionProvider == null ? SkillDraftGovernanceExtension.NOOP
                : governanceExtensionProvider
                    .getIfAvailable(() -> SkillDraftGovernanceExtension.NOOP),
            runtimeQueryExtensionProvider == null ? SkillRuntimeQueryExtension.NOOP
                : runtimeQueryExtensionProvider
                    .getIfAvailable(() -> SkillRuntimeQueryExtension.NOOP));
    }
    
    public SkillOperationServiceImpl(AiResourcePersistService aiResourcePersistService,
        AiResourceVersionPersistService aiResourceVersionPersistService,
        PublishPipelineExecutor publishPipelineExecutor,
        SkillIndexManifestService manifestService, AiResourceManager resourceManager,
        SkillDraftModeRouter draftModeRouter, SkillModelExtension modelExtension,
        SkillDraftGovernanceExtension governanceExtension,
        SkillRuntimeQueryExtension runtimeQueryExtension) {
        this.storageRouter = AiResourceStorageRouter.getInstance();
        this.archiveReader = (key, allowCache) -> storageRouter.route(key).get(key);
        this.aiResourcePersistService = aiResourcePersistService;
        this.aiResourceVersionPersistService = aiResourceVersionPersistService;
        this.publishPipelineExecutor = publishPipelineExecutor;
        this.manifestService = manifestService;
        this.resourceManager = resourceManager;
        this.draftModeRouter =
            draftModeRouter != null ? draftModeRouter : SkillDraftModeRouter.createDefault();
        this.modelExtension =
            modelExtension != null ? modelExtension : SkillModelExtension.DEFAULT;
        this.governanceExtension = governanceExtension != null ? governanceExtension
            : SkillDraftGovernanceExtension.NOOP;
        this.runtimeQueryExtension = runtimeQueryExtension != null ? runtimeQueryExtension
            : SkillRuntimeQueryExtension.NOOP;
        this.draftSupport = new DefaultSkillDraftSupport();
    }
    
    @Autowired(required = false)
    void setProviderRouter(AiResourceStorageProviderRouter providerRouter) {
        if (providerRouter != null) {
            this.providerRouter = providerRouter;
        }
    }
    
    @Autowired(required = false)
    void setArchiveReader(SkillArchiveContentReader archiveReader) {
        if (archiveReader != null) {
            this.archiveReader = archiveReader;
        }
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
     * <p>Flow: parse ZIP -> validate name -> resolve version -> check existing meta -> dispatch
     * to the active draft mode handler.</p>
     */
    @Override
    public String uploadSkillFromZip(SkillUploadRequest request) throws NacosException {
        Skill skill = SkillZipParser.parseSkillFromZip(request.getZipBytes(),
            request.getNamespaceId());
        if (skill == null || StringUtils.isBlank(skill.getName())) {
            throw new NacosApiException(NacosException.INVALID_PARAM, ErrorCode.PARAMETER_MISSING,
                "Skill name is required");
        }
        String targetVersion =
            governanceExtension.sanitizeUploadTargetVersion(request.getTargetVersion());
        List<SkillUploadVersionCandidate> uploadVersions =
            resolveUploadVersionCandidates(skill, targetVersion);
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
                failed.setPrecheckCode(SkillUploadPrecheckResult.PRECHECK_CODE_INVALID_SKILL);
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
        AiResource meta = resourceManager.findMeta(namespaceId, name, RESOURCE_TYPE_SKILL);
        checkSkillNameForWrite(name, meta);
        List<SkillUploadVersionCandidate> uploadVersions =
            resolveUploadVersionCandidates(skill, null);
        SkillUploadVersionCandidate parsedVersion =
            resolvePrimaryUploadVersionCandidate(uploadVersions);
        
        if (meta == null) {
            SkillDraftModeContext modeContext =
                SkillDraftModeContext.of(namespaceId, name, null, null);
            SkillDraftMode mode = draftModeRouter.resolveMode(modeContext);
            SkillUploadPrecheckResult result = modelExtension
                .createUploadPrecheckResult(namespaceId, name, null, null, mode);
            result.setNamespaceId(namespaceId);
            result.setEntryPath(entryPath);
            result.setSkillName(name);
            result.setParsedVersion(parsedVersion.resolveDisplayVersion(null));
            result.setExists(false);
            modelExtension.decorateUploadPrecheckResult(result, namespaceId, name, null, null, mode,
                resourceManager);
            SkillPrecheckContext precheckContext = new SkillPrecheckContext(namespaceId, name,
                entryPath, skill, null, null, uploadVersions, parsedVersion, mode, result);
            return draftModeRouter.getHandler(mode).precheckUpload(precheckContext, draftSupport);
        }
        
        try {
            checkWritableUploadResource(meta);
        } catch (NacosException e) {
            if (e.getErrCode() != NacosException.NO_RIGHT) {
                throw e;
            }
            SkillUploadPrecheckResult denied = modelExtension
                .createUploadPrecheckResult(namespaceId, name, meta, null, null);
            denied.setNamespaceId(namespaceId);
            denied.setEntryPath(entryPath);
            denied.setSkillName(name);
            denied.setParsedVersion(parsedVersion.resolveDisplayVersion(null));
            denied.setExists(true);
            denied.setOwner(meta.getOwner());
            denied.setPrecheckCode(SkillUploadPrecheckResult.PRECHECK_CODE_NO_PERMISSION);
            return denied;
        }
        
        ResourceVersionInfo info = AiResourceManager.requireVersionInfo(meta);
        SkillDraftModeContext modeContext =
            SkillDraftModeContext.of(namespaceId, name, info, meta.getExt());
        SkillDraftMode mode = draftModeRouter.resolveMode(modeContext);
        SkillUploadPrecheckResult result = modelExtension
            .createUploadPrecheckResult(namespaceId, name, meta, info, mode);
        result.setNamespaceId(namespaceId);
        result.setEntryPath(entryPath);
        result.setSkillName(name);
        result.setParsedVersion(parsedVersion.resolveDisplayVersion(null));
        result.setExists(true);
        result.setOwner(meta.getOwner());
        modelExtension.decorateUploadPrecheckResult(result, namespaceId, name, meta, info, mode,
            resourceManager);
        SkillPrecheckContext precheckContext = new SkillPrecheckContext(namespaceId, name,
            entryPath, skill, meta, info, uploadVersions, parsedVersion, mode, result);
        return draftModeRouter.getHandler(mode).precheckUpload(precheckContext, draftSupport);
    }
    
    /**
     * Batch upload multiple skills from a single zip archive using best-effort strategy.
     */
    @Override
    public BatchUploadResult batchUploadSkillsFromZip(String namespaceId, byte[] zipBytes,
        boolean overwrite) throws NacosException {
        SkillZipParser.MultiSkillParseResult parseResult =
            SkillZipParser.parseMultipleSkillsFromZip(zipBytes, namespaceId);
        BatchUploadResult result = new BatchUploadResult();
        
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
                List<SkillUploadVersionCandidate> uploadVersions =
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
                    skillName != null ? skillName : "unknown", resolveBatchUploadErrorCode(e),
                    resolveBatchUploadErrorMessage(e), owner));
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
     * Core logic for uploading a single skill: filter/validate candidates, check meta and write
     * permissions, and dispatch to the active draft mode handler.
     */
    private String doUploadSingleSkill(String namespaceId, Skill skill,
        List<SkillUploadVersionCandidate> uploadVersions, boolean overwrite,
        String uploadAction, String commitMsg, boolean autoPublishIfNew) throws NacosException {
        String name = skill.getName();
        List<SkillUploadVersionCandidate> effectiveVersions =
            new ArrayList<>(uploadVersions.size());
        for (SkillUploadVersionCandidate candidate : uploadVersions) {
            if (governanceExtension.shouldSkipUploadVersionCandidate(candidate.getRawVersion())) {
                continue;
            }
            effectiveVersions.add(candidate);
        }
        for (SkillUploadVersionCandidate candidate : effectiveVersions) {
            governanceExtension.validateExternalVersion(candidate.getRawVersion());
        }
        AiResource meta = resourceManager.findMeta(namespaceId, name, RESOURCE_TYPE_SKILL);
        checkSkillNameForWrite(name, meta);
        if (meta != null) {
            checkWritableUploadResource(meta);
        }
        ResourceVersionInfo info = meta == null ? null : AiResourceManager.requireVersionInfo(meta);
        SkillDraftModeContext modeContext = SkillDraftModeContext.of(namespaceId, name, info,
            meta == null ? null : meta.getExt());
        SkillUploadContext uploadContext = new SkillUploadContext(namespaceId, skill, meta, info,
            effectiveVersions, overwrite, uploadAction, commitMsg, autoPublishIfNew);
        return draftModeRouter.resolvePackageHandler(modeContext)
            .uploadSkill(uploadContext, draftSupport);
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
        Skill skill = SkillZipParser.parseSkillFromZip(zipBytes, namespaceId);
        if (skill == null || StringUtils.isBlank(skill.getName())) {
            throw new NacosApiException(NacosException.INVALID_PARAM, ErrorCode.PARAMETER_MISSING,
                "Skill name is required");
        }
        String skillName = skill.getName();
        if (resourceManager.findMeta(namespaceId, skillName, RESOURCE_TYPE_SKILL) != null) {
            LOGGER.info("Skip built-in skill bootstrap because skill already exists: {}",
                skillName);
            return;
        }
        
        checkSkillNameForWrite(skillName, null);
        String version = resolveFinalUploadVersion(namespaceId, skillName,
            resolveUploadVersion(skill.getSkillMd(), null, null));
        normalizeFrontmatter(skill, skillName, version, true);
        requireSameSkillName(skillName, skill.getName());
        String provider = resolveSkillStorageProvider();
        List<String> files = writeSkillToStorage(namespaceId, skill, version, provider);
        
        String storageJson = buildStorageJson(namespaceId, skill, version, files,
            SkillContentDigestUtils.computeContentMd5(skill), provider, skill.getSkillMd());
        resourceManager.insertBootstrapMeta(namespaceId, skillName, RESOURCE_TYPE_SKILL,
            skill.getDescription(), null, DEFAULT_AUTHOR, from, version, storageJson);
        
        SkillIndexManifest manifest = modelExtension.createManifest();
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
    
    private String resolveUploadVersion(String skillMd, byte[] zipBytes, String targetVersion)
        throws NacosApiException {
        return resolveStrictUploadVersionCandidate(skillMd, zipBytes, targetVersion).getVersion();
    }
    
    private SkillUploadVersionCandidate resolveStrictUploadVersionCandidate(String skillMd,
        byte[] zipBytes, String targetVersion) throws NacosApiException {
        String versionFromSkillMd = resolveVersionFromSkillMd(skillMd);
        if (StringUtils.isNotBlank(versionFromSkillMd)) {
            return new SkillUploadVersionCandidate(
                validateUploadVersionFormat(versionFromSkillMd, "SKILL.md frontmatter"),
                "SKILL.md frontmatter");
        }
        String versionFromMetaJson = SkillZipParser.resolveVersionFromZip(zipBytes);
        if (StringUtils.isNotBlank(versionFromMetaJson)) {
            return new SkillUploadVersionCandidate(
                validateUploadVersionFormat(versionFromMetaJson, "_meta.json"), "_meta.json");
        }
        if (StringUtils.isNotBlank(targetVersion)) {
            return new SkillUploadVersionCandidate(
                validateUploadVersionFormat(targetVersion.trim(), "targetVersion parameter"),
                "targetVersion parameter");
        }
        return new SkillUploadVersionCandidate(DEFAULT_INITIAL_UPLOAD_VERSION, "default");
    }
    
    private List<SkillUploadVersionCandidate> resolveUploadVersionCandidates(Skill skill,
        String targetVersion) {
        List<SkillUploadVersionCandidate> candidates = new ArrayList<>(4);
        Map<String, String> yaml =
            SkillZipParser.parseYamlFrontMatterFromMarkdown(skill.getSkillMd());
        if (yaml != null) {
            addUploadVersionCandidate(candidates, yaml.get("version"), "SKILL.md version");
            addUploadVersionCandidate(candidates, yaml.get("metadata.version"),
                "SKILL.md metadata.version");
        }
        addUploadVersionCandidate(candidates, resolveVersionFromSkillMetaJson(skill), "_meta.json");
        addUploadVersionCandidate(candidates, targetVersion, "targetVersion parameter");
        return candidates;
    }
    
    private static void addUploadVersionCandidate(List<SkillUploadVersionCandidate> candidates,
        String version, String source) {
        if (StringUtils.isNotBlank(version)) {
            candidates.add(buildLenientUploadVersionCandidate(version, source));
        }
    }
    
    private static SkillUploadVersionCandidate resolvePrimaryUploadVersionCandidate(
        List<SkillUploadVersionCandidate> candidates) {
        return candidates.isEmpty() ? SkillUploadVersionCandidate.empty() : candidates.get(0);
    }
    
    private static SkillUploadVersionCandidate resolveFirstAvailableUploadVersionCandidate(
        List<SkillUploadVersionCandidate> candidates, List<String> existingVersions,
        String editingVersion) {
        for (SkillUploadVersionCandidate candidate : candidates) {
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
        return SkillUploadVersionCandidate.empty();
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
    
    private static SkillUploadVersionCandidate buildLenientUploadVersionCandidate(String version,
        String source) {
        String candidate = StringUtils.trim(version);
        if (VersionUtils.isSupportedVersionFormat(candidate)) {
            return new SkillUploadVersionCandidate(candidate, source);
        }
        String normalizedVersion = normalizeShortSemverVersion(candidate);
        if (normalizedVersion != null) {
            return SkillUploadVersionCandidate.normalized(normalizedVersion, source, candidate);
        }
        return SkillUploadVersionCandidate.invalid(candidate, source);
    }
    
    private static String normalizeShortSemverVersion(String version) {
        if (StringUtils.isBlank(version)
            || !SHORT_SEMVER_VERSION_PATTERN.matcher(version).matches()) {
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
        if (candidateExists) {
            return VersionUtils.nextSemverPatch(maxSemver == null ? candidateVersion : maxSemver);
        }
        if (maxSemver != null
            && VersionUtils.compareSemverVersion(candidateVersion, maxSemver) == 0) {
            return VersionUtils.nextSemverPatch(maxSemver);
        }
        return candidateVersion;
    }
    
    private String resolveUploadTargetVersion(String namespaceId, String skillName, AiResource meta,
        List<SkillUploadVersionCandidate> uploadVersions) throws NacosException {
        if (meta == null) {
            SkillUploadVersionCandidate uploadVersion = resolveFirstAvailableUploadVersionCandidate(
                uploadVersions, Collections.emptyList(), null);
            return resolveNewUploadVersion(uploadVersion);
        }
        ResourceVersionInfo info = AiResourceManager.requireVersionInfo(meta);
        String editing = info.getEditingVersion();
        List<String> existingVersions =
            resourceManager.listExistingVersions(namespaceId, skillName, RESOURCE_TYPE_SKILL);
        SkillUploadVersionCandidate uploadVersion = resolveFirstAvailableUploadVersionCandidate(
            uploadVersions, existingVersions, editing);
        if (uploadVersion.hasValidVersion()) {
            return uploadVersion.getVersion();
        }
        if (StringUtils.isNotBlank(editing)) {
            return editing;
        }
        return resolveNextDraftVersion(existingVersions);
    }
    
    private String resolveNewUploadVersion(SkillUploadVersionCandidate uploadVersion) {
        return uploadVersion.hasValidVersion() ? uploadVersion.getVersion()
            : DEFAULT_INITIAL_UPLOAD_VERSION;
    }
    
    private String resolvePrecheckTargetVersion(SkillUploadVersionCandidate uploadVersion,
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
    
    private String resolveSpecifiedDraftVersion(String namespaceId, String skillName,
        String targetVersion, String basedOnVersion, String baseVersion) throws NacosException {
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
                        + baseVersion + ", targetVersion=" + candidate);
            }
        }
        return candidate;
    }
    
    /**
     * Get skill detail metadata including all version summaries, labels, and online count.
     */
    @Override
    public SkillMeta getSkillDetail(String namespaceId, String skillName) throws NacosException {
        AiResource meta = resourceManager.findMeta(namespaceId, skillName, RESOURCE_TYPE_SKILL);
        if (meta == null) {
            throw new NacosApiException(NacosException.NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND,
                "Skill not found: " + skillName);
        }
        resourceManager.ensureReadableOrNotFound(meta, "Skill not found: " + skillName);
        ResourceVersionInfo versionInfo = AiResourceManager.requireVersionInfo(meta);
        SkillDraftMode mode = draftModeRouter.resolveMode(
            SkillDraftModeContext.of(namespaceId, skillName, versionInfo, meta.getExt()));
        
        Page<AiResourceVersion> versionPage = resourceManager.listVersions(namespaceId, skillName,
            RESOURCE_TYPE_SKILL, null, 1, 200);
        List<SkillMeta.SkillVersionSummary> versionSummaries = new ArrayList<>();
        if (versionPage != null && versionPage.getPageItems() != null) {
            for (AiResourceVersion v : versionPage.getPageItems()) {
                if (v == null) {
                    continue;
                }
                SkillMeta.SkillVersionSummary summary =
                    modelExtension.createSkillVersionSummary(v, mode);
                summary.setVersion(v.getVersion());
                summary.setStatus(v.getStatus());
                summary.setAuthor(v.getAuthor());
                summary.setCommitMsg(v.getDesc());
                summary.setCreateTime(v.getGmtCreate() == null ? null : v.getGmtCreate().getTime());
                summary.setUpdateTime(
                    v.getGmtModified() == null ? null : v.getGmtModified().getTime());
                summary.setPublishPipelineInfo(v.getPublishPipelineInfo());
                summary.setDownloadCount(v.getDownloadCount());
                modelExtension.decorateSkillVersionSummary(summary, v, mode);
                versionSummaries.add(summary);
            }
        }
        
        SkillMeta detail = modelExtension.createSkillMeta(meta, versionInfo, mode);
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
        modelExtension.decorateSkillMeta(detail, meta, versionInfo, mode);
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
        ResourceVersionInfo versionInfo = AiResourceManager.requireVersionInfo(meta);
        String resolvedVersion = draftModeRouter.resolveReadVersionResolver(
            SkillDraftModeContext.of(namespaceId, skillName, versionInfo,
                meta.getExt()))
            .resolveReadVersion(version, versionInfo);
        if (StringUtils.isBlank(resolvedVersion)) {
            throw new NacosApiException(NacosException.INVALID_PARAM, ErrorCode.PARAMETER_MISSING,
                "Version is required for skill version detail");
        }
        AiResourceVersion versionRow = resourceManager.findVersion(namespaceId, skillName,
            RESOURCE_TYPE_SKILL, resolvedVersion);
        if (versionRow == null) {
            throw new NacosApiException(NacosException.NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND,
                "Skill version not found: " + skillName + "@" + resolvedVersion);
        }
        return loadSkillFromStorage(namespaceId, skillName, resolvedVersion,
            versionRow.getStorage());
    }
    
    /**
     * Download a specific skill version (same as getVersionDetail but also publishes a download
     * event for metrics).
     */
    @Override
    public Skill downloadSkillVersion(String namespaceId, String skillName, String version)
        throws NacosException {
        Skill skill = getSkillVersionDetail(namespaceId, skillName, version);
        AiResource meta = resourceManager.requireMeta(namespaceId, skillName, RESOURCE_TYPE_SKILL);
        ResourceVersionInfo versionInfo = AiResourceManager.requireVersionInfo(meta);
        String resolvedVersion = draftModeRouter.resolveReadVersionResolver(
            SkillDraftModeContext.of(namespaceId, skillName, versionInfo,
                meta.getExt()))
            .resolveReadVersion(version, versionInfo);
        NotifyCenter.publishEvent(
            new SkillDownloadEvent(namespaceId, skillName, RESOURCE_TYPE_SKILL,
                resolvedVersion));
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
        
        manifestService.delete(namespaceId, skillName);
        resourceManager.deleteResourceWithVersions(namespaceId, skillName, RESOURCE_TYPE_SKILL,
            v -> deleteStoredSkillVersion(namespaceId, skillName, v.getVersion(),
                v.getStorage()));
        scheduleSkillIndexMaintenance(namespaceId, skillName);
    }
    
    @Override
    public Page<SkillSummary> listSkills(String namespaceId, String skillName, String search,
        int pageNo, int pageSize) throws NacosException {
        return listSkills(namespaceId, skillName, search, null, pageNo, pageSize);
    }
    
    @Override
    public Page<SkillSummary> listSkills(String namespaceId, String skillName, String search,
        String orderBy, int pageNo, int pageSize) throws NacosException {
        return listSkills(namespaceId, skillName, search, orderBy, null, null, pageNo, pageSize);
    }
    
    /**
     * List skills with optional name filter, ordering, owner/scope/bizTag filter, and pagination.
     * Supports both accurate and fuzzy name matching.
     */
    @Override
    public Page<SkillSummary> listSkills(String namespaceId, String skillName, String search,
        String orderBy, String owner, String scope, String bizTag, int pageNo, int pageSize)
        throws NacosException {
        String nameLike = null;
        if (StringUtils.isNotBlank(skillName)) {
            if (Skills.SEARCH_ACCURATE.equalsIgnoreCase(search)) {
                nameLike = skillName;
            } else {
                nameLike = resourceManager.generateLikeArgument(
                    Constants.ALL_PATTERN + skillName + Constants.ALL_PATTERN);
            }
        }
        
        String bizTagsLike = StringUtils.isBlank(bizTag) ? null
            : resourceManager.generateLikeArgument(
                Constants.ALL_PATTERN + bizTag + Constants.ALL_PATTERN);
        QueryCondition queryCondition = resourceManager.buildQueryCondition(namespaceId,
            RESOURCE_TYPE_SKILL, nameLike, bizTagsLike, scope, owner,
            VisibilityConstants.ACTION_READ);
        queryCondition.setOrderBy(orderBy);
        if (queryCondition.isAlwaysEmpty()) {
            return AiResourceManager.buildEmptyPage(pageNo);
        }
        Page<AiResource> metaPage = resourceManager.listMeta(queryCondition, pageNo, pageSize);
        List<AiResource> filtered =
            metaPage == null || metaPage.getPageItems() == null ? new ArrayList<>()
                : metaPage.getPageItems();
        List<SkillSummary> items = new ArrayList<>();
        for (AiResource meta : filtered) {
            if (meta == null) {
                continue;
            }
            ResourceVersionInfo versionInfo =
                AiResourceManager.parseVersionInfo(meta.getVersionInfo());
            SkillDraftMode mode = draftModeRouter.resolveMode(
                SkillDraftModeContext.of(namespaceId, meta.getName(), versionInfo,
                    meta.getExt()));
            SkillSummary item = modelExtension.createSkillSummary(meta, versionInfo, mode);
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
            if (versionInfo != null) {
                item.setLabels(versionInfo.getLabels());
                item.setEditingVersion(versionInfo.getEditingVersion());
                item.setReviewingVersion(versionInfo.getReviewingVersion());
                item.setOnlineCnt(versionInfo.getOnlineCnt());
            }
            modelExtension.decorateSkillSummary(item, meta, versionInfo, mode);
            items.add(item);
        }
        
        return AiResourceManager.buildPageResult(items, metaPage, pageNo);
    }
    
    /**
     * Create a new draft version for an existing or brand-new skill.
     */
    @Override
    public String createDraft(String namespaceId, String name, String basedOnVersion,
        String targetVersion, Skill initialContent, String commitMsg) throws NacosException {
        governanceExtension.validateExternalVersion(basedOnVersion);
        AiResource meta = resourceManager.findMeta(namespaceId, name, RESOURCE_TYPE_SKILL);
        if (initialContent != null) {
            requireSameSkillName(name, initialContent.getName());
        }
        ResourceVersionInfo info = meta == null ? null : AiResourceManager.requireVersionInfo(meta);
        SkillDraftModeContext modeContext = SkillDraftModeContext.of(namespaceId, name, info,
            meta == null ? null : meta.getExt());
        SkillCreateDraftContext createContext = new SkillCreateDraftContext(namespaceId, name,
            basedOnVersion, targetVersion, initialContent, commitMsg, meta, info);
        return draftModeRouter.resolveUpdateHandler(modeContext)
            .createDraft(createContext, draftSupport);
    }
    
    /**
     * Update the content of an existing editing draft.
     */
    @Override
    public void updateDraft(String namespaceId, Skill draftSkill, String commitMsg)
        throws NacosException {
        if (draftSkill == null || StringUtils.isBlank(draftSkill.getName())) {
            throw new NacosApiException(NacosException.INVALID_PARAM, ErrorCode.PARAMETER_MISSING,
                "Skill name is required");
        }
        if (StringUtils.isBlank(draftSkill.getDescription())) {
            throw new NacosApiException(NacosException.INVALID_PARAM, ErrorCode.PARAMETER_MISSING,
                "Skill description is required");
        }
        SkillRequestUtil.validateSkillMarkdownBody("skillMd", draftSkill.getSkillMd());
        String name = draftSkill.getName();
        AiResource meta = resourceManager.requireMeta(namespaceId, name, RESOURCE_TYPE_SKILL);
        VisibilityHelper.checkWritableResource(meta);
        requireSameSkillName(meta.getName(), name);
        ResourceVersionInfo info = AiResourceManager.requireVersionInfo(meta);
        SkillDraftModeContext modeContext =
            SkillDraftModeContext.of(namespaceId, name, info, meta.getExt());
        SkillUpdateDraftContext updateContext = new SkillUpdateDraftContext(namespaceId,
            draftSkill, commitMsg, meta, info);
        draftModeRouter.resolveUpdateHandler(modeContext).updateDraft(updateContext, draftSupport);
    }
    
    /**
     * Delete the current editing draft if permitted by the active draft mode.
     */
    @Override
    public void deleteDraft(String namespaceId, String name) throws NacosException {
        AiResource meta = resourceManager.findMeta(namespaceId, name, RESOURCE_TYPE_SKILL);
        ResourceVersionInfo info = meta == null ? null : AiResourceManager.requireVersionInfo(meta);
        SkillDraftModeContext modeContext = SkillDraftModeContext.of(namespaceId, name, info,
            meta == null ? null : meta.getExt());
        SkillDraftContext deleteContext = new SkillDraftContext(namespaceId, name, meta, info);
        draftModeRouter.resolveUpdateHandler(modeContext).deleteDraft(deleteContext, draftSupport);
    }
    
    /**
     * Submit a draft or reviewed version for review and publish.
     */
    @Override
    public String submit(String namespaceId, String name, String version) throws NacosException {
        AiResource meta = resourceManager.requireMeta(namespaceId, name, RESOURCE_TYPE_SKILL);
        VisibilityHelper.checkWritableResource(meta);
        ResourceVersionInfo info = AiResourceManager.requireVersionInfo(meta);
        SkillDraftModeContext modeContext =
            SkillDraftModeContext.of(namespaceId, name, info, meta.getExt());
        SkillVersionDraftContext submitContext =
            new SkillVersionDraftContext(namespaceId, name, version, meta, info);
        return draftModeRouter.resolveManageHandler(modeContext)
            .submit(submitContext, draftSupport);
    }
    
    /**
     * Publish a version: update version status to online and write the version into the index
     * manifest.
     */
    @Override
    public void publish(String namespaceId, String name, String version, String commitMsg)
        throws NacosException {
        executePublish(namespaceId, name, version, false, commitMsg);
    }
    
    /**
     * Force-publish a draft, reviewing, or reviewed version. Same manifest update as
     * {@link #publish}.
     */
    @Override
    public void forcePublish(String namespaceId, String name, String version, String commitMsg)
        throws NacosException {
        executePublish(namespaceId, name, version, true, commitMsg);
    }
    
    private void executePublish(String namespaceId, String name, String version, boolean force,
        String commitMsg) throws NacosException {
        AiResource meta = resourceManager.requireMeta(namespaceId, name, RESOURCE_TYPE_SKILL);
        VisibilityHelper.checkWritableResource(meta);
        ResourceVersionInfo info = AiResourceManager.requireVersionInfo(meta);
        SkillDraftModeContext modeContext =
            SkillDraftModeContext.of(namespaceId, name, info, meta.getExt());
        SkillPublishContext publishContext =
            new SkillPublishContext(namespaceId, name, version, force, commitMsg, meta, info);
        draftModeRouter.resolveManageHandler(modeContext).publish(publishContext, draftSupport);
    }
    
    @Override
    public void redraft(String namespaceId, String name, String version) throws NacosException {
        AiResource meta = resourceManager.requireMeta(namespaceId, name, RESOURCE_TYPE_SKILL);
        ResourceVersionInfo info = AiResourceManager.requireVersionInfo(meta);
        SkillDraftModeContext modeContext =
            SkillDraftModeContext.of(namespaceId, name, info, meta.getExt());
        SkillVersionDraftContext redraftContext =
            new SkillVersionDraftContext(namespaceId, name, version, meta, info);
        draftModeRouter.resolveManageHandler(modeContext).redraft(redraftContext, draftSupport);
    }
    
    /**
     * Update custom version labels for a skill. Syncs both meta versionInfo and index manifest.
     */
    @Override
    public void updateLabels(String namespaceId, String name, Map<String, String> labels)
        throws NacosException {
        AiResource meta = resourceManager.requireMeta(namespaceId, name, RESOURCE_TYPE_SKILL);
        Map<String, String> existingLabels = AiResourceManager.requireVersionInfo(meta).getLabels();
        governanceExtension.validateLabels(existingLabels, labels);
        Map<String, String> effectiveLabels =
            resourceManager.validateAndUpdateLabels(namespaceId, name, RESOURCE_TYPE_SKILL,
                labels);
        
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
     */
    @Override
    public void changeOnlineStatus(String namespaceId, String name, String scope, String version,
        boolean online) throws NacosException {
        governanceExtension.validateExternalVersion(version);
        boolean explicitSkillScope = SCOPE_SKILL.equalsIgnoreCase(scope);
        if (!explicitSkillScope && StringUtils.isNotBlank(scope) && StringUtils.isBlank(version)) {
            throw new NacosApiException(NacosException.INVALID_PARAM, ErrorCode.PARAMETER_MISSING,
                "Request parameter `version` is required when `scope` is not `" + SCOPE_SKILL
                    + "`.");
        }
        AiResource meta = resourceManager.requireMeta(namespaceId, name, RESOURCE_TYPE_SKILL);
        VisibilityHelper.checkWritableResource(meta);
        ResourceVersionInfo info = AiResourceManager.requireVersionInfo(meta);
        
        boolean skillScope = explicitSkillScope || StringUtils.isBlank(version);
        if (skillScope) {
            resourceManager.metaEnableDisable(namespaceId, meta, online);
            if (online) {
                refreshSkillIndexManifest(namespaceId, name);
                scheduleSkillIndexMaintenance(namespaceId, name);
            } else {
                manifestService.delete(namespaceId, name);
                scheduleSkillIndexMaintenance(namespaceId, name);
            }
            return;
        }
        
        String lastOfflineDescription = null;
        if (!online) {
            AiResourceVersion source = resourceManager.findVersion(namespaceId, name,
                RESOURCE_TYPE_SKILL, version);
            if (source != null
                && AiResourceConstants.VERSION_STATUS_ONLINE.equalsIgnoreCase(
                    source.getStatus())) {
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
            List<String> files = parseStorageFiles(v.getStorage());
            if (files != null && !files.isEmpty()) {
                SkillIndexManifest manifest = manifestService.loadForUpdate(namespaceId, name);
                manifest.getVersions().put(version, files);
                manifest.setLabels(new LinkedHashMap<>(info.getLabels()));
                manifestService.write(namespaceId, name, manifest);
                scheduleSkillIndexMaintenance(namespaceId, name);
            }
        } else {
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
    
    /**
     * Query a skill for client consumption. Resolves the target version via explicit version,
     * label, or manifest, loads the skill content from the version's persisted storage descriptor,
     * and publishes a download event.
     */
    @Override
    public Skill querySkill(String namespaceId, String name, String version, String label)
        throws NacosException {
        return querySkill(namespaceId, name, version, label, null);
    }
    
    @Override
    public Skill querySkill(String namespaceId, String name, String version, String label,
        AiResourceVersion versionRow) throws NacosException {
        runtimeQueryExtension.validateQueryVersion(version);
        AiResource meta = resourceManager.findMeta(namespaceId, name, RESOURCE_TYPE_SKILL);
        if (meta == null) {
            throw new NacosApiException(NacosException.NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND,
                "Skill not found: " + name);
        }
        resourceManager.ensureReadableOrNotFound(meta, "Skill not found: " + name);
        if (StringUtils.isBlank(version)) {
            Skill directSkill = runtimeQueryExtension.loadDirectIfApplicable(namespaceId, name,
                version, label, meta, draftSupport);
            if (directSkill != null) {
                return directSkill;
            }
        }
        
        SkillIndexManifest manifest = manifestService.query(namespaceId, name);
        if (manifest == null) {
            throw new NacosApiException(NacosException.NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND,
                "Skill not found: " + name);
        }
        
        String resolved = StringUtils.isBlank(version)
            ? runtimeQueryExtension.resolveManifestVersion(manifest, version, label) : null;
        if (StringUtils.isBlank(resolved)) {
            resolved = SkillIndexManifestService.resolveVersion(manifest, version, label);
        }
        if (StringUtils.isBlank(resolved)) {
            throw new NacosApiException(NacosException.NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND,
                "Skill version not found: " + name);
        }
        
        boolean extensionEntry =
            runtimeQueryExtension.isQueryableManifestExtension(manifest, resolved);
        List<String> files = extensionEntry || manifest.getVersions() == null ? null
            : manifest.getVersions().get(resolved);
        if (!extensionEntry && (files == null || files.isEmpty())) {
            throw new NacosApiException(NacosException.NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND,
                "Skill version not found: " + name + "@" + resolved);
        }
        AiResourceVersion resolvedVersionRow = versionRow;
        if (resolvedVersionRow == null || !resolved.equals(resolvedVersionRow.getVersion())) {
            resolvedVersionRow = resourceManager.findVersion(namespaceId, name,
                RESOURCE_TYPE_SKILL, resolved);
        }
        if (resolvedVersionRow == null) {
            throw new NacosApiException(NacosException.NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND,
                "Skill version not found: " + name + "@" + resolved);
        }
        
        Skill skill = loadSkillFromStorage(namespaceId, name, resolved,
            resolvedVersionRow.getStorage());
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
    
    private void publishApprovedBySystem(String namespaceId, String name, String version)
        throws NacosException {
        AiResourceVersion v =
            resourceManager.doSystemPublish(namespaceId, name, RESOURCE_TYPE_SKILL, version,
                true);
        updateFormalVersionManifest(namespaceId, name, version, v);
    }
    
    private void updateFormalVersionManifest(String namespaceId, String name, String version,
        AiResourceVersion published) throws NacosException {
        if (published == null) {
            throw new NacosApiException(NacosException.SERVER_ERROR, ErrorCode.SERVER_ERROR,
                "Published skill version row is missing: " + name + "@" + version);
        }
        SkillIndexManifest manifest = manifestService.loadForUpdate(namespaceId, name);
        manifest.getVersions().put(version, parseStorageFiles(published.getStorage()));
        manifest.getLabels().put(AiResourceConstants.LABEL_LATEST, version);
        manifestService.write(namespaceId, name, manifest);
        refreshFrontMatter(namespaceId, name, null);
        scheduleSkillIndexMaintenance(namespaceId, name);
    }
    
    private void scheduleSkillIndexMaintenance(String namespaceId, String name) {
        resourceIndexMaintenanceService.schedule(namespaceId, RESOURCE_TYPE_SKILL, name);
    }
    
    private void normalizeFrontmatter(Skill skill, String authoritativeName,
        String resolvedVersion, boolean isFirstCreate) {
        if (!governanceExtension.normalizeFrontmatter(skill, authoritativeName, resolvedVersion,
            isFirstCreate)) {
            SkillRequestUtil.normalizeSkillFrontmatter(skill, authoritativeName, resolvedVersion,
                isFirstCreate);
        }
    }
    
    private static String resolveSkillStorageProvider() {
        return AiResourceStorageUtils.resolveProvider(Skills.SKILL_STORAGE_PROVIDER_CONFIG_KEY,
            STORAGE_PROVIDER_NACOS_CONFIG);
    }
    
    /**
     * Build the version descriptor using the same paths and normalized metadata as the stored files.
     *
     * @param contentMd5 published content MD5; may be {@code null} or blank when the caller does not
     *                   yet need to persist the listener-related fingerprint
     */
    private static String buildStorageJson(String namespaceId, Skill skill, String version,
        List<String> files, String contentMd5, String provider, String skillMd) {
        return JacksonUtils.toJson(buildStorageDescriptor(namespaceId, skill, version, files,
            contentMd5, provider, skillMd));
    }
    
    private static Map<String, Object> buildStorageDescriptor(String namespaceId, Skill skill,
        String version, List<String> files, String contentMd5, String provider, String skillMd) {
        Map<String, Object> json = new LinkedHashMap<>(8);
        json.put("provider", provider);
        json.put("scope", namespaceId + ":" + skill.getName() + ":" + version);
        json.put("files", files);
        Map<String, Map<String, Object>> byPath = new LinkedHashMap<>();
        if (skill.getResource() != null) {
            for (SkillResource resource : skill.getResource().values()) {
                if (resource != null && !CollectionUtils.isMapEmpty(resource.getMetadata())) {
                    byPath.put(buildResourceFilePath(resource), resource.getMetadata());
                }
            }
        }
        json.put(RESOURCE_METADATA, byPath);
        json.put(FRONT_MATTER, SkillZipParser.parseYamlFrontMatterFromMarkdown(skillMd));
        if (StringUtils.isNotBlank(contentMd5)) {
            json.put(Constants.Skills.STORAGE_KEY_CONTENT_MD5, contentMd5);
        }
        return json;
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
    private static List<String> parseStorageFiles(String storageJson) {
        return storageFiles(parseMetadata(storageJson));
    }
    
    @SuppressWarnings("unchecked")
    private static List<String> storageFiles(Map<String, Object> descriptor) {
        Object files = descriptor.get("files");
        return files instanceof List ? (List<String>) files : null;
    }
    
    /**
     * Return null only for legacy descriptors. An empty map still disables file name inference.
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Map<String, Object>> storageResourceMetadata(
        Map<String, Object> descriptor) throws NacosException {
        if (!descriptor.containsKey(RESOURCE_METADATA)) {
            return null;
        }
        if (!(descriptor.get(RESOURCE_METADATA) instanceof Map<?, ?> byPath)) {
            throw new NacosException(NacosException.SERVER_ERROR, "Invalid Skill resourceMetadata");
        }
        for (Map.Entry<?, ?> entry : byPath.entrySet()) {
            if (!(entry.getValue() instanceof Map<?, ?>)) {
                throw new NacosException(NacosException.SERVER_ERROR,
                    "Invalid Skill resource metadata for " + entry.getKey());
            }
        }
        return (Map<String, Map<String, Object>>) byPath;
    }
    
    private static String parseStorageProvider(String storageJson) {
        return storageProvider(parseMetadata(storageJson));
    }
    
    private static String storageProvider(Map<String, Object> descriptor) {
        Object provider = descriptor.get("provider");
        if (provider instanceof String && StringUtils.isNotBlank((String) provider)) {
            return ((String) provider).trim();
        }
        return STORAGE_PROVIDER_NACOS_CONFIG;
    }
    
    /**
     * Refresh skill index manifest from current DB state (used when skill is re-enabled).
     * Rebuilds manifest with all online versions, labels from meta, and any runtime query
     * extension entries. Best-effort: failures are logged but not propagated.
     */
    private void refreshSkillIndexManifest(String namespaceId, String name) {
        try {
            AiResource meta = resourceManager.findMeta(namespaceId, name, RESOURCE_TYPE_SKILL);
            if (meta == null) {
                return;
            }
            if (!AiResourceConstants.META_STATUS_ENABLE.equalsIgnoreCase(meta.getStatus())) {
                return;
            }
            ResourceVersionInfo vInfo = AiResourceManager.parseVersionInfo(meta.getVersionInfo());
            
            SkillIndexManifest manifest = modelExtension.createManifest();
            manifest.setLabels(vInfo != null && vInfo.getLabels() != null
                ? new HashMap<>(vInfo.getLabels()) : new HashMap<>(4));
            manifest.setVersions(new HashMap<>(4));
            
            for (int pageNo = 1;; pageNo++) {
                Page<AiResourceVersion> versionPage = resourceManager.listVersions(namespaceId,
                    name, RESOURCE_TYPE_SKILL, AiResourceConstants.VERSION_STATUS_ONLINE, pageNo,
                    200);
                if (versionPage == null || versionPage.getPageItems() == null
                    || versionPage.getPageItems().isEmpty()) {
                    break;
                }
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
                if (versionPage.getPageItems().size() < 200) {
                    break;
                }
            }
            
            runtimeQueryExtension.onRefreshManifest(namespaceId, name, manifest, draftSupport);
            if (!manifest.getVersions().isEmpty()
                || runtimeQueryExtension.hasExtensionManifestContent(manifest)) {
                manifestService.write(namespaceId, name, manifest);
            } else {
                manifestService.delete(namespaceId, name);
            }
        } catch (Exception e) {
            LOGGER.warn("Failed to refresh skill index manifest for {}: {}", name, e.getMessage());
        }
    }
    
    /**
     * Only an exact existing identity is a lookup; a new name always goes through creation checks.
     */
    private void checkSkillNameForWrite(String skillName, AiResource existing)
        throws NacosApiException {
        if (existing != null) {
            requireSameSkillName(existing.getName(), skillName);
        }
        ParamInfo paramInfo = new ParamInfo();
        paramInfo.setSkillName(skillName);
        String checkerType = ServerParamCheckConfig.getInstance().getActiveParamChecker();
        AbstractParamChecker paramChecker =
            ParamCheckerManager.getInstance().getParamChecker(checkerType);
        ParamCheckResponse response =
            paramChecker.checkParamInfoList(Collections.singletonList(paramInfo));
        if (!response.isSuccess()) {
            throw new NacosApiException(NacosException.INVALID_PARAM,
                ErrorCode.PARAMETER_VALIDATE_ERROR, response.getMessage());
        }
    }
    
    private static void requireSameSkillName(String expected, String actual)
        throws NacosApiException {
        if (!StringUtils.equals(expected, actual)) {
            throw new NacosApiException(NacosException.INVALID_PARAM,
                ErrorCode.PARAMETER_VALIDATE_ERROR,
                "Skill name must exactly match the target resource name");
        }
    }
    
    private static void normalizeResources(Skill skill) throws NacosException {
        // Both layouts compute the digest from these normalized resources.
        if (skill.getResource() != null) {
            for (SkillResource resource : skill.getResource().values()) {
                if (resource != null) {
                    ResourceContentEncoder.normalizeSkillResource(resource);
                }
            }
        }
    }
    
    private String writeSkillArchiveToStorage(String namespaceId, Skill skill, String version,
        String provider) throws NacosException {
        if (STORAGE_PROVIDER_NACOS_CONFIG.equals(provider)) {
            throw new NacosException(NacosException.INVALID_PARAM,
                "Skill archives require binary storage");
        }
        normalizeResources(skill);
        Map<String, String> contents = new LinkedHashMap<>();
        contents.put(SKILL_MD_RESOURCE_NAME, skill.getSkillMd());
        Map<String, SkillResource> resources = new LinkedHashMap<>();
        if (skill.getResource() != null) {
            for (SkillResource resource : skill.getResource().values()) {
                if (resource == null) {
                    continue;
                }
                if (StringUtils.isBlank(resource.getName())) {
                    throw new NacosException(NacosException.INVALID_PARAM,
                        "Missing Skill archive file name");
                }
                String path = ARCHIVE_DOT_DIRECTORY.matcher(buildResourceFilePath(resource))
                    .replaceAll("$1");
                // Use the reader's type/name split for the digest, without changing the input paths.
                SkillResource stored = buildResourceFromStoredFile(path, resource.getContent(),
                    Collections.emptyMap());
                stored.setMetadata(resource.getMetadata());
                String id = SkillUtils.generateResourceId(stored.getType(), stored.getName());
                if (resources.putIfAbsent(id, stored) != null
                    || contents.putIfAbsent(path,
                        Objects.toString(stored.getContent(), "")) != null) {
                    LOGGER.warn(
                        "Rejected duplicate Skill archive path, namespace={}, skill={}, version={}",
                        namespaceId, skill.getName(), version);
                    throw new NacosException(NacosException.INVALID_PARAM,
                        "Duplicate Skill archive path");
                }
            }
        }
        byte[] bytes = SkillArchiveCodec.encode(contents);
        String file = "bundle_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16)
            + ".zip";
        StorageKey key = NacosConfigAiResourceStorage.buildStorageKey(provider, namespaceId,
            skill.getName(), version, file);
        Skill storedSkill = new Skill();
        storedSkill.setName(skill.getName());
        storedSkill.setSkillMd(skill.getSkillMd());
        storedSkill.setResource(resources);
        Map<String, Object> descriptor = buildStorageDescriptor(namespaceId, storedSkill, version,
            new ArrayList<>(contents.keySet()),
            SkillContentDigestUtils.computeContentMd5(storedSkill),
            provider, skill.getSkillMd());
        descriptor.put("format", AiResourceVersionStorageJsonUtil.ARCHIVE_FORMAT);
        descriptor.put(AiResourceVersionStorageJsonUtil.ARCHIVE_FILE, file);
        String storageJson = JacksonUtils.toJson(descriptor);
        long start = System.currentTimeMillis();
        try {
            storageRouter.route(key).save(key, bytes);
        } catch (NacosException | RuntimeException e) {
            LOGGER.warn("Skill archive write failed, provider={}, key={}, elapsedMs={}, reason={}",
                provider, key.getKey(), System.currentTimeMillis() - start, e.getMessage());
            throw e;
        }
        LOGGER.info("Stored Skill archive provider={}, key={}, files={}, bytes={}, elapsedMs={}",
            provider, key.getKey(), contents.size(), bytes.length,
            System.currentTimeMillis() - start);
        return storageJson;
    }
    
    private List<String> writeSkillToStorage(String namespaceId, Skill skill, String version,
        String provider) throws NacosException {
        normalizeResources(skill);
        String skillName = skill.getName();
        List<String> files = new ArrayList<>();
        
        Executor executor = ExecutorUtils.getSkillStorageIoExecutor();
        List<CompletableFuture<Void>> tasks = new ArrayList<>();
        
        String mdPath = SKILL_MD_RESOURCE_NAME;
        byte[] mdBytes = (skill.getSkillMd() == null ? "" : skill.getSkillMd())
            .getBytes(StandardCharsets.UTF_8);
        StorageKey mdKey = NacosConfigAiResourceStorage.buildStorageKey(provider, namespaceId,
            skillName, version, mdPath);
        files.add(mdPath);
        tasks.add(CompletableFuture.runAsync(() -> {
            try {
                storageRouter.route(mdKey).save(mdKey, mdBytes);
            } catch (NacosException e) {
                throw new CompletionException(e);
            }
        }, executor));
        
        if (skill.getResource() != null && !skill.getResource().isEmpty()) {
            for (Map.Entry<String, SkillResource> entry : skill.getResource().entrySet()) {
                SkillResource resource = entry.getValue();
                if (resource == null) {
                    continue;
                }
                String path = buildResourceFilePath(resource);
                byte[] content = (resource.getContent() == null ? "" : resource.getContent())
                    .getBytes(StandardCharsets.UTF_8);
                StorageKey resourceKey = NacosConfigAiResourceStorage.buildStorageKey(provider,
                    namespaceId, skillName, version, path);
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
    
    private Skill loadSkillFromStorage(String namespaceId, String skillName, String version,
        String storageJson) throws NacosException {
        return loadSkillFromStorage(namespaceId, skillName, version, storageJson, true);
    }
    
    private Skill loadSkillFromStorage(String namespaceId, String skillName, String version,
        String storageJson, boolean allowCache) throws NacosException {
        Map<String, Object> descriptor = parseMetadata(storageJson);
        List<String> files = storageFiles(descriptor);
        if (files == null || files.isEmpty()) {
            throw new NacosApiException(NacosException.NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND,
                "No files found in storage for skill: " + skillName + "@" + version);
        }
        String physicalVersion =
            governanceExtension.resolvePhysicalStorageVersion(version, storageJson);
        try {
            return loadSkillByDescriptor(namespaceId, skillName, physicalVersion,
                storageProvider(descriptor),
                files, descriptor, allowCache);
        } catch (NacosException ex) {
            if (!allowCache || ex.getErrCode() != NacosException.NOT_FOUND) {
                throw ex;
            }
            return governanceExtension.recoverOnStorageFileNotFound(namespaceId, skillName, version,
                storageJson, ex, (pv, p, fs, sj) -> {
                    LOGGER.warn(
                        "Retrying missing Skill content with refreshed descriptor, namespace={}, "
                            + "skill={}, version={}, physicalVersion={}, provider={}",
                        namespaceId, skillName,
                        version, pv, p);
                    return loadSkillByDescriptor(namespaceId, skillName, pv, p, fs,
                        parseMetadata(sj), true);
                });
        }
    }
    
    private Skill loadSkillByDescriptor(String namespaceId, String skillName,
        String physicalVersion,
        String provider, List<String> files, Map<String, Object> descriptor, boolean allowCache)
        throws NacosException {
        Skill skill = new Skill();
        skill.setNamespaceId(namespaceId);
        Map<String, Map<String, Object>> resourceMetadata = storageResourceMetadata(descriptor);
        Map<String, SkillResource> resourceMap = new HashMap<>(files.size());
        String version =
            AiResourceVersionStorageJsonUtil.resolveStorageVersion(descriptor, physicalVersion);
        Map<String, byte[]> archive = null;
        if (AiResourceVersionStorageJsonUtil.isArchive(descriptor)) {
            String file = AiResourceVersionStorageJsonUtil.requireArchiveFile(descriptor);
            StorageKey key = NacosConfigAiResourceStorage.buildStorageKey(provider, namespaceId,
                skillName, version, file);
            long start = System.currentTimeMillis();
            byte[] content = archiveReader.read(key, allowCache);
            LOGGER.debug(
                "Read Skill archive provider={}, key={}, allowCache={}, found={}, elapsedMs={}",
                provider, key.getKey(), allowCache, content != null,
                System.currentTimeMillis() - start);
            governanceExtension.validateStorageFile(key, content);
            if (content == null) {
                throw new NacosException(NacosException.NOT_FOUND,
                    "Missing Skill archive: " + key.getKey());
            }
            archive = SkillArchiveCodec.decode(content, files);
        }
        
        for (String filePath : files) {
            byte[] bytes;
            if (archive != null) {
                bytes = archive.get(filePath);
            } else {
                StorageKey key = NacosConfigAiResourceStorage.buildStorageKey(provider, namespaceId,
                    skillName, version, filePath);
                bytes = storageRouter.route(key).get(key);
                governanceExtension.validateStorageFile(key, bytes);
            }
            if (bytes == null) {
                continue;
            }
            String fileContent = new String(bytes, StandardCharsets.UTF_8);
            if (SKILL_MD_RESOURCE_NAME.equals(filePath)) {
                skill.setSkillMd(fileContent);
                parseSkillBaseInfoFromSkillMd(fileContent, skill);
            } else {
                SkillResource resource =
                    buildResourceFromStoredFile(filePath, fileContent, resourceMetadata);
                String resourceId =
                    SkillUtils.generateResourceId(resource.getType(), resource.getName());
                resourceMap.put(resourceId, resource);
            }
        }
        
        skill.setResource(resourceMap);
        return skill;
    }
    
    private static String buildResourceFilePath(SkillResource resource) {
        String type = resource.getType();
        if (StringUtils.isBlank(type)) {
            return resource.getName();
        }
        return type + "/" + resource.getName();
    }
    
    /**
     * Reconstruct a SkillResource from a stored file path and its raw content.
     * Only legacy descriptors without the resourceMetadata field infer encoding from the file name.
     */
    private static SkillResource buildResourceFromStoredFile(String filePath, String content,
        Map<String, Map<String, Object>> resourceMetadata) {
        SkillResource resource = new SkillResource();
        int idx = filePath.lastIndexOf('/');
        String type = idx > 0 ? filePath.substring(0, idx) : "";
        String name = idx >= 0 ? filePath.substring(idx + 1) : filePath;
        resource.setType(type);
        resource.setName(name);
        resource.setContent(content);
        if (resourceMetadata != null) {
            Map<String, Object> metadata = resourceMetadata.get(filePath);
            if (!CollectionUtils.isMapEmpty(metadata)) {
                resource.setMetadata(metadata);
            }
        } else if (isBinaryResource(name)) {
            Map<String, Object> metadata = new HashMap<>(2);
            metadata.put(SkillZipParser.METADATA_ENCODING, SkillZipParser.METADATA_ENCODING_BASE64);
            resource.setMetadata(metadata);
        }
        return resource;
    }
    
    private static boolean isBinaryResource(String fileName) {
        return SkillZipParser.isBinaryResource(fileName);
    }
    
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
    
    private void deleteStoredSkillVersion(String namespaceId, String name, String version,
        String storage) throws NacosException {
        List<String> paths = AiResourceVersionStorageJsonUtil.resolvePhysicalStoragePaths(storage);
        String provider = AiResourceVersionStorageJsonUtil.resolveProvider(storage,
            STORAGE_PROVIDER_NACOS_CONFIG);
        String physicalVersion = AiResourceVersionStorageJsonUtil.resolveStorageVersion(
            parseMetadata(storage),
            governanceExtension.resolvePhysicalStorageVersion(version, storage));
        deleteSkillStorageFiles(namespaceId, name, physicalVersion, provider, paths);
    }
    
    private void deleteRemovedSkillStorageFiles(String namespaceId, String skillName,
        String version, String previousStorageJson, String provider, List<String> retainedFiles)
        throws NacosException {
        if (StringUtils.isBlank(previousStorageJson)) {
            return;
        }
        Map<String, Object> previous = parseMetadata(previousStorageJson);
        String previousPhysicalVersion = AiResourceVersionStorageJsonUtil.resolveStorageVersion(
            previous,
            governanceExtension.resolvePhysicalStorageVersion(version, previousStorageJson));
        if (AiResourceVersionStorageJsonUtil.isArchive(previous)
            || !StringUtils.equals(version, previousPhysicalVersion)) {
            // Immutable bundles can only be retired after the replacement descriptor commits.
            return;
        }
        List<String> previousFiles = storageFiles(previous);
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
        if (files == null || files.isEmpty()) {
            return;
        }
        NacosException firstFailure = null;
        for (String filePath : files) {
            try {
                StorageKey key = NacosConfigAiResourceStorage.buildStorageKey(provider, namespaceId,
                    skillName, version, filePath);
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
    
    private final class DefaultSkillDraftSupport implements SkillDraftSupport {
        
        @Override
        public AiResourceManager resourceManager() {
            return resourceManager;
        }
        
        @Override
        public PublishPipelineExecutor publishPipelineExecutor() {
            return publishPipelineExecutor;
        }
        
        @Override
        public SkillIndexManifestService manifestService() {
            return manifestService;
        }
        
        @Override
        public SkillDraftGovernanceExtension governanceExtension() {
            return governanceExtension;
        }
        
        @Override
        public SkillModelExtension modelExtension() {
            return modelExtension;
        }
        
        @Override
        public String resolveStorageProvider() {
            return resolveSkillStorageProvider();
        }
        
        @Override
        public String resolveStorageProvider(AiResourceStorageContext context) {
            String current = context == null ? null : context.currentProvider();
            String defaultProvider = StringUtils.isNotBlank(current) ? current.trim()
                : resolveStorageProvider();
            return providerRouter.resolve(context, defaultProvider);
        }
        
        @Override
        public String writeSkillArchiveToStorage(String namespaceId, Skill skill, String version,
            String provider) throws NacosException {
            return SkillOperationServiceImpl.this.writeSkillArchiveToStorage(namespaceId, skill,
                version, provider);
        }
        
        @Override
        public String parseStorageProvider(String storageJson) {
            return SkillOperationServiceImpl.parseStorageProvider(storageJson);
        }
        
        @Override
        public List<String> parseStorageFiles(String storageJson) {
            return SkillOperationServiceImpl.parseStorageFiles(storageJson);
        }
        
        @Override
        public String buildStorageJson(String namespaceId, Skill skill, String version,
            List<String> files, String contentMd5, String provider) {
            return SkillOperationServiceImpl.buildStorageJson(namespaceId, skill, version, files,
                contentMd5, provider, skill.getSkillMd());
        }
        
        @Override
        public List<String> writeSkillToStorage(String namespaceId, Skill skill, String version,
            String provider) throws NacosException {
            return SkillOperationServiceImpl.this.writeSkillToStorage(namespaceId, skill, version,
                provider);
        }
        
        @Override
        public void deleteRemovedSkillStorageFiles(String namespaceId, String skillName,
            String version, String previousStorageJson, String provider,
            List<String> retainedFiles) throws NacosException {
            SkillOperationServiceImpl.this.deleteRemovedSkillStorageFiles(namespaceId, skillName,
                version, previousStorageJson, provider, retainedFiles);
        }
        
        @Override
        public void deleteStoredSkillVersion(String namespaceId, String skillName, String version,
            String storageJson) throws NacosException {
            SkillOperationServiceImpl.this.deleteStoredSkillVersion(namespaceId, skillName, version,
                storageJson);
        }
        
        @Override
        public Skill loadSkillFromStorage(String namespaceId, String skillName, String version,
            String storageJson) throws NacosException {
            return SkillOperationServiceImpl.this.loadSkillFromStorage(namespaceId, skillName,
                version, storageJson);
        }
        
        @Override
        public Skill loadSkillFromStorage(String namespaceId, String skillName, String version,
            String storageJson, boolean allowCache) throws NacosException {
            return SkillOperationServiceImpl.this.loadSkillFromStorage(namespaceId, skillName,
                version, storageJson, allowCache);
        }
        
        @Override
        public void normalizeFrontmatter(Skill skill, String authoritativeName,
            String resolvedVersion, boolean isFirstCreate) {
            SkillOperationServiceImpl.this.normalizeFrontmatter(skill, authoritativeName,
                resolvedVersion, isFirstCreate);
        }
        
        @Override
        public void requireSameSkillName(String expected, String actual) throws NacosApiException {
            SkillOperationServiceImpl.requireSameSkillName(expected, actual);
        }
        
        @Override
        public void checkSkillNameForWrite(String skillName, AiResource existing)
            throws NacosApiException {
            SkillOperationServiceImpl.this.checkSkillNameForWrite(skillName, existing);
        }
        
        @Override
        public void checkWritableUploadResource(AiResource meta) throws NacosException {
            SkillOperationServiceImpl.this.checkWritableUploadResource(meta);
        }
        
        @Override
        public List<ResourceFileContent> buildPipelineFiles(Skill skill) {
            return SkillOperationServiceImpl.buildPipelineFiles(skill);
        }
        
        @Override
        public void updateFormalVersionManifest(String namespaceId, String skillName,
            String version, AiResourceVersion published) throws NacosException {
            SkillOperationServiceImpl.this.updateFormalVersionManifest(namespaceId, skillName,
                version, published);
        }
        
        @Override
        public void refreshSkillIndexManifest(String namespaceId, String skillName) {
            SkillOperationServiceImpl.this.refreshSkillIndexManifest(namespaceId, skillName);
        }
        
        @Override
        public void scheduleSkillIndexMaintenance(String namespaceId, String skillName) {
            SkillOperationServiceImpl.this.scheduleSkillIndexMaintenance(namespaceId, skillName);
        }
        
        @Override
        public void refreshFrontMatter(String namespaceId, String skillName,
            String changedVersion) {
            SkillOperationServiceImpl.this.refreshFrontMatter(namespaceId, skillName,
                changedVersion);
        }
        
        @Override
        public String resolveStrictUploadVersion(String skillMd, byte[] zipBytes,
            String targetVersion) throws NacosApiException {
            return SkillOperationServiceImpl.this.resolveUploadVersion(skillMd, zipBytes,
                targetVersion);
        }
        
        @Override
        public String resolveFinalUploadVersion(String namespaceId, String skillName,
            String candidateVersion) throws NacosException {
            return SkillOperationServiceImpl.this.resolveFinalUploadVersion(namespaceId, skillName,
                candidateVersion);
        }
        
        @Override
        public String resolveFinalUploadVersion(List<String> existingVersions,
            String candidateVersion) {
            return SkillOperationServiceImpl.this.resolveFinalUploadVersion(existingVersions,
                candidateVersion);
        }
        
        @Override
        public String resolveUploadTargetVersion(String namespaceId, String skillName,
            AiResource meta, List<SkillUploadVersionCandidate> uploadVersions)
            throws NacosException {
            return SkillOperationServiceImpl.this.resolveUploadTargetVersion(namespaceId, skillName,
                meta, uploadVersions);
        }
        
        @Override
        public SkillUploadVersionCandidate resolveFirstAvailableUploadVersionCandidate(
            List<SkillUploadVersionCandidate> candidates, List<String> existingVersions,
            String editingVersion) {
            return SkillOperationServiceImpl.resolveFirstAvailableUploadVersionCandidate(candidates,
                existingVersions, editingVersion);
        }
        
        @Override
        public String resolveNewUploadVersion(SkillUploadVersionCandidate candidate) {
            return SkillOperationServiceImpl.this.resolveNewUploadVersion(candidate);
        }
        
        @Override
        public String resolvePrecheckTargetVersion(SkillUploadVersionCandidate candidate,
            List<String> existingVersions, String editingVersion) {
            return SkillOperationServiceImpl.this.resolvePrecheckTargetVersion(candidate,
                existingVersions, editingVersion);
        }
        
        @Override
        public String resolveOverwriteDraftVersion(String namespaceId, String skillName,
            String candidateVersion, String editingVersion) throws NacosException {
            return SkillOperationServiceImpl.this.resolveOverwriteDraftVersion(namespaceId,
                skillName, candidateVersion, editingVersion);
        }
        
        @Override
        public String resolveSpecifiedDraftVersion(String namespaceId, String skillName,
            String targetVersion, String basedOnVersion, String baseVersion)
            throws NacosException {
            return SkillOperationServiceImpl.this.resolveSpecifiedDraftVersion(namespaceId,
                skillName, targetVersion, basedOnVersion, baseVersion);
        }
        
        @Override
        public void publishApprovedBySystem(String namespaceId, String skillName, String version)
            throws NacosException {
            SkillOperationServiceImpl.this.publishApprovedBySystem(namespaceId, skillName, version);
        }
        
        @Override
        public void forcePublishVersion(String namespaceId, String skillName, String version,
            String commitMsg) throws NacosException {
            SkillOperationServiceImpl.this.forcePublish(namespaceId, skillName, version, commitMsg);
        }
    }
}
