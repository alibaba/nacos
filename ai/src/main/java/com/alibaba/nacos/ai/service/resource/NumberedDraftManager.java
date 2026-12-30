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

package com.alibaba.nacos.ai.service.resource;

import com.alibaba.nacos.ai.constant.AiResourceConstants;
import com.alibaba.nacos.ai.constant.Constants;
import com.alibaba.nacos.ai.model.AiResource;
import com.alibaba.nacos.ai.model.AiResourceVersion;
import com.alibaba.nacos.ai.pipeline.PublishPipelineExecutor;
import com.alibaba.nacos.ai.pipeline.repository.PipelineExecutionRepository;
import com.alibaba.nacos.ai.service.VisibilityHelper;
import com.alibaba.nacos.ai.service.repository.AiResourcePersistService;
import com.alibaba.nacos.ai.service.repository.AiResourceVersionPersistService;
import com.alibaba.nacos.ai.service.trace.AiResourceTraceService;
import com.alibaba.nacos.ai.utils.AiResourceVersionStorageJsonUtil;
import com.alibaba.nacos.api.ai.model.pipeline.PipelineExecution;
import com.alibaba.nacos.api.ai.model.pipeline.PipelineExecutionResult;
import com.alibaba.nacos.api.ai.model.pipeline.PipelineExecutionStatus;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.exception.api.NacosApiException;
import com.alibaba.nacos.api.model.v2.ErrorCode;
import com.alibaba.nacos.common.utils.JacksonUtils;
import com.alibaba.nacos.common.utils.MD5Utils;
import com.alibaba.nacos.common.utils.StringUtils;
import com.alibaba.nacos.plugin.ai.pipeline.model.ResourceFilesPipelineContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.function.BooleanSupplier;

/**
 * Numbered Skill and AgentSpec transitions. Each mutation consumes one observed
 * metadata revision. Never retry user edits against a different working copy.
 */
public final class NumberedDraftManager {
    
    private static final Logger LOGGER = LoggerFactory.getLogger(NumberedDraftManager.class);
    
    private final AiResourcePersistService resources;
    private final AiResourceVersionPersistService versions;
    private final PipelineExecutionRepository executions;
    
    NumberedDraftManager(AiResourcePersistService resources,
        AiResourceVersionPersistService versions,
        PipelineExecutionRepository executions) {
        this.resources = resources;
        this.versions = versions;
        this.executions = executions;
    }
    
    private static NacosApiException conflict(String name, String version) {
        return new NacosApiException(NacosException.CONFLICT, ErrorCode.RESOURCE_CONFLICT,
            "Working version changed: " + name + "@" + version);
    }
    
    private static void requireMatch(boolean matches) {
        if (!matches) {
            throw new OptimisticLockingFailureException("Draft precondition failed");
        }
    }
    
    private void commit(AiResource expected, AiResource next, AiResourceVersion observed,
        AiResourceVersion target, Runnable write) throws NacosException {
        commit(expected, next, observed, target, null, write);
    }
    
    private void commit(AiResource expected, AiResource next, AiResourceVersion observed,
        AiResourceVersion target, FileWriter files, Runnable write) throws NacosException {
        String ns = target.getNamespaceId();
        String name = target.getName();
        String type = target.getType();
        try {
            resources.commitDraft(expected, next, () -> {
                if (observed != null) {
                    AiResourceVersion current =
                        versions.find(ns, name, type, observed.getVersion());
                    requireMatch(
                        current != null && Objects.equals(observed.getId(), current.getId())
                            && Objects.equals(observed.getStatus(), current.getStatus())
                            && Objects.equals(observed.getStorage(), current.getStorage())
                            && Objects.equals(observed.getPublishPipelineInfo(),
                                current.getPublishPipelineInfo()));
                }
                if (files != null) {
                    if (observed == null || !target.getVersion().equals(observed.getVersion())) {
                        requireMatch(versions.find(ns, name, type, target.getVersion()) == null);
                    }
                    try {
                        target.setStorage(files.write());
                    } catch (NacosException e) {
                        throw new CompletionException(e);
                    }
                }
            }, write);
        } catch (CompletionException e) {
            if (e.getCause() instanceof NacosException failure) {
                throw failure;
            }
            throw e;
        } catch (DuplicateKeyException | OptimisticLockingFailureException e) {
            LOGGER.warn(
                "Draft transaction conflict, namespace={}, type={}, name={}, version={}, resourceId={}, metaVersion={}, reason={}",
                ns, type, name, target.getVersion(), expected == null ? null : expected.getId(),
                expected == null ? null : expected.getMetaVersion(), e.getClass().getSimpleName());
            throw conflict(name, target.getVersion());
        }
    }
    
