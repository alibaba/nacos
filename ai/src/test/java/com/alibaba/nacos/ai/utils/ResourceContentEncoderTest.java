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

import com.alibaba.nacos.api.ai.model.skills.SkillResource;
import com.alibaba.nacos.api.exception.api.NacosApiException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ResourceContentEncoderTest {
    
    @Test
    void isTextShouldRecognizeCommonTextExtensions() {
        for (String name : Arrays.asList("SKILL.md", "manifest.json", "config.yaml",
            "README.txt", "build.gradle", "schema.proto", "script.py", "service.go",
            "Main.java", "index.ts", "styles.css", "query.sql")) {
            assertTrue(ResourceContentEncoder.isText(name), name + " should be text");
        }
    }
    
    @Test
    void isTextShouldRejectKnownBinaryExtensions() {
        for (String name : Arrays.asList("logo.png", "preview.jpg", "icon.ico",
            "doc.pdf", "font.ttf", "font.woff2", "blob.bin")) {
            assertFalse(ResourceContentEncoder.isText(name), name + " should be binary");
        }
    }
    
    @Test
    void isTextShouldRejectUnlistedBinaryExtensions() {
        // Files previously slipping through the legacy binary whitelist now fall back to binary.
        for (String name : Arrays.asList("payload.zip", "lib.jar", "audio.mp3",
            "video.mp4", "module.wasm", "report.docx", "deck.pptx", "data.xlsx")) {
            assertFalse(ResourceContentEncoder.isText(name), name + " should be binary");
        }
    }
    
    @Test
    void isTextShouldRecognizeWellKnownNoExtensionFiles() {
        for (String name : Arrays.asList("Dockerfile", "Makefile", "Jenkinsfile",
            "LICENSE", "NOTICE", "README", "CHANGELOG")) {
            assertTrue(ResourceContentEncoder.isText(name), name + " should be text");
        }
    }
    
    @Test
    void isTextShouldRecognizeCommonDotfiles() {
        for (String name : Arrays.asList(".gitignore", ".gitattributes", ".dockerignore",
            ".editorconfig", ".env", ".npmrc", ".prettierrc")) {
            assertTrue(ResourceContentEncoder.isText(name), name + " should be text");
        }
    }
    
    @Test
    void isTextShouldBeCaseInsensitive() {
        assertTrue(ResourceContentEncoder.isText("README.MD"));
        assertTrue(ResourceContentEncoder.isText("DOCKERFILE"));
        assertTrue(ResourceContentEncoder.isText("Notes.JSON"));
    }
    
    @Test
    @ResourceLock(Resources.LOCALE)
    void encodeShouldRecognizeTextFilesUnderTurkishLocale() {
        Locale original = Locale.getDefault();
        Locale display = Locale.getDefault(Locale.Category.DISPLAY);
        Locale format = Locale.getDefault(Locale.Category.FORMAT);
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            byte[] data = "ok".getBytes(StandardCharsets.UTF_8);
            for (String name : Arrays.asList("LICENSE", "DOCKERFILE", "settings.INI")) {
                ResourceContentEncoder.EncodedContent encoded =
                    ResourceContentEncoder.encode(data, name);
                assertEquals("ok", encoded.getContent(), name);
                assertNull(encoded.getMetadata(), name);
            }
            assertTrue(ResourceContentEncoder.isBinary("logo.png"));
        } finally {
            Locale.setDefault(original);
            Locale.setDefault(Locale.Category.DISPLAY, display);
            Locale.setDefault(Locale.Category.FORMAT, format);
        }
    }
    
    @Test
    void isTextShouldStripPathPrefix() {
        assertTrue(ResourceContentEncoder.isText("skill-name/scripts/run.sh"));
        assertTrue(ResourceContentEncoder.isText("nested/dir/Dockerfile"));
        assertFalse(ResourceContentEncoder.isText("assets/images/logo.png"));
    }
    
    @Test
    void isTextShouldRejectBlankAndNoExtensionUnknownFiles() {
        assertFalse(ResourceContentEncoder.isText(null));
        assertFalse(ResourceContentEncoder.isText(""));
        assertFalse(ResourceContentEncoder.isText("   "));
        // Unknown file with no extension and not in the dotfile/no-ext whitelist
        assertFalse(ResourceContentEncoder.isText("randomfile"));
        assertFalse(ResourceContentEncoder.isText("script."));
    }
    
    @Test
    void isBinaryShouldBeInverseOfIsText() {
        assertTrue(ResourceContentEncoder.isBinary("logo.png"));
        assertTrue(ResourceContentEncoder.isBinary("payload.zip"));
        assertFalse(ResourceContentEncoder.isBinary("README.md"));
        assertFalse(ResourceContentEncoder.isBinary("Dockerfile"));
    }
    
    @Test
    void encodeShouldReturnUtf8StringWithoutMetadataForTextFiles() {
        byte[] data = "hello world".getBytes(StandardCharsets.UTF_8);
        ResourceContentEncoder.EncodedContent encoded =
            ResourceContentEncoder.encode(data, "notes.md");
        assertEquals("hello world", encoded.getContent());
        assertNull(encoded.getMetadata());
    }
    
    @Test
    void encodeShouldReturnBase64StringWithMetadataForBinaryFiles() {
        byte[] data = new byte[] {0x00, 0x01, (byte) 0xFF, (byte) 0xFE, 0x42};
        ResourceContentEncoder.EncodedContent encoded =
            ResourceContentEncoder.encode(data, "blob.bin");
        assertEquals(Base64.getEncoder().encodeToString(data), encoded.getContent());
        Map<String, Object> meta = encoded.getMetadata();
        assertNotNull(meta);
        assertEquals(ResourceContentEncoder.METADATA_ENCODING_BASE64,
            meta.get(ResourceContentEncoder.METADATA_ENCODING));
    }
    
    @Test
    void encodeShouldRoundTripBinaryBytes() {
        byte[] original = new byte[256];
        for (int i = 0; i < original.length; i++) {
            original[i] = (byte) i;
        }
        ResourceContentEncoder.EncodedContent encoded =
            ResourceContentEncoder.encode(original, "payload.zip");
        byte[] decoded = Base64.getDecoder().decode(encoded.getContent());
        assertArrayEquals(original, decoded);
    }
    
    @Test
    void encodeShouldHandleNullAndEmptyData() {
        ResourceContentEncoder.EncodedContent forNull =
            ResourceContentEncoder.encode(null, "notes.md");
        assertEquals("", forNull.getContent());
        assertNull(forNull.getMetadata());
        
        ResourceContentEncoder.EncodedContent forEmpty =
            ResourceContentEncoder.encode(new byte[0], "blob.bin");
        assertEquals("", forEmpty.getContent());
        assertNull(forEmpty.getMetadata());
    }
    
    @Test
    void shouldPreserveNullAndEmptyResourceContent() throws NacosApiException {
        SkillResource resource = new SkillResource();
        resource.setName("config.snippet");
        for (String content : Arrays.asList(null, "")) {
            resource.setContent(content);
            ResourceContentEncoder.normalizeSkillResource(resource);
            assertEquals(content, resource.getContent());
            assertNull(resource.getMetadata());
        }
    }
    
    @Test
    void shouldCanonicalizeBase64AndPreserveCustomMetadata() throws NacosApiException {
        SkillResource resource = new SkillResource();
        resource.setName("config.snippet");
        Map<String, Object> metadata = Map.of("encoding", "base64", "custom", Map.of("id", 1));
        resource.setMetadata(metadata);
        resource.setContent("YQ");
        ResourceContentEncoder.normalizeSkillResource(resource);
        assertEquals("YQ==", resource.getContent());
        assertEquals(metadata, resource.getMetadata());
        
        resource.setName("config.md");
        ResourceContentEncoder.normalizeSkillResource(resource);
        assertEquals("a", resource.getContent());
        assertEquals(Map.of("custom", Map.of("id", 1)), resource.getMetadata());
    }
    
    @Test
    void shouldPreserveAlreadyEncodedBinaryAndPlainText() throws NacosApiException {
        SkillResource image = new SkillResource();
        image.setName("logo.png");
        image.setContent("/wAB");
        image.setMetadata(Map.of("encoding", "base64"));
        ResourceContentEncoder.normalizeSkillResource(image);
        assertEquals("/wAB", image.getContent());
        assertEquals("base64", image.getMetadata().get("encoding"));
        
        SkillResource text = new SkillResource();
        text.setName("guide.md");
        text.setContent("# guide");
        ResourceContentEncoder.normalizeSkillResource(text);
        assertEquals("# guide", text.getContent());
        assertNull(text.getMetadata());
    }
    
    @Test
    void shouldNormalizeRenamedResourceWithoutEncodingTwice() throws NacosApiException {
        SkillResource resource = new SkillResource();
        resource.setName("config.snippet");
        resource.setContent("# test");
        ResourceContentEncoder.normalizeSkillResource(resource);
        ResourceContentEncoder.normalizeSkillResource(resource);
        assertEquals("IyB0ZXN0", resource.getContent());
        assertEquals("base64", resource.getMetadata().get("encoding"));
        
        resource.setName("config.yml");
        ResourceContentEncoder.normalizeSkillResource(resource);
        assertEquals("# test", resource.getContent());
        assertNull(resource.getMetadata());
    }
    
    @Test
    void shouldRejectInvalidTextInsteadOfReplacingBytesOnRename() {
        SkillResource resource = new SkillResource();
        resource.setName("config.yml");
        resource.setMetadata(Map.of("encoding", "base64"));
        for (String content : Arrays.asList("# test", "/wAB")) {
            resource.setContent(content);
            assertThrows(NacosApiException.class,
                () -> ResourceContentEncoder.normalizeSkillResource(resource));
        }
    }
    
    @Test
    void publicMetadataConstantsShouldUseExpectedValues() {
        assertEquals("encoding", ResourceContentEncoder.METADATA_ENCODING);
        assertEquals("base64", ResourceContentEncoder.METADATA_ENCODING_BASE64);
    }
}
