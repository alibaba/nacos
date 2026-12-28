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

package com.alibaba.nacos.ai.service.skills.mode;

import com.alibaba.nacos.ai.model.skills.SkillIndexManifest;
import com.alibaba.nacos.ai.service.resource.ResourceVersionInfo;
import com.alibaba.nacos.ai.service.skills.SkillOperationService;
import com.alibaba.nacos.ai.service.skills.SkillRuntimeQueryExtension;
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
import com.alibaba.nacos.ai.service.skills.lifecycle.handler.SkillDraftLifecycleHandler;
import com.alibaba.nacos.ai.service.skills.lifecycle.handler.VersionedSkillDraftLifecycleHandler;
import com.alibaba.nacos.ai.utils.SkillRequestUtil;
import com.alibaba.nacos.api.ai.model.skills.Skill;
import com.alibaba.nacos.api.ai.model.skills.SkillUploadPrecheckResult;
import com.alibaba.nacos.api.exception.NacosException;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.verify;

/**
 * Unit tests for {@link SkillDraftMode} and {@link SkillDraftModeRouter}.
 *
 * @author nacos
 */
class SkillDraftModeRouterTest {
    
    @Test
    void testDraftModeValueObjectNormalization() {
        assertSame(SkillDraftMode.VERSIONED, SkillDraftMode.of("versioned"));
        assertSame(SkillDraftMode.VERSIONED, SkillDraftMode.of(" VERSIONED "));
        SkillDraftMode custom = SkillDraftMode.of("custom_mode");
        assertEquals("CUSTOM_MODE", custom.name());
        assertEquals("CUSTOM_MODE", custom.toString());
        assertEquals(SkillDraftMode.of("CUSTOM_MODE"), custom);
        assertEquals(SkillDraftMode.of("CUSTOM_MODE").hashCode(), custom.hashCode());
        assertNotEquals(custom, "CUSTOM_MODE");
        assertNotEquals(custom, null);
        assertThrows(IllegalArgumentException.class, () -> SkillDraftMode.of("  "));
    }
    
    @Test
    void testRouterNullInputsAndFallbacks() {
        SkillDraftModeRouter nullRouter = new SkillDraftModeRouter(null, null);
        SkillDraftModeContext ctx = SkillDraftModeContext.of("public", "demo", null, null);
        assertSame(SkillDraftMode.VERSIONED, nullRouter.resolveMode(ctx));
        assertSame(SkillDraftMode.VERSIONED, nullRouter.getHandler(null).mode());
        
        SkillDraftLifecycleHandler nullModeHandler = new StubLifecycleHandler(null);
        SkillDraftModeRouter routerWithNullElements = new SkillDraftModeRouter(
            Arrays.asList(null, new FixedDecider(null, 0)),
            Arrays.asList(null, nullModeHandler));
        assertSame(SkillDraftMode.VERSIONED, routerWithNullElements.resolveMode(ctx));
        assertSame(SkillDraftMode.VERSIONED, routerWithNullElements.resolveHandler(ctx).mode());
    }
    
    @Test
    void testDraftContextAndExtensionDefaults() throws Exception {
        SkillUploadVersionCandidate normalized =
            SkillUploadVersionCandidate.normalized("1.2.0", "frontmatter", "1.2");
        assertEquals("frontmatter", normalized.getSource());
        assertEquals("1.2", normalized.resolveDisplayVersion("9.9.9"));
        
        SkillUploadVersionCandidate withoutRaw =
            SkillUploadVersionCandidate.normalized("1.2.0", "frontmatter", null);
        assertEquals("1.2.0", withoutRaw.resolveDisplayVersion("9.9.9"));
        
        SkillUploadVersionCandidate empty = SkillUploadVersionCandidate.empty();
        assertEquals("default", empty.getSource());
        assertEquals("9.9.9", empty.resolveDisplayVersion("9.9.9"));
        
        Skill skill = new Skill();
        skill.setName("demo");
        skill.setDescription("desc");
        skill.setSkillMd("---\nname: old\n---\nbody");
        SkillRequestUtil.normalizeSkillFrontmatter(skill, "demo", null, true);
        assertFalse(skill.getSkillMd().contains("version:"));
        
        SkillPrecheckContext precheckContext = new SkillPrecheckContext("public", "demo",
            "demo/SKILL.md", skill, null, null, Collections.singletonList(empty), empty,
            SkillDraftMode.VERSIONED, new SkillUploadPrecheckResult());
        assertEquals("demo/SKILL.md", precheckContext.getEntryPath());
        assertSame(skill, precheckContext.getSkill());
        assertSame(SkillDraftMode.VERSIONED, precheckContext.getResolvedMode());
        
        SkillPublishContext publishContext =
            new SkillPublishContext("public", "demo", "1.0.0", false, "msg", null, null);
        assertEquals("msg", publishContext.getCommitMsg());
        
        SkillUpdateDraftContext nullUpdate =
            new SkillUpdateDraftContext("public", null, "msg", null, null);
        assertNull(nullUpdate.getSkillName());
        
        SkillUploadContext nullUpload = new SkillUploadContext("public", null, null, null,
            Collections.emptyList(), false, null, null, false);
        assertNull(nullUpload.getSkillName());
        
        assertFalse(SkillRuntimeQueryExtension.NOOP
            .hasExtensionManifestContent(new SkillIndexManifest()));
        NacosException cause = new NacosException(NacosException.NOT_FOUND, "missing");
        NacosException thrown = assertThrows(NacosException.class,
            () -> SkillDraftGovernanceExtension.NOOP.recoverOnStorageFileNotFound("public",
                "demo", "1.0.0", "{}", cause, (pv, p, f, s) -> skill));
        assertSame(cause, thrown);
        
        SkillOperationService mockOpService =
            Mockito.mock(SkillOperationService.class, CALLS_REAL_METHODS);
        Mockito.doNothing().when(mockOpService)
            .publish("public", "demo", "1.0.0", (String) null);
        Mockito.doNothing().when(mockOpService)
            .forcePublish("public", "demo", "1.0.0", (String) null);
        mockOpService.publish("public", "demo", "1.0.0", true);
        mockOpService.forcePublish("public", "demo", "1.0.0", false);
        verify(mockOpService).publish("public", "demo", "1.0.0", (String) null);
        verify(mockOpService).forcePublish("public", "demo", "1.0.0", (String) null);
    }
    
