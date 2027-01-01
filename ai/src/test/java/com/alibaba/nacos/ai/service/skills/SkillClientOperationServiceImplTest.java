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

import com.alibaba.nacos.ai.constant.Constants;
import com.alibaba.nacos.ai.model.AiResourceVersion;
import com.alibaba.nacos.ai.model.skills.SkillIndexManifest;
import com.alibaba.nacos.ai.service.repository.AiResourceVersionPersistService;
import com.alibaba.nacos.ai.service.resource.AiResourceManager;
import com.alibaba.nacos.api.ai.model.skills.Skill;
import com.alibaba.nacos.api.ai.model.skills.SkillInfo;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.exception.api.NacosApiException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link SkillClientOperationServiceImpl}.
 */
@ExtendWith(MockitoExtension.class)
class SkillClientOperationServiceImplTest {
    
    @Mock
    private SkillOperationService skillOperationService;
    
    @Mock
    private SkillIndexManifestService manifestService;
    
    @Mock
    private AiResourceVersionPersistService aiResourceVersionPersistService;
    
    private SkillClientOperationServiceImpl service;
    
    @BeforeEach
    void setUp() {
        service = new SkillClientOperationServiceImpl(skillOperationService, manifestService,
            aiResourceVersionPersistService);
    }
    
    @Test
    void querySkillShouldRejectBlankName() {
        NacosApiException exception = assertThrows(NacosApiException.class,
            () -> service.querySkill("public", " ", null, null, null));
        
        assertEquals(NacosException.INVALID_PARAM, exception.getErrCode());
    }
    
    @Test
    void getSkillInfoShouldRejectBlankName() {
        NacosApiException exception = assertThrows(NacosApiException.class,
            () -> service.getSkillInfo("public", " ", null, null));
        
        assertEquals(NacosException.INVALID_PARAM, exception.getErrCode());
    }
    
    @Test
    void getSkillInfoShouldDelegateToOperationService() throws NacosException {
        SkillInfo info = new SkillInfo();
        info.setName("skill-a");
        info.setVersion("1.0.0");
        when(skillOperationService.getSkillInfo("public", "skill-a", "1.0.0", "stable"))
            .thenReturn(info);
        
        SkillInfo actual = service.getSkillInfo("public", "skill-a", "1.0.0", "stable");
        
        assertSame(info, actual);
        verify(aiResourceVersionPersistService, never()).find("public", "skill-a",
            Constants.Skills.RESOURCE_TYPE_SKILL, "1.0.0");
    }
    
    @Test
    void querySkillShouldReturnNotModifiedWhenStoredMd5MatchesClient()
        throws NacosException {
        when(manifestService.query("public", "skill-a")).thenReturn(manifest("1.0.0"));
        AiResourceVersion version = versionRow("{\"contentMd5\":\"md5-1\"}");
        when(aiResourceVersionPersistService.find("public", "skill-a",
            Constants.Skills.RESOURCE_TYPE_SKILL, "1.0.0")).thenReturn(version);
        
        SkillQueryResult result = service.querySkill("public", "skill-a", null, "latest",
            "md5-1");
        
        assertTrue(result.isNotModified());
        assertNull(result.getSkill());
        assertEquals("md5-1", result.getMd5());
        assertEquals("1.0.0", result.getResolvedVersion());
        verify(skillOperationService, never()).querySkill(any(), any(), any(), any(), any());
    }
    
    @Test
    void querySkillShouldLoadSkillWhenStoredMd5DiffersFromClient() throws NacosException {
        when(manifestService.query("public", "skill-a")).thenReturn(manifest("1.0.0"));
        when(aiResourceVersionPersistService.find("public", "skill-a",
            Constants.Skills.RESOURCE_TYPE_SKILL, "1.0.0"))
            .thenReturn(versionRow("{\"contentMd5\":\"md5-2\"}"));
        Skill skill = newSkill();
        when(skillOperationService.querySkill(eq("public"), eq("skill-a"), isNull(),
            eq("latest"), any()))
            .thenReturn(skill);
        
        SkillQueryResult result = service.querySkill("public", "skill-a", null, "latest",
            "md5-1");
        
        assertFalse(result.isNotModified());
        assertSame(skill, result.getSkill());
        assertEquals("md5-2", result.getMd5());
        assertEquals("1.0.0", result.getResolvedVersion());
        verify(aiResourceVersionPersistService, times(1)).find("public", "skill-a",
            Constants.Skills.RESOURCE_TYPE_SKILL, "1.0.0");
    }
    
