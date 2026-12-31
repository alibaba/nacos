/*
 * Copyright 1999-2022 Alibaba Group Holding Ltd.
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
import com.alibaba.nacos.common.utils.ThreadUtils;
import com.alibaba.nacos.naming.core.InstanceOperatorClientImpl;
import com.alibaba.nacos.naming.core.ServiceOperatorV2Impl;
import com.alibaba.nacos.naming.core.v2.ServiceManager;
import com.alibaba.nacos.naming.core.v2.pojo.Service;
import io.kubernetes.client.custom.IntOrString;
import io.kubernetes.client.informer.ResourceEventHandler;
import io.kubernetes.client.informer.SharedIndexInformer;
import io.kubernetes.client.informer.SharedInformerFactory;
import io.kubernetes.client.informer.cache.Lister;
import io.kubernetes.client.openapi.ApiClient;
import io.kubernetes.client.openapi.Configuration;
import io.kubernetes.client.openapi.apis.CoreV1Api;
import io.kubernetes.client.openapi.models.V1EndpointAddress;
import io.kubernetes.client.openapi.models.V1EndpointSubset;
import io.kubernetes.client.openapi.models.V1Endpoints;
import io.kubernetes.client.openapi.models.V1EndpointsList;
import io.kubernetes.client.openapi.models.V1Service;
import io.kubernetes.client.openapi.models.V1ServiceList;
import io.kubernetes.client.openapi.models.V1ServicePort;
import io.kubernetes.client.util.CallGeneratorParams;
import io.kubernetes.client.util.ClientBuilder;
import io.kubernetes.client.util.KubeConfig;
import okhttp3.OkHttpClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Start and stop k8s-sync.
 *
 * @author EmanuelGi
 */
@Component
public class K8sSyncServer {
    
    @Autowired
    private K8sSyncConfig k8sSyncConfig;
    
    @Autowired
    private ServiceOperatorV2Impl serviceOperatorV2;
    
    @Autowired
    private InstanceOperatorClientImpl instanceOperatorClient;
    
    private SharedInformerFactory factory;
    
    /**
     * start.
     *
     * @throws IOException io exception
     */
    @EventListener(ApplicationReadyEvent.class)
    public void start() throws IOException {
        if (!k8sSyncConfig.isEnabled()) {
            Loggers.MAIN.info("The Nacos k8s-sync is disabled.");
            return;
        }
        Loggers.MAIN.info("Starting Nacos k8s-sync ...");
        startInformer();
        Runtime.getRuntime().addShutdownHook(new Thread() {
            
            @Override
            public void run() {
                Loggers.MAIN.info("Stopping Nacos k8s-sync ...");
                K8sSyncServer.this.stop();
                Loggers.MAIN.info("Nacos k8s-sync stopped...");
            }
        });
    }
    
