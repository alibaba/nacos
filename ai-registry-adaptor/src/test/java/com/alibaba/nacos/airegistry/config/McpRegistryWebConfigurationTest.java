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

package com.alibaba.nacos.airegistry.config;

import com.alibaba.nacos.api.common.ApiType;
import com.alibaba.nacos.airegistry.controller.McpRegistryController;
import com.alibaba.nacos.auth.annotation.Secured;
import com.alibaba.nacos.core.code.ControllerMethodsCache;
import com.alibaba.nacos.plugin.auth.constant.ActionTypes;
import com.alibaba.nacos.plugin.auth.constant.SignType;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests MCP Registry authentication registration and annotations.
 *
 * @author nacos
 */
class McpRegistryWebConfigurationTest {
    
    @Test
    void shouldRegisterSecuredMcpRegistryEndpoints() throws Exception {
        ControllerMethodsCache methodsCache = new ControllerMethodsCache();
        new McpRegistryWebConfiguration(methodsCache).init();
        assertSecuredMethod("listMcpServers",
            new Class<?>[] {com.alibaba.nacos.airegistry.form.ListServersNacosForm.class});
        assertSecuredMethod("getServerVersions", new Class<?>[] {String.class,
            com.alibaba.nacos.airegistry.form.GetServerForm.class,
            jakarta.servlet.http.HttpServletResponse.class});
        assertSecuredMethod("getVersionedServer", new Class<?>[] {String.class, String.class,
            com.alibaba.nacos.airegistry.form.GetServerForm.class,
            jakarta.servlet.http.HttpServletResponse.class});
    }
    
    private void assertSecuredMethod(String methodName, Class<?>[] parameterTypes) throws Exception {
        java.lang.reflect.Method method = McpRegistryController.class.getMethod(methodName,
            parameterTypes);
        Secured secured = method.getAnnotation(Secured.class);
        assertTrue(method.isAnnotationPresent(Secured.class));
        assertEquals(ActionTypes.READ, secured.action());
        assertEquals(SignType.AI, secured.signType());
        assertEquals(ApiType.OPEN_API, secured.apiType());
        assertFalse(java.util.Arrays.asList(secured.tags())
            .contains(com.alibaba.nacos.plugin.auth.constant.Constants.Tag.ALLOW_ANONYMOUS));
    }
}
