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
import com.alibaba.nacos.copilot.util.CopilotConnectionIdUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.bind.BindResult;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.PlaceholdersResolver;
import org.springframework.boot.context.properties.source.ConfigurationPropertyName;
import org.springframework.boot.context.properties.source.ConfigurationPropertySource;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.context.properties.source.IterableConfigurationPropertySource;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Reads model connections from {@code nacos.copilot.connections.<name>.*}.
 *
 * <p>Raw connection IDs are validated before property sources are adapted and scoped through
 * Spring's configuration-property view. Relaxed environment-variable and property-file
 * spellings and their precedence keep working. Each connection is bound separately, so a
 * malformed block is published as an unavailable connection with its diagnostic instead of
 * hiding the others or letting a lower-priority connection with the same name take over.
 *
 * <p>Connection IDs accept ASCII letters, digits, dashes and underscores, with at least one
 * letter or digit. Their canonical identity ignores case, dashes and underscores. Binding
 * still uses Spring's original connection prefix, not a normalized property path. Pure
 * environment declarations use the canonical segment, for example
 * {@code NACOS_COPILOT_CONNECTIONS_PRODQWEN_MODEL}. The {@code PROD_QWEN} spelling can override
 * a known file prefix but is not a general encoding of one path element. Connection values
 * are used verbatim.
 *
 * @author nacos
 */
@Component
public class DeploymentConfigProviderReader implements ProviderReader {
    
    /**
     * Priority of deployment connections. Legacy connections use 100.
     */
    public static final int ORDER = 10;
    
    static final String PREFIX = "nacos.copilot.connections.";
    
    private static final ConfigurationPropertyName PREFIX_NAME =
        ConfigurationPropertyName.of("nacos.copilot.connections");
    
    private static final int PREFIX_ELEMENTS = PREFIX_NAME.getNumberOfElements();
    
    private static final Logger LOGGER =
        LoggerFactory.getLogger(DeploymentConfigProviderReader.class);
    
    @Override
    public int order() {
        return ORDER;
    }
    
    @Override
    public List<CopilotModelConnection> read(ProviderReadContext context) {
        ConfigurableEnvironment environment = context.getDeployment();
        List<ConfigurationPropertySource> sources = scopedSources(environment);
        Binder binder = binder(sources, environment);
        List<CopilotModelConnection> result = new ArrayList<>();
        for (Map.Entry<String, ConfigurationPropertyName> entry : connectionNames(sources)
            .entrySet()) {
            String declared = entry.getValue()
                .getElement(PREFIX_ELEMENTS, ConfigurationPropertyName.Form.DASHED)
                .trim().toLowerCase(Locale.ROOT);
            try {
                BindResult<DeploymentConnectionDefinition> bound =
                    binder.bind(entry.getValue(),
                        Bindable.of(DeploymentConnectionDefinition.class));
                if (bound.isBound()) {
                    result.add(bound.get().toConnection(declared));
                }
            } catch (RuntimeException e) {
                String detail = StringUtils.isBlank(e.getMessage())
                    ? e.getClass().getSimpleName() : e.getMessage();
                LOGGER.warn("Failed to read Copilot connection [{}], marking it unavailable: {}",
                    entry.getKey(), detail);
                result.add(CopilotModelConnection.builder()
                    .name(declared)
                    .source(ConnectionSource.DEPLOYMENT)
                    .priority(ORDER)
                    .available(false)
                    .unavailableReason("Invalid connection declaration: " + detail)
                    .build());
            }
        }
        return result;
    }
    
    /**
     * Restrict each captured source to the connection prefix, keeping source order so Spring
     * still decides precedence within the deployment configuration.
     */
    private List<ConfigurationPropertySource> scopedSources(ConfigurableEnvironment environment) {
        List<ConfigurationPropertySource> scoped = new ArrayList<>();
        for (PropertySource<?> source : environment.getPropertySources()) {
            if (ConfigurationPropertySources.isAttachedConfigurationPropertySource(source)) {
                continue;
            }
            PropertySource<?> safe = source;
            if (source instanceof EnumerablePropertySource) {
                Map<String, Object> values = new LinkedHashMap<>();
                boolean systemEnvironment = source instanceof SystemEnvironmentPropertySource;
                for (String name : ((EnumerablePropertySource<?>) source).getPropertyNames()) {
                    // Spring sanitizes even Form.ORIGINAL, so validate raw IDs before adapting.
                    if (hasValidRawId(name, '.')
                        && (!systemEnvironment || hasValidRawId(name, '_'))) {
                        values.put(name, source.getProperty(name));
                    }
                }
                safe = systemEnvironment
                    ? new SystemEnvironmentPropertySource(source.getName(), values)
                    : new MapPropertySource(source.getName(), values);
            }
            for (ConfigurationPropertySource adapted : ConfigurationPropertySources.from(safe)) {
                scoped.add(adapted.filter(PREFIX_NAME::isAncestorOf));
            }
        }
        return scoped;
    }
    
    private boolean hasValidRawId(String name, char separator) {
        int start = 0;
        for (int i = 0; i < PREFIX_ELEMENTS; i++) {
            int boundary = name.indexOf(separator, start);
            if (boundary < 0) {
                return true;
            }
            start = boundary + 1;
        }
        ConfigurationPropertyName prefix =
            ConfigurationPropertyName.adapt(name.substring(0, start - 1), separator);
        if (!PREFIX_NAME.equals(prefix)) {
            return true;
        }
        int end = name.indexOf(separator, start);
        String rawId = end < 0 ? name.substring(start) : name.substring(start, end);
        return CopilotConnectionIdUtil.isValid(rawId);
    }
    
    /**
     * The binder only looks inside the scoped sources, while placeholders may reference any
     * captured deployment property.
     */
    private Binder binder(List<ConfigurationPropertySource> sources,
        ConfigurableEnvironment environment) {
        PlaceholdersResolver placeholders = value -> value instanceof String
            ? environment.resolveRequiredPlaceholders((String) value) : value;
        return new Binder(sources, placeholders);
    }
    
    /**
     * Map normalized connection names to the prefix each block is bound from.
     */
    private Map<String, ConfigurationPropertyName> connectionNames(
        List<ConfigurationPropertySource> sources) {
        Map<String, ConfigurationPropertyName> names = new LinkedHashMap<>();
        for (ConfigurationPropertySource source : sources) {
            if (!(source instanceof IterableConfigurationPropertySource)) {
                continue;
            }
            for (ConfigurationPropertyName name : (IterableConfigurationPropertySource) source) {
                if (!PREFIX_NAME.isAncestorOf(name)
                    || name.getNumberOfElements() <= PREFIX_ELEMENTS + 1) {
                    continue;
                }
                String original = name.getElement(PREFIX_ELEMENTS,
                    ConfigurationPropertyName.Form.ORIGINAL);
                if (!CopilotConnectionIdUtil.isValid(original)) {
                    continue;
                }
                String element = name.getElement(PREFIX_ELEMENTS,
                    ConfigurationPropertyName.Form.DASHED);
                names.putIfAbsent(CopilotConnectionIdUtil.normalize(original),
                    PREFIX_NAME.append(element));
            }
        }
        return names;
    }
}
