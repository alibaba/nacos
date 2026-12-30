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

import java.util.List;
import java.util.Map;

/**
 * Internal Skill bundles preserve normalized storage content, including Base64 text.
 */
public final class SkillArchiveCodec {
    
    private SkillArchiveCodec() {
    }
    
    /**
     * Pack normalized files in descriptor order, with SKILL.md first.
     */
    public static byte[] encode(Map<String, String> files) throws NacosException {
        return AiResourceArchiveCodec.SKILL.encode(files);
    }
    
    /**
     * Read and validate the complete package against the logical descriptor.
     */
    public static Map<String, byte[]> decode(byte[] archive, List<String> files)
        throws NacosException {
        return AiResourceArchiveCodec.SKILL.decode(archive, files);
    }
    
    /**
     * Search only needs the first entry. Do not inflate any resource files.
     */
    public static byte[] readMain(byte[] archive) throws NacosException {
        return AiResourceArchiveCodec.SKILL.readMain(archive);
    }
}
