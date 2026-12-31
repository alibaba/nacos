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

package com.alibaba.nacos.ai.service.prompt;

import com.alibaba.nacos.ai.event.PromptDownloadEvent;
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

import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * Test for {@link PromptDownloadCountManager}.
 *
 * @author nacos
 */
@ExtendWith(MockitoExtension.class)
class PromptDownloadCountManagerTest {
    
    private static final String NS = "public";
    
    private static final String PROMPT_KEY = "test-prompt";
    
    private static final String PROMPT_TYPE = "prompt";
    
    private static final String VERSION_A = "0.0.1";
    
    private static final String VERSION_B = "0.0.2";
    
    @Mock
    private AiResourcePersistService aiResourcePersistService;
    
    @Mock
    private AiResourceVersionPersistService aiResourceVersionPersistService;
    
    private PromptDownloadCountManager manager;
    
    @BeforeEach
    void setUp() {
        manager = new PromptDownloadCountManager(aiResourcePersistService,
            aiResourceVersionPersistService);
    }
    
    @AfterEach
    void tearDown() {
        // shutdown triggers a final flush and deregisters the subscriber.
        // Also clear any leftover counters to avoid leaks across tests.
        try {
            manager.shutdown();
        } catch (Exception ignored) {
            // Idempotent shutdown; ignore double-close errors.
        }
    }
    
    @Test
    void testSubscribeTypesReturnsPromptDownloadEvent() {
        List<Class<? extends Event>> types = manager.subscribeTypes();
        
        assertNotNull(types);
        assertEquals(1, types.size());
        assertEquals(PromptDownloadEvent.class, types.get(0));
    }
    
    @Test
    void testOnEventAccumulatesCountAndFlushesOnShutdown() {
        // Two events for same (ns, name, version) should accumulate to count=2
        manager.onEvent(new PromptDownloadEvent(NS, PROMPT_KEY, VERSION_A));
        manager.onEvent(new PromptDownloadEvent(NS, PROMPT_KEY, VERSION_A));
        
        // Trigger flush by invoking shutdown (it calls flush internally).
        manager.shutdown();
        
        verify(aiResourceVersionPersistService, times(1))
            .incrementDownloadCount(eq(NS), eq(PROMPT_KEY), eq(PROMPT_TYPE), eq(VERSION_A), eq(2L));
        verify(aiResourcePersistService, times(1))
            .incrementDownloadCount(eq(NS), eq(PROMPT_KEY), eq(PROMPT_TYPE), eq(2L));
    }
    
    @Test
    void testOnEventAccumulatesPerVersionIndependently() {
        manager.onEvent(new PromptDownloadEvent(NS, PROMPT_KEY, VERSION_A));
        manager.onEvent(new PromptDownloadEvent(NS, PROMPT_KEY, VERSION_B));
        manager.onEvent(new PromptDownloadEvent(NS, PROMPT_KEY, VERSION_B));
        
        manager.shutdown();
        
        verify(aiResourceVersionPersistService)
            .incrementDownloadCount(eq(NS), eq(PROMPT_KEY), eq(PROMPT_TYPE), eq(VERSION_A), eq(1L));
        verify(aiResourceVersionPersistService)
            .incrementDownloadCount(eq(NS), eq(PROMPT_KEY), eq(PROMPT_TYPE), eq(VERSION_B), eq(2L));
        // Two separate increments on the resource-level aggregate (one per version batch).
        verify(aiResourcePersistService, times(2))
            .incrementDownloadCount(eq(NS), eq(PROMPT_KEY), eq(PROMPT_TYPE), anyLong());
    }
    
    @Test
    void testOnEventIgnoresUnrelatedEvents() {
        // Events of other types must not cause any counter increment or DB call.
        manager.onEvent(new UnrelatedEvent());
        manager.shutdown();
        
        verifyNoInteractions(aiResourcePersistService);
        verifyNoInteractions(aiResourceVersionPersistService);
    }
    
    @Test
    void testShutdownWithEmptyCounterDoesNotHitDb() {
        // No events received at all.
        manager.shutdown();
        
        verifyNoInteractions(aiResourcePersistService);
        verifyNoInteractions(aiResourceVersionPersistService);
    }
    
