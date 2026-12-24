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

package com.alibaba.nacos.test.consoleapi.ai.copilot;

import com.alibaba.nacos.api.model.v2.ErrorCode;
import com.alibaba.nacos.common.http.param.Query;
import com.alibaba.nacos.common.utils.JacksonUtils;
import com.alibaba.nacos.test.consoleapi.ai.AiConsoleApiBaseITCase;
import com.fasterxml.jackson.databind.JsonNode;
import org.apache.hc.client5.http.classic.methods.HttpPost;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.io.entity.StringEntity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfSystemProperty;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for Copilot console OpenAPI {@code /v3/console/copilot}.
 *
 * <p>Scenario coverage:
 * <ul>
 *     <li>Default: GET reports writes disabled and still masks the stored credential and exposes
 *     connection status. Valid field and selection-only patches return HTTP 403 with migration
 *     guidance, leaving both stored content and observable runtime status unchanged.</li>
 *     <li>Compatibility opt-in: GET reports writes enabled, and authorized patch-only saves retain
 *     legacy validation, credential handling, selection, persistence and activation behavior.</li>
 *     <li>Both modes: GET preserves selection diagnostics and reports corrupt storage safely;
 *     malformed request JSON and SSE validation failures remain controlled errors.</li>
 * </ul>
 *
 * <p>Run against an isolated standalone server with no stored Copilot document or concurrent
 * config writers. Read-only fixtures use the generic Config API for setup and deletion.
 * Compatibility fixtures additionally reset runtime state through the enabled save API.
 * No LLM generation is invoked. See CONSOLE_API_TEST_SCENARIOS.md for both server/test modes.
 *
 * @author xiweng.yy
 */
public class CopilotConsoleApiOpenApiITCase extends AiConsoleApiBaseITCase {

    private static final String CONFIG_PATH = "/v3/console/cs/config";

    private static final String COPILOT_CONFIG_DATA_ID = "copilot-config.json";

    private static final String COPILOT_CONFIG_GROUP = "nacos-copilot";

    private static final String SAVED_API_KEY = "openapi-it-key";

    private static final String WRITE_PROFILE = "nacos.test.copilot.console-config-write-enabled";

    private static final String WRITE_ENABLED = "(?i)true";

    private static final String SERVER_WRITE_PROPERTY =
            "nacos.copilot.console-config-write-enabled";

    private static final String INVALID_STORED_CONFIG =
            "{\"apiKey\":\"probe-secret-key\"} trailing-not-json";

    @Test
    @DisabledIfSystemProperty(named = WRITE_PROFILE, matches = WRITE_ENABLED)
    public void testCopilotConfigReadOnlyRejectsValidPatches() throws Exception {
        String stored = "{\"enabled\":false,\"apiKey\":\"" + SAVED_API_KEY + "\","
                + "\"model\":\"openapi-it-model\",\"studioProject\":\"read-only-project\","
                + "\"studioUrl\":null,\"selectedConnection\":\"Prod_Qwen\"}";
        prepareStoredConfigForRead(stored);

        JsonNode before = getJsonOk(CONSOLE_COPILOT_CONFIG_PATH, Query.EMPTY).get("data");
        assertWriteEnabled(before, false);
        assertEquals("op******ey", before.path("apiKey").asText());
        assertFalse(before.toString().contains(SAVED_API_KEY),
                "Copilot response must not expose the stored credential");
        assertEquals("openapi-it-model", before.path("model").asText());
        assertEquals("read-only-project", before.path("studioProject").asText());
        assertEquals("prodqwen", before.path("selectedConnection").asText());
        assertConnectionStatus(before);
        assertNotEquals(before.path("selectedConnection"),
                before.path("effectiveSelectedConnection"),
                "The stored fixture must not be active so an unintended refresh is observable");
        assertEquals(stored, readStoredConfigContent(), "GET must not rewrite the stored selection");

        // Automatic is a valid selection-only change that would clear the stored selection.
        for (String patch : new String[] {"{\"studioProject\":\"must-not-persist\"}",
                "{\"selectedConnection\":\"\"}"}) {
            HttpResponse response = postJsonRaw(CONSOLE_COPILOT_CONFIG_PATH, Query.EMPTY, patch);
            assertError(response, 403, ErrorCode.API_FUNCTION_DISABLED,
                    "nacos.copilot.connections.<name>.*");
            JsonNode error = JacksonUtils.toObj(response.body());
            assertTrue(error.path("data").asText().contains("nacos.copilot.selectedConnection"),
                    response.body());
            assertEquals(stored, readStoredConfigContent(),
                    "Disabled write must not change storage");
            assertEquals(before, getJsonOk(CONSOLE_COPILOT_CONFIG_PATH, Query.EMPTY).get("data"),
                    "Disabled write must not change the visible configuration or activate it");
        }
    }

