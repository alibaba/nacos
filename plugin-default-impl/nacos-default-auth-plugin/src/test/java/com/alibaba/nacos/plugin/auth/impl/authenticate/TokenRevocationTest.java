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

import com.alibaba.nacos.api.model.Page;
import com.alibaba.nacos.auth.config.NacosAuthConfig;
import com.alibaba.nacos.auth.config.NacosAuthConfigHolder;
import com.alibaba.nacos.plugin.auth.constant.Constants;
import com.alibaba.nacos.plugin.auth.exception.AccessException;
import com.alibaba.nacos.plugin.auth.impl.configuration.NacosAuthPluginConfig;
import com.alibaba.nacos.plugin.auth.impl.persistence.AuthPaginationHelper;
import com.alibaba.nacos.plugin.auth.impl.persistence.User;
import com.alibaba.nacos.plugin.auth.impl.persistence.UserPersistService;
import com.alibaba.nacos.plugin.auth.impl.roles.NacosRoleService;
import com.alibaba.nacos.plugin.auth.impl.token.TokenManagerDelegate;
import com.alibaba.nacos.plugin.auth.impl.token.impl.JwtTokenManager;
import com.alibaba.nacos.plugin.auth.impl.users.NacosUserServiceDirectImpl;
import com.alibaba.nacos.plugin.auth.impl.utils.PasswordEncoderUtil;
import com.alibaba.nacos.sys.env.EnvUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Token revocation regression tests with the real user service, token managers and authentication manager.
 *
 * <p>Every scenario runs with user caching ({@code caching.enabled}) and token caching ({@code token.cache.enable})
 * enabled and disabled. Only the user table is replaced by an in-memory store; the store returns a fresh {@link User}
 * row for every query, like the database does.
 *
 * @author nacos
 */
class TokenRevocationTest {
    
    private static final String RAW_SECRET =
        "SecretKey0123$567890$234567890123456789012345678901234567890123456789";
    
    private final AtomicReference<NacosAuthPluginConfig> config = new AtomicReference<>();
    
    private final InMemoryUserPersistService userStore = new InMemoryUserPersistService();
    
    private Map<String, NacosAuthConfig> cachedConfigMap;
    
    private TokenManagerDelegate tokenManager;
    
    private NacosUserServiceDirectImpl userService;
    