    /**
     * start informer.
     *
     * @throws IOException io exception
     */
    public void startInformer() throws IOException {
        ApiClient apiClient;
        CoreV1Api coreV1Api;
        
        if (k8sSyncConfig.isOutsideCluster()) {
            apiClient = getOutsideApiClient();
        } else {
            apiClient = ClientBuilder.cluster().build();
        }
        // set the global default api-client
        Configuration.setDefaultApiClient(apiClient);
        coreV1Api = new CoreV1Api();
        
        OkHttpClient httpClient = apiClient.getHttpClient().newBuilder().build();
        apiClient.setHttpClient(httpClient);
        
        factory = new SharedInformerFactory(apiClient);
        SharedIndexInformer<V1Service> serviceInformer =
            factory.sharedIndexInformerFor(
                (CallGeneratorParams params) -> {
                    CoreV1Api.APIlistServiceForAllNamespacesRequest request =
                        coreV1Api.listServiceForAllNamespaces();
                    request.resourceVersion(params.resourceVersion);
                    request.timeoutSeconds(params.timeoutSeconds);
                    request.watch(params.watch);
                    return request.buildCall(null);
                },
                V1Service.class,
                V1ServiceList.class);
        
        SharedIndexInformer<V1Endpoints> endpointInformer =
            factory.sharedIndexInformerFor(
                (CallGeneratorParams params) -> {
                    CoreV1Api.APIlistEndpointsForAllNamespacesRequest request =
                        coreV1Api.listEndpointsForAllNamespaces();
                    request.resourceVersion(params.resourceVersion);
                    request.timeoutSeconds(params.timeoutSeconds);
                    request.watch(params.watch);
                    return request.buildCall(null);
                },
                V1Endpoints.class,
                V1EndpointsList.class);
        
        serviceInformer.addEventHandler(
            new ResourceEventHandler<V1Service>() {
                
                @Override
                public void onAdd(V1Service service) {
                    if (service.getMetadata() == null || service.getSpec() == null) {
                        return;
                    }
                    String serviceName = service.getMetadata().getName();
                    String namespace = service.getMetadata().getNamespace();
                    List<V1ServicePort> servicePorts = service.getSpec().getPorts();
                    try {
                        registerService(namespace, serviceName, servicePorts, endpointInformer);
                        Loggers.MAIN.info("add service, namespace:" + namespace
                            + " serviceName: " + serviceName);
                    } catch (Exception e) {
                        Loggers.MAIN.warn(
                            "add service fail, message:" + e.getMessage() + " namespace:"
                                + namespace + " serviceName: " + serviceName);
                    }
                }
                
                @Override
                public void onUpdate(V1Service oldService, V1Service newService) {
                    if (oldService.getMetadata() == null || oldService.getSpec() == null
                        || newService.getMetadata() == null
                        || newService.getSpec() == null) {
                        return;
                    }
                    String serviceName = newService.getMetadata().getName();
                    String namespace = newService.getMetadata().getNamespace();
                    List<V1ServicePort> newServicePorts = newService.getSpec().getPorts();
                    try {
                        registerService(namespace, serviceName, newServicePorts,
                            endpointInformer);
                        Loggers.MAIN.info("update service, namespace: " + namespace
                            + " serviceName: " + serviceName);
                    } catch (Exception e) {
                        Loggers.MAIN.warn("update service fail, message: " + e.getMessage()
                            + " namespace: "
                            + namespace + " serviceName: " + serviceName);
                    }
                }
                
                @Override
                public void onDelete(V1Service service, boolean deletedFinalStateUnknown) {
                    if (service.getMetadata() == null) {
                        return;
                    }
                    String serviceName = service.getMetadata().getName();
                    String namespace = service.getMetadata().getNamespace();
                    try {
                        unregisterService(namespace, serviceName);
                        Loggers.MAIN.info("delete service, namespace:" + namespace
                            + " serviceName:" + serviceName);
                    } catch (Exception e) {
                        Loggers.MAIN.warn("delete service fail, message: " + e.getMessage()
                            + " namespace:" + namespace + " serviceName:" + serviceName);
                    }
                }
            });
        
        endpointInformer.addEventHandler(new ResourceEventHandler<V1Endpoints>() {
            
            @Override
            public void onAdd(V1Endpoints obj) {
                syncEndpoints(obj);
            }
            
            @Override
            public void onUpdate(V1Endpoints oldObj, V1Endpoints newObj) {
                syncEndpoints(newObj);
            }
            
            private void syncEndpoints(V1Endpoints endpoints) {
                if (endpoints.getMetadata() == null) {
                    return;
                }
                String serviceName = endpoints.getMetadata().getName();
                String namespace = endpoints.getMetadata().getNamespace();
                Lister<V1Service> serviceLister =
                    new Lister<>(serviceInformer.getIndexer(), namespace);
                V1Service service = serviceLister.get(serviceName);
                if (service == null || service.getSpec() == null) {
                    return;
                }
                List<V1ServicePort> servicePorts = service.getSpec().getPorts();
                if (servicePorts == null) {
                    return;
                }
                try {
                    registerService(namespace, serviceName, servicePorts, endpointInformer);
                    Loggers.MAIN.info("sync instances, namespace:" + namespace + " serviceName: "
                        + serviceName);
                } catch (NacosException e) {
                    Loggers.MAIN.warn("sync instances fail, message:" + e.getMessage()
                        + " namespace:" + namespace + ", serviceName: " + serviceName);
                }
            }
            
            @Override
            public void onDelete(V1Endpoints obj, boolean deletedFinalStateUnknown) {
                if (obj.getMetadata() == null) {
                    return;
                }
                String serviceName = obj.getMetadata().getName();
                String namespace = obj.getMetadata().getNamespace();
                Set<String> deleteIpSet = getIpFromEndpoints(obj);
                try {
                    List<? extends Instance> oldInstanceList =
                        instanceOperatorClient.listAllInstances(namespace, serviceName);
                    unregisterInstances(deleteIpSet, namespace, serviceName, oldInstanceList);
                    Loggers.MAIN.info("delete instances, namespace:" + namespace + ", serviceName: "
                        + serviceName);
                } catch (NacosException e) {
                    Loggers.MAIN.info("delete instances fail, namespace:" + namespace
                        + ", serviceName: " + serviceName);
                }
            }
        });
        
        // Wait until the cache of each informer has been fully synced before proceeding.
        // This ensures that the local cache contains the latest and complete resource data.
        long timeout = 30000L;
        long startTime = System.currentTimeMillis();
        serviceInformer.run();
        while (!serviceInformer.hasSynced()) {
            if (System.currentTimeMillis() - startTime > timeout) {
                throw new RuntimeException("Informer serviceInformer sync timed out");
            }
            ThreadUtils.sleep(100L);
        }
        startTime = System.currentTimeMillis();
        endpointInformer.run();
        while (!endpointInformer.hasSynced()) {
            if (System.currentTimeMillis() - startTime > timeout) {
                throw new RuntimeException("Informer endpointInformer sync timed out");
            }
            ThreadUtils.sleep(100L);
        }
    }
    
