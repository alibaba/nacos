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

package com.alibaba.nacos.airegistry.service.ard;

import com.alibaba.nacos.common.utils.JacksonUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** ARD child selectors. Expand only the first name, preserve literal members and wildcard positions. */
record ArdFilterPath(String root, List<String> selectors) {
    
    private static final Pattern CHILD = Pattern.compile(
        "[ \\t\\n\\r]*+(?:\\.([a-zA-Z_\\x{80}-\\x{10ffff}][a-zA-Z_0-9\\x{80}-\\x{10ffff}]*|\\*)"
            + "|\\[[ \\t\\n\\r]*+(\\*|'(?:[^'\\\\\\x00-\\x1f]|\\\\.)*+'|\"(?:[^\"\\\\\\x00-\\x1f]|\\\\.)*+\")[ \\t\\n\\r]*+\\])");
    
    static ArdFilterPath parse(String input, ArdContextResolver.ResolvedContext context) {
        Matcher matcher = CHILD.matcher(input);
        int offset = 1;
        List<String> steps = new ArrayList<>();
        while (offset < input.length()) {
            matcher.region(offset, input.length());
            if (!matcher.lookingAt()) {
                throw invalid();
            }
            String token = matcher.group(1) == null ? matcher.group(2) : matcher.group(1);
            steps.add("*".equals(token) ? null : name(token));
            offset = matcher.end();
        }
        if (steps.isEmpty() || steps.get(0) == null) {
            throw invalid();
        }
        String field = ArdTermPathResolver.canonical(context.expand(steps.remove(0)));
        return new ArdFilterPath(field, Collections.unmodifiableList(steps));
    }
    
    private static String name(String token) {
        char quote = token.charAt(0);
        if (quote != '"' && quote != '\'') {
            return token;
        }
        StringBuilder value = new StringBuilder();
        for (int i = 1; i < token.length() - 1; i++) {
            char ch = token.charAt(i);
            if (ch == '\\') {
                char escape = token.charAt(++i);
                if (escape == quote || escape == '/' || escape == '\\') {
                    ch = escape;
                } else if ("bfnrt".indexOf(escape) >= 0) {
                    ch = "\b\f\n\r\t".charAt("bfnrt".indexOf(escape));
                } else if (escape == 'u' && i + 4 < token.length() - 1) {
                    String hex = token.substring(i + 1, i + 5);
                    if (!hex.matches("[a-fA-F0-9]{4}")) {
                        throw invalid();
                    }
                    ch = (char) Integer.parseInt(hex, 16);
                    i += 4;
                } else {
                    throw invalid();
                }
            }
            value.append(ch);
        }
        if (value.codePoints().anyMatch(c -> c >= 0xd800 && c <= 0xdfff)) {
            throw invalid();
        }
        return value.toString();
    }
    
    static ArdFilterPath term(String name) {
        return new ArdFilterPath(name, null);
    }
    
    String field() {
        // Scalar terms may have legacy matching rules (for example displayName contains).
        // Keep explicit paths separate in both the predicate registry and page fingerprint.
        if (selectors == null || selectors.isEmpty()
            && ("type".equals(root) || "version".equals(root) || "source".equals(root))) {
            return root;
        }
        return "$" + root + JacksonUtils.toJson(selectors);
    }
    
    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid ARD filter path");
    }
}