    @Test
    void testFlushPutsCountBackOnFailure() {
        // Simulate a DB failure during version-level increment.
        when(aiResourceVersionPersistService.incrementDownloadCount(eq(NS), eq(PROMPT_KEY),
            eq(PROMPT_TYPE),
            eq(VERSION_A), eq(2L))).thenThrow(new RuntimeException("simulated db error"));
        
        manager.onEvent(new PromptDownloadEvent(NS, PROMPT_KEY, VERSION_A));
        manager.onEvent(new PromptDownloadEvent(NS, PROMPT_KEY, VERSION_A));
        
        // First shutdown triggers flush which fails; counters should be restored.
        // We cannot observe the restored counter directly without reflection,
        // but we can verify the aggregate increment was not called (flow short-circuited on failure).
        manager.shutdown();
        
        verify(aiResourceVersionPersistService)
            .incrementDownloadCount(eq(NS), eq(PROMPT_KEY), eq(PROMPT_TYPE), eq(VERSION_A), eq(2L));
        // Aggregate update should NOT happen when version-level update throws.
        verify(aiResourcePersistService, never())
            .incrementDownloadCount(eq(NS), eq(PROMPT_KEY), eq(PROMPT_TYPE), anyLong());
    }
    
    @Test
    void testShutdownIsTolerantToFlushException() {
        // If flush throws, shutdown must not propagate the exception.
        doThrow(new RuntimeException("boom")).when(aiResourceVersionPersistService)
            .incrementDownloadCount(eq(NS), eq(PROMPT_KEY), eq(PROMPT_TYPE), eq(VERSION_A), eq(1L));
        
        manager.onEvent(new PromptDownloadEvent(NS, PROMPT_KEY, VERSION_A));
        
        // Should not throw.
        manager.shutdown();
        assertTrue(true);
    }
    
    @Test
    void testSuccessfulFlushRemovesEntryImmediately() {
        manager.onEvent(new PromptDownloadEvent(NS, PROMPT_KEY, VERSION_A));
        manager.shutdown();
        assertEquals(0, counterMapSize());
        
        manager.shutdown();
        
        verify(aiResourceVersionPersistService, times(1))
            .incrementDownloadCount(eq(NS), eq(PROMPT_KEY), eq(PROMPT_TYPE), eq(VERSION_A), eq(1L));
        verify(aiResourcePersistService, times(1))
            .incrementDownloadCount(eq(NS), eq(PROMPT_KEY), eq(PROMPT_TYPE), eq(1L));
    }
    
    @Test
    void testPutBackCountsAreRetriedOnNextFlush() {
        // First flush: version-level increment throws. Counter should be put back.
        when(aiResourceVersionPersistService.incrementDownloadCount(eq(NS), eq(PROMPT_KEY),
            eq(PROMPT_TYPE),
            eq(VERSION_A), eq(1L))).thenThrow(new RuntimeException("simulated db error"));
        
        manager.onEvent(new PromptDownloadEvent(NS, PROMPT_KEY, VERSION_A));
        manager.shutdown();
        
        // Aggregate increment must NOT have been called because the version-level update failed.
        verify(aiResourcePersistService, never())
            .incrementDownloadCount(eq(NS), eq(PROMPT_KEY), eq(PROMPT_TYPE), anyLong());
        
        // Now reset the mock so the next flush succeeds and the put-back counter gets drained.
        reset(aiResourceVersionPersistService, aiResourcePersistService);
        
        // Second shutdown triggers another flush over the previously put-back count (= 1).
        manager.shutdown();
        
        verify(aiResourceVersionPersistService, times(1))
            .incrementDownloadCount(eq(NS), eq(PROMPT_KEY), eq(PROMPT_TYPE), eq(VERSION_A), eq(1L));
        verify(aiResourcePersistService, times(1))
            .incrementDownloadCount(eq(NS), eq(PROMPT_KEY), eq(PROMPT_TYPE), eq(1L));
    }
    
    @Test
    void testOnEventAfterSuccessfulFlushAccumulatesAgain() {
        // Flush once successfully.
        manager.onEvent(new PromptDownloadEvent(NS, PROMPT_KEY, VERSION_A));
        manager.shutdown();
        
        manager.onEvent(new PromptDownloadEvent(NS, PROMPT_KEY, VERSION_A));
        manager.onEvent(new PromptDownloadEvent(NS, PROMPT_KEY, VERSION_A));
        manager.onEvent(new PromptDownloadEvent(NS, PROMPT_KEY, VERSION_A));
        manager.shutdown();
        
        verify(aiResourceVersionPersistService, times(1))
            .incrementDownloadCount(eq(NS), eq(PROMPT_KEY), eq(PROMPT_TYPE), eq(VERSION_A), eq(1L));
        verify(aiResourceVersionPersistService, times(1))
            .incrementDownloadCount(eq(NS), eq(PROMPT_KEY), eq(PROMPT_TYPE), eq(VERSION_A), eq(3L));
        verify(aiResourcePersistService, times(1))
            .incrementDownloadCount(eq(NS), eq(PROMPT_KEY), eq(PROMPT_TYPE), eq(1L));
        verify(aiResourcePersistService, times(1))
            .incrementDownloadCount(eq(NS), eq(PROMPT_KEY), eq(PROMPT_TYPE), eq(3L));
    }
    
