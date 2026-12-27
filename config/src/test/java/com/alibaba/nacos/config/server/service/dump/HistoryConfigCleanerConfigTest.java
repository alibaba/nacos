/*
 * Copyright 1999-2024 Alibaba Group Holding Ltd.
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

package com.alibaba.nacos.config.server.service.dump;

import com.alibaba.nacos.common.event.ServerConfigChangeEvent;
import com.alibaba.nacos.common.notify.NotifyCenter;
import com.alibaba.nacos.sys.env.EnvUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.core.convert.ConversionFailedException;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import java.lang.reflect.Constructor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;

@ExtendWith(SpringExtension.class)
class HistoryConfigCleanerConfigTest {
    
    MockedStatic<EnvUtil> envUtilMockedStatic;
    
    @BeforeEach
    public void before() {
        envUtilMockedStatic = Mockito.mockStatic(EnvUtil.class);
    }
    
    @Test
    public void test() {
        envUtilMockedStatic.when(() -> EnvUtil.getProperty(anyString(), any(), anyString()))
            .thenReturn("test");
        HistoryConfigCleanerConfig historyConfigCleanerConfig =
            HistoryConfigCleanerConfig.getInstance();
        historyConfigCleanerConfig.getConfigFromEnv();
        assertEquals("test", historyConfigCleanerConfig.getActiveHistoryConfigCleaner());
        envUtilMockedStatic.when(() -> EnvUtil.getProperty(anyString(), any(), anyString()))
            .thenReturn(null);
        historyConfigCleanerConfig.getConfigFromEnv();
        assertEquals("nacos", historyConfigCleanerConfig.getActiveHistoryConfigCleaner());
    }
    
    @Test
    public void testSetActiveHistoryConfigCleaner() {
        HistoryConfigCleanerConfig historyConfigCleanerConfig =
            HistoryConfigCleanerConfig.getInstance();
        
        historyConfigCleanerConfig.setActiveHistoryConfigCleaner("custom");
        
        assertEquals("custom", historyConfigCleanerConfig.getActiveHistoryConfigCleaner());
    }
    
    @Test
    public void testHistoryConfigClearIntervalFromEnv() {
        HistoryConfigCleanerConfig historyConfigCleanerConfig =
            HistoryConfigCleanerConfig.getInstance();
        envUtilMockedStatic.when(
            () -> EnvUtil.getProperty(eq("nacos.config.history.clear.interval"), eq(Long.class),
                anyLong()))
            .thenReturn(30L);
        historyConfigCleanerConfig.getConfigFromEnv();
        assertEquals(30L, historyConfigCleanerConfig.getHistoryConfigClearInterval());
        
        envUtilMockedStatic.when(
            () -> EnvUtil.getProperty(eq("nacos.config.history.clear.interval"), eq(Long.class),
                anyLong()))
            .thenReturn(0L);
        historyConfigCleanerConfig.getConfigFromEnv();
        assertEquals(10L, historyConfigCleanerConfig.getHistoryConfigClearInterval());
        
        envUtilMockedStatic.when(
            () -> EnvUtil.getProperty(eq("nacos.config.history.clear.interval"), eq(Long.class),
                anyLong()))
            .thenReturn(-5L);
        historyConfigCleanerConfig.getConfigFromEnv();
        assertEquals(10L, historyConfigCleanerConfig.getHistoryConfigClearInterval());
        
        envUtilMockedStatic.when(
            () -> EnvUtil.getProperty(eq("nacos.config.history.clear.interval"), eq(Long.class),
                anyLong()))
            .thenReturn(null);
        historyConfigCleanerConfig.getConfigFromEnv();
        assertEquals(10L, historyConfigCleanerConfig.getHistoryConfigClearInterval());
    }
    
    @Test
    public void testSetHistoryConfigClearInterval() {
        HistoryConfigCleanerConfig historyConfigCleanerConfig =
            HistoryConfigCleanerConfig.getInstance();
        
        historyConfigCleanerConfig.setHistoryConfigClearInterval(25L);
        assertEquals(25L, historyConfigCleanerConfig.getHistoryConfigClearInterval());
        
        historyConfigCleanerConfig.setHistoryConfigClearInterval(0L);
        assertEquals(10L, historyConfigCleanerConfig.getHistoryConfigClearInterval());
    }
    
    @Test
    public void testReloadConversionFailureRetainsPreviousValues() {
        envUtilMockedStatic.close();
        ConfigurableEnvironment originalEnv = EnvUtil.getEnvironment();
        try {
            MockEnvironment environment = new MockEnvironment();
            environment.setProperty("nacos.config.history.clear.name", "nacos");
            environment.setProperty("nacos.config.history.clear.interval", "30");
            EnvUtil.setEnvironment(environment);
            
            HistoryConfigCleanerConfig config = HistoryConfigCleanerConfig.getInstance();
            config.onEvent(ServerConfigChangeEvent.newEvent());
            assertEquals("nacos", config.getActiveHistoryConfigCleaner());
            assertEquals(30L, config.getHistoryConfigClearInterval());
            
            environment.setProperty("nacos.config.history.clear.name", "newCleaner");
            environment.setProperty("nacos.config.history.clear.interval", "abc");
            assertThrows(ConversionFailedException.class, config::getConfigFromEnv);
            assertEquals("nacos", config.getActiveHistoryConfigCleaner());
            assertEquals(30L, config.getHistoryConfigClearInterval());
            
            config.onEvent(ServerConfigChangeEvent.newEvent());
            assertEquals("nacos", config.getActiveHistoryConfigCleaner());
            assertEquals(30L, config.getHistoryConfigClearInterval());
        } finally {
            EnvUtil.setEnvironment(originalEnv);
        }
    }
    
    @Test
    public void testInitialStartupWithInvalidIntervalFallsBackAndKeepsCustomCleaner()
        throws ReflectiveOperationException {
        envUtilMockedStatic.close();
        ConfigurableEnvironment originalEnv = EnvUtil.getEnvironment();
        try {
            MockEnvironment nonPositiveEnv = new MockEnvironment();
            nonPositiveEnv.setProperty("nacos.config.history.clear.name", "customCleaner");
            nonPositiveEnv.setProperty("nacos.config.history.clear.interval", "0");
            EnvUtil.setEnvironment(nonPositiveEnv);
            HistoryConfigCleanerConfig zeroIntervalConfig = newConfigInstance();
            try {
                assertEquals("customCleaner",
                    zeroIntervalConfig.getActiveHistoryConfigCleaner());
                assertEquals(10L, zeroIntervalConfig.getHistoryConfigClearInterval());
            } finally {
                NotifyCenter.deregisterSubscriber(zeroIntervalConfig);
            }
            
            MockEnvironment negativeEnv = new MockEnvironment();
            negativeEnv.setProperty("nacos.config.history.clear.name", "customCleaner");
            negativeEnv.setProperty("nacos.config.history.clear.interval", "-5");
            EnvUtil.setEnvironment(negativeEnv);
            HistoryConfigCleanerConfig negativeIntervalConfig = newConfigInstance();
            try {
                assertEquals("customCleaner",
                    negativeIntervalConfig.getActiveHistoryConfigCleaner());
                assertEquals(10L, negativeIntervalConfig.getHistoryConfigClearInterval());
            } finally {
                NotifyCenter.deregisterSubscriber(negativeIntervalConfig);
            }
            
            MockEnvironment nonNumericEnv = new MockEnvironment();
            nonNumericEnv.setProperty("nacos.config.history.clear.interval", "abc");
            EnvUtil.setEnvironment(nonNumericEnv);
            HistoryConfigCleanerConfig nonNumericIntervalConfig = newConfigInstance();
            try {
                assertEquals("nacos", nonNumericIntervalConfig.getActiveHistoryConfigCleaner());
                assertEquals(10L, nonNumericIntervalConfig.getHistoryConfigClearInterval());
            } finally {
                NotifyCenter.deregisterSubscriber(nonNumericIntervalConfig);
            }
        } finally {
            EnvUtil.setEnvironment(originalEnv);
        }
    }
    
    private HistoryConfigCleanerConfig newConfigInstance() throws ReflectiveOperationException {
        Constructor<HistoryConfigCleanerConfig> constructor =
            HistoryConfigCleanerConfig.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        return constructor.newInstance();
    }
    
    @AfterEach
    public void after() {
        HistoryConfigCleanerConfig.getInstance().setActiveHistoryConfigCleaner("nacos");
        HistoryConfigCleanerConfig.getInstance().setHistoryConfigClearInterval(10L);
        if (!envUtilMockedStatic.isClosed()) {
            envUtilMockedStatic.close();
        }
    }
    
}
