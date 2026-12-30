/*
 * Copyright 1999-2026 Alibaba Group Holding Ltd.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.alibaba.nacos.test.adminapi.config;

import com.alibaba.nacos.api.config.ConfigType;
import com.alibaba.nacos.api.model.v2.ErrorCode;
import com.alibaba.nacos.common.http.param.Query;
import com.alibaba.nacos.common.utils.JacksonUtils;
import com.alibaba.nacos.config.server.constant.Constants;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for config import admin OpenAPI {@code POST /nacos/v3/admin/cs/config/import}.
 *
 * <p>Scenario coverage:
 * <ul>
 *     <li>Expected capability: a valid metadata zip imports and publishes a config that can be queried with content,
 *     type, and description.</li>
 *     <li>Boundary/validation: omitted namespace uses public, {@code ABORT} policy is accepted, missing file returns
 *     {@code DATA_EMPTY}. Missing or invalid metadata returns {@code METADATA_ILLEGAL} with an object data field.</li>
 *     <li>Exception/error handling: business failures are returned in the v3 {@code Result} envelope instead of HTTP
 *     500.</li>
 * </ul>
 *
 * @author xiweng.yy
 */
public class ConfigImportAdminApiOpenApiITCase extends ConfigAdminApiBaseITCase {
    
    @Test
    public void testImportConfigZipPublishesConfig() throws Exception {
        String dataId = randomDataId("import");
        String groupName = randomGroupName("import");
        String content = "import-content";
        String description = "import desc";
        addCleanup(() -> deleteConfigQuietly(dataId, groupName, ""));
        
        HttpResponse response = postMultipartRaw(ADMIN_CONFIG_IMPORT_PATH,
                Query.newInstance().addParam("policy", "ABORT"), "file", "nacos-import.zip",
                "application/zip", buildImportZip(dataId, groupName, content, description));
        assertEquals(200, response.code(), response.body());
        JsonNode root = JacksonUtils.toObj(response.body());
        assertSuccess(root);
        assertEquals(1, root.get("data").get("succCount").asInt(), root.toString());
        
        JsonNode imported = queryConfig(dataId, groupName, "").get("data");
        assertConfigDetail(imported, dataId, groupName, DEFAULT_NAMESPACE, content, ConfigType.TEXT.getType());
        assertEquals(description, imported.get("desc").asText(), imported.toString());
    }
    
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"null", "~"})
    public void testOverwriteFromArchiveWithoutTagsKeepsExistingTags(String tagsYamlValue) throws Exception {
        String dataId = randomDataId("import-legacy");
        String groupName = randomGroupName("import-legacy");
        String tags = "existing";
        publishConfig(dataId, groupName, "", "old content", ConfigType.TEXT.getType(), "", tags);
        addCleanup(() -> deleteConfigQuietly(dataId, groupName, ""));

        HttpResponse response = postMultipartRaw(ADMIN_CONFIG_IMPORT_PATH,
                Query.newInstance().addParam("policy", "OVERWRITE"), "file", "legacy-import.zip",
                "application/zip", buildImportZip(dataId, groupName, "new content", "import desc",
                        tagsYamlValue));

        assertEquals(200, response.code(), response.body());
        JsonNode result = JacksonUtils.toObj(response.body());
        assertSuccess(result);
        assertEquals(1, result.get("data").get("succCount").asInt());
        JsonNode restored = queryConfig(dataId, groupName, "").get("data");
        assertEquals("new content", restored.get("content").asText());
        assertEquals(tags, restored.path("configTags").asText(""), restored.toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"one,two,three,four,five,six", "blue,blue,blue,blue,blue,blue",
            "abcdefghijabcdefghijabcdefghijabcdefghijabcdefghijabcdefghijabcde"})
    public void testImportInvalidTagsRejectsEntireArchive(String invalidTags) throws Exception {
        String existingDataId = randomDataId("import-existing");
        String newDataId = randomDataId("import-valid");
        String invalidDataId = randomDataId("import-invalid");
        String groupName = randomGroupName("import-invalid-tags");
        addCleanup(() -> deleteConfigQuietly(existingDataId, groupName, ""));
        addCleanup(() -> deleteConfigQuietly(newDataId, groupName, ""));
        addCleanup(() -> deleteConfigQuietly(invalidDataId, groupName, ""));
        publishConfig(existingDataId, groupName, "", "old content", ConfigType.TEXT.getType(), "", "old-tag");
        Map<String, String> tagsByDataId = new LinkedHashMap<>();
        tagsByDataId.put(existingDataId, "blue");
        tagsByDataId.put(newDataId, "green");
        tagsByDataId.put(invalidDataId, invalidTags);

        HttpResponse response = postMultipartRaw(ADMIN_CONFIG_IMPORT_PATH,
                Query.newInstance().addParam("policy", "OVERWRITE"), "file", "invalid-tags.zip",
                "application/zip", buildImportZip(groupName, "new content", "import desc", tagsByDataId));
        assertEquals(200, response.code(), response.body());
        JsonNode result = JacksonUtils.toObj(response.body());
        assertFailureResult(result, ErrorCode.METADATA_ILLEGAL);
        assertEquals(0, result.get("data").get("succCount").asInt());

        JsonNode existing = queryConfig(existingDataId, groupName, "").get("data");
        assertEquals("old content", existing.get("content").asText());
        assertEquals("old-tag", existing.get("configTags").asText());
        JsonNode page = getJsonOk(ADMIN_CONFIG_LIST_PATH, listQuery("", groupName, "", 1, 10)).get("data");
        assertEquals(1, page.get("totalCount").asInt(), page.toString());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void testImportDuplicateTags(boolean overwrite) throws Exception {
        String dataId = randomDataId("import-duplicate-tags");
        String groupName = randomGroupName("import-duplicate-tags");
        addCleanup(() -> deleteConfigQuietly(dataId, groupName, ""));
        if (overwrite) {
            publishConfig(dataId, groupName, "", "old content", ConfigType.TEXT.getType(), "", "old-tag");
        }

        HttpResponse response = postMultipartRaw(ADMIN_CONFIG_IMPORT_PATH,
                Query.newInstance().addParam("policy", overwrite ? "OVERWRITE" : "ABORT"), "file",
                "duplicate-tags.zip", "application/zip",
                buildImportZip(groupName, "new content", "import desc",
                        Collections.singletonMap(dataId, "green,blue,green")));
        assertEquals(200, response.code(), response.body());
        JsonNode result = JacksonUtils.toObj(response.body());
        assertSuccess(result);
        assertEquals(1, result.get("data").get("succCount").asInt());
        JsonNode imported = queryConfig(dataId, groupName, "").get("data");
        assertEquals("new content", imported.get("content").asText());
        assertEquals("green,blue", imported.get("configTags").asText(), imported.toString());
    }

    @Test
    public void testImportMissingFileReturnsDataEmpty() throws Exception {
        HttpResponse missingFile = postRaw(ADMIN_CONFIG_IMPORT_PATH, Query.newInstance().addParam("policy", "ABORT"));
        assertEquals(200, missingFile.code(), missingFile.body());
        assertFailureResult(JacksonUtils.toObj(missingFile.body()), ErrorCode.DATA_EMPTY);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"metadata: []", "metadata: [", "metadata: invalid"})
    public void testImportInvalidMetadataReturnsFailureResult(String metadata) throws Exception {
        HttpResponse response = postMultipartRaw(ADMIN_CONFIG_IMPORT_PATH,
                Query.newInstance().addParam("policy", "ABORT"), "file", "bad-import.zip",
                "application/zip",
                buildImportZipWithRawMetadata("example.properties", "DEFAULT_GROUP", "test=true", metadata));
        assertEquals(200, response.code(), response.body());
        JsonNode result = JacksonUtils.toObj(response.body());
        assertFailureResult(result, ErrorCode.METADATA_ILLEGAL);
        assertEquals(0, result.path("data").path("succCount").asInt(-1), result.toString());
    }
    
    private void assertFailureResult(JsonNode root, ErrorCode errorCode) {
        assertEquals(errorCode.getCode(), root.get("code").asInt(), root.toString());
        assertEquals(errorCode.getMsg(), root.get("message").asText(), root.toString());
        assertTrue(root.get("data").isObject(), root.toString());
    }
    
    private byte[] buildImportZip(String dataId, String groupName, String content, String description)
            throws Exception {
        return buildImportZip(groupName, content, description, Collections.singletonMap(dataId, null));
    }

    private byte[] buildImportZip(String dataId, String groupName, String content, String description,
            String tagsYamlValue) throws Exception {
        return buildImportZip(groupName, content, description, Collections.singletonMap(dataId, tagsYamlValue));
    }

    private byte[] buildImportZip(String groupName, String content, String description,
            Map<String, String> tagsByDataId) throws Exception {
        StringBuilder metadata = new StringBuilder("metadata:\n");
        ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
        try (ZipOutputStream zipOutputStream = new ZipOutputStream(outputStream)) {
            for (Map.Entry<String, String> entry : tagsByDataId.entrySet()) {
                String dataId = entry.getKey();
                metadata.append("- dataId: ").append(dataId).append("\n")
                        .append("  group: ").append(groupName).append("\n")
                        .append("  type: text\n")
                        .append("  appName: ''\n")
                        .append("  desc: ").append(description).append("\n");
                if (entry.getValue() != null) {
                    metadata.append("  configTags: ").append(entry.getValue()).append("\n");
                }
                writeEntry(zipOutputStream, groupName + Constants.CONFIG_EXPORT_ITEM_FILE_SEPARATOR + dataId, content);
            }
            writeEntry(zipOutputStream, Constants.CONFIG_EXPORT_METADATA_NEW, metadata.toString());
        }
        return outputStream.toByteArray();
    }

    private byte[] buildImportZipWithRawMetadata(String dataId, String groupName, String content, String metadata)
            throws Exception {
        ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
        try (ZipOutputStream zipOutputStream = new ZipOutputStream(outputStream)) {
            if (metadata != null) {
                writeEntry(zipOutputStream, Constants.CONFIG_EXPORT_METADATA_NEW, metadata);
            }
            writeEntry(zipOutputStream, groupName + Constants.CONFIG_EXPORT_ITEM_FILE_SEPARATOR + dataId, content);
        }
        return outputStream.toByteArray();
    }
    
    private void writeEntry(ZipOutputStream zipOutputStream, String name, String content) throws Exception {
        zipOutputStream.putNextEntry(new ZipEntry(name));
        zipOutputStream.write(content.getBytes(StandardCharsets.UTF_8));
        zipOutputStream.closeEntry();
    }
}
