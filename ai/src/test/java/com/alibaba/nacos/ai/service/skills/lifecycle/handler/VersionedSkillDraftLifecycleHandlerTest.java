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
import com.alibaba.nacos.ai.constant.Constants;
import com.alibaba.nacos.ai.model.AiResource;
import com.alibaba.nacos.ai.model.AiResourceVersion;
import com.alibaba.nacos.ai.pipeline.PublishPipelineExecutor;
import com.alibaba.nacos.ai.pipeline.model.PipelineCallback;
import com.alibaba.nacos.ai.service.resource.AiResourceCasContext;
import com.alibaba.nacos.ai.service.resource.AiResourceManager;
import com.alibaba.nacos.ai.service.resource.ResourceVersionInfo;
import com.alibaba.nacos.ai.service.skills.lifecycle.SkillDraftGovernanceExtension;
import com.alibaba.nacos.ai.service.skills.lifecycle.SkillDraftSupport;
import com.alibaba.nacos.ai.service.skills.lifecycle.context.SkillCreateDraftContext;
import com.alibaba.nacos.ai.service.skills.lifecycle.context.SkillUploadContext;
import com.alibaba.nacos.ai.service.skills.lifecycle.context.SkillUploadVersionCandidate;
import com.alibaba.nacos.ai.service.skills.lifecycle.context.SkillVersionDraftContext;
import com.alibaba.nacos.api.ai.model.skills.Skill;
import com.alibaba.nacos.api.ai.model.skills.SkillUploadPrecheckResult;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.exception.api.NacosApiException;
import com.alibaba.nacos.common.utils.JacksonUtils;
import com.alibaba.nacos.api.ai.model.pipeline.PipelineExecutionResult;
import com.alibaba.nacos.api.ai.model.pipeline.PipelineExecutionStatus;
import com.alibaba.nacos.plugin.ai.pipeline.model.PublishPipelineResourceType;
import com.alibaba.nacos.plugin.ai.pipeline.model.ResourceFileContent;
import com.alibaba.nacos.plugin.ai.pipeline.model.SkillPipelineContext;
import com.alibaba.nacos.sys.env.EnvUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.env.MockEnvironment;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Targeted branch-coverage unit tests for {@link VersionedSkillDraftLifecycleHandler}.
 *
 * @author nacos
 */
@ExtendWith(MockitoExtension.class)
class VersionedSkillDraftLifecycleHandlerTest {
    
    private static final String NS = "public";
    
    private static final String SKILL_NAME = "demo-skill";
    
    private static final String TYPE = Constants.Skills.RESOURCE_TYPE_SKILL;
    
    @Mock
    private SkillDraftSupport support;
    
    @Mock
    private AiResourceManager resourceManager;
    
    @Mock
    private PublishPipelineExecutor pipelineExecutor;
    
    private VersionedSkillDraftLifecycleHandler handler;
    
    private org.springframework.core.env.ConfigurableEnvironment originalEnv;
    
    @BeforeEach
    void setUp() throws Exception {
        handler = new VersionedSkillDraftLifecycleHandler();
        originalEnv = EnvUtil.getEnvironment();
        EnvUtil.setEnvironment(new MockEnvironment());
        lenient().when(support.resourceManager()).thenReturn(resourceManager);
        lenient().when(support.publishPipelineExecutor()).thenReturn(pipelineExecutor);
        lenient().when(support.governanceExtension())
            .thenReturn(SkillDraftGovernanceExtension.NOOP);
        lenient().when(support.resolveStorageProvider()).thenReturn("nacos_config");
        lenient().when(support.parseStorageProvider(any())).thenReturn("nacos_config");
        lenient().when(support.writeSkillToStorage(anyString(), any(), anyString(), anyString()))
            .thenReturn(Collections.singletonList("SKILL.md"));
        lenient().when(support.buildStorageJson(anyString(), any(), anyString(), anyList(),
            anyString(), anyString())).thenReturn("{\"provider\":\"nacos_config\"}");
        lenient().when(support.buildPipelineFiles(any())).thenReturn(Collections.emptyList());
    }
    
    @AfterEach
    void tearDown() {
        EnvUtil.setEnvironment(originalEnv);
    }
    
