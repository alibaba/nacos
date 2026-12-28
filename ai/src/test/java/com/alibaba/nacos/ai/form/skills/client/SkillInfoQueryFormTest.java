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

package com.alibaba.nacos.ai.form.skills.client;

import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.exception.api.NacosApiException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SkillInfoQueryFormTest {
    
    @Test
    void testValidateSuccess() {
        SkillInfoQueryForm form = new SkillInfoQueryForm();
        form.setSkillName("my-skill");
        form.setVersion("1.0.0");
        form.setLabel("stable");
        
        assertDoesNotThrow(form::validate);
        assertEquals("public", form.getNamespaceId());
    }
    
    @Test
    void testValidateKeepsExplicitNamespace() {
        SkillInfoQueryForm form = new SkillInfoQueryForm();
        form.setNamespaceId("custom-ns");
        form.setSkillName("my-skill");
        
        assertDoesNotThrow(form::validate);
        assertEquals("custom-ns", form.getNamespaceId());
    }
    
    @Test
    void testValidateMissingSkillName() {
        SkillInfoQueryForm form = new SkillInfoQueryForm();
        
        NacosApiException exception = assertThrows(NacosApiException.class, form::validate);
        assertEquals(NacosException.INVALID_PARAM, exception.getErrCode());
        assertEquals("Skill name is required", exception.getErrMsg());
    }
    
    @Test
    void testValidateBlankSkillName() {
        SkillInfoQueryForm form = new SkillInfoQueryForm();
        form.setSkillName("   ");
        
        NacosApiException exception = assertThrows(NacosApiException.class, form::validate);
        assertEquals(NacosException.INVALID_PARAM, exception.getErrCode());
    }
}
