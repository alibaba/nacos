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

import com.alibaba.nacos.api.utils.StringUtils;
import com.alibaba.nacos.core.config.AbstractDynamicConfig;
import com.alibaba.nacos.sys.env.EnvUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The type History config cleaner config.
 * @author Sunrisea
 */
public class HistoryConfigCleanerConfig extends AbstractDynamicConfig {
    
    private static final Logger LOGGER = LoggerFactory.getLogger(HistoryConfigCleanerConfig.class);
    
    private static final String HISTORY_CONFIG_CLEANER = "historyConfigCleaner";
    
    private static final String HISTORY_CLEAR_NAME_KEY = "nacos.config.history.clear.name";
    
    private static final String DEFAULT_HISTORY_CONFIG_CLEANER = "nacos";
    
    private static final String HISTORY_CLEAR_INTERVAL_KEY = "nacos.config.history.clear.interval";
    
    private static final long DEFAULT_HISTORY_CLEAR_INTERVAL_IN_MINUTE = 10L;
    
    private static final HistoryConfigCleanerConfig INSTANCE = new HistoryConfigCleanerConfig();
    
    private String activeHistoryConfigCleaner = DEFAULT_HISTORY_CONFIG_CLEANER;
    
    private long historyConfigClearInterval = DEFAULT_HISTORY_CLEAR_INTERVAL_IN_MINUTE;
    
    private HistoryConfigCleanerConfig() {
        super(HISTORY_CONFIG_CLEANER);
        resetConfig();
    }
    
    /**
     * Gets instance.
     *
     * @return the instance
     */
    public static HistoryConfigCleanerConfig getInstance() {
        return INSTANCE;
    }
    
    @Override
    protected void getConfigFromEnv() {
        String cleaner = EnvUtil.getProperty(HISTORY_CLEAR_NAME_KEY, String.class,
            DEFAULT_HISTORY_CONFIG_CLEANER);
        if (StringUtils.isBlank(cleaner)) {
            cleaner = DEFAULT_HISTORY_CONFIG_CLEANER;
        }
        Long interval = EnvUtil.getProperty(HISTORY_CLEAR_INTERVAL_KEY, Long.class,
            DEFAULT_HISTORY_CLEAR_INTERVAL_IN_MINUTE);
        long resolvedInterval;
        if (interval == null) {
            resolvedInterval = DEFAULT_HISTORY_CLEAR_INTERVAL_IN_MINUTE;
        } else if (interval <= 0) {
            LOGGER.warn(
                "Invalid {} value: {}, must be greater than 0, fallback to default {} minutes",
                HISTORY_CLEAR_INTERVAL_KEY, interval, DEFAULT_HISTORY_CLEAR_INTERVAL_IN_MINUTE);
            resolvedInterval = DEFAULT_HISTORY_CLEAR_INTERVAL_IN_MINUTE;
        } else {
            resolvedInterval = interval;
        }
        this.activeHistoryConfigCleaner = cleaner;
        this.historyConfigClearInterval = resolvedInterval;
    }
    
    /**
     * Gets active history config cleaner.
     *
     * @return the active history config cleaner
     */
    public String getActiveHistoryConfigCleaner() {
        return activeHistoryConfigCleaner;
    }
    
    /**
     * Sets active history config cleaner.
     *
     * @param activeHistoryConfigCleaner the active history config cleaner
     */
    public void setActiveHistoryConfigCleaner(String activeHistoryConfigCleaner) {
        this.activeHistoryConfigCleaner = activeHistoryConfigCleaner;
    }
    
    /**
     * Gets history config clear interval in minutes.
     *
     * @return the history config clear interval in minutes
     */
    public long getHistoryConfigClearInterval() {
        return historyConfigClearInterval;
    }
    
    /**
     * Sets history config clear interval in minutes.
     *
     * @param historyConfigClearInterval the history config clear interval in minutes
     */
    public void setHistoryConfigClearInterval(long historyConfigClearInterval) {
        if (historyConfigClearInterval <= 0) {
            LOGGER.warn(
                "Invalid {} value: {}, must be greater than 0, fallback to default {} minutes",
                HISTORY_CLEAR_INTERVAL_KEY, historyConfigClearInterval,
                DEFAULT_HISTORY_CLEAR_INTERVAL_IN_MINUTE);
            this.historyConfigClearInterval = DEFAULT_HISTORY_CLEAR_INTERVAL_IN_MINUTE;
        } else {
            this.historyConfigClearInterval = historyConfigClearInterval;
        }
    }
    
    @Override
    protected String printConfig() {
        return "activeHistoryConfigCleaner{ " + "activeHistoryConfigCleaner="
            + activeHistoryConfigCleaner + ", historyConfigClearInterval="
            + historyConfigClearInterval + "}";
    }
}
