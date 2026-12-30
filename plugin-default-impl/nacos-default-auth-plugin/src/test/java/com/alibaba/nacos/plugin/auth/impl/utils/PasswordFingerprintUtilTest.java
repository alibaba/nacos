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

import com.alibaba.nacos.common.utils.JacksonUtils;
import com.alibaba.nacos.plugin.auth.impl.persistence.User;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.test.util.ReflectionTestUtils;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mockStatic;

class PasswordFingerprintUtilTest {
    
    @Test
    void testFingerprintIsStableTruncatedSha256OfStoredHash() {
        String hash = PasswordEncoderUtil.encode("nacos");
        String fingerprint = PasswordFingerprintUtil.fingerprint(hash);
        assertEquals(22, fingerprint.length());
        assertTrue(fingerprint.matches("[A-Za-z0-9_-]{22}"), fingerprint);
        assertEquals(fingerprint, PasswordFingerprintUtil.fingerprint(hash));
        // First 128 bits of SHA-256("abc"), Base64URL without padding.
        assertEquals("ungWv48Bz-pBQUDeXa4iIw", PasswordFingerprintUtil.fingerprint("abc"));
    }
    
    @Test
    void testSamePasswordEncodedTwiceHasDifferentFingerprint() {
        // BCrypt uses a random salt, so recreating a user with the same password changes the fingerprint.
        assertNotEquals(PasswordFingerprintUtil.fingerprint(PasswordEncoderUtil.encode("nacos")),
            PasswordFingerprintUtil.fingerprint(PasswordEncoderUtil.encode("nacos")));
    }
    
    @Test
    void testBlankHashHasEmptyFingerprint() {
        assertEquals("", PasswordFingerprintUtil.fingerprint(null));
        assertEquals("", PasswordFingerprintUtil.fingerprint(" "));
    }
    
    @Test
    void testUnavailableDigestPreservesCause() {
        NoSuchAlgorithmException cause = new NoSuchAlgorithmException("missing digest");
        try (MockedStatic<MessageDigest> digest = mockStatic(MessageDigest.class)) {
            digest.when(() -> MessageDigest.getInstance("SHA-256")).thenThrow(cause);
            IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> PasswordFingerprintUtil.fingerprint("stored-hash"));
            assertSame(cause, error.getCause());
            assertTrue(error.getMessage().contains("SHA-256"));
        }
    }
    
    @Test
    void testMatches() {
        String fingerprint = PasswordFingerprintUtil.fingerprint("hash");
        assertTrue(PasswordFingerprintUtil.matches(fingerprint, fingerprint));
        assertFalse(PasswordFingerprintUtil.matches(fingerprint,
            PasswordFingerprintUtil.fingerprint("other")));
        assertFalse(PasswordFingerprintUtil.matches(fingerprint, fingerprint + "x"));
        assertFalse(PasswordFingerprintUtil.matches(fingerprint, null));
        assertFalse(PasswordFingerprintUtil.matches(null, fingerprint));
        assertFalse(PasswordFingerprintUtil.matches("", ""));
    }
    
    @Test
    void testUserMemoizesFingerprintUntilPasswordChanges() {
        User user = new User();
        user.setUsername("nacos");
        user.setPassword("hash-1");
        String first = user.getPasswordFingerprint();
        assertSame(first, user.getPasswordFingerprint());
        assertEquals(PasswordFingerprintUtil.fingerprint("hash-1"), first);
        user.setPassword("hash-2");
        assertEquals(PasswordFingerprintUtil.fingerprint("hash-2"), user.getPasswordFingerprint());
    }
    
    @Test
    void testUserReplacesMemoForDifferentStoredHash() {
        User user = new User();
        user.setPassword("current");
        // An earlier calculation can publish its result after the password setter clears it.
        ReflectionTestUtils.setField(user, "passwordFingerprintMemo",
            new String[] {"previous", PasswordFingerprintUtil.fingerprint("previous")});
        
        String current = user.getPasswordFingerprint();
        assertEquals(PasswordFingerprintUtil.fingerprint("current"), current);
        assertSame(current, user.getPasswordFingerprint());
    }
    
    @Test
    void testUserFingerprintIsNotSerialized() {
        User user = new User();
        user.setUsername("nacos");
        user.setPassword("hash");
        user.getPasswordFingerprint();
        String json = JacksonUtils.toJson(user);
        assertFalse(json.contains("passwordFingerprint"), json);
        User restored = JacksonUtils.toObj(json, User.class);
        assertEquals(user.getPasswordFingerprint(), restored.getPasswordFingerprint());
    }
}
