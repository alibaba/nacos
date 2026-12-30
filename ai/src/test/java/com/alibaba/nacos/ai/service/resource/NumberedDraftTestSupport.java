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
import com.alibaba.nacos.ai.service.repository.AiResourcePersistService;
import com.alibaba.nacos.ai.service.repository.AiResourceVersionPersistService;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;

/**
 * Transactional DAO fixtures for service tests using Mockito.
 */
public final class NumberedDraftTestSupport {
    
    private NumberedDraftTestSupport() {
    }
    
    /**
     * Execute transaction callbacks and simulate one affected row for writes.
     */
    public static void transactions(AiResourcePersistService metas,
        AiResourceVersionPersistService rows) {
        lenient().doAnswer(call -> {
            call.<Runnable>getArgument(0).run();
            return null;
        }).when(metas).inDraftTransaction(any());
        org.mockito.Mockito.lenient().doCallRealMethod().when(metas).commitDraft(any(), any(),
            any(), any());
        lenient().when(rows.updateStatus(any(), any(), any(), any(), any())).thenReturn(1);
        lenient().when(rows.updatePublishPipelineInfo(any(), any(), any(), any(), any()))
            .thenReturn(1);
        lenient().when(rows.updateStorage(any(), any(), any(), any(), any())).thenReturn(1);
        lenient().when(rows.updateStorageAndDesc(any(), any(), any(), any(), any(), any()))
            .thenReturn(1);
        lenient().when(rows.delete(any(), any(), any(), any())).thenReturn(1);
    }
    
    /**
     * Track the metadata revision, status and review outcome between operations.
     */
    public static void workingCopy(AiResourcePersistService metas,
        AiResourceVersionPersistService rows,
        AiResource meta, AiResourceVersion row) {
        meta.setId(10L);
        row.setId(20L);
        row.setNamespaceId(meta.getNamespaceId());
        row.setType(meta.getType());
        row.setName(meta.getName());
        lenient().when(metas.updateMetaCas(anyLong(), any(), any(), any(), anyLong(), any()))
            .thenAnswer(call -> {
                if (!meta.getId().equals(call.getArgument(0))
                    || !meta.getMetaVersion().equals(call.getArgument(4))) {
                    return false;
                }
                meta.setVersionInfo(call.<AiResource>getArgument(5).getVersionInfo());
                meta.setMetaVersion(meta.getMetaVersion() + 1);
                return true;
            });
        lenient().when(rows.updateStatus(any(), any(), any(), any(), any())).thenAnswer(call -> {
            row.setStatus(call.getArgument(4));
            return 1;
        });
        lenient().when(rows.updatePublishPipelineInfo(any(), any(), any(), any(), any()))
            .thenAnswer(call -> {
                row.setPublishPipelineInfo(call.getArgument(4));
                return 1;
            });
    }
}
