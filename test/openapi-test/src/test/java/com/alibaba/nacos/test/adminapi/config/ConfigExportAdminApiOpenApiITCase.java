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

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for config export admin OpenAPI {@code GET /nacos/v3/admin/cs/config/export}.
 *
 * <p>Scenario coverage:
 * <ul>
 *     <li>Expected capability: export by config id returns a downloadable zip containing the config content entry and
 *     the metadata yaml entry.</li>
 *     <li>Boundary/validation: exported config ids are serialized as query parameters, omitted namespace uses public,
 *     ids outside the requested namespace are skipped, and invalid namespace values are rejected when ids are
 *     present.</li>
 *     <li>Exception/error handling: namespace validation returns HTTP 400 with a v3 {@code Result} body instead of
 *     HTTP 500. Export without {@code ids} is not asserted because the current endpoint dereferences a null id list
 *     before validation.</li>
 * </ul>
 *
 * @author xiweng.yy
 */
public class ConfigExportAdminApiOpenApiITCase extends ConfigAdminApiBaseITCase {

    @Test
    public void testExportConfigByIdReturnsZipWithContentAndMetadata() throws Exception {
        String dataId = randomDataId("export");
        String groupName = randomGroupName("export");
        String content = "export-content";
        publishConfig(dataId, groupName, "", content, ConfigType.TEXT.getType(), "export desc", "");
        addCleanup(() -> deleteConfigQuietly(dataId, groupName, ""));
        JsonNode config = queryConfig(dataId, groupName, "").get("data");

        ByteResponse response = getRawBytes(ADMIN_CONFIG_EXPORT_PATH,
                Query.newInstance().addParam("ids", config.get("id").asText()));
        assertEquals(200, response.code(), response.contentDisposition());
        assertTrue(response.contentDisposition().startsWith("attachment;filename=nacos_config_export_"),
                response.contentDisposition());

        Map<String, String> entries = unzip(response.body());
        String configEntry = groupName + Constants.CONFIG_EXPORT_ITEM_FILE_SEPARATOR + dataId;
        assertEquals(content, entries.get(configEntry), entries.toString());
        String metadata = entries.get(Constants.CONFIG_EXPORT_METADATA_NEW);
        assertTrue(metadata.contains("dataId: " + dataId), metadata);
        assertTrue(metadata.contains("group: " + groupName), metadata);
        assertTrue(metadata.contains("type: text"), metadata);
        assertTrue(metadata.contains("configTags: ''"), metadata);
    }