    @Test
    void testUploadSkillActionDispatchAndErrors() throws Exception {
        Skill skill = buildSkill(SKILL_NAME);
        List<SkillUploadVersionCandidate> candidates =
            Collections.singletonList(new SkillUploadVersionCandidate("1.0.0", "frontmatter"));
        when(support.resolveUploadTargetVersion(eq(NS), eq(SKILL_NAME), any(), eq(candidates)))
            .thenReturn("1.0.0");
        
        // ACTION_CREATE_DRAFT on brand-new skill
        SkillUploadContext createAction = new SkillUploadContext(NS, skill, null, null, candidates,
            false, SkillUploadPrecheckResult.ACTION_CREATE_DRAFT, "msg", false);
        assertEquals(SKILL_NAME, handler.uploadSkill(createAction, support));
        
        // ACTION_OVERWRITE_DRAFT when meta == null -> CONFLICT
        SkillUploadContext overwriteNoMeta = new SkillUploadContext(NS, skill, null, null,
            candidates, false, SkillUploadPrecheckResult.ACTION_OVERWRITE_DRAFT, null, false);
        assertThrows(NacosApiException.class, () -> handler.uploadSkill(overwriteNoMeta, support));
        
        // ACTION_OVERWRITE_DRAFT when editing is blank -> CONFLICT
        AiResource noDraftMeta = buildMeta(SKILL_NAME, null, null);
        SkillUploadContext overwriteNoEditing = new SkillUploadContext(NS, skill, noDraftMeta,
            buildVersionInfo(null, null), candidates, false,
            SkillUploadPrecheckResult.ACTION_OVERWRITE_DRAFT, null, false);
        assertThrows(NacosApiException.class,
            () -> handler.uploadSkill(overwriteNoEditing, support));
        
        // ACTION_OVERWRITE_DRAFT when reviewing exists -> CONFLICT
        AiResource reviewingMeta = buildMeta(SKILL_NAME, null, "1.0.0");
        SkillUploadContext overwriteReviewing = new SkillUploadContext(NS, skill, reviewingMeta,
            buildVersionInfo(null, "1.0.0"), candidates, false,
            SkillUploadPrecheckResult.ACTION_OVERWRITE_DRAFT, null, false);
        assertThrows(NacosApiException.class,
            () -> handler.uploadSkill(overwriteReviewing, support));
        
        // Unsupported action -> INVALID_PARAM
        SkillUploadContext badAction = new SkillUploadContext(NS, skill, null, null, candidates,
            false, "UNSUPPORTED", null, false);
        assertThrows(NacosApiException.class, () -> handler.uploadSkill(badAction, support));
        
        // overwrite=true with blank uploadAction and meta == null -> creates draft
        SkillUploadContext overwriteNew = new SkillUploadContext(NS, skill, null, null, candidates,
            true, null, "init", false);
        assertEquals(SKILL_NAME, handler.uploadSkill(overwriteNew, support));
        
        // overwrite=true with blank uploadAction and existing meta without editing draft -> creates draft
        when(support.resolveFinalUploadVersion(NS, SKILL_NAME, "1.0.0")).thenReturn("1.0.1");
        SkillUploadContext overwriteExistingNoDraft = new SkillUploadContext(NS, skill, noDraftMeta,
            buildVersionInfo(null, null), candidates, true, null, "next", false);
        assertEquals(SKILL_NAME, handler.uploadSkill(overwriteExistingNoDraft, support));
        
        // ACTION_DELETE_DRAFT_AND_CREATE replaces editing draft when targetVersion differs
        AiResource editingMeta = buildMeta(SKILL_NAME, "1.0.0", null);
        AiResource latestMeta = buildMeta(SKILL_NAME, null, null);
        when(support.resolveOverwriteDraftVersion(NS, SKILL_NAME, "1.0.0", "1.0.0"))
            .thenReturn("2.0.0");
        doAnswer(inv -> {
            AiResourceCasContext ctx = inv.getArgument(3);
            assertEquals(editingMeta.getId(), ctx.getExpectedResourceId());
            assertEquals("1.0.0", ctx.getExpectedWorkingVersion());
            assertEquals(AiResourceCasContext.WorkingPointer.EDITING,
                ctx.getExpectedWorkingPointer());
            AiResourceManager.VersionStorageDeleter deleter = inv.getArgument(4);
            AiResourceVersion v = new AiResourceVersion();
            v.setVersion("1.0.0");
            v.setStorage("{}");
            deleter.deleteStorage(v);
            return null;
        }).when(resourceManager).doDeleteDraft(eq(NS), eq(SKILL_NAME), eq(TYPE),
            any(AiResourceCasContext.class), any());
        when(resourceManager.findMeta(NS, SKILL_NAME, TYPE)).thenReturn(latestMeta);
        
        SkillUploadContext deleteAndCreate = new SkillUploadContext(NS, skill, editingMeta,
            buildVersionInfo("1.0.0", null), candidates, false,
            SkillUploadPrecheckResult.ACTION_DELETE_DRAFT_AND_CREATE, "replace", false);
        assertEquals(SKILL_NAME, handler.uploadSkill(deleteAndCreate, support));
        verify(support).deleteStoredSkillVersion(NS, SKILL_NAME, "1.0.0", "{}");
        
        // deleteDraftAndCreateUploadedSkill when latestMeta disappears -> NOT_FOUND
        when(resourceManager.findMeta(NS, SKILL_NAME, TYPE)).thenReturn(null);
        assertThrows(NacosApiException.class, () -> handler.uploadSkill(deleteAndCreate, support));
        
        // ACTION_OVERWRITE_DRAFT when targetVersion == editing -> overwrite in place
        when(support.resolveOverwriteDraftVersion(NS, SKILL_NAME, "1.0.0", "1.0.0"))
            .thenReturn("1.0.0");
        AiResourceVersion draftRow = new AiResourceVersion();
        draftRow.setVersion("1.0.0");
        draftRow.setStorage("{\"provider\":\"nacos_config\"}");
        when(resourceManager.requireDraftVersion(NS, SKILL_NAME, TYPE, "1.0.0"))
            .thenReturn(draftRow);
        SkillUploadContext overwriteSame = new SkillUploadContext(NS, skill, editingMeta,
            buildVersionInfo("1.0.0", null), candidates, false,
            SkillUploadPrecheckResult.ACTION_OVERWRITE_DRAFT, "upd", false);
        assertEquals(SKILL_NAME, handler.uploadSkill(overwriteSame, support));
        verify(resourceManager).updateVersionStorageAndDesc(eq(NS), eq(SKILL_NAME), eq(TYPE),
            eq("1.0.0"), anyString(), eq("upd"));
    }
    
