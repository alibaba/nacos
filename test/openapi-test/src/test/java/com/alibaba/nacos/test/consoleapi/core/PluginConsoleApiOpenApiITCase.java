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

package com.alibaba.nacos.test.consoleapi.core;

import com.alibaba.nacos.api.model.v2.ErrorCode;
import com.alibaba.nacos.common.http.param.Query;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfSystemProperty;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for console plugin OpenAPIs under {@code /nacos/v3/console/plugin}.
 *
 * <p>Scenario coverage:
 * <ul>
 *     <li>Expected capability: list exposes discovered plugin inventory, pluginType filtering narrows results, detail
 *     returns identity, type capability, and mutable-state fields, and availability returns the cluster-node
 *     availability map with true values and counts matching the enabled plugin list entry.</li>
 *     <li>Boundary/validation: unknown pluginType list filter returns an empty list; detail/status/config/availability
 *     require plugin identity parameters; an empty config map clears the selected source, while non-configurable
 *     plugins reject config mutation.</li>
 *     <li>Exception/error handling: critical disable and exclusive runtime-switch attempts are rejected without
 *     mutation; missing plugin detail/availability and validation errors are verified as controlled v3 envelopes.</li>
 * </ul>
 * <p>The standalone server covers local availability only. Cross-node payload registration and serialization
 * are covered by core regression tests; multi-node fan-out requires a cluster environment.</p>
 *
 * <p>The scenarios that need the LDAP or the OIDC auth plugin are disabled when
 * {@code nacos.test.plugin.ldap-auth.enabled} or {@code nacos.test.plugin.oidc-auth.enabled} is {@code false}, for
 * a server that does not carry the plugin, such as the Native Image distribution. The exclusive runtime-switch
 * scenario needs an auth plugin that is not enabled, which only these two plugins provide.</p>
 *
 * @author xiweng.yy
 */
public class PluginConsoleApiOpenApiITCase extends CoreConsoleApiBaseITCase {

    @Test
    public void testListFilterDetailAndAvailability() throws Exception {
        JsonNode plugins = getJsonOk(CONSOLE_PLUGIN_LIST_PATH, Query.newInstance()).get("data");
        assertTrue(plugins.size() > 0, plugins.toString());

        JsonNode plugin = findByEnabled(plugins, true);
        assertNotNull(plugin, plugins.toString());
        String pluginType = plugin.get("pluginType").asText();
        String pluginName = plugin.get("pluginName").asText();
        assertTrue(plugin.get("pluginId").asText().contains(":"), plugin.toString());
        assertTrue(pluginType.length() > 0, plugin.toString());
        assertTrue(pluginName.length() > 0, plugin.toString());
        assertTrue(plugin.has("typeCritical"), plugin.toString());
        assertTrue(plugin.get("executionMode").asText().length() > 0, plugin.toString());
        assertTrue(plugin.has("exclusive"), plugin.toString());

        JsonNode filtered = getJsonOk(CONSOLE_PLUGIN_LIST_PATH,
                Query.newInstance().addParam("pluginType", pluginType)).get("data");
        assertTrue(filtered.size() > 0, filtered.toString());
        for (JsonNode each : filtered) {
            assertEquals(pluginType, each.get("pluginType").asText(), each.toString());
        }

        JsonNode detail = getJsonOk(CONSOLE_PLUGIN_PATH,
                Query.newInstance().addParam("pluginType", pluginType).addParam("pluginName", pluginName))
                .get("data");
        assertEquals(plugin.get("pluginId").asText(), detail.get("pluginId").asText(), detail.toString());
        assertEquals(pluginType, detail.get("pluginType").asText(), detail.toString());
        assertEquals(pluginName, detail.get("pluginName").asText(), detail.toString());
        assertTrue(detail.has("enabled"), detail.toString());
        assertTrue(detail.has("configurable"), detail.toString());
        assertEquals(plugin.get("typeCritical"), detail.get("typeCritical"), detail.toString());
        assertEquals(plugin.get("executionMode"), detail.get("executionMode"), detail.toString());
        assertEquals(plugin.get("exclusive"), detail.get("exclusive"), detail.toString());
        assertTrue(detail.get("configValueMetas").isObject(), detail.toString());

        JsonNode availability = getJsonOk(CONSOLE_PLUGIN_AVAILABILITY_PATH,
                Query.newInstance().addParam("pluginType", pluginType).addParam("pluginName", pluginName))
                .get("data");
        assertTrue(availability.isObject(), availability.toString());
        assertTrue(availability.size() > 0, availability.toString());
        assertEquals(plugin.get("totalNodeCount").asInt(), availability.size(), availability.toString());
        assertEquals(plugin.get("availableNodeCount").asInt(), availability.size(), plugin.toString());
        for (JsonNode available : availability) {
            assertTrue(available.isBoolean(), availability.toString());
            assertTrue(available.asBoolean(), availability.toString());
        }

        JsonNode unknownType = getJsonOk(CONSOLE_PLUGIN_LIST_PATH,
                Query.newInstance().addParam("pluginType", "not-a-plugin-type")).get("data");
        assertEquals(0, unknownType.size(), unknownType.toString());
    }

