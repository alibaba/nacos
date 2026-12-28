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

package com.alibaba.nacos.copilot.connection;

import com.alibaba.nacos.common.utils.StringUtils;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Default routing: explicit selection, then deployment connections, then the legacy one.
 *
 * <p>A connection can serve a request when it is enabled, its declaration is valid, and it has
 * a usable credential. Provider resolution and client construction are attempted by the caller
 * in this order, so a broken connection never hides the next one while no request has been sent.
 *
 * @author nacos
 */
@Component
public class DefaultCopilotModelRouter implements CopilotModelRouter {
    
    @Override
    public List<CopilotModelConnection> candidates(ConnectionTable table,
        String selectedConnection) {
        List<CopilotModelConnection> candidates = new ArrayList<>();
        if (table == null) {
            return candidates;
        }
        Set<String> added = new LinkedHashSet<>();
        addRunnable(candidates, added, table.get(selectedConnection));
        addRunnableSource(candidates, added, table, ConnectionSource.DEPLOYMENT);
        addRunnableSource(candidates, added, table, ConnectionSource.LEGACY);
        return candidates;
    }
    
    /**
     * Whether a connection can serve a request in the current snapshot.
     *
     * <p>This is a call-time condition: a disabled connection, an invalid declaration, or a
     * missing credential disqualifies it without changing the saved declaration.
     *
     * @param connection connection to check
     * @return true when the connection can be handed to the model resolver
     */
    public static boolean isRunnable(CopilotModelConnection connection) {
        return connection != null && connection.isEnabled() && connection.isConfigValid()
            && hasUsableCredential(connection);
    }
    
    private static boolean hasUsableCredential(CopilotModelConnection connection) {
        if (ConnectionSource.LEGACY == connection.getSource()) {
            return StringUtils.isNotBlank(connection.getApiKey());
        }
        // An absent deployment credential may come from the provider environment. A declared
        // blank one is an explicit clear and must fail instead of restoring an environment value.
        return connection.getApiKey() == null || StringUtils.isNotBlank(connection.getApiKey());
    }
    
    private void addRunnableSource(List<CopilotModelConnection> candidates, Set<String> added,
        ConnectionTable table, ConnectionSource source) {
        for (CopilotModelConnection connection : table.getAll()) {
            if (connection.getSource() == source) {
                addRunnable(candidates, added, connection);
            }
        }
    }
    
    private void addRunnable(List<CopilotModelConnection> candidates, Set<String> added,
        CopilotModelConnection connection) {
        if (isRunnable(connection) && added.add(connection.getName())) {
            candidates.add(connection);
        }
    }
}
