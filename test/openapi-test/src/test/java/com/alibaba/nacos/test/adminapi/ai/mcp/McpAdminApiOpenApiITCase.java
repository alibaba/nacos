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

package com.alibaba.nacos.test.adminapi.ai.mcp;

import com.alibaba.nacos.api.model.v2.ErrorCode;
import com.alibaba.nacos.common.http.param.Query;
import com.alibaba.nacos.test.adminapi.ai.AiAdminApiBaseITCase;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Integration tests for MCP admin OpenAPI {@code /nacos/v3/admin/ai/mcp}.
 *
 * <p>Scenario coverage:
 * <ul>
 *     <li>Expected capability: create persists an MCP server with stdio server specification, tools, resources, and a
 *     generated ID; detail can be queried by ID and by name; update adds published and draft versions while an omitted
 *     version resolves the latest published version; list supports accurate and blur name filters; delete removes the
 *     server.</li>
 *     <li>Boundary/validation: omitted namespaceId defaults to public; detail/delete accept either mcpId or mcpName;
 *     list defaults search to accurate; invalid search, missing identity, missing serverSpecification, missing
 *     version, and invalid custom ID are rejected with HTTP 400. Standard lifecycle routes require name/version and
 *     reject nested mcpId.</li>
 *     <li>Exception/error handling: duplicate create returns conflict, absent server returns the MCP not-found result
 *     envelope, and malformed JSON is rejected as a controlled validation error instead of HTTP 500.</li>
 * </ul>
 *
 * @author xiweng.yy
 */
public class McpAdminApiOpenApiITCase extends AiAdminApiBaseITCase {

    @Test
    public void testSharedConfigOnDraft() throws Exception {
        assertMcpSharedConfigOnDraft(ADMIN_MCP_PATH);
    }

    @Test
    public void testCreateUpdateListGetAndDeleteMcpServer() throws Exception {
        String mcpName = randomAiName("mcp");
        String toolName = "tool_" + mcpName.replace('-', '_');
        String resourceName = "resource_" + mcpName.replace('-', '_');
        JsonNode created = postFormOk(ADMIN_MCP_PATH,
                mcpServerForm(mcpName, "1.0.0", "initial MCP server", toolName, resourceName));
        String mcpId = created.get("data").asText();
        addCleanup(() -> deleteMcpServerQuietly(mcpName, mcpId));

        JsonNode detailById = getJsonOk(ADMIN_MCP_PATH, mcpIdentityQuery(null, mcpId, null)).get("data");
        assertMcpDetail(detailById, mcpName, "1.0.0", "initial MCP server", toolName, resourceName);
        assertEquals(mcpId, detailById.get("id").asText(), detailById.toString());

        JsonNode detailByName = getJsonOk(ADMIN_MCP_PATH, mcpIdentityQuery(mcpName, null, "1.0.0"))
                .get("data");
        assertMcpDetail(detailByName, mcpName, "1.0.0", "initial MCP server", toolName, resourceName);

        Map<String, String> updateForm = mcpServerForm(mcpName, "1.1.0", "updated MCP server",
                toolName + "_v2", resourceName + "_v2");
        JsonNode updated = putFormOk(ADMIN_MCP_PATH, updateForm);
        assertEquals("ok", updated.get("data").asText(), updated.toString());

        JsonNode latest = getJsonOk(ADMIN_MCP_PATH, mcpIdentityQuery(mcpName, null, null)).get("data");
        assertMcpDetail(latest, mcpName, "1.1.0", "updated MCP server", toolName + "_v2",
                resourceName + "_v2");
        assertEquals(2, latest.get("allVersions").size(), latest.toString());

        Map<String, String> draftForm = mcpServerForm(mcpName, "1.2.0", "draft MCP server",
                toolName + "_draft", resourceName + "_draft");
        draftForm.put("latest", "false");
        JsonNode draftUpdated = putFormOk(ADMIN_MCP_PATH, draftForm);
        assertEquals("ok", draftUpdated.get("data").asText(), draftUpdated.toString());

        JsonNode latestAfterDraft = getJsonOk(ADMIN_MCP_PATH, mcpIdentityQuery(mcpName, null, null)).get("data");
        assertMcpDetail(latestAfterDraft, mcpName, "1.1.0", "updated MCP server", toolName + "_v2",
                resourceName + "_v2");
        assertEquals(3, latestAfterDraft.get("allVersions").size(), latestAfterDraft.toString());
        JsonNode draft = getJsonOk(ADMIN_MCP_PATH, mcpIdentityQuery(mcpName, null, "1.2.0")).get("data");
        assertMcpDetail(draft, mcpName, "1.2.0", "draft MCP server", toolName + "_draft",
                resourceName + "_draft");

        JsonNode accurateList = getJsonOk(ADMIN_MCP_LIST_PATH, Query.newInstance()
                .addParam("namespaceId", DEFAULT_NAMESPACE).addParam("mcpName", mcpName)
                .addParam("pageNo", "1").addParam("pageSize", "10")).get("data");
        assertPageContains(accurateList, "name", mcpName);

        JsonNode blurList = getJsonOk(ADMIN_MCP_LIST_PATH, Query.newInstance()
                .addParam("namespaceId", DEFAULT_NAMESPACE).addParam("mcpName", mcpName.substring(0, 8))
                .addParam("search", "blur").addParam("pageNo", "1").addParam("pageSize", "10")).get("data");
        assertPageContains(blurList, "name", mcpName);

        deleteJsonOk(ADMIN_MCP_PATH, mcpIdentityQuery(null, mcpId, null));
        assertMcpServerAbsentEventually(ADMIN_MCP_PATH, mcpId);
    }