    @Test
    void querySkillShouldBackfillContentMd5ForLegacyStorage() throws NacosException {
        when(manifestService.query("public", "skill-a")).thenReturn(manifest("1.0.0"));
        when(aiResourceVersionPersistService.find("public", "skill-a",
            Constants.Skills.RESOURCE_TYPE_SKILL, "1.0.0")).thenReturn(versionRow("{}"));
        Skill skill = newSkill();
        when(skillOperationService.querySkill(eq("public"), eq("skill-a"), isNull(),
            isNull(), any())).thenReturn(skill);
        
        SkillQueryResult result = service.querySkill("public", "skill-a", null, null, null);
        
        assertFalse(result.isNotModified());
        assertSame(skill, result.getSkill());
        assertEquals(32, result.getMd5().length());
        verify(aiResourceVersionPersistService).updateStorageMd5("public", "skill-a",
            Constants.Skills.RESOURCE_TYPE_SKILL, "1.0.0", result.getMd5());
    }
    
    @Test
    void querySkillShouldIgnoreBrokenStorageJsonAndStillReturnLoadedSkill()
        throws NacosException {
        when(manifestService.query("public", "skill-a")).thenReturn(manifest("1.0.0"));
        when(aiResourceVersionPersistService.find("public", "skill-a",
            Constants.Skills.RESOURCE_TYPE_SKILL, "1.0.0"))
            .thenReturn(versionRow("{broken"));
        Skill skill = newSkill();
        when(skillOperationService.querySkill(eq("public"), eq("skill-a"), eq("1.0.0"),
            isNull(), any()))
            .thenReturn(skill);
        
        SkillQueryResult result = service.querySkill("public", "skill-a", "1.0.0", null,
            "md5-1");
        
        assertSame(skill, result.getSkill());
        assertEquals(32, result.getMd5().length());
    }
    
    @Test
    void querySkillShouldDelegateCustomLabelAndMd5PolicyToRuntimeQueryExtension()
        throws NacosException {
        SkillRuntimeQueryExtension extension = new SkillRuntimeQueryExtension() {
            
            @Override
            public String resolveClientFallbackVersion(String namespaceId, String skillName,
                String version, String label, AiResourceManager resourceManager,
                AiResourceVersionPersistService versionPersistService) {
                return "canary".equals(label) ? "CANARY" : null;
            }
            
            @Override
            public String resolveEffectiveMd5(String resolvedVersion, String storedMd5,
                Skill loadedSkill) {
                return "CANARY".equals(resolvedVersion) ? "live-md5" : storedMd5;
            }
            
            @Override
            public boolean shouldBackfillMd5(String resolvedVersion) {
                return !"CANARY".equals(resolvedVersion);
            }
        };
        SkillClientOperationServiceImpl extendedService = new SkillClientOperationServiceImpl(
            skillOperationService, manifestService, aiResourceVersionPersistService, null,
            extension);
        when(manifestService.query("public", "skill-a")).thenReturn(manifest("1.0.0"));
        when(aiResourceVersionPersistService.find("public", "skill-a",
            Constants.Skills.RESOURCE_TYPE_SKILL, "CANARY"))
            .thenReturn(versionRow("{\"contentMd5\":\"md5-canary\"}"));
        
        SkillQueryResult notModified = extendedService.querySkill("public", "skill-a", null,
            "canary", "md5-canary");
        assertTrue(notModified.isNotModified());
        assertEquals("CANARY", notModified.getResolvedVersion());
        verify(skillOperationService, never()).querySkill(any(), any(), any(), any(), any());
        
        Skill skill = newSkill();
        when(skillOperationService.querySkill(eq("public"), eq("skill-a"), isNull(),
            eq("canary"), any()))
            .thenReturn(skill);
        SkillQueryResult refreshed = extendedService.querySkill("public", "skill-a", null,
            "canary", "stale-md5");
        assertFalse(refreshed.isNotModified());
        assertEquals("live-md5", refreshed.getMd5());
        assertEquals("CANARY", refreshed.getResolvedVersion());
    }
    
