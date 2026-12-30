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
import com.alibaba.nacos.common.executor.ExecutorFactory;
import com.alibaba.nacos.common.notify.Event;
import com.alibaba.nacos.common.notify.NotifyCenter;
import com.alibaba.nacos.common.notify.listener.SmartSubscriber;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Accumulates prompt download events in memory and flushes to DB periodically. Each node maintains its own counter
 * and uses atomic SQL ({@code download_count = download_count + N}) for cluster safety.
 *
 * <p>This class subscribes to {@link PromptDownloadEvent} via {@link NotifyCenter}.</p>
 *
 * @author nacos
 * @since 3.2.0
 */
@Component
public class PromptDownloadCountManager extends SmartSubscriber {
    
    private static final Logger LOGGER = LoggerFactory.getLogger(PromptDownloadCountManager.class);
    
    private static final String RESOURCE_TYPE_PROMPT = "prompt";
    
    /**
     * Flush interval in seconds.
     */
    private static final long FLUSH_INTERVAL_SECONDS = 10;
    
    /**
     * Pending version and resource increments per namespace, name and version.
     */
    private final ConcurrentHashMap<DownloadCountKey, PendingDelta> counterMap =
        new ConcurrentHashMap<>();
    
    private final AiResourcePersistService aiResourcePersistService;
    
    private final AiResourceVersionPersistService aiResourceVersionPersistService;
    
    private final ScheduledExecutorService scheduler;
    
    public PromptDownloadCountManager(AiResourcePersistService aiResourcePersistService,
        AiResourceVersionPersistService aiResourceVersionPersistService) {
        this.aiResourcePersistService = aiResourcePersistService;
        this.aiResourceVersionPersistService = aiResourceVersionPersistService;
        this.scheduler = ExecutorFactory.newSingleScheduledExecutorService(
            r -> {
                Thread t = new Thread(r, "com.alibaba.nacos.ai.prompt-download-count-flusher");
                t.setDaemon(true);
                return t;
            });
        this.scheduler.scheduleWithFixedDelay(this::flush, FLUSH_INTERVAL_SECONDS,
            FLUSH_INTERVAL_SECONDS,
            TimeUnit.SECONDS);
        NotifyCenter.registerSubscriber(this);
    }
    
    @Override
    public List<Class<? extends Event>> subscribeTypes() {
        return Collections.singletonList(PromptDownloadEvent.class);
    }
    
    @Override
    public void onEvent(Event event) {
        if (event instanceof PromptDownloadEvent downloadEvent) {
            DownloadCountKey key =
                new DownloadCountKey(downloadEvent.getNamespaceId(), downloadEvent.getName(),
                    downloadEvent.getVersion());
            counterMap.merge(key, PendingDelta.ONE, PendingDelta::plus);
        }
    }
    
    /**
     * Drain each key atomically before doing I/O. A version failure defers both writes;
     * once the version succeeds, only the resource increment can be retried.
     */
    private synchronized void flush() {
        for (DownloadCountKey key : counterMap.keySet()) {
            PendingDelta delta = counterMap.remove(key);
            if (delta == null) {
                continue;
            }
            long versionCount = delta.versionCount();
            try {
                if (versionCount > 0) {
                    aiResourceVersionPersistService.incrementDownloadCount(key.namespaceId,
                        key.name, RESOURCE_TYPE_PROMPT, key.version, versionCount);
                    versionCount = 0;
                }
                aiResourcePersistService.incrementDownloadCount(key.namespaceId, key.name,
                    RESOURCE_TYPE_PROMPT, delta.resourceCount());
            } catch (Exception e) {
                counterMap.merge(key, new PendingDelta(versionCount, delta.resourceCount()),
                    PendingDelta::plus);
                LOGGER.warn("Failed to flush prompt download count for {}@{}: {}", key.name,
                    key.version, e.getMessage());
            }
        }
    }
    
    /**
     * Stop subscription and scheduling before the final flush.
     */
    @PreDestroy
    public void shutdown() {
        NotifyCenter.deregisterSubscriber(this);
        scheduler.shutdown();
        try {
            flush();
        } catch (Exception e) {
            LOGGER.warn("Failed to flush prompt download counts on shutdown: {}", e.getMessage());
        }
    }
    
    private record PendingDelta(long versionCount, long resourceCount) {
        
        private static final PendingDelta ONE = new PendingDelta(1, 1);
        
        private PendingDelta plus(PendingDelta other) {
            return new PendingDelta(versionCount + other.versionCount,
                resourceCount + other.resourceCount);
        }
    }
    
    /**
     * Composite key for download counter.
     */
    private static final class DownloadCountKey {
        
        private final String namespaceId;
        
        private final String name;
        
        private final String version;
        
        DownloadCountKey(String namespaceId, String name, String version) {
            this.namespaceId = namespaceId;
            this.name = name;
            this.version = version;
        }
        
        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof DownloadCountKey that)) {
                return false;
            }
            return Objects.equals(namespaceId, that.namespaceId) && Objects.equals(name, that.name)
                && Objects.equals(version, that.version);
        }
        
        @Override
        public int hashCode() {
            return Objects.hash(namespaceId, name, version);
        }
    }
}
