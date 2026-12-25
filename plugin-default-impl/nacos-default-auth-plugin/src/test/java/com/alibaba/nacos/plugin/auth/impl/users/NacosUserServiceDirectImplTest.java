/*
 * Copyright 1999-2025 Alibaba Group Holding Ltd.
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

package com.alibaba.nacos.plugin.auth.impl.users;

import com.alibaba.nacos.api.model.Page;
import com.alibaba.nacos.plugin.auth.impl.configuration.NacosAuthPluginConfig;
import com.alibaba.nacos.plugin.auth.impl.configuration.NacosAuthPluginConfigProvider;
import com.alibaba.nacos.plugin.auth.impl.persistence.User;
import com.alibaba.nacos.plugin.auth.impl.persistence.UserPersistService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * NacosUserServiceDirectImplTest.
 *
 * @author FangYuan on: 2025-07-24 16:00:47
 */
@ExtendWith(MockitoExtension.class)
class NacosUserServiceDirectImplTest {
    
    @Mock
    private NacosAuthPluginConfigProvider configProvider;
    
    @Mock
    private NacosAuthPluginConfig config;
    
    @Mock
    private UserPersistService userPersistService;
    
    private NacosUserServiceDirectImpl nacosUserService;
    
    @BeforeEach
    void setUp() {
        nacosUserService = new NacosUserServiceDirectImpl(configProvider, userPersistService);
    }
    
    @Test
    void testCreateUserWithBlankUsername() {
        String blankUsername = "";
        String password = "testPassword";
        
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
            () -> nacosUserService.createUser(blankUsername, password));
        
