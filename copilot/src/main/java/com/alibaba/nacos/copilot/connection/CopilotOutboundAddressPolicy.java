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

import com.alibaba.nacos.common.utils.StringUtils;
import com.alibaba.nacos.sys.env.EnvUtil;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Enforces the outbound address restriction for model requests.
 *
 * <p>The check runs in the call path, so the final request target is covered even when it comes
 * from a provider default, an environment endpoint, or a redirect. A host on the allowlist is
 * exempt so an operator can explicitly reach a private endpoint.
 *
 * @author nacos
 */
public final class CopilotOutboundAddressPolicy {
    
    /**
     * Comma separated host suffixes that are allowed to use http or resolve to a private address.
     */
    public static final String ALLOWED_BASE_URLS_PROPERTY = "nacos.copilot.base-url.allowlist";
    
    private static final String HTTPS_SCHEME = "https";
    
    /**
     * Hosts matching this are parsed by the HTTP client as an IP literal, not resolved as a
     * name. The client accepts the legacy one-number and dotted-short forms as well, so the
     * pattern must be as wide as the client's own literal detection.
     */
    private static final String NUMERIC_HOST = "[\\d.]+";
    
    private final Supplier<String> allowlistSupplier;
    
    private final Function<String, InetAddress[]> addressResolver;
    
    /**
     * Create the policy backed by the deployment configuration.
     */
    public CopilotOutboundAddressPolicy() {
        this(() -> EnvUtil.getProperty(ALLOWED_BASE_URLS_PROPERTY, ""),
            host -> {
                try {
                    return InetAddress.getAllByName(host);
                } catch (UnknownHostException e) {
                    throw new IllegalStateException(e);
                }
            });
    }
    
    CopilotOutboundAddressPolicy(Supplier<String> allowlistSupplier,
        Function<String, InetAddress[]> addressResolver) {
        this.allowlistSupplier = allowlistSupplier;
        this.addressResolver = addressResolver;
    }
    
    /**
     * Check one request target. Redirects and provider defaults pass through here as well.
     *
     * @param scheme request scheme
     * @param host   request host
     * @return violation message, or {@code null} when the target is allowed
     */
    public String checkTarget(String scheme, String host) {
        if (StringUtils.isBlank(host)) {
            return "request target must have a host";
        }
        if (isAllowlisted(host)) {
            return null;
        }
        if (!HTTPS_SCHEME.equalsIgnoreCase(scheme)) {
            return "request target must use https unless its host is added to "
                + ALLOWED_BASE_URLS_PROPERTY;
        }
        InetAddress literal = ipLiteral(host);
        if (literal != null && isPrivateOrLocal(literal)) {
            return "request target host [" + host + "] is a private or local address; add it to "
                + ALLOWED_BASE_URLS_PROPERTY;
        }
        return null;
    }
    
    /**
     * Resolve a host for the guarded HTTP client, rejecting private or local addresses.
     *
     * @param host host to resolve
     * @return resolved addresses
     * @throws UnknownHostException when the host can not be resolved or is not allowed
     */
    public InetAddress[] resolve(String host) throws UnknownHostException {
        InetAddress[] addresses;
        try {
            addresses = addressResolver.apply(host);
        } catch (RuntimeException e) {
            throw new UnknownHostException(host);
        }
        String violation = checkAddresses(host, addresses);
        if (violation != null) {
            throw new UnknownHostException(violation);
        }
        return addresses;
    }
    
    /**
     * Check every address a host resolves to.
     *
     * @param host      host name
     * @param addresses resolved addresses
     * @return violation message, or {@code null} when every address is allowed
     */
    public String checkAddresses(String host, InetAddress[] addresses) {
        if (isAllowlisted(host)) {
            return null;
        }
        if (addresses == null || addresses.length == 0) {
            return "request target host [" + host + "] can not be resolved";
        }
        for (InetAddress address : addresses) {
            if (isPrivateOrLocal(address)) {
                return "request target host [" + host + "] resolves to a private or local "
                    + "address; add it to " + ALLOWED_BASE_URLS_PROPERTY;
            }
        }
        return null;
    }
    
    private InetAddress ipLiteral(String host) {
        if (host.indexOf(':') < 0 && !host.matches(NUMERIC_HOST)) {
            return null;
        }
        try {
            return InetAddress.getByName(host);
        } catch (UnknownHostException e) {
            return null;
        }
    }
    
    private boolean isAllowlisted(String host) {
        String allowlist = allowlistSupplier.get();
        if (StringUtils.isBlank(allowlist)) {
            return false;
        }
        for (String entry : allowlist.split(",")) {
            String candidate = entry.trim();
            if (candidate.isEmpty()) {
                continue;
            }
            if (host.equalsIgnoreCase(candidate)
                || host.toLowerCase().endsWith("." + candidate.toLowerCase())) {
                return true;
            }
        }
        return false;
    }
    
    private boolean isPrivateOrLocal(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress()
            || address.isLinkLocalAddress() || address.isSiteLocalAddress()
            || address.isMulticastAddress()) {
            return true;
        }
        byte[] bytes = address.getAddress();
        if (bytes.length == 4) {
            int first = bytes[0] & 0xff;
            int second = bytes[1] & 0xff;
            // 0.0.0.0/8 and the shared CGNAT range also reach local or internal endpoints,
            // including the 100.100.100.200 metadata address.
            return first == 0 || first == 100 && second >= 64 && second <= 127;
        }
        if ((bytes[0] & 0xfe) == 0xfc) {
            return true;
        }
        for (int i = 0; i < 10; i++) {
            if (bytes[i] != 0) {
                return false;
            }
        }
        if (bytes[10] != 0 || bytes[11] != 0) {
            return false;
        }
        // Deprecated IPv4-compatible form such as ::127.0.0.1; the JVM keeps it as IPv6.
        try {
            return isPrivateOrLocal(InetAddress.getByAddress(
                new byte[] {bytes[12], bytes[13], bytes[14], bytes[15]}));
        } catch (UnknownHostException e) {
            return true;
        }
    }
}
