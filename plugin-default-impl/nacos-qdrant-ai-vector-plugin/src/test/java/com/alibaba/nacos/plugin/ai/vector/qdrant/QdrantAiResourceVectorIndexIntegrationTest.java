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

package com.alibaba.nacos.plugin.ai.vector.qdrant;

import com.alibaba.nacos.plugin.ai.vector.AiResourceVectorChunk;
import com.alibaba.nacos.plugin.ai.vector.AiResourceVectorDocument;
import com.alibaba.nacos.plugin.ai.vector.AiResourceVectorHit;
import com.alibaba.nacos.sys.env.EnvUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.mock.env.MockEnvironment;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Tests {@link QdrantAiResourceVectorIndex} against the Qdrant at {@code QDRANT_URL}.
 *
 * @author nacos
 */
class QdrantAiResourceVectorIndexIntegrationTest {
    
    private static final String MODEL = "model";
    
    private ConfigurableEnvironment cachedEnvironment;
    
    private final QdrantAiResourceVectorIndex vectorIndex = new QdrantAiResourceVectorIndex();
    
    @BeforeEach
    void setUp() {
        String url = System.getenv("QDRANT_URL");
        assumeTrue(url != null, "QDRANT_URL is not set");
        cachedEnvironment = EnvUtil.getEnvironment();
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty(QdrantAiResourceVectorIndex.KEY_URL, url);
        environment.setProperty(QdrantAiResourceVectorIndex.KEY_COLLECTION,
            "nacos_it_" + UUID.randomUUID().toString().replace("-", ""));
        EnvUtil.setEnvironment(environment);
    }
    
    @AfterEach
    void tearDown() {
        if (System.getenv("QDRANT_URL") == null) {
            return;
        }
        vectorIndex.request("DELETE", "/collections/"
            + EnvUtil.getProperty(QdrantAiResourceVectorIndex.KEY_COLLECTION), null);
        EnvUtil.setEnvironment(cachedEnvironment);
    }
    
    @Test
    void shouldScopeSearchByNamespaceResourceTypeAndModel() {
        assertTrue(vectorIndex.available());
        assertTrue(search("public", MODEL, null).isEmpty());
        vectorIndex.addDocuments(List.of(document("public", "agent", "weather", 11L, 101L),
            document("dev", "agent", "weather", 21L, 201L),
            document("public", "skill", "forecast", 12L, 301L)));
        
        assertEquals(List.of(101L, 301L), chunkIds(search("public", MODEL, null)));
        assertEquals(List.of(201L), chunkIds(search("dev", MODEL, null)));
        assertEquals(List.of(301L), chunkIds(search("public", MODEL, List.of("skill"))));
        assertTrue(search("public", "other-model", null).isEmpty());
    }
    
    @Test
    void shouldReplaceResourceVersion() {
        vectorIndex.replaceResourceVersion("public", "agent", "weather", "1.0.0",
            List.of(document("public", "agent", "weather", 11L, 101L),
                document("public", "agent", "weather", 11L, 102L)));
        assertTrue(ready(11L, 2));
        
        vectorIndex.replaceResourceVersion("public", "agent", "weather", "1.0.0",
            List.of(document("public", "agent", "weather", 15L, 501L)));
        assertTrue(ready(15L, 1));
        assertFalse(ready(11L, 2));
        
        vectorIndex.replaceResourceVersion("public", "agent", "weather", "1.0.0",
            List.of(document("public", "agent", "weather", 15L, 501L),
                document("public", "agent", "weather", 15L, 502L)));
        assertEquals(List.of(501L, 502L), chunkIds(search("public", MODEL, null)));
    }
    
