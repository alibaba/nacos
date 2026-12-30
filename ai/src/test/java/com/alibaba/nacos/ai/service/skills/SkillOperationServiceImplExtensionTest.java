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

import com.alibaba.nacos.ai.constant.AiResourceConstants;
import com.alibaba.nacos.ai.constant.Constants;
import com.alibaba.nacos.ai.model.AiResource;
import com.alibaba.nacos.ai.model.AiResourceVersion;
import com.alibaba.nacos.ai.model.skills.SkillIndexManifest;
import com.alibaba.nacos.ai.pipeline.PublishPipelineExecutor;
import com.alibaba.nacos.ai.service.repository.AiResourcePersistService;
import com.alibaba.nacos.ai.service.repository.AiResourceVersionPersistService;
import com.alibaba.nacos.ai.service.repository.QueryCondition;
import com.alibaba.nacos.ai.service.resource.AiResourceManager;
import com.alibaba.nacos.ai.service.resource.NumberedDraftManager;
import com.alibaba.nacos.ai.service.resource.ResourceVersionInfo;
import com.alibaba.nacos.ai.service.search.AiResourceIndexMaintenanceService;
import com.alibaba.nacos.ai.service.skills.lifecycle.SkillDraftGovernanceExtension;
import com.alibaba.nacos.ai.service.skills.lifecycle.SkillDraftSupport;
import com.alibaba.nacos.ai.service.skills.lifecycle.context.SkillUploadVersionCandidate;
import com.alibaba.nacos.ai.service.skills.mode.SkillDraftModeRouter;
import com.alibaba.nacos.ai.storage.AiResourceStorageContext;
import com.alibaba.nacos.ai.storage.AiResourceStorageOperation;
import com.alibaba.nacos.ai.storage.AiResourceStorageProviderDecider;
import com.alibaba.nacos.ai.storage.AiResourceStorageProviderRouter;
import com.alibaba.nacos.ai.utils.AiResourceVersionStorageJsonUtil;
import com.alibaba.nacos.ai.utils.SkillArchiveCodec;
import com.alibaba.nacos.ai.utils.SkillContentDigestUtils;
import com.alibaba.nacos.ai.utils.SkillZipParser;
import com.alibaba.nacos.api.ai.model.skills.BatchUploadItemResult;
import com.alibaba.nacos.api.ai.model.skills.BatchUploadResult;
import com.alibaba.nacos.api.ai.model.skills.Skill;
import com.alibaba.nacos.api.ai.model.skills.SkillMeta;
import com.alibaba.nacos.api.ai.model.skills.SkillResource;
import com.alibaba.nacos.api.ai.model.skills.SkillSummary;
import com.alibaba.nacos.api.ai.model.skills.SkillUploadPrecheckResult;
import com.alibaba.nacos.api.ai.model.skills.SkillUtils;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.exception.api.NacosApiException;
import com.alibaba.nacos.api.model.Page;
import com.alibaba.nacos.common.utils.JacksonUtils;
import com.alibaba.nacos.plugin.ai.storage.AiResourceStorageRouter;
import com.alibaba.nacos.plugin.ai.storage.model.StorageKey;
import com.alibaba.nacos.plugin.ai.storage.spi.AiResourceStorage;
import com.alibaba.nacos.plugin.visibility.constant.VisibilityConstants;
import com.alibaba.nacos.sys.env.EnvUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Targeted coverage tests for extension wiring, support callbacks, and version/storage branches
 * in {@link SkillOperationServiceImpl}.
 *
 * @author nacos
 */
@ExtendWith(MockitoExtension.class)
class SkillOperationServiceImplExtensionTest {
    
    private static final String NS = "public";
    
    private static final String TYPE = Constants.Skills.RESOURCE_TYPE_SKILL;
    
    @Mock
    private AiResourcePersistService aiResourcePersistService;
    
    @Mock
    private AiResourceVersionPersistService aiResourceVersionPersistService;
    
    @Mock
    private PublishPipelineExecutor publishPipelineExecutor;
    
    @Mock
    private SkillIndexManifestService manifestService;
    
    @Mock
    private AiResourceManager resourceManager;
    
    @Mock
    private AiResourceIndexMaintenanceService indexMaintenanceService;
    
    @Mock
    private AiResourceStorage mockStorage;
    
    private SkillOperationServiceImpl service;
    
    private ConfigurableEnvironment originalEnv;
    
    @BeforeEach
    void setUp() throws Exception {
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
        lenient().when(mockStorage.type()).thenReturn("nacos_config");
        AiResourceStorageRouter.reset();
        AiResourceStorageRouter.join(mockStorage);
        service = new SkillOperationServiceImpl(aiResourcePersistService,
            aiResourceVersionPersistService, publishPipelineExecutor, manifestService,
            resourceManager, SkillDraftModeRouter.createDefault(), SkillModelExtension.DEFAULT,
            SkillDraftGovernanceExtension.NOOP, SkillRuntimeQueryExtension.NOOP);
        service.setAiResourceIndexMaintenanceService(indexMaintenanceService);
    }
    
    @AfterEach
    void tearDown() {
        AiResourceStorageRouter.reset();
        EnvUtil.setEnvironment(originalEnv);
    }
    
    @Test
    @SuppressWarnings("unchecked")
    void testObjectProviderAndNullExtensionConstructors() {
        SkillOperationServiceImpl nullProviders = new SkillOperationServiceImpl(
            aiResourcePersistService, aiResourceVersionPersistService, publishPipelineExecutor,
            manifestService, resourceManager, (ObjectProvider<SkillDraftModeRouter>) null,
            (ObjectProvider<SkillModelExtension>) null,
            (ObjectProvider<SkillDraftGovernanceExtension>) null,
            (ObjectProvider<SkillRuntimeQueryExtension>) null);
        assertNotNull(nullProviders);
        
        ObjectProvider<SkillDraftModeRouter> routerProvider = mock(ObjectProvider.class);
        ObjectProvider<SkillModelExtension> modelProvider = mock(ObjectProvider.class);
        ObjectProvider<SkillDraftGovernanceExtension> govProvider = mock(ObjectProvider.class);
        ObjectProvider<SkillRuntimeQueryExtension> runtimeProvider = mock(ObjectProvider.class);
        when(routerProvider.getIfAvailable(any(Supplier.class)))
            .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
        when(modelProvider.getIfAvailable(any(Supplier.class)))
            .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
        when(govProvider.getIfAvailable(any(Supplier.class)))
            .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
        when(runtimeProvider.getIfAvailable(any(Supplier.class)))
            .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
        
        SkillOperationServiceImpl fromProviders = new SkillOperationServiceImpl(
            aiResourcePersistService, aiResourceVersionPersistService, publishPipelineExecutor,
            manifestService, resourceManager, routerProvider, modelProvider, govProvider,
            runtimeProvider);
        assertNotNull(fromProviders);
        
        SkillOperationServiceImpl nullDirect = new SkillOperationServiceImpl(
            aiResourcePersistService, aiResourceVersionPersistService, publishPipelineExecutor,
            manifestService, resourceManager, (SkillDraftModeRouter) null, null, null, null);
        assertNotNull(nullDirect);
    }
    
