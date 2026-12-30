/*
 * Copyright 1999-2022 Alibaba Group Holding Ltd.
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
import com.alibaba.nacos.common.utils.StringUtils;
import com.alibaba.nacos.core.utils.Loggers;
import com.alibaba.nacos.plugin.auth.api.Permission;
import com.alibaba.nacos.plugin.auth.exception.AccessException;
import com.alibaba.nacos.plugin.auth.impl.constant.AuthConstants;
import com.alibaba.nacos.plugin.auth.impl.roles.NacosRoleService;
import com.alibaba.nacos.plugin.auth.impl.token.TokenManagerDelegate;
import com.alibaba.nacos.plugin.auth.impl.users.NacosUser;
import com.alibaba.nacos.plugin.auth.impl.users.NacosUserDetails;
import com.alibaba.nacos.plugin.auth.impl.users.NacosUserService;
import com.alibaba.nacos.plugin.auth.impl.utils.PasswordEncoderUtil;
import com.alibaba.nacos.plugin.auth.impl.utils.PasswordFingerprintUtil;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/**
 * AbstractAuthenticationManager.
 *
 * @author Weizhan▪Yun
 * @date 2023/1/13 12:48
 */
public class AbstractAuthenticationManager implements IAuthenticationManager {
    
    static final String INVALID_TOKEN_MESSAGE = "token is invalid or has been revoked!";
    
    private static final long LEGACY_TOKEN_WARN_INTERVAL_MILLIS = TimeUnit.MINUTES.toMillis(10);
    
    private final AtomicLong lastLegacyTokenWarnMillis = new AtomicLong();
    
    private final LongAdder acceptedLegacyTokens = new LongAdder();
    
    protected NacosUserService userDetailsService;
    
    protected TokenManagerDelegate jwtTokenManager;
    
    protected NacosRoleService roleService;
    
    public AbstractAuthenticationManager(NacosUserService userDetailsService,
        TokenManagerDelegate jwtTokenManager,
        NacosRoleService roleService) {
        this.userDetailsService = userDetailsService;
        this.jwtTokenManager = jwtTokenManager;
        this.roleService = roleService;
    }
    
    @Override
    public NacosUser authenticate(String username, String rawPassword) throws AccessException {
        if (StringUtils.isBlank(username) || StringUtils.isBlank(rawPassword)) {
            throw new AccessException(AuthConstants.INVALID_CREDENTIALS_MESSAGE);
        }
        NacosUserDetails nacosUserDetails = null;
        try {
            nacosUserDetails =
                (NacosUserDetails) userDetailsService.loadUserByUsername(username);
        } catch (UsernameNotFoundException ignored) {
            throw new AccessException(AuthConstants.INVALID_CREDENTIALS_MESSAGE);
        }
        if (nacosUserDetails == null
            || !PasswordEncoderUtil.matches(rawPassword, nacosUserDetails.getPassword())) {
            throw new AccessException(AuthConstants.INVALID_CREDENTIALS_MESSAGE);
        }
        String token = jwtTokenManager.createToken(username,
            nacosUserDetails.getPasswordFingerprint());
        return new NacosUser(nacosUserDetails.getUsername(), token);
    }
    
    @Override
    public NacosUser authenticate(String token) throws AccessException {
        if (StringUtils.isBlank(token)) {
            throw new AccessException(AuthConstants.INVALID_CREDENTIALS_MESSAGE);
        }
        NacosUser user = jwtTokenManager.parseToken(token);
        validateTokenUser(user);
        return user;
    }
    
    @Override
    public NacosUser authenticate(HttpServletRequest httpServletRequest) throws AccessException {
        String token = resolveToken(httpServletRequest);
        
        NacosUser user;
        if (StringUtils.isNotBlank(token)) {
            user = authenticate(token);
        } else {
            String userName = httpServletRequest.getParameter(AuthConstants.PARAM_USERNAME);
            String password = httpServletRequest.getParameter(AuthConstants.PARAM_PASSWORD);
            user = authenticate(userName, password);
        }
        
        return user;
    }
    
    @Override
    public void authorize(Permission permission, NacosUser nacosUser) throws AccessException {
        if (Loggers.AUTH.isDebugEnabled()) {
            Loggers.AUTH.debug("auth permission: {}, nacosUser: {}", permission, nacosUser);
        }
        if (nacosUser.isGlobalAdmin()) {
            return;
        }
        if (hasGlobalAdminRole(nacosUser)) {
            return;
        }
        
        if (!roleService.hasPermission(nacosUser, permission)) {
            throw new AccessException("authorization failed!");
        }
    }
    