    /**
     * Write the fixed per-version paths only after validating the working copy.
     */
    @FunctionalInterface
    public interface FileWriter {
        
        String write() throws NacosException;
    }
    
    /**
     * Strict insert, in-place update or cross-version replacement. The previous
     * row, if supplied, must be the same draft that was observed before writing.
     */
    public void save(AiResource meta, AiResourceVersion previous, AiResourceVersion next,
        String description, String bizTags, FileWriter files,
        AiResourceManager.VersionStorageDeleter cleanup)
        throws NacosException {
        String ns = next.getNamespaceId();
        String name = next.getName();
        String type = next.getType();
        String version = next.getVersion();
        boolean overwrite = previous != null && version.equals(previous.getVersion());
        boolean archived = AiResourceVersionStorageJsonUtil.hasArchive(next.getStorage());
        try {
            AiResource update;
            if (meta == null) {
                update =
                    AiResourceManager.newDraftMeta(ns, name, type, description, bizTags, version);
            } else {
                ResourceVersionInfo info = AiResourceManager.requireVersionInfo(meta);
                if (previous == null) {
                    // AgentSpec overwrite uploads may start an edit while a different review is pending.
                    if (StringUtils.isNotBlank(info.getEditingVersion())
                        || (AiResourceConstants.RESOURCE_TYPE_SKILL.equals(type)
                            && StringUtils.isNotBlank(info.getReviewingVersion()))) {
                        throw conflict(name, version);
                    }
                } else if (!AiResourceManager.isDraftVersion(previous)
                    || !previous.getVersion().equals(info.getEditingVersion())) {
                    throw conflict(name, version);
                }
                info.setEditingVersion(version);
                update = AiResourceManager.buildVersionInfoUpdateValue(meta, info);
                if (StringUtils.isNotBlank(description)
                    || overwrite && Constants.AgentSpecs.RESOURCE_TYPE_AGENTSPEC.equals(type)) {
                    update.setDesc(description);
                }
                if (StringUtils.isNotBlank(bizTags)) {
                    update.setBizTags(bizTags);
                }
            }
            commit(meta, update, previous, next, files, () -> {
                if (overwrite) {
                    int count = next.getDesc() == null
                        && AiResourceConstants.RESOURCE_TYPE_SKILL.equals(type)
                            ? versions.updateStorage(ns, name, type, version, next.getStorage())
                            : versions.updateStorageAndDesc(ns, name, type, version,
                                next.getStorage(),
                                next.getDesc());
                    requireMatch(count == 1);
                } else {
                    versions.insert(next);
                    if (previous != null) {
                        deleteRow(previous);
                    }
                }
            });
        } catch (NacosException e) {
            if (archived) {
                retire(next, cleanup, "rejected");
            }
            throw e;
        } catch (RuntimeException e) {
            LOGGER.warn(
                "Draft commit outcome unknown, keeping storage, namespace={}, type={}, name={}, version={}, archive={}",
                ns, type, name, version, archived, e);
            throw e;
        }
        LOGGER.info(
            "Committed numbered draft, namespace={}, type={}, name={}, version={}, previousVersion={}, archive={}",
            ns, type, name, version, previous == null ? null : previous.getVersion(), archived);
        if (previous != null && (!overwrite || archived)) {
            retire(previous, cleanup, "replaced");
        }
    }
    
    private void retire(AiResourceVersion row, AiResourceManager.VersionStorageDeleter cleanup,
        String reason) {
        try {
            cleanup.deleteStorage(row);
        } catch (Exception e) {
            LOGGER.warn(
                "Draft cleanup failed, namespace={}, type={}, name={}, version={}, reason={}, id={}",
                row.getNamespaceId(), row.getType(), row.getName(), row.getVersion(), reason,
                row.getId(), e);
        }
    }
    
    private void transition(AiResource meta, ResourceVersionInfo info, AiResourceVersion row,
        Runnable write) throws NacosException {
        commit(meta, AiResourceManager.buildVersionInfoUpdateValue(meta, info), row, row, write);
    }
    
    private void status(AiResourceVersion row, String status) {
        requireMatch(versions.updateStatus(row.getNamespaceId(), row.getName(), row.getType(),
            row.getVersion(), status) == 1);
    }
    