    @Test
    void testBatchUploadParseFailuresAndGovernanceSkip() throws Exception {
        // Multi-folder zip: one folder without SKILL.md (NOT_A_SKILL), one with invalid SKILL.md (INVALID_SKILL)
        Map<String, String> entries = new HashMap<>();
        entries.put("not-a-skill/README.md", "hello");
        entries.put("invalid-skill/SKILL.md", "---\nname: Bad Name!\n---\nbody");
        byte[] zipBytes = buildZip(entries);
        BatchUploadResult batchResult = service.batchUploadSkillsFromZip(NS, zipBytes, false);
        assertEquals(2, batchResult.getResults().size());
        assertTrue(batchResult.getResults().stream()
            .anyMatch(i -> SkillUploadPrecheckResult.PRECHECK_CODE_NOT_A_SKILL
                .equals(i.getErrorCode())));
        assertTrue(batchResult.getResults().stream()
            .anyMatch(i -> SkillUploadPrecheckResult.PRECHECK_CODE_INVALID_SKILL
                .equals(i.getErrorCode())));
        
        // Batch upload with NO_RIGHT error -> populates owner from meta
        Map<String, String> validEntries = new HashMap<>();
        validEntries.put("owned-skill/SKILL.md",
            "---\nname: owned-skill\ndescription: desc\nversion: 9.9.9\n---\nbody");
        AiResource ownedMeta = buildMeta("owned-skill", null, null);
        ownedMeta.setOwner("alice");
        when(resourceManager.findMeta(NS, "owned-skill", TYPE)).thenReturn(ownedMeta);
        SkillDraftGovernanceExtension denyGov = new SkillDraftGovernanceExtension() {
            
            @Override
            public void validateExternalVersion(String version) throws NacosApiException {
                if ("9.9.9".equals(version)) {
                    throw new NacosApiException(NacosException.NO_RIGHT,
                        com.alibaba.nacos.api.model.v2.ErrorCode.ACCESS_DENIED, "denied");
                }
            }
        };
        SkillOperationServiceImpl denyService = new SkillOperationServiceImpl(
            aiResourcePersistService, aiResourceVersionPersistService, publishPipelineExecutor,
            manifestService, resourceManager, SkillDraftModeRouter.createDefault(),
            SkillModelExtension.DEFAULT, denyGov, SkillRuntimeQueryExtension.NOOP);
        BatchUploadResult noRightResult =
            denyService.batchUploadSkillsFromZip(NS, buildZip(validEntries), false);
        assertEquals(1, noRightResult.getResults().size());
        BatchUploadItemResult item = noRightResult.getResults().get(0);
        assertEquals(SkillUploadPrecheckResult.PRECHECK_CODE_NO_PERMISSION, item.getErrorCode());
        assertEquals("alice", item.getOwner());
        
        // Governance skips candidate during upload
        SkillDraftGovernanceExtension skipGov = new SkillDraftGovernanceExtension() {
            
            @Override
            public boolean shouldSkipUploadVersionCandidate(String rawVersion) {
                return "1.0.0".equals(rawVersion);
            }
            
            @Override
            public boolean normalizeFrontmatter(Skill skill, String authoritativeName,
                String resolvedVersion, boolean isFirstCreate) {
                return true;
            }
        };
        SkillOperationServiceImpl govService = new SkillOperationServiceImpl(
            aiResourcePersistService, aiResourceVersionPersistService, publishPipelineExecutor,
            manifestService, resourceManager, SkillDraftModeRouter.createDefault(),
            SkillModelExtension.DEFAULT, skipGov, SkillRuntimeQueryExtension.NOOP);
        when(resourceManager.findMeta(NS, "skip-skill", TYPE)).thenReturn(null);
        Map<String, String> skipEntries = new HashMap<>();
        skipEntries.put("skip-skill/SKILL.md",
            "---\nname: skip-skill\ndescription: desc\nversion: 1.0.0\n---\nbody");
        SkillUploadRequest uploadRequest = SkillUploadRequest.builder()
            .namespaceId(NS)
            .zipBytes(buildZip(skipEntries))
            .build();
        String uploaded = govService.uploadSkillFromZip(uploadRequest);
        assertEquals("skip-skill", uploaded);
    }
    
    @Test
    void testDetailListUpdateDeleteRedraftReferencesAndQueryBranches() throws Exception {
        // getSkillDetail with null version item, null/non-null timestamps
        AiResource meta = buildMeta("skill-d", null, null);
        meta.setGmtModified(null);
        when(resourceManager.findMeta(NS, "skill-d", TYPE)).thenReturn(meta);
        Page<AiResourceVersion> vPage = new Page<>();
        AiResourceVersion v1 = new AiResourceVersion();
        v1.setVersion("1.0.0");
        v1.setStatus(AiResourceConstants.VERSION_STATUS_ONLINE);
        v1.setGmtCreate(null);
        v1.setGmtModified(null);
        AiResourceVersion v2 = new AiResourceVersion();
        v2.setVersion("1.0.1");
        v2.setStatus(AiResourceConstants.VERSION_STATUS_DRAFT);
        v2.setGmtCreate(new Timestamp(1000L));
        v2.setGmtModified(new Timestamp(2000L));
        vPage.setPageItems(Arrays.asList(null, v1, v2));
        when(resourceManager.listVersions(NS, "skill-d", TYPE, null, 1, 200)).thenReturn(vPage);
        SkillMeta detail = service.getSkillDetail(NS, "skill-d");
        assertEquals(2, detail.getVersions().size());
        assertNull(detail.getUpdateTime());
        
        // getSkillDetail with null versionPage
        when(resourceManager.listVersions(NS, "skill-d", TYPE, null, 1, 200)).thenReturn(null);
        meta.setGmtModified(new Timestamp(3000L));
        SkillMeta detailNoVersions = service.getSkillDetail(NS, "skill-d");
        assertTrue(detailNoVersions.getVersions().isEmpty());
        assertEquals(3000L, detailNoVersions.getUpdateTime());
        
        // getSkillVersionDetail when meta == null
        when(resourceManager.findMeta(NS, "missing-skill", TYPE)).thenReturn(null);
        assertThrows(NacosApiException.class,
            () -> service.getSkillVersionDetail(NS, "missing-skill", "1.0.0"));
        
        // listSkills: accurate search, blur search, null page, null item in page, gmtModified non-null
        QueryCondition cond = new QueryCondition();
        when(resourceManager.generateLikeArgument(anyString()))
            .thenAnswer(inv -> inv.getArgument(0));
        when(resourceManager.buildQueryCondition(eq(NS), eq(TYPE), any(), any(), any(), any(),
            eq(VisibilityConstants.ACTION_READ))).thenReturn(cond);
        when(resourceManager.listMeta(eq(cond), anyInt(), anyInt())).thenReturn(null);
        Page<SkillSummary> emptyAcc = service.listSkills(NS, "skill-d",
            Constants.Skills.SEARCH_ACCURATE, null, null, null, null, 1, 10);
        assertTrue(emptyAcc.getPageItems().isEmpty());
        
        Page<AiResource> metaPage = new Page<>();
        metaPage.setTotalCount(1);
        metaPage.setPageItems(Arrays.asList(null, meta));
        when(resourceManager.listMeta(eq(cond), anyInt(), anyInt())).thenReturn(metaPage);
        Page<SkillSummary> blurList =
            service.listSkills(NS, "skill", "blur", null, null, null, null, 1, 10);
        assertEquals(1, blurList.getPageItems().size());
        assertEquals(3000L, blurList.getPageItems().get(0).getUpdateTime());
        
        // updateDraft blank description -> INVALID_PARAM
        Skill noDesc = new Skill();
        noDesc.setName("skill-d");
        noDesc.setDescription("  ");
        assertThrows(NacosApiException.class, () -> service.updateDraft(NS, noDesc, null));
        
        // deleteDraft when meta == null
        when(resourceManager.findMeta(NS, "no-meta", TYPE)).thenReturn(null);
        service.deleteDraft(NS, "no-meta");
        
        // redraft
        when(resourceManager.requireMeta(NS, "skill-d", TYPE)).thenReturn(meta);
        service.redraft(NS, "skill-d", "1.0.0");
        verify(resourceManager.numberedDrafts()).redraft(NS, "skill-d", TYPE, "1.0.0");
        
        // querySkill error & extension branches
        assertThrows(NacosApiException.class,
            () -> service.querySkill(NS, "missing-skill", null, null));
        
        // Direct load via runtimeQueryExtension
        Skill directSkill = new Skill();
        directSkill.setName("skill-d");
        SkillRuntimeQueryExtension directExt = new SkillRuntimeQueryExtension() {
            
            @Override
            public Skill loadDirectIfApplicable(String namespaceId, String skillName,
                String version, String label, AiResource m, SkillDraftSupport support) {
                return "direct".equals(label) ? directSkill : null;
            }
            
            @Override
            public String resolveManifestVersion(SkillIndexManifest manifest, String version,
                String label) {
                return "ext".equals(label) ? "EXT_V" : null;
            }
            
            @Override
            public boolean isQueryableManifestExtension(SkillIndexManifest manifest,
                String resolvedVersion) {
                return "EXT_V".equals(resolvedVersion);
            }
            
            @Override
            public boolean hasExtensionManifestContent(SkillIndexManifest manifest) {
                return true;
            }
        };
        SkillOperationServiceImpl extService = new SkillOperationServiceImpl(
            aiResourcePersistService, aiResourceVersionPersistService, publishPipelineExecutor,
            manifestService, resourceManager, SkillDraftModeRouter.createDefault(),
            SkillModelExtension.DEFAULT, SkillDraftGovernanceExtension.NOOP, directExt);
        assertSame(directSkill, extService.querySkill(NS, "skill-d", null, "direct"));
        
        // Manifest present, resolved blank -> NOT_FOUND
        SkillIndexManifest emptyManifest = new SkillIndexManifest();
        emptyManifest.setVersions(new HashMap<>());
        emptyManifest.setLabels(new HashMap<>());
        when(manifestService.query(NS, "skill-d")).thenReturn(emptyManifest);
        assertThrows(NacosApiException.class,
            () -> extService.querySkill(NS, "skill-d", null, "latest"));
        
        // Manifest has empty files for explicit version -> NOT_FOUND
        SkillIndexManifest emptyFilesManifest = new SkillIndexManifest();
        emptyFilesManifest.setVersions(Collections.singletonMap("1.0.0", Collections.emptyList()));
        when(manifestService.query(NS, "skill-d")).thenReturn(emptyFilesManifest);
        assertThrows(NacosApiException.class,
            () -> extService.querySkill(NS, "skill-d", "1.0.0", null));
        
        // Extension entry skips manifest.getVersions(), versionRow == null -> NOT_FOUND
        when(manifestService.query(NS, "skill-d")).thenReturn(emptyManifest);
        when(resourceManager.findVersion(NS, "skill-d", TYPE, "EXT_V")).thenReturn(null);
        assertThrows(NacosApiException.class,
            () -> extService.querySkill(NS, "skill-d", null, "ext"));
        
        // Extension entry + versionRow present -> loads skill
        AiResourceVersion extRow = new AiResourceVersion();
        extRow.setVersion("EXT_V");
        extRow.setStorage("{\"provider\":\"nacos_config\",\"files\":[\"SKILL.md\"]}");
        when(resourceManager.findVersion(NS, "skill-d", TYPE, "EXT_V")).thenReturn(extRow);
        when(mockStorage.get(any(StorageKey.class)))
            .thenReturn("---\nname: skill-d\ndescription: desc\n---\nbody"
                .getBytes(StandardCharsets.UTF_8));
        Skill loaded = extService.querySkill(NS, "skill-d", null, "ext");
        assertEquals("skill-d", loaded.getName());
    }
    
