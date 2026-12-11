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
import com.alibaba.nacos.common.utils.StringUtils;
import com.alibaba.nacos.plugin.ai.vector.AiResourceVectorChunk;
import com.alibaba.nacos.plugin.ai.vector.AiResourceVectorDocument;
import com.alibaba.nacos.plugin.ai.vector.AiResourceVectorHit;
import com.alibaba.nacos.plugin.ai.vector.spi.AiResourceVectorIndex;
import com.alibaba.nacos.sys.env.EnvUtil;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Qdrant implementation for AI resource embeddings.
 *
 * @author nacos
 */
public class QdrantAiResourceVectorIndex implements AiResourceVectorIndex {
    
    public static final String TYPE = "qdrant";
    
    static final String KEY_URL = "nacos.ai.resource.search.vector.qdrant.url";
    
    static final String KEY_API_KEY = "nacos.ai.resource.search.vector.qdrant.api-key";
    
    static final String KEY_COLLECTION = "nacos.ai.resource.search.vector.qdrant.collection";
    
    private static final String DEFAULT_COLLECTION = "nacos_ai_resource";
    
    private static final int BATCH_SIZE = 256;
    
    private static final int CONNECT_TIMEOUT_MILLIS = 3000;
    
    private static final int READ_TIMEOUT_MILLIS = 10000;
    
    private static final String[][] PAYLOAD_INDEXES = {{"namespace_id", "keyword"},
        {"resource_type", "keyword"}, {"resource_name", "keyword"},
        {"resource_version", "keyword"}, {"embedding_model", "keyword"},
        {"generation", "keyword"}, {"document_id", "integer"}};
    
    private volatile int dimension;
    
    @Override
    public boolean available() {
        if (url().isEmpty()) {
            return false;
        }
        try {
            JsonNode collection = request("GET", collectionPath(""), null);
            if (collection == null) {
                return true;
            }
            // After a change to a model of another dimension, index for keyword search only
            // until the collection is dropped.
            if (dimension != 0 && vectorSize(collection) != dimension) {
                return false;
            }
            createMissingIndexes(collection);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }
    
    @Override
    public void replaceResourceVersion(String namespaceId, String resourceType,
        String resourceName, String resourceVersion,
        Collection<AiResourceVectorDocument> documents) {
        // Write the new set before removing the old one so search never sees a partial set.
        String generation = UUID.randomUUID().toString();
        upsert(documents, generation);
        delete(map("must", versionConditions(namespaceId, resourceType, resourceName,
            resourceVersion), "must_not",
            Collections.singletonList(match("generation",
                generation))));
    }
    
    @Override
    public void addDocuments(Collection<AiResourceVectorDocument> documents) {
        upsert(documents, UUID.randomUUID().toString());
    }
    
    @Override
    public void deleteByResource(String namespaceId, String resourceType, String resourceName) {
        delete(map("must", Arrays.asList(match("namespace_id", namespaceId),
            match("resource_type", resourceType), match("resource_name", resourceName))));
    }
    
    @Override
    public void deleteByResourceVersion(String namespaceId, String resourceType,
        String resourceName, String resourceVersion) {
        delete(map("must",
            versionConditions(namespaceId, resourceType, resourceName, resourceVersion)));
    }
    
    @Override
    public boolean isResourceVersionReady(String namespaceId, String resourceType,
        String resourceName, String resourceVersion, String embeddingModel,
        int expectedDocumentCount) {
        List<Object> must =
            versionConditions(namespaceId, resourceType, resourceName, resourceVersion);
        must.add(match("embedding_model", embeddingModel));
        return count(must) == expectedDocumentCount;
    }
    
    @Override
    public boolean isResourceVersionReady(String namespaceId, String resourceType,
        String resourceName, String resourceVersion, String embeddingModel,
        long expectedDocumentId, int expectedDocumentCount) {
        List<Object> must =
            versionConditions(namespaceId, resourceType, resourceName, resourceVersion);
        must.add(match("embedding_model", embeddingModel));
        if (count(must) != expectedDocumentCount) {
            return false;
        }
        must.add(match("document_id", expectedDocumentId));
        return count(must) == expectedDocumentCount;
    }
    
    @Override
    public List<AiResourceVectorHit> search(String namespaceId, String embeddingModel,
        double[] queryVector, List<String> resourceTypes, int limit) {
        if (StringUtils.isBlank(embeddingModel) || queryVector == null || queryVector.length == 0
            || limit <= 0) {
            return Collections.emptyList();
        }
        List<Object> must = new ArrayList<>();
        must.add(match("namespace_id", namespaceId));
        must.add(match("embedding_model", embeddingModel));
        if (resourceTypes != null && !resourceTypes.isEmpty()) {
            must.add(map("key", "resource_type", "match", map("any", resourceTypes)));
        }
        dimension = queryVector.length;
        JsonNode response;
        try {
            response = request("POST", collectionPath("/points/query"), map("query", queryVector,
                "filter", map("must", must), "limit", limit, "with_payload", true));
        } catch (IllegalStateException e) {
            int size = vectorSize(request("GET", collectionPath(""), null));
            if (size > 0 && size != dimension) {
                return Collections.emptyList();
            }
            throw e;
        }
        if (response == null) {
            return Collections.emptyList();
        }
        List<AiResourceVectorHit> hits = new ArrayList<>();
        for (JsonNode point : response.path("result").path("points")) {
            JsonNode payload = point.path("payload");
            AiResourceVectorHit hit = new AiResourceVectorHit();
            hit.setDocumentId(payload.path("document_id").asLong());
            hit.setChunkId(payload.path("chunk_id").asLong());
            hit.setResourceType(payload.path("resource_type").asText());
            hit.setResourceName(payload.path("resource_name").asText());
            hit.setResourceVersion(payload.path("resource_version").asText());
            hit.setChunkType(payload.path("chunk_type").asText(null));
            hit.setScore(point.path("score").asDouble());
            hits.add(hit);
        }
        return hits;
    }
    
    private void upsert(Collection<AiResourceVectorDocument> documents, String generation) {
        if (documents == null || documents.isEmpty()) {
            return;
        }
        List<Object> points = new ArrayList<>();
        for (AiResourceVectorDocument document : documents) {
            AiResourceVectorChunk chunk = document.getChunk();
            points.add(map("id", chunk.getId(), "vector", document.getEmbedding(), "payload",
                map("namespace_id", chunk.getNamespaceId(), "document_id", chunk.getDocumentId(),
                    "chunk_id", chunk.getId(), "resource_type", chunk.getResourceType(),
                    "resource_name", chunk.getResourceName(), "resource_version",
                    chunk.getResourceVersion(), "chunk_type", chunk.getChunkType(),
                    "embedding_model", document.getEmbeddingModel(), "generation", generation)));
        }
        dimension = documents.iterator().next().getEmbedding().length;
        ensureCollection(dimension);
        for (int i = 0; i < points.size(); i += BATCH_SIZE) {
            List<Object> batch = points.subList(i, Math.min(i + BATCH_SIZE, points.size()));
            if (request("PUT", collectionPath("/points?wait=true"), map("points", batch)) == null) {
                throw new IllegalStateException("Qdrant collection " + collection() + " not found");
            }
        }
    }
    
    private void ensureCollection(int dimension) {
        JsonNode collection = request("GET", collectionPath(""), null);
        if (collection == null) {
            try {
                request("PUT", collectionPath(""),
                    map("vectors", map("size", dimension, "distance", "Cosine")));
            } catch (IllegalStateException e) {
                // Another Nacos node may have created it first.
                if (request("GET", collectionPath(""), null) == null) {
                    throw e;
                }
            }
        }
        createMissingIndexes(collection);
    }
    
    private void createMissingIndexes(JsonNode collection) {
        // Filters need payload indexes on Qdrant clusters that run in strict mode.
        JsonNode schema = collection == null ? null : collection.at("/result/payload_schema");
        for (String[] index : PAYLOAD_INDEXES) {
            if (schema == null || !schema.has(index[0])) {
                request("PUT", collectionPath("/index?wait=true"),
                    map("field_name", index[0], "field_schema", index[1]));
            }
        }
    }
    
    private static int vectorSize(JsonNode collection) {
        return collection == null ? 0 : collection.at("/result/config/params/vectors/size").asInt();
    }
    
    private void delete(Map<String, Object> filter) {
        request("POST", collectionPath("/points/delete?wait=true"), map("filter", filter));
    }
    
    private long count(List<Object> must) {
        JsonNode response = request("POST", collectionPath("/points/count"),
            map("filter", map("must", must), "exact", true));
        return response == null ? 0L : response.path("result").path("count").asLong();
    }
    
    private static List<Object> versionConditions(String namespaceId, String resourceType,
        String resourceName, String resourceVersion) {
        return new ArrayList<>(Arrays.asList(match("namespace_id", namespaceId),
            match("resource_type", resourceType), match("resource_name", resourceName),
            match("resource_version", resourceVersion)));
    }
    
    private static Map<String, Object> match(String key, Object value) {
        return map("key", key, "match", map("value", value));
    }
    
    private static Map<String, Object> map(Object... keysAndValues) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            result.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return result;
    }
    