    @Test
    public void testCreateMcpServerValidationAndConflictErrors() throws Exception {
        String mcpName = randomAiName("mcp-validation");
        assertError(postRaw(ADMIN_MCP_PATH, Query.newInstance().addParam("mcpName", mcpName)), 400,
                ErrorCode.PARAMETER_MISSING, "serverSpecification");

        assertError(postRaw(ADMIN_MCP_PATH, Query.newInstance().addParam("mcpName", mcpName)
                .addParam("serverSpecification", "{")), 400, ErrorCode.PARAMETER_VALIDATE_ERROR,
                "Can't be parsed");

        Map<String, String> missingVersion = mcpServerForm(mcpName, "1.0.0", "missing version",
                "tool_missing", "resource_missing");
        missingVersion.put("serverSpecification", "{\"name\":\"" + mcpName + "\",\"protocol\":\"stdio\"}");
        assertError(postRaw(ADMIN_MCP_PATH, queryFrom(missingVersion)), 400,
                ErrorCode.PARAMETER_VALIDATE_ERROR, "Version must be specified");

        Map<String, String> invalidId = mcpServerForm(mcpName, "1.0.0", "invalid id",
                "tool_invalid_id", "resource_invalid_id");
        invalidId.put("serverSpecification", "{\"id\":\"not-a-uuid\",\"name\":\"" + mcpName
                + "\",\"protocol\":\"stdio\",\"version\":\"1.0.0\"}");
        assertError(postRaw(ADMIN_MCP_PATH, queryFrom(invalidId)), 400,
                ErrorCode.PARAMETER_VALIDATE_ERROR, "uuid pattern");

        JsonNode created = postFormOk(ADMIN_MCP_PATH,
                mcpServerForm(mcpName, "1.0.0", "conflict source", "tool_conflict", "resource_conflict"));
        String mcpId = created.get("data").asText();
        addCleanup(() -> deleteMcpServerQuietly(mcpName, mcpId));
        assertError(postRaw(ADMIN_MCP_PATH, queryFrom(mcpServerForm(mcpName, "1.0.1",
                "conflict duplicate", "tool_conflict_2", "resource_conflict_2"))), 409,
                ErrorCode.RESOURCE_CONFLICT, "has existed");
    }

    @Test
    public void testGetListAndDeleteMcpServerValidationErrors() throws Exception {
        assertError(getRaw(ADMIN_MCP_PATH, Query.newInstance().addParam("namespaceId", DEFAULT_NAMESPACE)), 400,
                ErrorCode.PARAMETER_MISSING, "mcpId");
        assertError(deleteRaw(ADMIN_MCP_PATH, Query.newInstance().addParam("namespaceId", DEFAULT_NAMESPACE)),
                400, ErrorCode.PARAMETER_MISSING, "mcpId");
        assertError(getRaw(ADMIN_MCP_LIST_PATH, Query.newInstance().addParam("search", "invalid")
                .addParam("pageNo", "1").addParam("pageSize", "10")), 400,
                ErrorCode.PARAMETER_VALIDATE_ERROR, "search");
        assertError(getRaw(ADMIN_MCP_LIST_PATH, Query.newInstance().addParam("search", "accurate")
                .addParam("pageNo", "0").addParam("pageSize", "10")), 400,
                ErrorCode.PARAMETER_VALIDATE_ERROR, "pageNo");

        JsonNode emptyPage = getJsonOk(ADMIN_MCP_LIST_PATH, Query.newInstance()
                .addParam("namespaceId", DEFAULT_NAMESPACE).addParam("mcpName", randomAiName("absent-mcp"))
                .addParam("pageNo", "1").addParam("pageSize", "10")).get("data");
        assertEmptyPageShape(emptyPage);
        assertFalse(emptyPage.get("pageItems").elements().hasNext(), emptyPage.toString());
    }

    @Test
    public void testStandardLifecycleApiIdentityAndManagedOperations() throws Exception {
        String mcpName = randomAiName("mcp-lifecycle");
        String version = "1.0.0";
        assertError(getRaw(ADMIN_MCP_PATH + "/versions", Query.newInstance()
                .addParam("namespaceId", DEFAULT_NAMESPACE).addParam("mcpId", "legacy-id")
                .addParam("pageNo", "1").addParam("pageSize", "10")), 400,
                ErrorCode.PARAMETER_MISSING, "mcpName");
        assertError(getRaw(ADMIN_MCP_PATH + "/version", Query.newInstance()
                .addParam("namespaceId", DEFAULT_NAMESPACE).addParam("mcpName", mcpName)), 400,
                ErrorCode.PARAMETER_MISSING, "version");
        Query nestedId = mcpLifecycleDraftQuery(mcpName, version).addParam(
                "serverSpecification", "{\"id\":\"legacy-id\",\"protocol\":\"stdio\"}");
        assertError(postRaw(ADMIN_MCP_PATH + "/draft", nestedId), 400,
                ErrorCode.PARAMETER_VALIDATE_ERROR, "does not accept serverSpecification.id");

        assertMcpLifecycleManagedOperations(ADMIN_MCP_PATH, mcpName, version);
    }

}