    @Test
    void testDraftSupportVersionHelpersAndStorageRecovery() throws Exception {
        SkillDraftSupport support =
            (SkillDraftSupport) ReflectionTestUtils.getField(service, "draftSupport");
        assertNotNull(support);
        assertSame(manifestService, support.manifestService());
        assertSame(SkillModelExtension.DEFAULT, support.modelExtension());
        assertEquals(Collections.singletonList("SKILL.md"),
            support.parseStorageFiles("{\"files\":[\"SKILL.md\"]}"));
        assertNull(support.parseStorageFiles("{\"files\":\"SKILL.md\"}"));
        assertEquals("nacos_config", support.parseStorageProvider("{\"provider\":\"  \"}"));
        
        // updateFormalVersionManifest with null published -> SERVER_ERROR
        assertThrows(NacosApiException.class,
            () -> support.updateFormalVersionManifest(NS, "s", "1.0.0", null));
        
        // scheduleSkillIndexMaintenance & refreshSkillIndexManifest (with extension manifest content & non-online row)
        support.scheduleSkillIndexMaintenance(NS, "s");
        verify(indexMaintenanceService).schedule(NS, TYPE, "s");
        
        SkillRuntimeQueryExtension hasExtContent = new SkillRuntimeQueryExtension() {
            
            @Override
            public boolean hasExtensionManifestContent(SkillIndexManifest manifest) {
                return true;
            }
        };
        SkillOperationServiceImpl refreshSvc = new SkillOperationServiceImpl(
            aiResourcePersistService, aiResourceVersionPersistService, publishPipelineExecutor,
            manifestService, resourceManager, SkillDraftModeRouter.createDefault(),
            SkillModelExtension.DEFAULT, SkillDraftGovernanceExtension.NOOP, hasExtContent);
        SkillDraftSupport refreshSupport =
            (SkillDraftSupport) ReflectionTestUtils.getField(refreshSvc, "draftSupport");
        AiResource meta = buildMeta("s", null, null);
        when(resourceManager.findMeta(NS, "s", TYPE)).thenReturn(meta);
        Page<AiResourceVersion> vp = new Page<>();
        AiResourceVersion draftRow = new AiResourceVersion();
        draftRow.setVersion("1.0.0");
        draftRow.setStatus(AiResourceConstants.VERSION_STATUS_DRAFT);
        vp.setPageItems(Collections.singletonList(draftRow));
        when(resourceManager.listVersions(NS, "s", TYPE, AiResourceConstants.VERSION_STATUS_ONLINE,
            1, 200)).thenReturn(vp);
        refreshSupport.refreshSkillIndexManifest(NS, "s");
        verify(manifestService).write(eq(NS), eq("s"), any(SkillIndexManifest.class));
        
        // Disabled skill must not write manifest during refreshSkillIndexManifest
        meta.setStatus(AiResourceConstants.META_STATUS_DISABLE);
        refreshSupport.refreshSkillIndexManifest(NS, "s");
        verify(manifestService, org.mockito.Mockito.times(1)).write(eq(NS), eq("s"),
            any(SkillIndexManifest.class));
        
        // resolveStrictUploadVersion: from _meta.json, from targetVersion, invalid format, blank skillMd, empty frontmatter
        Map<String, String> metaZipEntries = new HashMap<>();
        metaZipEntries.put("s/SKILL.md", "---\nname: s\ndescription: d\n---\nbody");
        metaZipEntries.put("s/_meta.json", "{\"version\":\"1.2.3\"}");
        byte[] metaJsonZip = buildZip(metaZipEntries);
        assertEquals("1.2.3", support.resolveStrictUploadVersion(null, metaJsonZip, null));
        assertEquals("2.0.0", support.resolveStrictUploadVersion("---\n---\nbody", null, "2.0.0"));
        assertThrows(NacosApiException.class,
            () -> support.resolveStrictUploadVersion(null, null, "bad-ver"));
        
        // resolveFinalUploadVersion: candidateExists with legacy-only (maxSemver == null), semver exists, numeric equal ("01.0.0" vs "1.0.0")
        assertEquals("1.0.1",
            support.resolveFinalUploadVersion(Collections.singletonList("1.0.0"), "1.0.0"));
        assertEquals("1.0.1",
            support.resolveFinalUploadVersion(Collections.singletonList("1.0.0"), "01.0.0"));
        assertEquals("v1",
            support.resolveFinalUploadVersion(Collections.singletonList("v2"), "v1"));
        assertEquals("0.0.1", support.resolveFinalUploadVersion(Collections.emptyList(), "0.0.1"));
        
        // resolveOverwriteDraftVersion: candidate > editing triggers resolveUploadVersionAfterDeletingDraft
        when(resourceManager.listExistingVersions(NS, "s", TYPE))
            .thenReturn(Arrays.asList("1.0.0", "1.0.1"));
        assertEquals("2.0.0", support.resolveOverwriteDraftVersion(NS, "s", "2.0.0", "1.0.1"));
        assertEquals("1.0.1", support.resolveOverwriteDraftVersion(NS, "s", "1.0.0", "1.0.1"));
        
        // resolvePrecheckTargetVersion: editing non-blank with invalid candidate -> editingVersion
        assertEquals("1.0.1", support.resolvePrecheckTargetVersion(
            SkillUploadVersionCandidate.empty(), Collections.singletonList("1.0.1"), "1.0.1"));
        
        // resolveSpecifiedDraftVersion: invalid format & legacy next draft version ("v2" -> "v3", empty -> "0.0.1")
        assertThrows(NacosApiException.class,
            () -> support.resolveSpecifiedDraftVersion(NS, "s", "bad!", null, null));
        when(resourceManager.listExistingVersions(NS, "s", TYPE))
            .thenReturn(Collections.singletonList("v2"));
        assertEquals("v3", support.resolveSpecifiedDraftVersion(NS, "s", null, null, null));
        when(resourceManager.listExistingVersions(NS, "s", TYPE))
            .thenReturn(Collections.emptyList());
        assertEquals("0.0.1", support.resolveSpecifiedDraftVersion(NS, "s", null, null, null));
        assertEquals("1.0.0",
            support.resolveSpecifiedDraftVersion(NS, "s", "1.0.0", null, "0.0.1"));
        
        // resolveFirstAvailableUploadVersionCandidate skips version <= editingVersion
        SkillUploadVersionCandidate smaller =
            new SkillUploadVersionCandidate("1.0.0", "frontmatter");
        SkillUploadVersionCandidate larger = new SkillUploadVersionCandidate("2.0.0", "target");
        assertEquals("2.0.0", support.resolveFirstAvailableUploadVersionCandidate(
            Arrays.asList(smaller, larger), Collections.singletonList("1.0.1"), "1.0.1")
            .getVersion());
        
        // resolveUploadVersionCandidates: null resource, bad _meta.json, null version in _meta.json, short semver "1.2"
        Method resolveCandidates = SkillOperationServiceImpl.class.getDeclaredMethod(
            "resolveUploadVersionCandidates", Skill.class, String.class);
        resolveCandidates.setAccessible(true);
        Skill noResSkill = new Skill();
        noResSkill.setName("s");
        noResSkill.setSkillMd("no frontmatter");
        noResSkill.setResource(null);
        @SuppressWarnings("unchecked")
        List<SkillUploadVersionCandidate> c1 =
            (List<SkillUploadVersionCandidate>) resolveCandidates.invoke(service, noResSkill,
                "1.2");
        assertEquals(1, c1.size());
        assertEquals("1.2.0", c1.get(0).getVersion());
        
        Skill badMetaJsonSkill = new Skill();
        badMetaJsonSkill.setName("s");
        badMetaJsonSkill.setSkillMd("no frontmatter");
        Map<String, SkillResource> resMap = new HashMap<>();
        SkillResource badMeta = new SkillResource();
        badMeta.setName("_meta.json");
        badMeta.setContent("{not-json");
        resMap.put(SkillUtils.generateResourceId("", "_meta.json"), badMeta);
        badMetaJsonSkill.setResource(resMap);
        @SuppressWarnings("unchecked")
        List<SkillUploadVersionCandidate> c2 =
            (List<SkillUploadVersionCandidate>) resolveCandidates.invoke(service,
                badMetaJsonSkill, null);
        assertTrue(c2.isEmpty());
        
        badMeta.setContent("{\"other\":1}");
        @SuppressWarnings("unchecked")
        List<SkillUploadVersionCandidate> c3 =
            (List<SkillUploadVersionCandidate>) resolveCandidates.invoke(service,
                badMetaJsonSkill, null);
        assertTrue(c3.isEmpty());
        
        badMeta.setContent("   ");
        @SuppressWarnings("unchecked")
        List<SkillUploadVersionCandidate> c4 =
            (List<SkillUploadVersionCandidate>) resolveCandidates.invoke(service,
                badMetaJsonSkill, null);
        assertTrue(c4.isEmpty());
        
        // normalizeShortSemverVersion with null & 3-part version
        Method normShort = SkillOperationServiceImpl.class
            .getDeclaredMethod("normalizeShortSemverVersion", String.class);
        normShort.setAccessible(true);
        assertNull(normShort.invoke(null, (Object) null));
        
        // writeSkillToStorage with null skillMd
        Skill nullMdSkill = new Skill();
        nullMdSkill.setName("s");
        nullMdSkill.setSkillMd(null);
        List<String> written =
            support.writeSkillToStorage(NS, nullMdSkill, "1.0.0", "nacos_config");
        assertEquals(Collections.singletonList("SKILL.md"), written);
        
        // deleteRemovedSkillStorageFiles branches: different physical version, empty previous files, actual removed file
        SkillDraftGovernanceExtension physGov = new SkillDraftGovernanceExtension() {
            
            @Override
            public String resolvePhysicalStorageVersion(String logicalVersion, String storageJson) {
                return storageJson.contains("diffPhys") ? "other-phys" : logicalVersion;
            }
            
            @Override
            public Skill recoverOnStorageFileNotFound(String namespaceId, String skillName,
                String version, String failedStorageJson, NacosException cause,
                SkillStorageLoader loader) throws NacosException {
                return loader.load("1.0.0", "nacos_config", Collections.singletonList("SKILL.md"),
                    failedStorageJson);
            }
        };
        SkillOperationServiceImpl physSvc = new SkillOperationServiceImpl(
            aiResourcePersistService, aiResourceVersionPersistService, publishPipelineExecutor,
            manifestService, resourceManager, SkillDraftModeRouter.createDefault(),
            SkillModelExtension.DEFAULT, physGov, SkillRuntimeQueryExtension.NOOP);
        SkillDraftSupport physSupport =
            (SkillDraftSupport) ReflectionTestUtils.getField(physSvc, "draftSupport");
        
        physSupport.deleteRemovedSkillStorageFiles(NS, "s", "1.0.0", "{\"diffPhys\":true}",
            "nacos_config", Collections.singletonList("SKILL.md"));
        physSupport.deleteRemovedSkillStorageFiles(NS, "s", "1.0.0", "{\"files\":[]}",
            "nacos_config", Collections.singletonList("SKILL.md"));
        physSupport.deleteRemovedSkillStorageFiles(NS, "s", "1.0.0",
            "{\"files\":[\"SKILL.md\",\"old.txt\"]}", "nacos_config",
            Collections.singletonList("SKILL.md"));
        verify(mockStorage).delete(any(StorageKey.class));
        
        // loadSkillFromStorage: non-NOT_FOUND rethrows, NOT_FOUND calls recoverOnStorageFileNotFound
        when(mockStorage.get(any(StorageKey.class)))
            .thenThrow(new NacosException(NacosException.SERVER_ERROR, "io err"));
        assertThrows(NacosException.class, () -> physSupport.loadSkillFromStorage(NS, "s", "1.0.0",
            "{\"provider\":\"nacos_config\",\"files\":[\"SKILL.md\"]}"));
        
        when(mockStorage.get(any(StorageKey.class)))
            .thenThrow(new NacosException(NacosException.NOT_FOUND, "gone"))
            .thenReturn("---\nname: s\ndescription: recovered\n---\nbody"
                .getBytes(StandardCharsets.UTF_8));
        Skill recovered = physSupport.loadSkillFromStorage(NS, "s", "1.0.0",
            "{\"provider\":\"nacos_config\",\"files\":[\"SKILL.md\"]}");
        assertEquals("s", recovered.getName());
    }
    
