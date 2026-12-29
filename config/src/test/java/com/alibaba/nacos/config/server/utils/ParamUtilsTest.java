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

package com.alibaba.nacos.config.server.utils;

import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.exception.api.NacosApiException;
import com.alibaba.nacos.api.model.v2.ErrorCode;
import com.alibaba.nacos.common.pathencoder.PathEncoderManager;
import com.alibaba.nacos.common.pathencoder.impl.WindowsEncoder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class ParamUtilsTest {
    
    @Test
    void testNormalizeImportConfigTags() throws NacosException {
        assertNull(ParamUtils.normalizeImportConfigTags(null));
        assertEquals("", ParamUtils.normalizeImportConfigTags(""));
        assertEquals("green,blue", ParamUtils.normalizeImportConfigTags("green,blue,green"));
        String tagsAtLimit = "a,b,c,d," + String.join("", Collections.nCopies(64, "x"));
        assertEquals(tagsAtLimit, ParamUtils.normalizeImportConfigTags(tagsAtLimit));
    }
    
    @Test
    void testNormalizeImportConfigTagsRejectsInvalidTags() {
        assertThrows(NacosException.class,
            () -> ParamUtils.normalizeImportConfigTags("a,b,c,d,e,f"));
        assertThrows(NacosException.class,
            () -> ParamUtils.normalizeImportConfigTags("a,a,a,a,a,a"));
        String tooLongTag = String.join("", Collections.nCopies(65, "x"));
        assertThrows(NacosException.class, () -> ParamUtils.normalizeImportConfigTags(tooLongTag));
    }
    
    @Test
    void testIsValid() {
        assertTrue(ParamUtils.isValid("test"));
        assertTrue(ParamUtils.isValid("test1234"));
        assertTrue(ParamUtils.isValid("test_-.:"));
        assertFalse(ParamUtils.isValid("."));
        assertFalse(ParamUtils.isValid(".."));
        assertFalse(ParamUtils.isValid("test!"));
        assertFalse(ParamUtils.isValid("test~"));
    }
    
    @Test
    void testCheckParamV1() {
        //dataId is empty
        String dataId = "";
        String group = "test";
        String datumId = "test";
        String content = "test";
        try {
            ParamUtils.checkParam(dataId, group, datumId, content);
            fail();
        } catch (NacosException e) {
            System.out.println(e.toString());
        }
        //group is empty
        dataId = "test";
        group = "";
        datumId = "test";
        content = "test";
        try {
            ParamUtils.checkParam(dataId, group, datumId, content);
            fail();
        } catch (NacosException e) {
            System.out.println(e.toString());
        }
        //datumId is empty
        dataId = "test";
        group = "test";
        datumId = "";
        content = "test";
        try {
            ParamUtils.checkParam(dataId, group, datumId, content);
            fail();
        } catch (NacosException e) {
            System.out.println(e.toString());
        }
        //content is empty
        dataId = "test";
        group = "test";
        datumId = "test";
        content = "";
        try {
            ParamUtils.checkParam(dataId, group, datumId, content);
            fail();
        } catch (NacosException e) {
            System.out.println(e.toString());
        }
        //dataId invalid
        dataId = "test!";
        group = "test";
        datumId = "test";
        content = "test";
        try {
            ParamUtils.checkParam(dataId, group, datumId, content);
            fail();
        } catch (NacosException e) {
            System.out.println(e.toString());
        }
        //group invalid
        dataId = "test";
        group = "test!";
        datumId = "test";
        content = "test";
        try {
            ParamUtils.checkParam(dataId, group, datumId, content);
            fail();
        } catch (NacosException e) {
            System.out.println(e.toString());
        }
        //datumId invalid
        dataId = "test";
        group = "test";
        datumId = "test!";
        content = "test";
        try {
            ParamUtils.checkParam(dataId, group, datumId, content);
            fail();
        } catch (NacosException e) {
            System.out.println(e.toString());
        }
        //content over length
        dataId = "test";
        group = "test";
        datumId = "test";
        int maxContent = 10 * 1024 * 1024;
        StringBuilder contentBuilder = new StringBuilder();
        for (int i = 0; i < maxContent + 1; i++) {
            contentBuilder.append("t");
        }
        content = contentBuilder.toString();
        
        try {
            ParamUtils.checkParam(dataId, group, datumId, content);
            fail();
        } catch (NacosException e) {
            System.out.println(e.toString());
        }
    }
    
    @Test
    void testCheckParamV2() {
        //tag invalid
        String tag = "test!";
        try {
            ParamUtils.checkParam(tag);
            fail();
        } catch (IllegalArgumentException e) {
            System.out.println(e.toString());
        }
        
        //tag over length
        tag = "testtesttesttest1";
        try {
            ParamUtils.checkParam(tag);
            fail();
        } catch (IllegalArgumentException e) {
            System.out.println(e.toString());
        }
        
    }
    
    @Test
    void testCheckParamV3() {
        //tag size over 5
        Map<String, Object> configAdvanceInfo = new HashMap<>();
        configAdvanceInfo.put("config_tags", "test,test,test,test,test,test");
        try {
            ParamUtils.checkParam(configAdvanceInfo);
            fail();
        } catch (NacosException e) {
            System.out.println(e.toString());
        }
        //tag length over 5
        configAdvanceInfo.clear();
        StringBuilder tagBuilder = new StringBuilder();
        for (int i = 0; i < 65; i++) {
            tagBuilder.append("t");
        }
        configAdvanceInfo.put("config_tags", tagBuilder.toString());
        try {
            ParamUtils.checkParam(configAdvanceInfo);
            fail();
        } catch (NacosException e) {
            System.out.println(e.toString());
        }
        
        //desc length over 128
        configAdvanceInfo.clear();
        StringBuilder descBuilder = new StringBuilder();
        for (int i = 0; i < 129; i++) {
            descBuilder.append("t");
        }
        configAdvanceInfo.put("desc", descBuilder.toString());
        try {
            ParamUtils.checkParam(configAdvanceInfo);
            fail();
        } catch (NacosException e) {
            System.out.println(e.toString());
        }
        
        //use length over 32
        configAdvanceInfo.clear();
        StringBuilder useBuilder = new StringBuilder();
        for (int i = 0; i < 33; i++) {
            useBuilder.append("t");
        }
        configAdvanceInfo.put("use", useBuilder.toString());
        try {
            ParamUtils.checkParam(configAdvanceInfo);
            fail();
        } catch (NacosException e) {
            System.out.println(e.toString());
        }
        
        //effect length over 32
        configAdvanceInfo.clear();
        StringBuilder effectBuilder = new StringBuilder();
        for (int i = 0; i < 33; i++) {
            effectBuilder.append("t");
        }
        configAdvanceInfo.put("effect", effectBuilder.toString());
        try {
            ParamUtils.checkParam(configAdvanceInfo);
            fail();
        } catch (NacosException e) {
            System.out.println(e.toString());
        }
        
        //type length over 32
        configAdvanceInfo.clear();
        StringBuilder typeBuilder = new StringBuilder();
        for (int i = 0; i < 33; i++) {
            typeBuilder.append("t");
        }
        configAdvanceInfo.put("type", typeBuilder.toString());
        try {
            ParamUtils.checkParam(configAdvanceInfo);
            fail();
        } catch (NacosException e) {
            System.out.println(e.toString());
        }
        
        //schema length over 32768
        configAdvanceInfo.clear();
        StringBuilder schemaBuilder = new StringBuilder();
        for (int i = 0; i < 32769; i++) {
            schemaBuilder.append("t");
        }
        configAdvanceInfo.put("schema", schemaBuilder.toString());
        try {
            ParamUtils.checkParam(configAdvanceInfo);
            fail();
        } catch (NacosException e) {
            System.out.println(e.toString());
        }
        
        //invalid param
        configAdvanceInfo.clear();
        configAdvanceInfo.put("test", "test");
        try {
            ParamUtils.checkParam(configAdvanceInfo);
            fail();
        } catch (NacosException e) {
            System.out.println(e.toString());
        }
    }
    
    @Test
    void testCheckTenant() {
        //tag invalid
        String tenant = "test!";
        try {
            ParamUtils.checkTenant(tenant);
            fail();
        } catch (IllegalArgumentException e) {
            System.out.println(e.toString());
        }
        
        //tag over length
        int tanantMaxLen = 128;
        StringBuilder tenantBuilder = new StringBuilder();
        for (int i = 0; i < tanantMaxLen + 1; i++) {
            tenantBuilder.append("t");
        }
        tenant = tenantBuilder.toString();
        try {
            ParamUtils.checkTenant(tenant);
            fail();
        } catch (IllegalArgumentException e) {
            System.out.println(e.toString());
        }
    }
    
    @Test
    void testCheckGrayName() {
        assertDoesNotThrow(() -> ParamUtils.checkGrayName("tag_" + "t".repeat(16)));
        assertDoesNotThrow(() -> ParamUtils.checkGrayName("k".repeat(128)));
        assertDoesNotThrow(() -> ParamUtils.checkGrayName(""));
        assertThrows(IllegalArgumentException.class, () -> ParamUtils.checkGrayName("test!"));
        assertThrows(IllegalArgumentException.class,
            () -> ParamUtils.checkGrayName("k".repeat(129)));
    }
    
    @Test
    void testCheckGrayNameV2() {
        assertDoesNotThrow(() -> ParamUtils.checkGrayNameV2("tag_" + "t".repeat(16)));
        assertDoesNotThrow(() -> ParamUtils.checkGrayNameV2("k".repeat(128)));
        assertThrows(NacosApiException.class, () -> ParamUtils.checkGrayNameV2("test!"));
        assertThrows(NacosApiException.class, () -> ParamUtils.checkGrayNameV2("k".repeat(129)));
    }
    
    @Test
    void testCheckGrayNameRejectsWindowsEncodingExpansion() {
        PathEncoderManager manager = PathEncoderManager.getInstance();
        Object originalEncoder = ReflectionTestUtils.getField(manager, "targetEncoder");
        try {
            ReflectionTestUtils.setField(manager, "targetEncoder", new WindowsEncoder());
            String allowedName = ":".repeat(63) + "abc";
            assertDoesNotThrow(() -> ParamUtils.checkGrayName(allowedName));
            assertDoesNotThrow(() -> ParamUtils.checkGrayNameV2(allowedName));
            assertThrows(IllegalArgumentException.class,
                () -> ParamUtils.checkGrayName(":".repeat(64)));
            NacosApiException exception = assertThrows(NacosApiException.class,
                () -> ParamUtils.checkGrayNameV2(":".repeat(64)));
            assertEquals(400, exception.getErrCode());
            assertEquals(ErrorCode.PARAMETER_VALIDATE_ERROR.getCode(),
                exception.getDetailErrCode());
            assertTrue(exception.getErrMsg().contains("grayName"));
        } finally {
            ReflectionTestUtils.setField(manager, "targetEncoder", originalEncoder);
        }
    }
    
    @Test
    void testCheckGrayNameUsesUtf8FilenameBytesOnLinux() {
        PathEncoderManager.getInstance();
        String originalOsName = System.getProperty("os.name");
        try {
            System.setProperty("os.name", "Linux");
            String allowedName = "汉".repeat(85);
            String rejectedName = allowedName + "a";
            assertDoesNotThrow(() -> ParamUtils.checkGrayName(allowedName));
            assertDoesNotThrow(() -> ParamUtils.checkGrayNameV2(allowedName));
            assertThrows(IllegalArgumentException.class,
                () -> ParamUtils.checkGrayName(rejectedName));
            NacosApiException exception = assertThrows(NacosApiException.class,
                () -> ParamUtils.checkGrayNameV2(rejectedName));
            assertEquals(400, exception.getErrCode());
            assertEquals(ErrorCode.PARAMETER_VALIDATE_ERROR.getCode(),
                exception.getDetailErrCode());
        } finally {
            System.setProperty("os.name", originalOsName);
        }
    }
    
    @Test
    void testCheckGrayNameV2PreservesRocksDbNames() {
        String originalDiskType = System.getProperty("config_disk_type");
        PathEncoderManager manager = PathEncoderManager.getInstance();
        Object originalEncoder = ReflectionTestUtils.getField(manager, "targetEncoder");
        try {
            System.setProperty("config_disk_type", "RoCkSdB");
            ReflectionTestUtils.setField(manager, "targetEncoder", new WindowsEncoder());
            assertDoesNotThrow(() -> ParamUtils.checkGrayNameV2(":".repeat(128)));
            assertDoesNotThrow(() -> ParamUtils.checkGrayNameV2("汉".repeat(128)));
            assertThrows(NacosApiException.class,
                () -> ParamUtils.checkGrayNameV2("k".repeat(129)));
            assertThrows(IllegalArgumentException.class,
                () -> ParamUtils.checkGrayName(":".repeat(64)));
        } finally {
            ReflectionTestUtils.setField(manager, "targetEncoder", originalEncoder);
            if (originalDiskType == null) {
                System.clearProperty("config_disk_type");
            } else {
                System.setProperty("config_disk_type", originalDiskType);
            }
        }
    }
    
    @Test
    @EnabledOnOs({OS.WINDOWS, OS.MAC})
    void testCheckGrayNamePreservesMultibyteNamesWithCharacterLimit() {
        assertDoesNotThrow(() -> ParamUtils.checkGrayName("汉".repeat(128)));
        assertDoesNotThrow(() -> ParamUtils.checkGrayNameV2("汉".repeat(128)));
    }
    
    @Test
    void testCheckParamWithNamespaceGroupDataId() {
        assertThrows(NacosApiException.class, () -> ParamUtils.checkParam("../", "group", ""));
        assertThrows(NacosApiException.class, () -> ParamUtils.checkParam("dataId", "../", ""));
        assertThrows(NacosApiException.class,
            () -> ParamUtils.checkParam("dataId", "group", "../"));
        assertDoesNotThrow(() -> ParamUtils.checkParam("dataId", "group", ""));
        assertDoesNotThrow(
            () -> ParamUtils.checkParam("dataId", "group", UUID.randomUUID().toString()));
    }
    
    @Test
    void testIsValidNull() {
        assertFalse(ParamUtils.isValid(null));
    }
    
    @Test
    void testCheckParamV2TagInvalid() {
        assertThrows(NacosApiException.class, () -> ParamUtils.checkParamV2("test!"));
    }
    
    @Test
    void testCheckParamV2TagTooLong() {
        assertThrows(NacosApiException.class,
            () -> ParamUtils.checkParamV2("testtesttesttest1"));
    }
    
    @Test
    void testCheckParamV2BlankTag() {
        assertDoesNotThrow(() -> ParamUtils.checkParamV2(""));
        assertDoesNotThrow(() -> ParamUtils.checkParamV2(null));
    }
    
    @Test
    void testCheckTenantV2Invalid() {
        assertThrows(NacosApiException.class,
            () -> ParamUtils.checkTenantV2("tenant!"));
    }
    
    @Test
    void testCheckTenantV2TooLong() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 129; i++) {
            sb.append("t");
        }
        assertThrows(NacosApiException.class,
            () -> ParamUtils.checkTenantV2(sb.toString()));
    }
    
    @Test
    void testCheckTenantV2Blank() {
        assertDoesNotThrow(() -> ParamUtils.checkTenantV2(""));
        assertDoesNotThrow(() -> ParamUtils.checkTenantV2(null));
    }
    
    @Test
    void testCheckParamAdvanceInfoWithEncryptedDataKey() {
        Map<String, Object> configAdvanceInfo = new HashMap<>();
        configAdvanceInfo.put("encryptedDataKey", "some-key");
        assertDoesNotThrow(() -> ParamUtils.checkParam(configAdvanceInfo));
    }
}