    @Test
    @EnabledIfSystemProperty(named = WRITE_PROFILE, matches = WRITE_ENABLED)
    public void testCopilotConfigSaveAndGetSuccess() throws Exception {
        prepareStoredConfigForWrite("{\"enabled\":false,\"studioUrl\":null}");

        String configJson = "{\"apiKey\":\"" + SAVED_API_KEY + "\",\"model\":\"openapi-it-model\","
                + "\"studioUrl\":\"\","
                + "\"studioProject\":\"openapi-it-project\",\"enabled\":true}";
        JsonNode saved = postJsonOk(CONSOLE_COPILOT_CONFIG_PATH, Query.EMPTY, configJson);
        assertTrue(saved.get("data").asBoolean(), saved.toString());

        JsonNode data = getJsonOk(CONSOLE_COPILOT_CONFIG_PATH, Query.EMPTY).get("data");
        assertWriteEnabled(data, true);
        assertEquals("op******ey", data.get("apiKey").asText(), data.toString());
        assertEquals("openapi-it-model", data.get("model").asText(), data.toString());
        assertEquals("", data.get("studioUrl").asText(), data.toString());
        assertFalse(readStoredConfig().get("enabled").asBoolean(),
                "Non-editable enabled field must keep its stored value");
        assertFalse(data.toString().contains(SAVED_API_KEY),
                "Copilot response must not expose the stored credential");
        assertEquals("openapi-it-project", data.get("studioProject").asText(), data.toString());
        assertTrue(data.path("connections").isArray(), data.toString());
        assertFalse(data.path("connections").isEmpty(), data.toString());
        assertConnectionStatus(data);

        saveCopilotConfig("{\"selectedConnection\":\"LEGACY\"}");
        assertEquals("legacy", readStoredConfig().path("selectedConnection").asText());
        JsonNode selected = getJsonOk(CONSOLE_COPILOT_CONFIG_PATH, Query.EMPTY).get("data");
        assertEquals("legacy", selected.path("effectiveSelectedConnection").asText());
        assertEquals("STORED", selected.path("selectedConnectionSource").asText());
    }

    @Test
    @EnabledIfSystemProperty(named = WRITE_PROFILE, matches = WRITE_ENABLED)
    @EnabledIfSystemProperty(named = "nacos.test.auth.enabled", matches = "true")
    public void testCopilotConfigWriteOptInStillRequiresAuthorization() throws Exception {
        String content = "{\"enabled\":false,\"studioProject\":\"auth-it-project\"}";
        prepareStoredConfigForWrite(content);

        HttpPost request = new HttpPost(requestUrl(CONSOLE_COPILOT_CONFIG_PATH));
        request.setEntity(new StringEntity("{\"studioProject\":\"must-not-persist\"}",
                ContentType.APPLICATION_JSON));
        HttpResponse response = executeRaw(request, AuthIdentity.ANONYMOUS);
        assertEquals(403, response.code(), response.body());
        JsonNode result = JacksonUtils.toObj(response.body());
        assertEquals(ErrorCode.ACCESS_DENIED.getCode(), result.path("code").asInt(),
                response.body());
        assertEquals(content, readStoredConfigContent(),
                "Unauthorized write must not change storage");
    }