    private void pipeline(AiResourceVersion row, PublishPipelineInfo review) {
        requireMatch(
            versions.updatePublishPipelineInfo(row.getNamespaceId(), row.getName(), row.getType(),
                row.getVersion(), review == null ? null : JacksonUtils.toJson(review)) == 1);
    }
    
    private void deleteRow(AiResourceVersion row) {
        requireMatch(versions.delete(row.getNamespaceId(), row.getName(), row.getType(),
            row.getVersion()) == 1);
    }
    
    private static String revision(AiResource meta, AiResourceVersion row) {
        return meta.getId() + ":" + row.getId() + ":" + MD5Utils.md5Hex(
            String.valueOf(row.getStorage()), StandardCharsets.UTF_8.name());
    }
    
    private static void requirePointer(ResourceVersionInfo info, AiResourceVersion row)
        throws NacosException {
        String pointer = AiResourceManager.isDraftVersion(row) ? info.getEditingVersion()
            : info.getReviewingVersion();
        if (!row.getVersion().equals(pointer)) {
            throw conflict(row.getName(), row.getVersion());
        }
    }
    
    /**
     * Called after a direct publish or after a matching approval has committed.
     */
    @FunctionalInterface
    public interface Published {
        
        void accept(AiResourceVersion published) throws NacosException;
    }
    
    /**
     * Active reviews are idempotent. Older nodes may have saved the terminal result
     * without transitioning the row to reviewed.
     */
    public static boolean activeReview(AiResourceVersion row) {
        if (!AiResourceManager.isReviewingVersion(row)) {
            return false;
        }
        PublishPipelineInfo review =
            AiResourceManager.parsePublishPipelineInfo(row.getPublishPipelineInfo());
        return review == null || Boolean.TRUE.equals(review.getHistorical())
            || review.getStatus() != PipelineExecutionStatus.APPROVED
                && review.getStatus() != PipelineExecutionStatus.REJECTED;
    }
    
    /**
     * The caller has already loaded all files for this exact row. Dispatch only
     * after committing the execution id, so even an inline callback is safe.
     */
    public void submit(AiResource meta, AiResourceVersion row, ResourceFilesPipelineContext context,
        PublishPipelineExecutor executor, BooleanSupplier autoPublish,
        Published published)
        throws NacosException {
        ResourceVersionInfo info = AiResourceManager.requireVersionInfo(meta);
        requirePointer(info, row);
        if (!executor.isPipelineAvailable(context.getResourceType())) {
            publish(meta, row, info, true, false);
            published.accept(row);
            return;
        }
        if (StringUtils.isNotBlank(info.getReviewingVersion())
            && !row.getVersion().equals(info.getReviewingVersion())) {
            throw conflict(row.getName(), row.getVersion());
        }
        String executionId = UUID.randomUUID().toString();
        String revision = revision(meta, row);
        PublishPipelineInfo review = new PublishPipelineInfo();
        review.setExecutionId(executionId);
        review.setContentRevision(revision);
        review.setStatus(PipelineExecutionStatus.IN_PROGRESS);
        review.setPipeline(List.of());
        if (row.getVersion().equals(info.getEditingVersion())) {
            info.setEditingVersion(null);
        }
        info.setReviewingVersion(row.getVersion());
        transition(meta, info, row, () -> {
            status(row, AiResourceConstants.VERSION_STATUS_REVIEWING);
            pipeline(row, review);
        });
        LOGGER.info(
            "Submitted draft for review, namespace={}, type={}, name={}, version={}, executionId={}, revision={}",
            row.getNamespaceId(), row.getType(), row.getName(), row.getVersion(), executionId,
            revision);
        String dispatched = executor.execute(context, result -> {
            try {
                complete(row, review, result, autoPublish, published);
            } catch (Exception e) {
                LOGGER.error(
                    "Draft review callback failed, namespace={}, name={}, version={}, executionId={}",
                    row.getNamespaceId(), row.getName(), row.getVersion(), executionId, e);
            }
        }, executionId);
        if (StringUtils.isBlank(dispatched)) {
            AiResource fresh = resources.find(row.getNamespaceId(), row.getName(), row.getType());
            AiResourceVersion current = matchingReview(fresh, row, review);
            if (current == null) {
                throw conflict(row.getName(), row.getVersion());
            }
            publish(fresh, current, AiResourceManager.requireVersionInfo(fresh), true, false);
            published.accept(current);
        }
    }
    
