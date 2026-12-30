/*
 * Copyright 1999-2021 Alibaba Group Holding Ltd.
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

package com.alibaba.nacos.plugin.auth.impl.persistence;

import com.alibaba.nacos.plugin.auth.impl.utils.PasswordFingerprintUtil;
import com.fasterxml.jackson.annotation.JsonIgnore;

import java.io.Serializable;
import java.util.Objects;

/**
 * User.
 *
 * @author wfnuser
 */
public class User implements Serializable {
    
    private static final long serialVersionUID = 3371769277802700069L;
    
    private String username;
    
    private String password;
    
    /**
     * Memoized {@code [passwordHash, fingerprint]} pair. Cached users are reused between user cache refreshes, so the
     * fingerprint is computed once per loaded user instead of on every token validation.
     */
    private transient volatile String[] passwordFingerprintMemo;
    
    public String getPassword() {
        return password;
    }
    
    public void setPassword(String password) {
        this.password = password;
        this.passwordFingerprintMemo = null;
    }
    
    /**
     * Get the fingerprint of the stored password hash.
     *
     * @return password fingerprint, empty string if the password hash is blank
     * @see PasswordFingerprintUtil#fingerprint(String)
     */
    @JsonIgnore
    public String getPasswordFingerprint() {
        String currentPassword = password;
        String[] memo = passwordFingerprintMemo;
        if (memo != null && Objects.equals(memo[0], currentPassword)) {
            return memo[1];
        }
        String result = PasswordFingerprintUtil.fingerprint(currentPassword);
        passwordFingerprintMemo = new String[] {currentPassword, result};
        return result;
    }
    
    public String getUsername() {
        return username;
    }
    
    public void setUsername(String username) {
        this.username = username;
    }
}
