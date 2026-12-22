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

package com.alibaba.nacos.naming.core.v2.pojo;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InstancePublishInfoTest {
    
    @Test
    void testMetadataIdAndEqualsOtherType() {
        InstancePublishInfo instancePublishInfo = new InstancePublishInfo("1.1.1.1", 8848);
        instancePublishInfo.setCluster("cluster");
        
        assertEquals("1.1.1.1:8848:cluster", instancePublishInfo.getMetadataId());
        assertTrue(instancePublishInfo.equals(instancePublishInfo));
        assertFalse(instancePublishInfo.equals("other"));
    }
    
    @Test
    void testEqualsAndHashCodeIncludeCluster() {
        InstancePublishInfo east = new InstancePublishInfo("127.0.0.1", 16000);
        east.setCluster("east");
        east.setHealthy(true);
        InstancePublishInfo west = new InstancePublishInfo("127.0.0.1", 16000);
        west.setCluster("west");
        west.setHealthy(true);
        InstancePublishInfo eastAgain = new InstancePublishInfo("127.0.0.1", 16000);
        eastAgain.setCluster("east");
        eastAgain.setHealthy(true);
        
        assertNotEquals(east, west);
        assertNotEquals(east.hashCode(), west.hashCode());
        assertEquals(east, eastAgain);
        assertEquals(east.hashCode(), eastAgain.hashCode());
    }
}
