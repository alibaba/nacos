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

import io.agentscope.core.model.transport.HttpRequest;
import io.agentscope.core.model.transport.HttpResponse;
import io.agentscope.core.model.transport.HttpTransport;
import io.agentscope.core.model.transport.HttpTransportConfig;
import io.agentscope.core.model.transport.HttpTransportException;
import io.agentscope.core.model.transport.OkHttpTransport;
import okhttp3.HttpUrl;
import okhttp3.Interceptor;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * AgentScope HTTP transport that enforces the outbound address restriction on every request.
 *
 * <p>Model providers take this transport from the model creation context, so the check also
 * covers provider defaults and environment endpoints. The guarded DNS rejects a host that
 * resolves to a private address, which also covers DNS changes after the declaration was saved.
 *
 * <p>Automatic redirects are disabled: each redirect target is validated before the next
 * connection is opened, so a disallowed hop never receives a TCP connection. Credentials are
 * dropped when a redirect changes the scheme, host, or effective port.
 *
 * @author nacos
 */
@Component
public class CopilotHttpTransport implements HttpTransport {
    
    private static final int MAX_REDIRECTS = 5;
    
    private final CopilotOutboundAddressPolicy addressPolicy;
    
    private final OkHttpTransport delegate;
    
    /**
     * Create the transport backed by the deployment allowlist.
     */
    public CopilotHttpTransport() {
        this(new CopilotOutboundAddressPolicy());
    }
    
    CopilotHttpTransport(CopilotOutboundAddressPolicy addressPolicy) {
        this.addressPolicy = addressPolicy;
        HttpTransportConfig defaults = HttpTransportConfig.defaults();
        OkHttpClient client = new OkHttpClient.Builder()
            .connectTimeout(defaults.getConnectTimeout().toMillis(), TimeUnit.MILLISECONDS)
            .readTimeout(defaults.getReadTimeout().toMillis(), TimeUnit.MILLISECONDS)
            .writeTimeout(defaults.getWriteTimeout().toMillis(), TimeUnit.MILLISECONDS)
            // A proxy would resolve the target itself and hide it from the guarded resolver.
            .proxy(Proxy.NO_PROXY)
            .dns(this::resolveGuarded)
            // Redirects are followed here so every hop passes the guard before connecting.
            .followRedirects(false)
            .followSslRedirects(false)
            .addInterceptor(this::guardAndFollowRedirects)
            .addNetworkInterceptor(this::guardConnectedTarget)
            .build();
        this.delegate = new OkHttpTransport(client, defaults);
    }
    
    private Response guardAndFollowRedirects(Interceptor.Chain chain) throws IOException {
        Request request = chain.request();
        for (int redirects = 0;; redirects++) {
            guardTarget(request.url());
            Response response = chain.proceed(request);
            HttpUrl redirect = redirectTarget(request, response);
            if (redirect == null) {
                return response;
            }
            int statusCode = response.code();
            response.close();
            if (redirects >= MAX_REDIRECTS) {
                throw new IOException("request target redirected more than " + MAX_REDIRECTS
                    + " times");
            }
            request = redirectRequest(request, statusCode, redirect);
        }
    }
    
    /**
     * Re-check the target immediately before each connection is opened. The application
     * interceptor already validated the hop; this is a second line of defense in case the URL is
     * rewritten between the two layers.
     */
    private Response guardConnectedTarget(Interceptor.Chain chain) throws IOException {
        guardTarget(chain.request().url());
        return chain.proceed(chain.request());
    }
    
    private void guardTarget(HttpUrl url) throws IOException {
        String violation = addressPolicy.checkTarget(url.scheme(), url.host());
        if (violation != null) {
            throw new IOException(violation);
        }
    }
    
    private static HttpUrl redirectTarget(Request request, Response response) {
        int statusCode = response.code();
        if (statusCode != 301 && statusCode != 302 && statusCode != 303 && statusCode != 307
            && statusCode != 308) {
            return null;
        }
        String location = response.header("Location");
        return location == null ? null : request.url().resolve(location);
    }
    
    static Request redirectRequest(Request request, int statusCode, HttpUrl target) {
        Request.Builder builder = request.newBuilder().url(target);
        HttpUrl source = request.url();
        if (!source.scheme().equalsIgnoreCase(target.scheme())
            || !source.host().equalsIgnoreCase(target.host())
            || source.port() != target.port()) {
            builder.removeHeader("Authorization").removeHeader("Proxy-Authorization");
        }
        boolean switchToGet = (statusCode == 301 || statusCode == 302 || statusCode == 303)
            && !"GET".equals(request.method()) && !"HEAD".equals(request.method());
        if (switchToGet) {
            builder.method("GET", null)
                .removeHeader("Transfer-Encoding")
                .removeHeader("Content-Length")
                .removeHeader("Content-Type");
        }
        return builder.build();
    }
    
    private List<InetAddress> resolveGuarded(String host) throws UnknownHostException {
        return Arrays.asList(addressPolicy.resolve(host));
    }
    
    @Override
    public HttpResponse execute(HttpRequest request) throws HttpTransportException {
        return delegate.execute(request);
    }
    
    @Override
    public Flux<String> stream(HttpRequest request) {
        return delegate.stream(request);
    }
    
    @Override
    public void close() {
        delegate.close();
    }
}