    @Test
    void testCreateDraftBranches() throws Exception {
        Skill skill = buildSkill(SKILL_NAME);
        
        // Brand-new with basedOnVersion -> NOT_FOUND
        SkillCreateDraftContext newWithBase =
            new SkillCreateDraftContext(NS, SKILL_NAME, "1.0.0", null, skill, null, null, null);
        assertThrows(NacosApiException.class, () -> handler.createDraft(newWithBase, support));
        
        // Brand-new with null initialContent -> INVALID_PARAM
        SkillCreateDraftContext newNoContent =
            new SkillCreateDraftContext(NS, SKILL_NAME, null, null, null, null, null, null);
        assertThrows(NacosApiException.class, () -> handler.createDraft(newNoContent, support));
        
        // Existing meta with null versionInfo (falls back to requireVersionInfo) and blank base + null content -> INVALID_PARAM
        AiResource meta = buildMeta(SKILL_NAME, null, null);
        when(resourceManager.resolveBaseVersion(NS, SKILL_NAME, TYPE, meta, null)).thenReturn(null);
        when(support.resolveSpecifiedDraftVersion(NS, SKILL_NAME, "1.0.0", null, null))
            .thenReturn("1.0.0");
        SkillCreateDraftContext existingBlankBaseNoContent =
            new SkillCreateDraftContext(NS, SKILL_NAME, null, "1.0.0", null, null, meta, null);
        assertThrows(NacosApiException.class,
            () -> handler.createDraft(existingBlankBaseNoContent, support));
        
        // Existing meta with blank base + initialContent -> creates draft from initialContent
        SkillCreateDraftContext existingBlankBaseWithContent = new SkillCreateDraftContext(NS,
            SKILL_NAME, null, "1.0.0", skill, "msg", meta, buildVersionInfo(null, null));
        assertEquals("1.0.0", handler.createDraft(existingBlankBaseWithContent, support));
        
        // Existing meta with non-blank base + initialContent -> INVALID_PARAM
        when(resourceManager.resolveBaseVersion(NS, SKILL_NAME, TYPE, meta, "0.0.1"))
            .thenReturn("0.0.1");
        when(support.resolveSpecifiedDraftVersion(NS, SKILL_NAME, "1.0.0", "0.0.1", "0.0.1"))
            .thenReturn("1.0.0");
        SkillCreateDraftContext existingBaseWithContent = new SkillCreateDraftContext(NS,
            SKILL_NAME, "0.0.1", "1.0.0", skill, null, meta, buildVersionInfo(null, null));
        assertThrows(NacosApiException.class,
            () -> handler.createDraft(existingBaseWithContent, support));
        
        // Existing meta with non-blank base + null baseVersionRow + commitMsg
        when(resourceManager.findVersion(NS, SKILL_NAME, TYPE, "0.0.1")).thenReturn(null);
        when(support.loadSkillFromStorage(NS, SKILL_NAME, "0.0.1", null)).thenReturn(skill);
        SkillCreateDraftContext forkNullRow = new SkillCreateDraftContext(NS, SKILL_NAME, "0.0.1",
            "1.0.0", null, "forked", meta, buildVersionInfo(null, null));
        assertEquals("1.0.0", handler.createDraft(forkNullRow, support));
        verify(resourceManager).insertVersionRow(eq(NS), eq(SKILL_NAME), eq(TYPE), anyString(),
            eq(AiResourceConstants.VERSION_STATUS_DRAFT), eq("1.0.0"), eq("forked"),
            anyString());
    }
    
