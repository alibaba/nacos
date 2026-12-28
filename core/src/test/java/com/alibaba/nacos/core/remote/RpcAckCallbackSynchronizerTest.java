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

package com.alibaba.nacos.core.remote;

import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.core.remote.thirdparty.clhm.ConcurrentLinkedHashMap;
import com.alibaba.nacos.api.remote.DefaultRequestFuture;
import com.alibaba.nacos.api.remote.response.Response;
import com.alibaba.nacos.api.remote.response.HealthCheckResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RpcAckCallbackSynchronizerTest {
    
    private static final String CONN_ID = "conn-" + System.currentTimeMillis();
    
    @AfterEach
    void tearDown() {
        RpcAckCallbackSynchronizer.clearContext(CONN_ID);
    }
    
    @Test
    void testAckNotifyWhenConnectionContextNull() {
        Response resp = new HealthCheckResponse();
        resp.setRequestId("req1");
        RpcAckCallbackSynchronizer.ackNotify("nonexistent-conn", resp);
    }
    
    @Test
    void testAckNotifyWhenRequestIdNotInContext() throws NacosException {
        RpcAckCallbackSynchronizer.initContextIfNecessary(CONN_ID);
        Response resp = new HealthCheckResponse();
        resp.setRequestId("req-absent");
        RpcAckCallbackSynchronizer.ackNotify(CONN_ID, resp);
    }
    
    @Test
    void testConcurrentFirstPushesRetainAllCallbacks() throws Exception {
        // Connection setup has run, but no request has been registered yet.
        Map<String, DefaultRequestFuture> callbacks =
            RpcAckCallbackSynchronizer.initContextIfNecessary(CONN_ID);
        int writers = 4;
        CyclicBarrier start = new CyclicBarrier(writers);
        ExecutorService pool = Executors.newFixedThreadPool(writers);
        List<Future<?>> tasks = new ArrayList<>();
        List<DefaultRequestFuture> pending = new ArrayList<>();
        try {
            for (int i = 0; i < writers; i++) {
                String id = "req-" + i;
                DefaultRequestFuture future = new DefaultRequestFuture(CONN_ID, id);
                pending.add(future);
                tasks.add(pool.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    RpcAckCallbackSynchronizer.syncCallback(CONN_ID, id, future);
                    return null;
                }));
            }
            for (Future<?> task : tasks) {
                task.get(10, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
        
        // Check all registrations before any ACK can remove an entry.
        for (DefaultRequestFuture future : pending) {
            assertSame(future, callbacks.get(future.getRequestId()));
        }
        for (DefaultRequestFuture future : pending) {
            Response ack = new HealthCheckResponse();
            ack.setRequestId(future.getRequestId());
            RpcAckCallbackSynchronizer.ackNotify(CONN_ID, ack);
            assertSame(ack, future.get(1000L));
        }
        assertTrue(callbacks.isEmpty());
        // A single run can serialize the writers even with a start barrier.
        assertInstanceOf(ConcurrentMap.class, callbacks);
    }
    
    @ParameterizedTest
    @NullAndEmptySource
    void testAckWithoutRequestIdLeavesPendingCallbackAlone(String requestId) throws Exception {
        DefaultRequestFuture future = new DefaultRequestFuture(CONN_ID, "pending");
        RpcAckCallbackSynchronizer.syncCallback(CONN_ID, "pending", future);
        Response malformed = new HealthCheckResponse();
        malformed.setRequestId(requestId);
        RpcAckCallbackSynchronizer.ackNotify(CONN_ID, malformed);
        assertFalse(future.isDone());
        
        // The valid ACK must still find and complete the original future.
        Response ack = new HealthCheckResponse();
        ack.setRequestId(future.getRequestId());
        RpcAckCallbackSynchronizer.ackNotify(CONN_ID, ack);
        assertSame(ack, future.get(1000L));
    }
    
    @Test
    void testAckNotifySuccess() throws Exception {
        DefaultRequestFuture future = new DefaultRequestFuture(CONN_ID, "req1");
        RpcAckCallbackSynchronizer.syncCallback(CONN_ID, "req1", future);
        HealthCheckResponse response = new HealthCheckResponse();
        response.setRequestId("req1");
        RpcAckCallbackSynchronizer.ackNotify(CONN_ID, response);
        Response got = future.get(1000L);
        assertNotNull(got);
        assertTrue(got.isSuccess());
    }
    
    @Test
    void testAckNotifyFail() throws Exception {
        DefaultRequestFuture future = new DefaultRequestFuture(CONN_ID, "req2");
        RpcAckCallbackSynchronizer.syncCallback(CONN_ID, "req2", future);
        HealthCheckResponse response = new HealthCheckResponse();
        response.setRequestId("req2");
        response.setErrorInfo(500, "error");
        RpcAckCallbackSynchronizer.ackNotify(CONN_ID, response);
        Response got = future.get(1000L);
        assertNull(got);
    }
    
    @Test
    void testSyncCallbackRequestIdConflict() throws NacosException {
        RpcAckCallbackSynchronizer.initContextIfNecessary(CONN_ID);
        DefaultRequestFuture f1 = new DefaultRequestFuture(CONN_ID, "reqConflict");
        DefaultRequestFuture f2 = new DefaultRequestFuture(CONN_ID, "reqConflict");
        RpcAckCallbackSynchronizer.syncCallback(CONN_ID, "reqConflict", f1);
        NacosException ex = assertThrows(NacosException.class,
            () -> RpcAckCallbackSynchronizer.syncCallback(CONN_ID, "reqConflict", f2));
        assertEquals(NacosException.INVALID_PARAM, ex.getErrCode());
        assertTrue(ex.getErrMsg().contains("request id conflict"));
    }
    
    @Test
    void testInitContextIfNecessaryExistingKey() throws NacosException {
        Map<String, DefaultRequestFuture> first =
            RpcAckCallbackSynchronizer.initContextIfNecessary(CONN_ID);
        Map<String, DefaultRequestFuture> second =
            RpcAckCallbackSynchronizer.initContextIfNecessary(CONN_ID);
        assertTrue(first == second);
    }
    
    @Test
    void testClearContext() throws NacosException {
        RpcAckCallbackSynchronizer.initContextIfNecessary(CONN_ID);
        RpcAckCallbackSynchronizer.clearContext(CONN_ID);
        Map<String, DefaultRequestFuture> after =
            RpcAckCallbackSynchronizer.initContextIfNecessary(CONN_ID);
        assertNotNull(after);
    }
    
    @Test
    void testClearFutureWhenConnectionAbsent() {
        RpcAckCallbackSynchronizer.clearFuture("absent-conn", "req1");
    }
    
    @Test
    void testClearFutureWhenRequestIdAbsent() throws NacosException {
        RpcAckCallbackSynchronizer.initContextIfNecessary(CONN_ID);
        RpcAckCallbackSynchronizer.clearFuture(CONN_ID, "absent-req");
    }
    
    @Test
    void testClearFutureRemovesRequestId() throws NacosException {
        RpcAckCallbackSynchronizer.syncCallback(CONN_ID, "reqToClear",
            new DefaultRequestFuture(CONN_ID, "reqToClear"));
        Map<String, DefaultRequestFuture> ctx =
            RpcAckCallbackSynchronizer.initContextIfNecessary(CONN_ID);
        assertTrue(ctx.containsKey("reqToClear"));
        RpcAckCallbackSynchronizer.clearFuture(CONN_ID, "reqToClear");
        assertFalse(ctx.containsKey("reqToClear"));
    }
    
    @Test
    void testCapacityEvictionCompletesPendingAckFuture() throws Exception {
        ConcurrentLinkedHashMap<String, Map<String, DefaultRequestFuture>> contexts =
            (ConcurrentLinkedHashMap<String, Map<String, DefaultRequestFuture>>) RpcAckCallbackSynchronizer.CALLBACK_CONTEXT;
        int originalCapacity = contexts.capacity();
        String nextConnectionId = CONN_ID + "-next";
        try {
            contexts.setCapacity(1);
            DefaultRequestFuture evicted = new DefaultRequestFuture(CONN_ID, "evicted");
            RpcAckCallbackSynchronizer.syncCallback(CONN_ID, "evicted", evicted);
            DefaultRequestFuture retained = new DefaultRequestFuture(nextConnectionId, "retained");
            RpcAckCallbackSynchronizer.syncCallback(nextConnectionId, "retained", retained);
            
            assertFalse(contexts.containsKey(CONN_ID));
            assertTrue(evicted.isDone());
            assertNull(evicted.get(1000L));
            assertFalse(retained.isDone());
            HealthCheckResponse response = new HealthCheckResponse();
            response.setRequestId("retained");
            RpcAckCallbackSynchronizer.ackNotify(nextConnectionId, response);
            assertTrue(retained.get(1000L).isSuccess());
        } finally {
            contexts.setCapacity(originalCapacity);
            RpcAckCallbackSynchronizer.clearContext(nextConnectionId);
        }
    }
    
    @Test
    void testExplicitContextRemovalDoesNotFailPendingAckFuture() throws NacosException {
        DefaultRequestFuture future = new DefaultRequestFuture(CONN_ID, "removed");
        RpcAckCallbackSynchronizer.syncCallback(CONN_ID, "removed", future);
        RpcAckCallbackSynchronizer.clearContext(CONN_ID);
        assertFalse(RpcAckCallbackSynchronizer.CALLBACK_CONTEXT.containsKey(CONN_ID));
        assertFalse(future.isDone());
    }
}
