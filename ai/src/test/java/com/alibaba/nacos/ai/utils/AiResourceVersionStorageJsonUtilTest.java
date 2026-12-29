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

import com.alibaba.nacos.api.exception.NacosException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AiResourceVersionStorageJsonUtilTest {
    
    @Test
    void logicalFilesAndPhysicalObjectsAreDistinctOnlyForArchives() throws NacosException {
        String legacy = "{\"files\":[\"SKILL.md\",\"notes.txt\"]}";
        String archive = "{\"format\":\"archive\",\"archiveFile\":\"bundle_0123456789abcdef.zip\","
            + "\"files\":[\"SKILL.md\",\"notes.txt\"]}";
        List<String> files = List.of("SKILL.md", "notes.txt");
        assertEquals(files, AiResourceVersionStorageJsonUtil.resolvePhysicalStoragePaths(legacy));
        assertEquals(files, AiResourceVersionStorageJsonUtil.resolveLogicalFiles(archive));
        assertEquals(List.of("bundle_0123456789abcdef.zip"),
            AiResourceVersionStorageJsonUtil.resolvePhysicalStoragePaths(archive));
        assertThrows(NacosException.class,
            () -> AiResourceVersionStorageJsonUtil.resolvePhysicalStoragePaths(
                "{\"format\":\"archive\",\"files\":[\"SKILL.md\"]}"));
        assertThrows(NacosException.class,
            () -> AiResourceVersionStorageJsonUtil.resolvePhysicalStoragePaths(
                archive.replace("bundle_", "../bundle_")));
    }
    
    @Test
    void testResolveProviderShouldUseDefaultWhenMissing() throws NacosException {
        assertEquals("nacos_config", AiResourceVersionStorageJsonUtil.resolveProvider(
            "{\"scope\":\"public:test:v1\"}", "nacos_config"));
        assertEquals("nacos_config", AiResourceVersionStorageJsonUtil.resolveProvider(
            "{\"provider\":\"  \"}", "nacos_config"));
    }
    
    @Test
    void testResolveProviderShouldUsePersistedProvider() throws NacosException {
        assertEquals("external", AiResourceVersionStorageJsonUtil.resolveProvider(
            "{\"provider\":\" external \"}", "nacos_config"));
    }
    
    @Test
    void testResolveProviderShouldRejectInvalidDescriptor() {
        assertThrows(NacosException.class,
            () -> AiResourceVersionStorageJsonUtil.resolveProvider("{", "nacos_config"));
        assertThrows(NacosException.class, () -> AiResourceVersionStorageJsonUtil.resolveProvider(
            "{\"provider\":1}", "nacos_config"));
    }
}