    @Test
    @SuppressWarnings("unchecked")
    void testSubmitPipelineCallbackAndRedraft() throws Exception {
        AiResource meta = buildMeta(SKILL_NAME, "1.0.0", null);
        ResourceVersionInfo info = buildVersionInfo("1.0.0", null);
        AiResourceVersion draftRow = new AiResourceVersion();
        draftRow.setVersion("1.0.0");
        draftRow.setStorage("{}");
        Skill skill = buildSkill(SKILL_NAME);
        
        when(resourceManager.resolveSubmitTarget(info, "1.0.0", TYPE, SKILL_NAME))
            .thenReturn("1.0.0");
        when(resourceManager.prepareSubmitVersion(NS, SKILL_NAME, TYPE, "1.0.0"))
            .thenReturn(draftRow);
        when(support.loadSkillFromStorage(NS, SKILL_NAME, "1.0.0", "{}")).thenReturn(skill);
        when(pipelineExecutor.isPipelineAvailable(PublishPipelineResourceType.SKILL))
            .thenReturn(true);
        
        // Case 1: runPipelineExecution returns false -> publishes immediately
        when(resourceManager.runPipelineExecution(eq(NS), eq(SKILL_NAME), eq(TYPE), eq("1.0.0"),
            any(), eq(pipelineExecutor), any())).thenReturn(false);
        AiResourceVersion published = new AiResourceVersion();
        published.setVersion("1.0.0");
        when(resourceManager.doPublish(NS, SKILL_NAME, TYPE, "1.0.0", true)).thenReturn(published);
        
        SkillVersionDraftContext submitCtx =
            new SkillVersionDraftContext(NS, SKILL_NAME, "1.0.0", meta, info);
        assertEquals("1.0.0", handler.submit(submitCtx, support));
        verify(support).updateFormalVersionManifest(NS, SKILL_NAME, "1.0.0", published);
        
        // Case 2: runPipelineExecution returns true -> exercise callback branches
        ArgumentCaptor<PipelineCallback> cbCaptor = ArgumentCaptor.forClass(PipelineCallback.class);
        when(resourceManager.runPipelineExecution(eq(NS), eq(SKILL_NAME), eq(TYPE), eq("1.0.0"),
            any(), eq(pipelineExecutor), cbCaptor.capture())).thenReturn(true);
        assertEquals("1.0.0", handler.submit(submitCtx, support));
        
        PipelineCallback callback = cbCaptor.getValue();
        // null result -> early return
        callback.onComplete(null);
        // REJECTED result -> early return
        PipelineExecutionResult rejected = new PipelineExecutionResult();
        rejected.setStatus(PipelineExecutionStatus.REJECTED);
        callback.onComplete(rejected);
        verify(support, never()).publishApprovedBySystem(anyString(), anyString(), anyString());
        
        // APPROVED result with auto-publish enabled and failure caught
        MockEnvironment mockEnv = new MockEnvironment();
        mockEnv.setProperty("nacos.ai.skill.auto-publish-after-review.enabled", "true");
        EnvUtil.setEnvironment(mockEnv);
        PipelineExecutionResult approved = new PipelineExecutionResult();
        approved.setStatus(PipelineExecutionStatus.APPROVED);
        doThrow(new RuntimeException("auto publish boom")).when(support)
            .publishApprovedBySystem(NS, SKILL_NAME, "1.0.0");
        callback.onComplete(approved);
        verify(support).publishApprovedBySystem(NS, SKILL_NAME, "1.0.0");
        
        // Redraft blank version -> INVALID_PARAM
        SkillVersionDraftContext blankRedraft =
            new SkillVersionDraftContext(NS, SKILL_NAME, "  ", meta, info);
        assertThrows(NacosApiException.class, () -> handler.redraft(blankRedraft, support));
        
        // Redraft valid version -> delegates to doRedraft
        SkillVersionDraftContext validRedraft =
            new SkillVersionDraftContext(NS, SKILL_NAME, "1.0.0", meta, info);
        handler.redraft(validRedraft, support);
        verify(resourceManager).doRedraft(NS, SKILL_NAME, TYPE, "1.0.0");
    }
    