    @Test
    void testDefaultRouterUsesVersionedModeAndHandler() {
        SkillDraftModeRouter router = SkillDraftModeRouter.createDefault();
        SkillDraftModeContext ctx = SkillDraftModeContext.of("public", "demo", null, null);
        
        assertSame(SkillDraftMode.VERSIONED, router.resolveMode(ctx));
        assertSame(SkillDraftMode.VERSIONED, router.resolveHandler(ctx).mode());
        assertTrue(router.resolveUpdateHandler(ctx) instanceof VersionedSkillDraftLifecycleHandler);
        assertTrue(router.resolveManageHandler(ctx) instanceof VersionedSkillDraftLifecycleHandler);
        assertTrue(
            router.resolvePackageHandler(ctx) instanceof VersionedSkillDraftLifecycleHandler);
        assertTrue(
            router.resolveReadVersionResolver(ctx) instanceof VersionedSkillDraftLifecycleHandler);
    }
    
    @Test
    void testRouterEvaluatesDecidersInAscendingOrderAndFallsBackWhenHandlerMissing() {
        SkillDraftMode customMode = SkillDraftMode.of("CUSTOM");
        SkillDraftMode secondaryMode = SkillDraftMode.of("SECONDARY");
        SkillDraftLifecycleHandler customHandler = new StubLifecycleHandler(customMode);
        
        SkillDraftModeRouter router = new SkillDraftModeRouter(
            List.of(new FixedDecider(secondaryMode, 50), new FixedDecider(null, -10),
                new FixedDecider(customMode, 10)),
            List.of(customHandler));
        
        SkillDraftModeContext ctx = SkillDraftModeContext.of("ns", "skill-a", null, null);
        assertEquals(customMode, router.resolveMode(ctx));
        assertSame(customHandler, router.resolveHandler(ctx));
        assertSame(customHandler, router.resolveUpdateHandler(ctx));
        assertSame(customHandler, router.resolveManageHandler(ctx));
        assertSame(customHandler, router.resolvePackageHandler(ctx));
        assertSame(customHandler, router.resolveReadVersionResolver(ctx));
        
        // Unregistered mode falls back to built-in VERSIONED handler
        assertEquals(SkillDraftMode.VERSIONED, router.getHandler(secondaryMode).mode());
    }
    
    private static final class FixedDecider implements SkillDraftModeDecider {
        
        private final SkillDraftMode mode;
        
        private final int order;
        
        private FixedDecider(SkillDraftMode mode, int order) {
            this.mode = mode;
            this.order = order;
        }
        
        @Override
        public SkillDraftMode decide(SkillDraftModeContext context) {
            return mode;
        }
        
        @Override
        public int order() {
            return order;
        }
    }
    
    private static final class StubLifecycleHandler implements SkillDraftLifecycleHandler {
        
        private final SkillDraftMode mode;
        
        private StubLifecycleHandler(SkillDraftMode mode) {
            this.mode = mode;
        }
        
        @Override
        public SkillDraftMode mode() {
            return mode;
        }
        
        @Override
        public String createDraft(SkillCreateDraftContext context, SkillDraftSupport support) {
            return "stub";
        }
        
        @Override
        public void updateDraft(SkillUpdateDraftContext context, SkillDraftSupport support) {
        }
        
        @Override
        public void deleteDraft(SkillDraftContext context, SkillDraftSupport support) {
        }
        
        @Override
        public String submit(SkillVersionDraftContext context, SkillDraftSupport support) {
            return "stub";
        }
        
        @Override
        public void publish(SkillPublishContext context, SkillDraftSupport support) {
        }
        
        @Override
        public void redraft(SkillVersionDraftContext context, SkillDraftSupport support) {
        }
        
        @Override
        public SkillUploadPrecheckResult precheckUpload(SkillPrecheckContext context,
            SkillDraftSupport support) {
            return context.getResult();
        }
        
        @Override
        public String uploadSkill(SkillUploadContext context, SkillDraftSupport support) {
            return context.getSkillName();
        }
        
        @Override
        public String resolveReadVersion(String requestedVersion, ResourceVersionInfo versionInfo) {
            return requestedVersion;
        }
    }
}