    @ParameterizedTest
    @ValueSource(strings = {"null", "[]", "{\"assets/config.snippet\":null}",
        "{\"assets/config.snippet\":42}", "{\"unused\":\"invalid\"}"})
    void testInvalidResourceMetadataDoesNotFallBackToFileName(String metadata) {
        SkillDraftSupport support =
            (SkillDraftSupport) ReflectionTestUtils.getField(service, "draftSupport");
        String descriptor =
            "{\"files\":[\"assets/config.snippet\"],\"resourceMetadata\":" + metadata + "}";
        NacosException error = assertThrows(NacosException.class,
            () -> support.loadSkillFromStorage(NS, "s", "1.0.0", descriptor));
        assertEquals(NacosException.SERVER_ERROR, error.getErrCode());
    }
    
    @Test
    void testEmptyResourceMetadataPreservesPlainSnippet() throws Exception {
        SkillDraftSupport support =
            (SkillDraftSupport) ReflectionTestUtils.getField(service, "draftSupport");
        String path = "assets/config.snippet";
        String descriptor =
            JacksonUtils.toJson(Map.of("files", List.of(path), "resourceMetadata", Map.of()));
        when(mockStorage.get(any(StorageKey.class)))
            .thenReturn("test".getBytes(StandardCharsets.UTF_8));
        
        Skill loaded = support.loadSkillFromStorage(NS, "s", "1.0.0", descriptor);
        SkillResource snippet =
            loaded.getResource().get(SkillUtils.generateResourceId("assets", "config.snippet"));
        assertEquals("test", snippet.getContent());
        assertNull(snippet.getMetadata());
    }
    