    @Test
    @SuppressWarnings("unchecked")
    void testConstructorsExtensionManifestResolutionNoBackfillAndDigestFailure()
        throws NacosException {
        SkillClientOperationServiceImpl nullExt = new SkillClientOperationServiceImpl(
            skillOperationService, manifestService, aiResourceVersionPersistService, null,
            (SkillRuntimeQueryExtension) null);
        assertThrows(NacosApiException.class,
            () -> nullExt.querySkill("public", " ", null, null, null));
        
        SkillClientOperationServiceImpl nullProviders = new SkillClientOperationServiceImpl(
            skillOperationService, manifestService, aiResourceVersionPersistService,
            (ObjectProvider<AiResourceManager>) null,
            (ObjectProvider<SkillRuntimeQueryExtension>) null);
        assertThrows(NacosApiException.class,
            () -> nullProviders.querySkill("public", "", null, null, null));
        
        ObjectProvider<AiResourceManager> rmProvider = mock(ObjectProvider.class);
        ObjectProvider<SkillRuntimeQueryExtension> extProvider = mock(ObjectProvider.class);
        when(rmProvider.getIfAvailable()).thenReturn(null);
        when(extProvider.getIfAvailable(any(Supplier.class)))
            .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
        SkillClientOperationServiceImpl providerService = new SkillClientOperationServiceImpl(
            skillOperationService, manifestService, aiResourceVersionPersistService, rmProvider,
            extProvider);
        
        // Digest failure falls back to null MD5
        when(manifestService.query("public", "skill-bad")).thenReturn(manifest("1.0.0"));
        when(aiResourceVersionPersistService.find("public", "skill-bad",
            Constants.Skills.RESOURCE_TYPE_SKILL, "1.0.0")).thenReturn(versionRow("{}"));
        Skill brokenSkill = mock(Skill.class);
        when(brokenSkill.getSkillMd()).thenThrow(new IllegalStateException("digest boom"));
        when(skillOperationService.querySkill(eq("public"), eq("skill-bad"), isNull(),
            isNull(), any()))
            .thenReturn(brokenSkill);
        SkillQueryResult digestFailure =
            providerService.querySkill("public", "skill-bad", null, null, null);
        assertSame(brokenSkill, digestFailure.getSkill());
        assertNull(digestFailure.getMd5());
        
        // Extension resolves manifest version and skips MD5 backfill when effectiveMd5 is blank
        SkillRuntimeQueryExtension manifestExt = new SkillRuntimeQueryExtension() {
            
            @Override
            public String resolveManifestVersion(SkillIndexManifest manifest, String version,
                String label) {
                return "canary".equals(label) ? "CANARY" : null;
            }
            
            @Override
            public String resolveEffectiveMd5(String resolvedVersion, String storedMd5,
                Skill skill) {
                return null;
            }
            
            @Override
            public boolean shouldBackfillMd5(String resolvedVersion) {
                return false;
            }
        };
        SkillClientOperationServiceImpl extService = new SkillClientOperationServiceImpl(
            skillOperationService, manifestService, aiResourceVersionPersistService, null,
            manifestExt);
        when(manifestService.query("public", "skill-ext")).thenReturn(manifest("1.0.0"));
        when(aiResourceVersionPersistService.find("public", "skill-ext",
            Constants.Skills.RESOURCE_TYPE_SKILL, "CANARY")).thenReturn(versionRow("{}"));
        Skill okSkill = newSkill();
        when(skillOperationService.querySkill(eq("public"), eq("skill-ext"), isNull(),
            eq("canary"), any()))
            .thenReturn(okSkill);
        SkillQueryResult extResult =
            extService.querySkill("public", "skill-ext", null, "canary", null);
        assertSame(okSkill, extResult.getSkill());
        assertEquals("CANARY", extResult.getResolvedVersion());
        assertNull(extResult.getMd5());
        verify(aiResourceVersionPersistService, never()).updateStorageMd5(any(), any(), any(),
            any(), any());
    }
    