    /**
     * Check that the token subject still exists and that the token was issued for its current password.
     *
     * <p>The user is first looked up through the regular (possibly cached) user service. Only if the token does not
     * match the cached user, the user is reloaded once from the source of truth, so that a user created or a password
     * changed on another node within the user cache refresh interval does not reject a valid token. Roles and
     * permissions are not part of the token and keep being evaluated by {@link #authorize(Permission, NacosUser)}.
     *
     * <p>Tokens without a password fingerprint (issued by previous versions) are accepted while the user exists,
     * unless {@code token.fingerprint.required} is enabled.
     */
    private void validateTokenUser(NacosUser tokenUser) throws AccessException {
        String username = tokenUser.getUserName();
        if (StringUtils.isBlank(username)) {
            return;
        }
        String tokenFingerprint = tokenUser.getPasswordFingerprint();
        boolean legacyToken = StringUtils.isBlank(tokenFingerprint);
        if (legacyToken && jwtTokenManager.isTokenFingerprintRequired()) {
            throw new AccessException(INVALID_TOKEN_MESSAGE);
        }
        if (!isTokenIssuedForCurrentUser(findTokenUser(username, false), tokenFingerprint,
            legacyToken)
            && !isTokenIssuedForCurrentUser(findTokenUser(username, true), tokenFingerprint,
                legacyToken)) {
            throw new AccessException(INVALID_TOKEN_MESSAGE);
        }
        if (legacyToken) {
            warnLegacyTokenAccepted();
        }
    }
    
    private UserDetails findTokenUser(String username, boolean reload) {
        try {
            return reload ? userDetailsService.reloadUserByUsername(username)
                : userDetailsService.loadUserByUsername(username);
        } catch (UsernameNotFoundException ignored) {
            return null;
        }
    }
    
    private static boolean isTokenIssuedForCurrentUser(UserDetails currentUser,
        String tokenFingerprint, boolean legacyToken) {
        if (currentUser == null) {
            return false;
        }
        if (legacyToken) {
            return true;
        }
        String currentFingerprint = currentUser instanceof NacosUserDetails
            ? ((NacosUserDetails) currentUser).getPasswordFingerprint()
            : PasswordFingerprintUtil.fingerprint(currentUser.getPassword());
        return PasswordFingerprintUtil.matches(currentFingerprint, tokenFingerprint);
    }
    
    private void warnLegacyTokenAccepted() {
        acceptedLegacyTokens.increment();
        long now = System.currentTimeMillis();
        long last = lastLegacyTokenWarnMillis.get();
        if (now - last >= LEGACY_TOKEN_WARN_INTERVAL_MILLIS
            && lastLegacyTokenWarnMillis.compareAndSet(last, now)) {
            Loggers.AUTH.warn(
                "[AUTH] Accepted {} token(s) without password fingerprint in the last {} "
                    + "minutes. Such tokens are issued by previous Nacos versions and are not revoked by "
                    + "password changes. Set nacos.plugin.auth.nacos.token.fingerprint.required=true after "
                    + "all servers are upgraded and one token lifetime has passed.",
                acceptedLegacyTokens.sumThenReset(),
                TimeUnit.MILLISECONDS.toMinutes(LEGACY_TOKEN_WARN_INTERVAL_MILLIS));
        }
    }
    
    private String resolveToken(HttpServletRequest request) {
        String bearerToken = request.getHeader(AuthConstants.AUTHORIZATION_HEADER);
        if (StringUtils.isNotBlank(bearerToken)
            && bearerToken.startsWith(AuthConstants.TOKEN_PREFIX)) {
            return bearerToken.substring(AuthConstants.TOKEN_PREFIX.length());
        }
        bearerToken = request.getParameter(Constants.ACCESS_TOKEN);
        
        return bearerToken;
    }
    
    @Override
    public boolean hasGlobalAdminRole(String username) {
        return roleService.hasGlobalAdminRole(username);
    }
    
    @Override
    public boolean hasGlobalAdminRole() {
        return roleService.hasGlobalAdminRole();
    }
    
    @Override
    public boolean hasGlobalAdminRole(NacosUser nacosUser) {
        if (nacosUser.isGlobalAdmin()) {
            return true;
        }
        nacosUser.setGlobalAdmin(hasGlobalAdminRole(nacosUser.getUserName()));
        return nacosUser.isGlobalAdmin();
    }
}
