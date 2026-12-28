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

package com.alibaba.nacos.ai.service.skills.lifecycle.handler;

import com.alibaba.nacos.ai.service.resource.ResourceVersionInfo;
import com.alibaba.nacos.api.exception.NacosException;

/**
 * Narrow interface resolving which stored version should be read when admin callers query or
 * download a skill version.
 *
 * <p>Scoped to the Query/Read operation family so read-side services remain decoupled from write
 * handlers.</p>
 *
 * @author nacos
 */
public interface SkillReadVersionResolver {
    
    /**
     * Resolve the version identifier to read for an admin version detail or download request.
     *
     * @param requestedVersion requested version parameter, may be blank
     * @param versionInfo      current resource version metadata
     * @return resolved version identifier
     * @throws NacosException if resolution fails
     */
    String resolveReadVersion(String requestedVersion, ResourceVersionInfo versionInfo)
        throws NacosException;
}