    @Test
    public void testNacosAuthPluginConfigMetadata() throws Exception {
        JsonNode detail = getJsonOk(CONSOLE_PLUGIN_PATH,
                Query.newInstance().addParam("pluginType", "auth").addParam("pluginName", "nacos"))
                .get("data");
        assertTrue(detail.get("configurable").asBoolean(), detail.toString());

        JsonNode definitions = detail.get("configDefinitions");
        assertEquals(6, definitions.size(), definitions.toString());
        assertDefinition(definitions, "token.secret.key",
                "nacos.core.auth.plugin.nacos.token.secret.key", "STRING", "RESTART", true);
        assertDefinition(definitions, "token.expire.seconds",
                "nacos.core.auth.plugin.nacos.token.expire.seconds", "NUMBER", "RUNTIME", false);
        assertDefinition(definitions, "token.cache.enable",
                "nacos.core.auth.plugin.nacos.token.cache.enable", "BOOLEAN", "RUNTIME", false);
        assertDefinition(definitions, "caching.enabled", "nacos.core.auth.caching.enabled",
                "BOOLEAN", "RUNTIME", false);
        assertDefinition(definitions, "anonymous.ai.enabled",
                "nacos.core.auth.nacos.anonymous.ai.enabled", "BOOLEAN", "RUNTIME", false);

        JsonNode fingerprint = assertDefinition(definitions, "token.fingerprint.required",
                null, "BOOLEAN", "RUNTIME", false);
        assertEquals("false", fingerprint.get("defaultValue").asText(), fingerprint.toString());

        JsonNode config = detail.get("config");
        assertTrue(config.get("token.secret.key").asText().contains("******"), config.toString());
        assertEquals("18000", config.get("token.expire.seconds").asText(), config.toString());
        assertEquals("false", config.get("token.cache.enable").asText(), config.toString());
        assertEquals("false", config.get("token.fingerprint.required").asText(), config.toString());
        assertEquals("true", config.get("caching.enabled").asText(), config.toString());
        assertEquals(Boolean.toString(EXPECTED_ANONYMOUS_AI_ENABLED),
                config.get("anonymous.ai.enabled").asText(), config.toString());

        JsonNode metas = detail.get("configValueMetas");
        assertEquals("STATIC", metas.get("token.secret.key").get("source").asText(), metas.toString());
        assertEquals(EXPECTED_ANONYMOUS_AI_CONFIG_SOURCE,
                metas.get("anonymous.ai.enabled").get("source").asText(), metas.toString());
    }

    @Test
    @DisabledIfSystemProperty(named = LDAP_AUTH_PLUGIN_PROPERTY, matches = "false")
    public void testLdapAuthPluginConfigMetadata() throws Exception {
        JsonNode detail = getJsonOk(CONSOLE_PLUGIN_PATH,
                Query.newInstance().addParam("pluginType", "auth").addParam("pluginName", "ldap"))
                .get("data");
        assertTrue(detail.get("configurable").asBoolean(), detail.toString());

        JsonNode definitions = detail.get("configDefinitions");
        assertEquals(8, definitions.size(), definitions.toString());
        assertDefinition(definitions, "url", "nacos.core.auth.ldap.url", "STRING", "RESTART",
                false);
        assertDefinition(definitions, "base-dn", "nacos.core.auth.ldap.basedc", "STRING",
                "RESTART", false);
        assertDefinition(definitions, "timeout", "nacos.core.auth.ldap.timeout", "NUMBER",
                "RESTART", false);
        assertDefinition(definitions, "user-dn", "nacos.core.auth.ldap.userDn", "STRING",
                "RESTART", false);
        assertDefinition(definitions, "password", "nacos.core.auth.ldap.password", "STRING",
                "RESTART", true);
        assertDefinition(definitions, "filter-prefix", "nacos.core.auth.ldap.filter.prefix",
                "STRING", "RESTART", false);
        assertDefinition(definitions, "case-sensitive", "nacos.core.auth.ldap.case.sensitive",
                "BOOLEAN", "RESTART", false);
        assertDefinition(definitions, "ignore-partial-result-exception",
                "nacos.core.auth.ldap.ignore.partial.result.exception", "BOOLEAN", "RESTART", false);

        JsonNode config = detail.get("config");
        assertEquals("ldap://localhost:389", config.get("url").asText(), config.toString());
        assertEquals("3000", config.get("timeout").asText(), config.toString());
        assertTrue(config.get("password").asText().contains("******"), config.toString());

        JsonNode metas = detail.get("configValueMetas");
        assertEquals("DEFAULT", metas.get("url").get("source").asText(), metas.toString());
        assertEquals("DEFAULT", metas.get("password").get("source").asText(), metas.toString());
    }

