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

package com.alibaba.nacos.copilot.connection;

import com.alibaba.nacos.common.utils.StringUtils;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URISyntaxException;

/**
 * Checks the connection declaration contract at load and refresh time.
 *
 * <p>Only the declaration is checked: required fields and the syntactic shape of the declared
 * {@code baseUrl}. There is no DNS lookup, provider probe or client construction here, so saving
 * never waits on a provider. Disabled connections, missing credentials and unreachable providers
 * stay valid declarations and are handled at call time.
 *
 * @author nacos
 */
@Component
public class CopilotConnectionValidator {
    
    /**
     * Validate a connection without throwing.
     *
     * @param connection connection read from a configuration source
     * @return connection carrying the declaration-check result
     */
    public CopilotModelConnection validate(CopilotModelConnection connection) {
        // A reader may publish an invalid declaration with its own diagnostic; keep it
        // instead of replacing the reason with a generic validation failure.
        if (!connection.isConfigValid() && StringUtils.isNotBlank(connection.getInvalidReason())) {
            return connection;
        }
        if (StringUtils.isBlank(connection.getProviderId())) {
            return invalid(connection, "providerId is required");
        }
        if (StringUtils.isBlank(connection.getModel())) {
            return invalid(connection, "model is required");
        }
        if (StringUtils.isNotBlank(connection.getBaseUrl())) {
            String baseUrlError = validateBaseUrl(connection.getBaseUrl());
            if (baseUrlError != null) {
                return invalid(connection, baseUrlError);
            }
        }
        return connection.withConfigValidity(true, null);
    }
    
    private String validateBaseUrl(String baseUrl) {
        URI uri;
        try {
            uri = new URI(baseUrl);
        } catch (URISyntaxException e) {
            return "baseUrl is not a valid URI";
        }
        if (StringUtils.isBlank(uri.getScheme()) || StringUtils.isBlank(uri.getHost())) {
            return "baseUrl must contain a scheme and a host";
        }
        return null;
    }
    
    private CopilotModelConnection invalid(CopilotModelConnection connection, String reason) {
        return connection.withConfigValidity(false, reason);
    }
}
