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

package com.alibaba.nacos.plugin.auth.impl.utils;

import com.alibaba.nacos.common.utils.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;

/**
 * Password fingerprint tool.
 *
 * <p>A password fingerprint is derived from the stored (already encoded and salted) password hash: the first 128 bits
 * of its SHA-256 digest, Base64URL encoded without padding (22 characters). It is embedded in issued tokens so that a
 * token stops being accepted once the user is deleted, recreated, or the password changes, without a token revocation
 * list or any database schema change. The raw password is never involved.
 *
 * @author nacos
 */
public final class PasswordFingerprintUtil {
    
    private static final String ALGORITHM = "SHA-256";
    
    private static final int FINGERPRINT_BYTES = 16;
    
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    
    private PasswordFingerprintUtil() {
    }
    
    /**
     * Compute the fingerprint of a stored password hash.
     *
     * @param passwordHash stored password hash
     * @return Base64URL fingerprint, or empty string when the hash is blank
     */
    public static String fingerprint(String passwordHash) {
        if (StringUtils.isBlank(passwordHash)) {
            return StringUtils.EMPTY;
        }
        try {
            byte[] digest = MessageDigest.getInstance(ALGORITHM)
                .digest(passwordHash.getBytes(StandardCharsets.UTF_8));
            return ENCODER.encodeToString(Arrays.copyOf(digest, FINGERPRINT_BYTES));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(ALGORITHM + " algorithm is unavailable", e);
        }
    }
    
    /**
     * Compare two fingerprints in constant time for equal lengths, without allocation. Empty fingerprints never match.
     *
     * @param expected fingerprint of the current stored password hash
     * @param actual   fingerprint carried by the token
     * @return {@code true} if both are non-empty and equal
     */
    public static boolean matches(String expected, String actual) {
        if (StringUtils.isEmpty(expected) || StringUtils.isEmpty(actual)
            || expected.length() != actual.length()) {
            return false;
        }
        int diff = 0;
        for (int i = 0; i < expected.length(); i++) {
            diff |= expected.charAt(i) ^ actual.charAt(i);
        }
        return diff == 0;
    }
}
