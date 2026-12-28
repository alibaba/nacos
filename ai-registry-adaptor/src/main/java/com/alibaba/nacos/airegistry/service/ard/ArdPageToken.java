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

package com.alibaba.nacos.airegistry.service.ard;

import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.exception.api.NacosApiException;
import com.alibaba.nacos.api.model.v2.ErrorCode;
import com.alibaba.nacos.common.utils.JacksonUtils;
import com.alibaba.nacos.common.utils.StringUtils;
import com.fasterxml.jackson.databind.JsonNode;
import org.apache.commons.codec.digest.DigestUtils;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;

/** Protocol binding for a version-checked search cursor. Page size may change on continuation. */
record ArdPageToken(String operation, String namespace, String fingerprint) {
    
    private static final String VERSION = "ard-1.0";
    
    static ArdPageToken of(String operation, String namespace, Map<String, Object> conditions) {
        return new ArdPageToken(operation, namespace,
            DigestUtils.sha256Hex(JacksonUtils.toJson(conditions)));
    }
    
    String encode(String cursor) {
        if (cursor == null) {
            return null;
        }
        String json = JacksonUtils.toJson(Map.of("v", VERSION, "op", operation, "ns", namespace,
            "q", fingerprint, "c", cursor));
        return Base64.getUrlEncoder().withoutPadding()
            .encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }
    
    String decode(String token) throws NacosApiException {
        if (token == null) {
            return null;
        }
        JsonNode value;
        try {
            value = JacksonUtils.toObj(
                new String(Base64.getUrlDecoder().decode(token), StandardCharsets.UTF_8),
                JsonNode.class);
        } catch (RuntimeException e) {
            throw new NacosApiException(NacosException.INVALID_PARAM,
                ErrorCode.PARAMETER_VALIDATE_ERROR,
                e, "Invalid ARD page token");
        }
        if (value == null || !VERSION.equals(value.path("v").textValue())
            || !operation.equals(value.path("op").textValue())
            || !namespace.equals(value.path("ns").textValue())
            || !fingerprint.equals(value.path("q").textValue())
            || StringUtils.isBlank(value.path("c").textValue())) {
            throw new NacosApiException(NacosException.INVALID_PARAM,
                ErrorCode.PARAMETER_VALIDATE_ERROR,
                "Invalid ARD page token");
        }
        return value.path("c").textValue();
    }
}
