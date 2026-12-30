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

import com.alibaba.nacos.api.ai.model.skills.SkillUtils;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.common.utils.StringUtils;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Internal bundles preserve normalized storage content, including Base64 text.
 */
public enum AiResourceArchiveCodec {
    
    SKILL("SKILL.md"),
    AGENT_SPEC("manifest.json");
    
    private final String main;
    
    // Persisted bundles must remain readable and publishable after upload settings change.
    private static final int MAX_ENTRIES = 2048;
    
    // Includes Base64 expansion of binary resources in the stored representation.
    private static final long MAX_EXPANDED_BYTES = 128L * 1024 * 1024;
    
    AiResourceArchiveCodec(String main) {
        this.main = main;
    }
    
    /**
     * Pack normalized files in descriptor order, with main entry first.
     */
    public byte[] encode(Map<String, String> files) throws NacosException {
        if (StringUtils.isBlank(files.get(main))) {
            throw invalidArchive("missing main entry");
        }
        if (files.size() > MAX_ENTRIES) {
            throw new NacosException(NacosException.INVALID_PARAM,
                "Too many resource archive entries");
        }
        if (!main.equals(files.keySet().iterator().next())) {
            throw invalidArchive("main entry must be first");
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        long remaining = MAX_EXPANDED_BYTES;
        try (ZipOutputStream out = new ZipOutputStream(bytes)) {
            out.setLevel(Deflater.BEST_SPEED);
            for (Map.Entry<String, String> file : files.entrySet()) {
                String path = file.getKey();
                validatePath(path);
                byte[] content = file.getValue().getBytes(StandardCharsets.UTF_8);
                remaining -= content.length;
                if (remaining < 0) {
                    throw new NacosException(NacosException.INVALID_PARAM,
                        "resource archive expanded size limit exceeded");
                }
                out.putNextEntry(new ZipEntry(path));
                out.write(content);
                out.closeEntry();
            }
        } catch (IOException | IllegalArgumentException e) {
            throw new NacosException(NacosException.SERVER_ERROR, "Cannot encode resource archive",
                e);
        }
        return bytes.toByteArray();
    }
    
    /**
     * Read and validate the complete package against the logical descriptor.
     */
    public Map<String, byte[]> decode(byte[] archive, List<String> files)
        throws NacosException {
        if (files.size() > MAX_ENTRIES) {
            throw invalidArchive("too many entries");
        }
        Map<String, byte[]> contents = new HashMap<>();
        try (ZipInputStream in = open(archive)) {
            long remaining = MAX_EXPANDED_BYTES;
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                String path = entry.getName();
                validatePath(path);
                if (contents.size() >= files.size() || contents.containsKey(path)) {
                    throw invalidArchive("extra or duplicate entry");
                }
                byte[] bytes = readEntry(in, remaining);
                if (contents.isEmpty() && (!main.equals(path) || bytes.length == 0)) {
                    throw invalidArchive("expected main entry first");
                }
                remaining -= bytes.length;
                contents.put(path, bytes);
            }
        } catch (IOException | IllegalArgumentException e) {
            throw new NacosException(NacosException.SERVER_ERROR, "Cannot decode resource archive",
                e);
        }
        if (!contents.containsKey(main) || contents.size() != files.size()
            || !contents.keySet().equals(new HashSet<>(files))) {
            throw invalidArchive("entries do not match the descriptor");
        }
        return contents;
    }
    
    /**
     * Search only needs the first entry. Do not inflate any resource files.
     */
    public byte[] readMain(byte[] archive) throws NacosException {
        try (ZipInputStream in = open(archive)) {
            ZipEntry entry = in.getNextEntry();
            if (entry == null || !main.equals(entry.getName())) {
                throw invalidArchive("expected main entry first");
            }
            byte[] bytes = readEntry(in, MAX_EXPANDED_BYTES);
            if (bytes.length == 0) {
                throw invalidArchive("empty main entry");
            }
            return bytes;
        } catch (IOException | IllegalArgumentException e) {
            throw new NacosException(NacosException.SERVER_ERROR, "Cannot read archived main entry",
                e);
        }
    }
    
    private ZipInputStream open(byte[] archive) throws NacosException {
        // ZipInputStream alone accepts truncated central directories. Internal ZIPs have no comment.
        int end = archive.length - ZipInputStream.ENDHDR;
        if (end < 0 || ByteBuffer.wrap(archive).order(ByteOrder.LITTLE_ENDIAN)
            .getInt(end) != ZipInputStream.ENDSIG) {
            throw invalidArchive("missing end of central directory");
        }
        return new ZipInputStream(new ByteArrayInputStream(archive));
    }
    
    private byte[] readEntry(ZipInputStream in, long remaining)
        throws IOException, NacosException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = in.read(buffer)) != -1) {
            remaining -= count;
            if (remaining < 0) {
                throw invalidArchive("expanded size limit exceeded");
            }
            bytes.write(buffer, 0, count);
        }
        return bytes.toByteArray();
    }
    
    private void validatePath(String path) throws NacosException {
        if (StringUtils.isBlank(path) || path.endsWith("/") || path.contains("\\")
            || path.contains("//") || path.startsWith("./") || path.contains("/./")) {
            throw invalidArchive("invalid entry path");
        }
        try {
            SkillUtils.validatePathSafety(path);
        } catch (SecurityException e) {
            throw new NacosException(NacosException.SERVER_ERROR, "Unsafe resource archive entry",
                e);
        }
    }
    
    private NacosException invalidArchive(String reason) {
        return new NacosException(NacosException.SERVER_ERROR,
            "Invalid " + (this == SKILL ? "Skill" : "AgentSpec") + " archive: " + reason);
    }
}