    @Test
    @DisabledIfSystemProperty(named = OIDC_AUTH_PLUGIN_PROPERTY, matches = "false")
    public void testOidcAuthPluginConfigMetadata() throws Exception {
        JsonNode detail = getJsonOk(CONSOLE_PLUGIN_PATH,
                Query.newInstance().addParam("pluginType", "auth").addParam("pluginName", "oidc"))
                .get("data");
        assertTrue(detail.get("configurable").asBoolean(), detail.toString());

        JsonNode definitions = detail.get("configDefinitions");
        assertEquals(14, definitions.size(), definitions.toString());
        assertDefinition(definitions, "issuer-uri", "nacos.core.auth.plugin.oidc.issuer-uri",
                "STRING", "RESTART", false);
        assertDefinition(definitions, "client-id", "nacos.core.auth.plugin.oidc.client-id",
                "STRING", "RESTART", false);
        assertDefinition(definitions, "client-secret", "nacos.core.auth.plugin.oidc.client-secret",
                "STRING", "RESTART", true);
        assertDefinition(definitions, "scope", "nacos.core.auth.plugin.oidc.scope",
                "STRING", "RESTART", false);
        assertDefinition(definitions, "token-validation-method",
                "nacos.core.auth.plugin.oidc.token-validation-method", "STRING", "RESTART", false);
        assertDefinition(definitions, "jwks-cache-ttl-seconds",
                "nacos.core.auth.plugin.oidc.jwks-cache-ttl-seconds", "NUMBER", "RESTART", false);
        assertDefinition(definitions, "username-claim", "nacos.core.auth.plugin.oidc.username-claim",
                "STRING", "RESTART", false);
        assertDefinition(definitions, "roles-claim", "nacos.core.auth.plugin.oidc.roles-claim",
                "STRING", "RESTART", false);
        assertDefinition(definitions, "admin-role", "nacos.core.auth.plugin.oidc.admin-role",
                "STRING", "RESTART", false);
        assertDefinition(definitions, "auto-create-user",
                "nacos.core.auth.plugin.oidc.auto-create-user", "BOOLEAN", "RESTART", false);
        assertDefinition(definitions, "authorization-endpoint",
                "nacos.core.auth.plugin.oidc.authorization-endpoint", "STRING", "RESTART", false);
        assertDefinition(definitions, "authorization-timeout-ms",
                "nacos.core.auth.plugin.oidc.authorization-timeout-ms", "NUMBER", "RESTART", false);
        assertDefinition(definitions, "strict-nonce-validation",
                "nacos.core.auth.plugin.oidc.strict-nonce-validation", "BOOLEAN", "RESTART", false);
        assertDefinition(definitions, "strict-audience-validation",
                "nacos.core.auth.plugin.oidc.strict-audience-validation", "BOOLEAN", "RESTART", false);

        JsonNode config = detail.get("config");
        assertEquals(14, config.size(), config.toString());
        assertEquals("", config.get("issuer-uri").asText(), config.toString());
        assertEquals("", config.get("client-secret").asText(), config.toString());
        assertEquals("openid profile email", config.get("scope").asText(), config.toString());
        assertEquals("jwt", config.get("token-validation-method").asText(), config.toString());
        assertEquals("3600", config.get("jwks-cache-ttl-seconds").asText(), config.toString());
        assertEquals("5000", config.get("authorization-timeout-ms").asText(), config.toString());
        assertEquals("true", config.get("strict-audience-validation").asText(), config.toString());

        JsonNode metas = detail.get("configValueMetas");
        assertEquals(14, metas.size(), metas.toString());
        for (JsonNode meta : metas) {
            assertEquals("DEFAULT", meta.get("source").asText(), meta.toString());
        }

        assertError(putRaw(CONSOLE_PLUGIN_PATH + "/config",
                Query.newInstance().addParam("pluginType", "auth").addParam("pluginName", "oidc")
                        .addParam("config%5Bclient-id%5D", "updated")),
                400, ErrorCode.PARAMETER_VALIDATE_ERROR, "requires restart");
    }

