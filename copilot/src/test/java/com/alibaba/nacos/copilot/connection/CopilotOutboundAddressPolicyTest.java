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

package com.alibaba.nacos.copilot.connection;

import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Test for CopilotOutboundAddressPolicy.
 *
 * @author nacos
 */
class CopilotOutboundAddressPolicyTest {
    
    private final AtomicReference<String> allowlist = new AtomicReference<>("");
    
    private final CopilotOutboundAddressPolicy policy =
        new CopilotOutboundAddressPolicy(allowlist::get, host -> {
            throw new IllegalStateException("unexpected resolution of " + host);
        });
    
    @Test
    void testHttpTargetIsRejected() {
        String violation = policy.checkTarget("http", "llm.example.com");
        
        assertNotNull(violation);
        assertTrue(violation.contains("https"));
    }
    
    @Test
    void testPublicHttpsTargetIsAllowed() {
        assertNull(policy.checkTarget("https", "llm.example.com"));
    }
    
    @Test
    void testBlankHostIsRejected() {
        assertNotNull(policy.checkTarget("https", " "));
    }
    
    @Test
    void testPrivateIpLiteralIsRejected() {
        for (String host : new String[] {"10.0.0.5", "192.168.1.10", "172.16.0.1",
            "127.0.0.1", "169.254.1.1", "100.100.100.200", "100.64.0.1", "0.0.0.0",
            "0.0.0.1", "2130706433", "127.1", "10.1", "1684301000", "::127.0.0.1",
            "fc00::1", "fe80::1"}) {
            String violation = policy.checkTarget("https", host);
            assertNotNull(violation, host);
            assertTrue(violation.contains("private or local"), host);
        }
    }
    
    @Test
    void testPublicIpLiteralIsAllowed() {
        assertNull(policy.checkTarget("https", "8.8.8.8"));
    }
    
    @Test
    void testPublicLegacyNumericLiteralIsAllowed() {
        assertNull(policy.checkTarget("https", "134744072"));
    }
    
    @Test
    void testAllowlistedHostSkipsSchemeAndAddressChecks() throws UnknownHostException {
        allowlist.set("example.com");
        
        assertNull(policy.checkTarget("http", "llm.example.com"));
        assertNull(policy.checkTarget("https", "llm.example.com"));
        assertNull(policy.checkAddresses("llm.example.com",
            new InetAddress[] {InetAddress.getByName("10.0.0.5")}));
    }
    
    @Test
    void testAllowlistMatchesExactHostOnly() {
        allowlist.set("example.com");
        
        assertNotNull(policy.checkTarget("http", "notexample.com"));
    }
    
    @Test
    void testPrivateResolvedAddressIsRejected() throws UnknownHostException {
        String violation = policy.checkAddresses("llm.example.com",
            new InetAddress[] {InetAddress.getByName("10.0.0.5")});
        
        assertNotNull(violation);
        assertTrue(violation.contains("private or local"));
    }
    
    @Test
    void testEmptyResolutionIsRejected() {
        assertNotNull(policy.checkAddresses("llm.example.com", new InetAddress[0]));
    }
    
    @Test
    void testResolveReturnsPublicAddresses() throws UnknownHostException {
        InetAddress[] addresses = {InetAddress.getByName("8.8.8.8")};
        CopilotOutboundAddressPolicy resolving =
            new CopilotOutboundAddressPolicy(allowlist::get, host -> addresses);
        
        assertArrayEquals(addresses, resolving.resolve("llm.example.com"));
    }
    
    @Test
    void testResolveRejectsPrivateAddress() {
        CopilotOutboundAddressPolicy resolving = new CopilotOutboundAddressPolicy(
            allowlist::get, host -> new InetAddress[] {InetAddress.getLoopbackAddress()});
        
        UnknownHostException failure =
            assertThrows(UnknownHostException.class, () -> resolving.resolve("llm.example.com"));
        
        assertTrue(failure.getMessage().contains("private or local"));
    }
    
    @Test
    void testResolveFailureIsReportedAsUnknownHost() {
        UnknownHostException failure =
            assertThrows(UnknownHostException.class, () -> policy.resolve("llm.example.com"));
        
        assertTrue(failure.getMessage().contains("llm.example.com"));
    }
}
