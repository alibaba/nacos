/*
 * Copyright 1999-2023 Alibaba Group Holding Ltd.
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

package com.alibaba.nacos.plugin.auth.impl.ldap;

import com.alibaba.nacos.common.utils.CollectionUtils;
import com.alibaba.nacos.core.utils.Loggers;
import com.alibaba.nacos.plugin.auth.impl.constant.AuthConstants;
import com.alibaba.nacos.plugin.auth.impl.persistence.RoleInfo;
import com.alibaba.nacos.plugin.auth.impl.persistence.User;
import com.alibaba.nacos.plugin.auth.impl.roles.NacosRoleService;
import com.alibaba.nacos.plugin.auth.impl.users.NacosUserDetails;
import com.alibaba.nacos.plugin.auth.impl.users.NacosUserService;
import com.alibaba.nacos.plugin.auth.impl.utils.PasswordEncoderUtil;
import org.apache.commons.lang3.StringUtils;
import org.springframework.ldap.core.LdapTemplate;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

import java.util.List;

/**
 * LDAP auth provider.
 *
 * @author zjw
 */
@Deprecated
public class LdapAuthenticationProvider implements AuthenticationProvider {
    
    private final NacosUserService userDetailsService;
    
    private final NacosRoleService nacosRoleService;
    
    private final LdapTemplateProvider ldapTemplateProvider;
    
    private final String filterPrefix;
    
    private final boolean caseSensitive;
    
    private final LdapAuthPluginConfigProvider configProvider;
    
    public LdapAuthenticationProvider(LdapTemplate ldapTemplate,
        NacosUserService userDetailsService,
        NacosRoleService nacosRoleService, String filterPrefix, boolean caseSensitive) {
        this(() -> ldapTemplate, userDetailsService, nacosRoleService, filterPrefix,
            caseSensitive);
    }
    
    public LdapAuthenticationProvider(LdapTemplateProvider ldapTemplateProvider,
        NacosUserService userDetailsService, NacosRoleService nacosRoleService,
        String filterPrefix, boolean caseSensitive) {
        this.ldapTemplateProvider = ldapTemplateProvider;
        this.nacosRoleService = nacosRoleService;
        this.userDetailsService = userDetailsService;
        this.filterPrefix = filterPrefix;
        this.caseSensitive = caseSensitive;
        this.configProvider = null;
    }
    
    public LdapAuthenticationProvider(LdapTemplateProvider ldapTemplateProvider,
        NacosUserService userDetailsService, NacosRoleService nacosRoleService,
        LdapAuthPluginConfigProvider configProvider) {
        this.ldapTemplateProvider = ldapTemplateProvider;
        this.nacosRoleService = nacosRoleService;
        this.userDetailsService = userDetailsService;
        this.filterPrefix = null;
        this.caseSensitive = true;
        this.configProvider = configProvider;
    }
    
    @Override
    public Authentication authenticate(Authentication authentication)
        throws AuthenticationException {
        String username = (String) authentication.getPrincipal();
        String password = (String) authentication.getCredentials();
        
        if (isAdmin(username)) {
            UserDetails userDetails = userDetailsService.loadUserByUsername(username);
            if (userDetails.isEnabled()
                && PasswordEncoderUtil.matches(password, userDetails.getPassword())) {
                return new UsernamePasswordAuthenticationToken(userDetails, password,
                    userDetails.getAuthorities());
            } else {
                return null;
            }
        }
        
        if (!isCaseSensitive()) {
            username = StringUtils.lowerCase(username);
        }
        
        try {
            if (!ldapLogin(username, password)) {
                return null;
            }
        } catch (Exception e) {
            Loggers.AUTH.error("[LDAP-LOGIN] failed", e);
            return null;
        }
        
        UserDetails userDetails;
        try {
            userDetails =
                userDetailsService.loadUserByUsername(AuthConstants.LDAP_PREFIX + username);
        } catch (UsernameNotFoundException exception) {
            userDetailsService.createUser(AuthConstants.LDAP_PREFIX + username,
                AuthConstants.LDAP_DEFAULT_ENCODED_PASSWORD, false);
            User user = new User();
            user.setUsername(AuthConstants.LDAP_PREFIX + username);
            user.setPassword(AuthConstants.LDAP_DEFAULT_ENCODED_PASSWORD);
            userDetails = new NacosUserDetails(user);
        }
        if (!userDetails.isEnabled()) {
            return null;
        }
        return new UsernamePasswordAuthenticationToken(userDetails, password,
            userDetails.getAuthorities());
    }
    
    private boolean isAdmin(String username) {
        List<RoleInfo> roleInfos = nacosRoleService.getRoles(username);
        if (CollectionUtils.isEmpty(roleInfos)) {
            return false;
        }
        for (RoleInfo roleinfo : roleInfos) {
            if (AuthConstants.GLOBAL_ADMIN_ROLE.equals(roleinfo.getRole())) {
                return true;
            }
        }
        return false;
    }
    
    private boolean ldapLogin(String username, String password) throws AuthenticationException {
        return ldapTemplateProvider.getLdapTemplate().authenticate("",
            "(" + getFilterPrefix() + "=" + username + ")", password);
    }
    
    private String getFilterPrefix() {
        LdapAuthPluginConfig config = getConfig();
        return config == null ? filterPrefix : config.getFilterPrefix();
    }
    
    private boolean isCaseSensitive() {
        LdapAuthPluginConfig config = getConfig();
        return config == null ? caseSensitive : config.isCaseSensitive();
    }
    
    private LdapAuthPluginConfig getConfig() {
        return configProvider == null ? null : configProvider.getConfig();
    }
    
    @Override
    public boolean supports(Class<?> aClass) {
        return aClass.equals(UsernamePasswordAuthenticationToken.class);
    }
    
}
