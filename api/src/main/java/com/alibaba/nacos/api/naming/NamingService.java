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

package com.alibaba.nacos.api.naming;

import com.alibaba.nacos.api.annotation.Since;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.naming.listener.FuzzyWatchEventWatcher;
import com.alibaba.nacos.api.naming.listener.EventListener;
import com.alibaba.nacos.api.naming.pojo.Instance;
import com.alibaba.nacos.api.naming.pojo.ListView;
import com.alibaba.nacos.api.naming.pojo.ServiceInfo;
import com.alibaba.nacos.api.naming.selector.NamingSelector;
import com.alibaba.nacos.api.selector.AbstractSelector;

import java.util.List;
import java.util.concurrent.Future;

/**
 * Naming Service.
 *
 * @author nkorange
 */
public interface NamingService {
    
    /**
     * register an instance to service.
     *
     * @param serviceName name of service
     * @param ip          instance ip
     * @param port        instance port
     * @throws NacosException nacos exception
     */
    @Since("0.2.0")
    void registerInstance(String serviceName, String ip, int port) throws NacosException;
    
    /**
     * register an instance to service.
     *
     * @param serviceName name of service
     * @param groupName   group of service
     * @param ip          instance ip
     * @param port        instance port
     * @throws NacosException nacos exception
     */
    @Since("0.2.0")
    void registerInstance(String serviceName, String groupName, String ip, int port)
        throws NacosException;
    
    /**
     * register an instance to service with specified cluster name.
     *
     * @param serviceName name of service
     * @param ip          instance ip
     * @param port        instance port
     * @param clusterName instance cluster name
     * @throws NacosException nacos exception
     */
    @Since("0.2.0")
    void registerInstance(String serviceName, String ip, int port, String clusterName)
        throws NacosException;
    
    /**
     * register an instance to service with specified cluster name.
     *
     * @param serviceName name of service
     * @param groupName   group of service
     * @param ip          instance ip
     * @param port        instance port
     * @param clusterName instance cluster name
     * @throws NacosException nacos exception
     */
    @Since("1.0.0")
    void registerInstance(String serviceName, String groupName, String ip, int port,
        String clusterName)
        throws NacosException;
    
    /**
     * register an instance to service with specified instance properties.
     *
     * @param serviceName name of service
     * @param instance    instance to register
     * @throws NacosException nacos exception
     */
    @Since("0.2.0")
    void registerInstance(String serviceName, Instance instance) throws NacosException;
    
    /**
     * register an instance to service with specified instance properties.
     *
     * @param serviceName name of service
     * @param groupName   group of service
     * @param instance    instance to register
     * @throws NacosException nacos exception
     */
    @Since("0.2.0")
    void registerInstance(String serviceName, String groupName, Instance instance)
        throws NacosException;
    
    /**
     * batch register instance to service with specified instance properties.
     *
     * @param serviceName name of service
     * @param groupName   group of service
     * @param instances   instances to register
     * @throws NacosException nacos exception
     * @since 2.1.1
     */
    @Since("2.1.1")
    void batchRegisterInstance(String serviceName, String groupName, List<Instance> instances)
        throws NacosException;
    
    /**
     * batch deRegister instance to service with specified instance properties.
     *
     * @param serviceName name of service
     * @param groupName   group of service
     * @param instances   instances to deRegister
     * @throws NacosException nacos exception
     * @since 2.2.0
     */
    @Since("2.2.0")
    void batchDeregisterInstance(String serviceName, String groupName, List<Instance> instances)
        throws NacosException;
    
    /**
     * deregister instance from a service.
     *
     * @param serviceName name of service
     * @param ip          instance ip
     * @param port        instance port
     * @throws NacosException nacos exception
     */
    @Since("0.2.0")
    void deregisterInstance(String serviceName, String ip, int port) throws NacosException;
    
    /**
     * deregister instance from a service.
     *
     * @param serviceName name of service
     * @param groupName   group of service
     * @param ip          instance ip
     * @param port        instance port
     * @throws NacosException nacos exception
     */
    @Since("0.2.0")
    void deregisterInstance(String serviceName, String groupName, String ip, int port)
        throws NacosException;
    
