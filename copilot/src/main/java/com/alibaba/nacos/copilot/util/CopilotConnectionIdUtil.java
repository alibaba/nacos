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

package com.alibaba.nacos.copilot.util;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Canonical identity for Copilot connections, independent of their display names.
 *
 * @author nacos
 */
public final class CopilotConnectionIdUtil {
    
    private static final Pattern VALID_ID =
        Pattern.compile("[a-zA-Z0-9_-]*[a-zA-Z0-9][a-zA-Z0-9_-]*");
    
    private CopilotConnectionIdUtil() {
    }
    
    /**
     * Check the accepted ID grammar: ASCII letters, digits, dashes and underscores, with
     * at least one letter or digit. Leading and trailing whitespace is ignored.
     *
     * @param id declared or submitted connection ID
     * @return whether the input is an accepted spelling
     */
    public static boolean isValid(String id) {
        return id != null && VALID_ID.matcher(id.trim()).matches();
    }
    
    /**
     * Normalize an accepted spelling to lowercase ASCII letters and digits. Unsupported
     * characters are not stripped to guess an ID.
     *
     * @param id declared or submitted connection ID
     * @return canonical ID, {@code null} for blank input, or the trimmed invalid input
     *         unchanged for diagnostics
     */
    public static String normalize(String id) {
        if (id == null || id.trim().isEmpty()) {
            return null;
        }
        if (!isValid(id)) {
            return id.trim();
        }
        return id.trim().toLowerCase(Locale.ROOT).replace("-", "").replace("_", "");
    }
}
