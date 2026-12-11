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

package com.alibaba.nacos.copilot.connection;

import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.common.utils.StringUtils;
import io.agentscope.core.model.transport.HttpTransportException;

/**
 * Builds sanitized descriptions for Copilot runtime failures.
 *
 * <p>AgentScope appends the raw upstream response body to the transport exception message, so
 * the message itself must never reach logs or console responses. The summary keeps only the
 * failure category and the HTTP status when one is available.
 *
 * @author nacos
 */
public final class CopilotFailureSummary {
    
    private static final String GENERIC_USER_MESSAGE =
        "请求失败，请稍后重试或联系管理员检查 Copilot 配置";
    
    private CopilotFailureSummary() {
    }
    
    /**
     * Describe a runtime failure without exposing messages that may carry upstream payloads.
     *
     * @param throwable failure
     * @return sanitized category such as {@code HTTP 401} or the exception type name
     */
    public static String describe(Throwable throwable) {
        if (throwable == null) {
            return "unknown failure";
        }
        for (Throwable current = throwable; current != null; current = current.getCause()) {
            if (current instanceof HttpTransportException) {
                Integer statusCode = ((HttpTransportException) current).getStatusCode();
                return statusCode == null ? "HTTP transport failure" : "HTTP " + statusCode;
            }
        }
        return throwable.getClass().getSimpleName();
    }
    
    /**
     * User-facing explanation. Locally produced configuration errors keep their message; every
     * other failure collapses to a generic request failure.
     *
     * @param throwable failure
     * @return explanation safe for the console
     */
    public static String userMessage(Throwable throwable) {
        if (throwable instanceof NacosException && StringUtils.isNotBlank(throwable.getMessage())) {
            return throwable.getMessage();
        }
        return GENERIC_USER_MESSAGE;
    }
}
