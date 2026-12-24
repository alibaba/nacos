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

package com.alibaba.nacos.plugin.auth.impl.roles;

import com.alibaba.nacos.api.model.Page;
import com.alibaba.nacos.api.model.v2.Result;
import com.alibaba.nacos.common.utils.CollectionUtils;
import com.alibaba.nacos.common.utils.StringUtils;
import com.alibaba.nacos.plugin.auth.api.Permission;
import com.alibaba.nacos.plugin.auth.api.Resource;
import com.alibaba.nacos.plugin.auth.constant.Constants;
import com.alibaba.nacos.plugin.auth.constant.SignType;
import com.alibaba.nacos.plugin.auth.impl.constant.AuthConstants;
import com.alibaba.nacos.plugin.auth.impl.persistence.PermissionInfo;
import com.alibaba.nacos.plugin.auth.impl.persistence.RoleInfo;
import com.alibaba.nacos.plugin.auth.impl.users.NacosUser;

import java.util.List;
import java.util.Properties;
import java.util.regex.Pattern;

import static com.alibaba.nacos.api.common.Constants.DEFAULT_NAMESPACE_ID;

/**
 * Nacos abstract cached role service.
 *
 * @author xiweng.yy
 */
public abstract class AbstractCheckedRoleService extends AbstractCachedRoleService
    implements NacosRoleService {
    
    private static final int GLOBAL_ADMIN_LOOKUP_PAGE_SIZE = 100;
    
    private static final String ADMIN_CORE_RESOURCE_PREFIX = "/v3/admin/core";
    
    private volatile boolean hasGlobalAdminRole;
    
    @Override
    public boolean hasPermission(NacosUser nacosUser, Permission permission) {
        if (isUpdatePasswordPermission(permission)) {
            return true;
        }
        
        List<RoleInfo> roleInfoList = getRoles(nacosUser.getUserName());
        if (CollectionUtils.isEmpty(roleInfoList)) {
            return false;
        }
        
        // Global admin pass:
        for (RoleInfo roleInfo : roleInfoList) {
            if (AuthConstants.GLOBAL_ADMIN_ROLE.equals(roleInfo.getRole())) {
                nacosUser.setGlobalAdmin(true);
                return true;
            }
        }
        
        // Old global admin can pass resource 'console/':
        String resourceName = permission.getResource().getName();
        if (resourceName.startsWith(AuthConstants.CONSOLE_RESOURCE_NAME_PREFIX)) {
            return false;
        }
        
        // Admin core control-plane APIs are restricted to global administrators.
        if (resourceName.startsWith(ADMIN_CORE_RESOURCE_PREFIX)) {
            return false;
        }
        
        // For other roles, use a wildcard match that never interprets other regex meta chars.
        for (RoleInfo roleInfo : roleInfoList) {
            List<PermissionInfo> permissionInfoList = getPermissions(roleInfo.getRole());
            if (CollectionUtils.isEmpty(permissionInfoList)) {
                continue;
            }
            for (PermissionInfo permissionInfo : permissionInfoList) {
                String permissionResource = permissionInfo.getResource();
                if (permissionResource.startsWith(":")) {
                    permissionResource = DEFAULT_NAMESPACE_ID + permissionResource;
                }
                String permissionAction = permissionInfo.getAction();
                if (permissionAction.contains(permission.getAction())
                    && matchesResource(permissionResource,
                        joinResource(permission.getResource()))) {
                    return true;
                }
            }
        }
        return false;
    }
    
    /**
     * Match a resource against a permission pattern where only {@code *} is a wildcard.
     *
     * <p>All other characters are matched literally, so user supplied permission resources can
     * never inject regular expression constructs.</p>
     *
     * @param resourcePattern permission resource pattern
     * @param resource        request resource to check
     * @return {@code true} when the resource matches the pattern
     */
    static boolean matchesResource(String resourcePattern, String resource) {
        if (resourcePattern == null || resource == null) {
            return false;
        }
        String[] segments = resourcePattern.split("\\*", -1);
        StringBuilder regex = new StringBuilder("^");
        for (int i = 0; i < segments.length; i++) {
            if (i > 0) {
                regex.append(".*");
            }
            regex.append(Pattern.quote(segments[i]));
        }
        regex.append("$");
        return Pattern.matches(regex.toString(), resource);
    }
    
    @Override
    public Result<Boolean> isDuplicatePermission(String role, String resource, String action) {
        List<PermissionInfo> permissionInfos = getPermissions(role);
        if (CollectionUtils.isEmpty(permissionInfos)) {
            return Result.success(Boolean.FALSE);
        }
        for (PermissionInfo permissionInfo : permissionInfos) {
            boolean resourceMatch = StringUtils.equals(resource, permissionInfo.getResource());
            boolean actionMatch =
                StringUtils.equals(action, permissionInfo.getAction())
                    || "rw".equals(permissionInfo.getAction());
            if (resourceMatch && actionMatch) {
                return Result.success(Boolean.TRUE);
            }
        }
        return Result.success(Boolean.FALSE);
    }
    
    @Override
    public boolean hasGlobalAdminRole(String userName) {
        List<RoleInfo> roles = getRoles(userName);
        if (CollectionUtils.isEmpty(roles)) {
            return false;
        }
        return roles.stream()
            .anyMatch(roleInfo -> AuthConstants.GLOBAL_ADMIN_ROLE.equals(roleInfo.getRole()));
    }
    
    @Override
    public boolean hasGlobalAdminRole() {
        if (hasGlobalAdminRole) {
            return true;
        }
        boolean hasGlobalAdminRole = findGlobalAdminRole();
        this.hasGlobalAdminRole = hasGlobalAdminRole;
        return hasGlobalAdminRole;
    }
    
    /**
     * Look up whether any global administrator role binding exists with bounded page sizes.
     *
     * <p>The storage filter on {@code role} may be case-insensitive (for example under a
     * case-insensitive database collation), so every returned row is still compared with
     * {@link AuthConstants#GLOBAL_ADMIN_ROLE} exactly. The first lookup only asks for one row;
     * further pages are only read when the storage reports more matching rows.
     *
     * @return {@code true} if a role binding exactly named {@code ROLE_ADMIN} exists
     */
    private boolean findGlobalAdminRole() {
        Page<RoleInfo> firstPage = getRoles(StringUtils.EMPTY, AuthConstants.GLOBAL_ADMIN_ROLE,
            DEFAULT_PAGE_NO, 1);
        if (containsGlobalAdminRole(firstPage)) {
            return true;
        }
        if (firstPage == null || firstPage.getTotalCount() <= 1) {
            return false;
        }
        int pageNo = DEFAULT_PAGE_NO;
        int checkedCount = 0;
        while (checkedCount < firstPage.getTotalCount()) {
            Page<RoleInfo> page = getRoles(StringUtils.EMPTY, AuthConstants.GLOBAL_ADMIN_ROLE,
                pageNo, GLOBAL_ADMIN_LOOKUP_PAGE_SIZE);
            if (containsGlobalAdminRole(page)) {
                return true;
            }
            if (page == null || CollectionUtils.isEmpty(page.getPageItems())) {
                return false;
            }
            checkedCount += page.getPageItems().size();
            pageNo++;
        }
        return false;
    }
    
    private boolean containsGlobalAdminRole(Page<RoleInfo> page) {
        return page != null && CollectionUtils.isNotEmpty(page.getPageItems()) && page
            .getPageItems().stream()
            .anyMatch(roleInfo -> AuthConstants.GLOBAL_ADMIN_ROLE.equals(roleInfo.getRole()));
    }
    
    /**
     * Mark the local global-admin lookup cache after an administrator role is created.
     */
    protected void markGlobalAdminRolePresent() {
        hasGlobalAdminRole = true;
    }
    
    /**
     * Reject deletion or manual creation of system-reserved roles.
     *
     * @param role role name to check
     */
    protected void rejectReservedRole(String role) {
        if (AuthConstants.GLOBAL_ADMIN_ROLE.equals(role)) {
            throw new IllegalArgumentException(
                "role '" + AuthConstants.GLOBAL_ADMIN_ROLE + "' is not permitted to delete!");
        }
        if (AuthConstants.ANONYMOUS_ROLE.equals(role)) {
            throw new IllegalArgumentException(
                "role '" + AuthConstants.ANONYMOUS_ROLE + "' is reserved by the system");
        }
    }
    
    /**
     * If API is update user password, don't do permission check, because there is permission check in API logic.
     */
    private boolean isUpdatePasswordPermission(Permission permission) {
        Properties properties = permission.getResource().getProperties();
        return null != properties && properties.contains(AuthConstants.UPDATE_PASSWORD_ENTRY_POINT);
    }
    
    private String joinResource(Resource resource) {
        if (SignType.SPECIFIED.equals(resource.getType())) {
            return resource.getName();
        }
        StringBuilder result = new StringBuilder();
        String namespaceId = resource.getNamespaceId();
        if (StringUtils.isBlank(namespaceId)) {
            namespaceId = DEFAULT_NAMESPACE_ID;
        }
        
        result.append(namespaceId);
        String group = resource.getGroup();
        if (StringUtils.isBlank(group)) {
            result.append(Constants.Resource.SPLITTER).append('*');
        } else {
            result.append(Constants.Resource.SPLITTER).append(group);
        }
        String resourceName = resource.getName();
        if (StringUtils.isBlank(resourceName)) {
            result.append(Constants.Resource.SPLITTER).append(resource.getType().toLowerCase())
                .append("/*");
        } else {
            result.append(Constants.Resource.SPLITTER).append(resource.getType().toLowerCase())
                .append('/')
                .append(resourceName);
        }
        return result.toString();
    }
}