    private AiResourceVersion matchingReview(AiResource meta, AiResourceVersion submitted,
        PublishPipelineInfo expected) throws NacosException {
        if (meta == null || !submitted.getVersion().equals(
            AiResourceManager.requireVersionInfo(meta).getReviewingVersion())) {
            return null;
        }
        AiResourceVersion row = versions.find(submitted.getNamespaceId(), submitted.getName(),
            submitted.getType(), submitted.getVersion());
        if (!AiResourceManager.isReviewingVersion(row)
            || !expected.getContentRevision().equals(revision(meta, row))) {
            return null;
        }
        PublishPipelineInfo current =
            AiResourceManager.parsePublishPipelineInfo(row.getPublishPipelineInfo());
        return current != null && !Boolean.TRUE.equals(current.getHistorical())
            && current.getStatus() == PipelineExecutionStatus.IN_PROGRESS
            && expected.getExecutionId().equals(current.getExecutionId())
            && expected.getContentRevision().equals(current.getContentRevision()) ? row : null;
    }
    
    private void complete(AiResourceVersion submitted, PublishPipelineInfo expected,
        PipelineExecutionResult result, BooleanSupplier autoPublish,
        Published published)
        throws NacosException {
        String ns = submitted.getNamespaceId();
        String type = submitted.getType();
        String name = submitted.getName();
        String version = submitted.getVersion();
        AiResource meta = resources.find(ns, name, type);
        AiResourceVersion row = matchingReview(meta, submitted, expected);
        if (row == null || result == null
            || !expected.getExecutionId().equals(result.getExecutionId())) {
            LOGGER.warn(
                "Ignored stale draft callback, namespace={}, type={}, name={}, version={}, executionId={}, revision={}",
                ns, type, name, version, expected.getExecutionId(), expected.getContentRevision());
            return;
        }
        PublishPipelineInfo completed = new PublishPipelineInfo();
        completed.setExecutionId(expected.getExecutionId());
        completed.setContentRevision(expected.getContentRevision());
        completed.setStatus(result.getStatus());
        completed.setPipeline(result.getPipeline());
        transition(meta, AiResourceManager.requireVersionInfo(meta), row, () -> {
            pipeline(row, completed);
            status(row, AiResourceConstants.VERSION_STATUS_REVIEWED);
        });
        boolean approved = result.getStatus() == PipelineExecutionStatus.APPROVED;
        AiResourceTraceService.logSuccess(type, name, version,
            approved ? AiResourceTraceService.OP_REVIEW_APPROVED
                : AiResourceTraceService.OP_REVIEW_REJECTED,
            "system", "", expected.getExecutionId());
        if (approved && autoPublish.getAsBoolean()) {
            published.accept(publish(ns, name, type, version, false, completed));
        }
    }
    
    private AiResourceVersion requireRow(String ns, String name, String type, String version)
        throws NacosException {
        AiResourceVersion row = versions.find(ns, name, type, version);
        if (row == null) {
            throw new NacosApiException(NacosException.NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND,
                type + " version not found: " + name + "@" + version);
        }
        return row;
    }
    
    private AiResource requireMeta(String ns, String name, String type, boolean system)
        throws NacosException {
        AiResource meta = resources.find(ns, name, type);
        if (meta == null) {
            throw new NacosApiException(NacosException.NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND,
                type + " not found: " + name);
        }
        if (!system) {
            VisibilityHelper.checkWritableResource(meta);
        }
        return meta;
    }
    
    /**
     * Publish a reviewed revision, or explicitly bypass review on a working version.
     */
    public AiResourceVersion publish(String ns, String name, String type, String version,
        boolean force) throws NacosException {
        return publish(ns, name, type, version, force, null);
    }
    
