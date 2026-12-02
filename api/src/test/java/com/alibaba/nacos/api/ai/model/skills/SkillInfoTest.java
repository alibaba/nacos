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

package com.alibaba.nacos.api.ai.model.skills;

import com.alibaba.nacos.api.remote.request.BasicRequestTest;
import com.fasterxml.jackson.core.JsonProcessingException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SkillInfoTest extends BasicRequestTest {
    
    @Test
    @DisplayName("test default constructor")
    void testDefaultConstructor() {
        SkillInfo info = new SkillInfo();
        assertNull(info.getVersion());
        assertFalse(info.isEnable());
        assertNull(info.getLabels());
        assertNull(info.getFrontMatter());
        assertNull(info.getFrontMatterTruncated());
    }
    
    @Test
    @DisplayName("test inherited fields from SkillBasicInfo")
    void testInheritedFieldsFromSkillBasicInfo() {
        SkillInfo info = new SkillInfo();
        info.setNamespaceId("public");
        info.setName("test-skill");
        info.setDescription("Test skill description");
        info.setUpdateTime(1234567890L);
        
        assertEquals("public", info.getNamespaceId());
        assertEquals("test-skill", info.getName());
        assertEquals("Test skill description", info.getDescription());
        assertEquals(1234567890L, info.getUpdateTime());
    }
    
    @Test
    @DisplayName("test getter and setter for runtime metadata")
    void testGetterAndSetterForRuntimeMetadata() {
        SkillInfo info = new SkillInfo();
        info.setVersion("v2");
        info.setEnable(true);
        Map<String, String> labels = new LinkedHashMap<>();
        labels.put("latest", "v2");
        info.setLabels(labels);
        Map<String, String> frontMatter = new LinkedHashMap<>();
        frontMatter.put("version", "v2");
        info.setFrontMatter(frontMatter);
        info.setFrontMatterTruncated(Boolean.TRUE);
        
        assertEquals("v2", info.getVersion());
        assertTrue(info.isEnable());
        assertEquals("v2", info.getLabels().get("latest"));
        assertEquals("v2", info.getFrontMatter().get("version"));
        assertEquals(Boolean.TRUE, info.getFrontMatterTruncated());
    }
    
    @Test
    @DisplayName("test different resolved versions compare unequal")
    void testDifferentResolvedVersionsCompareUnequal() {
        SkillInfo versionOne = newFullyPopulatedSkillInfo("1.0.0");
        SkillInfo versionTwo = newFullyPopulatedSkillInfo("2.0.0");
        
        assertNotEquals(versionOne, versionTwo,
            "SkillInfo objects that differ only by resolved version must not be equal");
        assertNotEquals(versionTwo, versionOne);
    }
    
    @Test
    @DisplayName("test different resolved versions remain distinct in a hash collection")
    void testDifferentResolvedVersionsRemainDistinctInHashSet() {
        SkillInfo versionOne = newFullyPopulatedSkillInfo("1.0.0");
        SkillInfo versionTwo = newFullyPopulatedSkillInfo("2.0.0");
        
        Set<SkillInfo> versions = new HashSet<>();
        versions.add(versionOne);
        versions.add(versionTwo);
        assertEquals(2, versions.size(),
            "different resolved versions must be kept as separate HashSet entries");
    }
    
    @Test
    @DisplayName("test identical metadata compares equal with matching hash code")
    void testIdenticalMetadataComparesEqualWithMatchingHashCode() {
        SkillInfo first = newFullyPopulatedSkillInfo("2.0.0");
        SkillInfo second = newFullyPopulatedSkillInfo("2.0.0");
        
        assertEquals(first, second);
        assertEquals(first.hashCode(), second.hashCode());
        Set<SkillInfo> versions = new HashSet<>();
        versions.add(first);
        versions.add(second);
        assertEquals(1, versions.size());
    }
    
    @Test
    @DisplayName("test equality includes inherited basic fields")
    void testEqualityIncludesInheritedBasicFields() {
        SkillInfo base = newFullyPopulatedSkillInfo("2.0.0");
        
        SkillInfo otherNamespace = newFullyPopulatedSkillInfo("2.0.0");
        otherNamespace.setNamespaceId("other-namespace");
        assertNotEquals(base, otherNamespace);
        
        SkillInfo otherName = newFullyPopulatedSkillInfo("2.0.0");
        otherName.setName("other-skill");
        assertNotEquals(base, otherName);
        
        SkillInfo otherDescription = newFullyPopulatedSkillInfo("2.0.0");
        otherDescription.setDescription("Other description");
        assertNotEquals(base, otherDescription);
        
        SkillInfo otherUpdateTime = newFullyPopulatedSkillInfo("2.0.0");
        otherUpdateTime.setUpdateTime(1710000000001L);
        assertNotEquals(base, otherUpdateTime);
    }
    
    @Test
    @DisplayName("test equality includes runtime metadata fields")
    void testEqualityIncludesRuntimeMetadataFields() {
        SkillInfo base = newFullyPopulatedSkillInfo("2.0.0");
        
        SkillInfo otherEnable = newFullyPopulatedSkillInfo("2.0.0");
        otherEnable.setEnable(false);
        assertNotEquals(base, otherEnable);
        
        SkillInfo otherLabels = newFullyPopulatedSkillInfo("2.0.0");
        otherLabels.getLabels().put("stable", "2.0.0");
        assertNotEquals(base, otherLabels);
        
        SkillInfo otherFrontMatter = newFullyPopulatedSkillInfo("2.0.0");
        otherFrontMatter.getFrontMatter().put("description", "changed");
        assertNotEquals(base, otherFrontMatter);
        
        SkillInfo otherTruncated = newFullyPopulatedSkillInfo("2.0.0");
        otherTruncated.setFrontMatterTruncated(Boolean.TRUE);
        assertNotEquals(base, otherTruncated);
    }
    
    @Test
    @DisplayName("test equality handles identity, null, and non-SkillInfo values")
    void testEqualityHandlesIdentityNullAndNonSkillInfoValues() {
        SkillInfo info = newFullyPopulatedSkillInfo("2.0.0");
        
        assertTrue(info.equals(info));
        assertFalse(info.equals(null));
        assertFalse(info.equals("test-skill"));
        assertFalse(info.equals(new SkillBasicInfo()));
        assertEquals(info.hashCode(), info.hashCode());
        assertEquals(info, newFullyPopulatedSkillInfo("2.0.0"));
    }
    
    @Test
    @DisplayName("test serialize and deserialize")
    void testSerializeAndDeserialize() throws JsonProcessingException {
        SkillInfo info = new SkillInfo();
        info.setNamespaceId("public");
        info.setName("test-skill");
        info.setVersion("v2");
        info.setDescription("Test skill description");
        info.setEnable(true);
        
        String json = mapper.writeValueAsString(info);
        SkillInfo actual = mapper.readValue(json, SkillInfo.class);
        assertEquals("public", actual.getNamespaceId());
        assertEquals("test-skill", actual.getName());
        assertEquals("v2", actual.getVersion());
        assertEquals("Test skill description", actual.getDescription());
        assertTrue(actual.isEnable());
    }
    
    private static SkillInfo newFullyPopulatedSkillInfo(String version) {
        SkillInfo info = new SkillInfo();
        info.setNamespaceId("public");
        info.setName("test-skill");
        info.setDescription("Test skill description");
        info.setUpdateTime(1710000000000L);
        info.setVersion(version);
        info.setEnable(true);
        Map<String, String> labels = new LinkedHashMap<>();
        labels.put("latest", "2.0.0");
        labels.put("stable", "1.0.0");
        info.setLabels(labels);
        Map<String, String> frontMatter = new LinkedHashMap<>();
        frontMatter.put("name", "test-skill");
        frontMatter.put("version", "2.0.0");
        info.setFrontMatter(frontMatter);
        info.setFrontMatterTruncated(Boolean.FALSE);
        return info;
    }
}