    private void assertConnectionStatus(JsonNode data) {
        assertTrue(data.path("connections").isArray(), data.toString());
        assertTrue(data.has("effectiveSelectedConnection"), data.toString());
        assertTrue(data.has("activeConnection"), data.toString());
        String selectionSource = data.path("selectedConnectionSource").asText();
        assertTrue("DEPLOYMENT".equals(selectionSource) || "STORED".equals(selectionSource)
            || "NONE".equals(selectionSource), data.toString());
        for (JsonNode connection : data.get("connections")) {
            assertTrue(connection.has("name") && connection.has("providerId")
                    && connection.has("source"), "Connection identity and source are required");
            assertTrue(connection.get("enabled").isBoolean(), data.toString());
            assertTrue(connection.get("configValid").isBoolean(), data.toString());
            assertTrue(connection.get("apiKeyConfigured").isBoolean(), data.toString());
            assertFalse(connection.has("apiKey"), "Connection metadata must not include apiKey");
            assertFalse(connection.has("options"), "Provider options are not console metadata");
            if (!connection.get("configValid").asBoolean()) {
                assertFalse(connection.path("invalidReason").asText("").isBlank(),
                        "Invalid declarations must include a diagnostic reason");
            }
            if (connection.get("apiKeyConfigured").asBoolean()) {
                String actualSource = connection.get("actualSource").asText();
                assertTrue("DEPLOYMENT".equals(actualSource) || "CONSOLE".equals(actualSource)
                        || "ENVIRONMENT".equals(actualSource), data.toString());
            }
        }
    }

    @Test
    @EnabledIfSystemProperty(named = WRITE_PROFILE, matches = WRITE_ENABLED)
    public void testCopilotConfigPatchDoesNotBackfillAbsentFields() throws Exception {
        prepareStoredConfigForWrite("{\"enabled\":false,\"studioUrl\":null}");

        saveCopilotConfig("{\"studioProject\":\"patch-only-project\","
                + "\"defaultNamespace\":\"ignored\"}");

        JsonNode stored = readStoredConfig();
        assertEquals(3, stored.size(), stored.toString());
        assertEquals("patch-only-project", stored.get("studioProject").asText(), stored.toString());
        assertTrue(stored.get("studioUrl").isNull(), stored.toString());
        assertFalse(stored.get("enabled").asBoolean(), stored.toString());
        for (String absent : new String[] {"apiKey", "model", "selectedConnection",
                "defaultNamespace"}) {
            assertFalse(stored.has(absent), "Save must not backfill " + absent);
        }
    }

    @Test
    @EnabledIfSystemProperty(named = WRITE_PROFILE, matches = WRITE_ENABLED)
    public void testCopilotConfigNullClearsSurviveUnrelatedSave() throws Exception {
        prepareStoredConfigForWrite("{\"enabled\":false,\"apiKey\":null,\"model\":null,"
                + "\"studioUrl\":null,\"studioProject\":null,\"selectedConnection\":null}");

        saveCopilotConfig("{\"studioProject\":\"unrelated-update\"}");

        JsonNode stored = readStoredConfig();
        for (String cleared : new String[] {"apiKey", "model", "studioUrl", "selectedConnection"}) {
            assertTrue(stored.has(cleared), "Clear declaration must remain present: " + cleared);
            assertTrue(stored.get(cleared).isNull(), "Clear must remain JSON null: " + cleared);
        }
        assertEquals("unrelated-update", stored.get("studioProject").asText(), stored.toString());
    }

    @Test
    @EnabledIfSystemProperty(named = WRITE_PROFILE, matches = WRITE_ENABLED)
    public void testCopilotConfigAutomaticPersistsClearDeclaration() throws Exception {
        prepareStoredConfigForWrite("{\"enabled\":false,\"studioUrl\":null,"
                + "\"selectedConnection\":\"missing-old-connection\"}");

        saveCopilotConfig("{\"selectedConnection\":\"  \"}");
        JsonNode stored = readStoredConfig();
        assertTrue(stored.has("selectedConnection"), stored.toString());
        assertTrue(stored.get("selectedConnection").isNull(), stored.toString());

        saveCopilotConfig("{\"studioProject\":\"after-automatic\"}");
        stored = readStoredConfig();
        assertTrue(stored.has("selectedConnection"), stored.toString());
        assertTrue(stored.get("selectedConnection").isNull(), stored.toString());
        JsonNode data = getJsonOk(CONSOLE_COPILOT_CONFIG_PATH, Query.EMPTY).get("data");
        assertTrue(data.path("selectedConnection").isNull(), data.toString());
    }