    /**
     * deregister instance with specified cluster name from a service.
     *
     * @param serviceName name of service
     * @param ip          instance ip
     * @param port        instance port
     * @param clusterName instance cluster name
     * @throws NacosException nacos exception
     */
    @Since("0.2.0")
    void deregisterInstance(String serviceName, String ip, int port, String clusterName)
        throws NacosException;
    
    /**
     * deregister instance with specified cluster name from a service.
     *
     * @param serviceName name of service
     * @param groupName   group of service
     * @param ip          instance ip
     * @param port        instance port
     * @param clusterName instance cluster name
     * @throws NacosException nacos exception
     */
    @Since("1.0.0")
    void deregisterInstance(String serviceName, String groupName, String ip, int port,
        String clusterName)
        throws NacosException;
    
    /**
     * deregister instance with full instance information and default groupName.
     *
     * @param serviceName name of service
     * @param instance    instance
     * @throws NacosException nacos exception
     */
    @Since("1.1.0")
    void deregisterInstance(String serviceName, Instance instance) throws NacosException;
    
    /**
     * deregister instance with full instance information.
     *
     * @param serviceName name of service
     * @param groupName   group of service
     * @param instance    instance information
     * @throws NacosException nacos exception
     */
    @Since("0.2.0")
    void deregisterInstance(String serviceName, String groupName, Instance instance)
        throws NacosException;
    
    /**
     * get all instances of a service.
     *
     * @param serviceName name of service
     * @return A list of instance
     * @throws NacosException nacos exception
     */
    @Since("0.2.0")
    List<Instance> getAllInstances(String serviceName) throws NacosException;
    
    /**
     * get all instances of a service.
     *
     * @param serviceName name of service
     * @param groupName   group of service
     * @return A list of instance
     * @throws NacosException nacos exception
     */
    @Since("0.2.0")
    List<Instance> getAllInstances(String serviceName, String groupName) throws NacosException;
    
    /**
     * Get all instances of a service.
     *
     * @param serviceName name of service
     * @param subscribe   if subscribe the service
     * @return A list of instance
     * @throws NacosException nacos exception
     */
    @Since("0.2.0")
    List<Instance> getAllInstances(String serviceName, boolean subscribe) throws NacosException;
    
    /**
     * Get all instances of a service.
     *
     * @param serviceName name of service
     * @param groupName   group of service
     * @param subscribe   if subscribe the service
     * @return A list of instance
     * @throws NacosException nacos exception
     */
    @Since("0.8.0")
    List<Instance> getAllInstances(String serviceName, String groupName, boolean subscribe)
        throws NacosException;
    
    /**
     * Get all instances within specified clusters of a service.
     *
     * @param serviceName name of service
     * @param clusters    list of cluster
     * @return A list of qualified instance
     * @throws NacosException nacos exception
     */
    @Since("0.2.0")
    List<Instance> getAllInstances(String serviceName, List<String> clusters) throws NacosException;
    
    /**
     * Get all instances within specified clusters of a service.
     *
     * @param serviceName name of service
     * @param groupName   group of service
     * @param clusters    list of cluster
     * @return A list of qualified instance
     * @throws NacosException nacos exception
     */
    @Since("0.8.0")
    List<Instance> getAllInstances(String serviceName, String groupName, List<String> clusters)
        throws NacosException;
    
    /**
     * Get all instances within specified clusters of a service.
     *
     * @param serviceName name of service
     * @param clusters    list of cluster
     * @param subscribe   if subscribe the service
     * @return A list of qualified instance
     * @throws NacosException nacos exception
     */
    @Since("0.8.0")
    List<Instance> getAllInstances(String serviceName, List<String> clusters, boolean subscribe)
        throws NacosException;
    
    /**
     * Get all instances within specified clusters of a service.
     *
     * @param serviceName name of service
     * @param groupName   group of service
     * @param clusters    list of cluster
     * @param subscribe   if subscribe the service
     * @return A list of qualified instance
     * @throws NacosException nacos exception
     */
    @Since("1.0.0")
    List<Instance> getAllInstances(String serviceName, String groupName, List<String> clusters,
        boolean subscribe)
        throws NacosException;
    