    @Test
    void testSubmitMissingStorageFileFailsBeforeMovingToReviewing() throws Exception {
        AiResource meta = buildMeta("s-missing", "0.0.1", null);
        ResourceVersionInfo info = buildVersionInfo("0.0.1", null);
        AiResourceVersion draftRow = new AiResourceVersion();
        draftRow.setVersion("0.0.1");
        draftRow.setStatus(AiResourceConstants.VERSION_STATUS_DRAFT);
        draftRow.setStorage("{\"files\":[\"SKILL.md\"]}");
        
        when(resourceManager.resolveSubmitTarget(info, "0.0.1", TYPE, "s-missing"))
            .thenReturn("0.0.1");
        when(resourceManager.prepareSubmitVersion(NS, "s-missing", TYPE, "0.0.1"))
            .thenReturn(draftRow);
        when(support.loadSkillFromStorage(NS, "s-missing", "0.0.1", "{\"files\":[\"SKILL.md\"]}"))
            .thenThrow(new NacosException(NacosException.NOT_FOUND, "SKILL.md missing"));
        
        SkillVersionDraftContext ctx =
            new SkillVersionDraftContext(NS, "s-missing", "0.0.1", meta, info);
        NacosException ex = assertThrows(NacosException.class, () -> handler.submit(ctx, support));
        assertEquals(NacosException.NOT_FOUND, ex.getErrCode());
        
        verify(resourceManager, never()).moveToReviewing(anyString(), anyString(), anyString(),
            anyString(), any(), any());
        verify(resourceManager, never()).runPipelineExecution(anyString(), anyString(), anyString(),
            anyString(), any(), any(), any());
    }
    