    @Test
    void testWriteEmptyResourceMetadataForPlainTextFiles() {
        SkillDraftSupport support =
            (SkillDraftSupport) ReflectionTestUtils.getField(service, "draftSupport");
        Skill skill = new Skill();
        skill.setName("s");
        SkillResource guide = new SkillResource();
        guide.setName("guide.md");
        SkillResource notes = new SkillResource();
        notes.setName("notes.md");
        notes.setMetadata(Map.of());
        skill.setResource(Map.of("guide.md", guide, "notes.md", notes));
        
        String json = support.buildStorageJson(NS, skill, "1.0.0", List.of("guide.md", "notes.md"),
            null, "nacos_config");
        assertEquals(Map.of(), JacksonUtils.toObj(json, Map.class).get("resourceMetadata"));
    }
    
    @Test
    void testStoredMetadataOverridesFileClassificationOnlyForNewVersions() throws Exception {
        SkillDraftSupport support =
            (SkillDraftSupport) ReflectionTestUtils.getField(service, "draftSupport");
        when(mockStorage.get(any(StorageKey.class)))
            .thenReturn("dGVzdA==".getBytes(StandardCharsets.UTF_8));
        String binaryPath = "assets/icons/config.snippet";
        String textPath = "references/guide.md";
        Map<String, Object> descriptor = new HashMap<>();
        descriptor.put("files", List.of(binaryPath, textPath));
        String binaryId = SkillUtils.generateResourceId("assets/icons", "config.snippet");
        String textId = SkillUtils.generateResourceId("references", "guide.md");
        Skill legacy =
            support.loadSkillFromStorage(NS, "s", "1.0.0", JacksonUtils.toJson(descriptor));
        assertEquals(Map.of("encoding", "base64"),
            legacy.getResource().get(binaryId).getMetadata());
        assertNull(legacy.getResource().get(textId).getMetadata());
        
        // Simulate a whitelist change in both directions without changing global state.
        Map<String, Object> encoded = Map.of("encoding", "base64", "owner", Map.of("id", 7));
        Map<String, Object> metadata = Map.of(binaryPath, Map.of(), textPath, encoded);
        descriptor.put("resourceMetadata", metadata);
        Skill loaded =
            support.loadSkillFromStorage(NS, "s", "2.0.0", JacksonUtils.toJson(descriptor));
        assertNull(loaded.getResource().get(binaryId).getMetadata());
        assertEquals(encoded, loaded.getResource().get(textId).getMetadata());
        String json = support.buildStorageJson(NS, loaded, "2.0.0", List.of(binaryPath, textPath),
            null, "nacos_config");
        assertEquals(Map.of(textPath, encoded),
            JacksonUtils.toObj(json, Map.class).get("resourceMetadata"));
        
        Skill reloaded = support.loadSkillFromStorage(NS, "s", "2.0.0", json);
        assertNull(reloaded.getResource().get(binaryId).getMetadata());
        assertEquals(encoded, reloaded.getResource().get(textId).getMetadata());
    }
    
    @Test
    void numberedUploadUsesArchiveOnlyWhenPolicyOptsIn() throws Exception {
        AiResourceStorage external = mock(AiResourceStorage.class);
        when(external.type()).thenReturn("external");
        AiResourceStorageRouter.join(external);
        AiResourceStorageProviderDecider policy = mock(AiResourceStorageProviderDecider.class);
        when(policy.decide(any())).thenReturn("external");
        when(policy.useArchive("external")).thenReturn(true);
        service.setProviderRouter(new AiResourceStorageProviderRouter(List.of(policy)));
        byte[] zip = buildZip(Map.of("SKILL.md",
            "---\nname: demo\ndescription: test\nversion: 1.0.0\n---\nbody", "docs/a.txt",
            "hello"));
        service
            .uploadSkillFromZip(SkillUploadRequest.builder().namespaceId(NS).zipBytes(zip).build());
        ArgumentCaptor<AiResourceVersion> row = ArgumentCaptor.forClass(AiResourceVersion.class);
        verify(resourceManager.numberedDrafts()).save(any(), any(), row.capture(), any(), any(),
            any(), any());
        Map<?, ?> descriptor = JacksonUtils.toObj(row.getValue().getStorage(), Map.class);
        assertEquals("archive", descriptor.get("format"));
        assertEquals("external", descriptor.get("provider"));
        assertEquals(List.of("SKILL.md", "docs/a.txt"), descriptor.get("files"));
        ArgumentCaptor<StorageKey> key = ArgumentCaptor.forClass(StorageKey.class);
        verify(external).save(key.capture(), any());
        assertEquals("public:demo:1.0.0:" + descriptor.get("archiveFile"), key.getValue().getKey());
        verify(mockStorage, never()).save(any(), any());
    }
    