        assertEquals("username is blank", exception.getMessage());
        verify(userPersistService, never()).createUser(anyString(), anyString());
    }
    
    @Test
    void testCreateUserWithBlankPassword() {
        String username = "testUser";
        String blankPassword = "";
        
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
            () -> nacosUserService.createUser(username, blankPassword));
        
        assertEquals("password is blank", exception.getMessage());
        verify(userPersistService, never()).createUser(anyString(), anyString());
    }
    
    @Test
    void testCreateUserWithReservedAnonymousUsername() {
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
            () -> nacosUserService.createUser("__nacos_anonymous__", "password"));
        
        assertTrue(exception.getMessage().contains("reserved by the system"));
        verify(userPersistService, never()).createUser(anyString(), anyString());
    }
    
    @Test
    void testDeleteUserWithReservedAnonymousUsername() {
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
            () -> nacosUserService.deleteUser("__nacos_anonymous__"));
        
        assertTrue(exception.getMessage().contains("reserved by the system"));
        verify(userPersistService, never()).deleteUser(anyString());
    }
    
    @Test
    void testLoadUserByUsernameWhenCachingDisabled() {
        User user = new User();
        user.setUsername("nacos");
        user.setPassword("pwd");
        when(configProvider.getConfig()).thenReturn(config);
        when(config.isCachingEnabled()).thenReturn(false);
        when(userPersistService.findUserByUsername("nacos")).thenReturn(user);
        
        UserDetails userDetails = nacosUserService.loadUserByUsername("nacos");
        
        assertEquals("nacos", userDetails.getUsername());
        assertEquals("pwd", userDetails.getPassword());
    }
    
    @Test
    void testLoadUserByUsernameThrowsWhenUserMissing() {
        when(configProvider.getConfig()).thenReturn(config);
        when(config.isCachingEnabled()).thenReturn(false);
        when(userPersistService.findUserByUsername("missing")).thenReturn(null);
        
        assertThrows(UsernameNotFoundException.class,
            () -> nacosUserService.loadUserByUsername("missing"));
    }
    
    @Test
    void testDelegateQueriesToPersistService() {
        Page<User> page = new Page<>();
        when(userPersistService.getUsers(1, 10, "nacos")).thenReturn(page);
        when(userPersistService.findUsersLike4Page("na", 1, 10)).thenReturn(page);
        when(userPersistService.findUserLikeUsername("na"))
            .thenReturn(Collections.singletonList("nacos"));
        User user = new User();
        when(userPersistService.findUserByUsername("nacos")).thenReturn(user);
        
        assertSame(page, nacosUserService.getUsers(1, 10, "nacos"));
        assertSame(page, nacosUserService.findUsers("na", 1, 10));
        assertEquals(Collections.singletonList("nacos"), nacosUserService.findUserNames("na"));
        assertSame(user, nacosUserService.getUser("nacos"));
    }
    
    @Test
    void testUpdateCreateAndDeleteUser() {
        nacosUserService.updateUserPassword("nacos", "pwd");
        nacosUserService.createUser("plain", "pwd", false);
        nacosUserService.createUser("encoded", "pwd", true);
        nacosUserService.deleteUser("plain");
        
        verify(userPersistService).updateUserPassword(eq("nacos"), anyString());
        verify(userPersistService).createUser("plain", "pwd");
        ArgumentCaptor<String> encodedPasswordCaptor = ArgumentCaptor.forClass(String.class);
        verify(userPersistService).createUser(eq("encoded"), encodedPasswordCaptor.capture());
        assertTrue(encodedPasswordCaptor.getValue().startsWith("$2"));
        verify(userPersistService).deleteUser("plain");
    }
    
    @Test
    void testWritesRefreshOnlyTheChangedUserInLocalCache() {
        User updated = user("nacos", "new-hash");
        User created = user("plain", "pwd");
        getCachedUserMap().put("nacos", user("nacos", "old-hash"));
        when(userPersistService.findUserByUsername("nacos")).thenReturn(updated);
        when(userPersistService.findUserByUsername("plain")).thenReturn(created, (User) null);
        
        nacosUserService.updateUserPassword("nacos", "pwd");
        assertSame(updated, getCachedUserMap().get("nacos"));
        nacosUserService.createUser("plain", "pwd", false);
        assertSame(created, getCachedUserMap().get("plain"));
        nacosUserService.deleteUser("plain");
        assertFalse(getCachedUserMap().containsKey("plain"));
        
        verify(userPersistService, never()).getUsers(anyInt(), anyInt(), anyString());
    }
    
    @Test
    void testCacheRefreshFailureDoesNotFailCompletedWrite() {
        when(userPersistService.findUserByUsername("nacos"))
            .thenThrow(new IllegalStateException("database unavailable"));
        
        assertDoesNotThrow(() -> nacosUserService.updateUserPassword("nacos", "pwd"));
        verify(userPersistService).updateUserPassword(eq("nacos"), anyString());
    }
    
    @Test
    void testReloadUserByUsernameBypassesStaleCache() {
        when(configProvider.getConfig()).thenReturn(config);
        when(config.isCachingEnabled()).thenReturn(true);
        getCachedUserMap().put("nacos", user("nacos", "stale-hash"));
        User latest = user("nacos", "latest-hash");
        when(userPersistService.findUserByUsername("nacos")).thenReturn(latest);
        
        assertEquals("stale-hash", nacosUserService.loadUserByUsername("nacos").getPassword());
        assertEquals("latest-hash", nacosUserService.reloadUserByUsername("nacos").getPassword());
        assertSame(latest, getCachedUserMap().get("nacos"));
    }
    
    @Test
    void testReloadUserByUsernameFindsUserCreatedOnAnotherNode() {
        when(configProvider.getConfig()).thenReturn(config);
        when(config.isCachingEnabled()).thenReturn(true);
        when(userPersistService.findUserByUsername("peer")).thenReturn(user("peer", "hash"));
        
        assertThrows(UsernameNotFoundException.class,
            () -> nacosUserService.loadUserByUsername("peer"));
        assertEquals("peer", nacosUserService.reloadUserByUsername("peer").getUsername());
        assertEquals("peer", nacosUserService.loadUserByUsername("peer").getUsername());
    }
    
    @Test
    void testReloadUserByUsernameEvictsDeletedUser() {
        when(configProvider.getConfig()).thenReturn(config);
        when(config.isCachingEnabled()).thenReturn(true);
        getCachedUserMap().put("nacos", user("nacos", "hash"));
        when(userPersistService.findUserByUsername("nacos")).thenReturn(null);
        
        assertThrows(UsernameNotFoundException.class,
            () -> nacosUserService.reloadUserByUsername("nacos"));
        assertFalse(getCachedUserMap().containsKey("nacos"));
    }
    
    @Test
    void testReloadUserByUsernameWithoutCachingQueriesDatabase() {
        when(configProvider.getConfig()).thenReturn(config);
        when(config.isCachingEnabled()).thenReturn(false);
        when(userPersistService.findUserByUsername("nacos")).thenReturn(user("nacos", "hash"));
        
        assertEquals("hash", nacosUserService.reloadUserByUsername("nacos").getPassword());
        assertTrue(getCachedUserMap().isEmpty());
    }
    
    @SuppressWarnings("unchecked")
    private Map<String, User> getCachedUserMap() {
        return (Map<String, User>) ReflectionTestUtils.invokeMethod(nacosUserService,
            "getCachedUserMap");
    }
    
    private static User user(String username, String password) {
        User result = new User();
        result.setUsername(username);
        result.setPassword(password);
        return result;
    }
}