    @Test
    void testSubmitReloadsUpdatedStorageAfterMoveToReviewing() throws Exception {
        ResourceVersionInfo info = buildVersionInfo("0.0.1", null);
        String oldStorage = "{\"files\":[\"SKILL.md\"],\"contentMd5\":\"old\"}";
        String newStorage = "{\"files\":[\"SKILL.md\"],\"contentMd5\":\"new\"}";
        
        AiResourceVersion initialRow = new AiResourceVersion();
        initialRow.setVersion("0.0.1");
        initialRow.setStatus(AiResourceConstants.VERSION_STATUS_DRAFT);
        initialRow.setStorage(oldStorage);
        
        AiResourceVersion updatedRow = new AiResourceVersion();
        updatedRow.setVersion("0.0.1");
        updatedRow.setStatus(AiResourceConstants.VERSION_STATUS_REVIEWING);
        updatedRow.setStorage(newStorage);
        
        Skill oldSkill = buildSkill("s-concurrent");
        oldSkill.setSkillMd("old-md");
        Skill newSkill = buildSkill("s-concurrent");
        newSkill.setSkillMd("new-md");
        ResourceFileContent newFile = new ResourceFileContent();
        newFile.setFilePath("SKILL.md");
        newFile.setContent("new-md");
        
        when(resourceManager.resolveSubmitTarget(info, "0.0.1", TYPE, "s-concurrent"))
            .thenReturn("0.0.1");
        when(resourceManager.prepareSubmitVersion(NS, "s-concurrent", TYPE, "0.0.1"))
            .thenReturn(initialRow);
        when(support.loadSkillFromStorage(NS, "s-concurrent", "0.0.1", oldStorage))
            .thenReturn(oldSkill);
        when(resourceManager.findVersion(NS, "s-concurrent", TYPE, "0.0.1"))
            .thenReturn(updatedRow);
        when(support.loadSkillFromStorage(NS, "s-concurrent", "0.0.1", newStorage))
            .thenReturn(newSkill);
        when(support.buildPipelineFiles(newSkill)).thenReturn(Collections.singletonList(newFile));
        when(pipelineExecutor.isPipelineAvailable(PublishPipelineResourceType.SKILL))
            .thenReturn(true);
        when(resourceManager.runPipelineExecution(eq(NS), eq("s-concurrent"), eq(TYPE), eq("0.0.1"),
            any(SkillPipelineContext.class), eq(pipelineExecutor), any(PipelineCallback.class)))
            .thenReturn(true);
        
        AiResource meta = buildMeta("s-concurrent", "0.0.1", null);
        SkillVersionDraftContext ctx =
            new SkillVersionDraftContext(NS, "s-concurrent", "0.0.1", meta, info);
        assertEquals("0.0.1", handler.submit(ctx, support));
        
        ArgumentCaptor<SkillPipelineContext> ctxCaptor =
            ArgumentCaptor.forClass(SkillPipelineContext.class);
        verify(resourceManager).runPipelineExecution(eq(NS), eq("s-concurrent"), eq(TYPE),
            eq("0.0.1"), ctxCaptor.capture(), eq(pipelineExecutor), any(PipelineCallback.class));
        assertEquals("new-md", ctxCaptor.getValue().getFiles().get(0).getContent());
    }
    
    @Test
    void testSubmitRollsBackToDraftWhenPostLockReloadFails() throws Exception {
        ResourceVersionInfo info = buildVersionInfo("0.0.1", null);
        String oldStorage = "{\"files\":[\"SKILL.md\"],\"contentMd5\":\"old\"}";
        String brokenStorage = "{\"files\":[\"SKILL.md\",\"gone.txt\"],\"contentMd5\":\"new\"}";
        
        AiResourceVersion initialRow = new AiResourceVersion();
        initialRow.setVersion("0.0.1");
        initialRow.setStatus(AiResourceConstants.VERSION_STATUS_DRAFT);
        initialRow.setStorage(oldStorage);
        
        AiResourceVersion reviewingRow = new AiResourceVersion();
        reviewingRow.setVersion("0.0.1");
        reviewingRow.setStatus(AiResourceConstants.VERSION_STATUS_REVIEWING);
        reviewingRow.setStorage(brokenStorage);
        
        AiResource meta = buildMeta("s-rollback-draft", "0.0.1", null);
        meta.setId(42L);
        
        when(resourceManager.resolveSubmitTarget(info, "0.0.1", TYPE, "s-rollback-draft"))
            .thenReturn("0.0.1");
        when(resourceManager.prepareSubmitVersion(NS, "s-rollback-draft", TYPE, "0.0.1"))
            .thenReturn(initialRow);
        when(support.loadSkillFromStorage(NS, "s-rollback-draft", "0.0.1", oldStorage))
            .thenReturn(buildSkill("s-rollback-draft"));
        when(resourceManager.findVersion(NS, "s-rollback-draft", TYPE, "0.0.1"))
            .thenReturn(reviewingRow);
        when(support.loadSkillFromStorage(NS, "s-rollback-draft", "0.0.1", brokenStorage))
            .thenThrow(new NacosException(NacosException.NOT_FOUND, "gone.txt missing"));
        when(resourceManager.revertMoveToReviewing(NS, "s-rollback-draft", TYPE, "0.0.1",
            AiResourceConstants.VERSION_STATUS_DRAFT, null, meta)).thenReturn(true);
        
        SkillVersionDraftContext ctx =
            new SkillVersionDraftContext(NS, "s-rollback-draft", "0.0.1", meta, info);
        NacosException ex = assertThrows(NacosException.class, () -> handler.submit(ctx, support));
        assertEquals(NacosException.NOT_FOUND, ex.getErrCode());
        
        verify(resourceManager).revertMoveToReviewing(NS, "s-rollback-draft", TYPE, "0.0.1",
            AiResourceConstants.VERSION_STATUS_DRAFT, null, meta);
    }
    
