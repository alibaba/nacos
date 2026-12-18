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

import com.alibaba.nacos.sys.env.EnvUtil;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.mock.env.MockEnvironment;
import io.agentscope.core.model.transport.HttpRequest;
import io.agentscope.core.model.transport.HttpResponse;
import io.agentscope.core.model.transport.HttpTransportException;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Test for CopilotHttpTransport.
 *
 * @author nacos
 */
class CopilotHttpTransportTest {
    
    private final CopilotHttpTransport transport = new CopilotHttpTransport(
        new CopilotOutboundAddressPolicy(() -> "", host -> {
            throw new IllegalStateException("unexpected resolution of " + host);
        }));
    
    @Test
    void testLegacyPrivateLiteralIsRejectedBeforeConnecting() {
        HttpRequest request = new HttpRequest.Builder()
            .url("https://127.1:1/")
            .method("GET")
            .build();
        
        HttpTransportException failure =
            assertThrows(HttpTransportException.class, () -> transport.execute(request));
        
        assertTrue(failure.getMessage().contains("private or local"), failure.getMessage());
    }
    
    @Test
    void testPlainHttpIsRejectedBeforeConnecting() {
        HttpRequest request = new HttpRequest.Builder()
            .url("http://llm.example.com/")
            .method("GET")
            .build();
        
        HttpTransportException failure =
            assertThrows(HttpTransportException.class, () -> transport.execute(request));
        
        assertTrue(failure.getMessage().contains("https"), failure.getMessage());
    }
    
    @Test
    void testDefaultConstructorRejectsPlainHttpBeforeConnecting() {
        ConfigurableEnvironment previous = EnvUtil.getEnvironment();
        EnvUtil.setEnvironment(new MockEnvironment());
        CopilotHttpTransport defaultTransport = new CopilotHttpTransport();
        try {
            HttpRequest request = new HttpRequest.Builder()
                .url("http://llm.example.com/")
                .method("GET")
                .build();
            
            HttpTransportException failure =
                assertThrows(HttpTransportException.class, () -> defaultTransport.execute(request));
            
            assertTrue(failure.getMessage().contains("https"), failure.getMessage());
        } finally {
            defaultTransport.close();
            EnvUtil.setEnvironment(previous);
        }
    }
    