    /**
     * Get qualified instances of service.
     *
     * @param serviceName name of service.
     * @param healthy     a flag to indicate returning healthy or unhealthy instances
     * @return A qualified list of instance
     * @throws NacosException nacos exception
     */
    @Since("0.2.0")
    List<Instance> selectInstances(String serviceName, boolean healthy) throws NacosException;
    
    /**
     * Get qualified instances of service.
     *
     * @param serviceName name of service
     * @param groupName   group of service
     * @param healthy     a flag to indicate returning healthy or unhealthy instances
     * @return A qualified list of instance
     * @throws NacosException nacos exception
     */
    @Since("0.2.0")
    List<Instance> selectInstances(String serviceName, String groupName, boolean healthy)
        throws NacosException;
    
    /**
     * Get qualified instances of service.
     *
     * @param serviceName name of service
     * @param healthy     a flag to indicate returning healthy or unhealthy instances
     * @param subscribe   if subscribe the service
     * @return A qualified list of instance
     * @throws NacosException nacos exception
     */
    @Since("0.2.0")
    List<Instance> selectInstances(String serviceName, boolean healthy, boolean subscribe)
        throws NacosException;
    
    /**
     * Get qualified instances of service.
     *
     * @param serviceName name of service
     * @param groupName   group of service
     * @param healthy     a flag to indicate returning healthy or unhealthy instances
     * @param subscribe   if subscribe the service
     * @return A qualified list of instance
     * @throws NacosException nacos exception
     */
    @Since("0.8.0")
    List<Instance> selectInstances(String serviceName, String groupName, boolean healthy,
        boolean subscribe)
        throws NacosException;
    
    /**
     * Get qualified instances within specified clusters of service.
     *
     * @param serviceName name of service
     * @param clusters    list of cluster
     * @param healthy     a flag to indicate returning healthy or unhealthy instances
     * @return A qualified list of instance
     * @throws NacosException nacos exception
     */
    @Since("0.2.0")
    List<Instance> selectInstances(String serviceName, List<String> clusters, boolean healthy)
        throws NacosException;
    
    /**
     * Get qualified instances within specified clusters of service.
     *
     * @param serviceName name of service
     * @param groupName   group of service
     * @param clusters    list of cluster
     * @param healthy     a flag to indicate returning healthy or unhealthy instances
     * @return A qualified list of instance
     * @throws NacosException nacos exception
     */
    @Since("0.8.0")
    List<Instance> selectInstances(String serviceName, String groupName, List<String> clusters,
        boolean healthy)
        throws NacosException;
    
    /**
     * Get qualified instances within specified clusters of service.
     *
     * @param serviceName name of service
     * @param clusters    list of cluster
     * @param healthy     a flag to indicate returning healthy or unhealthy instances
     * @param subscribe   if subscribe the service
     * @return A qualified list of instance
     * @throws NacosException nacos exception
     */
    @Since("0.8.0")
    List<Instance> selectInstances(String serviceName, List<String> clusters, boolean healthy,
        boolean subscribe)
        throws NacosException;
    
    /**
     * Get qualified instances within specified clusters of service.
     *
     * @param serviceName name of service
     * @param groupName   group of service
     * @param clusters    list of cluster
     * @param healthy     a flag to indicate returning healthy or unhealthy instances
     * @param subscribe   if subscribe the service
     * @return A qualified list of instance
     * @throws NacosException nacos exception
     */
    @Since("1.0.0")
    List<Instance> selectInstances(String serviceName, String groupName, List<String> clusters,
        boolean healthy,
        boolean subscribe) throws NacosException;
    
    /**
     * Select one healthy instance of service using predefined load balance strategy.
     *
     * @param serviceName name of service
     * @return qualified instance
     * @throws NacosException nacos exception
     */
    @Since("0.2.0")
    Instance selectOneHealthyInstance(String serviceName) throws NacosException;
    
    /**
     * Select one healthy instance of service using predefined load balance strategy.
     *
     * @param serviceName name of service
     * @param groupName   group of service
     * @return qualified instance
     * @throws NacosException nacos exception
     */
    @Since("0.2.0")
    Instance selectOneHealthyInstance(String serviceName, String groupName) throws NacosException;
    