    @Test
    void querySkillShouldPreferExplicitVersionOverExtensionLabelFallback() throws NacosException {
        java.util.concurrent.atomic.AtomicInteger fallbackCalls =
            new java.util.concurrent.atomic.AtomicInteger(0);
        SkillRuntimeQueryExtension extension = new SkillRuntimeQueryExtension() {
            
            @Override
            public String resolveManifestVersion(SkillIndexManifest manifest, String version,
                String label) {
                return "canary".equals(label) ? "CANARY" : null;
            }
            
            @Override
            public String resolveClientFallbackVersion(String namespaceId, String skillName,
                String version, String label, AiResourceManager resourceManager,
                AiResourceVersionPersistService versionPersistService) {
                fallbackCalls.incrementAndGet();
                return "canary".equals(label) ? "CANARY" : null;
            }
        };
        SkillClientOperationServiceImpl extendedService = new SkillClientOperationServiceImpl(
            skillOperationService, manifestService, aiResourceVersionPersistService, null,
            extension);
        when(manifestService.query("public", "skill-a")).thenReturn(manifest("1.0.0"));
        when(aiResourceVersionPersistService.find("public", "skill-a",
            Constants.Skills.RESOURCE_TYPE_SKILL, "1.0.0"))
            .thenReturn(versionRow("{\"contentMd5\":\"md5-v1\"}"));
        
        // 1. Explicit version + special label (304 path): explicit version wins, no fallback call
        SkillQueryResult explicitNotModified = extendedService.querySkill("public", "skill-a",
            "1.0.0", "canary", "md5-v1");
        assertTrue(explicitNotModified.isNotModified());
        assertEquals("1.0.0", explicitNotModified.getResolvedVersion());
        assertEquals("md5-v1", explicitNotModified.getMd5());
        assertEquals(0, fallbackCalls.get());
        verify(aiResourceVersionPersistService, never()).find("public", "skill-a",
            Constants.Skills.RESOURCE_TYPE_SKILL, "CANARY");
        
        // 2. Explicit version + special label (200 path): content, version, and MD5 stay consistent
        Skill v1Skill = newSkill();
        when(skillOperationService.querySkill(eq("public"), eq("skill-a"), eq("1.0.0"),
            eq("canary"), any()))
            .thenReturn(v1Skill);
        SkillQueryResult explicitLoaded = extendedService.querySkill("public", "skill-a",
            "1.0.0", "canary", "md5-other");
        assertFalse(explicitLoaded.isNotModified());
        assertSame(v1Skill, explicitLoaded.getSkill());
        assertEquals("1.0.0", explicitLoaded.getResolvedVersion());
        assertEquals("md5-v1", explicitLoaded.getMd5());
        assertEquals(0, fallbackCalls.get());
        
        // 3. Non-existent explicit version + special label: must NOT fall back to CANARY
        when(skillOperationService.querySkill(eq("public"), eq("skill-a"), eq("9.9.9"),
            eq("canary"), any()))
            .thenThrow(new NacosApiException(NacosException.NOT_FOUND,
                com.alibaba.nacos.api.model.v2.ErrorCode.RESOURCE_NOT_FOUND,
                "Skill version not found"));
        NacosApiException notFound = assertThrows(NacosApiException.class,
            () -> extendedService.querySkill("public", "skill-a", "9.9.9", "canary", "md5-canary"));
        assertEquals(NacosException.NOT_FOUND, notFound.getErrCode());
        assertEquals(0, fallbackCalls.get());
        
        // 4. Blank version + special label: fallback MUST still run even when manifest resolved
        // CANARY so extension visibility/enablement checks execute prior to 304 short-circuit
        when(aiResourceVersionPersistService.find("public", "skill-a",
            Constants.Skills.RESOURCE_TYPE_SKILL, "CANARY"))
            .thenReturn(versionRow("{\"contentMd5\":\"md5-canary\"}"));
        SkillQueryResult labelNotModified = extendedService.querySkill("public", "skill-a",
            null, "canary", "md5-canary");
        assertTrue(labelNotModified.isNotModified());
        assertEquals("CANARY", labelNotModified.getResolvedVersion());
        assertEquals("md5-canary", labelNotModified.getMd5());
        assertEquals(1, fallbackCalls.get());
    }
    
    private static SkillIndexManifest manifest(String version) {
        SkillIndexManifest manifest = new SkillIndexManifest();
        manifest.setLabels(Map.of("latest", version));
        manifest.setVersions(Map.of(version, List.of("SKILL.md")));
        return manifest;
    }
    
    private static AiResourceVersion versionRow(String storage) {
        AiResourceVersion version = new AiResourceVersion();
        version.setStorage(storage);
        return version;
    }
    
    private static Skill newSkill() {
        Skill skill = new Skill();
        skill.setName("skill-a");
        skill.setSkillMd("---\nname: skill-a\ndescription: desc\n---\n\nbody");
        return skill;
    }
}