    @Test
    public void testLocalOnlyConfigCanBeClearedWithEmptyMap() throws Exception {
        Query pluginQuery = Query.newInstance().addParam("pluginType", "auth")
                .addParam("pluginName", "nacos");
        JsonNode before = getJsonOk(CONSOLE_PLUGIN_PATH, pluginQuery).get("data");
        JsonNode beforeMetas = before.get("configValueMetas");
        for (JsonNode meta : beforeMetas) {
            assertNotEquals("LOCAL_ONLY", meta.get("source").asText(), beforeMetas.toString());
        }
        String originalValue = before.get("config").get("anonymous.ai.enabled").asText();
        String localOnlyValue = Boolean.toString(!Boolean.parseBoolean(originalValue));
        Query clearQuery = Query.newInstance().addParam("pluginType", "auth")
                .addParam("pluginName", "nacos").addParam("localOnly", "true");
        try {
            putFormOk(CONSOLE_PLUGIN_PATH + "/config",
                    Query.newInstance().addParam("pluginType", "auth")
                            .addParam("pluginName", "nacos").addParam("localOnly", "true")
                            .addParam("config%5Banonymous.ai.enabled%5D", localOnlyValue));

            JsonNode localOnlyDetail = getJsonOk(CONSOLE_PLUGIN_PATH, pluginQuery).get("data");
            assertEquals(localOnlyValue,
                    localOnlyDetail.get("config").get("anonymous.ai.enabled").asText(),
                    localOnlyDetail.toString());
            assertEquals("LOCAL_ONLY", localOnlyDetail.get("configValueMetas")
                    .get("anonymous.ai.enabled").get("source").asText(), localOnlyDetail.toString());

            putFormOk(CONSOLE_PLUGIN_PATH + "/config", clearQuery);
            JsonNode clearedDetail = getJsonOk(CONSOLE_PLUGIN_PATH, pluginQuery).get("data");
            assertEquals(originalValue,
                    clearedDetail.get("config").get("anonymous.ai.enabled").asText(),
                    clearedDetail.toString());
            assertNotEquals("LOCAL_ONLY", clearedDetail.get("configValueMetas")
                    .get("anonymous.ai.enabled").get("source").asText(), clearedDetail.toString());
        } finally {
            clearLocalOnlyConfigQuietly(clearQuery);
        }
    }

    @Test
    public void testPluginValidationAndNotFoundReturnControlledErrors() throws Exception {
        assertError(getRaw(CONSOLE_PLUGIN_PATH,
                Query.newInstance().addParam("pluginType", "auth").addParam("pluginName", "missing-plugin")),
                404, ErrorCode.RESOURCE_NOT_FOUND, "auth:missing-plugin");
        assertError(getRaw(CONSOLE_PLUGIN_PATH,
                Query.newInstance().addParam("pluginType", "auth")), 400,
                ErrorCode.PARAMETER_MISSING, "pluginName");
        assertError(getRaw(CONSOLE_PLUGIN_AVAILABILITY_PATH,
                Query.newInstance().addParam("pluginName", "missing-plugin")), 400,
                ErrorCode.PARAMETER_MISSING, "pluginType");
        assertError(getRaw(CONSOLE_PLUGIN_AVAILABILITY_PATH,
                Query.newInstance().addParam("pluginType", "auth")), 400,
                ErrorCode.PARAMETER_MISSING, "pluginName");
        assertError(getRaw(CONSOLE_PLUGIN_AVAILABILITY_PATH,
                Query.newInstance().addParam("pluginType", "auth").addParam("pluginName", "missing-plugin")),
                404, ErrorCode.RESOURCE_NOT_FOUND, "auth:missing-plugin");
        assertError(putRaw(CONSOLE_PLUGIN_PATH + "/status",
                Query.newInstance().addParam("pluginType", "auth").addParam("enabled", "true")),
                400, ErrorCode.PARAMETER_MISSING, "pluginName");
        assertError(putRaw(CONSOLE_PLUGIN_PATH + "/config",
                Query.newInstance().addParam("pluginType", "auth").addParam("pluginName", "missing-plugin")),
                404, ErrorCode.RESOURCE_NOT_FOUND, "auth:missing-plugin");
    }