    /**
     * select one healthy instance of service using predefined load balance strategy.
     *
     * @param serviceName name of service
     * @param subscribe   if subscribe the service
     * @return qualified instance
     * @throws NacosException nacos exception
     */
    @Since("0.2.0")
    Instance selectOneHealthyInstance(String serviceName, boolean subscribe) throws NacosException;
    
    /**
     * select one healthy instance of service using predefined load balance strategy.
     *
     * @param serviceName name of service
     * @param groupName   group of service
     * @param subscribe   if subscribe the service
     * @return qualified instance
     * @throws NacosException nacos exception
     */
    @Since("0.8.0")
    Instance selectOneHealthyInstance(String serviceName, String groupName, boolean subscribe)
        throws NacosException;
    
    /**
     * Select one healthy instance of service using predefined load balance strategy.
     *
     * @param serviceName name of service
     * @param clusters    a list of clusters should the instance belongs to
     * @return qualified instance
     * @throws NacosException nacos exception
     */
    @Since("0.2.0")
    Instance selectOneHealthyInstance(String serviceName, List<String> clusters)
        throws NacosException;
    
    /**
     * Select one healthy instance of service using predefined load balance strategy.
     *
     * @param serviceName name of service
     * @param groupName   group of service
     * @param clusters    a list of clusters should the instance belongs to
     * @return qualified instance
     * @throws NacosException nacos exception
     */
    @Since("0.8.0")
    Instance selectOneHealthyInstance(String serviceName, String groupName, List<String> clusters)
        throws NacosException;
    
    /**
     * Select one healthy instance of service using predefined load balance strategy.
     *
     * @param serviceName name of service
     * @param clusters    a list of clusters should the instance belongs to
     * @param subscribe   if subscribe the service
     * @return qualified instance
     * @throws NacosException nacos exception
     */
    @Since("0.8.0")
    Instance selectOneHealthyInstance(String serviceName, List<String> clusters, boolean subscribe)
        throws NacosException;
    
    /**
     * Select one healthy instance of service using predefined load balance strategy.
     *
     * @param serviceName name of service
     * @param groupName   group of service
     * @param clusters    a list of clusters should the instance belongs to
     * @param subscribe   if subscribe the service
     * @return qualified instance
     * @throws NacosException nacos exception
     */
    @Since("1.0.0")
    Instance selectOneHealthyInstance(String serviceName, String groupName, List<String> clusters,
        boolean subscribe)
        throws NacosException;
    
    /**
     * Subscribe service to receive events of instances alteration.
     *
     * @param serviceName name of service
     * @param listener    event listener
     * @throws NacosException nacos exception
     */
    @Since("0.2.0")
    void subscribe(String serviceName, EventListener listener) throws NacosException;
    
    /**
     * Subscribe service to receive events of instances alteration.
     *
     * @param serviceName name of service
     * @param groupName   group of service
     * @param listener    event listener
     * @throws NacosException nacos exception
     */
    @Since("0.2.0")
    void subscribe(String serviceName, String groupName, EventListener listener)
        throws NacosException;
    
    /**
     * Subscribe service to receive events of instances alteration.
     *
     * @param serviceName name of service
     * @param clusters    list of cluster
     * @param listener    event listener
     * @throws NacosException nacos exception
     */
    @Since("0.2.0")
    void subscribe(String serviceName, List<String> clusters, EventListener listener)
        throws NacosException;
    
    /**
     * Subscribe service to receive events of instances alteration.
     *
     * @param serviceName name of service
     * @param groupName   group of service
     * @param clusters    list of cluster
     * @param listener    event listener
     * @throws NacosException nacos exception
     */
    @Since("1.0.0")
    void subscribe(String serviceName, String groupName, List<String> clusters,
        EventListener listener)
        throws NacosException;
    
    /**
     * Subscribe service to receive events of instances alteration.
     *
     * @param serviceName name of service
     * @param selector    selector of instances
     * @param listener    event listener
     * @throws NacosException nacos exception
     */
    @Since("0.2.0")
    void subscribe(String serviceName, NamingSelector selector, EventListener listener)
        throws NacosException;
    