    private AbstractAuthenticationManager authenticationManager;
    
    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty(Constants.Auth.NACOS_CORE_AUTH_ENABLED, "false");
        environment.setProperty(Constants.Auth.NACOS_CORE_AUTH_ADMIN_ENABLED, "false");
        environment.setProperty(Constants.Auth.NACOS_CORE_AUTH_CONSOLE_ENABLED, "false");
        environment.setProperty(Constants.Auth.NACOS_CORE_AUTH_SYSTEM_TYPE, "nacos");
        EnvUtil.setEnvironment(environment);
        cachedConfigMap = (Map<String, NacosAuthConfig>) ReflectionTestUtils.getField(
            NacosAuthConfigHolder.getInstance(), "nacosAuthConfigMap");
        NacosAuthConfig authConfig = mock(NacosAuthConfig.class);
        when(authConfig.isAuthEnabled()).thenReturn(true);
        ReflectionTestUtils.setField(NacosAuthConfigHolder.getInstance(), "nacosAuthConfigMap",
            Collections.singletonMap("test", authConfig));
    }
    
    @AfterEach
    void tearDown() {
        ReflectionTestUtils.setField(NacosAuthConfigHolder.getInstance(), "nacosAuthConfigMap",
            cachedConfigMap);
        EnvUtil.setEnvironment(null);
    }
    
    private void init(boolean cachingEnabled, boolean tokenCacheEnabled,
        boolean fingerprintRequired) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put(NacosAuthPluginConfig.TOKEN_SECRET_KEY,
            Base64.getEncoder().encodeToString(RAW_SECRET.getBytes(StandardCharsets.UTF_8)));
        values.put(NacosAuthPluginConfig.CACHING_ENABLED, Boolean.toString(cachingEnabled));
        values.put(NacosAuthPluginConfig.TOKEN_CACHE_ENABLE, Boolean.toString(tokenCacheEnabled));
        values.put(NacosAuthPluginConfig.TOKEN_FINGERPRINT_REQUIRED,
            Boolean.toString(fingerprintRequired));
        config.set(NacosAuthPluginConfig.from(values, true));
        tokenManager = new TokenManagerDelegate(config::get);
        tokenManager.applyTokenConfig();
        userService = new NacosUserServiceDirectImpl(config::get, userStore);
        authenticationManager = new AbstractAuthenticationManager(userService, tokenManager,
            mock(NacosRoleService.class));
    }
    
    private void reloadUserCache() {
        ReflectionTestUtils.invokeMethod(userService, "reload");
    }
    
    /**
     * Token in the format issued by previous versions, without the password fingerprint claim.
     */
    private String legacyToken(String username) {
        return new JwtTokenManager(config::get).createToken(username);
    }
    
    @ParameterizedTest(name = "caching={0}, tokenCache={1}")
    @CsvSource({"true,true", "true,false", "false,true", "false,false"})
    void testPasswordChangeRevokesPreviousTokens(boolean caching, boolean tokenCache)
        throws AccessException {
        init(caching, tokenCache, false);
        userService.createUser("alice", "password-1");
        String oldToken = authenticationManager.authenticate("alice", "password-1").getToken();
        assertDoesNotThrow(() -> authenticationManager.authenticate(oldToken));
        
        userService.updateUserPassword("alice", "password-2");
        
        assertThrows(AccessException.class, () -> authenticationManager.authenticate(oldToken));
        assertThrows(AccessException.class,
            () -> authenticationManager.authenticate("alice", "password-1"));
        String newToken = authenticationManager.authenticate("alice", "password-2").getToken();
        assertNotEquals(oldToken, newToken);
        assertEquals("alice", authenticationManager.authenticate(newToken).getUserName());
        assertThrows(AccessException.class, () -> authenticationManager.authenticate(oldToken));
    }
    
    @ParameterizedTest(name = "caching={0}, tokenCache={1}")
    @CsvSource({"true,true", "true,false", "false,true", "false,false"})
    void testUserDeletionRevokesTokens(boolean caching, boolean tokenCache)
        throws AccessException {
        init(caching, tokenCache, false);
        userService.createUser("alice", "password-1");
        String token = authenticationManager.authenticate("alice", "password-1").getToken();
        String legacyToken = legacyToken("alice");
        assertDoesNotThrow(() -> authenticationManager.authenticate(token));
        assertDoesNotThrow(() -> authenticationManager.authenticate(legacyToken));
        
        userService.deleteUser("alice");
        
        assertThrows(AccessException.class, () -> authenticationManager.authenticate(token));
        assertThrows(AccessException.class, () -> authenticationManager.authenticate(legacyToken));
    }
    
    @ParameterizedTest(name = "caching={0}, tokenCache={1}")
    @CsvSource({"true,true", "true,false", "false,true", "false,false"})
    void testRecreatedUserWithSameNameAndPasswordDoesNotAcceptOldToken(boolean caching,
        boolean tokenCache) throws AccessException {
        init(caching, tokenCache, false);
        userService.createUser("alice", "password-1");
        String oldToken = authenticationManager.authenticate("alice", "password-1").getToken();
        
        userService.deleteUser("alice");
        userService.createUser("alice", "password-1");
        
        assertThrows(AccessException.class, () -> authenticationManager.authenticate(oldToken));
        String newToken = authenticationManager.authenticate("alice", "password-1").getToken();
        assertEquals("alice", authenticationManager.authenticate(newToken).getUserName());
    }
    
    @ParameterizedTest(name = "caching={0}, tokenCache={1}")
    @CsvSource({"true,true", "true,false", "false,true", "false,false"})
    void testChangesMadeOnAnotherNode(boolean caching, boolean tokenCache)
        throws AccessException {
        init(caching, tokenCache, false);
        // A user created and logged in on another node is accepted before the local cache refresh.
        userStore.createUser("bob", PasswordEncoderUtil.encode("password-1"));
        String tokenFromPeer = tokenManager.createToken("bob",
            userStore.findUserByUsername("bob").getPasswordFingerprint());
        assertEquals("bob", authenticationManager.authenticate(tokenFromPeer).getUserName());
        
        // Password changed on another node: with caching the change becomes visible within the user cache refresh
        // interval (here: the next scheduled reload); without caching immediately.
        userStore.updateUserPassword("bob", PasswordEncoderUtil.encode("password-2"));
        if (caching) {
            assertDoesNotThrow(() -> authenticationManager.authenticate(tokenFromPeer));
            reloadUserCache();
        }
        assertThrows(AccessException.class,
            () -> authenticationManager.authenticate(tokenFromPeer));
        
        // A token issued by the other node for the new password is accepted at once.
        String newTokenFromPeer = tokenManager.createToken("bob",
            userStore.findUserByUsername("bob").getPasswordFingerprint());
        assertEquals("bob", authenticationManager.authenticate(newTokenFromPeer).getUserName());
    }
    
    @ParameterizedTest(name = "caching={0}, tokenCache={1}")
    @CsvSource({"true,true", "true,false", "false,true", "false,false"})
    void testLegacyTokensDuringAndAfterRollingUpgrade(boolean caching, boolean tokenCache)
        throws AccessException {
        init(caching, tokenCache, false);
        userService.createUser("alice", "password-1");
        // Token issued by a previous server version: no password fingerprint.
        String legacyToken = legacyToken("alice");
        assertEquals("alice", authenticationManager.authenticate(legacyToken).getUserName());
        
        init(caching, tokenCache, true);
        if (caching) {
            reloadUserCache();
        }
        assertThrows(AccessException.class, () -> authenticationManager.authenticate(legacyToken));
        String token = authenticationManager.authenticate("alice", "password-1").getToken();
        assertEquals("alice", authenticationManager.authenticate(token).getUserName());
    }
    
    /**
     * In-memory user table that returns a fresh row object per query.
     */
    private static class InMemoryUserPersistService implements UserPersistService {
        
        private final Map<String, String> passwords = new ConcurrentHashMap<>();
        
        @Override
        public void createUser(String username, String password) {
            passwords.put(username, password);
        }
        
        @Override
        public void deleteUser(String username) {
            passwords.remove(username);
        }
        
        @Override
        public void updateUserPassword(String username, String password) {
            passwords.replace(username, password);
        }
        
        @Override
        public User findUserByUsername(String username) {
            String password = passwords.get(username);
            return password == null ? null : row(username, password);
        }
        
        @Override
        public Page<User> getUsers(int pageNo, int pageSize, String username) {
            List<User> users = new ArrayList<>();
            passwords.forEach((name, password) -> users.add(row(name, password)));
            Page<User> page = new Page<>();
            page.setPageItems(users);
            page.setTotalCount(users.size());
            return page;
        }
        
        @Override
        public List<String> findUserLikeUsername(String username) {
            return new ArrayList<>(passwords.keySet());
        }
        
        @Override
        public Page<User> findUsersLike4Page(String username, int pageNo, int pageSize) {
            return getUsers(pageNo, pageSize, username);
        }
        
        @Override
        public String generateLikeArgument(String s) {
            return s;
        }
        
        @Override
        public <E> AuthPaginationHelper<E> createPaginationHelper() {
            return null;
        }
        
        private static User row(String username, String password) {
            User user = new User();
            user.setUsername(username);
            user.setPassword(password);
            return user;
        }
    }
}