    @Test
    @EnabledIfSystemProperty(named = WRITE_PROFILE, matches = WRITE_ENABLED)
    public void testCopilotConfigSequentialUpdatesPreserveStoredFields() throws Exception {
        prepareStoredConfigForWrite("{\"enabled\":false,\"studioUrl\":null}");

        saveCopilotConfig("{\"apiKey\":\"" + SAVED_API_KEY + "\",\"model\":\"first-model\"}");
        saveCopilotConfig("{\"apiKey\":\"op******ey\",\"studioProject\":\"second-project\"}");
        JsonNode stored = readStoredConfig();
        assertEquals(SAVED_API_KEY, stored.get("apiKey").asText(), "Masked save must preserve key");
        assertEquals("first-model", stored.get("model").asText(),
                "Unrelated save must preserve model");
        assertEquals("second-project", stored.get("studioProject").asText(),
                "Project must be saved");

        saveCopilotConfig("{\"apiKey\":\"\"}");
        saveCopilotConfig("{\"model\":\"third-model\"}");
        stored = readStoredConfig();
        assertEquals("", stored.get("apiKey").asText(), stored.toString());
        assertTrue(stored.get("apiKeyCleared").asBoolean(), stored.toString());
        assertEquals("third-model", stored.get("model").asText(), stored.toString());
        assertEquals("second-project", stored.get("studioProject").asText(), stored.toString());
        assertTrue(stored.get("studioUrl").isNull(), stored.toString());
    }

    @Test
    @EnabledIfSystemProperty(named = WRITE_PROFILE, matches = WRITE_ENABLED)
    public void testCopilotConfigInvalidSelectionDoesNotPersist() throws Exception {
        prepareStoredConfigForWrite("{\"enabled\":false,\"studioUrl\":null}");
        JsonNode before = readStoredConfig();

        assertError(postJsonRaw(CONSOLE_COPILOT_CONFIG_PATH, Query.EMPTY,
                "{\"selectedConnection\":\"missing-it-" + System.nanoTime() + "\","
                        + "\"studioProject\":\"must-not-persist\"}"),
                400, ErrorCode.PARAMETER_VALIDATE_ERROR, "does not exist");

        assertEquals(before, readStoredConfig(),
                "Validation failure must not persist any patch field");
    }

    @Test
    @EnabledIfSystemProperty(named = WRITE_PROFILE, matches = WRITE_ENABLED)
    public void testCopilotConfigReadCanonicalizesStoredSelectionWithoutRewritingIt() throws Exception {
        prepareStoredConfigForWrite("{\"enabled\":false,\"studioUrl\":null,"
                + "\"selectedConnection\":\"Prod_Qwen\"}");

        JsonNode data = getJsonOk(CONSOLE_COPILOT_CONFIG_PATH, Query.EMPTY).get("data");
        assertEquals("prodqwen", data.get("selectedConnection").asText(), data.toString());
        assertEquals("Prod_Qwen", readStoredConfig().get("selectedConnection").asText());

        saveCopilotConfig("{\"studioProject\":\"canonical-read\"}");
        assertEquals("Prod_Qwen", readStoredConfig().get("selectedConnection").asText(),
                "An unrelated patch must not rewrite the stored selection");
    }

