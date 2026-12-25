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

package com.alibaba.nacos.plugin.auth.impl.authenticate;

import com.alibaba.nacos.auth.config.NacosAuthConfig;
import com.alibaba.nacos.auth.config.NacosAuthConfigHolder;
import com.alibaba.nacos.plugin.auth.constant.Constants;
import com.alibaba.nacos.plugin.auth.exception.AccessException;
import com.alibaba.nacos.plugin.auth.impl.configuration.NacosAuthPluginConfig;
import com.alibaba.nacos.plugin.auth.impl.constant.AuthConstants;
import com.alibaba.nacos.plugin.auth.impl.persistence.User;
import com.alibaba.nacos.plugin.auth.impl.roles.NacosRoleService;
import com.alibaba.nacos.plugin.auth.impl.token.TokenManagerDelegate;
import com.alibaba.nacos.plugin.auth.impl.users.NacosUserDetails;
import com.alibaba.nacos.plugin.auth.impl.users.NacosUserService;
import com.alibaba.nacos.sys.env.EnvUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ldap.core.LdapTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * LDAP login must issue tokens that pass token validation, and lose them when the LDAP shadow user is deleted.
 *
 * @author nacos
 */
class LdapTokenRevocationTest {
    
    private static final String RAW_SECRET =
        "SecretKey0123$567890$234567890123456789012345678901234567890123456789";
    
    private static final String LDAP_USER = AuthConstants.LDAP_PREFIX + "alice";
    
    private final AtomicReference<NacosAuthPluginConfig> config = new AtomicReference<>();
    
    private Map<String, NacosAuthConfig> cachedConfigMap;
    
    private NacosUserService userService;
    
    private LdapTemplate ldapTemplate;
    
    private LdapAuthenticationManager manager;
    
    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty(Constants.Auth.NACOS_CORE_AUTH_ENABLED, "false");
        environment.setProperty(Constants.Auth.NACOS_CORE_AUTH_ADMIN_ENABLED, "false");
        environment.setProperty(Constants.Auth.NACOS_CORE_AUTH_CONSOLE_ENABLED, "false");
        environment.setProperty(Constants.Auth.NACOS_CORE_AUTH_SYSTEM_TYPE, "ldap");
        EnvUtil.setEnvironment(environment);
        cachedConfigMap = (Map<String, NacosAuthConfig>) ReflectionTestUtils.getField(
            NacosAuthConfigHolder.getInstance(), "nacosAuthConfigMap");
        NacosAuthConfig authConfig = mock(NacosAuthConfig.class);
        when(authConfig.isAuthEnabled()).thenReturn(true);
        ReflectionTestUtils.setField(NacosAuthConfigHolder.getInstance(), "nacosAuthConfigMap",
            Collections.singletonMap("test", authConfig));
        Map<String, String> values = new LinkedHashMap<>();
        values.put(NacosAuthPluginConfig.TOKEN_SECRET_KEY,
            Base64.getEncoder().encodeToString(RAW_SECRET.getBytes(StandardCharsets.UTF_8)));
        config.set(NacosAuthPluginConfig.from(values, true));
        TokenManagerDelegate tokenManager = new TokenManagerDelegate(config::get);
        tokenManager.applyTokenConfig();
        userService = mock(NacosUserService.class);
        ldapTemplate = mock(LdapTemplate.class);
        manager = new LdapAuthenticationManager(ldapTemplate, userService, tokenManager,
            mock(NacosRoleService.class), "uid", true);
        when(userService.loadUserByUsername("alice"))
            .thenThrow(new UsernameNotFoundException("not a local user"));
        when(ldapTemplate.authenticate(anyString(), anyString(), anyString())).thenReturn(true);
    }
    
    @AfterEach
    void tearDown() {
        ReflectionTestUtils.setField(NacosAuthConfigHolder.getInstance(), "nacosAuthConfigMap",
            cachedConfigMap);
        EnvUtil.setEnvironment(null);
    }
    
    @Test
    void testLdapTokenIsAcceptedAndRevokedWithShadowUser() throws AccessException {
        User shadow = new User();
        shadow.setUsername(LDAP_USER);
        shadow.setPassword(AuthConstants.LDAP_DEFAULT_ENCODED_PASSWORD);
        when(userService.loadUserByUsername(LDAP_USER)).thenReturn(new NacosUserDetails(shadow));
        
        String token = manager.authenticate("alice", "ldap-password").getToken();
        assertEquals(LDAP_USER, manager.authenticate(token).getUserName());
        
        when(userService.loadUserByUsername(LDAP_USER))
            .thenThrow(new UsernameNotFoundException("deleted"));
        when(userService.reloadUserByUsername(LDAP_USER))
            .thenThrow(new UsernameNotFoundException("deleted"));
        assertThrows(AccessException.class, () -> manager.authenticate(token));
    }
    
    @Test
    void testTokenOfFirstLdapLoginIsAcceptedOnceShadowUserIsVisible() throws AccessException {
        // First login creates the shadow user; the token must match the stored shadow user password hash.
        when(userService.loadUserByUsername(LDAP_USER))
            .thenThrow(new UsernameNotFoundException("first login"));
        String token = manager.authenticate("alice", "ldap-password").getToken();
        
        User created = new User();
        created.setUsername(LDAP_USER);
        created.setPassword(AuthConstants.LDAP_DEFAULT_ENCODED_PASSWORD);
        when(userService.reloadUserByUsername(LDAP_USER)).thenReturn(new NacosUserDetails(created));
        assertEquals(LDAP_USER, manager.authenticate(token).getUserName());
    }
}
