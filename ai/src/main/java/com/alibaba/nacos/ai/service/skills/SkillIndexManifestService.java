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

package com.alibaba.nacos.ai.service.skills;

import com.alibaba.nacos.ai.model.skills.SkillIndexManifest;
import com.alibaba.nacos.ai.service.SyncEffectService;
import com.alibaba.nacos.api.ai.model.NacosAiConfigKeyCodec;
import com.alibaba.nacos.api.ai.model.skills.SkillUtils;
import com.alibaba.nacos.api.config.ConfigType;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.common.utils.JacksonUtils;
import com.alibaba.nacos.common.utils.StringUtils;
import com.alibaba.nacos.config.server.exception.ConfigAlreadyExistsException;
import com.alibaba.nacos.config.server.model.ConfigRequestInfo;
import com.alibaba.nacos.config.server.model.form.ConfigForm;
import com.alibaba.nacos.config.server.service.ConfigOperationService;
import com.alibaba.nacos.config.server.service.query.ConfigQueryChainService;
import com.alibaba.nacos.config.server.service.query.model.ConfigQueryChainRequest;
import com.alibaba.nacos.config.server.service.query.model.ConfigQueryChainResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.alibaba.nacos.ai.model.skills.SkillIndexManifest.LABEL_LATEST;

/**
 * Service for reading, writing, and deleting skill index manifest in Nacos Config.
 *
 * <p>The canonical manifest coordinate is group={@code skill_{name}},
 * dataId={@code skill_index.json}. The Nacos Config physical key mapping applies a SHA-256
 * fallback when a coordinate exceeds its storage limit. The manifest serves as the single source
 * of truth for client-side skill discovery.</p>
 *
 * @author nacos
 */
@Service
public class SkillIndexManifestService {
    
    private static final Logger LOGGER = LoggerFactory.getLogger(SkillIndexManifestService.class);
    
    private static final int WARN_SIZE_BYTES = 64 * 1024;
    
    private final ConfigQueryChainService configQueryChainService;
    
    private final ConfigOperationService configOperationService;
    
    private final SyncEffectService syncEffectService;
    
    private final SkillModelExtension modelExtension;
    
    private final SkillRuntimeQueryExtension runtimeQueryExtension;
    
    public SkillIndexManifestService(ConfigQueryChainService configQueryChainService,
        ConfigOperationService configOperationService, SyncEffectService syncEffectService) {
        this(configQueryChainService, configOperationService, syncEffectService,
            SkillModelExtension.DEFAULT, SkillRuntimeQueryExtension.NOOP);
    }
    
    @Autowired
    public SkillIndexManifestService(ConfigQueryChainService configQueryChainService,
        ConfigOperationService configOperationService, SyncEffectService syncEffectService,
        ObjectProvider<SkillModelExtension> modelExtensionProvider,
        ObjectProvider<SkillRuntimeQueryExtension> runtimeQueryExtensionProvider) {
        this(configQueryChainService, configOperationService, syncEffectService,
            modelExtensionProvider == null ? SkillModelExtension.DEFAULT
                : modelExtensionProvider.getIfAvailable(() -> SkillModelExtension.DEFAULT),
            runtimeQueryExtensionProvider == null ? SkillRuntimeQueryExtension.NOOP
                : runtimeQueryExtensionProvider
                    .getIfAvailable(() -> SkillRuntimeQueryExtension.NOOP));
    }
    
    public SkillIndexManifestService(ConfigQueryChainService configQueryChainService,
        ConfigOperationService configOperationService, SyncEffectService syncEffectService,
        SkillModelExtension modelExtension,
        SkillRuntimeQueryExtension runtimeQueryExtension) {
        this.configQueryChainService = configQueryChainService;
        this.configOperationService = configOperationService;
        this.syncEffectService = syncEffectService;
        this.modelExtension =
            modelExtension != null ? modelExtension : SkillModelExtension.DEFAULT;
        this.runtimeQueryExtension = runtimeQueryExtension != null ? runtimeQueryExtension
            : SkillRuntimeQueryExtension.NOOP;
    }
    
    /**
     * Query manifest from server-side config cache.
     *
     * @param namespaceId namespace ID
     * @param skillName   skill name
     * @return manifest object, or null if config not found
     */
    public SkillIndexManifest query(String namespaceId, String skillName) {
        try {
            ConfigQueryChainRequest request = ConfigQueryChainRequest.buildConfigQueryChainRequest(
                SkillUtils.SKILL_INDEX_DATA_ID, physicalGroup(skillName), namespaceId);
            ConfigQueryChainResponse response = configQueryChainService.handle(request);
            if (response.getStatus() == ConfigQueryChainResponse.ConfigQueryStatus.CONFIG_NOT_FOUND
                || response.getContent() == null) {
                return null;
            }
            return JacksonUtils.toObj(response.getContent(), modelExtension.manifestClass());
        } catch (Exception e) {
            LOGGER.warn("Failed to query skill index manifest for {}: {}", skillName,
                e.getMessage());
            return null;
        }
    }
    