    @Test
    void testSubmitRollsBackToReviewedWhenPostLockReloadFails() throws Exception {
        ResourceVersionInfo info = buildVersionInfo(null, "0.0.1");
        String oldStorage = "{\"files\":[\"SKILL.md\"],\"contentMd5\":\"old\"}";
        String brokenStorage = "{\"files\":[\"SKILL.md\",\"gone.txt\"],\"contentMd5\":\"new\"}";
        
        AiResourceVersion initialRow = new AiResourceVersion();
        initialRow.setVersion("0.0.1");
        initialRow.setStatus(AiResourceConstants.VERSION_STATUS_REVIEWED);
        initialRow.setStorage(oldStorage);
        
        AiResourceVersion reviewingRow = new AiResourceVersion();
        reviewingRow.setVersion("0.0.1");
        reviewingRow.setStatus(AiResourceConstants.VERSION_STATUS_REVIEWING);
        reviewingRow.setStorage(brokenStorage);
        
        AiResource meta = buildMeta("s-rollback-reviewed", null, "0.0.1");
        when(resourceManager.resolveSubmitTarget(info, "0.0.1", TYPE, "s-rollback-reviewed"))
            .thenReturn("0.0.1");
        when(resourceManager.prepareSubmitVersion(NS, "s-rollback-reviewed", TYPE, "0.0.1"))
            .thenReturn(initialRow);
        when(support.loadSkillFromStorage(NS, "s-rollback-reviewed", "0.0.1", oldStorage))
            .thenReturn(buildSkill("s-rollback-reviewed"));
        when(resourceManager.findVersion(NS, "s-rollback-reviewed", TYPE, "0.0.1"))
            .thenReturn(reviewingRow);
        when(support.loadSkillFromStorage(NS, "s-rollback-reviewed", "0.0.1", brokenStorage))
            .thenThrow(new NacosException(NacosException.NOT_FOUND, "gone.txt missing"));
        when(resourceManager.revertMoveToReviewing(NS, "s-rollback-reviewed", TYPE, "0.0.1",
            AiResourceConstants.VERSION_STATUS_REVIEWED, null, meta)).thenReturn(true);
        
        SkillVersionDraftContext ctx =
            new SkillVersionDraftContext(NS, "s-rollback-reviewed", "0.0.1", meta, info);
        assertThrows(NacosException.class, () -> handler.submit(ctx, support));
        
        verify(resourceManager).revertMoveToReviewing(NS, "s-rollback-reviewed", TYPE, "0.0.1",
            AiResourceConstants.VERSION_STATUS_REVIEWED, null, meta);
    }
    
    private static Skill buildSkill(String name) {
        Skill skill = new Skill();
        skill.setName(name);
        skill.setDescription("desc");
        skill.setSkillMd("---\nname: " + name + "\ndescription: desc\n---\nbody");
        return skill;
    }
    
    private static AiResource buildMeta(String name, String editing, String reviewing) {
        AiResource meta = new AiResource();
        meta.setNamespaceId(NS);
        meta.setName(name);
        meta.setType(TYPE);
        meta.setStatus(AiResourceConstants.META_STATUS_ENABLE);
        meta.setVersionInfo(JacksonUtils.toJson(buildVersionInfo(editing, reviewing)));
        return meta;
    }
    
    private static ResourceVersionInfo buildVersionInfo(String editing, String reviewing) {
        ResourceVersionInfo info = new ResourceVersionInfo();
        info.setEditingVersion(editing);
        info.setReviewingVersion(reviewing);
        return info;
    }
}
