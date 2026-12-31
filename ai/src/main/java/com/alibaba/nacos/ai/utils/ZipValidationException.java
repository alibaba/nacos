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

package com.alibaba.nacos.ai.utils;

import com.alibaba.nacos.api.ai.model.skills.SkillUtils;
import com.alibaba.nacos.api.exception.api.NacosApiException;
import com.alibaba.nacos.api.exception.runtime.NacosRuntimeException;
import com.alibaba.nacos.api.model.v2.ErrorCode;

/**
 * A user-facing archive rule violation, distinct from ZIP decoding or internal errors.
 */
final class ZipValidationException extends NacosRuntimeException {
    
    private static final long serialVersionUID = 1L;
    
    private final String reason;
    
    ZipValidationException(String reason) {
        super(ErrorCode.PARAMETER_VALIDATE_ERROR.getCode(), reason);
        this.reason = reason;
    }
    
    static void validatePath(String path) {
        try {
            SkillUtils.validatePathSafety(path);
        } catch (SecurityException e) {
            throw new ZipValidationException(e.getMessage());
        }
    }
    
    NacosApiException asApiException() {
        return new NacosApiException(NacosApiException.INVALID_PARAM,
            ErrorCode.PARAMETER_VALIDATE_ERROR, this, reason);
    }
}
