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

package com.alibaba.nacos.ai.utils;

import com.alibaba.nacos.ai.constant.Constants;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.common.utils.JacksonUtils;
import com.alibaba.nacos.common.utils.StringUtils;
import com.fasterxml.jackson.core.type.TypeReference;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure helpers to manipulate the JSON payload stored in
 * {@code ai_resource_version.storage}.
 *
 * <p>This logic is independent of the storage backend (external JDBC vs embedded
 * Derby + Raft), so it lives here as a stateless utility instead of being
 * duplicated across {@code AiResourceVersionPersistServiceImpl} and
 * {@code EmbeddedAiResourceVersionPersistServiceImpl}.</p>
 */
public final class AiResourceVersionStorageJsonUtil {
    
    public static final String ARCHIVE_FORMAT = "archive";
    
    public static final String ARCHIVE_FILE = "archiveFile";
    
    private AiResourceVersionStorageJsonUtil() {
    }
    
    /**
     * Merge a new {@code contentMd5} into the existing {@code storage} JSON while preserving the
     * other entries (provider/scope/files/...). Returns a JSON string suitable for the
     * {@code storage} column.
     *
     * @param existingStorageJson current JSON value of the {@code storage} column; may be blank
     * @param contentMd5          MD5 to write under {@link Constants.Skills#STORAGE_KEY_CONTENT_MD5}
     * @return merged JSON string with the {@code contentMd5} entry set
     */
    public static String mergeContentMd5(String existingStorageJson, String contentMd5) {
        Map<String, Object> map;
        if (StringUtils.isBlank(existingStorageJson)) {
            map = new LinkedHashMap<>();
        } else {
            try {
                map = JacksonUtils.toObj(existingStorageJson,
                    new TypeReference<LinkedHashMap<String, Object>>() {
                    });
            } catch (Exception e) {
                map = new LinkedHashMap<>();
            }
        }
        map.put(Constants.Skills.STORAGE_KEY_CONTENT_MD5, contentMd5);
        return JacksonUtils.toJson(map);
    }
    
    /**
     * Read the persisted provider from a version storage descriptor.
     *
     * @param storageJson version storage descriptor
     * @return persisted provider
     * @throws NacosException when the descriptor is missing or invalid
     */
    public static String requireProvider(String storageJson) throws NacosException {
        Object provider = requireDescriptor(storageJson).get("provider");
        if (!(provider instanceof String) || StringUtils.isBlank((String) provider)) {
            throw invalidDescriptor("provider is missing");
        }
        return ((String) provider).trim();
    }
    
    /**
     * Resolve the provider from a version storage descriptor, using the given default for legacy
     * descriptors that do not contain a provider.
     *
     * @param storageJson version storage descriptor
     * @param defaultProvider provider for legacy descriptors
     * @return persisted provider, or the default provider when missing
     * @throws NacosException when the descriptor or provider value is invalid
     */
    public static String resolveProvider(String storageJson, String defaultProvider)
        throws NacosException {
        Map<String, Object> descriptor = requireDescriptor(storageJson);
        Object provider = descriptor.get("provider");
        if (provider == null || provider instanceof String
            && StringUtils.isBlank((String) provider)) {
            return defaultProvider;
        }
        if (!(provider instanceof String)) {
            throw invalidDescriptor("provider is invalid");
        }
        return ((String) provider).trim();
    }
    
    /**
     * Read the persisted file list from a version storage descriptor.
     *
     * @param storageJson version storage descriptor
     * @return persisted file paths
     * @throws NacosException when the descriptor is missing or invalid
     */
    public static List<String> requireFiles(String storageJson) throws NacosException {
        return resolveLogicalFiles(storageJson);
    }
    
    /**
     * Resolve the logical paths used for package contents and manifest indexing.
     */
    public static List<String> resolveLogicalFiles(String storageJson) throws NacosException {
        return logicalFiles(requireDescriptor(storageJson));
    }
    
    private static List<String> logicalFiles(Map<String, Object> descriptor) throws NacosException {
        Object files = descriptor.get("files");
        if (!(files instanceof List) || ((List<?>) files).isEmpty()) {
            throw invalidDescriptor("files are missing");
        }
        List<String> result = new ArrayList<>(((List<?>) files).size());
        for (Object file : (List<?>) files) {
            if (!(file instanceof String) || StringUtils.isBlank((String) file)) {
                throw invalidDescriptor("file path is invalid");
            }
            result.add((String) file);
        }
        return result;
    }
    
    /**
     * Resolve the objects to copy or delete without interpreting logical archive entries as keys.
     */
    public static List<String> resolvePhysicalStoragePaths(String storageJson)
        throws NacosException {
        Map<String, Object> descriptor = requireDescriptor(storageJson);
        if (isArchive(descriptor)) {
            return List.of(requireArchiveFile(descriptor));
        }
        return logicalFiles(descriptor);
    }
    
    /**
     * Only an explicit archive descriptor switches the historical per-file layout.
     */
    public static boolean hasArchive(String storageJson) throws NacosException {
        return StringUtils.isNotBlank(storageJson) && isArchive(requireDescriptor(storageJson));
    }
    
    /**
     * Test the format marker of an already parsed descriptor.
     */
    public static boolean isArchive(Map<String, Object> descriptor) {
        return ARCHIVE_FORMAT.equals(descriptor.get("format"));
    }
    
    /**
     * Require a single immutable bundle name, never a path supplied by a logical entry.
     */
    public static String requireArchiveFile(Map<String, Object> descriptor) throws NacosException {
        if (!(descriptor.get(ARCHIVE_FILE) instanceof String file)
            || !file.matches("bundle_[0-9a-f]{16}\\.zip")) {
            throw invalidDescriptor("archiveFile is missing or invalid");
        }
        return file;
    }
    
    /**
     * Older versions may reference a different physical version in the same namespace.
     */
    public static String resolveStorageVersion(Map<String, Object> descriptor, String version) {
        Object physical = descriptor.get("storageVersion");
        return physical instanceof String value && StringUtils.isNotBlank(value) ? value : version;
    }
    
    private static Map<String, Object> requireDescriptor(String storageJson)
        throws NacosException {
        if (StringUtils.isBlank(storageJson)) {
            throw invalidDescriptor("descriptor is missing");
        }
        try {
            Map<String, Object> result = JacksonUtils.toObj(storageJson,
                new TypeReference<LinkedHashMap<String, Object>>() {
                });
            if (result == null) {
                throw invalidDescriptor("descriptor is missing");
            }
            return result;
        } catch (NacosException e) {
            throw e;
        } catch (Exception e) {
            throw new NacosException(NacosException.SERVER_ERROR,
                "AI resource storage descriptor is invalid", e);
        }
    }
    
    private static NacosException invalidDescriptor(String reason) {
        return new NacosException(NacosException.SERVER_ERROR,
            "AI resource storage descriptor is invalid: " + reason);
    }
}
