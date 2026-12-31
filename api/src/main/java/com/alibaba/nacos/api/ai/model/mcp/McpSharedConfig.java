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

package com.alibaba.nacos.api.ai.model.mcp;

/**
 * Business configuration shared by tools of one MCP server version.
 * Consumers with access to the server definition can read the original text.
 */
public class McpSharedConfig {
    
    private String format;
    
    private String content;
    
    /**
     * Get the syntax used to read the shared settings.
     *
     * @return the document format, {@code json} or {@code yaml}
     */
    public String getFormat() {
        return format;
    }
    
    /**
     * Select the syntax for the shared settings.
     *
     * @param format the document format, {@code json} or {@code yaml}
     */
    public void setFormat(String format) {
        this.format = format;
    }
    
    /**
     * Get the settings as entered, including whitespace and comments.
     *
     * @return the original configuration text
     */
    public String getContent() {
        return content;
    }
    
    /**
     * Set the configuration text for this version.
     *
     * @param content one object or mapping, or an empty string to clear the configuration
     */
    public void setContent(String content) {
        this.content = content;
    }
}
