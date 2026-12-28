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

import java.util.List;
import java.util.regex.Pattern;

/**
 * Resolves vocabulary roots while retaining literal paths inside opaque JSON members.
 *
 * @author nacos
 */
final class ArdTermPathResolver {
    
    private static final String NS = "https://agenticresourcediscovery.org/ns#";
    private static final String UNSUPPORTED = "urn:nacos:ard:unsupported:";
    private static final Pattern PATH = Pattern.compile("^[^.\\s]+(?:\\.[^.\\s]+)*$");
    private final ArdContextResolver.ResolvedContext context;
    
    ArdTermPathResolver(ArdContextResolver.ResolvedContext context) {
        this.context = context;
    }
    
    ArdFilterPath resolve(String key) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("Invalid ARD field");
        }
        if (key.startsWith("$")) {
            return ArdFilterPath.parse(key, context);
        }
        if ("publisher".equals(key)) {
            return ArdFilterPath.term(key);
        }
        if (key.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException("Invalid ARD term");
        }
        return ArdFilterPath.term(canonical(context.expand(key)));
    }
    
    static ArdFilterPath legacy(String key) {
        validateLiteral(key);
        if (key.startsWith("metadata.")) {
            String member = key.substring("metadata.".length());
            if (member.contains(".") || !ArdPublicFieldPolicy.METADATA.contains(member)) {
                throw new IllegalArgumentException("Unsupported legacy ARD metadata field");
            }
            return new ArdFilterPath("metadata", List.of(member));
        }
        if (!ArdPublicFieldPolicy.TERMS.contains(key)) {
            throw new IllegalArgumentException("Unsupported legacy ARD field");
        }
        return ArdFilterPath.term(key);
    }
    
    static void validateLiteral(String path) {
        if (path == null || !PATH.matcher(path).matches()) {
            throw new IllegalArgumentException("Invalid ARD field path: " + path);
        }
    }
    
    static String canonical(String iri) {
        if ((NS + "mediaType").equals(iri)) {
            return "type";
        }
        if (iri != null && iri.startsWith(NS) && !(NS + "type").equals(iri)
            && ArdPublicFieldPolicy.TERMS.contains(iri.substring(NS.length()))) {
            String name = iri.substring(NS.length());
            return "publisher".equals(name) ? "publisherMember" : name;
        }
        return UNSUPPORTED + iri;
    }
}
