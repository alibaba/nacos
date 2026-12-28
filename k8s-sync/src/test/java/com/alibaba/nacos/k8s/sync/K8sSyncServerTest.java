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

package com.alibaba.nacos.k8s.sync;

import com.alibaba.nacos.api.common.Constants;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.naming.pojo.Instance;
import com.alibaba.nacos.naming.core.InstanceOperatorClientImpl;
import com.alibaba.nacos.naming.core.v2.ServiceManager;
import io.kubernetes.client.custom.IntOrString;
import io.kubernetes.client.informer.ResourceEventHandler;
import io.kubernetes.client.informer.SharedIndexInformer;
import io.kubernetes.client.informer.SharedInformerFactory;
import io.kubernetes.client.informer.cache.Cache;
import io.kubernetes.client.openapi.ApiClient;
import io.kubernetes.client.openapi.Configuration;
import io.kubernetes.client.openapi.models.V1EndpointAddress;
import io.kubernetes.client.openapi.models.V1EndpointSubset;
import io.kubernetes.client.openapi.models.V1Endpoints;
import io.kubernetes.client.openapi.models.V1EndpointsList;
import io.kubernetes.client.openapi.models.V1ObjectMeta;
import io.kubernetes.client.openapi.models.V1Service;
import io.kubernetes.client.openapi.models.V1ServiceList;
import io.kubernetes.client.openapi.models.V1ServicePort;
import io.kubernetes.client.openapi.models.V1ServiceSpec;
import io.kubernetes.client.util.CallGenerator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.ignoreStubs;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class K8sSyncServerTest {
    
    private static final String NAMESPACE = "test-sync";
    
    private static final String NAME = "orders";
    
    private static final String IP = "10.0.0.1";
    
    private final Cache<V1Endpoints> endpointCache = new Cache<>();
    
    @Mock
    private InstanceOperatorClientImpl operator;
    
    @Mock
    private MockedStatic<ServiceManager> serviceManager;
    
    @Mock
    private SharedIndexInformer<V1Service> serviceInformer;
    
    @Mock
    private SharedIndexInformer<V1Endpoints> endpointInformer;
    
    @Mock
    private K8sSyncConfig config;
    
    @Spy
    @InjectMocks
    private K8sSyncServer server;
    
    @Captor
    private ArgumentCaptor<ResourceEventHandler<V1Service>> serviceHandler;
    
    @Captor
    private ArgumentCaptor<ResourceEventHandler<V1Endpoints>> endpointHandler;
    
    @Captor
    private ArgumentCaptor<Instance> registered;
    
    @BeforeEach
    void setUp() throws IOException, NacosException {
        serviceManager.when(ServiceManager::getInstance).thenReturn(mock(ServiceManager.class));
        delegateDefaultGroupOperations();
        when(config.isOutsideCluster()).thenReturn(true);
        doReturn(new ApiClient()).when(server).getOutsideApiClient();
        when(serviceInformer.hasSynced()).thenReturn(true);
        when(endpointInformer.hasSynced()).thenReturn(true);
        try (MockedStatic<Configuration> ignored = mockStatic(Configuration.class);
            MockedConstruction<SharedInformerFactory> factories =
                mockConstruction(SharedInformerFactory.class, (factory, context) -> {
                    when(factory.sharedIndexInformerFor(any(CallGenerator.class),
                        eq(V1Service.class), eq(V1ServiceList.class))).thenReturn(serviceInformer);
                    when(factory.sharedIndexInformerFor(any(CallGenerator.class),
                        eq(V1Endpoints.class), eq(V1EndpointsList.class)))
                        .thenReturn(endpointInformer);
                })) {
            server.startInformer();
        }
        verify(serviceInformer).addEventHandler(serviceHandler.capture());
        verify(endpointInformer).addEventHandler(endpointHandler.capture());
    }
    
    @SuppressWarnings("deprecation")
    private void delegateDefaultGroupOperations() throws NacosException {
        // Let the three-argument overloads resolve the group before verifying the actual writes.
        lenient().doCallRealMethod().when(operator)
            .registerInstance(eq(NAMESPACE), eq(NAME), any(Instance.class));
        lenient().doCallRealMethod().when(operator)
            .removeInstance(eq(NAMESPACE), eq(NAME), any(Instance.class));
    }
    
    @Test
    void testReplaceTargetPortOnSameIp() throws Exception {
        Instance old = server.createInstance(IP, 8080, NAME, 80);
        givenInstances(old);
        
        serviceHandler.getValue().onUpdate(service(port(80, 8080)), service(port(80, 9090)));
        
        InOrder order = inOrder(operator);
        order.verify(operator).registerInstance(eq(NAMESPACE), eq(Constants.DEFAULT_GROUP),
            eq(NAME), registered.capture());
        assertRegistration(IP, 9090, 80);
        order.verify(operator).removeInstance(NAMESPACE, Constants.DEFAULT_GROUP, NAME, old);
        verifyNoMoreInteractions(ignoreStubs(operator));
    }
    
    @Test
    void testFailedReplacementKeepsOldPort() throws Exception {
        givenInstances(server.createInstance(IP, 8080, NAME, 80));
        doThrow(new NacosException(NacosException.SERVER_ERROR, "Registration failed"))
            .when(operator).registerInstance(eq(NAMESPACE), eq(Constants.DEFAULT_GROUP),
                eq(NAME), any(Instance.class));
        
        serviceHandler.getValue().onUpdate(service(port(80, 8080)), service(port(80, 9090)));
        
        verifyOnlyRegistration(IP, 9090, 80);
    }
    
    @Test
    void testReorderedPortsDoNotTriggerWrites() throws Exception {
        givenInstances(server.createInstance(IP, 8080, NAME, 80),
            server.createInstance(IP, 8443, NAME, 443));
        
        serviceHandler.getValue().onUpdate(service(port(80, 8080), port(443, 8443)),
            service(port(443, 8443), port(80, 8080)));
        
        verify(operator).listAllInstances(NAMESPACE, NAME);
        verifyNoMoreInteractions(ignoreStubs(operator));
    }
    
    @Test
    void testServicePortChangeOnlyUpdatesAffectedInstance() throws Exception {
        Instance old = server.createInstance(IP, 8080, NAME, 80);
        givenInstances(old, server.createInstance(IP, 8443, NAME, 443));
        
        serviceHandler.getValue().onUpdate(service(port(80, 8080), port(443, 8443)),
            service(port(81, 8080), port(443, 8443)));
        
        verifyOnlyRegistration(IP, 8080, 81);
        assertEquals("80", old.getMetadata().get("servicePort"));
    }
    
    @Test
    void testAnnotationOnlyServiceUpdateDoesNotWrite() throws Exception {
        givenInstances(server.createInstance(IP, 8080, NAME, 80));
        V1Service previous = service(port(80, 8080));
        V1Service current = service(port(80, 8080));
        current.getMetadata().putAnnotationsItem("revision", "2");
        
        serviceHandler.getValue().onUpdate(previous, current);
        
        verify(operator).listAllInstances(NAMESPACE, NAME);
        verifyNoMoreInteractions(ignoreStubs(operator));
    }
    
    @ParameterizedTest
    @CsvSource({"80, 81", "81, 80"})
    void testSharedTargetPortUsesLastServicePortOnAddAndReplay(int first, int last)
        throws Exception {
        givenInstances();
        V1Service current = service(port(first, 8080), port(last, 8080));
        
        verifyRegistrationAndReplay(() -> serviceHandler.getValue().onAdd(current), 8080, last);
    }
    
    @Test
    void testReplayRepairsMissingServicePortMetadata() throws Exception {
        Instance old = server.createInstance(IP, 8080, NAME, 80);
        old.setMetadata(null);
        givenInstances(old);
        V1Service service = service(port(80, 8080));
        
        verifyRegistrationAndReplay(() -> serviceHandler.getValue().onUpdate(service, service),
            8080, 80);
    }
    
    @Test
    void testAddingPortOnExistingIpOnlyRegistersNewPort() throws Exception {
        givenInstances(server.createInstance(IP, 8443, NAME, 443));
        
        serviceHandler.getValue().onUpdate(service(port(443, 8443)),
            service(port(443, 8443), port(80, 8080)));
        
        verifyOnlyRegistration(IP, 8080, 80);
    }
    
    @Test
    void testRemovingPortOnExistingIpOnlyRemovesObsoletePort() throws Exception {
        Instance obsolete = server.createInstance(IP, 8443, NAME, 443);
        givenInstances(server.createInstance(IP, 8080, NAME, 80), obsolete);
        
        serviceHandler.getValue().onUpdate(service(port(80, 8080), port(443, 8443)),
            service(port(80, 8080)));
        
        verify(operator).removeInstance(NAMESPACE, Constants.DEFAULT_GROUP, NAME, obsolete);
        verifyNoMoreInteractions(ignoreStubs(operator));
    }
    
    @Test
    void testEndpointUpdateKeepsUnchangedIpOnSamePort() throws Exception {
        Instance unchanged = server.createInstance(IP, 8080, NAME, 80);
        Instance obsolete = server.createInstance("10.0.0.2", 8080, NAME, 80);
        givenInstances(unchanged, obsolete);
        givenService(port(80, 8080));
        V1Endpoints previous = endpoints(IP, "10.0.0.2");
        V1Endpoints current = endpoints(IP, "10.0.0.3");
        endpointCache.update(current);
        
        endpointHandler.getValue().onUpdate(previous, current);
        
        verify(operator).registerInstance(eq(NAMESPACE), eq(Constants.DEFAULT_GROUP),
            eq(NAME), registered.capture());
        assertRegistration("10.0.0.3", 8080, 80);
        verify(operator).removeInstance(NAMESPACE, Constants.DEFAULT_GROUP, NAME, obsolete);
        verifyNoMoreInteractions(ignoreStubs(operator));
        
        doReturn(List.of(unchanged, registered.getValue())).when(operator)
            .listAllInstances(NAMESPACE, NAME);
        endpointHandler.getValue().onUpdate(previous, current);
        verify(operator, times(2)).listAllInstances(NAMESPACE, NAME);
        verifyNoMoreInteractions(ignoreStubs(operator));
    }
    
    @Test
    void testEndpointUpdateKeepsOldPortWhenReplacementFails() throws Exception {
        givenInstances(server.createInstance(IP, 8080, NAME, 80),
            server.createInstance(IP, 8443, NAME, 443));
        givenService(port(80, 9090), port(443, 8443));
        doThrow(new NacosException(NacosException.SERVER_ERROR, "Registration failed"))
            .when(operator).registerInstance(eq(NAMESPACE), eq(Constants.DEFAULT_GROUP),
                eq(NAME), any(Instance.class));
        
        V1Endpoints current = endpoints(IP);
        endpointHandler.getValue().onUpdate(current, current);
        
        verifyOnlyRegistration(IP, 9090, 80);
    }
    
    @Test
    void testEndpointAddWithoutMetadataIsIgnored() {
        endpointHandler.getValue().onAdd(new V1Endpoints());
        
        verifyNoInteractions(operator);
    }
    
    @Test
    void testEndpointEventsSkipMissingServiceSpecOrPorts() {
        Cache<V1Service> services = new Cache<>();
        when(serviceInformer.getIndexer()).thenReturn(services);
        V1Endpoints current = endpoints(IP);
        
        endpointHandler.getValue().onAdd(current);
        services.add(new V1Service().metadata(metadata()));
        endpointHandler.getValue().onUpdate(current, current);
        services.update(new V1Service().metadata(metadata()).spec(new V1ServiceSpec().ports(null)));
        endpointHandler.getValue().onUpdate(current, current);
        
        verifyNoInteractions(operator);
    }
    
    @Test
    void testServiceAddDefaultsMissingTargetPortToServicePort() throws Exception {
        givenInstances();
        
        serviceHandler.getValue().onAdd(service(new V1ServicePort().port(80)));
        
        verifyOnlyRegistration(IP, 80, 80);
    }
    
    @Test
    void testEndpointAddRegistersNumericTargetPortOnlyOnceOnReplay() throws Exception {
        givenService(port(80, 8080));
        givenInstances();
        V1Endpoints current = endpoints(IP);
        
        verifyRegistrationAndReplay(() -> endpointHandler.getValue().onAdd(current), 8080, 80);
    }
    
    @Test
    void testEndpointAddSkipsAlreadyRegisteredInstance() throws Exception {
        givenService(port(80, 8080));
        givenInstances(server.createInstance(IP, 8080, NAME, 80));
        
        endpointHandler.getValue().onAdd(endpoints(IP));
        
        verify(operator).listAllInstances(NAMESPACE, NAME);
        verifyNoMoreInteractions(ignoreStubs(operator));
    }
    
    @Test
    void testEndpointAddSkipsNamedTargetAndRegistersNextPort() throws Exception {
        V1ServicePort named = new V1ServicePort().port(443).targetPort(new IntOrString("https"));
        givenService(named, port(80, 8080));
        givenInstances();
        
        endpointHandler.getValue().onAdd(endpoints(IP));
        
        verifyOnlyRegistration(IP, 8080, 80);
    }
    
    @Test
    void testEndpointAddDefaultsMissingTargetPortAndUpdateDoesNotRegisterAgain() throws Exception {
        givenService(new V1ServicePort().port(80));
        givenInstances();
        V1Endpoints current = endpoints(IP);
        
        endpointHandler.getValue().onAdd(current);
        
        verifyOnlyRegistration(IP, 80, 80);
        
        givenInstances(registered.getValue());
        endpointHandler.getValue().onUpdate(current, current);
        verify(operator, times(2)).listAllInstances(NAMESPACE, NAME);
        verifyNoMoreInteractions(ignoreStubs(operator));
    }
    
    @Test
    void testNamedTargetIsSkippedWhenAddingNumericPort() throws Exception {
        V1ServicePort named = new V1ServicePort().port(443).targetPort(new IntOrString("https"));
        givenInstances();
        
        serviceHandler.getValue().onUpdate(service(named), service(named, port(80, 8080)));
        
        verifyOnlyRegistration(IP, 8080, 80);
    }
    
    private void givenService(V1ServicePort... ports) {
        Cache<V1Service> services = new Cache<>();
        services.add(service(ports));
        when(serviceInformer.getIndexer()).thenReturn(services);
    }
    
    private void verifyRegistrationAndReplay(Runnable event, int targetPort, int servicePort)
        throws NacosException {
        event.run();
        verifyOnlyRegistration(IP, targetPort, servicePort);
        
        givenInstances(registered.getValue());
        event.run();
        verify(operator, times(2)).listAllInstances(NAMESPACE, NAME);
        verifyNoMoreInteractions(ignoreStubs(operator));
    }
    
    private void verifyOnlyRegistration(String ip, int targetPort, int servicePort)
        throws NacosException {
        verify(operator).registerInstance(eq(NAMESPACE), eq(Constants.DEFAULT_GROUP),
            eq(NAME), registered.capture());
        assertRegistration(ip, targetPort, servicePort);
        verifyNoMoreInteractions(ignoreStubs(operator));
    }
    
    private void givenInstances(Instance... instances) throws NacosException {
        endpointCache.add(endpoints(IP));
        when(endpointInformer.getIndexer()).thenReturn(endpointCache);
        doReturn(List.of(instances)).when(operator).listAllInstances(NAMESPACE, NAME);
    }
    
    private void assertRegistration(String ip, int targetPort, int servicePort) {
        Instance instance = registered.getValue();
        assertEquals(ip, instance.getIp());
        assertEquals(targetPort, instance.getPort());
        assertEquals(String.valueOf(servicePort), instance.getMetadata().get("servicePort"));
        assertEquals(NAME, instance.getClusterName());
        assertFalse(instance.isEphemeral());
    }
    
    private V1ObjectMeta metadata() {
        return new V1ObjectMeta().namespace(NAMESPACE).name(NAME);
    }
    
    private V1Service service(V1ServicePort... ports) {
        return new V1Service().metadata(metadata()).spec(new V1ServiceSpec().ports(List.of(ports)));
    }
    
    private V1ServicePort port(int port, int targetPort) {
        return new V1ServicePort().port(port).targetPort(new IntOrString(targetPort));
    }
    
    private V1Endpoints endpoints(String... ips) {
        V1EndpointSubset subset = new V1EndpointSubset();
        for (String ip : ips) {
            subset.addAddressesItem(new V1EndpointAddress().ip(ip));
        }
        return new V1Endpoints().metadata(metadata()).addSubsetsItem(subset);
    }
}