    private AiResourceVersion publish(String ns, String name, String type, String version,
        boolean force, PublishPipelineInfo expected) throws NacosException {
        AiResource meta = requireMeta(ns, name, type, expected != null);
        AiResourceVersion row = requireRow(ns, name, type, version);
        ResourceVersionInfo info = AiResourceManager.requireVersionInfo(meta);
        boolean online = AiResourceConstants.VERSION_STATUS_ONLINE.equals(row.getStatus());
        if (!AiResourceManager.isReviewingVersion(row) && !AiResourceManager.isReviewedVersion(row)
            && !(force ? AiResourceManager.isDraftVersion(row) : online)) {
            throw new NacosApiException(NacosException.INVALID_PARAM,
                ErrorCode.PARAMETER_VALIDATE_ERROR,
                force ? "Force-publish is not allowed for online or offline version: " + version
                    : "Only reviewing version can be published: " + version);
        }
        if (!online) {
            requirePointer(info, row);
        }
        PublishPipelineInfo review =
            AiResourceManager.parsePublishPipelineInfo(row.getPublishPipelineInfo());
        if (expected != null
            && (review == null || !expected.getExecutionId().equals(review.getExecutionId())
                || !expected.getContentRevision().equals(review.getContentRevision()) || online)) {
            throw conflict(name, version);
        }
        if (!force && review != null && StringUtils.isNotBlank(review.getExecutionId())) {
            if (!online && (Boolean.TRUE.equals(review.getHistorical())
                || review.getContentRevision() != null
                    && !revision(meta, row).equals(review.getContentRevision()))) {
                throw conflict(name, version);
            }
            PipelineExecution execution = executions.findById(review.getExecutionId());
            if (review.getContentRevision() != null && execution != null
                && (!review.getExecutionId().equals(execution.getExecutionId())
                    || !ns.equals(execution.getNamespaceId())
                    || !type.equalsIgnoreCase(execution.getResourceType())
                    || !name.equals(execution.getResourceName())
                    || !version.equals(execution.getVersion()))) {
                LOGGER.warn(
                    "Rejected mismatched review, namespace={}, type={}, name={}, version={}, executionId={}",
                    ns, type, name, version, review.getExecutionId());
                throw conflict(name, version);
            }
            if (execution == null || execution.getStatus() != PipelineExecutionStatus.APPROVED) {
                throw new NacosApiException(NacosException.INVALID_PARAM,
                    ErrorCode.PARAMETER_VALIDATE_ERROR,
                    execution == null ? "Pipeline execution not found, cannot publish: " + version
                        : "Pipeline not approved, cannot publish: " + version);
            }
        }
        if (force) {
            LOGGER.warn("[FORCE-PUBLISH] Bypassing pipeline validation for {} {}@{} by user {}",
                type, name, version, VisibilityHelper.resolveCurrentIdentity());
        }
        publish(meta, row, info, false, force);
        return row;
    }
    
    private void publish(AiResource meta, AiResourceVersion row, ResourceVersionInfo info,
        boolean direct, boolean force) throws NacosException {
        String version = row.getVersion();
        boolean online = AiResourceConstants.VERSION_STATUS_ONLINE.equals(row.getStatus());
        if (version.equals(info.getEditingVersion())) {
            info.setEditingVersion(null);
        }
        if (version.equals(info.getReviewingVersion())) {
            info.setReviewingVersion(null);
        }
        if (!online) {
            info.setOnlineCnt(info.getOnlineCnt() == null ? 1 : info.getOnlineCnt() + 1);
        }
        if (info.getLabels() == null) {
            info.setLabels(new HashMap<>());
        }
        info.getLabels().put(AiResourceConstants.LABEL_LATEST, version);
        transition(meta, info, row, () -> {
            if (direct && StringUtils.isNotBlank(row.getPublishPipelineInfo())) {
                pipeline(row, null);
            }
            if (!online) {
                status(row, AiResourceConstants.VERSION_STATUS_ONLINE);
            }
        });
        AiResourceTraceService.logSuccess(row.getType(), row.getName(), version,
            force ? AiResourceTraceService.OP_FORCE_PUBLISH : AiResourceTraceService.OP_PUBLISH,
            VisibilityHelper.resolveCurrentIdentity(), VisibilityHelper.resolveClientIp());
    }
    
    /**
     * Return a reviewed version to editing without losing audit history.
     */
    public void redraft(String ns, String name, String type, String version) throws NacosException {
        AiResource meta = requireMeta(ns, name, type, false);
        AiResourceVersion row = requireRow(ns, name, type, version);
        ResourceVersionInfo info = AiResourceManager.requireVersionInfo(meta);
        if (!AiResourceManager.isReviewedVersion(row) && !AiResourceManager.isDraftVersion(row)) {
            throw new NacosApiException(NacosException.INVALID_PARAM,
                ErrorCode.PARAMETER_VALIDATE_ERROR,
                "Only reviewed version can be re-edited: " + version);
        }
        if ((!version.equals(info.getEditingVersion())
            && !version.equals(info.getReviewingVersion()))
            || (StringUtils.isNotBlank(info.getEditingVersion())
                && !version.equals(info.getEditingVersion()))) {
            throw conflict(name, version);
        }
        if (version.equals(info.getReviewingVersion())) {
            info.setReviewingVersion(null);
        }
        info.setEditingVersion(version);
        PublishPipelineInfo review =
            AiResourceManager.parsePublishPipelineInfo(row.getPublishPipelineInfo());
        transition(meta, info, row, () -> {
            if (!AiResourceManager.isDraftVersion(row)) {
                status(row, AiResourceConstants.VERSION_STATUS_DRAFT);
            }
            if (review != null) {
                review.setHistorical(true);
                pipeline(row, review);
            }
        });
        AiResourceTraceService.logSuccess(type, name, version, AiResourceTraceService.OP_REDRAFT,
            VisibilityHelper.resolveCurrentIdentity(), VisibilityHelper.resolveClientIp());
    }
    
