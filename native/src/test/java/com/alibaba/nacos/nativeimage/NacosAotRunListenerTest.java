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

package com.alibaba.nacos.nativeimage;

import com.alibaba.nacos.NacosServerBasicApplication;
import com.alibaba.nacos.NacosServerWebApplication;
import com.alibaba.nacos.airegistry.NacosAiRegistry;
import com.alibaba.nacos.console.NacosConsole;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.aot.AotDetector;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.SpringApplicationRunListener;
import org.springframework.core.io.support.SpringFactoriesLoader;
import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertThrows;
import org.springframework.boot.bootstrap.DefaultBootstrapContext;
import org.springframework.boot.bootstrap.ConfigurableBootstrapContext;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.aot.AotApplicationContextInitializer;
import org.springframework.core.Ordered;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PropertiesLoaderUtils;

import java.util.Properties;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mockStatic;

/**
 * Verifies the Spring Boot run listener that selects generated AOT artifacts.
 */
class NacosAotRunListenerTest {
    
    @Test
    void shouldMapNacosApplicationSourcesToPhases() {
        assertEquals("core", NacosAotRunListener.phase(Set.of(NacosServerBasicApplication.class)));
        assertEquals("web", NacosAotRunListener.phase(Set.of(NacosServerWebApplication.class)));
        assertEquals("console", NacosAotRunListener.phase(Set.of(NacosConsole.class)));
        assertEquals("ai-registry", NacosAotRunListener.phase(Set.of(NacosAiRegistry.class)));
        assertNull(NacosAotRunListener.phase(Set.of("com.example.Application")));
    }
    
    @Test
    void shouldNotConfigureApplicationsWithoutGeneratedArtifacts() {
        SpringApplication application = new SpringApplication(NacosConsole.class);
        var initializers = application.getInitializers();
        var listeners = application.getListeners();
        try (MockedStatic<AotDetector> detector = mockStatic(AotDetector.class);
            MockedStatic<PropertiesLoaderUtils> loader = mockStatic(PropertiesLoaderUtils.class)) {
            detector.when(AotDetector::useGeneratedArtifacts).thenReturn(false);
            NacosAotRunListener listener = new NacosAotRunListener(application, new String[0]);
            ConfigurableBootstrapContext bootstrapContext = new DefaultBootstrapContext();
            listener.starting(bootstrapContext);
            listener.environmentPrepared(bootstrapContext, new StandardEnvironment());
            assertEquals(initializers, application.getInitializers());
            assertEquals(listeners, application.getListeners());
            loader.verifyNoInteractions();
        }
    }
    
    @Test
    void shouldConfigureTheMappedContextPhase() {
        SpringApplication application = new SpringApplication(NacosConsole.class);
        int listeners = application.getListeners().size();
        Properties index = new Properties();
        index.setProperty("console", GeneratedInitializer.class.getName());
        try (MockedStatic<AotDetector> detector = mockStatic(AotDetector.class);
            MockedStatic<PropertiesLoaderUtils> loader = mockStatic(PropertiesLoaderUtils.class)) {
            detector.when(AotDetector::useGeneratedArtifacts).thenReturn(true);
            loader.when(() -> PropertiesLoaderUtils.loadProperties(any(Resource.class)))
                .thenReturn(index);
            new NacosAotRunListener(application, new String[0]);
            assertTrue(application.getInitializers().stream()
                .anyMatch(AotApplicationContextInitializer.class::isInstance));
            assertEquals(listeners + 1, application.getListeners().size());
        }
    }
    
    @Test
    void shouldIgnoreUnknownSourcesEvenWhenGeneratedArtifactsAreEnabled() {
        SpringApplication application = new SpringApplication(Object.class);
        var initializers = application.getInitializers();
        var listeners = application.getListeners();
        try (MockedStatic<AotDetector> detector = mockStatic(AotDetector.class);
            MockedStatic<PropertiesLoaderUtils> loader = mockStatic(PropertiesLoaderUtils.class)) {
            detector.when(AotDetector::useGeneratedArtifacts).thenReturn(true);
            NacosAotRunListener listener = new NacosAotRunListener(application, new String[0]);
            listener.environmentPrepared(new DefaultBootstrapContext(), new StandardEnvironment());
            assertEquals(initializers, application.getInitializers());
            assertEquals(listeners, application.getListeners());
            loader.verifyNoInteractions();
        }
    }
    
    @Test
    void shouldRunAfterSpringEventPublication() {
        NacosAotRunListener listener =
            new NacosAotRunListener(new SpringApplication(), new String[0]);
        assertEquals(Ordered.LOWEST_PRECEDENCE, listener.getOrder());
    }
    
    @Test
    void shouldSelectArtifactsThroughSpringFactoriesBeforeStartupCallbacks() {
        SpringApplication application = new SpringApplication(NacosConsole.class);
        Properties index = new Properties();
        index.setProperty("console", GeneratedInitializer.class.getName());
        try (MockedStatic<AotDetector> detector = mockStatic(AotDetector.class);
            MockedStatic<PropertiesLoaderUtils> loader = mockStatic(PropertiesLoaderUtils.class)) {
            detector.when(AotDetector::useGeneratedArtifacts).thenReturn(true);
            loader.when(() -> PropertiesLoaderUtils.loadProperties(any(Resource.class)))
                .thenReturn(index);
            var factories = SpringFactoriesLoader.forDefaultResourceLocation().load(
                SpringApplicationRunListener.class,
                SpringFactoriesLoader.ArgumentResolver.of(SpringApplication.class, application)
                    .and(String[].class, new String[0]));
            assertTrue(factories.stream().anyMatch(NacosAotRunListener.class::isInstance));
            assertTrue(application.getInitializers().stream()
                .anyMatch(AotApplicationContextInitializer.class::isInstance));
        }
    }
    
    @Test
    void shouldRejectMissingArtifactsBeforeStartupCallbacks() {
        SpringApplication application = new SpringApplication(NacosConsole.class);
        try (MockedStatic<AotDetector> detector = mockStatic(AotDetector.class);
            MockedStatic<PropertiesLoaderUtils> loader = mockStatic(PropertiesLoaderUtils.class)) {
            detector.when(AotDetector::useGeneratedArtifacts).thenReturn(true);
            loader.when(() -> PropertiesLoaderUtils.loadProperties(any(Resource.class)))
                .thenThrow(new IOException("missing index"));
            IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> new NacosAotRunListener(application, new String[0]));
            assertTrue(exception.getMessage().contains("Missing Nacos AOT phase index"));
        }
    }
    
    public static class GeneratedInitializer
        implements
        ApplicationContextInitializer<org.springframework.context.support.GenericApplicationContext> {
        
        @Override
        public void initialize(
            org.springframework.context.support.GenericApplicationContext context) {
        }
    }
}
