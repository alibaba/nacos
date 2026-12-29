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

package com.alibaba.nacos.ai.service.search;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/** Child selectors over a JSON tree. A null selector denotes a wildcard, including object values. */
public final class AiResourceSearchPath {
    
    private AiResourceSearchPath() {
    }
    
    /** Return only string nodes, without flattening arrays or converting numbers and booleans. */
    public static List<String> strings(Object root, List<String> selectors) {
        if (root == null) {
            return List.of();
        }
        List<Object> nodes = List.of(root);
        for (String selector : selectors) {
            List<Object> children = new ArrayList<>();
            for (Object node : nodes) {
                if (node instanceof Map<?, ?> object) {
                    if (selector == null) {
                        children.addAll(object.values());
                    } else if (object.containsKey(selector)) {
                        children.add(object.get(selector));
                    }
                } else if (selector == null && node instanceof Collection<?> array) {
                    children.addAll(array);
                }
            }
            nodes = children;
            if (nodes.isEmpty()) {
                return List.of();
            }
        }
        return nodes.stream().filter(String.class::isInstance).map(String.class::cast).toList();
    }
}
