/*
 * Copyright 1999-2024 Alibaba Group Holding Ltd.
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

import com.alibaba.nacos.api.common.Constants;
import com.alibaba.nacos.plugin.auth.api.Permission;
import com.alibaba.nacos.plugin.auth.exception.AccessException;
import com.alibaba.nacos.plugin.auth.impl.constant.AuthConstants;
import com.alibaba.nacos.plugin.auth.impl.persistence.User;
import com.alibaba.nacos.plugin.auth.impl.roles.NacosRoleService;
import com.alibaba.nacos.plugin.auth.impl.token.TokenManagerDelegate;
import com.alibaba.nacos.plugin.auth.impl.users.NacosUser;
import com.alibaba.nacos.plugin.auth.impl.users.NacosUserDetails;
import com.alibaba.nacos.plugin.auth.impl.users.NacosUserService;
import com.alibaba.nacos.plugin.auth.impl.utils.PasswordEncoderUtil;
import com.alibaba.nacos.plugin.auth.impl.utils.PasswordFingerprintUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
public class AbstractAuthenticationManagerTest {
    
    @InjectMocks
    private AbstractAuthenticationManager abstractAuthenticationManager;
    
    @Mock
    private NacosUserService userDetailsService;
    
    @Mock
    private TokenManagerDelegate jwtTokenManager;
    
    @Mock
    private NacosRoleService roleService;
    
    private User user;
    
    @BeforeEach
    void setUp() throws Exception {
        user = new User();
        user.setUsername("nacos");
        user.setPassword(PasswordEncoderUtil.encode("test"));
    }
    
    @Test
    void testAuthenticate1() {
        assertThrows(AccessException.class, () -> {
            abstractAuthenticationManager.authenticate(null, "pwd");
        });
    }
    
    @Test
    void testAuthenticate2() {
        assertThrows(AccessException.class, () -> {
            abstractAuthenticationManager.authenticate("nacos", null);
        });
    }
    
    @Test
    void testAuthenticate3() throws AccessException {
        NacosUserDetails nacosUserDetails = new NacosUserDetails(user);
        
        when(userDetailsService.loadUserByUsername(anyString())).thenReturn(nacosUserDetails);
        
        when(jwtTokenManager.createToken(anyString(), anyString())).thenReturn("token");
        
        NacosUser nacosUser = abstractAuthenticationManager.authenticate("nacos", "test");
        
        assertEquals("token", nacosUser.getToken());
        assertEquals(user.getUsername(), nacosUser.getUserName());
    }
    
    @Test
    void testAuthenticate4() {
        when(userDetailsService.loadUserByUsername(anyString())).thenReturn(null);
        
        assertThrows(AccessException.class, () -> {
            abstractAuthenticationManager.authenticate("nacos", "test");
        });
    }
    
    @Test
    void testUnknownUserAndWrongPasswordReturnSameFailure() {
        NacosUserDetails nacosUserDetails = new NacosUserDetails(user);
        when(userDetailsService.loadUserByUsername("missing"))
            .thenThrow(new UsernameNotFoundException("User missing not found"));
        when(userDetailsService.loadUserByUsername("nacos")).thenReturn(nacosUserDetails);
        
        AccessException unknownUser = assertThrows(AccessException.class,
            () -> abstractAuthenticationManager.authenticate("missing", "test"));
        AccessException wrongPassword = assertThrows(AccessException.class,
            () -> abstractAuthenticationManager.authenticate("nacos", "wrong"));
        
        assertEquals("User not found! Please check user exist or password is right!",
            unknownUser.getErrMsg());
        assertEquals(unknownUser.getErrMsg(), wrongPassword.getErrMsg());
    }
    
    @Test
    void testUnexpectedUserLookupFailureIsNotConvertedToAuthenticationFailure() {
        when(userDetailsService.loadUserByUsername("nacos"))
            .thenThrow(new IllegalStateException("database unavailable"));
        
        IllegalStateException actual = assertThrows(IllegalStateException.class,
            () -> abstractAuthenticationManager.authenticate("nacos", "test"));
        
        assertEquals("database unavailable", actual.getMessage());
    }
    
    @Test
    void testLoginIssuesTokenBoundToCurrentPasswordFingerprint() throws AccessException {
        when(userDetailsService.loadUserByUsername("nacos")).thenReturn(new NacosUserDetails(user));
        when(jwtTokenManager.createToken("nacos", user.getPasswordFingerprint()))
            .thenReturn("token");
        
        assertEquals("token",
            abstractAuthenticationManager.authenticate("nacos", "test").getToken());
        verify(jwtTokenManager).createToken("nacos",
            PasswordFingerprintUtil.fingerprint(user.getPassword()));
        verify(jwtTokenManager, never()).createToken("nacos");
    }
    
    @Test
    void testAuthenticateTokenAcceptsCurrentPasswordFingerprint() throws AccessException {
        NacosUser tokenUser = tokenUser(user.getPasswordFingerprint());
        when(jwtTokenManager.parseToken("token")).thenReturn(tokenUser);
        when(userDetailsService.loadUserByUsername("nacos")).thenReturn(new NacosUserDetails(user));
        
        assertSame(tokenUser, abstractAuthenticationManager.authenticate("token"));
        verify(userDetailsService, never()).reloadUserByUsername(anyString());
    }
    
    @Test
    void testAuthenticateTokenUsesStoredHashForOtherUserDetails() throws AccessException {
        UserDetails details = mock(UserDetails.class);
        when(details.getPassword()).thenReturn(user.getPassword());
        when(userDetailsService.loadUserByUsername("nacos")).thenReturn(details);
        NacosUser current = tokenUser(user.getPasswordFingerprint());
        when(jwtTokenManager.parseToken("token")).thenReturn(current);
        
        assertSame(current, abstractAuthenticationManager.authenticate("token"));
        verify(details).getPassword();
        verify(userDetailsService, never()).reloadUserByUsername(anyString());
    }
    
    @Test
    void testAuthenticateTokenRejectsDeletedUser() throws AccessException {
        when(jwtTokenManager.parseToken("token"))
            .thenReturn(tokenUser(user.getPasswordFingerprint()));
        when(userDetailsService.loadUserByUsername("nacos"))
            .thenThrow(new UsernameNotFoundException("User nacos not found"));
        when(userDetailsService.reloadUserByUsername("nacos"))
            .thenThrow(new UsernameNotFoundException("User nacos not found"));
        
        AccessException actual = assertThrows(AccessException.class,
            () -> abstractAuthenticationManager.authenticate("token"));
        assertEquals(AbstractAuthenticationManager.INVALID_TOKEN_MESSAGE, actual.getErrMsg());
    }
    
    @Test
    void testAuthenticateTokenRejectsRotatedPassword() throws AccessException {
        String oldFingerprint = user.getPasswordFingerprint();
        user.setPassword(PasswordEncoderUtil.encode("rotated"));
        when(jwtTokenManager.parseToken("token")).thenReturn(tokenUser(oldFingerprint));
        when(userDetailsService.loadUserByUsername("nacos")).thenReturn(new NacosUserDetails(user));
        when(userDetailsService.reloadUserByUsername("nacos"))
            .thenReturn(new NacosUserDetails(user));
        
        assertThrows(AccessException.class,
            () -> abstractAuthenticationManager.authenticate("token"));
    }
    
    @Test
    void testAuthenticateTokenRejectsUserRecreatedWithSamePassword() throws AccessException {
        String oldFingerprint = user.getPasswordFingerprint();
        User recreated = new User();
        recreated.setUsername("nacos");
        recreated.setPassword(PasswordEncoderUtil.encode("test"));
        when(jwtTokenManager.parseToken("token")).thenReturn(tokenUser(oldFingerprint));
        when(userDetailsService.loadUserByUsername("nacos"))
            .thenReturn(new NacosUserDetails(recreated));
        when(userDetailsService.reloadUserByUsername("nacos"))
            .thenReturn(new NacosUserDetails(recreated));
        
        assertThrows(AccessException.class,
            () -> abstractAuthenticationManager.authenticate("token"));
    }
    
    @Test
    void testAuthenticateTokenReloadsOnceWhenCachedPasswordIsStale() throws AccessException {
        User stale = new User();
        stale.setUsername("nacos");
        stale.setPassword(PasswordEncoderUtil.encode("before-change-on-another-node"));
        NacosUser tokenUser = tokenUser(user.getPasswordFingerprint());
        when(jwtTokenManager.parseToken("token")).thenReturn(tokenUser);
        when(userDetailsService.loadUserByUsername("nacos"))
            .thenReturn(new NacosUserDetails(stale));
        when(userDetailsService.reloadUserByUsername("nacos"))
            .thenReturn(new NacosUserDetails(user));
        
        assertSame(tokenUser, abstractAuthenticationManager.authenticate("token"));
        verify(userDetailsService, times(1)).reloadUserByUsername("nacos");
    }
    
    @Test
    void testAuthenticateTokenReloadsOnceWhenUserIsMissingFromCache() throws AccessException {
        NacosUser tokenUser = tokenUser(user.getPasswordFingerprint());
        when(jwtTokenManager.parseToken("token")).thenReturn(tokenUser);
        when(userDetailsService.loadUserByUsername("nacos"))
            .thenThrow(new UsernameNotFoundException("not in cache yet"));
        when(userDetailsService.reloadUserByUsername("nacos"))
            .thenReturn(new NacosUserDetails(user));
        
        assertSame(tokenUser, abstractAuthenticationManager.authenticate("token"));
    }
    
    @Test
    void testLegacyTokenAcceptedWhileUserExistsWhenFingerprintNotRequired() throws AccessException {
        NacosUser legacy = tokenUser(null);
        when(jwtTokenManager.parseToken("token")).thenReturn(legacy);
        when(jwtTokenManager.isTokenFingerprintRequired()).thenReturn(false);
        when(userDetailsService.loadUserByUsername("nacos")).thenReturn(new NacosUserDetails(user));
        
        assertSame(legacy, abstractAuthenticationManager.authenticate("token"));
        assertSame(legacy, abstractAuthenticationManager.authenticate("token"));
        verify(userDetailsService, never()).reloadUserByUsername(anyString());
    }
    
    @Test
    void testLegacyTokenCountIsRetainedWhenAnotherThreadWinsWarning() throws AccessException {
        // Simulate losing the warning slot without racing threads or waiting for the interval.
        AtomicLong lastWarning = mock(AtomicLong.class);
        when(lastWarning.compareAndSet(eq(0L), anyLong())).thenReturn(false);
        ReflectionTestUtils.setField(abstractAuthenticationManager, "lastLegacyTokenWarnMillis",
            lastWarning);
        NacosUser legacy = tokenUser(null);
        when(jwtTokenManager.parseToken("token")).thenReturn(legacy);
        when(userDetailsService.loadUserByUsername("nacos")).thenReturn(new NacosUserDetails(user));
        
        assertSame(legacy, abstractAuthenticationManager.authenticate("token"));
        verify(lastWarning).compareAndSet(eq(0L), anyLong());
        LongAdder accepted = (LongAdder) ReflectionTestUtils.getField(
            abstractAuthenticationManager, "acceptedLegacyTokens");
        assertEquals(1L, accepted.sum());
    }
    
    @Test
    void testLegacyTokenRejectedForDeletedUser() throws AccessException {
        when(jwtTokenManager.parseToken("token")).thenReturn(tokenUser(null));
        when(jwtTokenManager.isTokenFingerprintRequired()).thenReturn(false);
        when(userDetailsService.loadUserByUsername("nacos"))
            .thenThrow(new UsernameNotFoundException("User nacos not found"));
        when(userDetailsService.reloadUserByUsername("nacos"))
            .thenThrow(new UsernameNotFoundException("User nacos not found"));
        
        assertThrows(AccessException.class,
            () -> abstractAuthenticationManager.authenticate("token"));
    }
    
    @Test
    void testLegacyTokenRejectedWhenFingerprintRequired() throws AccessException {
        when(jwtTokenManager.parseToken("token")).thenReturn(tokenUser(""));
        when(jwtTokenManager.isTokenFingerprintRequired()).thenReturn(true);
        
        AccessException actual = assertThrows(AccessException.class,
            () -> abstractAuthenticationManager.authenticate("token"));
        assertEquals(AbstractAuthenticationManager.INVALID_TOKEN_MESSAGE, actual.getErrMsg());
        verifyNoInteractions(userDetailsService);
    }
    
    @Test
    void testRoleAndPermissionChangesDoNotRequireTokenInvalidation() throws AccessException {
        NacosUser tokenUser = tokenUser(user.getPasswordFingerprint());
        when(jwtTokenManager.parseToken("token")).thenReturn(tokenUser);
        when(userDetailsService.loadUserByUsername("nacos")).thenReturn(new NacosUserDetails(user));
        Permission permission = new Permission();
        when(roleService.hasPermission(tokenUser, permission)).thenReturn(true, false);
        
        NacosUser authenticated = abstractAuthenticationManager.authenticate("token");
        verifyNoInteractions(roleService);
        assertDoesNotThrow(
            () -> abstractAuthenticationManager.authorize(permission, authenticated));
        // Role revoked: the same token is still authenticated, authorization reflects the change.
        NacosUser sameToken = abstractAuthenticationManager.authenticate("token");
        assertThrows(AccessException.class,
            () -> abstractAuthenticationManager.authorize(permission, sameToken));
    }
    
    private NacosUser tokenUser(String passwordFingerprint) {
        NacosUser result = new NacosUser("nacos");
        result.setPasswordFingerprint(passwordFingerprint);
        return result;
    }
    
    @Test
    void testAuthenticate5() {
        assertThrows(AccessException.class, () -> {
            abstractAuthenticationManager.authenticate("");
        });
    }
    
    @Test
    void testAuthenticate6() throws AccessException {
        NacosUser nacosUser = new NacosUser();
        
        when(jwtTokenManager.parseToken(anyString())).thenReturn(nacosUser);
        NacosUser authenticate = abstractAuthenticationManager.authenticate("token");
        
        assertEquals(nacosUser, authenticate);
    }
    
    @Test
    void testAuthenticate7() throws AccessException {
        NacosUser nacosUser = new NacosUser();
        when(jwtTokenManager.parseToken(anyString())).thenReturn(nacosUser);
        
        MockHttpServletRequest mockHttpServletRequest = new MockHttpServletRequest();
        mockHttpServletRequest.addHeader(AuthConstants.AUTHORIZATION_HEADER,
            AuthConstants.TOKEN_PREFIX + "-token");
        NacosUser authenticate = abstractAuthenticationManager.authenticate(mockHttpServletRequest);
        
        assertEquals(nacosUser, authenticate);
    }
    
    @Test
    void testAuthenticate8() throws AccessException {
        NacosUser nacosUser = new NacosUser();
        when(jwtTokenManager.parseToken(anyString())).thenReturn(nacosUser);
        
        MockHttpServletRequest mockHttpServletRequest = new MockHttpServletRequest();
        mockHttpServletRequest.addHeader(AuthConstants.AUTHORIZATION_HEADER, "token");
        mockHttpServletRequest.addParameter(Constants.ACCESS_TOKEN, "token");
        NacosUser authenticate = abstractAuthenticationManager.authenticate(mockHttpServletRequest);
        
        assertEquals(nacosUser, authenticate);
    }
    
    @Test
    void testAuthenticate9() throws AccessException {
        NacosUserDetails nacosUserDetails = new NacosUserDetails(user);
        when(userDetailsService.loadUserByUsername(anyString())).thenReturn(nacosUserDetails);
        
        when(jwtTokenManager.createToken(anyString(), anyString())).thenReturn("token");
        MockHttpServletRequest mockHttpServletRequest = new MockHttpServletRequest();
        mockHttpServletRequest.addHeader(AuthConstants.AUTHORIZATION_HEADER, "token");
        mockHttpServletRequest.addParameter(AuthConstants.PARAM_USERNAME, "nacos");
        mockHttpServletRequest.addParameter(AuthConstants.PARAM_PASSWORD, "test");
        NacosUser authenticate = abstractAuthenticationManager.authenticate(mockHttpServletRequest);
        
        assertEquals("token", authenticate.getToken());
        assertEquals(user.getUsername(), authenticate.getUserName());
    }
    
    @Test
    void testAuthorize() {
        Permission permission = new Permission();
        NacosUser nacosUser = new NacosUser();
        when(roleService.hasPermission(nacosUser, permission)).thenReturn(false);
        
        assertThrows(AccessException.class, () -> {
            abstractAuthenticationManager.authorize(permission, nacosUser);
        });
    }
    
    @Test
    void testAuthorizeAllowsGlobalAdminUser() {
        Permission permission = new Permission();
        NacosUser nacosUser = new NacosUser("nacos");
        nacosUser.setGlobalAdmin(true);
        
        assertDoesNotThrow(() -> abstractAuthenticationManager.authorize(permission, nacosUser));
    }
    
    @Test
    void testAuthorizeAllowsGlobalAdminRole() {
        Permission permission = new Permission();
        NacosUser nacosUser = new NacosUser("nacos");
        when(roleService.hasGlobalAdminRole("nacos")).thenReturn(true);
        
        assertDoesNotThrow(() -> abstractAuthenticationManager.authorize(permission, nacosUser));
        verify(roleService).hasGlobalAdminRole("nacos");
    }
    
    @Test
    void testHasGlobalAdminRole() {
        when(roleService.hasGlobalAdminRole(anyString())).thenReturn(true);
        
        boolean hasGlobalAdminRole = abstractAuthenticationManager.hasGlobalAdminRole("nacos");
        
        assertTrue(hasGlobalAdminRole);
    }
    
    @Test
    void testHasGlobalAdminRole2() {
        when(roleService.hasGlobalAdminRole()).thenReturn(true);
        
        boolean hasGlobalAdminRole = abstractAuthenticationManager.hasGlobalAdminRole();
        
        assertTrue(hasGlobalAdminRole);
    }
    
    @Test
    void testHasGlobalAdminRole3() {
        NacosUser nacosUser = new NacosUser("nacos");
        nacosUser.setGlobalAdmin(true);
        
        boolean hasGlobalAdminRole = abstractAuthenticationManager.hasGlobalAdminRole(nacosUser);
        
        assertTrue(hasGlobalAdminRole);
    }
    
    @Test
    void testHasGlobalAdminRole4() {
        NacosUser nacosUser = new NacosUser("nacos");
        nacosUser.setGlobalAdmin(false);
        when(roleService.hasGlobalAdminRole(anyString())).thenReturn(true);
        boolean hasGlobalAdminRole = abstractAuthenticationManager.hasGlobalAdminRole(nacosUser);
        
        assertTrue(hasGlobalAdminRole);
    }
}