    @Test
    void testVersionedUploadSelectsOneProviderForFilesAndDescriptor() throws Exception {
        AiResourceStorage external = mock(AiResourceStorage.class);
        when(external.type()).thenReturn("external");
        AiResourceStorageRouter.join(external);
        AtomicInteger decisions = new AtomicInteger();
        service.setProviderRouter(new AiResourceStorageProviderRouter(List.of(context -> {
            decisions.incrementAndGet();
            assertEquals(new AiResourceStorageContext(NS, TYPE, "demo", "1.0.0", null,
                AiResourceStorageOperation.CREATE_RESOURCE, "VERSIONED"), context);
            return "external";
        })));
        byte[] zip = buildZip(Map.of("SKILL.md",
            "---\nname: demo\ndescription: test\nversion: 1.0.0\n---\nbody", "docs/a.txt",
            "hello"));
        service
            .uploadSkillFromZip(SkillUploadRequest.builder().namespaceId(NS).zipBytes(zip).build());
        
        assertEquals(1, decisions.get());
        ArgumentCaptor<StorageKey> keys = ArgumentCaptor.forClass(StorageKey.class);
        verify(external, times(2)).save(keys.capture(), any());
        assertTrue(
            keys.getAllValues().stream().allMatch(key -> "external".equals(key.getProvider())));
        assertEquals(List.of("public:demo:1.0.0:SKILL.md", "public:demo:1.0.0:docs/a.txt"),
            keys.getAllValues().stream().map(StorageKey::getKey).sorted().toList());
        verify(mockStorage, never()).save(any(), any());
        ArgumentCaptor<AiResourceVersion> row = ArgumentCaptor.forClass(AiResourceVersion.class);
        verify(resourceManager.numberedDrafts()).save(any(), any(), row.capture(), any(), any(),
            any(), any());
        Map<?, ?> descriptor = JacksonUtils.toObj(row.getValue().getStorage(), Map.class);
        assertEquals("external", descriptor.get("provider"));
        assertEquals(List.of("SKILL.md", "docs/a.txt"), descriptor.get("files"));
        assertNull(descriptor.get("format"));
        assertNull(descriptor.get("archiveFile"));
    }
    
    @Test
    void testAbstainingPolicyKeepsCurrentProviderOrUsesConfiguredDefault() {
        MockEnvironment env = new MockEnvironment()
            .withProperty(Constants.AI_STORAGE_PROVIDER_CONFIG_KEY, "global");
        EnvUtil.setEnvironment(env);
        SkillDraftSupport support =
            (SkillDraftSupport) ReflectionTestUtils.getField(service, "draftSupport");
        service.setProviderRouter(new AiResourceStorageProviderRouter(List.of(context -> null)));
        AiResourceStorageContext target = new AiResourceStorageContext(NS, TYPE, "demo", "1.0.0",
            null, AiResourceStorageOperation.CREATE_VERSION, "VERSIONED");
        assertEquals("global", support.resolveStorageProvider(target));
        env.setProperty(Constants.Skills.SKILL_STORAGE_PROVIDER_CONFIG_KEY, "configured");
        assertEquals("configured", support.resolveStorageProvider(target));
        for (AiResourceStorageOperation operation : List.of(AiResourceStorageOperation.MIGRATE,
            AiResourceStorageOperation.OVERWRITE_VERSION)) {
            assertEquals("existing", support.resolveStorageProvider(new AiResourceStorageContext(
                NS, TYPE, "demo", "1.0.0", " existing ", operation, "VERSIONED")));
        }
    }
    
    @Test
    void testArchiveRoundTripUsesOneObjectAndPreservesLogicalDigest() throws Exception {
        AiResourceStorage binary = mock(AiResourceStorage.class);
        when(binary.type()).thenReturn("binary");
        AiResourceStorageRouter.join(binary);
        AtomicInteger decisions = new AtomicInteger();
        service.setProviderRouter(new AiResourceStorageProviderRouter(List.of(context -> {
            decisions.incrementAndGet();
            return "binary";
        })));
        SkillDraftSupport support =
            (SkillDraftSupport) ReflectionTestUtils.getField(service, "draftSupport");
        assertEquals("nacos_config", support.resolveStorageProvider());
        String provider = support.resolveStorageProvider(new AiResourceStorageContext(NS, TYPE,
            "demo", "draft", null, AiResourceStorageOperation.CREATE_RESOURCE, "CUSTOM"));
        Skill skill = new Skill();
        skill.setName("demo");
        skill.setSkillMd("---\nname: demo\ndescription: example\n---\nbody");
        SkillResource image = new SkillResource();
        image.setType("assets");
        image.setName("icon.png");
        image.setContent("AAH/");
        image.setMetadata(Map.of("encoding", "base64", "author", "alice"));
        SkillResource empty = new SkillResource();
        empty.setName("empty.md");
        empty.setContent("");
        skill.setResource(Map.of("icon", image, "empty", empty));
        String json = support.writeSkillArchiveToStorage(NS, skill, "draft", provider);
        Map<?, ?> descriptor = JacksonUtils.toObj(json, Map.class);
        assertEquals("binary", descriptor.get("provider"));
        assertEquals("archive", descriptor.get("format"));
        assertEquals("public:demo:draft", descriptor.get("scope"));
        assertEquals("example", ((Map<?, ?>) descriptor.get("frontMatter")).get("description"));
        assertEquals(3, support.parseStorageFiles(json).size());
        String file = (String) descriptor.get("archiveFile");
        assertTrue(file.matches("bundle_[0-9a-f]{16}\\.zip"));
        assertEquals(List.of(file),
            AiResourceVersionStorageJsonUtil.resolvePhysicalStoragePaths(json));
        ArgumentCaptor<StorageKey> key = ArgumentCaptor.forClass(StorageKey.class);
        ArgumentCaptor<byte[]> bytes = ArgumentCaptor.forClass(byte[].class);
        verify(binary).save(key.capture(), bytes.capture());
        assertEquals("public:demo:draft:" + file, key.getValue().getKey());
        when(binary.get(any())).thenReturn(bytes.getValue());
        Skill result = support.loadSkillFromStorage(NS, "demo", "draft", json);
        verify(binary).get(key.capture());
        assertEquals("public:demo:draft:" + file, key.getValue().getKey());
        assertEquals(skill.getSkillMd(), result.getSkillMd());
        SkillResource restored =
            result.getResource().get(SkillUtils.generateResourceId("assets", "icon.png"));
        assertEquals(image.getMetadata(), restored.getMetadata());
        assertEquals("AAH/", restored.getContent());
        assertEquals("",
            result.getResource().get(SkillUtils.generateResourceId("", "empty.md")).getContent());
        assertEquals(SkillContentDigestUtils.computeContentMd5(result),
            descriptor.get("contentMd5"));
        String replacement = support.writeSkillArchiveToStorage(NS, skill, "draft", provider);
        assertNotEquals(file, JacksonUtils.toObj(replacement, Map.class).get("archiveFile"));
        support.deleteStoredSkillVersion(NS, "demo", "draft", json);
        verify(binary).delete(key.capture());
        assertEquals("public:demo:draft:" + file, key.getValue().getKey());
        verify(mockStorage, never()).save(any(), any());
        assertEquals(1, decisions.get());
    }
    
