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

import com.alibaba.nacos.ai.service.skills.lifecycle.handler.SkillDraftLifecycleHandler;
import com.alibaba.nacos.ai.service.skills.lifecycle.handler.SkillManageDraftHandler;
import com.alibaba.nacos.ai.service.skills.lifecycle.handler.SkillPackageDraftHandler;
import com.alibaba.nacos.ai.service.skills.lifecycle.handler.SkillReadVersionResolver;
import com.alibaba.nacos.ai.service.skills.lifecycle.handler.SkillUpdateDraftHandler;
import com.alibaba.nacos.ai.service.skills.lifecycle.handler.VersionedSkillDraftLifecycleHandler;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Routes each skill operation to its governing {@link SkillDraftMode} and matching
 * {@link SkillDraftLifecycleHandler} (or narrow operation-family view).
 *
 * <p>Deciders are evaluated in ascending {@link SkillDraftModeDecider#order()} order; the first
 * non-null mode wins. When no decider returns a mode, or no handler is registered for the decided
 * mode, the router falls back to {@link SkillDraftMode#VERSIONED}.</p>
 *
 * @author nacos
 */
@Component
public class SkillDraftModeRouter {
    
    private final List<SkillDraftModeDecider> deciders;
    
    private final Map<SkillDraftMode, SkillDraftLifecycleHandler> handlers;
    
    private final SkillDraftLifecycleHandler defaultHandler;
    
    @Autowired
    public SkillDraftModeRouter(List<SkillDraftModeDecider> deciders,
        List<SkillDraftLifecycleHandler> handlers) {
        List<SkillDraftModeDecider> ordered = new ArrayList<>();
        if (deciders != null) {
            for (SkillDraftModeDecider decider : deciders) {
                if (decider != null) {
                    ordered.add(decider);
                }
            }
        }
        ordered.sort(Comparator.comparingInt(SkillDraftModeDecider::order));
        this.deciders = Collections.unmodifiableList(ordered);
        
        Map<SkillDraftMode, SkillDraftLifecycleHandler> map = new LinkedHashMap<>();
        if (handlers != null) {
            for (SkillDraftLifecycleHandler handler : handlers) {
                if (handler != null && handler.mode() != null) {
                    map.put(handler.mode(), handler);
                }
            }
        }
        if (!map.containsKey(SkillDraftMode.VERSIONED)) {
            map.put(SkillDraftMode.VERSIONED, new VersionedSkillDraftLifecycleHandler());
        }
        this.handlers = Collections.unmodifiableMap(map);
        this.defaultHandler = this.handlers.get(SkillDraftMode.VERSIONED);
    }
    
    /**
     * Create a default router with no extra deciders and only the built-in {@code VERSIONED}
     * handler.
     *
     * @return default router
     */
    public static SkillDraftModeRouter createDefault() {
        return new SkillDraftModeRouter(Collections.emptyList(),
            Collections.singletonList(new VersionedSkillDraftLifecycleHandler()));
    }
    
    /**
     * Resolve the draft mode governing the given skill context.
     *
     * @param context skill draft mode context
     * @return resolved mode (never null)
     */
    public SkillDraftMode resolveMode(SkillDraftModeContext context) {
        for (SkillDraftModeDecider decider : deciders) {
            SkillDraftMode decided = decider.decide(context);
            if (decided != null) {
                return decided;
            }
        }
        return SkillDraftMode.VERSIONED;
    }
    
    /**
     * Resolve the full lifecycle handler for the given skill context.
     *
     * @param context skill draft mode context
     * @return lifecycle handler (never null)
     */
    public SkillDraftLifecycleHandler resolveHandler(SkillDraftModeContext context) {
        return getHandler(resolveMode(context));
    }
    
    /**
     * Look up a registered handler by draft mode, falling back to {@link SkillDraftMode#VERSIONED}.
     *
     * @param mode draft mode
     * @return lifecycle handler (never null)
     */
    public SkillDraftLifecycleHandler getHandler(SkillDraftMode mode) {
        SkillDraftLifecycleHandler handler = mode == null ? null : handlers.get(mode);
        return handler != null ? handler : defaultHandler;
    }
    
    /**
     * Resolve the narrow Update handler view for the given context.
     *
     * @param context skill draft mode context
     * @return update draft handler
     */
    public SkillUpdateDraftHandler resolveUpdateHandler(SkillDraftModeContext context) {
        return resolveHandler(context);
    }
    
    /**
     * Resolve the narrow Manage handler view for the given context.
     *
     * @param context skill draft mode context
     * @return manage draft handler
     */
    public SkillManageDraftHandler resolveManageHandler(SkillDraftModeContext context) {
        return resolveHandler(context);
    }
    
    /**
     * Resolve the narrow Package handler view for the given context.
     *
     * @param context skill draft mode context
     * @return package draft handler
     */
    public SkillPackageDraftHandler resolvePackageHandler(SkillDraftModeContext context) {
        return resolveHandler(context);
    }
    
    /**
     * Resolve the narrow read-version resolver view for the given context.
     *
     * @param context skill draft mode context
     * @return read version resolver
     */
    public SkillReadVersionResolver resolveReadVersionResolver(SkillDraftModeContext context) {
        return resolveHandler(context);
    }
}