    @Test
    @EnabledIfSystemProperty(named = WRITE_PROFILE, matches = WRITE_ENABLED)
    public void testCopilotConfigReadPreservesInvalidStoredSelectionForDiagnostics() throws Exception {
        prepareStoredConfigForWrite("{\"enabled\":false,\"studioUrl\":null,"
                + "\"selectedConnection\":\"prod.qwen\"}");
        saveCopilotConfig("{}");

        JsonNode data = getJsonOk(CONSOLE_COPILOT_CONFIG_PATH, Query.EMPTY).get("data");
        assertEquals("prod.qwen", data.get("selectedConnection").asText(), data.toString());
        assertEquals("prod.qwen", data.get("effectiveSelectedConnection").asText(), data.toString());
        assertEquals("STORED", data.get("selectedConnectionSource").asText(), data.toString());
        assertTrue(data.get("activeConnection").isNull(), data.toString());
        assertEquals("prod.qwen", readStoredConfig().get("selectedConnection").asText());
    }

    @Test
    @EnabledIfSystemProperty(named = WRITE_PROFILE, matches = WRITE_ENABLED)
    public void testCopilotConfigMalformedConnectionIdDoesNotPersist() throws Exception {
        prepareStoredConfigForWrite("{\"enabled\":false,\"studioUrl\":null}");
        JsonNode before = readStoredConfig();

        for (String invalid : new String[] {"prod.qwen", "prod qwen", "prod/qwen", "___"}) {
            assertError(postJsonRaw(CONSOLE_COPILOT_CONFIG_PATH, Query.EMPTY,
                    "{\"selectedConnection\":\"" + invalid + "\","
                            + "\"studioProject\":\"must-not-persist\"}"),
                    400, ErrorCode.PARAMETER_VALIDATE_ERROR, "Invalid Copilot connection ID");
            assertEquals(before, readStoredConfig(), "Invalid ID must not persist any field");
        }
    }

    @Test
    public void testCopilotConfigReadPreservesRawInvalidSelection() throws Exception {
        String content = "{\"enabled\":false,\"studioUrl\":null,"
                + "\"selectedConnection\":\"prod.qwen\"}";
        prepareStoredConfigForRead(content);

        JsonNode data = getJsonOk(CONSOLE_COPILOT_CONFIG_PATH, Query.EMPTY).get("data");
        assertEquals("prod.qwen", data.path("selectedConnection").asText(), data.toString());
        assertEquals(content, readStoredConfigContent(),
                "GET must not rewrite the stored selection");
    }

    @Test
    public void testCopilotConfigInvalidStoredDocumentRejectsRead() throws Exception {
        prepareStoredConfigForRead(INVALID_STORED_CONFIG);

        HttpResponse read = getRaw(CONSOLE_COPILOT_CONFIG_PATH, Query.EMPTY);
        assertError(read, 503, ErrorCode.SERVER_ERROR, "Unable to read stored Copilot configuration");
        assertFalse(read.body().contains("probe-secret-key"), read.body());
        assertEquals(INVALID_STORED_CONFIG, readStoredConfigContent());
    }

    @Test
    @EnabledIfSystemProperty(named = WRITE_PROFILE, matches = WRITE_ENABLED)
    public void testCopilotConfigInvalidStoredDocumentRejectsSave() throws Exception {
        prepareStoredConfigForWrite(INVALID_STORED_CONFIG);

        HttpResponse save = postJsonRaw(CONSOLE_COPILOT_CONFIG_PATH, Query.EMPTY,
                "{\"studioProject\":\"must-not-persist\"}");
        assertError(save, 503, ErrorCode.SERVER_ERROR, "Unable to read stored Copilot configuration");
        assertFalse(save.body().contains("probe-secret-key"), save.body());
        assertEquals(INVALID_STORED_CONFIG, readStoredConfigContent());
    }

    @Test
    public void testCopilotConfigMalformedJsonReturnsBadRequest() throws Exception {
        assertError(postJsonRaw(CONSOLE_COPILOT_CONFIG_PATH, Query.EMPTY, "{"), 400,
                ErrorCode.PARAMETER_MISSING, "JSON parse error");
    }

