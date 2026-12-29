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

package com.alibaba.nacos.client.ai.cache;

import com.alibaba.nacos.api.ai.constant.AiConstants;
import com.alibaba.nacos.api.ai.model.prompt.Prompt;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.client.ai.event.PromptChangedEvent;
import com.alibaba.nacos.client.ai.remote.AiClientProxy;
import com.alibaba.nacos.client.env.NacosClientProperties;
import com.alibaba.nacos.common.notify.Event;
import com.alibaba.nacos.common.notify.NotifyCenter;
import com.alibaba.nacos.common.notify.listener.Subscriber;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NacosPromptCacheHolderTest {
    
    @Mock
    private AiClientProxy aiClientProxy;
    
    private NacosPromptCacheHolder cacheHolder;
    
    private final List<MockPromptEventSubscriber> registeredSubscribers = new ArrayList<>();
    
    @BeforeEach
    void setUp() {
        Properties properties = new Properties();
        // Use a long interval so scheduled polling does not race with manual updater.run().
        properties.put(AiConstants.AI_PROMPT_CACHE_UPDATE_INTERVAL, "60000");
        NotifyCenter.registerToPublisher(PromptChangedEvent.class, 16384);
        cacheHolder = new NacosPromptCacheHolder(aiClientProxy,
            NacosClientProperties.PROTOTYPE.derive(properties));
    }
    
    @AfterEach
    void tearDown() throws NacosException {
        for (MockPromptEventSubscriber each : registeredSubscribers) {
            NotifyCenter.deregisterSubscriber(each);
        }
        registeredSubscribers.clear();
        cacheHolder.shutdown();
        NotifyCenter.deregisterPublisher(PromptChangedEvent.class);
    }
    
    @Test
    void subscribePromptShouldReturnNullAndScheduleWhenNotFound() throws Exception {
        when(aiClientProxy.queryPrompt("p1", "1.0.0", null, null))
            .thenThrow(new NacosException(NacosException.NOT_FOUND, "not found"));
        
        Prompt result = cacheHolder.subscribePrompt("p1", "1.0.0", null);
        
        assertNull(result);
        assertEquals(1, getUpdateTaskMap().size());
    }
    
    @Test
    void subscribePromptShouldCacheButNotPublishEventWhenFound() throws Exception {
        Prompt prompt = new Prompt("p1", "1.0.0", "v1");
        prompt.setMd5("m1");
        when(aiClientProxy.queryPrompt("p1", "1.0.0", null, null)).thenReturn(prompt);
        MockPromptEventSubscriber subscriber = registerMockSubscriber();
        
        Prompt result = cacheHolder.subscribePrompt("p1", "1.0.0", null);
        
        assertNotNull(result);
        assertNotNull(getPromptCache().get("p1::version:1.0.0"));
        // Initial subscribe must NOT publish event; the caller (NacosAiService)
        // is responsible for the first listener notification to avoid double-invocation.
        assertFalse(subscriber.await(200),
            "Initial subscribe should not publish event via NotifyCenter");
        assertFalse(subscriber.invokedMark.get(), "Subscriber should not be invoked");
    }
    
    @Test
    void updaterShouldIgnoreWhenNotModified() throws Exception {
        Prompt prompt = new Prompt("p1", "1.0.0", "v1");
        prompt.setMd5("m1");
        when(aiClientProxy.queryPrompt("p1", "1.0.0", null, null)).thenReturn(prompt);
        when(aiClientProxy.queryPrompt("p1", "1.0.0", null, "m1"))
            .thenThrow(new NacosException(NacosException.NOT_MODIFIED, "up to date"));
        cacheHolder.subscribePrompt("p1", "1.0.0", null);
        MockPromptEventSubscriber subscriber = registerMockSubscriber();
        
        Runnable updater = getOnlyUpdater();
        updater.run();
        
        assertEquals("v1", getPromptCache().get("p1::version:1.0.0").getTemplate());
        assertFalse(subscriber.await(200), "Not modified prompt should not publish event");
        assertFalse(subscriber.invokedMark.get(), "Subscriber should not be invoked");
    }
    
    @Test
    void secondSubscribeShouldPublishEventWhenContentChanged() throws Exception {
        Prompt first = new Prompt("p1", "1.0.0", "v1");
        first.setMd5("m1");
        Prompt second = new Prompt("p1", "1.0.0", "v2");
        second.setMd5("m2");
        when(aiClientProxy.queryPrompt("p1", "1.0.0", null, null)).thenReturn(first, second);
        cacheHolder.subscribePrompt("p1", "1.0.0", null);
        MockPromptEventSubscriber subscriber = registerMockSubscriber();
        
        Prompt result = cacheHolder.subscribePrompt("p1", "1.0.0", null);
        
        assertEquals("v2", result.getTemplate());
        assertEquals("v2", getPromptCache().get("p1::version:1.0.0").getTemplate());
        assertTrue(subscriber.await(5000),
            "Warm-cache re-subscribe that observes a change should notify existing listeners");
        assertTrue(subscriber.invokedMark.get());
    }
    
    /**
     * Regression for concurrent first-subscribe race: both queries see an empty task map
     * if firstSubscribe is checked before the remote call. A returns v1 and silently
     * warms the cache; B then returns v2. Only the computeIfAbsent creator may warm
     * silently — B must go through processPrompt so existing listeners get v2. Otherwise
     * the next poll would send v2's MD5, a 304 would leave listeners stuck on v1.
     */
    @Test
    void concurrentSubscribeShouldNotifyExistingListenersWhenSecondQueryDiffers()
        throws Exception {
        Prompt v1 = new Prompt("p1", "1.0.0", "v1");
        v1.setMd5("m1");
        Prompt v2 = new Prompt("p1", "1.0.0", "v2");
        v2.setMd5("m2");
        
        CountDownLatch bothQueriesInFlight = new CountDownLatch(2);
        CountDownLatch releaseFirstQuery = new CountDownLatch(1);
        CountDownLatch releaseSecondQuery = new CountDownLatch(1);
        AtomicInteger queryOrder = new AtomicInteger(0);
        
        when(aiClientProxy.queryPrompt(eq("p1"), eq("1.0.0"), isNull(), isNull()))
            .thenAnswer(invocation -> {
                int order = queryOrder.incrementAndGet();
                bothQueriesInFlight.countDown();
                if (order == 1) {
                    assertTrue(releaseFirstQuery.await(5, TimeUnit.SECONDS),
                        "first query should be released");
                    return v1;
                }
                assertTrue(releaseSecondQuery.await(5, TimeUnit.SECONDS),
                    "second query should be released");
                return v2;
            });
        when(aiClientProxy.queryPrompt(eq("p1"), eq("1.0.0"), isNull(), eq("m2")))
            .thenThrow(new NacosException(NacosException.NOT_MODIFIED, "up to date"));
        
        MockPromptEventSubscriber subscriber = registerMockSubscriber();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Prompt> future1 =
                pool.submit(() -> cacheHolder.subscribePrompt("p1", "1.0.0", null));
            Future<Prompt> future2 =
                pool.submit(() -> cacheHolder.subscribePrompt("p1", "1.0.0", null));
            
            assertTrue(bothQueriesInFlight.await(5, TimeUnit.SECONDS),
                "both subscribe queries should be in flight");
            
            // Complete A first: creates the polling task and silently caches v1.
            // Do not await a specific Future — submission order may not match query order.
            releaseFirstQuery.countDown();
            assertTrue(awaitCondition(() -> {
                Prompt cached = getPromptCache().get("p1::version:1.0.0");
                return getUpdateTaskMap().size() == 1 && cached != null
                    && "v1".equals(cached.getTemplate());
            }, 5000), "first completed subscribe should silently warm cache with v1");
            assertFalse(subscriber.invokedMark.get(),
                "Silent warm-up on task creation must not publish NotifyCenter event");
            
            // Complete B with v2: task already exists, so processPrompt must notify.
            releaseSecondQuery.countDown();
            Prompt result1 = future1.get(5, TimeUnit.SECONDS);
            Prompt result2 = future2.get(5, TimeUnit.SECONDS);
            Set<String> templates = new HashSet<>();
            templates.add(result1.getTemplate());
            templates.add(result2.getTemplate());
            assertEquals(Set.of("v1", "v2"), templates);
            assertTrue(subscriber.await(5000),
                "Existing listeners must receive v2 from the second concurrent subscribe");
            assertNotNull(subscriber.lastEvent);
            assertNotNull(subscriber.lastEvent.getPrompt());
            assertEquals("v2", subscriber.lastEvent.getPrompt().getTemplate());
            assertEquals("v2", getPromptCache().get("p1::version:1.0.0").getTemplate());
            
            // Next poll returns 304 for v2's MD5 — cache and listeners must stay on v2.
            subscriber.reset();
            getOnlyUpdater().run();
            assertEquals("v2", getPromptCache().get("p1::version:1.0.0").getTemplate());
            assertFalse(subscriber.await(200),
                "304 poll must not publish; listeners must already hold v2");
        } finally {
            pool.shutdownNow();
        }
    }
    
    private boolean awaitCondition(Condition condition, long timeoutMs) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        while (System.nanoTime() < deadline) {
            if (condition.evaluate()) {
                return true;
            }
            TimeUnit.MILLISECONDS.sleep(10);
        }
        return condition.evaluate();
    }
    
    @FunctionalInterface
    private interface Condition {
        
        boolean evaluate() throws Exception;
    }
    
    @Test
    void updaterShouldPublishEventWhenContentChanged() throws Exception {
        Prompt first = new Prompt("p1", "1.0.0", "v1");
        first.setMd5("m1");
        Prompt second = new Prompt("p1", "1.0.0", "v2");
        second.setMd5("m2");
        when(aiClientProxy.queryPrompt("p1", "1.0.0", null, null)).thenReturn(first);
        when(aiClientProxy.queryPrompt("p1", "1.0.0", null, "m1")).thenReturn(second);
        cacheHolder.subscribePrompt("p1", "1.0.0", null);
        MockPromptEventSubscriber subscriber = registerMockSubscriber();
        
        Runnable updater = getOnlyUpdater();
        updater.run();
        
        assertEquals("v2", getPromptCache().get("p1::version:1.0.0").getTemplate());
        assertTrue(subscriber.await(5000), "Changed prompt should publish event");
        assertTrue(subscriber.invokedMark.get());
    }
    
    @Test
    void updaterShouldEvictAndPublishNullEventWhenNotFound() throws Exception {
        Prompt prompt = new Prompt("p1", "1.0.0", "v1");
        prompt.setMd5("m1");
        when(aiClientProxy.queryPrompt("p1", "1.0.0", null, null)).thenReturn(prompt);
        when(aiClientProxy.queryPrompt("p1", "1.0.0", null, "m1"))
            .thenThrow(new NacosException(NacosException.NOT_FOUND, "not found"));
        cacheHolder.subscribePrompt("p1", "1.0.0", null);
        MockPromptEventSubscriber subscriber = registerMockSubscriber();
        
        Runnable updater = getOnlyUpdater();
        updater.run();
        
        assertNull(getPromptCache().get("p1::version:1.0.0"));
        assertTrue(subscriber.await(5000),
            "Null event should be received by subscriber within 5 seconds");
        assertTrue(subscriber.invokedMark.get());
    }
    
    @Test
    void unsubscribePromptShouldCancelTaskAndRemoveCache() throws Exception {
        Prompt prompt = new Prompt("p1", "1.0.0", "v1");
        when(aiClientProxy.queryPrompt("p1", "1.0.0", null, null)).thenReturn(prompt);
        cacheHolder.subscribePrompt("p1", "1.0.0", null);
        
        cacheHolder.unsubscribePrompt("p1", "1.0.0", null);
        
        assertTrue(getUpdateTaskMap().isEmpty());
        assertTrue(getPromptCache().isEmpty());
        verify(aiClientProxy, never()).queryPrompt("p1", null, null, null);
    }
    
    @Test
    void subscribePromptShouldThrowWhenUnexpectedException() throws Exception {
        when(aiClientProxy.queryPrompt("p1", "1.0.0", null, null))
            .thenThrow(new NacosException(NacosException.SERVER_ERROR, "server error"));
        
        org.junit.jupiter.api.Assertions.assertThrows(NacosException.class,
            () -> cacheHolder.subscribePrompt("p1", "1.0.0", null));
    }
    
    @Test
    void updaterShouldIgnoreGeneralExceptionAndKeepCache() throws Exception {
        Prompt prompt = new Prompt("p1", "1.0.0", "v1");
        prompt.setMd5("m1");
        when(aiClientProxy.queryPrompt("p1", "1.0.0", null, null)).thenReturn(prompt);
        when(aiClientProxy.queryPrompt("p1", "1.0.0", null, "m1"))
            .thenThrow(new NacosException(NacosException.SERVER_ERROR, "server error"));
        cacheHolder.subscribePrompt("p1", "1.0.0", null);
        
        Runnable updater = getOnlyUpdater();
        updater.run();
        
        assertNotNull(getPromptCache().get("p1::version:1.0.0"));
        assertEquals(1, getUpdateTaskMap().size());
    }
    
    @SuppressWarnings("unchecked")
    private Map<String, Prompt> getPromptCache() throws Exception {
        Field field = NacosPromptCacheHolder.class.getDeclaredField("promptCache");
        field.setAccessible(true);
        return (Map<String, Prompt>) field.get(cacheHolder);
    }
    
    @SuppressWarnings("unchecked")
    private Map<String, Object> getUpdateTaskMap() throws Exception {
        Field field = NacosPromptCacheHolder.class.getDeclaredField("updateTaskMap");
        field.setAccessible(true);
        return (Map<String, Object>) field.get(cacheHolder);
    }
    
    private Runnable getOnlyUpdater() throws Exception {
        Object updater = getUpdateTaskMap().values().iterator().next();
        return (Runnable) updater;
    }
    
    private MockPromptEventSubscriber registerMockSubscriber() {
        MockPromptEventSubscriber subscriber = new MockPromptEventSubscriber();
        NotifyCenter.registerSubscriber(subscriber);
        registeredSubscribers.add(subscriber);
        return subscriber;
    }
    
    private static class MockPromptEventSubscriber extends Subscriber<PromptChangedEvent> {
        
        private final AtomicBoolean invokedMark = new AtomicBoolean(false);
        private volatile CountDownLatch latch = new CountDownLatch(1);
        private volatile PromptChangedEvent lastEvent;
        
        @Override
        public void onEvent(PromptChangedEvent event) {
            lastEvent = event;
            invokedMark.set(true);
            latch.countDown();
        }
        
        @Override
        public Class<? extends Event> subscribeType() {
            return PromptChangedEvent.class;
        }
        
        boolean await(long timeoutMs) throws InterruptedException {
            return latch.await(timeoutMs, TimeUnit.MILLISECONDS);
        }
        
        void reset() {
            invokedMark.set(false);
            lastEvent = null;
            latch = new CountDownLatch(1);
        }
    }
}