    // Returns null when Qdrant answers 404.
    JsonNode request(String method, String path, Object body) {
        try {
            HttpURLConnection connection =
                (HttpURLConnection) new URL(url() + path)
                    .openConnection();
            connection.setRequestMethod(method);
            connection.setConnectTimeout(CONNECT_TIMEOUT_MILLIS);
            connection.setReadTimeout(READ_TIMEOUT_MILLIS);
            String apiKey = property(KEY_API_KEY, StringUtils.EMPTY);
            if (StringUtils.isNotBlank(apiKey)) {
                connection.setRequestProperty("api-key", apiKey);
            }
            if (body != null) {
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json");
                try (OutputStream output = connection.getOutputStream()) {
                    output.write(JacksonUtils.toJsonBytes(body));
                }
            }
            int status = connection.getResponseCode();
            String response;
            try (InputStream input = status < HttpURLConnection.HTTP_MULT_CHOICE
                ? connection.getInputStream() : connection.getErrorStream()) {
                response = IoUtils.toString(input, null);
            }
            if (status == HttpURLConnection.HTTP_NOT_FOUND) {
                return null;
            }
            if (status >= HttpURLConnection.HTTP_MULT_CHOICE) {
                throw new IllegalStateException(
                    "Qdrant " + method + " " + path + " returned " + status + ": " + response);
            }
            return JacksonUtils.toObj(response);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
    
    private static String url() {
        String url = property(KEY_URL, StringUtils.EMPTY).trim();
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        return url;
    }
    
    private String collectionPath(String suffix) {
        return "/collections/" + collection() + suffix;
    }
    
    private String collection() {
        return property(KEY_COLLECTION, DEFAULT_COLLECTION);
    }
    
    private static String property(String key, String defaultValue) {
        return EnvUtil.getEnvironment() == null ? defaultValue
            : EnvUtil.getProperty(key, defaultValue);
    }
}
