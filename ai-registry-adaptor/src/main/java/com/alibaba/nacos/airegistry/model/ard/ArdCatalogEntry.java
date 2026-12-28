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

package com.alibaba.nacos.airegistry.model.ard;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ARD catalog entry.
 *
 * @author nacos
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ArdCatalogEntry {
    
    private Object data;
    
    private List<Map<String, Object>> trustManifests;
    
    private Map<String, Object> publisher;
    
    private String digest;
    
    private String identifier;
    
    private String displayName;
    
    private String type;
    
    private String url;
    
    private String description;
    
    private List<String> tags = new ArrayList<>();
    
    private List<String> capabilities = new ArrayList<>();
    
    private List<String> representativeQueries;
    
    private String version;
    
    private String updatedAt;
    
    private Map<String, Object> metadata = new LinkedHashMap<>();
    
    private Map<String, Object> trustManifest;
    
    public String getIdentifier() {
        return identifier;
    }
    
    public void setIdentifier(String identifier) {
        this.identifier = identifier;
    }
    
    public String getDisplayName() {
        return displayName;
    }
    
    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }
    
    public String getType() {
        return type;
    }
    
    public void setType(String type) {
        this.type = type;
    }
    
    public String getUrl() {
        return url;
    }
    
    public void setUrl(String url) {
        this.url = url;
    }
    
    public String getDescription() {
        return description;
    }
    
    public void setDescription(String description) {
        this.description = description;
    }
    
    public List<String> getTags() {
        return tags;
    }
    
    public void setTags(List<String> tags) {
        this.tags = tags;
    }
    
    public List<String> getCapabilities() {
        return capabilities;
    }
    
    public void setCapabilities(List<String> capabilities) {
        this.capabilities = capabilities;
    }
    
    public List<String> getRepresentativeQueries() {
        return representativeQueries;
    }
    
    public void setRepresentativeQueries(List<String> representativeQueries) {
        this.representativeQueries = representativeQueries;
    }
    
    public String getVersion() {
        return version;
    }
    
    public void setVersion(String version) {
        this.version = version;
    }
    
    public String getUpdatedAt() {
        return updatedAt;
    }
    
    public void setUpdatedAt(String updatedAt) {
        this.updatedAt = updatedAt;
    }
    
    public Map<String, Object> getMetadata() {
        return metadata;
    }
    
    public void setMetadata(Map<String, Object> metadata) {
        this.metadata = metadata;
    }
    
    public Map<String, Object> getTrustManifest() {
        return trustManifest;
    }
    
    public void setTrustManifest(Map<String, Object> trustManifest) {
        this.trustManifest = trustManifest;
    }
    
    public Object getData() {
        return data;
    }
    
    public void setData(Object data) {
        this.data = data;
    }
    
    public List<Map<String, Object>> getTrustManifests() {
        return trustManifests;
    }
    
    public void setTrustManifests(List<Map<String, Object>> trustManifests) {
        this.trustManifests = trustManifests;
    }
    
    public Map<String, Object> getPublisher() {
        return publisher;
    }
    
    public void setPublisher(Map<String, Object> publisher) {
        this.publisher = publisher;
    }
    
    public String getDigest() {
        return digest;
    }
    
    public void setDigest(String digest) {
        this.digest = digest;
    }
}