    /**
     * Retain both the pointer and the descriptor if storage cleanup fails. A
     * retry resumes deletion, while all edit and review paths reject deleting.
     */
    public void delete(AiResource meta, AiResourceManager.VersionStorageDeleter deleter)
        throws NacosException {
        VisibilityHelper.checkWritableResource(meta);
        ResourceVersionInfo info = AiResourceManager.requireVersionInfo(meta);
        String ns = meta.getNamespaceId();
        String name = meta.getName();
        String type = meta.getType();
        boolean editing = StringUtils.isNotBlank(info.getEditingVersion());
        String version = editing ? info.getEditingVersion() : info.getReviewingVersion();
        if (StringUtils.isBlank(version)) {
            LOGGER.debug("No draft to delete, namespace={}, type={}, name={}", ns, type, name);
            return;
        }
        AiResourceVersion row = versions.find(ns, name, type, version);
        if (row == null || (!AiResourceManager.isDraftVersion(row)
            && !AiResourceConstants.VERSION_STATUS_DELETING.equals(row.getStatus())
            && (editing || !AiResourceManager.isReviewedVersion(row)))) {
            LOGGER.warn(
                "Skip draft storage deletion, namespace={}, type={}, name={}, version={}, status={}, clearEditing={}",
                ns, type, name, version, row == null ? null : row.getStatus(), editing);
            if (editing) {
                info.setEditingVersion(null);
                commit(meta, AiResourceManager.buildVersionInfoUpdateValue(meta, info), row,
                    target(ns, name, type, version), () -> {
                    });
            }
            return;
        }
        if (!AiResourceConstants.VERSION_STATUS_DELETING.equals(row.getStatus())) {
            transition(meta, info, row,
                () -> status(row, AiResourceConstants.VERSION_STATUS_DELETING));
            LOGGER.info("Draft deletion pending, namespace={}, type={}, name={}, version={}, id={}",
                ns, type, name, version, row.getId());
        }
        AiResource fresh = requireMeta(ns, name, type, false);
        AiResourceVersion pending = requireRow(ns, name, type, version);
        ResourceVersionInfo next = AiResourceManager.requireVersionInfo(fresh);
        if (!Objects.equals(meta.getId(), fresh.getId())
            || !Objects.equals(row.getId(), pending.getId())
            || !AiResourceConstants.VERSION_STATUS_DELETING.equals(pending.getStatus())
            || !version.equals(editing ? next.getEditingVersion() : next.getReviewingVersion())) {
            throw conflict(name, version);
        }
        try {
            deleter.deleteStorage(pending);
        } catch (NacosException | RuntimeException e) {
            LOGGER.warn(
                "Draft cleanup pending retry, namespace={}, type={}, name={}, version={}, id={}",
                ns, type, name, version, pending.getId(), e);
            throw e;
        }
        if (editing) {
            next.setEditingVersion(null);
        } else {
            next.setReviewingVersion(null);
        }
        transition(fresh, next, pending, () -> deleteRow(pending));
        AiResourceTraceService.logSuccess(type, name, version,
            AiResourceTraceService.OP_DELETE_DRAFT,
            VisibilityHelper.resolveCurrentIdentity(), VisibilityHelper.resolveClientIp());
    }
    
    /**
     * Construct a numbered draft row before persisting its descriptor.
     */
    public static AiResourceVersion target(String ns, String name, String type, String version) {
        AiResourceVersion target = new AiResourceVersion();
        target.setNamespaceId(ns);
        target.setName(name);
        target.setType(type);
        target.setVersion(version);
        target.setStatus(AiResourceConstants.VERSION_STATUS_DRAFT);
        return target;
    }
    
}
