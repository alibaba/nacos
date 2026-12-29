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
import com.alibaba.nacos.sys.env.EnvUtil;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.mock.env.MockEnvironment;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SkillArchiveCodecTest {
    
    @Test
    void rejectTruncatedMissingDuplicateOrUnsafeEntries() throws Exception {
        byte[] archive = archive("SKILL.md", "a.txt");
        List<String> files = List.of("SKILL.md", "a.txt");
        assertThrows(NacosException.class, () -> SkillArchiveCodec.decode(
            Arrays.copyOf(archive, archive.length - 1), files));
        assertThrows(NacosException.class,
            () -> SkillArchiveCodec.decode(archive, List.of("SKILL.md")));
        assertThrows(NacosException.class,
            () -> SkillArchiveCodec.decode(archive, List.of("SKILL.md", "b.txt")));
        assertThrows(NacosException.class,
            () -> SkillArchiveCodec.decode(archive, List.of("SKILL.md", "SKILL.md")));
        assertThrows(NacosException.class,
            () -> SkillArchiveCodec.decode(archive("a.txt", "SKILL.md"), files));
        assertThrows(NacosException.class, () -> SkillArchiveCodec.readMain(archive("a.txt")));
        assertThrows(NacosException.class,
            () -> SkillArchiveCodec.decode(archive("SKILL.md", "../a.txt"),
                List.of("SKILL.md", "../a.txt")));
        assertThrows(NacosException.class,
            () -> SkillArchiveCodec.encode(Map.of("a.txt", "missing main")));
    }
    
    @Test
    void configuredEntryLimitIncludesTheMainFile() throws Exception {
        ConfigurableEnvironment original = EnvUtil.getEnvironment();
        try {
            EnvUtil.setEnvironment(new MockEnvironment().withProperty(
                SkillZipParser.CONFIG_MAX_ZIP_ENTRIES, "1000"));
            Map<String, String> files = new LinkedHashMap<>();
            files.put("SKILL.md", "body");
            for (int count : List.of(50, 200, 1000)) {
                while (files.size() < count) {
                    files.put("assets/" + files.size() + ".txt", "");
                }
                byte[] archive = SkillArchiveCodec.encode(files);
                assertEquals(count,
                    SkillArchiveCodec.decode(archive, List.copyOf(files.keySet())).size());
            }
            files.put("assets/1000.txt", "");
            assertThrows(NacosException.class, () -> SkillArchiveCodec.encode(files));
        } finally {
            EnvUtil.setEnvironment(original);
        }
    }
    
    @Test
    void searchStopsAtFirstEntryAndFullReadBoundsExpansion() throws Exception {
        ConfigurableEnvironment original = EnvUtil.getEnvironment();
        try {
            EnvUtil.setEnvironment(new MockEnvironment().withProperty(
                SkillZipParser.CONFIG_MAX_UNCOMPRESSED_SIZE_MB, "1"));
            byte[] archive = archive("SKILL.md", "large.txt");
            assertArrayEquals("SKILL.md".getBytes(StandardCharsets.UTF_8),
                SkillArchiveCodec.readMain(archive));
            assertThrows(NacosException.class,
                () -> SkillArchiveCodec.decode(archive, List.of("SKILL.md", "large.txt")));
        } finally {
            EnvUtil.setEnvironment(original);
        }
    }
    
    private byte[] archive(String... names) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(bytes)) {
            for (String name : names) {
                out.putNextEntry(new ZipEntry(name));
                out.write("large.txt".equals(name) ? new byte[2 * 1024 * 1024]
                    : name.getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
        }
        return bytes.toByteArray();
    }
}
