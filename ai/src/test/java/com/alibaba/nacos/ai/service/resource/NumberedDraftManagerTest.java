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

import com.alibaba.nacos.ai.model.AiResource;
import com.alibaba.nacos.ai.model.AiResourceVersion;
import com.alibaba.nacos.ai.pipeline.PublishPipelineExecutor;
import com.alibaba.nacos.ai.pipeline.model.PipelineCallback;
import com.alibaba.nacos.ai.pipeline.repository.PipelineExecutionRepository;
import com.alibaba.nacos.ai.service.VisibilityHelper;
import com.alibaba.nacos.ai.service.repository.AiResourcePersistService;
import com.alibaba.nacos.ai.service.repository.AiResourceVersionPersistService;
import com.alibaba.nacos.api.ai.model.pipeline.PipelineExecution;
import com.alibaba.nacos.api.ai.model.pipeline.PipelineExecutionResult;
import com.alibaba.nacos.api.ai.model.pipeline.PipelineExecutionStatus;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.plugin.ai.pipeline.model.SkillPipelineContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.springframework.dao.DuplicateKeyException;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NumberedDraftManagerTest {
    
    private final AiResourcePersistService metas = mock(AiResourcePersistService.class);
    private final AiResourceVersionPersistService rows =
        mock(AiResourceVersionPersistService.class);
    private final PipelineExecutionRepository executions = mock(PipelineExecutionRepository.class);
    private final NumberedDraftManager drafts =
        new NumberedDraftManager(metas, rows, executions);
    private final AiResource meta = new AiResource();
    private final AiResourceVersion old = draft("1", "aaaaaaaaaaaaaaaa");
    private final AiResourceVersion next = draft("2", "bbbbbbbbbbbbbbbb");
    private final List<AiResourceVersion> cleaned = new ArrayList<>();
    
    @BeforeEach
    void prepare() {
        meta.setNamespaceId("public");
        meta.setName("demo");
        meta.setType("skill");
        meta.setMetaVersion(1L);
        meta.setVersionInfo("{\"editingVersion\":\"1\"}");
        when(metas.find("public", "demo", "skill")).thenReturn(meta);
        when(rows.find("public", "demo", "skill", "1")).thenReturn(old);
        NumberedDraftTestSupport.transactions(metas, rows);
        NumberedDraftTestSupport.workingCopy(metas, rows, meta, old);
    }
    
    @Test
    void duplicateVersionCannotWriteSharedFiles() {
        when(rows.find("public", "demo", "skill", "2")).thenReturn(next);
        AiResourceVersion candidate = NumberedDraftManager.target("public", "demo", "skill", "2");
        NacosException conflict = assertThrows(NacosException.class,
            () -> drafts.save(meta, old, candidate, null, null, () -> {
                throw new AssertionError("Attempted to replace the winner's files");
            }, cleaned::add));
        assertEquals(NacosException.CONFLICT, conflict.getErrCode());
        verify(rows, never()).insert(any());
        assertEquals(List.of(), cleaned);
    }
    
    @Test
    void duplicateNeverUpdatesCompetitorOrDeletesPreviousDraft() {
        when(rows.insert(next)).thenThrow(new DuplicateKeyException("duplicate"));
        NacosException error = assertThrows(NacosException.class,
            () -> drafts.save(meta, old, next, null, null, null, cleaned::add));
        assertEquals(NacosException.CONFLICT, error.getErrCode());
        assertEquals(List.of(next), cleaned);
        verify(rows, never()).updateStorageAndDesc(any(), any(), any(), any(), any(), any());
        verify(rows, never()).delete(any(), any(), any(), any());
    }
    
    @Test
    void replacementRetiresPreviousOnlyAfterCommit() throws Exception {
        List<String> steps = new ArrayList<>();
        org.mockito.Mockito.doAnswer(call -> {
            call.<Runnable>getArgument(0).run();
            steps.add("committed");
            return null;
        }).when(metas).inDraftTransaction(any());
        drafts.save(meta, old, next, null, null, null, removed -> steps.add(removed.getVersion()));
        assertEquals(List.of("committed", "1"), steps);
        assertEquals("2", AiResourceManager.requireVersionInfo(meta).getEditingVersion());
        verify(rows).insert(next);
        verify(rows).delete("public", "demo", "skill", "1");
    }
    
    @Test
    void unknownCommitOutcomeKeepsBothBundles() {
        doThrow(new IllegalStateException("lost response")).when(metas).inDraftTransaction(any());
        assertThrows(IllegalStateException.class,
            () -> drafts.save(meta, old, next, null, null, null, cleaned::add));
        assertEquals(List.of(), cleaned);
    }
    
    @Test
    void concurrentEditOrSubmitRejectsStaleOverwrite() {
        AiResourceVersion current = draft("1", "cccccccccccccccc");
        current.setId(old.getId());
        when(rows.find("public", "demo", "skill", "1")).thenReturn(current);
        AiResourceVersion replacement = draft("1", "bbbbbbbbbbbbbbbb");
        NacosException error = assertThrows(NacosException.class,
            () -> drafts.save(meta, old, replacement, null, null, null, cleaned::add));
        assertEquals(NacosException.CONFLICT, error.getErrCode());
        assertEquals(List.of(replacement), cleaned);
        verify(rows, never()).updateStorage(any(), any(), any(), any(), any());
    }
    
    @Test
    void delayedReviewCannotApproveAnotherSubmissionOrRecreatedResource() throws Exception {
        PublishPipelineExecutor executor = mock(PublishPipelineExecutor.class);
        when(executor.isPipelineAvailable(any())).thenReturn(true);
        ArgumentCaptor<PipelineCallback> callback = ArgumentCaptor.forClass(PipelineCallback.class);
        when(executor.execute(any(), callback.capture(), anyString()))
            .thenAnswer(call -> call.getArgument(2));
        drafts.submit(meta, old, new SkillPipelineContext(), executor, () -> false, cleaned::add);
        PublishPipelineInfo info =
            AiResourceManager.parsePublishPipelineInfo(old.getPublishPipelineInfo());
        assertNotNull(info.getContentRevision());
        PipelineExecutionResult result = new PipelineExecutionResult();
        result.setStatus(PipelineExecutionStatus.APPROVED);
        result.setExecutionId(info.getExecutionId());
        meta.setId(11L);
        callback.getValue().onComplete(result);
        assertEquals("reviewing", old.getStatus());
        meta.setId(10L);
        String original = old.getStorage();
        old.setStorage(next.getStorage());
        callback.getValue().onComplete(result);
        assertEquals("reviewing", old.getStatus());
        old.setStorage(original);
        PipelineCallback first = callback.getValue();
        first.onComplete(result);
        assertEquals("reviewed", old.getStatus());
        PipelineExecution another = new PipelineExecution();
        another.setStatus(PipelineExecutionStatus.APPROVED);
        another.setExecutionId(info.getExecutionId());
        another.setNamespaceId("public");
        another.setResourceType("SKILL");
        another.setResourceName("another");
        another.setVersion("1");
        when(executions.findById(info.getExecutionId())).thenReturn(another);
        try (MockedStatic<VisibilityHelper> ignored = mockStatic(VisibilityHelper.class)) {
            NacosException mismatch = assertThrows(NacosException.class,
                () -> drafts.publish("public", "demo", "skill", "1", false));
            assertEquals(NacosException.CONFLICT, mismatch.getErrCode());
            assertEquals("reviewed", old.getStatus());
        }
        drafts.submit(meta, old, new SkillPipelineContext(), executor, () -> false, cleaned::add);
        first.onComplete(result);
        assertEquals("reviewing", old.getStatus());
        assertEquals(List.of(), cleaned);
    }
    
    @Test
    void deletionKeepsRetryPointerAndRejectsEditsUntilCleanupFinishes() throws Exception {
        try (MockedStatic<VisibilityHelper> ignored = mockStatic(VisibilityHelper.class)) {
            assertThrows(NacosException.class, () -> drafts.delete(meta, row -> {
                throw new NacosException(NacosException.SERVER_ERROR, "unavailable");
            }));
            assertEquals("deleting", old.getStatus());
            assertEquals("1", AiResourceManager.requireVersionInfo(meta).getEditingVersion());
            verify(rows, never()).delete(any(), any(), any(), any());
            assertThrows(NacosException.class,
                () -> drafts.save(meta, old, next, null, null, null, cleaned::add));
            drafts.delete(meta, cleaned::add);
            assertEquals(List.of(next, old), cleaned);
            verify(rows).delete("public", "demo", "skill", "1");
        }
    }
    
    private static AiResourceVersion draft(String version, String file) {
        AiResourceVersion row = NumberedDraftManager.target("public", "demo", "skill", version);
        row.setStorage("{\"format\":\"archive\",\"archiveFile\":\"bundle_" + file
            + ".zip\",\"provider\":\"binary\"}");
        return row;
    }
}
