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

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Preserve local IDs. Only an authorized Appendix C identifier establishes a publisher. */
final class ArdIdentifierCodec {
    
    private static final String COMPONENT = "(?:[a-zA-Z0-9_~.!$&'()*+,;=@/-]|%[a-fA-F0-9]{2})++";
    private static final Pattern AIR =
        Pattern.compile("urn:air:([^:]+):" + COMPONENT + "(?::" + COMPONENT + ")?");
    
    private ArdIdentifierCodec() {
    }
    
    static String encode(String value) {
        return "n1_" + Base64.getUrlEncoder().withoutPadding()
            .encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }
    
    static String decode(String encoded) {
        if (!encoded.startsWith("n1_")) {
            throw new IllegalArgumentException("Invalid ARD component prefix");
        }
        String value =
            new String(Base64.getUrlDecoder().decode(encoded.substring(3)), StandardCharsets.UTF_8);
        if (!encode(value).equals(encoded)) {
            throw new IllegalArgumentException("Non-canonical ARD component");
        }
        return value;
    }
    
    static String published(String domain, String namespace, String name, String kind) {
        return "urn:air:" + ArdTrustIdentityValidator.normalizePublisher(domain) + ":"
            + encode(namespace) + "/" + encode(name) + ":" + encode(kind);
    }
    
    static String publisher(String identifier) {
        Matcher match = AIR.matcher(identifier);
        if (!match.matches()) {
            return null;
        }
        try {
            return ArdTrustIdentityValidator.normalizePublisher(match.group(1));
        } catch (IllegalStateException invalidDomain) {
            return null;
        }
    }
}