    @Test
    public void testCopilotSseValidationErrorEvents() throws Exception {
        assertSseErrorEvent(postRaw(CONSOLE_COPILOT_PATH + "/skill/optimize", Query.EMPTY),
                "\"done\":true");
        assertSseErrorEvent(postJsonRaw(CONSOLE_COPILOT_PATH + "/skill/optimize", Query.EMPTY,
                "{}"), "Skill is required");
        assertSseErrorEvent(postRaw(CONSOLE_COPILOT_PATH + "/skill/generate", Query.EMPTY),
                "\"done\":true");
        assertSseErrorEvent(postJsonRaw(CONSOLE_COPILOT_PATH + "/skill/generate", Query.EMPTY,
                "{}"), "Background information is required");
        assertSseErrorEvent(postRaw(CONSOLE_COPILOT_PATH + "/prompt/optimize", Query.EMPTY),
                "\"done\":true");
        assertSseErrorEvent(postJsonRaw(CONSOLE_COPILOT_PATH + "/prompt/optimize", Query.EMPTY,
                "{}"), "Prompt is required");
        assertSseErrorEvent(postRaw(CONSOLE_COPILOT_PATH + "/prompt/debug", Query.EMPTY),
                "\"done\":true");
        assertSseErrorEvent(postJsonRaw(CONSOLE_COPILOT_PATH + "/prompt/debug", Query.EMPTY,
                "{\"prompt\":\"debug prompt\"}"), "\"done\":true");
    }

    private void assertWriteEnabled(JsonNode data, boolean expected) {
        JsonNode writeEnabled = data.path("writeEnabled");
        assertTrue(writeEnabled.isBoolean(), "GET must return a JSON boolean for writeEnabled");
        assertEquals(expected, writeEnabled.asBoolean(),
                "Start the external server with " + SERVER_WRITE_PROPERTY + "=" + expected
                        + " to match the selected IT mode");
    }

    private void prepareStoredConfigForRead(String content) throws Exception {
        assertNoStoredConfig();
        addCleanup(() -> deleteJsonOk(CONFIG_PATH, configQuery().addParam("tag", "")));
        publishStoredConfig(content);
    }

    private void prepareStoredConfigForWrite(String content) throws Exception {
        assertWriteEnabled(getJsonOk(CONSOLE_COPILOT_CONFIG_PATH, Query.EMPTY).get("data"), true);
        assertNoStoredConfig();
        addCleanup(() -> {
            publishStoredConfig("{}");
            saveCopilotConfig("{}");
            deleteJsonOk(CONFIG_PATH, configQuery().addParam("tag", ""));
        });
        publishStoredConfig(content);
    }

    private void assertNoStoredConfig() throws Exception {
        assertTrue(readStoredConfigContent() == null,
                "Run Copilot tests on an isolated server without a stored Copilot document");
    }

    private Query configQuery() {
        return Query.newInstance().addParam("dataId", COPILOT_CONFIG_DATA_ID)
                .addParam("groupName", COPILOT_CONFIG_GROUP)
                .addParam("namespaceId", DEFAULT_NAMESPACE);
    }

    private void publishStoredConfig(String content) throws Exception {
        JsonNode result = postFormOk(CONFIG_PATH, Map.of("dataId", COPILOT_CONFIG_DATA_ID,
                "groupName", COPILOT_CONFIG_GROUP, "namespaceId", DEFAULT_NAMESPACE,
                "content", content, "type", "json", "tag", ""));
        assertTrue(result.get("data").asBoolean(), "Config fixture must be persisted");
    }

    private String readStoredConfigContent() throws Exception {
        JsonNode data = getJsonOk(CONFIG_PATH, configQuery()).path("data");
        return data.isNull() || data.isMissingNode() ? null : data.path("content").asText();
    }

    private JsonNode readStoredConfig() throws Exception {
        return JacksonUtils.toObj(readStoredConfigContent(), JsonNode.class);
    }

    private void saveCopilotConfig(String patch) throws Exception {
        JsonNode result = postJsonOk(CONSOLE_COPILOT_CONFIG_PATH, Query.EMPTY, patch);
        assertTrue(result.get("data").asBoolean(), "Copilot patch must be persisted and activated");
    }

    private void assertSseErrorEvent(HttpResponse response, String expectedFragment) {
        assertEquals(200, response.code(), response.body());
        assertTrue(response.body().contains("event:error"), response.body());
        assertTrue(response.body().contains(expectedFragment), response.body());
    }
}