    @Test
    public void testExportAndImportRetainTagsPerConfig() throws Exception {
        String namespaceId = randomNamespaceId("import-tags");
        String group = randomGroupName("archive-tags");
        String taggedDataId = randomDataId("archive-tagged");
        String untaggedDataId = randomDataId("archive-untagged");
        String tags = "blue";
        createNamespace(namespaceId);
        addCleanup(() -> deleteNamespaceQuietly(namespaceId));
        publishConfig(taggedDataId, group, "", "tagged content", ConfigType.TEXT.getType(), "", tags);
        addCleanup(() -> deleteConfigQuietly(taggedDataId, group, ""));
        publishConfig(untaggedDataId, group, "", "untagged content");
        addCleanup(() -> deleteConfigQuietly(untaggedDataId, group, ""));
        addCleanup(() -> deleteConfigQuietly(taggedDataId, group, namespaceId));
        addCleanup(() -> deleteConfigQuietly(untaggedDataId, group, namespaceId));
        String taggedId = queryConfig(taggedDataId, group, "").get("data").get("id").asText();
        String untaggedId = queryConfig(untaggedDataId, group, "").get("data").get("id").asText();

        ByteResponse archive = getRawBytes(ADMIN_CONFIG_EXPORT_PATH,
                Query.newInstance().addParam("ids", taggedId + "," + untaggedId));
        assertEquals(200, archive.code());
        HttpResponse imported = postMultipartRaw(ADMIN_CONFIG_IMPORT_PATH,
                Query.newInstance().addParam("namespaceId", namespaceId).addParam("policy", "ABORT"),
                "file", "tagged-configs.zip", "application/zip", archive.body());
        assertEquals(200, imported.code(), imported.body());
        JsonNode result = JacksonUtils.toObj(imported.body());
        assertSuccess(result);
        assertEquals(2, result.get("data").get("succCount").asInt());

        JsonNode tagged = queryConfig(taggedDataId, group, namespaceId).get("data");
        JsonNode untagged = queryConfig(untaggedDataId, group, namespaceId).get("data");
        assertEquals(tags, tagged.path("configTags").asText(""), tagged.toString());
        assertEquals("", untagged.path("configTags").asText(""), untagged.toString());

        publishConfig(taggedDataId, group, namespaceId, "old tagged content",
                ConfigType.TEXT.getType(), "", "existing");
        publishConfig(untaggedDataId, group, namespaceId, "old untagged content",
                ConfigType.TEXT.getType(), "", "existing");
        HttpResponse overwritten = postMultipartRaw(ADMIN_CONFIG_IMPORT_PATH,
                Query.newInstance().addParam("namespaceId", namespaceId).addParam("policy", "OVERWRITE"),
                "file", "tagged-configs.zip", "application/zip", archive.body());
        assertEquals(200, overwritten.code(), overwritten.body());
        JsonNode overwriteResult = JacksonUtils.toObj(overwritten.body());
        assertSuccess(overwriteResult);
        assertEquals(2, overwriteResult.get("data").get("succCount").asInt());
        tagged = queryConfig(taggedDataId, group, namespaceId).get("data");
        untagged = queryConfig(untaggedDataId, group, namespaceId).get("data");
        assertEquals("tagged content", tagged.path("content").asText(), tagged.toString());
        assertEquals(tags, tagged.path("configTags").asText(""), tagged.toString());
        assertEquals("untagged content", untagged.path("content").asText(""), untagged.toString());
        assertEquals("", untagged.path("configTags").asText(""), untagged.toString());

        JsonNode matches = getJsonOk(ADMIN_CONFIG_LIST_PATH, listQuery("", group, namespaceId, 1, 10)
                .addParam("configTags", "blue")).get("data");
        assertEquals(1, matches.get("totalCount").asInt(), matches.toString());
        assertEquals(taggedDataId, matches.get("pageItems").get(0).get("dataId").asText());
    }

    @Test
    public void testExportInvalidNamespaceReturnsBadRequest() throws Exception {
        assertError(getRaw(ADMIN_CONFIG_EXPORT_PATH, Query.newInstance().addParam("ids", "1")
                .addParam("namespaceId", "invalid namespace")), 400,
                ErrorCode.PARAMETER_VALIDATE_ERROR, "namespaceId");
    }

    @Test
    public void testExportByIdSkipsConfigsOutsideNamespace() throws Exception {
        String namespaceId = randomNamespaceId("export-isolation");
        createNamespace(namespaceId);
        addCleanup(() -> deleteNamespaceQuietly(namespaceId));
        String dataId = randomDataId("export-isolation");
        String groupName = randomGroupName("export-isolation");
        String content = "export-isolation-content";
        publishConfig(dataId, groupName, namespaceId, content, ConfigType.TEXT.getType(), "export desc", "");
        addCleanup(() -> deleteConfigQuietly(dataId, groupName, namespaceId));
        JsonNode config = queryConfig(dataId, groupName, namespaceId).get("data");

        ByteResponse response = getRawBytes(ADMIN_CONFIG_EXPORT_PATH, Query.newInstance()
                .addParam("namespaceId", DEFAULT_NAMESPACE).addParam("ids", config.get("id").asText()));

        assertEquals(200, response.code(), response.contentDisposition());
        Map<String, String> entries = unzip(response.body());
        String configEntry = groupName + Constants.CONFIG_EXPORT_ITEM_FILE_SEPARATOR + dataId;
        assertFalse(entries.containsKey(configEntry), entries.toString());
        assertFalse(entries.values().stream().anyMatch(content::equals), entries.toString());
    }

    private Map<String, String> unzip(byte[] body) throws Exception {
        Map<String, String> result = new HashMap<>();
        try (ZipInputStream zipInputStream = new ZipInputStream(new ByteArrayInputStream(body))) {
            ZipEntry entry;
            while (null != (entry = zipInputStream.getNextEntry())) {
                result.put(entry.getName(), new String(zipInputStream.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return result;
    }
}
