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
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.alibaba.nacos.copilot.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

/**
 * Copilot auto-configuration entry point, loaded via {@code AutoConfiguration.imports}.
 *
 * <p>The {@link ComponentScan} ensures that all copilot components are properly registered as Spring beans
 * in all deployment modes, including standalone console mode where the default package scan does not cover
 * the copilot package.
 *
 * <p>Only the deployment type gates bean registration. {@code nacos.copilot.enabled} is
 * evaluated at runtime so disabling Copilot keeps the configuration endpoints and connection
 * table available for management instead of removing the beans.
 *
 * @author nacos
 */
@Configuration
@ConditionalOnExpression("'${nacos.deployment.type:merged}' != 'server'")
@ComponentScan(basePackages = "com.alibaba.nacos.copilot")
public class CopilotConfiguration {
}