    /**
     * Get existing manifest or create a new empty one with initialized maps.
     *
     * @param namespaceId namespace ID
     * @param skillName   skill name
     * @return initialized manifest
     */
    public SkillIndexManifest loadForUpdate(String namespaceId, String skillName) {
        SkillIndexManifest manifest = query(namespaceId, skillName);
        if (manifest == null) {
            manifest = modelExtension.createManifest();
        }
        if (manifest.getLabels() == null) {
            manifest.setLabels(new HashMap<>(4));
        }
        if (manifest.getVersions() == null) {
            manifest.setVersions(new HashMap<>(4));
        }
        return manifest;
    }
    
    /**
     * Write manifest to Nacos Config. Creates if not exists, updates if already exists.
     *
     * @param namespaceId namespace ID
     * @param skillName   skill name
     * @param manifest    manifest payload
     * @throws NacosException if publish fails
     */
    public void write(String namespaceId, String skillName, SkillIndexManifest manifest)
        throws NacosException {
        long startTimeStamp = System.currentTimeMillis();
        ConfigForm form = new ConfigForm();
        form.setDataId(SkillUtils.SKILL_INDEX_DATA_ID);
        form.setGroup(physicalGroup(skillName));
        form.setNamespaceId(namespaceId);
        compactManifestFiles(manifest);
        String content = JacksonUtils.toJson(manifest);
        int contentBytes = content.getBytes(StandardCharsets.UTF_8).length;
        if (contentBytes >= WARN_SIZE_BYTES) {
            LOGGER.warn("Skill index manifest for {} is large: {} bytes", skillName,
                contentBytes);
        }
        form.setContent(content);
        form.setSrcUser("nacos");
        form.setType(ConfigType.JSON.getType());
        ConfigRequestInfo requestInfo = new ConfigRequestInfo();
        try {
            configOperationService.publishConfig(form, requestInfo, null);
        } catch (ConfigAlreadyExistsException alreadyExists) {
            requestInfo.setUpdateForExist(Boolean.TRUE);
            configOperationService.publishConfig(form, requestInfo, null);
        }
        if (syncEffectService != null) {
            syncEffectService.toSync(form, startTimeStamp);
        }
    }
    
    /**
     * Delete manifest from Nacos Config.
     *
     * @param namespaceId namespace ID
     * @param skillName   skill name
     * @throws NacosException if delete fails
     */
    public void delete(String namespaceId, String skillName) throws NacosException {
        configOperationService.deleteConfig(SkillUtils.SKILL_INDEX_DATA_ID,
            physicalGroup(skillName), namespaceId, null, null, "nacos", null);
    }
    
    private static void compactManifestFiles(SkillIndexManifest manifest) {
        if (manifest == null || manifest.getVersions() == null) {
            return;
        }
        Map<String, List<String>> versions = new HashMap<>(manifest.getVersions().size());
        for (Map.Entry<String, List<String>> entry : manifest.getVersions().entrySet()) {
            List<String> files = entry.getValue();
            versions.put(entry.getKey(),
                files != null && !files.isEmpty() ? SkillIndexManifest.PRESENT_FILES : files);
        }
        manifest.setVersions(versions);
    }
    
    private static String physicalGroup(String skillName) {
        return NacosAiConfigKeyCodec.toPhysicalGroup(SkillUtils.buildSkillGroup(skillName),
            SkillUtils.SKILL_GROUP_PREFIX);
    }
    
    /**
     * Resolve version from manifest using active runtime query extensions before falling back to
     * standard formal version/label resolution.
     *
     * @param manifest the manifest to resolve from
     * @param version  explicit version (may be blank)
     * @param label    label to look up (defaults to "latest" if blank)
     * @return resolved version string, or null if not found
     */
    public String resolveVersionFromManifest(SkillIndexManifest manifest, String version,
        String label) {
        if (manifest == null) {
            return null;
        }
        if (StringUtils.isBlank(version)) {
            String extResolved =
                runtimeQueryExtension.resolveManifestVersion(manifest, version, label);
            if (StringUtils.isNotBlank(extResolved)) {
                return extResolved;
            }
        }
        return resolveVersion(manifest, version, label);
    }
    
    /**
     * Resolve version from manifest: explicit version > label lookup > latest label.
     *
     * @param manifest the manifest to resolve from
     * @param version  explicit version (may be blank)
     * @param label    label to look up (defaults to "latest" if blank)
     * @return resolved version string, or null if not found
     */
    public static String resolveVersion(SkillIndexManifest manifest, String version, String label) {
        if (manifest == null) {
            return null;
        }
        if (StringUtils.isNotBlank(version)) {
            return manifest.getVersions() != null && manifest.getVersions().containsKey(version)
                ? version : null;
        }
        String labelKey = StringUtils.isNotBlank(label) ? label : LABEL_LATEST;
        if (manifest.getLabels() != null) {
            String v = manifest.getLabels().get(labelKey);
            if (StringUtils.isNotBlank(v) && manifest.getVersions() != null
                && manifest.getVersions().containsKey(v)) {
                return v;
            }
        }
        return null;
    }
}