    @ParameterizedTest
    @ValueSource(strings = {"./docs/a.txt", "docs/./a.txt", "./docs/././a.txt", "docs/a.txt"})
    void testArchiveNormalizesRelativePathsBeforeMetadataAndDigest(String path) throws Exception {
        byte[] zip = buildZip(Map.of("SKILL.md", "---\nname: demo\ndescription: test\n---\nbody",
            path, "hello"));
        Skill single = SkillZipParser.parseSkillFromZip(zip, NS);
        Skill batch = SkillZipParser.parseMultipleSkillsFromZip(zip, NS).getSkills().get(0);
        SkillDraftSupport support =
            (SkillDraftSupport) ReflectionTestUtils.getField(service, "draftSupport");
        AiResourceStorage binary = mock(AiResourceStorage.class);
        when(binary.type()).thenReturn("binary");
        AiResourceStorageRouter.join(binary);
        Map<String, byte[]> objects = new HashMap<>();
        doAnswer(call -> {
            objects.put(call.<StorageKey>getArgument(0).getKey(), call.getArgument(1));
            return null;
        }).when(binary).save(any(), any());
        when(binary.get(any()))
            .thenAnswer(call -> objects.get(call.<StorageKey>getArgument(0).getKey()));
        
        for (Skill skill : List.of(single, batch)) {
            skill.getResource().values().iterator().next().setMetadata(Map.of("author", "alice"));
            String json = support.writeSkillArchiveToStorage(NS, skill, "v2", "binary");
            Map<?, ?> descriptor = JacksonUtils.toObj(json, Map.class);
            assertEquals(List.of("SKILL.md", "docs/a.txt"), descriptor.get("files"));
            assertEquals(Map.of("docs/a.txt", Map.of("author", "alice")),
                descriptor.get("resourceMetadata"));
            Skill result = support.loadSkillFromStorage(NS, "demo", "v2", json);
            SkillResource resource =
                result.getResource().get(SkillUtils.generateResourceId("docs", "a.txt"));
            assertEquals("hello", resource.getContent());
            assertEquals(Map.of("author", "alice"), resource.getMetadata());
            assertEquals(SkillContentDigestUtils.computeContentMd5(result),
                descriptor.get("contentMd5"));
        }
        assertEquals(List.of("SKILL.md", path),
            support.writeSkillToStorage(NS, single, "v1", "nacos_config"));
    }
    
    @Test
    void testArchiveRejectsCollisionsBeforeSaving() throws Exception {
        byte[] zip = buildZip(Map.of("SKILL.md", "---\nname: demo\ndescription: test\n---\nbody",
            "docs/a.txt", "first", "docs/./a.txt", "second"));
        Skill skill = SkillZipParser.parseSkillFromZip(zip, NS);
        SkillDraftSupport support =
            (SkillDraftSupport) ReflectionTestUtils.getField(service, "draftSupport");
        AiResourceStorage binary = mock(AiResourceStorage.class);
        when(binary.type()).thenReturn("binary");
        AiResourceStorageRouter.join(binary);
        assertEquals(NacosException.INVALID_PARAM, assertThrows(NacosException.class,
            () -> support.writeSkillArchiveToStorage(NS, skill, "v1", "binary")).getErrCode());
        verify(binary, never()).save(any(), any());
    }
    
    @Test
    void testArchiveWriteFailureDoesNotFallBackToConfig() throws Exception {
        AiResourceStorage binary = mock(AiResourceStorage.class);
        when(binary.type()).thenReturn("binary");
        AiResourceStorageRouter.join(binary);
        SkillDraftSupport support =
            (SkillDraftSupport) ReflectionTestUtils.getField(service, "draftSupport");
        Skill skill = new Skill();
        skill.setName("demo");
        skill.setSkillMd("body");
        NacosException failure = new NacosException(NacosException.SERVER_ERROR, "save failed");
        doThrow(failure).when(binary).save(any(), any());
        assertSame(failure, assertThrows(NacosException.class,
            () -> support.writeSkillArchiveToStorage(NS, skill, "v1", "binary")));
        assertThrows(IllegalStateException.class,
            () -> support.writeSkillArchiveToStorage(NS, skill, "v1", "missing"));
        verify(mockStorage, never()).save(any(), any());
    }
    
    @Test
    void testArchiveMissingRecoveryUsesRefreshedDescriptorOnlyForOrdinaryReads() throws Exception {
        String file = "bundle_1234567890abcdef.zip";
        String current = JacksonUtils.toJson(Map.of("format", "archive", "archiveFile", file,
            "storageVersion", "physical", "files", List.of("SKILL.md"), "provider", "binary"));
        String previous = current.replace("1234567890abcdef", "abcdef1234567890");
        AtomicInteger recoveries = new AtomicInteger();
        SkillDraftGovernanceExtension governance = new SkillDraftGovernanceExtension() {
            
            @Override
            public void validateStorageFile(StorageKey key, byte[] bytes) throws NacosException {
                if (bytes == null) {
                    throw new NacosException(NacosException.NOT_FOUND, "missing");
                }
            }
            
            @Override
            public Skill recoverOnStorageFileNotFound(String namespaceId, String skillName,
                String version, String old, NacosException cause, SkillStorageLoader loader)
                throws NacosException {
                recoveries.incrementAndGet();
                return loader.load(version, "binary", List.of("SKILL.md"), current);
            }
        };
        SkillOperationServiceImpl extended = new SkillOperationServiceImpl(aiResourcePersistService,
            aiResourceVersionPersistService, publishPipelineExecutor, manifestService,
            resourceManager,
            SkillDraftModeRouter.createDefault(), SkillModelExtension.DEFAULT, governance,
            SkillRuntimeQueryExtension.NOOP);
        SkillDraftSupport support =
            (SkillDraftSupport) ReflectionTestUtils.getField(extended, "draftSupport");
        SkillArchiveContentReader reader = mock(SkillArchiveContentReader.class);
        extended.setArchiveReader(reader);
        byte[] archive = SkillArchiveCodec.encode(Map.of("SKILL.md", "new revision"));
        when(reader.read(any(), eq(true))).thenAnswer(call -> ("public:demo:physical:" + file)
            .equals(call.<StorageKey>getArgument(0).getKey()) ? archive : null);
        assertEquals("new revision",
            support.loadSkillFromStorage(NS, "demo", "draft", previous).getSkillMd());
        verify(reader, times(2)).read(any(), eq(true));
        assertEquals(NacosException.NOT_FOUND, assertThrows(NacosException.class,
            () -> support.loadSkillFromStorage(NS, "demo", "draft", previous, false)).getErrCode());
        verify(reader).read(any(), eq(false));
        assertEquals(1, recoveries.get());
        verify(mockStorage, never()).get(any());
    }
    
    @Test
    void testDefaultSkipsMissingStorageFileAndReadsZeroByteFile() throws Exception {
        SkillDraftSupport defaultSupport =
            (SkillDraftSupport) ReflectionTestUtils.getField(service, "draftSupport");
        when(mockStorage.get(any(StorageKey.class))).thenAnswer(inv -> {
            StorageKey key = inv.getArgument(0);
            if (key.getKey().endsWith("SKILL.md")) {
                return "---\nname: s-default\ndescription: ok\n---\nbody"
                    .getBytes(StandardCharsets.UTF_8);
            }
            if (key.getKey().endsWith("empty.txt")) {
                return new byte[0];
            }
            return null;
        });
        
        Skill loaded = defaultSupport.loadSkillFromStorage(NS, "s-default", "1.0.0",
            "{\"provider\":\"nacos_config\",\"files\":[\"SKILL.md\",\"missing.txt\","
                + "\"empty.txt\"]}");
        assertEquals("s-default", loaded.getName());
        assertEquals("ok", loaded.getDescription());
        assertEquals(1, loaded.getResource().size());
        SkillResource emptyRes = loaded.getResource().values().iterator().next();
        assertEquals("empty.txt", emptyRes.getName());
        assertEquals("", emptyRes.getContent());
    }
    