    /**
     * create instance.
     *
     * @param ip instance ip
     * @param targetPort instance port
     * @param serviceName service name
     * @param port service port
     * @return instance
     */
    public Instance createInstance(String ip, int targetPort, String serviceName, int port) {
        Instance instance = new Instance();
        instance.setIp(ip);
        instance.setPort(targetPort);
        instance.setClusterName(serviceName);
        instance.setEphemeral(false);
        instance.setHealthy(true);
        instance.addMetadata("servicePort", String.valueOf(port));
        return instance;
    }
    
    /**
     * register service.
     *
     * @param namespace service namespace
     * @param serviceName service name
     * @param servicePorts service ports
     * @param endpointInformer endpoint informer for this service
     * @throws NacosException nacos exception during registering
     */
    public void registerService(String namespace, String serviceName,
        List<V1ServicePort> servicePorts,
        SharedIndexInformer<V1Endpoints> endpointInformer) throws NacosException {
        //TODO defaultnamespace 常量
        
        Service service =
            Service.newService(namespace, Constants.DEFAULT_GROUP, serviceName, false);
        ServiceManager.getInstance().getSingleton(service);
        
        //NotifyCenter.publishEvent(new NamingTraceEvent.RegisterServiceTraceEvent(System.currentTimeMillis(),
        //        namespace, Constants.DEFAULT_GROUP, serviceName));
        
        Map<InstanceKey, Instance> oldInstanceMap = new HashMap<>();
        List<? extends Instance> oldInstanceList =
            instanceOperatorClient.listAllInstances(namespace, serviceName);
        for (Instance instance : oldInstanceList) {
            oldInstanceMap.put(new InstanceKey(instance.getIp(), instance.getPort()), instance);
        }
        Lister<V1Endpoints> endpointLister = new Lister<>(endpointInformer.getIndexer(), namespace);
        V1Endpoints endpoints = endpointLister.get(serviceName);
        Set<String> newIpSet = getIpFromEndpoints(endpoints);
        Map<InstanceKey, Integer> newInstanceMap = buildNewInstanceMap(newIpSet, servicePorts);
        Map<InstanceKey, Integer> addInstanceMap = new HashMap<>();
        for (Map.Entry<InstanceKey, Integer> entry : newInstanceMap.entrySet()) {
            Instance current = oldInstanceMap.remove(entry.getKey());
            String servicePort = String.valueOf(entry.getValue());
            if (current != null && current.getMetadata() != null
                && servicePort.equals(current.getMetadata().get("servicePort"))) {
                continue;
            }
            addInstanceMap.put(entry.getKey(), entry.getValue());
        }
        
        //register added instance
        registerInstancesByKey(addInstanceMap, namespace, serviceName);
        //unregister deleted instance
        unregisterInstancesByKey(oldInstanceMap, namespace, serviceName);
    }
    
