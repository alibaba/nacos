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

package com.alibaba.nacos.ai.param;

import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.common.paramcheck.ParamInfo;
import com.alibaba.nacos.core.paramcheck.AbstractHttpParamExtractor;
import jakarta.servlet.http.HttpServletRequest;

import java.util.Collections;
import java.util.List;

/**
 * Param extractor for the single-Skill metadata info endpoint.
 *
 * <p>Only the canonical {@code skillName} parameter participates in parameter checking. The
 * legacy {@code name} and {@code skillCard} parameters used by other Skill endpoints are ignored,
 * so an extra parameter cannot override which Skill is validated.</p>
 *
 * @author nacos
 */
public class SkillInfoHttpParamExtractor extends AbstractHttpParamExtractor {
    
    private static final String SKILL_NAME_PARAM = "skillName";
    
    @Override
    public List<ParamInfo> extractParam(HttpServletRequest request) throws NacosException {
        ParamInfo paramInfo = new ParamInfo();
        paramInfo.setNamespaceId(request.getParameter("namespaceId"));
        paramInfo.setSkillName(request.getParameter(SKILL_NAME_PARAM));
        return Collections.singletonList(paramInfo);
    }
}