    @Test
    public void testNonConfigurablePluginRejectsConfigUpdate() throws Exception {
        JsonNode plugins = getJsonOk(CONSOLE_PLUGIN_LIST_PATH, Query.newInstance()).get("data");
        JsonNode nonConfigurable = null;
        for (JsonNode plugin : plugins) {
            if (!plugin.get("configurable").asBoolean()) {
                nonConfigurable = plugin;
                break;
            }
        }
        assertNotNull(nonConfigurable, plugins.toString());

        assertError(putRaw(CONSOLE_PLUGIN_PATH + "/config",
                Query.newInstance().addParam("pluginType", nonConfigurable.get("pluginType").asText())
                        .addParam("pluginName", nonConfigurable.get("pluginName").asText())
                        .addParam("config%5Bprobe%5D", "value")),
                400, ErrorCode.PARAMETER_VALIDATE_ERROR, "does not support configuration");
    }

    @Test
    public void testCriticalPluginDisableIsRejected() throws Exception {
        JsonNode authPlugins = getJsonOk(CONSOLE_PLUGIN_LIST_PATH,
                Query.newInstance().addParam("pluginType", "auth")).get("data");
        JsonNode enabled = findByEnabled(authPlugins, true);
        assertNotNull(enabled, authPlugins.toString());

        assertError(putRaw(CONSOLE_PLUGIN_PATH + "/status",
                Query.newInstance().addParam("pluginType", "auth")
                        .addParam("pluginName", enabled.get("pluginName").asText())
                        .addParam("enabled", "false")),
                400, ErrorCode.PARAMETER_VALIDATE_ERROR, "critical plugin type");
    }

    @Test
    @DisabledIfSystemProperty(named = LDAP_AUTH_PLUGIN_PROPERTY, matches = "false")
    @DisabledIfSystemProperty(named = OIDC_AUTH_PLUGIN_PROPERTY, matches = "false")
    public void testExclusivePluginEnableIsRejected() throws Exception {
        JsonNode authPlugins = getJsonOk(CONSOLE_PLUGIN_LIST_PATH,
                Query.newInstance().addParam("pluginType", "auth")).get("data");
        JsonNode disabled = findByEnabled(authPlugins, false);
        assertNotNull(disabled, authPlugins.toString());

        assertError(putRaw(CONSOLE_PLUGIN_PATH + "/status",
                Query.newInstance().addParam("pluginType", "auth")
                        .addParam("pluginName", disabled.get("pluginName").asText())
                        .addParam("enabled", "true")),
                400, ErrorCode.PARAMETER_VALIDATE_ERROR, "requires restart");
    }

    private JsonNode assertDefinition(JsonNode definitions, String key, String alias, String type,
            String effectMode, boolean sensitive) {
        JsonNode definition = findDefinition(definitions, key);
        assertNotNull(definition, definitions.toString());
        assertEquals(type, definition.get("type").asText(), definition.toString());
        assertEquals(effectMode, definition.get("effectMode").asText(), definition.toString());
        assertEquals(sensitive, definition.get("sensitive").asBoolean(), definition.toString());
        JsonNode aliases = definition.get("aliases");
        if (alias == null) {
            assertTrue(aliases.isArray() && aliases.isEmpty(), definition.toString());
        } else {
            assertEquals(alias, aliases.get(0).asText(), definition.toString());
        }
        return definition;
    }

    private JsonNode findDefinition(JsonNode definitions, String key) {
        for (JsonNode definition : definitions) {
            if (key.equals(definition.get("key").asText())) {
                return definition;
            }
        }
        return null;
    }

    private JsonNode findByEnabled(JsonNode plugins, boolean enabled) {
        for (JsonNode plugin : plugins) {
            if (plugin.get("enabled").asBoolean() == enabled) {
                return plugin;
            }
        }
        return null;
    }

    private void clearLocalOnlyConfigQuietly(Query clearQuery) {
        try {
            HttpResponse response = putRaw(CONSOLE_PLUGIN_PATH + "/config", clearQuery);
            if (response.code() != 200) {
                logger().warn("Failed to clear local-only plugin config during cleanup: code={}, body={}",
                        response.code(), response.body());
            }
        } catch (Exception e) {
            logger().warn("Failed to clear local-only plugin config during cleanup", e);
        }
    }
}
