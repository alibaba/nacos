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

import com.alibaba.nacos.common.utils.IoUtils;
import com.alibaba.nacos.common.utils.JacksonUtils;
import com.alibaba.nacos.plugin.ai.vector.AiResourceVectorChunk;
import com.alibaba.nacos.plugin.ai.vector.AiResourceVectorDocument;
import com.alibaba.nacos.plugin.ai.vector.AiResourceVectorHit;
import com.alibaba.nacos.sys.env.EnvUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.mock.env.MockEnvironment;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link QdrantAiResourceVectorIndex} against a stub HTTP server.
 *
 * @author nacos
 */
class QdrantAiResourceVectorIndexTest {
    
    private static final String COLLECTION = "/collections/nacos_ai_resource";
    
    private final List<String> calls = new ArrayList<>();
    
    private final Map<String, JsonNode> bodies = new HashMap<>();
    
    private final Map<String, List<String>> replies = new HashMap<>();
    
    private ConfigurableEnvironment cachedEnvironment;
    
    private HttpServer server;
    
    private final QdrantAiResourceVectorIndex vectorIndex = new QdrantAiResourceVectorIndex();
    
    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::handle);
        server.start();
        cachedEnvironment = EnvUtil.getEnvironment();
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty(QdrantAiResourceVectorIndex.KEY_URL,
            "http://127.0.0.1:" + server.getAddress().getPort());
        EnvUtil.setEnvironment(environment);
    }
    
    @AfterEach
    void tearDown() {
        server.stop(0);
        EnvUtil.setEnvironment(cachedEnvironment);
    }
    
    @Test
    void shouldBeUnavailableWithoutUrl() {
        EnvUtil.setEnvironment(new MockEnvironment());
        
        assertFalse(vectorIndex.available());
    }
    
    @Test
    void shouldBeUnavailableWhenUnreachable() {
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty(QdrantAiResourceVectorIndex.KEY_URL, "http://127.0.0.1:1");
        EnvUtil.setEnvironment(environment);
        
        assertFalse(vectorIndex.available());
    }
    
    @Test
    void shouldIgnoreWhitespaceAndTrailingSlashInUrl() {
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty(QdrantAiResourceVectorIndex.KEY_URL,
            " http://127.0.0.1:" + server.getAddress().getPort() + "/ ");
        EnvUtil.setEnvironment(environment);
        reply("GET " + COLLECTION, "404");
        
        assertTrue(vectorIndex.available());
        assertEquals(List.of("GET " + COLLECTION), calls);
    }
    
    @Test
    void shouldWriteNewGenerationBeforeDeletingOthers() {
        reply("GET " + COLLECTION, "404");
        
        vectorIndex.replaceResourceVersion("public", "agent", "weather", "1.0.0",
            Collections.singletonList(document()));
        
        List<String> expected = new ArrayList<>(List.of("GET " + COLLECTION, "PUT " + COLLECTION));
        expected.addAll(Collections.nCopies(7, "PUT " + COLLECTION + "/index"));
        expected.addAll(List.of("PUT " + COLLECTION + "/points",
            "POST " + COLLECTION + "/points/delete"));
        assertEquals(expected, calls);
        assertEquals(3, bodies.get("PUT " + COLLECTION).at("/vectors/size").asInt());
        JsonNode point = bodies.get("PUT " + COLLECTION + "/points").at("/points/0");
        assertEquals(101L, point.path("id").asLong());
        JsonNode filter = bodies.get("POST " + COLLECTION + "/points/delete").path("filter");
        assertEquals("1.0.0", filter.at("/must/3/match/value").asText());
        assertEquals(point.at("/payload/generation").asText(),
            filter.at("/must_not/0/match/value").asText());
    }
    
    @Test
    void shouldCreateMissingPayloadIndexesWhenChecked() {
        reply("GET " + COLLECTION, "{\"result\":{\"payload_schema\":{"
            + "\"namespace_id\":{},\"resource_type\":{},\"resource_name\":{},"
            + "\"resource_version\":{},\"embedding_model\":{},\"generation\":{}}}}");
        
        assertTrue(vectorIndex.available());
        
        assertEquals(List.of("GET " + COLLECTION, "PUT " + COLLECTION + "/index"), calls);
        assertEquals("integer", bodies.get("PUT " + COLLECTION + "/index").path("field_schema")
            .asText());
    }
    
    @Test
    void shouldTolerateCollectionCreatedByAnotherNode() {
        reply("GET " + COLLECTION, "404", "{\"result\":{}}");
        reply("PUT " + COLLECTION, "409");
        
        vectorIndex.addDocuments(Collections.singletonList(document()));
        
        assertEquals("PUT " + COLLECTION + "/points", calls.get(calls.size() - 1));
    }
    
    @Test
    void shouldMapSearchHits() {
        reply("POST " + COLLECTION + "/points/query", "{\"result\":{\"points\":[{"
            + "\"score\":0.9,\"payload\":{\"document_id\":11,\"chunk_id\":101,"
            + "\"resource_type\":\"agent\",\"resource_name\":\"weather\","
            + "\"resource_version\":\"1.0.0\",\"chunk_type\":\"description\"}}]}}");
        
        List<AiResourceVectorHit> hits = vectorIndex.search("public", "model",
            new double[] {1, 0, 0}, List.of("agent"), 10);
        
        assertEquals(1, hits.size());
        assertEquals(11L, hits.get(0).getDocumentId());
        assertEquals(101L, hits.get(0).getChunkId());
        assertEquals("weather", hits.get(0).getResourceName());
        assertEquals(0.9D, hits.get(0).getScore());
    }
    
    @Test
    void shouldReturnNoHitsWhenCollectionMissing() {
        reply("POST " + COLLECTION + "/points/query", "404");
        
        assertTrue(vectorIndex.search("public", "model", new double[] {1, 0, 0}, null, 10)
            .isEmpty());
    }
    
    @Test
    void shouldStepAsideWhenVectorSizeDiffers() {
        String size8 = "{\"result\":{\"config\":{\"params\":{\"vectors\":{\"size\":8}}}}}";
        String size3 = "{\"result\":{\"config\":{\"params\":{\"vectors\":{\"size\":3}}}}}";
        reply("POST " + COLLECTION + "/points/query", "400");
        reply("GET " + COLLECTION, size8);
        
        assertTrue(vectorIndex.search("public", "model", new double[] {1, 0, 0}, null, 10)
            .isEmpty());
        assertFalse(vectorIndex.available());
        
        reply("GET " + COLLECTION, size3);
        assertTrue(vectorIndex.available());
        assertThrows(IllegalStateException.class,
            () -> vectorIndex.search("public", "model", new double[] {1, 0, 0}, null, 10));
    }
    
    @Test
    void shouldCheckReadinessAgainstDocumentId() {
        reply("POST " + COLLECTION + "/points/count", "{\"result\":{\"count\":2}}");
        
        assertTrue(vectorIndex.isResourceVersionReady("public", "agent", "weather", "1.0.0",
            "model", 11L, 2));
        assertEquals(11L, bodies.get("POST " + COLLECTION + "/points/count")
            .at("/filter/must/5/match/value").asLong());
        assertFalse(vectorIndex.isResourceVersionReady("public", "agent", "weather", "1.0.0",
            "model", 11L, 3));
    }
    
    private void handle(HttpExchange exchange) throws IOException {
        String call = exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath();
        calls.add(call);
        String body = IoUtils.toString(exchange.getRequestBody(), null);
        if (!body.isEmpty()) {
            bodies.put(call, JacksonUtils.toObj(body));
        }
        List<String> queued = replies.getOrDefault(call, List.of("{\"result\":{}}"));
        String reply = queued.size() > 1 ? queued.remove(0) : queued.get(0);
        int status = reply.matches("\\d{3}") ? Integer.parseInt(reply) : 200;
        byte[] payload = (status == 200 ? reply : "{}").getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, payload.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(payload);
        }
    }
    
    private void reply(String call, String... responses) {
        replies.put(call, new ArrayList<>(List.of(responses)));
    }
    
    private static AiResourceVectorDocument document() {
        AiResourceVectorChunk chunk = new AiResourceVectorChunk();
        chunk.setId(101L);
        chunk.setDocumentId(11L);
        chunk.setNamespaceId("public");
        chunk.setResourceType("agent");
        chunk.setResourceName("weather");
        chunk.setResourceVersion("1.0.0");
        return new AiResourceVectorDocument(chunk, "model", new double[] {1, 0, 0});
    }
}
