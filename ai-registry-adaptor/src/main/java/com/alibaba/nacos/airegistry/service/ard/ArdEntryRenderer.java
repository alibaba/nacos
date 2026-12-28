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

import com.alibaba.nacos.airegistry.model.ard.ArdCatalogEntry;
import com.alibaba.nacos.airegistry.model.ard.ArdEntry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.Objects;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * Separates current publication from the legacy-compatible discovery projection.
 *
 * @author nacos
 */
public final class ArdEntryRenderer {
    
    private static final Logger LOGGER = LoggerFactory.getLogger(ArdEntryRenderer.class);
    
    private static final Set<String> MANIFEST_KEYS = Set.of("contributor", "subject", "signature",
        "additionalSignatures", "trustSchema", "attestations", "provenance", "extensions");
    
    static void validateEntries(List<? extends ArdCatalogEntry> entries) {
        Map<String, Set<String>> versions = new HashMap<>();
        for (ArdCatalogEntry entry : entries) {
            String id = entry.getIdentifier();
            if (!absolute(id) || entry.getType() == null || entry.getType().isBlank()
                || (entry.getUrl() == null) == (entry.getData() == null)
                || "latest".equals(entry.getVersion())) {
                throw new IllegalStateException("Invalid ARD discovery entry");
            }
            Set<String> seen = versions.computeIfAbsent(id, key -> new HashSet<>());
            if (!seen.add(entry.getVersion()) || seen.size() > 1 && seen.contains(null)) {
                throw new IllegalStateException("Conflicting ARD entry versions");
            }
            if (entry.getTrustManifests() != null) {
                for (Map<String, Object> trust : entry.getTrustManifests()) {
                    if (!MANIFEST_KEYS.containsAll(trust.keySet())
                        || !absolute(trust.get("contributor"))) {
                        throw new IllegalStateException("Invalid ARD trust declaration");
                    }
                    if (trust.containsKey("subject")
                        && (!(trust.get("subject") instanceof Map<?, ?> subject)
                            || subject.containsKey("version") != (entry.getVersion() != null)
                            || !Objects.equals(subject.get("version"), entry.getVersion()))) {
                        throw new IllegalStateException("Invalid ARD subject version");
                    }
                }
            }
        }
    }
    
    private static boolean absolute(Object value) {
        try {
            return value instanceof String uri && URI.create(uri).isAbsolute();
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }
    
    private ArdEntryRenderer() {
    }
    
    /**
     * Copy complete entry fields into a current manifest entry, retaining query examples.
     * Search-only fields are not copied. Count recommendations never remove an entry.
     *
     * @param source complete source entry
     * @return independently projected manifest entry
     */
    public static ArdEntry manifestEntry(ArdCatalogEntry source) {
        ArdEntry result = new ArdEntry();
        result.setIdentifier(source.getIdentifier());
        result.setDisplayName(source.getDisplayName());
        result.setType(source.getType());
        result.setUrl(source.getUrl());
        result.setDescription(source.getDescription());
        result.setTags(source.getTags() == null ? null : new ArrayList<>(source.getTags()));
        result.setCapabilities(
            source.getCapabilities() == null ? null : new ArrayList<>(source.getCapabilities()));
        List<String> queries = source.getRepresentativeQueries();
        result.setRepresentativeQueries(queries == null ? null : new ArrayList<>(queries));
        result.setVersion(source.getVersion());
        result.setUpdatedAt(source.getUpdatedAt());
        result.setMetadata(
            source.getMetadata() == null ? null : new LinkedHashMap<>(source.getMetadata()));
        result.setData(source.getData());
        result.setDigest(source.getDigest());
        result.setPublisher(source.getPublisher());
        result.setTrustManifests(source.getTrustManifests());
        int count = queries == null ? 0 : queries.size();
        if (count < 2 || count > 5) {
            LOGGER.warn(
                "ARD entry {} publishes {} representative queries; recommended count is 2 to 5",
                source.getIdentifier(), count);
        }
        return result;
    }
    
    /**
     * Select the stable legacy subset without modifying the canonical search data.
     *
     * @param queries canonical query examples
     * @return up to five examples, or null when fewer than two are available
     */
    public static List<String> legacyQueries(List<String> queries) {
        return queries == null || queries.size() < 2 ? null
            : new ArrayList<>(queries.subList(0, Math.min(queries.size(), 5)));
    }
}