    @Test
    void testValidateStorageFileNotFoundTriggersRecoveryAndNonNotFoundPropagates()
        throws Exception {
        java.util.concurrent.atomic.AtomicInteger recoverCalls =
            new java.util.concurrent.atomic.AtomicInteger(0);
        SkillDraftGovernanceExtension strictGov = new SkillDraftGovernanceExtension() {
            
            @Override
            public void validateStorageFile(StorageKey storageKey, byte[] content)
                throws NacosException {
                if (content == null) {
                    throw new NacosException(NacosException.NOT_FOUND,
                        "Skill content file not found: " + storageKey.getKey());
                }
            }
            
            @Override
            public Skill recoverOnStorageFileNotFound(String namespaceId, String skillName,
                String version, String failedStorageJson, NacosException cause,
                SkillStorageLoader loader) throws NacosException {
                recoverCalls.incrementAndGet();
                String path = "assets/demo.snippet";
                String refreshed = JacksonUtils.toJson(Map.of("resourceMetadata",
                    Map.of(path, Map.of("source", "recovered"))));
                return loader.load("1.0.0", "nacos_config", List.of("SKILL.md", path), refreshed);
            }
        };
        SkillOperationServiceImpl strictSvc = new SkillOperationServiceImpl(
            aiResourcePersistService, aiResourceVersionPersistService, publishPipelineExecutor,
            manifestService, resourceManager, SkillDraftModeRouter.createDefault(),
            SkillModelExtension.DEFAULT, strictGov, SkillRuntimeQueryExtension.NOOP);
        SkillDraftSupport strictSupport =
            (SkillDraftSupport) ReflectionTestUtils.getField(strictSvc, "draftSupport");
        
        // First read returns null -> validateStorageFile throws NOT_FOUND -> recover reloads
        when(mockStorage.get(any(StorageKey.class)))
            .thenReturn(null)
            .thenReturn("---\nname: s-strict\ndescription: recovered\n---\nbody"
                .getBytes(StandardCharsets.UTF_8))
            .thenReturn("test".getBytes(StandardCharsets.UTF_8));
        Skill recovered = strictSupport.loadSkillFromStorage(NS, "s-strict", "1.0.0",
            "{\"provider\":\"nacos_config\",\"files\":[\"SKILL.md\"]}");
        assertEquals("s-strict", recovered.getName());
        assertEquals("recovered", recovered.getDescription());
        SkillResource file =
            recovered.getResource().get(SkillUtils.generateResourceId("assets", "demo.snippet"));
        assertEquals(Map.of("source", "recovered"), file.getMetadata());
        assertEquals(1, recoverCalls.get());
        
        // Non-NOT_FOUND exception from validateStorageFile propagates without recovery
        SkillDraftGovernanceExtension errorGov = new SkillDraftGovernanceExtension() {
            
            @Override
            public void validateStorageFile(StorageKey storageKey, byte[] content)
                throws NacosException {
                throw new NacosException(NacosException.SERVER_ERROR, "corrupted");
            }
            
            @Override
            public Skill recoverOnStorageFileNotFound(String namespaceId, String skillName,
                String version, String failedStorageJson, NacosException cause,
                SkillStorageLoader loader) throws NacosException {
                recoverCalls.incrementAndGet();
                throw cause;
            }
        };
        SkillOperationServiceImpl errorSvc = new SkillOperationServiceImpl(
            aiResourcePersistService, aiResourceVersionPersistService, publishPipelineExecutor,
            manifestService, resourceManager, SkillDraftModeRouter.createDefault(),
            SkillModelExtension.DEFAULT, errorGov, SkillRuntimeQueryExtension.NOOP);
        SkillDraftSupport errorSupport =
            (SkillDraftSupport) ReflectionTestUtils.getField(errorSvc, "draftSupport");
        when(mockStorage.get(any(StorageKey.class))).thenReturn(new byte[0]);
        NacosException ex = assertThrows(NacosException.class,
            () -> errorSupport.loadSkillFromStorage(NS, "s-err", "1.0.0",
                "{\"provider\":\"nacos_config\",\"files\":[\"SKILL.md\"]}"));
        assertEquals(NacosException.SERVER_ERROR, ex.getErrCode());
        assertEquals(1, recoverCalls.get());
    }
    
    @Test
    void testQuerySkillPrefersExplicitVersionOverDirectExtensionAndDoesNotFallbackWhenMissing()
        throws Exception {
        AiResource meta = buildMeta("skill-explicit", null, null);
        when(resourceManager.findMeta(NS, "skill-explicit", TYPE)).thenReturn(meta);
        SkillIndexManifest manifest = new SkillIndexManifest();
        manifest.setLabels(Collections.singletonMap("latest", "1.0.0"));
        manifest.setVersions(
            Collections.singletonMap("1.0.0", Collections.singletonList("SKILL.md")));
        when(manifestService.query(NS, "skill-explicit")).thenReturn(manifest);
        AiResourceVersion v1 = new AiResourceVersion();
        v1.setVersion("1.0.0");
        v1.setStorage("{\"provider\":\"nacos_config\",\"files\":[\"SKILL.md\"]}");
        when(resourceManager.findVersion(NS, "skill-explicit", TYPE, "1.0.0")).thenReturn(v1);
        when(mockStorage.get(any(StorageKey.class)))
            .thenReturn("---\nname: skill-explicit\ndescription: v1\n---\nbody"
                .getBytes(StandardCharsets.UTF_8));
        
        java.util.concurrent.atomic.AtomicInteger directCalls =
            new java.util.concurrent.atomic.AtomicInteger(0);
        SkillRuntimeQueryExtension directExt = new SkillRuntimeQueryExtension() {
            
            @Override
            public Skill loadDirectIfApplicable(String namespaceId, String skillName,
                String version, String label, AiResource m, SkillDraftSupport support) {
                directCalls.incrementAndGet();
                if ("canary".equals(label)) {
                    Skill canary = new Skill();
                    canary.setName("wrong-canary");
                    return canary;
                }
                return null;
            }
            
            @Override
            public String resolveManifestVersion(SkillIndexManifest m, String version,
                String label) {
                return "canary".equals(label) ? "1.0.0" : null;
            }
        };
        SkillOperationServiceImpl extSvc = new SkillOperationServiceImpl(aiResourcePersistService,
            aiResourceVersionPersistService, publishPipelineExecutor, manifestService,
            resourceManager, SkillDraftModeRouter.createDefault(), SkillModelExtension.DEFAULT,
            SkillDraftGovernanceExtension.NOOP, directExt);
        
        // Explicit existing version + special label -> explicit version wins, direct load skipped
        Skill result = extSvc.querySkill(NS, "skill-explicit", "1.0.0", "canary");
        assertEquals("skill-explicit", result.getName());
        assertEquals("v1", result.getDescription());
        assertEquals(0, directCalls.get());
        
        // Non-existent explicit version + special label -> must throw NOT_FOUND without fallback
        NacosApiException notFound = assertThrows(NacosApiException.class,
            () -> extSvc.querySkill(NS, "skill-explicit", "9.9.9", "canary"));
        assertEquals(NacosException.NOT_FOUND, notFound.getErrCode());
        assertEquals(0, directCalls.get());
        
        // Blank version + special label -> extension direct load still executes
        Skill canary = extSvc.querySkill(NS, "skill-explicit", null, "canary");
        assertEquals("wrong-canary", canary.getName());
        assertEquals(1, directCalls.get());
    }
    
    private static AiResource buildMeta(String name, String editing, String reviewing) {
        AiResource meta = new AiResource();
        meta.setNamespaceId(NS);
        meta.setName(name);
        meta.setType(TYPE);
        meta.setStatus(AiResourceConstants.META_STATUS_ENABLE);
        ResourceVersionInfo info = new ResourceVersionInfo();
        info.setEditingVersion(editing);
        info.setReviewingVersion(reviewing);
        meta.setVersionInfo(JacksonUtils.toJson(info));
        return meta;
    }
    
    private static byte[] buildZip(Map<String, String> entries) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            for (Map.Entry<String, String> entry : entries.entrySet()) {
                zos.putNextEntry(new ZipEntry(entry.getKey()));
                zos.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }
        }
        return baos.toByteArray();
    }
}
