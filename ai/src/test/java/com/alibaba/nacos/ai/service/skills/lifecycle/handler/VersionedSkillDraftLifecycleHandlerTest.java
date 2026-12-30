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
import com.alibaba.nacos.ai.service.resource.AiResourceCasContext;
import com.alibaba.nacos.ai.service.resource.AiResourceManager;
import com.alibaba.nacos.ai.service.resource.NumberedDraftManager;
import com.alibaba.nacos.ai.service.resource.ResourceVersionInfo;
import com.alibaba.nacos.ai.service.skills.lifecycle.SkillDraftGovernanceExtension;
import com.alibaba.nacos.ai.service.skills.lifecycle.SkillDraftSupport;
import com.alibaba.nacos.ai.service.skills.lifecycle.context.SkillCreateDraftContext;
import com.alibaba.nacos.ai.service.skills.lifecycle.context.SkillUploadContext;
import com.alibaba.nacos.ai.service.skills.lifecycle.context.SkillUploadVersionCandidate;
import com.alibaba.nacos.ai.service.skills.lifecycle.context.SkillVersionDraftContext;
import com.alibaba.nacos.ai.storage.AiResourceStorageContext;
import com.alibaba.nacos.ai.storage.AiResourceStorageOperation;
import com.alibaba.nacos.api.ai.model.skills.Skill;
import com.alibaba.nacos.api.ai.model.skills.SkillUploadPrecheckResult;
import com.alibaba.nacos.api.exception.api.NacosApiException;
import com.alibaba.nacos.common.utils.JacksonUtils;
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
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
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
        NumberedDraftManager drafts = mock(NumberedDraftManager.class);
        lenient().when(resourceManager.numberedDrafts()).thenReturn(drafts);
        lenient().doAnswer(call -> {
            NumberedDraftManager.FileWriter writer = call.getArgument(5);
            if (writer != null) {
                call.<AiResourceVersion>getArgument(2).setStorage(writer.write());
            }
            return null;
        }).when(drafts).save(any(), any(), any(), any(), any(), any(), any());
        originalEnv = EnvUtil.getEnvironment();
        EnvUtil.setEnvironment(new MockEnvironment());
        lenient().when(support.resourceManager()).thenReturn(resourceManager);
        lenient().when(support.publishPipelineExecutor()).thenReturn(pipelineExecutor);
        lenient().when(support.governanceExtension())
            .thenReturn(SkillDraftGovernanceExtension.NOOP);
        lenient().when(support.resolveStorageProvider(any(AiResourceStorageContext.class)))
            .thenReturn("nacos_config");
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
        verify(support).resolveStorageProvider(new AiResourceStorageContext(NS, TYPE, SKILL_NAME,
            "1.0.0", null, AiResourceStorageOperation.CREATE_RESOURCE, "VERSIONED"));
        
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
        verify(support).resolveStorageProvider(new AiResourceStorageContext(NS, TYPE, SKILL_NAME,
            "1.0.1", null, AiResourceStorageOperation.CREATE_VERSION, "VERSIONED"));
        
        // ACTION_DELETE_DRAFT_AND_CREATE replaces editing draft when targetVersion differs
        AiResource editingMeta = buildMeta(SKILL_NAME, "1.0.0", null);
        when(support.resolveOverwriteDraftVersion(NS, SKILL_NAME, "1.0.0", "1.0.0"))
            .thenReturn("2.0.0");
        AiResourceVersion previous = NumberedDraftManager.target(NS, SKILL_NAME, TYPE, "1.0.0");
        previous.setStorage("{}");
        when(resourceManager.requireDraftVersion(NS, SKILL_NAME, TYPE, "1.0.0"))
            .thenReturn(previous);
        
        SkillUploadContext deleteAndCreate = new SkillUploadContext(NS, skill, editingMeta,
            buildVersionInfo("1.0.0", null), candidates, false,
            SkillUploadPrecheckResult.ACTION_DELETE_DRAFT_AND_CREATE, "replace", false);
        assertEquals(SKILL_NAME, handler.uploadSkill(deleteAndCreate, support));
        verify(resourceManager.numberedDrafts()).save(eq(editingMeta), eq(previous),
            argThat(row -> "2.0.0".equals(row.getVersion())), any(), any(), any(), any());
        verify(support, never()).deleteStoredSkillVersion(any(), any(), any(), any());
        verify(support).resolveStorageProvider(new AiResourceStorageContext(NS, TYPE, SKILL_NAME,
            "2.0.0", null, AiResourceStorageOperation.CREATE_VERSION, "VERSIONED"));
        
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
        verify(resourceManager.numberedDrafts()).save(eq(editingMeta), eq(draftRow),
            argThat(row -> "upd".equals(row.getDesc())), any(), any(), any(), any());
    }
    
    @Test
    void testSelectionFailureKeepsEditingDraft() throws Exception {
        AiResource meta = buildMeta(SKILL_NAME, "1.0.0", null);
        List<SkillUploadVersionCandidate> candidates =
            List.of(new SkillUploadVersionCandidate("2.0.0", "frontmatter"));
        when(support.resolveUploadTargetVersion(NS, SKILL_NAME, meta, candidates))
            .thenReturn("2.0.0");
        when(support.resolveOverwriteDraftVersion(NS, SKILL_NAME, "2.0.0", "1.0.0"))
            .thenReturn("2.0.0");
        when(support.resolveStorageProvider(new AiResourceStorageContext(NS, TYPE, SKILL_NAME,
            "2.0.0", null, AiResourceStorageOperation.CREATE_VERSION, "VERSIONED")))
            .thenThrow(new IllegalStateException("selection failed"));
        SkillUploadContext context = new SkillUploadContext(NS, buildSkill(SKILL_NAME), meta,
            buildVersionInfo("1.0.0", null), candidates, false,
            SkillUploadPrecheckResult.ACTION_DELETE_DRAFT_AND_CREATE, "replace", false);
        assertThrows(IllegalStateException.class, () -> handler.uploadSkill(context, support));
        verify(resourceManager, never()).doDeleteDraft(any(), any(), any(),
            any(AiResourceCasContext.class), any());
        verify(support, never()).writeSkillToStorage(any(), any(), any(), any());
    }
    
    @Test
    void testOverwriteUsesPersistedProviderWithoutSelection() throws Exception {
        AiResourceVersion draft = NumberedDraftManager.target(NS, SKILL_NAME, TYPE, "1.0.0");
        draft.setStorage("{\"provider\":\"existing\"}");
        when(resourceManager.requireDraftVersion(NS, SKILL_NAME, TYPE, "1.0.0")).thenReturn(draft);
        when(support.parseStorageProvider(draft.getStorage())).thenReturn("existing");
        Skill skill = buildSkill(SKILL_NAME);
        handler.overwriteEditingDraft(NS, skill, buildMeta(SKILL_NAME, "1.0.0", null),
            "1.0.0", null, support);
        verify(support).writeSkillToStorage(NS, skill, "1.0.0", "existing");
        verify(support, never()).resolveStorageProvider(any());
        verify(support, never()).resolveStorageProvider();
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
        AiResourceStorageContext target = new AiResourceStorageContext(NS, TYPE, SKILL_NAME,
            "1.0.0", null, AiResourceStorageOperation.CREATE_VERSION, "VERSIONED");
        verify(support).resolveStorageProvider(target);
        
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
        when(support.loadSkillFromStorage(NS, SKILL_NAME, "0.0.1", null, false)).thenReturn(skill);
        SkillCreateDraftContext forkNullRow = new SkillCreateDraftContext(NS, SKILL_NAME, "0.0.1",
            "1.0.0", null, "forked", meta, buildVersionInfo(null, null));
        assertEquals("1.0.0", handler.createDraft(forkNullRow, support));
        verify(support, times(2)).resolveStorageProvider(target);
        verify(resourceManager.numberedDrafts()).save(eq(meta), any(),
            argThat(row -> "1.0.0".equals(row.getVersion()) && "forked".equals(row.getDesc())),
            any(), any(), any(), any());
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
        when(resourceManager.requireSubmitVersion(NS, SKILL_NAME, TYPE, "1.0.0"))
            .thenReturn(draftRow);
        when(support.loadSkillFromStorage(NS, SKILL_NAME, "1.0.0", "{}", false)).thenReturn(skill);
        SkillVersionDraftContext submitCtx =
            new SkillVersionDraftContext(NS, SKILL_NAME, "1.0.0", meta, info);
        assertEquals("1.0.0", handler.submit(submitCtx, support));
        ArgumentCaptor<NumberedDraftManager.Published> onPublished =
            ArgumentCaptor.forClass(NumberedDraftManager.Published.class);
        verify(resourceManager.numberedDrafts()).submit(eq(meta), eq(draftRow), any(),
            eq(pipelineExecutor), any(), onPublished.capture());
        onPublished.getValue().accept(draftRow);
        verify(support).updateFormalVersionManifest(NS, SKILL_NAME, "1.0.0", draftRow);
        
        // Redraft blank version -> INVALID_PARAM
        SkillVersionDraftContext blankRedraft =
            new SkillVersionDraftContext(NS, SKILL_NAME, "  ", meta, info);
        assertThrows(NacosApiException.class, () -> handler.redraft(blankRedraft, support));
        
        // Redraft valid version -> delegates to doRedraft
        SkillVersionDraftContext validRedraft =
            new SkillVersionDraftContext(NS, SKILL_NAME, "1.0.0", meta, info);
        handler.redraft(validRedraft, support);
        verify(resourceManager.numberedDrafts()).redraft(NS, SKILL_NAME, TYPE, "1.0.0");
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