    private Map<InstanceKey, Integer> buildNewInstanceMap(Set<String> newIpSet,
        List<V1ServicePort> servicePorts) {
        Map<InstanceKey, Integer> newInstanceMap = new HashMap<>();
        for (V1ServicePort servicePort : servicePorts) {
            IntOrString target = servicePort.getTargetPort();
            if (target != null && !target.isInteger()) {
                continue;
            }
            int targetPort = target == null ? servicePort.getPort() : target.getIntValue();
            for (String ip : newIpSet) {
                newInstanceMap.put(new InstanceKey(ip, targetPort), servicePort.getPort());
            }
        }
        return newInstanceMap;
    }
    
    /**
     * unregister service.
     *
     * @param namespace service namespace
     * @param serviceName service name
     * @throws NacosException nacos exception during unregistering
     */
    public void unregisterService(String namespace, String serviceName) throws NacosException {
        List<? extends Instance> instancelist =
            instanceOperatorClient.listAllInstances(namespace, serviceName);
        for (Instance instance : instancelist) {
            instanceOperatorClient.removeInstance(namespace, serviceName, instance);
        }
        serviceOperatorV2.delete(namespace, serviceName);
    }
    
    private void registerInstancesByKey(Map<InstanceKey, Integer> addInstanceMap, String namespace,
        String serviceName) throws NacosException {
        for (Map.Entry<InstanceKey, Integer> entry : addInstanceMap.entrySet()) {
            InstanceKey key = entry.getKey();
            Instance instance =
                createInstance(key.ip(), key.targetPort(), serviceName, entry.getValue());
            instanceOperatorClient.registerInstance(namespace, Constants.DEFAULT_GROUP,
                serviceName, instance);
        }
    }
    
    /**
     * unregister instances.
     *
     * @param deleteIpSet delete ip set
     * @param namespace service namespace
     * @param serviceName service name
     * @param oldInstanceList old instance list from nacos service
     */
    public void unregisterInstances(Set<String> deleteIpSet, String namespace, String serviceName,
        List<? extends Instance> oldInstanceList) throws NacosException {
        for (Instance instance : oldInstanceList) {
            if (deleteIpSet.contains(instance.getIp())) {
                instanceOperatorClient.removeInstance(namespace, serviceName, instance);
            }
        }
    }
    
    private void unregisterInstancesByKey(Map<InstanceKey, Instance> deleteInstanceMap,
        String namespace, String serviceName) throws NacosException {
        for (Instance instance : deleteInstanceMap.values()) {
            instanceOperatorClient.removeInstance(namespace, Constants.DEFAULT_GROUP,
                serviceName, instance);
        }
    }
    
    public Set<String> getIpFromEndpoints(V1Endpoints endpoints) {
        Set<String> ipSet = new HashSet<>();
        List<V1EndpointSubset> endpointSubsetList = endpoints.getSubsets();
        for (V1EndpointSubset endpointSubset : endpointSubsetList) {
            for (V1EndpointAddress endpointAddress : endpointSubset.getAddresses()) {
                ipSet.add(endpointAddress.getIp());
            }
        }
        return ipSet;
    }
    
    /**
     * use the Java API from an application outside a kubernetes cluster.
     * you should load a kubeConfig to generate apiClient instead of getting it from coreV1api.
     */
    public ApiClient getOutsideApiClient() throws IOException {
        String kubeConfigPath = k8sSyncConfig.getKubeConfig();
        
        // loading the out-of-cluster config, a kubeconfig from file-system
        ApiClient apiClient = ClientBuilder
            .kubeconfig(KubeConfig.loadKubeConfig(
                Files.newBufferedReader(Paths.get(kubeConfigPath), StandardCharsets.UTF_8)))
            .build();
        
        // set the global default api-client to the in-cluster one from above
        Configuration.setDefaultApiClient(apiClient);
        return apiClient;
    }
    
    /**
     * stop.
     */
    public void stop() {
        if (factory != null) {
            factory.stopAllRegisteredInformers();
        }
    }
    
    private record InstanceKey(String ip, int targetPort) {
    }
}
