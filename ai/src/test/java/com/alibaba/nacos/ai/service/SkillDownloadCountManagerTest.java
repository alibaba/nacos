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

package com.alibaba.nacos.ai.service;

import com.alibaba.nacos.ai.event.SkillDownloadEvent;
import com.alibaba.nacos.ai.service.repository.AiResourcePersistService;
import com.alibaba.nacos.ai.service.repository.AiResourceVersionPersistService;
import com.alibaba.nacos.common.notify.Event;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link SkillDownloadCountManager}.
 */
@ExtendWith(MockitoExtension.class)
class SkillDownloadCountManagerTest {
    
    @Mock
    private AiResourcePersistService aiResourcePersistService;
    
    @Mock
    private AiResourceVersionPersistService aiResourceVersionPersistService;
    
    private SkillDownloadCountManager manager;
    
    @BeforeEach
    void setUp() {
        manager = new SkillDownloadCountManager(aiResourcePersistService,
            aiResourceVersionPersistService);
    }
    
    @AfterEach
    void tearDown() {
        manager.shutdown();
    }
    
    @Test
    void subscribeTypesShouldOnlySubscribeSkillDownloadEvent() {
        assertEquals(SkillDownloadEvent.class, manager.subscribeTypes().get(0));
    }
    
    @Test
    void onEventShouldIgnoreOtherEventTypes() throws Exception {
        manager.onEvent(new Event() {
        });
        
        invokeFlush();
        
        verify(aiResourcePersistService, never()).incrementDownloadCount(eq("public"),
            eq("skill-a"), eq("skill"), anyLong());
        verify(aiResourceVersionPersistService, never()).incrementDownloadCount(eq("public"),
            eq("skill-a"), eq("skill"), eq("1.0.0"), anyLong());
    }
    
    @Test
    void flushShouldAggregateCountsPerSkillVersion() throws Exception {
        manager.onEvent(new SkillDownloadEvent("public", "skill-a", "skill", "1.0.0"));
        manager.onEvent(new SkillDownloadEvent("public", "skill-a", "skill", "1.0.0"));
        manager.onEvent(new SkillDownloadEvent("public", "skill-a", "skill", "2.0.0"));
        
        invokeFlush();
        
        verify(aiResourceVersionPersistService).incrementDownloadCount("public", "skill-a",
            "skill", "1.0.0", 2L);
        verify(aiResourceVersionPersistService).incrementDownloadCount("public", "skill-a",
            "skill", "2.0.0", 1L);
        verify(aiResourcePersistService).incrementDownloadCount("public", "skill-a", "skill",
            2L);
        verify(aiResourcePersistService).incrementDownloadCount("public", "skill-a", "skill",
            1L);
    }
    
    @Test
    void flushShouldPutCountBackWhenPersistFails() throws Exception {
        doThrow(new RuntimeException("db down")).when(aiResourceVersionPersistService)
            .incrementDownloadCount("public", "skill-a", "skill", "1.0.0", 1L);
        manager.onEvent(new SkillDownloadEvent("public", "skill-a", "skill", "1.0.0"));
        
        invokeFlush();
        
        assertEquals(1, counterMapSize());
    }
    
    @Test
    void flushShouldRetryOnlyResourceAfterVersionSucceeds() {
        when(aiResourcePersistService.incrementDownloadCount("public", "skill-a", "skill", 2L))
            .thenThrow(new RuntimeException("resource unavailable")).thenReturn(true);
        manager.onEvent(new SkillDownloadEvent("public", "skill-a", "skill", "1.0.0"));
        manager.onEvent(new SkillDownloadEvent("public", "skill-a", "skill", "1.0.0"));
        
        invokeFlush();
        assertEquals(1, counterMapSize());
        invokeFlush();
        
        verify(aiResourceVersionPersistService).incrementDownloadCount("public", "skill-a", "skill",
            "1.0.0", 2L);
        verify(aiResourcePersistService, times(2)).incrementDownloadCount("public", "skill-a",
            "skill",
            2L);
        verifyNoMoreInteractions(aiResourceVersionPersistService, aiResourcePersistService);
        assertEquals(0, counterMapSize());
    }
    