    @Test
    void flushShouldRetryOnlyResourceAfterVersionSucceeds() {
        when(aiResourcePersistService.incrementDownloadCount(NS, PROMPT_KEY, PROMPT_TYPE, 2L))
            .thenThrow(new RuntimeException("resource unavailable")).thenReturn(true);
        manager.onEvent(new PromptDownloadEvent(NS, PROMPT_KEY, VERSION_A));
        manager.onEvent(new PromptDownloadEvent(NS, PROMPT_KEY, VERSION_A));
        
        invokeFlush();
        assertEquals(1, counterMapSize());
        invokeFlush();
        
        verify(aiResourceVersionPersistService).incrementDownloadCount(NS, PROMPT_KEY, PROMPT_TYPE,
            VERSION_A, 2L);
        verify(aiResourcePersistService, times(2)).incrementDownloadCount(NS, PROMPT_KEY,
            PROMPT_TYPE,
            2L);
        verifyNoMoreInteractions(aiResourceVersionPersistService, aiResourcePersistService);
        assertEquals(0, counterMapSize());
    }
    
    @Test
    void flushShouldRetryBothDeltasWhenVersionFails() {
        when(aiResourceVersionPersistService.incrementDownloadCount(NS, PROMPT_KEY, PROMPT_TYPE,
            VERSION_A, 2L)).thenThrow(new RuntimeException("version unavailable")).thenReturn(1);
        manager.onEvent(new PromptDownloadEvent(NS, PROMPT_KEY, VERSION_A));
        manager.onEvent(new PromptDownloadEvent(NS, PROMPT_KEY, VERSION_A));
        
        invokeFlush();
        verifyNoInteractions(aiResourcePersistService);
        invokeFlush();
        
        verify(aiResourceVersionPersistService, times(2)).incrementDownloadCount(NS, PROMPT_KEY,
            PROMPT_TYPE,
            VERSION_A, 2L);
        verify(aiResourcePersistService).incrementDownloadCount(NS, PROMPT_KEY, PROMPT_TYPE, 2L);
        verifyNoMoreInteractions(aiResourceVersionPersistService, aiResourcePersistService);
        assertEquals(0, counterMapSize());
    }
    
    @Test
    void resourceRetryShouldMergeWithEventsReceivedDuringPersistence() {
        when(aiResourcePersistService.incrementDownloadCount(NS, PROMPT_KEY, PROMPT_TYPE, 1L))
            .thenAnswer(invocation -> {
                manager.onEvent(new PromptDownloadEvent(NS, PROMPT_KEY, VERSION_A));
                throw new RuntimeException("resource unavailable");
            });
        manager.onEvent(new PromptDownloadEvent(NS, PROMPT_KEY, VERSION_A));
        
        invokeFlush();
        invokeFlush();
        
        verify(aiResourceVersionPersistService, times(2)).incrementDownloadCount(NS, PROMPT_KEY,
            PROMPT_TYPE,
            VERSION_A, 1L);
        verify(aiResourcePersistService).incrementDownloadCount(NS, PROMPT_KEY, PROMPT_TYPE, 1L);
        verify(aiResourcePersistService).incrementDownloadCount(NS, PROMPT_KEY, PROMPT_TYPE, 2L);
        verifyNoMoreInteractions(aiResourceVersionPersistService, aiResourcePersistService);
        assertEquals(0, counterMapSize());
    }
    
    @Test
    void concurrentEventsAndFlushShouldPreserveEveryDownload() throws Exception {
        AtomicLong versionTotal = new AtomicLong();
        AtomicLong resourceTotal = new AtomicLong();
        when(aiResourceVersionPersistService.incrementDownloadCount(eq(NS), eq(PROMPT_KEY),
            eq(PROMPT_TYPE),
            eq(VERSION_A), anyLong())).thenAnswer(invocation -> {
                versionTotal.addAndGet(invocation.getArgument(4));
                return 1;
            });
        when(
            aiResourcePersistService.incrementDownloadCount(eq(NS), eq(PROMPT_KEY), eq(PROMPT_TYPE),
                anyLong()))
            .thenAnswer(invocation -> {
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
                    manager.onEvent(new PromptDownloadEvent(NS, PROMPT_KEY, VERSION_A));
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
    
    /**
     * A dummy event that {@link PromptDownloadCountManager#onEvent(Event)} should ignore.
     */
    private static final class UnrelatedEvent extends Event {
        
        private static final long serialVersionUID = 1L;
    }
}