    /**
     * Subscribe service to receive events of instances alteration.
     *
     * @param serviceName name of service
     * @param groupName   group of service
     * @param selector    selector of instances
     * @param listener    event listener
     * @throws NacosException nacos exception
     */
    @Since("1.0.0")
    void subscribe(String serviceName, String groupName, NamingSelector selector,
        EventListener listener)
        throws NacosException;
    
    /**
     * Unsubscribe event listener of service.
     *
     * @param serviceName name of service
     * @param listener    event listener
     * @throws NacosException nacos exception
     */
    @Since("0.2.0")
    void unsubscribe(String serviceName, EventListener listener) throws NacosException;
    
    /**
     * unsubscribe event listener of service.
     *
     * @param serviceName name of service
     * @param groupName   group of service
     * @param listener    event listener
     * @throws NacosException nacos exception
     */
    @Since("0.2.0")
    void unsubscribe(String serviceName, String groupName, EventListener listener)
        throws NacosException;
    
    /**
     * Unsubscribe event listener of service.
     *
     * @param serviceName name of service
     * @param clusters    list of cluster
     * @param listener    event listener
     * @throws NacosException nacos exception
     */
    @Since("0.2.0")
    void unsubscribe(String serviceName, List<String> clusters, EventListener listener)
        throws NacosException;
    
    /**
     * Unsubscribe event listener of service.
     *
     * @param serviceName name of service
     * @param groupName   group of service
     * @param clusters    list of cluster
     * @param listener    event listener
     * @throws NacosException nacos exception
     */
    @Since("1.0.0")
    void unsubscribe(String serviceName, String groupName, List<String> clusters,
        EventListener listener)
        throws NacosException;
    
    /**
     * Unsubscribe event listener of service.
     *
     * @param serviceName name of service
     * @param selector    selector of instances
     * @param listener    event listener
     * @throws NacosException nacos exception
     */
    @Since("0.2.0")
    void unsubscribe(String serviceName, NamingSelector selector, EventListener listener)
        throws NacosException;
    
    /**
     * Unsubscribe event listener of service.
     *
     * @param serviceName name of service
     * @param groupName   group of service
     * @param selector    selector of instances
     * @param listener    event listener
     * @throws NacosException nacos exception
     */
    @Since("1.0.0")
    void unsubscribe(String serviceName, String groupName, NamingSelector selector,
        EventListener listener)
        throws NacosException;
    
    /**
     * According to matching rules, watch services within a specific scope, and receive notifications when
     * changes occur in the services within the scope.
     * When given a fixed group name, watch changes in all services under this group.
     *
     * @param groupNamePattern  group name pattern for fuzzy watch
     * @param listener event listener
     * @throws NacosException nacos exception
     */
    @Since("3.0.0")
    void fuzzyWatch(String groupNamePattern, FuzzyWatchEventWatcher listener) throws NacosException;
    
    /**
     * According to matching rules, watch services within a specific scope, and receive notifications when
     * changes occur in the services within the scope.
     * When provided with a fixed group name and pattern of service name, watch changes in services under
     * this group that match the specified pattern.
     *
     * @param serviceNamePattern service name pattern for fuzzy watch
     * @param groupNamePattern  group name pattern for fuzzy watch
     * @param listener event listener
     * @throws NacosException nacos exception
     */
    @Since("3.0.0")
    void fuzzyWatch(String serviceNamePattern, String groupNamePattern,
        FuzzyWatchEventWatcher listener) throws NacosException;
    
    /**
     * According to matching rules, watch services within a specific scope, and receive notifications when
     * changes occur in the services within the scope.
     * When given a fixed group name, watch changes in all services under this group.
     *
     * @param groupNamePattern  group name pattern for fuzzy watch
     * @param listener event listener
     * @return matched service keys.
     * @throws NacosException nacos exception
     */
    @Since("3.0.0")
    Future<ListView<String>> fuzzyWatchWithServiceKeys(String groupNamePattern,
        FuzzyWatchEventWatcher listener) throws NacosException;
    
