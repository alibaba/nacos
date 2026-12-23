/*
 * Copyright 1999-2025 Alibaba Group Holding Ltd.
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

package com.alibaba.nacos.dns;

import com.alibaba.nacos.api.common.Constants;
import com.alibaba.nacos.api.naming.pojo.Instance;
import com.alibaba.nacos.api.naming.pojo.ServiceInfo;
import com.alibaba.nacos.naming.core.InstanceOperatorClientImpl;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.xbill.DNS.ARecord;
import org.xbill.DNS.AAAARecord;
import org.xbill.DNS.DClass;
import org.xbill.DNS.Flags;
import org.xbill.DNS.Message;
import org.xbill.DNS.Name;
import org.xbill.DNS.Rcode;
import org.xbill.DNS.Record;
import org.xbill.DNS.Section;
import org.xbill.DNS.Type;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Tests for {@link NacosDnsQueryHandler}.
 *
 * @author Nacos
 */
class NacosDnsQueryHandlerTest {
    
    private NacosDnsProperties buildProperties() {
        NacosDnsProperties properties = new NacosDnsProperties();
        properties.setDomainSuffix("nacos");
        properties.setDefaultGroup("DEFAULT_GROUP");
        properties.setNamespace("");
        properties.setTtl(60);
        return properties;
    }
    
    private NacosDnsMetrics buildMetrics() {
        MeterRegistry registry = new SimpleMeterRegistry();
        return new NacosDnsMetrics(registry);
    }
    
    private Message buildQuery(String domain, int type, int dclass) {
        Name queryName = Name.fromConstantString(domain.endsWith(".") ? domain : domain + ".");
        Record question = Record.newRecord(queryName, type, dclass);
        return Message.newQuery(question);
    }
    
    private Instance buildInstance(String ip, boolean healthy, boolean enabled) {
        Instance instance = new Instance();
        instance.setIp(ip);
        instance.setPort(8080);
        instance.setHealthy(healthy);
        instance.setEnabled(enabled);
        return instance;
    }
    
    private ServiceInfo buildServiceInfo(List<Instance> hosts) {
        ServiceInfo info = new ServiceInfo();
        info.setName("test-service");
        info.setHosts(hosts);
        return info;
    }
    
    // ---- Basic property defaults ----
    
    @Test
    void testPropertiesDefaultValues() {
        NacosDnsProperties properties = new NacosDnsProperties();
        assertEquals(5353, properties.getPort());
        assertEquals("nacos", properties.getDomainSuffix());
        assertEquals("DEFAULT_GROUP", properties.getDefaultGroup());
        assertEquals(60, properties.getTtl());
        assertEquals(false, properties.isEnabled());
    }
    
    // ---- Invalid / edge-case queries ----
    
    @Test
    void testNullQuestionReturnsFormErr() {
        NacosDnsQueryHandler handler =
            new NacosDnsQueryHandler(null, buildProperties(), buildMetrics());
        Message query = new Message();
        Message response = handler.handleQuery(query);
        assertEquals(Rcode.FORMERR, response.getHeader().getRcode());
    }
    
    @Test
    void testNonInClassReturnsRefused() {
        NacosDnsQueryHandler handler =
            new NacosDnsQueryHandler(null, buildProperties(), buildMetrics());
        Message query = buildQuery("test.nacos.", Type.A, DClass.CH);
        Message response = handler.handleQuery(query);
        assertEquals(Rcode.REFUSED, response.getHeader().getRcode());
    }
    
    @Test
    void testNonAQueryTypeReturnsNotImplemented() {
        NacosDnsQueryHandler handler =
            new NacosDnsQueryHandler(null, buildProperties(), buildMetrics());
        Message query = buildQuery("test.nacos.", Type.MX, DClass.IN);
        Message response = handler.handleQuery(query);
        assertEquals(Rcode.NOTIMP, response.getHeader().getRcode());
    }
    
    @Test
    void testAaaaQueryTypeReturnsNotImplementedIfNoIpv6() {
        InstanceOperatorClientImpl op = mock(InstanceOperatorClientImpl.class);
        when(op.listInstance(anyString(), anyString(), anyString(), any(), any(), anyBoolean()))
            .thenReturn(buildServiceInfo(Arrays.asList(buildInstance("192.168.1.1", true, true))));
        
        NacosDnsQueryHandler handler =
            new NacosDnsQueryHandler(op, buildProperties(), buildMetrics());
        Message query = buildQuery("test.nacos.", Type.AAAA, DClass.IN);
        Message response = handler.handleQuery(query);
        // Only IPv4 instance, AAAA answer section should be empty but rcode NOERROR
        assertEquals(Rcode.NOERROR, response.getHeader().getRcode());
        assertEquals(0, response.getSection(Section.ANSWER).size());
    }
    
