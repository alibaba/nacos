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

package com.alibaba.nacos.ai.service.skills.lifecycle.context;

import com.alibaba.nacos.common.utils.StringUtils;

/**
 * Candidate version extracted from an uploaded skill package or request parameter.
 *
 * @author nacos
 */
public final class SkillUploadVersionCandidate {
    
    private final String version;
    
    private final String source;
    
    private final String rawVersion;
    
    public SkillUploadVersionCandidate(String version, String source) {
        this(version, source, version);
    }
    
    private SkillUploadVersionCandidate(String version, String source, String rawVersion) {
        this.version = version;
        this.source = source;
        this.rawVersion = rawVersion;
    }
    
    /**
     * Create an invalid version candidate carrying the raw input for display/diagnostics.
     *
     * @param rawVersion raw version string
     * @param source     source description
     * @return invalid candidate
     */
    public static SkillUploadVersionCandidate invalid(String rawVersion, String source) {
        return new SkillUploadVersionCandidate(null, source, rawVersion);
    }
    
    /**
     * Create a normalized version candidate whose raw form was expanded to full semver.
     *
     * @param version    normalized version
     * @param source     source description
     * @param rawVersion original raw version
     * @return normalized candidate
     */
    public static SkillUploadVersionCandidate normalized(String version, String source,
        String rawVersion) {
        return new SkillUploadVersionCandidate(version, source, rawVersion);
    }
    
    /**
     * Create an empty candidate indicating no version was supplied.
     *
     * @return empty candidate
     */
    public static SkillUploadVersionCandidate empty() {
        return new SkillUploadVersionCandidate(null, "default", null);
    }
    
    public String getVersion() {
        return version;
    }
    
    public String getSource() {
        return source;
    }
    
    public String getRawVersion() {
        return rawVersion;
    }
    
    /**
     * Return whether this candidate carries a valid normalized version.
     *
     * @return true if valid
     */
    public boolean hasValidVersion() {
        return StringUtils.isNotBlank(version);
    }
    
    /**
     * Resolve the version string to display in precheck results.
     *
     * @param targetVersion fallback target version
     * @return display version
     */
    public String resolveDisplayVersion(String targetVersion) {
        if (StringUtils.isNotBlank(rawVersion)) {
            return rawVersion;
        }
        if (StringUtils.isNotBlank(version)) {
            return version;
        }
        return targetVersion;
    }
}