    @Test
    void flushShouldRetryBothDeltasWhenVersionFails() {
        when(aiResourceVersionPersistService.incrementDownloadCount("public", "skill-a", "skill",
            "1.0.0", 2L)).thenThrow(new RuntimeException("version unavailable")).thenReturn(1);
        manager.onEvent(new SkillDownloadEvent("public", "skill-a", "skill", "1.0.0"));
        manager.onEvent(new SkillDownloadEvent("public", "skill-a", "skill", "1.0.0"));
        
        invokeFlush();
        verifyNoInteractions(aiResourcePersistService);
        invokeFlush();
        
        verify(aiResourceVersionPersistService, times(2)).incrementDownloadCount("public",
            "skill-a", "skill",
            "1.0.0", 2L);
        verify(aiResourcePersistService).incrementDownloadCount("public", "skill-a", "skill", 2L);
        verifyNoMoreInteractions(aiResourceVersionPersistService, aiResourcePersistService);
        assertEquals(0, counterMapSize());
    }
    
    @Test
    void resourceRetryShouldMergeWithEventsReceivedDuringPersistence() {
        when(aiResourcePersistService.incrementDownloadCount("public", "skill-a", "skill", 1L))
            .thenAnswer(invocation -> {
                manager.onEvent(new SkillDownloadEvent("public", "skill-a", "skill", "1.0.0"));
                throw new RuntimeException("resource unavailable");
            });
        manager.onEvent(new SkillDownloadEvent("public", "skill-a", "skill", "1.0.0"));
        
        invokeFlush();
        invokeFlush();
        
        verify(aiResourceVersionPersistService, times(2)).incrementDownloadCount("public",
            "skill-a", "skill",
            "1.0.0", 1L);
        verify(aiResourcePersistService).incrementDownloadCount("public", "skill-a", "skill", 1L);
        verify(aiResourcePersistService).incrementDownloadCount("public", "skill-a", "skill", 2L);
        verifyNoMoreInteractions(aiResourceVersionPersistService, aiResourcePersistService);
        assertEquals(0, counterMapSize());
    }
    
    @Test
    void concurrentEventsAndFlushShouldPreserveEveryDownload() throws Exception {
        AtomicLong versionTotal = new AtomicLong();
        AtomicLong resourceTotal = new AtomicLong();
        when(aiResourceVersionPersistService.incrementDownloadCount(eq("public"), eq("skill-a"),
            eq("skill"),
            eq("1.0.0"), anyLong())).thenAnswer(invocation -> {
                versionTotal.addAndGet(invocation.getArgument(4));
                return 1;
            });
        when(aiResourcePersistService.incrementDownloadCount(eq("public"), eq("skill-a"),
            eq("skill"),
            anyLong())).thenAnswer(invocation -> {
                resourceTotal.addAndGet(invocation.getArgument(3));
                return true;
            });
        
        int rounds = 100;
        int eventsPerRound = 50;
        CyclicBarrier start = new CyclicBarrier(3);
        Callable<Void> producer = () -> {
            for (int round = 0; round < rounds; round++) {
                start.await(10, TimeUnit.SECONDS);
                for (int index = 0; index < eventsPerRound; index++) {
                    manager.onEvent(new SkillDownloadEvent("public", "skill-a", "skill", "1.0.0"));
                }
            }
            return null;
        };
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Void> first = executor.submit(producer);
            Future<Void> second = executor.submit(producer);
            for (int round = 0; round < rounds; round++) {
                start.await(10, TimeUnit.SECONDS);
                invokeFlush();
            }
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }
        invokeFlush();
        
        long expected = 2L * rounds * eventsPerRound;
        assertEquals(expected, versionTotal.get());
        assertEquals(expected, resourceTotal.get());
        assertEquals(0, counterMapSize());
    }
    
    private void invokeFlush() {
        ReflectionTestUtils.invokeMethod(manager, "flush");
    }
    
    private int counterMapSize() {
        return ((Map<?, ?>) ReflectionTestUtils.getField(manager, "counterMap")).size();
    }
}
