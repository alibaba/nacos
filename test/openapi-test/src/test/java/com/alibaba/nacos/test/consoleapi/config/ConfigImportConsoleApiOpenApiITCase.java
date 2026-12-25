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

package com.alibaba.nacos.test.consoleapi.config;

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
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for console config import OpenAPI {@code POST /nacos/v3/console/cs/config/import}.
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
public class ConfigImportConsoleApiOpenApiITCase extends ConfigConsoleApiBaseITCase {

    @Test
    public void testImportConfigZipPublishesConfig() throws Exception {
        String dataId = randomDataId("import");
        String groupName = randomGroupName("import");
        String content = "console-import-content";
        String description = "console import desc";
        String metadata = buildMetadata(dataId, groupName, description);
        addCleanup(() -> deleteConfigQuietly(dataId, groupName, ""));

        HttpResponse response = postMultipartRaw(CONSOLE_CONFIG_IMPORT_PATH,
                Query.newInstance().addParam("policy", "ABORT"), "file", "nacos-import.zip",
                "application/zip", buildImportZip(dataId, groupName, content, metadata));
        assertEquals(200, response.code(), response.body());
        JsonNode root = JacksonUtils.toObj(response.body());
        assertSuccess(root);
        assertEquals(1, root.get("data").get("succCount").asInt(), root.toString());

        JsonNode imported = queryConfig(dataId, groupName, "").get("data");
        assertConfigDetail(imported, dataId, groupName, DEFAULT_NAMESPACE, content, ConfigType.TEXT.getType());
        assertEquals(description, imported.get("desc").asText(), imported.toString());
    }

    @Test
    public void testImportMissingFileReturnsDataEmpty() throws Exception {
        HttpResponse missingFile = postRaw(CONSOLE_CONFIG_IMPORT_PATH,
                Query.newInstance().addParam("policy", "ABORT"));
        assertEquals(200, missingFile.code(), missingFile.body());
        assertFailureResult(JacksonUtils.toObj(missingFile.body()), ErrorCode.DATA_EMPTY);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"metadata: []", "metadata: [", "metadata: invalid"})
    public void testImportInvalidMetadataReturnsFailureResult(String metadata) throws Exception {
        HttpResponse response = postMultipartRaw(CONSOLE_CONFIG_IMPORT_PATH,
                Query.newInstance().addParam("policy", "ABORT"), "file", "bad-import.zip",
                "application/zip", buildImportZip("example.properties", "DEFAULT_GROUP", "test=true", metadata));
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

    private String buildMetadata(String dataId, String groupName, String description) {
        return "metadata:\n"
                + "- dataId: " + dataId + "\n"
                + "  group: " + groupName + "\n"
                + "  type: text\n"
                + "  appName: ''\n"
                + "  desc: " + description + "\n";
    }

    private byte[] buildImportZip(String dataId, String groupName, String content, String metadata)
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