    @Test
    void testRedirectLoopStopsAfterMaximumRedirects() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        HttpServer source = server("127.0.0.1", exchange -> {
            requests.incrementAndGet();
            exchange.getResponseHeaders().add("Location", "/loop");
            respond(exchange, 302, "");
        });
        CopilotHttpTransport guarded = transportAllowing("127.0.0.1", host -> {
            try {
                return InetAddress.getAllByName(host);
            } catch (UnknownHostException e) {
                throw new IllegalStateException(e);
            }
        });
        try {
            HttpTransportException failure = assertThrows(HttpTransportException.class,
                () -> guarded.execute(new HttpRequest.Builder()
                    .url("http://127.0.0.1:" + source.getAddress().getPort() + "/loop")
                    .method("GET")
                    .build()));
            
            assertTrue(failure.getMessage().contains("redirected more than 5"),
                failure.getMessage());
            assertEquals(6, requests.get());
        } finally {
            source.stop(0);
        }
    }
    
    @Test
    void testRedirectWithoutLocationIsReturnedToTheCaller() throws Exception {
        HttpServer source = server("127.0.0.1", exchange -> respond(exchange, 302, ""));
        CopilotHttpTransport guarded = transportAllowing("127.0.0.1", host -> {
            try {
                return InetAddress.getAllByName(host);
            } catch (UnknownHostException e) {
                throw new IllegalStateException(e);
            }
        });
        try {
            HttpResponse response = guarded.execute(new HttpRequest.Builder()
                .url("http://127.0.0.1:" + source.getAddress().getPort() + "/original")
                .method("GET")
                .build());
            
            assertEquals(302, response.getStatusCode());
        } finally {
            source.stop(0);
        }
    }
    
    @Test
    void testRedirectSwitchesPostToGetOnSeeOtherAndDropsBodyHeaders() throws Exception {
        AtomicReference<String> finalMethod = new AtomicReference<>();
        AtomicReference<String> finalContentType = new AtomicReference<>("not-received");
        AtomicReference<String> finalAuthorization = new AtomicReference<>();
        HttpServer source = server("127.0.0.1", exchange -> {
            if ("/final".equals(exchange.getRequestURI().getPath())) {
                finalMethod.set(exchange.getRequestMethod());
                finalContentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
                finalAuthorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
                respond(exchange, 200, "final");
                return;
            }
            exchange.getResponseHeaders().add("Location", "/final");
            respond(exchange, 303, "");
        });
        CopilotHttpTransport guarded = transportAllowing("127.0.0.1", host -> {
            try {
                return InetAddress.getAllByName(host);
            } catch (UnknownHostException e) {
                throw new IllegalStateException(e);
            }
        });
        try {
            HttpResponse response = guarded.execute(new HttpRequest.Builder()
                .url("http://127.0.0.1:" + source.getAddress().getPort() + "/original")
                .method("POST")
                .body("{}")
                .header("Authorization", "Bearer secret")
                .header("Content-Type", "application/json")
                .build());
            
            assertEquals(200, response.getStatusCode());
            assertEquals("GET", finalMethod.get());
            assertNull(finalContentType.get());
            assertEquals("Bearer secret", finalAuthorization.get());
        } finally {
            source.stop(0);
        }
    }
    
    @Test
    void testStreamDelegatesAndCloseReleasesTheClient() {
        HttpRequest request = new HttpRequest.Builder()
            .url("http://127.0.0.1:1/")
            .method("GET")
            .build();
        
        assertNotNull(transport.stream(request));
        transport.close();
    }
    
    @Test
    void testRedirectRejectedBeforeAnyTcpConnection() throws Exception {
        ServerSocket destination = new ServerSocket();
        destination.setReuseAddress(true);
        destination.bind(new InetSocketAddress("127.0.0.1", 0));
        destination.setSoTimeout(200);
        AtomicInteger acceptedConnections = new AtomicInteger();
        Thread acceptor = new Thread(() -> {
            while (!destination.isClosed()) {
                try (Socket ignored = destination.accept()) {
                    acceptedConnections.incrementAndGet();
                } catch (SocketTimeoutException timeout) {
                    // Keep waiting for a connection that must never arrive.
                } catch (IOException closed) {
                    return;
                }
            }
        }, "redirect-destination");
        acceptor.setDaemon(true);
        acceptor.start();
        
        // "localhost" is a different, non-allowlisted host that resolves to the same loopback
        // listener, so any pre-connect guard failure shows up as zero accepted connections.
        int destinationPort = destination.getLocalPort();
        HttpServer source = server("127.0.0.1", exchange -> {
            boolean plainHttp = "/scheme".equals(exchange.getRequestURI().getPath());
            exchange.getResponseHeaders().add("Location", (plainHttp ? "http://" : "https://")
                + "localhost:" + destinationPort + "/");
            respond(exchange, 302, "");
        });
        CopilotHttpTransport guarded = transportAllowing("127.0.0.1", host -> {
            try {
                return InetAddress.getAllByName(host);
            } catch (UnknownHostException e) {
                throw new IllegalStateException(e);
            }
        });
        try {
            String sourceUrl = "http://127.0.0.1:" + source.getAddress().getPort();
            
            HttpTransportException schemeFailure = assertThrows(HttpTransportException.class,
                () -> guarded.execute(new HttpRequest.Builder()
                    .url(sourceUrl + "/scheme")
                    .method("GET")
                    .build()));
            assertTrue(schemeFailure.getMessage().contains("must use https"),
                schemeFailure.getMessage());
            
            // The https hop passes the scheme check, so this asserts that the guarded resolver
            // rejects the loopback address before any connection is opened.
            HttpTransportException addressFailure = assertThrows(HttpTransportException.class,
                () -> guarded.execute(new HttpRequest.Builder()
                    .url(sourceUrl + "/address")
                    .method("GET")
                    .build()));
            assertTrue(addressFailure.getMessage().contains("private or local"),
                addressFailure.getMessage());
        } finally {
            source.stop(0);
            destination.close();
            acceptor.join(2000);
        }
        // Both policy errors must be raised before the destination is dialled at all.
        assertEquals(0, acceptedConnections.get());
    }
    
    @Test
    void testRedirectBetweenAllowedHostsIsFollowedAndDropsCredentials() throws Exception {
        AtomicReference<String> finalMethod = new AtomicReference<>();
        AtomicReference<String> finalAuthorization = new AtomicReference<>("not-received");
        AtomicReference<String> finalContentType = new AtomicReference<>("not-received");
        HttpServer target = server("127.0.0.1", exchange -> {
            finalMethod.set(exchange.getRequestMethod());
            finalAuthorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            finalContentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
            respond(exchange, 200, "final");
        });
        HttpServer source = server("127.0.0.1", exchange -> {
            exchange.getResponseHeaders().add("Location",
                "http://localhost:" + target.getAddress().getPort() + "/final");
            respond(exchange, 301, "");
        });
        CopilotHttpTransport guarded = transportAllowing("127.0.0.1,localhost", host -> {
            try {
                return InetAddress.getAllByName(host);
            } catch (UnknownHostException e) {
                throw new IllegalStateException(e);
            }
        });
        try {
            HttpRequest request = new HttpRequest.Builder()
                .url("http://127.0.0.1:" + source.getAddress().getPort() + "/original")
                .method("POST")
                .body("{}")
                .header("Authorization", "Bearer secret")
                .header("Content-Type", "application/json")
                .build();
            
            HttpResponse response = guarded.execute(request);
            
            assertEquals(200, response.getStatusCode());
            assertEquals("final", response.getBody());
            assertEquals("GET", finalMethod.get());
            assertNull(finalAuthorization.get());
            assertNull(finalContentType.get());
        } finally {
            source.stop(0);
            target.stop(0);
        }
    }
    
    @Test
    void testRedirectRequestDropsCredentialsWhenPortChanges() {
        Request redirected = CopilotHttpTransport.redirectRequest(credentialedRequest(
            "http://127.0.0.1:8080/original"), 307,
            HttpUrl.get("http://127.0.0.1:9090/final"));
        
        assertNull(redirected.header("Authorization"));
        assertNull(redirected.header("Proxy-Authorization"));
    }
    
    @Test
    void testRedirectRequestDropsCredentialsWhenSchemeChanges() {
        Request redirected = CopilotHttpTransport.redirectRequest(credentialedRequest(
            "http://127.0.0.1:8443/original"), 308,
            HttpUrl.get("https://127.0.0.1:8443/final"));
        
        assertNull(redirected.header("Authorization"));
        assertNull(redirected.header("Proxy-Authorization"));
    }
    
    @Test
    void testRedirectRequestKeepsCredentialsWithinTheSameOrigin() {
        Request redirected = CopilotHttpTransport.redirectRequest(credentialedRequest(
            "http://127.0.0.1:8080/original"), 307,
            HttpUrl.get("http://127.0.0.1:8080/final"));
        
        assertEquals("Bearer secret", redirected.header("Authorization"));
        assertEquals("Basic proxy", redirected.header("Proxy-Authorization"));
        assertEquals("POST", redirected.method());
    }
    
    private static Request credentialedRequest(String url) {
        return new Request.Builder()
            .url(url)
            .header("Authorization", "Bearer secret")
            .header("Proxy-Authorization", "Basic proxy")
            .post(RequestBody.create("{}", MediaType.get("application/json")))
            .build();
    }
    
    private static CopilotHttpTransport transportAllowing(String allowlist,
        Function<String, InetAddress[]> resolver) {
        return new CopilotHttpTransport(
            new CopilotOutboundAddressPolicy(() -> allowlist, resolver));
    }
    
    private static HttpServer server(String host, HttpHandler handler) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(host, 0), 0);
        server.createContext("/", handler);
        server.setExecutor(Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "copilot-transport-stub");
            thread.setDaemon(true);
            return thread;
        }));
        server.start();
        return server;
    }
    
    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] payload = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, payload.length == 0 ? -1 : payload.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(payload);
        }
    }
}
