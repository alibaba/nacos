/*
 * Copyright 1999-2018 Alibaba Group Holding Ltd.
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

package com.alibaba.nacos.config.server.enums;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FileTypeEnumTest {
    
    @Test
    void testGetFileTypeEnumByExtension() {
        assertEquals(FileTypeEnum.JSON,
            FileTypeEnum.getFileTypeEnumByFileExtensionOrFileType("json"));
        assertEquals(FileTypeEnum.YAML,
            FileTypeEnum.getFileTypeEnumByFileExtensionOrFileType("yaml"));
        assertEquals(FileTypeEnum.XML,
            FileTypeEnum.getFileTypeEnumByFileExtensionOrFileType("xml"));
        assertEquals(FileTypeEnum.PROPERTIES,
            FileTypeEnum.getFileTypeEnumByFileExtensionOrFileType("properties"));
        assertEquals(FileTypeEnum.HTML,
            FileTypeEnum.getFileTypeEnumByFileExtensionOrFileType("html"));
        assertEquals(FileTypeEnum.HTM,
            FileTypeEnum.getFileTypeEnumByFileExtensionOrFileType("htm"));
        assertEquals(FileTypeEnum.YML,
            FileTypeEnum.getFileTypeEnumByFileExtensionOrFileType("yml"));
    }
    
    @Test
    @ResourceLock(Resources.LOCALE)
    void testPropertiesExtensionWithTurkishLocale() {
        Locale original = Locale.getDefault();
        Locale display = Locale.getDefault(Locale.Category.DISPLAY);
        Locale format = Locale.getDefault(Locale.Category.FORMAT);
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            assertEquals(FileTypeEnum.PROPERTIES,
                FileTypeEnum.getFileTypeEnumByFileExtensionOrFileType("properties"));
        } finally {
            Locale.setDefault(original);
            Locale.setDefault(Locale.Category.DISPLAY, display);
            Locale.setDefault(Locale.Category.FORMAT, format);
        }
    }
    
    @Test
    void testGetFileTypeEnumByBlankReturnsText() {
        assertEquals(FileTypeEnum.TEXT,
            FileTypeEnum.getFileTypeEnumByFileExtensionOrFileType(""));
        assertEquals(FileTypeEnum.TEXT,
            FileTypeEnum.getFileTypeEnumByFileExtensionOrFileType(null));
        assertEquals(FileTypeEnum.TEXT,
            FileTypeEnum.getFileTypeEnumByFileExtensionOrFileType("   "));
    }
    
    @Test
    void testGetFileTypeEnumByUnknownReturnsText() {
        assertEquals(FileTypeEnum.TEXT,
            FileTypeEnum.getFileTypeEnumByFileExtensionOrFileType("unknown"));
        assertEquals(FileTypeEnum.TEXT,
            FileTypeEnum.getFileTypeEnumByFileExtensionOrFileType("toml"));
    }
    
    @Test
    void testGetFileTypeAndContentType() {
        assertEquals("json", FileTypeEnum.JSON.getFileType());
        assertTrue(FileTypeEnum.JSON.getContentType().startsWith("application/json"));
        assertEquals("yaml", FileTypeEnum.YAML.getFileType());
        assertTrue(FileTypeEnum.YAML.getContentType().startsWith("text/plain"));
        assertEquals("xml", FileTypeEnum.XML.getFileType());
        assertTrue(FileTypeEnum.XML.getContentType().startsWith("application/xml"));
        assertEquals("html", FileTypeEnum.HTML.getFileType());
        assertTrue(FileTypeEnum.HTML.getContentType().startsWith("text/html"));
    }
    
    @Test
    void testCaseInsensitive() {
        assertEquals(FileTypeEnum.JSON,
            FileTypeEnum.getFileTypeEnumByFileExtensionOrFileType("JSON"));
        assertEquals(FileTypeEnum.JSON,
            FileTypeEnum.getFileTypeEnumByFileExtensionOrFileType("Json"));
    }
}