    // ---- Domain suffix / parsing ----
    
    @Test
    void testDomainSuffixMismatchReturnsNxDomain() {
        NacosDnsQueryHandler handler =
            new NacosDnsQueryHandler(null, buildProperties(), buildMetrics());
        Message query = buildQuery("test.example.com.", Type.A, DClass.IN);
        Message response = handler.handleQuery(query);
        assertEquals(Rcode.NXDOMAIN, response.getHeader().getRcode());
    }
    
    @ParameterizedTest
    @ValueSource(ints = {Type.A, Type.AAAA, Type.SRV})
    void testServiceOnlyUsesDefaultNamespaceAndGroup(int queryType) {
        InstanceOperatorClientImpl op = mock(InstanceOperatorClientImpl.class);
        when(
            op.listInstance(Constants.DEFAULT_NAMESPACE_ID, Constants.DEFAULT_GROUP, "test-service",
                null, null, true))
            .thenReturn(buildServiceInfo(Arrays.asList(
                buildInstance("10.0.0.1", true, true), buildInstance("2001:db8::1", true, true))));
        
        NacosDnsQueryHandler handler =
            new NacosDnsQueryHandler(op, new NacosDnsProperties(), buildMetrics());
        Message response =
            handler.handleQuery(buildQuery("test-service.nacos.", queryType, DClass.IN));
        
        assertEquals(Rcode.NOERROR, response.getHeader().getRcode());
        List<Record> answers = response.getSection(Section.ANSWER);
        assertEquals(queryType == Type.SRV ? 2 : 1, answers.size());
        assertEquals(queryType, answers.get(0).getType());
    }
    
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" "})
    void testBlankConfiguredDefaultGroupUsesDefaultGroup(String configuredGroup) {
        InstanceOperatorClientImpl op = mock(InstanceOperatorClientImpl.class);
        when(
            op.listInstance(Constants.DEFAULT_NAMESPACE_ID, Constants.DEFAULT_GROUP, "test-service",
                null, null, true))
            .thenReturn(buildServiceInfo(Arrays.asList(
                buildInstance("10.0.0.1", true, true))));
        
        NacosDnsProperties properties = buildProperties();
        properties.setNamespace(Constants.DEFAULT_NAMESPACE_ID);
        properties.setDefaultGroup(configuredGroup);
        NacosDnsQueryHandler handler = new NacosDnsQueryHandler(op, properties, buildMetrics());
        Message response =
            handler.handleQuery(buildQuery("test-service.nacos.", Type.A, DClass.IN));
        
        assertEquals(Rcode.NOERROR, response.getHeader().getRcode());
        assertEquals(1, response.getSection(Section.ANSWER).size());
    }
    
    @ParameterizedTest
    @CsvSource({"my-service.nacos., custom-group", "my-service.my-group.nacos., my-group"})
    void testServiceUsesConfiguredNamespaceAndResolvesGroup(String domain, String groupName) {
        InstanceOperatorClientImpl op = mock(InstanceOperatorClientImpl.class);
        when(op.listInstance("custom-namespace", groupName, "my-service", null, null, true))
            .thenReturn(buildServiceInfo(Arrays.asList(buildInstance("10.0.0.2", true, true))));
        
        NacosDnsProperties properties = buildProperties();
        properties.setNamespace("custom-namespace");
        properties.setDefaultGroup("custom-group");
        NacosDnsQueryHandler handler = new NacosDnsQueryHandler(op, properties, buildMetrics());
        Message response = handler.handleQuery(buildQuery(domain, Type.A, DClass.IN));
        
        assertEquals(Rcode.NOERROR, response.getHeader().getRcode());
        assertEquals(1, response.getSection(Section.ANSWER).size());
    }
    
    // ---- Instance filtering ----
    
    @Test
    void testOnlyHealthyEnabledInstancesReturned() {
        InstanceOperatorClientImpl op = mock(InstanceOperatorClientImpl.class);
        List<Instance> hosts = Arrays.asList(
            buildInstance("10.0.0.1", true, true), // healthy+enabled
            buildInstance("10.0.0.2", false, true), // unhealthy
            buildInstance("10.0.0.3", true, false) // disabled
        );
        when(op.listInstance(anyString(), anyString(), anyString(), any(), any(), anyBoolean()))
            .thenReturn(buildServiceInfo(hosts));
        
        NacosDnsQueryHandler handler =
            new NacosDnsQueryHandler(op, buildProperties(), buildMetrics());
        Message query = buildQuery("svc.nacos.", Type.A, DClass.IN);
        Message response = handler.handleQuery(query);
        
        assertEquals(Rcode.NOERROR, response.getHeader().getRcode());
        // Only 1 healthy+enabled instance
        assertEquals(1, response.getSection(Section.ANSWER).size());
    }
    
    @Test
    void testNoHealthyInstancesReturnsNxDomain() {
        InstanceOperatorClientImpl op = mock(InstanceOperatorClientImpl.class);
        when(op.listInstance(anyString(), anyString(), anyString(), any(), any(), anyBoolean()))
            .thenReturn(buildServiceInfo(Arrays.asList(buildInstance("10.0.0.1", false, true))));
        
        NacosDnsQueryHandler handler =
            new NacosDnsQueryHandler(op, buildProperties(), buildMetrics());
        Message query = buildQuery("svc.nacos.", Type.A, DClass.IN);
        Message response = handler.handleQuery(query);
        
        assertEquals(Rcode.NXDOMAIN, response.getHeader().getRcode());
    }
    
    @Test
    void testNullServiceInfoReturnsNxDomain() {
        InstanceOperatorClientImpl op = mock(InstanceOperatorClientImpl.class);
        when(op.listInstance(anyString(), anyString(), anyString(), any(), any(), anyBoolean()))
            .thenReturn(null);
        
        NacosDnsQueryHandler handler =
            new NacosDnsQueryHandler(op, buildProperties(), buildMetrics());
        Message query = buildQuery("svc.nacos.", Type.A, DClass.IN);
        Message response = handler.handleQuery(query);
        
        assertEquals(Rcode.NXDOMAIN, response.getHeader().getRcode());
    }
    
    @Test
    void testNamingExceptionReturnsNxDomain() {
        InstanceOperatorClientImpl op = mock(InstanceOperatorClientImpl.class);
        when(op.listInstance(anyString(), anyString(), anyString(), any(), any(), anyBoolean()))
            .thenThrow(new RuntimeException("naming backend error"));
        
        NacosDnsQueryHandler handler =
            new NacosDnsQueryHandler(op, buildProperties(), buildMetrics());
        Message query = buildQuery("svc.nacos.", Type.A, DClass.IN);
        Message response = handler.handleQuery(query);
        
        assertEquals(Rcode.NXDOMAIN, response.getHeader().getRcode());
    }
    
    // ---- Answer record limit ----
    
    @Test
    void testAnswerRecordsCappedAtMax() {
        InstanceOperatorClientImpl op = mock(InstanceOperatorClientImpl.class);
        List<Instance> hosts = new ArrayList<>();
        for (int i = 1; i <= 50; i++) {
            hosts.add(buildInstance("10.0." + (i / 256) + "." + (i % 256), true, true));
        }
        when(op.listInstance(anyString(), anyString(), anyString(), any(), any(), anyBoolean()))
            .thenReturn(buildServiceInfo(hosts));
        
        NacosDnsQueryHandler handler =
            new NacosDnsQueryHandler(op, buildProperties(), buildMetrics());
        Message query = buildQuery("svc.nacos.", Type.A, DClass.IN);
        Message response = handler.handleQuery(query);
        
        assertEquals(Rcode.NOERROR, response.getHeader().getRcode());
        // Should be capped at 20
        assertTrue(response.getSection(Section.ANSWER).size() <= 20,
            "answer records should be capped at 20");
    }
    
    // ---- Flags ----
    
    @Test
    void testResponseHasQrAndRaFlags() {
        InstanceOperatorClientImpl op = mock(InstanceOperatorClientImpl.class);
        when(op.listInstance(anyString(), anyString(), anyString(), any(), any(), anyBoolean()))
            .thenReturn(buildServiceInfo(Arrays.asList(buildInstance("10.0.0.1", true, true))));
        
        NacosDnsQueryHandler handler =
            new NacosDnsQueryHandler(op, buildProperties(), buildMetrics());
        Message query = buildQuery("svc.nacos.", Type.A, DClass.IN);
        Message response = handler.handleQuery(query);
        
        assertTrue(response.getHeader().getFlag(Flags.QR), "response should set QR flag");
        assertFalse(response.getHeader().getFlag(Flags.RA),
            "conditional forwarder must not advertise recursion available");
    }
    
    // ---- Mixed IPv4/IPv6 regression tests (review #7) ----
    
    @Test
    void testAaaaQueryWithManyIpv4AndOneIpv6ReturnsIpv6() {
        // 100 IPv4 + 1 IPv6: AAAA query must still find the single IPv6 address
        InstanceOperatorClientImpl op = mock(InstanceOperatorClientImpl.class);
        List<Instance> hosts = new ArrayList<>();
        for (int i = 1; i <= 100; i++) {
            hosts.add(buildInstance("10.0." + (i / 256) + "." + (i % 256), true, true));
        }
        hosts.add(buildInstance("2001:db8::1", true, true));
        when(op.listInstance(anyString(), anyString(), anyString(), any(), any(), anyBoolean()))
            .thenReturn(buildServiceInfo(hosts));
        
        NacosDnsQueryHandler handler =
            new NacosDnsQueryHandler(op, buildProperties(), buildMetrics());
        Message query = buildQuery("svc.nacos.", Type.AAAA, DClass.IN);
        Message response = handler.handleQuery(query);
        
        assertEquals(Rcode.NOERROR, response.getHeader().getRcode());
        assertEquals(1, response.getSection(Section.ANSWER).size(),
            "AAAA query should return the single IPv6 address even when 100 IPv4 exist");
        Record r = response.getSection(Section.ANSWER).get(0);
        assertEquals(Type.AAAA, r.getType());
    }
    
    @Test
    void testAQueryWithManyIpv6AndOneIpv4ReturnsIpv4() {
        // 100 IPv6 + 1 IPv4: A query must still find the single IPv4 address
        InstanceOperatorClientImpl op = mock(InstanceOperatorClientImpl.class);
        List<Instance> hosts = new ArrayList<>();
        for (int i = 1; i <= 100; i++) {
            hosts.add(buildInstance("2001:db8::" + i, true, true));
        }
        hosts.add(buildInstance("10.0.0.1", true, true));
        when(op.listInstance(anyString(), anyString(), anyString(), any(), any(), anyBoolean()))
            .thenReturn(buildServiceInfo(hosts));
        
        NacosDnsQueryHandler handler =
            new NacosDnsQueryHandler(op, buildProperties(), buildMetrics());
        Message query = buildQuery("svc.nacos.", Type.A, DClass.IN);
        Message response = handler.handleQuery(query);
        
        assertEquals(Rcode.NOERROR, response.getHeader().getRcode());
        assertEquals(1, response.getSection(Section.ANSWER).size(),
            "A query should return the single IPv4 address even when 100 IPv6 exist");
        Record r = response.getSection(Section.ANSWER).get(0);
        assertEquals(Type.A, r.getType());
    }
    
    // ---- SRV record tests ----
    
    @Test
    void testSrvQueryReturnsRecordsWithPortAndWeight() {
        InstanceOperatorClientImpl op = mock(InstanceOperatorClientImpl.class);
        Instance inst = buildInstance("10.0.0.1", true, true);
        inst.setPort(9090);
        inst.setWeight(5);
        when(op.listInstance(anyString(), anyString(), anyString(), any(), any(), anyBoolean()))
            .thenReturn(buildServiceInfo(Arrays.asList(inst)));
        
        NacosDnsQueryHandler handler =
            new NacosDnsQueryHandler(op, buildProperties(), buildMetrics());
        Message query = buildQuery("svc.nacos.", Type.SRV, DClass.IN);
        Message response = handler.handleQuery(query);
        
        assertEquals(Rcode.NOERROR, response.getHeader().getRcode());
        assertEquals(1, response.getSection(Section.ANSWER).size());
        org.xbill.DNS.SRVRecord srv =
            (org.xbill.DNS.SRVRecord) response.getSection(Section.ANSWER).get(0);
        assertEquals(9090, srv.getPort());
        assertEquals(5, srv.getWeight());
        assertEquals(0, srv.getPriority());
        
        // Verify glue A record in additional section
        List<Record> additional = response.getSection(Section.ADDITIONAL);
        assertEquals(1, additional.size(), "SRV response should include glue A record");
        assertEquals(Type.A, additional.get(0).getType());
        assertEquals(srv.getTarget(), additional.get(0).getName());
    }
    
    @Test
    void testSrvQueryMultipleInstancesCapped() {
        InstanceOperatorClientImpl op = mock(InstanceOperatorClientImpl.class);
        List<Instance> hosts = new ArrayList<>();
        for (int i = 1; i <= 30; i++) {
            Instance inst = buildInstance("10.0." + (i / 256) + "." + (i % 256), true, true);
            inst.setPort(8080 + i);
            hosts.add(inst);
        }
        when(op.listInstance(anyString(), anyString(), anyString(), any(), any(), anyBoolean()))
            .thenReturn(buildServiceInfo(hosts));
        
        NacosDnsQueryHandler handler =
            new NacosDnsQueryHandler(op, buildProperties(), buildMetrics());
        Message query = buildQuery("svc.nacos.", Type.SRV, DClass.IN);
        Message response = handler.handleQuery(query);
        
        assertEquals(Rcode.NOERROR, response.getHeader().getRcode());
        assertTrue(response.getSection(Section.ANSWER).size() <= 20,
            "SRV records should be capped at 20");
        for (Record r : response.getSection(Section.ANSWER)) {
            assertEquals(Type.SRV, r.getType());
        }
    }
    
    // ---- matchesSuffix tests ----
    
    @Test
    void testMatchesSuffix() {
        NacosDnsQueryHandler handler = new NacosDnsQueryHandler(
            mock(InstanceOperatorClientImpl.class), buildProperties(), buildMetrics());
        assertTrue(handler.matchesSuffix("svc.nacos"));
        assertTrue(handler.matchesSuffix("svc.group.nacos"));
        assertTrue(handler.matchesSuffix("svc.nacos."));
    }
    
    @Test
    void testDoesNotMatchSuffix() {
        NacosDnsQueryHandler handler = new NacosDnsQueryHandler(
            mock(InstanceOperatorClientImpl.class), buildProperties(), buildMetrics());
        assertFalse(handler.matchesSuffix("www.google.com"));
        // Bare suffix "nacos" now matches (review comment: must not be forwarded)
        assertTrue(handler.matchesSuffix("nacos"));
        assertFalse(handler.matchesSuffix(null));
    }
    
    // ---- SRV edge cases ----
    
    @Test
    void testSrvQueryDefaultWeightWhenZero() {
        InstanceOperatorClientImpl op = mock(InstanceOperatorClientImpl.class);
        Instance inst = buildInstance("10.0.0.1", true, true);
        inst.setPort(9090);
        inst.setWeight(0);
        when(op.listInstance(anyString(), anyString(), anyString(), any(), any(), anyBoolean()))
            .thenReturn(buildServiceInfo(Arrays.asList(inst)));
        
        NacosDnsQueryHandler handler =
            new NacosDnsQueryHandler(op, buildProperties(), buildMetrics());
        Message query = buildQuery("svc.nacos.", Type.SRV, DClass.IN);
        Message response = handler.handleQuery(query);
        
        assertEquals(Rcode.NOERROR, response.getHeader().getRcode());
        org.xbill.DNS.SRVRecord srv =
            (org.xbill.DNS.SRVRecord) response.getSection(Section.ANSWER).get(0);
        assertEquals(1, srv.getWeight(), "Weight should default to 1 when instance weight is 0");
    }
    
    @Test
    void testSrvQueryWeightExceedsMaxIsClampedNotServfail() {
        InstanceOperatorClientImpl op = mock(InstanceOperatorClientImpl.class);
        Instance inst = buildInstance("10.0.0.1", true, true);
        inst.setPort(9090);
        inst.setWeight(100000); // exceeds DNS SRV 16-bit max (65535)
        when(op.listInstance(anyString(), anyString(), anyString(), any(), any(), anyBoolean()))
            .thenReturn(buildServiceInfo(Arrays.asList(inst)));
        
        NacosDnsQueryHandler handler =
            new NacosDnsQueryHandler(op, buildProperties(), buildMetrics());
        Message query = buildQuery("svc.nacos.", Type.SRV, DClass.IN);
        Message response = handler.handleQuery(query);
        
        assertEquals(Rcode.NOERROR, response.getHeader().getRcode(),
            "Out-of-range weight must be clamped, not cause SERVFAIL");
        org.xbill.DNS.SRVRecord srv =
            (org.xbill.DNS.SRVRecord) response.getSection(Section.ANSWER).get(0);
        assertEquals(65535, srv.getWeight(), "Weight should be clamped to 65535");
    }
    
    @Test
    void testSrvQueryIncludesGlueRecordsInAdditional() {
        InstanceOperatorClientImpl op = mock(InstanceOperatorClientImpl.class);
        Instance inst = buildInstance("10.0.0.1", true, true);
        inst.setPort(8080);
        when(op.listInstance(anyString(), anyString(), anyString(), any(), any(), anyBoolean()))
            .thenReturn(buildServiceInfo(Arrays.asList(inst)));
        
        NacosDnsQueryHandler handler =
            new NacosDnsQueryHandler(op, buildProperties(), buildMetrics());
        Message query = buildQuery("svc.nacos.", Type.SRV, DClass.IN);
        Message response = handler.handleQuery(query);
        
        assertEquals(1, response.getSection(Section.ANSWER).size());
        assertEquals(1, response.getSection(Section.ADDITIONAL).size(),
            "SRV response should include glue A record in additional section");
        Record glue = response.getSection(Section.ADDITIONAL).get(0);
        assertEquals(Type.A, glue.getType());
    }
    
    @Test
    void testSrvQueryNoHealthyInstancesReturnsNxDomain() {
        InstanceOperatorClientImpl op = mock(InstanceOperatorClientImpl.class);
        Instance inst = buildInstance("10.0.0.1", false, true);
        when(op.listInstance(anyString(), anyString(), anyString(), any(), any(), anyBoolean()))
            .thenReturn(buildServiceInfo(Arrays.asList(inst)));
        
        NacosDnsQueryHandler handler =
            new NacosDnsQueryHandler(op, buildProperties(), buildMetrics());
        Message query = buildQuery("svc.nacos.", Type.SRV, DClass.IN);
        Message response = handler.handleQuery(query);
        
        assertEquals(Rcode.NXDOMAIN, response.getHeader().getRcode());
    }
    
    // ---- Non-Nacos domain (forwarding path is in Server, handler returns NXDOMAIN) ----
    
    @Test
    void testNonNacosDomainReturnsNxDomain() {
        InstanceOperatorClientImpl op = mock(InstanceOperatorClientImpl.class);
        NacosDnsQueryHandler handler =
            new NacosDnsQueryHandler(op, buildProperties(), buildMetrics());
        Message query = buildQuery("www.google.com.", Type.A, DClass.IN);
        Message response = handler.handleQuery(query);
        
        assertEquals(Rcode.NXDOMAIN, response.getHeader().getRcode());
    }
    
    // ---- Case-insensitive suffix matching (RFC 4343) ----
    
    @Test
    void testMatchesSuffixIsCaseInsensitive() {
        NacosDnsQueryHandler handler =
            new NacosDnsQueryHandler(mock(InstanceOperatorClientImpl.class),
                buildProperties(), buildMetrics());
        // DNS names are case-insensitive; uppercase suffix must still match locally
        assertTrue(handler.matchesSuffix("SVC.NACOS"),
            "uppercase domain should match lowercase suffix");
        assertTrue(handler.matchesSuffix("svc.Nacos"),
            "mixed case domain should match");
        assertTrue(handler.matchesSuffix("nacos"),
            "bare suffix itself should match (not forwarded)");
        assertTrue(handler.matchesSuffix("NACOS."),
            "uppercase bare suffix with trailing dot should match");
        assertFalse(handler.matchesSuffix("svc.notnacos"),
            "different suffix should not match");
    }
    
    // ---- SRV target independent resolution ----
    
    @Test
    void testSrvTargetIpv4AddressQueryReturnsIp() {
        // A query for _nacos-ip-10-0-0-1.nacos must return 10.0.0.1 directly,
        // so clients resolving SRV targets independently can reach the instance.
        InstanceOperatorClientImpl op = mock(InstanceOperatorClientImpl.class);
        NacosDnsQueryHandler handler =
            new NacosDnsQueryHandler(op, buildProperties(), buildMetrics());
        Message query = buildQuery("_nacos-ip-10-0-0-1.nacos.", Type.A, DClass.IN);
        Message response = handler.handleQuery(query);
        
        assertEquals(Rcode.NOERROR, response.getHeader().getRcode());
        List<Record> answers = response.getSection(Section.ANSWER);
        assertEquals(1, answers.size());
        assertEquals("10.0.0.1", ((ARecord) answers.get(0)).getAddress().getHostAddress());
    }
    
    @Test
    void testSrvTargetIpv6AddressQueryReturnsIp() {
        // AAAA query for an IPv6-encoded SRV target must return the IPv6 address.
        InstanceOperatorClientImpl op = mock(InstanceOperatorClientImpl.class);
        NacosDnsQueryHandler handler =
            new NacosDnsQueryHandler(op, buildProperties(), buildMetrics());
        String target = "_nacos-ip-2001-0db8-0000-0000-0000-0000-0000-0001.nacos.";
        Message query = buildQuery(target, Type.AAAA, DClass.IN);
        Message response = handler.handleQuery(query);
        
        assertEquals(Rcode.NOERROR, response.getHeader().getRcode());
        List<Record> answers = response.getSection(Section.ANSWER);
        assertEquals(1, answers.size());
        assertEquals("2001:db8:0:0:0:0:0:1",
            ((AAAARecord) answers.get(0)).getAddress().getHostAddress());
    }
    
    @Test
    void testSrvTargetIpv4WithAaaaQueryReturnsNodata() {
        // AAAA query for an IPv4 SRV target returns NODATA (NOERROR, empty answer),
        // not NXDOMAIN. The target is recognized; it simply has no AAAA record.
        InstanceOperatorClientImpl op = mock(InstanceOperatorClientImpl.class);
        NacosDnsQueryHandler handler =
            new NacosDnsQueryHandler(op, buildProperties(), buildMetrics());
        Message query = buildQuery("_nacos-ip-10-0-0-1.nacos.", Type.AAAA, DClass.IN);
        Message response = handler.handleQuery(query);
        
        assertEquals(Rcode.NOERROR, response.getHeader().getRcode(),
            "Address-family mismatch must return NODATA, not NXDOMAIN");
        assertTrue(response.getSection(Section.ANSWER).isEmpty(),
            "NODATA must have empty answer section");
        assertEquals(1, response.getSection(Section.QUESTION).size(),
            "Original question must be preserved");
    }
    
    @Test
    void testSrvTargetIpv6WithAQueryReturnsNodata() {
        // A query for an IPv6 SRV target returns NODATA (NOERROR, empty answer).
        InstanceOperatorClientImpl op = mock(InstanceOperatorClientImpl.class);
        NacosDnsQueryHandler handler =
            new NacosDnsQueryHandler(op, buildProperties(), buildMetrics());
        String target = "_nacos-ip-2001-0db8-0000-0000-0000-0000-0000-0001.nacos.";
        Message query = buildQuery(target, Type.A, DClass.IN);
        Message response = handler.handleQuery(query);
        
        assertEquals(Rcode.NOERROR, response.getHeader().getRcode(),
            "Address-family mismatch must return NODATA, not NXDOMAIN");
        assertTrue(response.getSection(Section.ANSWER).isEmpty());
    }
    
    @Test
    void testSrvTargetPrefixCaseInsensitiveIpv4() {
        // DNS names are case-insensitive: _NACOS-IP-10-0-0-1.NACOS must resolve
        // the same as _nacos-ip-10-0-0-1.nacos (RFC 4343), without depending on
        // the JVM default locale.
        InstanceOperatorClientImpl op = mock(InstanceOperatorClientImpl.class);
        NacosDnsQueryHandler handler =
            new NacosDnsQueryHandler(op, buildProperties(), buildMetrics());
        Message query = buildQuery("_NACOS-IP-10-0-0-1.NACOS.", Type.A, DClass.IN);
        Message response = handler.handleQuery(query);
        
        assertEquals(Rcode.NOERROR, response.getHeader().getRcode(),
            "Mixed-case SRV target prefix must be recognized");
        List<Record> answers = response.getSection(Section.ANSWER);
        assertEquals(1, answers.size());
        assertEquals("10.0.0.1", ((ARecord) answers.get(0)).getAddress().getHostAddress());
        assertEquals(1, response.getSection(Section.QUESTION).size(),
            "Question must be preserved");
    }
    
    @Test
    void testSrvTargetPrefixCaseInsensitiveIpv6() {
        InstanceOperatorClientImpl op = mock(InstanceOperatorClientImpl.class);
        NacosDnsQueryHandler handler =
            new NacosDnsQueryHandler(op, buildProperties(), buildMetrics());
        String target = "_NaCoS-iP-2001-0db8-0000-0000-0000-0000-0000-0001.NaCoS.";
        Message query = buildQuery(target, Type.AAAA, DClass.IN);
        Message response = handler.handleQuery(query);
        
        assertEquals(Rcode.NOERROR, response.getHeader().getRcode(),
            "Mixed-case SRV target prefix must be recognized");
        List<Record> answers = response.getSection(Section.ANSWER);
        assertEquals(1, answers.size());
        assertEquals("2001:db8:0:0:0:0:0:1",
            ((AAAARecord) answers.get(0)).getAddress().getHostAddress());
    }
    
    @Test
    void testIpShapedServiceNameNotInterceptedAsSrvTarget() {
        // A service literally named "10-0-0-1" registered at 192.0.2.44 must NOT
        // be intercepted by the SRV target decoder. The reserved _nacos-ip- prefix
        // prevents this collision.
        InstanceOperatorClientImpl op = mock(InstanceOperatorClientImpl.class);
        Instance inst = buildInstance("192.0.2.44", true, true);
        when(op.listInstance(anyString(), anyString(), eq("10-0-0-1"), any(), any(), anyBoolean()))
            .thenReturn(buildServiceInfo(Arrays.asList(inst)));
        NacosDnsQueryHandler handler =
            new NacosDnsQueryHandler(op, buildProperties(), buildMetrics());
        Message query = buildQuery("10-0-0-1.nacos.", Type.A, DClass.IN);
        Message response = handler.handleQuery(query);
        
        assertEquals(Rcode.NOERROR, response.getHeader().getRcode());
        List<Record> answers = response.getSection(Section.ANSWER);
        assertEquals(1, answers.size());
        assertEquals("192.0.2.44", ((ARecord) answers.get(0)).getAddress().getHostAddress(),
            "IP-shaped service name must resolve to registered address, not encoded IP");
    }
    
    @Test
    void testBareSuffixQueryReturnsNxdomain() {
        // Bare suffix queries (nacos. A / AAAA / SRV) must return NXDOMAIN,
        // not throw an exception or SERVFAIL.
        InstanceOperatorClientImpl op = mock(InstanceOperatorClientImpl.class);
        NacosDnsQueryHandler handler =
            new NacosDnsQueryHandler(op, buildProperties(), buildMetrics());
        
        for (int type : new int[] {Type.A, Type.AAAA, Type.SRV}) {
            Message query = buildQuery("nacos.", type, DClass.IN);
            Message response = handler.handleQuery(query);
            assertEquals(Rcode.NXDOMAIN, response.getHeader().getRcode(),
                "Bare suffix " + Type.string(type) + " query must return NXDOMAIN");
        }
    }
    
    @Test
    void testSrvTargetThenServiceLookupStillWorks() {
        // After adding SRV target handling, normal service lookups must still work.
        InstanceOperatorClientImpl op = mock(InstanceOperatorClientImpl.class);
        Instance inst = buildInstance("10.0.0.5", true, true);
        when(op.listInstance(anyString(), anyString(), anyString(), any(), any(), anyBoolean()))
            .thenReturn(buildServiceInfo(Arrays.asList(inst)));
        NacosDnsQueryHandler handler =
            new NacosDnsQueryHandler(op, buildProperties(), buildMetrics());
        Message query = buildQuery("svc.nacos.", Type.A, DClass.IN);
        Message response = handler.handleQuery(query);
        
        assertEquals(Rcode.NOERROR, response.getHeader().getRcode());
        assertEquals(1, response.getSection(Section.ANSWER).size());
    }
    
    @Test
    void testMixedCaseServiceLookupResolvesInstances() {
        // Mixed-case domain (SVC.NACOS) must resolve instances, not return NXDOMAIN.
        // Suffix matching is case-insensitive (RFC 4343); service/group name case
        // is preserved for Nacos lookup.
        InstanceOperatorClientImpl op = mock(InstanceOperatorClientImpl.class);
        Instance inst = buildInstance("10.0.0.6", true, true);
        when(op.listInstance(anyString(), anyString(), anyString(), any(), any(), anyBoolean()))
            .thenReturn(buildServiceInfo(Arrays.asList(inst)));
        NacosDnsQueryHandler handler =
            new NacosDnsQueryHandler(op, buildProperties(), buildMetrics());
        Message query = buildQuery("SVC.NACOS.", Type.A, DClass.IN);
        Message response = handler.handleQuery(query);
        
        assertEquals(Rcode.NOERROR, response.getHeader().getRcode(),
            "Mixed-case domain must resolve, not NXDOMAIN");
        assertEquals(1, response.getSection(Section.ANSWER).size());
    }
}