    @Test
    void shouldKeepOldVersionVisibleUntilReplacementCompletes() {
        vectorIndex.replaceResourceVersion("public", "agent", "weather", "1.0.0",
            List.of(document("public", "agent", "weather", 11L, 101L),
                document("public", "agent", "weather", 11L, 102L)));
        List<AiResourceVectorDocument> documents = LongStream.rangeClosed(101, 357)
            .mapToObj(id -> document("public", "agent", "weather", 15L, id))
            .collect(Collectors.toList());
        List<AiResourceVectorDocument> failing = new ArrayList<>(documents);
        failing.set(256, new AiResourceVectorDocument(documents.get(256).getChunk(), MODEL,
            new double[] {1, 0, 0}));
        
        assertThrows(IllegalStateException.class, () -> vectorIndex.replaceResourceVersion(
            "public", "agent", "weather", "1.0.0", failing));
        assertEquals(List.of(101L, 102L), chunkIds(search("public", MODEL, null)));
        assertTrue(ready(11L, 2));
        
        vectorIndex.replaceResourceVersion("public", "agent", "weather", "1.0.0", documents);
        assertTrue(ready(15L, 257));
        assertTrue(search("public", MODEL, null).stream()
            .allMatch(hit -> hit.getDocumentId() == 15L));
    }
    
    @Test
    void shouldDeleteByResourceAndVersion() {
        vectorIndex.addDocuments(List.of(document("public", "agent", "weather", 11L, 101L),
            document("public", "agent", "other", 12L, 102L)));
        
        vectorIndex.deleteByResourceVersion("public", "agent", "weather", "2.0.0");
        assertEquals(List.of(101L, 102L), chunkIds(search("public", MODEL, null)));
        vectorIndex.deleteByResourceVersion("public", "agent", "weather", "1.0.0");
        assertEquals(List.of(102L), chunkIds(search("public", MODEL, null)));
        vectorIndex.deleteByResource("public", "agent", "other");
        assertTrue(search("public", MODEL, null).isEmpty());
    }
    
    @Test
    void shouldWriteMoreThanOneBatch() {
        List<AiResourceVectorDocument> documents = LongStream.rangeClosed(1, 600)
            .mapToObj(id -> document("public", "agent", "weather", 11L, id))
            .collect(Collectors.toList());
        
        vectorIndex.replaceResourceVersion("public", "agent", "weather", "1.0.0", documents);
        
        assertTrue(ready(11L, 600));
    }
    
    @Test
    void shouldStepAsideUntilCollectionOfAnotherSizeIsDropped() {
        String collection = "/collections/"
            + EnvUtil.getProperty(QdrantAiResourceVectorIndex.KEY_COLLECTION);
        vectorIndex.request("PUT", collection,
            Map.of("vectors", Map.of("size", 8, "distance", "Cosine")));
        List<AiResourceVectorDocument> documents =
            List.of(document("public", "agent", "weather", 11L, 101L));
        
        assertThrows(IllegalStateException.class, () -> vectorIndex.addDocuments(documents));
        assertFalse(vectorIndex.available());
        assertTrue(search("public", MODEL, null).isEmpty());
        
        vectorIndex.request("DELETE", collection, null);
        assertTrue(vectorIndex.available());
        vectorIndex.addDocuments(documents);
        assertEquals(List.of(101L), chunkIds(search("public", MODEL, null)));
    }
    
    private List<AiResourceVectorHit> search(String namespaceId, String model,
        List<String> resourceTypes) {
        return vectorIndex.search(namespaceId, model, new double[] {1, 0}, resourceTypes, 10);
    }
    
    private boolean ready(long documentId, int count) {
        return vectorIndex.isResourceVersionReady("public", "agent", "weather", "1.0.0", MODEL,
            documentId, count);
    }
    
    private static List<Long> chunkIds(List<AiResourceVectorHit> hits) {
        return hits.stream().map(AiResourceVectorHit::getChunkId).sorted()
            .collect(Collectors.toList());
    }
    
    private static AiResourceVectorDocument document(String namespaceId, String resourceType,
        String resourceName, long documentId, long chunkId) {
        AiResourceVectorChunk chunk = new AiResourceVectorChunk();
        chunk.setId(chunkId);
        chunk.setDocumentId(documentId);
        chunk.setNamespaceId(namespaceId);
        chunk.setResourceType(resourceType);
        chunk.setResourceName(resourceName);
        chunk.setResourceVersion("1.0.0");
        return new AiResourceVectorDocument(chunk, MODEL, new double[] {1, 0});
    }
}