    /**
     * According to matching rules, watch services within a specific scope, and receive notifications when
     * changes occur in the services within the scope.
     * When provided with a fixed group name and pattern of service name, watch changes in services under
     * this group that match the specified pattern.
     *
     * @param serviceNamePattern service name pattern for fuzzy watch
     * @param groupNamePattern  group name pattern for fuzzy watch
     * @param listener event listener
     * @return matched service keys.
     * @throws NacosException nacos exception
     */
    @Since("3.0.0")
    Future<ListView<String>> fuzzyWatchWithServiceKeys(String serviceNamePattern,
        String groupNamePattern,
        FuzzyWatchEventWatcher listener) throws NacosException;
    
    /**
     * Cancel fuzzy watch, and remove event listener of a pattern.
     *
     * @param groupNamePattern  group name for fuzzy watch
     * @param listener event listener
     * @throws NacosException nacos exception
     */
    @Since("3.0.0")
    void cancelFuzzyWatch(String groupNamePattern, FuzzyWatchEventWatcher listener)
        throws NacosException;
    
    /**
     * Cancel fuzzy watch, and remove event listener of a pattern.
     *
     * @param serviceNamePattern service name pattern for fuzzy watch
     * @param groupNamePattern fixed group name for fuzzy watch
     * @param listener event listener
     * @throws NacosException nacos exception
     */
    @Since("3.0.0")
    void cancelFuzzyWatch(String serviceNamePattern, String groupNamePattern,
        FuzzyWatchEventWatcher listener) throws NacosException;
    
    /**
     * Get all service names from server.
     *
     * @param pageNo   page index
     * @param pageSize page size
     * @return list of service names
     * @throws NacosException nacos exception
     */
    @Since("0.2.0")
    ListView<String> getServicesOfServer(int pageNo, int pageSize) throws NacosException;
    
    /**
     * Get all service names from server.
     *
     * @param pageNo    page index
     * @param pageSize  page size
     * @param groupName group name
     * @return list of service names
     * @throws NacosException nacos exception
     */
    @Since("0.7.0")
    ListView<String> getServicesOfServer(int pageNo, int pageSize, String groupName)
        throws NacosException;
    
    /**
     * Get all service names from server with selector.
     *
     * @param pageNo   page index
     * @param pageSize page size
     * @param selector selector to filter the resource
     * @return list of service names
     * @throws NacosException nacos exception
     * @since 0.7.0
     * @deprecated after 3.3.0.
     */
    @Since("0.7.0")
    @Deprecated
    ListView<String> getServicesOfServer(int pageNo, int pageSize, AbstractSelector selector)
        throws NacosException;
    
    /**
     * Get all service names from server with selector.
     *
     * @param pageNo    page index
     * @param pageSize  page size
     * @param groupName group name
     * @param selector  selector to filter the resource
     * @return list of service names
     * @throws NacosException nacos exception
     * @deprecated after 3.3.0.
     */
    @Since("1.0.0")
    @Deprecated
    ListView<String> getServicesOfServer(int pageNo, int pageSize, String groupName,
        AbstractSelector selector)
        throws NacosException;
    
    /**
     * Get all subscribed services of current client.
     *
     * @return subscribed services
     * @throws NacosException nacos exception
     */
    @Since("0.2.0")
    List<ServiceInfo> getSubscribeServices() throws NacosException;
    
    /**
     * get server health status.
     *
     * @return is server healthy
     */
    @Since("0.2.0")
    String getServerStatus();
    
    /**
     * Check whether the naming client is connected to the server via gRPC.
     *
     * <p>Unlike {@link #getServerStatus()}, this method only checks the locally
     * tracked gRPC connection state without contacting the server.
     *
     * @return {@code true} if the gRPC client is in the {@code RUNNING} state
     * @throws UnsupportedOperationException if this operation is not supported
     */
    @Since("3.3.2")
    default boolean isGrpcConnected() {
        throw new UnsupportedOperationException(
            "This NamingService does not expose gRPC connection state.");
    }
    
    /**
     * Shutdown the resource service.
     *
     * @throws NacosException exception.
     */
    @Since("1.3.1")
    void shutDown() throws NacosException;
}
